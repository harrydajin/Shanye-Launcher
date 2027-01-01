package com.example.carlauncher.scene

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.*
import com.example.carlauncher.data.AppFolder
import com.example.carlauncher.data.AppInfo
import com.example.carlauncher.data.AppRepository
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.LocalDateTime

internal data class RoutineOffer(val match: RoutineMatch, val action: String) {
    val routine get() = match.routine
    val reason get() = if (match.total == match.days) "有 " + match.days + " 天上车后，你都先" + action
        else "上车的 " + match.total + " 天里，有 " + match.days + " 天先" + action
    val suggestion get() = routine.time.label + " 上车时，自动" + action + "？"
}

/** Only explicit user gestures/voice enter the short boarding window. No usage stats or background polling. */
internal object SceneTips {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("scene_tips", Context.MODE_PRIVATE)
    private val window = BoardingWindow()
    var enabled by mutableStateOf(true)
        private set
    var learning by mutableStateOf(false)
        private set
    var samples by mutableStateOf(emptySet<BoardDay>())
        private set
    var saved by mutableStateOf(emptySet<BoardRoutine>())
        private set
    private var ignored by mutableStateOf(emptySet<String>())
    var current by mutableStateOf<RoutineOffer?>(null)
        private set
    private var expiry: Job? = null
    private var shownAt = -1L
    private var visibleOffer: RoutineOffer? = null
    private var visibleAt = -1L

    fun init(context: Context) {
        clear()
        app = context.applicationContext
        ManualHabits.init(app)
        enabled = prefs.getBoolean("enabled", true)
        learning = prefs.getBoolean("board_learning", false)
        samples = prefs.getStringSet("board_days", null).orEmpty().mapNotNull(BoardDay::decode).toSet()
        saved = prefs.getStringSet("board_saved", null).orEmpty().mapNotNull(BoardRoutine::decode)
            .groupBy { it.time }.values.mapNotNull { it.singleOrNull() }.toSet()
        ignored = prefs.getStringSet("board_ignored", null).orEmpty().toSet()
        prune()
    }

    fun learn(value: Boolean) {
        clear()
        ManualHabits.cancelLearning()
        learning = value
        prefs.edit().putBoolean("board_learning", value).apply()
    }

    fun hasDismissals() = ignored.isNotEmpty() || ManualHabits.ignoredAny()

    fun allow(value: Boolean) {
        enabled = value
        prefs.edit().putBoolean("enabled", value).apply()
        hide()
    }

    fun clearLearning() {
        clear()
        ManualHabits.clear()
        persist(emptySet())
        ignored = emptySet()
        val edit = prefs.edit().remove("board_ignored")
        prefs.all.keys.filter { it.startsWith("shown_") }.forEach { edit.remove(it) }
        edit.apply()
    }

    private fun persist(days: Set<BoardDay>) {
        if (days == samples) return
        samples = days
        prefs.edit().putStringSet("board_days", days.mapTo(mutableSetOf()) { it.encode() }).apply()
    }

