package com.example.carlauncher.scene

import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/** A rule contains only typed local actions. Never accept an intent, URI or shell command. */
internal enum class SceneAction(val title: String, val group: String) {
    RESUME("继续音乐", "media"), PAUSE("暂停音乐", "media"),
    RESTORE("按需续播", "media"),
    COLLAPSE("收起灵动岛", "island"),
    LYRICS_ON("显示歌词", "lyrics"), LYRICS_OFF("隐藏歌词", "lyrics"),
    NEXT_WALL("下一张壁纸", "wall"), PREV_WALL("上一张壁纸", "wall"),
    OPEN_MAP("打开地图", "launch"), OPEN_MUSIC("打开播放器", "launch"),
    HOME_HINT("提醒回家", "hint"), WORK_HINT("提醒去公司", "hint")
}

internal enum class SceneEvent(val title: String, val detail: String, val suggested: Set<SceneAction>) {
    BOOT("开机进入桌面", "每次系统启动后，在首页执行一次", setOf(SceneAction.OPEN_MAP)),
    WAKE("休眠后亮屏", "息屏至少 30 秒，重新亮屏 2 秒后", setOf(SceneAction.RESTORE)),
    CONNECT("手机已连接", "车机蓝牙连接稳定 2 秒后", setOf(SceneAction.RESUME)),
    DISCONNECT("手机已断开", "连接断开 3 秒后", setOf(SceneAction.PAUSE)),
    NAV_START("开始导航", "正式引导持续 2 秒后", setOf(SceneAction.LYRICS_OFF)),
    NAV_END("结束导航", "离开引导 6 秒后", setOf(SceneAction.LYRICS_ON)),
    BOARD("上车时", "首次开机进入桌面或休眠 30 秒后亮屏，无法直接判断点火", setOf(SceneAction.RESUME)),
    DEPART("开始行驶", "车况桥或高德连续 3 秒达到 5 km/h，每趟一次", setOf(SceneAction.COLLAPSE)),
    TRIP_END("行驶后长停", "仅在亮屏且未导航时，车况桥车速和转速连续为零 90 秒。熄火断电、休眠或断流不会执行", setOf(SceneAction.PAUSE));

    fun accepts(action: SceneAction) = when {
        action == SceneAction.RESTORE -> this == WAKE || this == CONNECT
        action.group == "launch" -> this == BOOT
        action.group == "hint" -> this == BOARD || this == BOOT || this == WAKE || this == CONNECT
        else -> true
    }
    val isNavigation get() = this == NAV_START || this == NAV_END
    val isPhone get() = this == CONNECT || this == DISCONNECT
    val isMotion get() = this == DEPART || this == TRIP_END

    fun normalize(rule: SceneRule): SceneRule {
        val safe = sanitize(rule.actions)
        return rule.copy(
            enabled = rule.enabled && safe.isNotEmpty(), actions = safe,
            delaySeconds = rule.delaySeconds.takeIf { it in SceneRule.delays } ?: 0,
            requirePhone = rule.requirePhone && !isPhone,
            outsideNavigation = rule.outsideNavigation && !isNavigation,
            restoreTrip = rule.restoreTrip && this == NAV_START
        )
    }
    fun sanitize(actions: Iterable<SceneAction>) =
        actions.filter(::accepts).distinctBy { it.group }.toSet()

    fun decode(raw: String?): Set<SceneAction> {
        if (raw == null) return suggested
        return sanitize(raw.split(',').mapNotNull { id -> SceneAction.values().find { it.name == id } })
    }

    fun toggle(actions: Set<SceneAction>, action: SceneAction): Set<SceneAction> {
        if (!accepts(action)) return actions
        if (action in actions) return actions - action
        return actions.filterNot { it.group == action.group }.toSet() + action
    }
}

internal data class SceneRule(
    val enabled: Boolean,
    val actions: Set<SceneAction>,
    val delaySeconds: Int = 0,
    val requirePhone: Boolean = false,
    val outsideNavigation: Boolean = false,
    val restoreTrip: Boolean = false,
    val time: SceneTime = SceneTime.ALL
) {
    companion object { val delays = listOf(0, 3, 5, 10, 30) }

    val reversible get() = SceneAction.PAUSE in actions || SceneAction.LYRICS_OFF in actions

    fun limits() = listOfNotNull(
        time.label.takeUnless { time == SceneTime.ALL },
        if (delaySeconds > 0) "延时 ${delaySeconds} 秒" else null,
        if (requirePhone) "手机已连接" else null,
        if (outsideNavigation) "未在导航" else null,
        if (restoreTrip && reversible) "结束后恢复" else null
    ).joinToString(" · ")

    fun skipAtExecution(event: SceneEvent, phone: SceneSignal, navigation: SceneSignal): String? = when {
        event.isPhone && phone != (if (event == SceneEvent.CONNECT) SceneSignal.ON else SceneSignal.OFF) -> "手机连接状态已改变"
        event.isNavigation && navigation != (if (event == SceneEvent.NAV_START) SceneSignal.ON else SceneSignal.OFF) -> "导航状态已改变"
        requirePhone && phone == SceneSignal.UNKNOWN -> "无法获取车机蓝牙状态"
        requirePhone && phone != SceneSignal.ON -> "手机未连接"
        outsideNavigation && navigation != SceneSignal.OFF -> "正在导航或演示"
        else -> null
    }
}

/** A transient phone state cancels a timer, but preserves the last stable baseline. */
internal enum class SceneSignal {
    UNKNOWN, CHANGING, ON, OFF;

    companion object {
        fun phone(code: Int, connected: Boolean) = when {
            connected -> ON
            code == 0 -> OFF
            code == 1 || code == 6 -> CHANGING
            else -> UNKNOWN
        }
        fun navigation(active: Boolean, demo: Boolean) = when {
            demo -> UNKNOWN
            active -> ON
            else -> OFF
        }
    }
}

/** Only a paired screen transition counts. No persisted timestamps across process death or reboots. */
internal class SceneWake {
    private var offAt: Long? = null
    fun screen(on: Boolean, elapsed: Long): Boolean {
        val start = offAt
        if (!on) {
            if (start == null) offAt = elapsed
            return false
        }
        offAt = null
        return start != null && elapsed - start >= 30_000L
    }
}

/** Capture the rule and playback token before debounce, so edits and manual playback take priority. */
internal suspend fun <T> observeSceneEdges(
    states: Flow<SceneSignal>, up: SceneEvent, down: SceneEvent, offDelay: Long,
    invalidate: (SceneEvent) -> Unit, capture: (SceneEvent) -> T,
    settle: suspend (Long) -> Unit = { delay(it) }, fire: (SceneEvent, T) -> Unit
) {
    val edge = SceneEdge(up, down)
    var baseline = true
    states.distinctUntilChanged().collectLatest { value ->
        if (value != SceneSignal.ON) invalidate(up)
        if (value != SceneSignal.OFF) invalidate(down)
        when (value) {
            SceneSignal.UNKNOWN -> {
                edge.accept(null)
                baseline = true
                return@collectLatest
            }
            SceneSignal.CHANGING -> return@collectLatest
            else -> Unit
        }
        val active = value == SceneSignal.ON
        if (baseline) {
            edge.accept(active)
            baseline = false
            return@collectLatest
        }
        val event = if (active) up else down
        val token = capture(event)
        settle(if (active) 2000L else offDelay)
        if (edge.accept(active) == event) fire(event, token)
    }
}

/** Keep only local action feedback. Never store locations, application names or device identifiers. */
internal data class SceneRecord(val event: SceneEvent, val at: Long, val manual: Boolean, val message: String) {
    companion object {
        const val LIMIT = 12
        fun encode(records: List<SceneRecord>) = JSONArray().apply {
            records.take(LIMIT).forEach {
                put(JSONObject().put("event", it.event.name).put("at", it.at)
                    .put("manual", it.manual).put("message", it.message))
            }
        }.toString()
        fun decode(raw: String?): List<SceneRecord> {
            val items = runCatching { JSONArray(raw ?: return emptyList()) }.getOrNull() ?: return emptyList()
            return (0 until minOf(items.length(), LIMIT)).mapNotNull { index ->
                val row = items.optJSONObject(index) ?: return@mapNotNull null
                val event = SceneEvent.values().find { it.name == row.optString("event") } ?: return@mapNotNull null
                val at = row.optLong("at")
                val note = row.optString("message")
                if (at > 0 && note.isNotBlank()) SceneRecord(event, at, row.optBoolean("manual"), note) else null
            }
        }
    }
}

/** Feed stable samples only. Unknown and demo states break continuity, never imply a disconnect. */
internal class SceneEdge(private val up: SceneEvent, private val down: SceneEvent) {
    private var previous: Boolean? = null
    fun accept(value: Boolean?): SceneEvent? {
        val old = previous
        previous = value
        if (old == null || value == null || old == value) return null
        return if (value) up else down
    }
}

internal class SceneCooldown {
    private val fired = mutableMapOf<SceneEvent, Long>()
    /** A verified opposite edge starts a new connection or trip, even if its own rule is off. */
    fun stable(event: SceneEvent) {
        when (event) {
            SceneEvent.CONNECT -> fired.remove(SceneEvent.DISCONNECT)
            SceneEvent.DISCONNECT -> fired.remove(SceneEvent.CONNECT)
            SceneEvent.NAV_START -> fired.remove(SceneEvent.NAV_END)
            SceneEvent.NAV_END -> fired.remove(SceneEvent.NAV_START)
            SceneEvent.DEPART -> fired.remove(SceneEvent.TRIP_END)
            SceneEvent.TRIP_END -> fired.remove(SceneEvent.DEPART)
            SceneEvent.BOOT, SceneEvent.WAKE, SceneEvent.BOARD -> Unit
        }
    }

    fun allow(event: SceneEvent, elapsed: Long): Boolean {
        val last = fired[event]
        if (last != null && elapsed - last in 0L until 10_000L) return false
        fired[event] = elapsed
        return true
    }
}