    fun prune() {
        persist(RoutineModel.recent(samples, LocalDate.now()))
        val kept = samples.filter { it.target.isNotEmpty() }.mapTo(mutableSetOf()) { BoardRoutine(it.time, it.target).key }
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("shown_") && it.removePrefix("shown_") !in kept }
            .forEach { edit.remove(it) }
        edit.apply()
    }

    fun hide() {
        expiry?.cancel()
        current = null
        visibleOffer = null
        shownAt = -1L
    }

    fun clear() {
        window.clear()
        hide()
    }

    // Resolve one exact local package, never an app supplied in a prompt or by the cloud.
    fun label(pkg: String, required:AppFolder? = null): String? = runCatching {
        if (!BoardRoutine.valid(pkg) || pkg == app.packageName ||
            pkg in app.getSharedPreferences("app_drawer_ui", 0).getStringSet("hidden", null).orEmpty()) return null
        val pm = app.packageManager
        @Suppress("DEPRECATION")
        val info = pm.getApplicationInfo(pkg, 0)
        if (!info.enabled || AppRepository.launchIntent(app, pkg)?.component?.packageName != pkg) return null
        val name = pm.getApplicationLabel(info).toString().replace(Regex("[\\p{C}\\s]+"), " ").trim().take(20)
        val folder = AppFolder.detect(AppInfo(name, pkg, null, info.category))
        name.takeIf { it.isNotBlank() && (required == null || folder == required) && folder in setOf(AppFolder.MAP, AppFolder.AUDIO, AppFolder.CAR) }
    }.getOrNull()

    fun action(r: BoardRoutine): String? = when (r.target) {
        BoardRoutine.NEXT -> "换下一张壁纸"
        BoardRoutine.PREVIOUS -> "换上一张壁纸"
        else -> label(r.target)?.let { "打开「" + it + "」" }
    }

    private fun available(r: BoardRoutine) = r.key !in ignored && saved.none { it.time == r.time } &&
        !SceneAssistant.conflicts(r)

    fun progress(): RoutineOffer? {
        if (!learning || SceneAssistant.isPaused()) return null
        return RoutineModel.progress(samples, LocalDate.now()).firstNotNullOfOrNull { match ->
            if (match.days >= 3 && match.days * 4 >= match.total * 3 || !available(match.routine)) null
            else action(match.routine)?.let { RoutineOffer(match, it) }
        }
    }

    fun patterns(): List<RoutineOffer> {
        if (!learning || SceneAssistant.isPaused()) return emptyList()
        return RoutineModel.matches(samples, LocalDate.now()).mapNotNull { match ->
            if (!available(match.routine)) return@mapNotNull null
            action(match.routine)?.let { RoutineOffer(match, it) }
        }
    }

    fun begin(at: LocalDateTime) {
        if (!learning || SceneAssistant.isPaused()) return
        prune()
        val day = BoardDay.at(at)
        if (saved.any { it.time == day.time }) return
        if (window.begin(day, SystemClock.elapsedRealtime(), samples)) {
            hide()
            persist(samples + day)
        }
    }

    fun manualApp(pkg: String) {
        if (pkg.startsWith("@")) return
        manual(pkg)
    }

    fun manualSlide(previous: Boolean) = manual(if (previous) BoardRoutine.PREVIOUS else BoardRoutine.NEXT)

    private fun manual(target: String) {
        scope.launch {
            SceneAssistant.interacted()
            if (!target.startsWith("@")) ManualHabits.opened(target,true)
            if (!learning || SceneAssistant.isPaused()) return@launch
            val day = window.take(SystemClock.elapsedRealtime()) ?: return@launch
            if (day !in samples || !SceneAssistant.mayLearn() || !BoardRoutine.valid(target)) return@launch
            val r = BoardRoutine(day.time, target)
            if (!available(r) || action(r) == null) return@launch
            persist(samples - day + day.copy(target = target))
            // An actual action can complete the third day. Never interrupt the just-opened application.
            hide()
            prepare(day.time, showBubble = false)
        }
    }

    fun prepare(time: SceneTime, showBubble: Boolean) {
        if (!enabled || !learning || current != null || SceneHabits.offered != null) return
        val offer = patterns().firstOrNull { it.routine.time == time } ?: return
        val today = LocalDate.now().toEpochDay()
        fun date(key: String) = prefs.getLong(key, -1L).takeIf { it >= 0 }
        if (!RoutineModel.allowed(today, date("last"), date("shown_" + offer.routine.key))) return
        current = offer
        expiry = scope.launch {
            delay(30 * 60_000L)
            hide()
        }
        if (showBubble) presentOnHome()
    }

    fun presentOnHome() {
        val offer = current ?: return
        if (shownAt >= 0L || !offer.routine.time.includes(LocalDateTime.now()) || !enabled || !learning ||
            SceneAssistant.isPaused() || offer !in patterns()) return
        if (SceneAssistant.showTip(offer)) shown(offer)
    }

    fun shown(offer: RoutineOffer) {
        if (offer != current || shownAt >= 0L) return
        shownAt = SystemClock.elapsedRealtime()
        val day = LocalDate.now().toEpochDay()
        prefs.edit().putLong("last", day).putLong("shown_" + offer.routine.key, day).apply()
    }

    fun visible(offer: RoutineOffer?) {
        visibleOffer = offer
        visibleAt = SystemClock.elapsedRealtime()
    }

    fun voiceOffer(): RoutineOffer? {
        val now = SystemClock.elapsedRealtime()
        return visibleOffer?.takeIf { now - visibleAt in 0L..60_000L }
            ?: current?.takeIf { shownAt >= 0L && now - shownAt in 0L..60_000L }
    }

    fun ignore(offer: RoutineOffer) {
        if (offer == visibleOffer) visibleOffer = null
        if (offer == current) hide()
        ignored = ignored + offer.routine.key
        prefs.edit().putStringSet("board_ignored", ignored).apply()
    }

    fun adopt(offer: RoutineOffer): String {
        if (offer !in patterns()) return "这条建议已失效或已有冲突的规则"
        change(saved + offer.routine)
        ignore(offer)
        return "已设置，下次在这个时段上车会自动" + offer.action
    }

    fun remove(routine: BoardRoutine) = change(saved - routine)

    private fun change(next: Set<BoardRoutine>) {
        clear()
        SceneAssistant.interacted()
        saved = next
        prefs.edit().putStringSet("board_saved", next.mapTo(mutableSetOf()) { it.key }).apply()
    }
}
