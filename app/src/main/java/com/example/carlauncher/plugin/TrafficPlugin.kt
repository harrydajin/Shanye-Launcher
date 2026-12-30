package com.example.carlauncher.plugin

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.carlauncher.nav.NavApp
import com.example.carlauncher.nav.NavEngine
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.nav.NavText
import com.example.carlauncher.nav.RoadCongestion
import com.example.carlauncher.nav.TrafficAccess
import com.example.carlauncher.nav.TrafficLightColor
import com.example.carlauncher.nav.TrafficRepo
import com.example.carlauncher.nav.TrafficState
import org.json.JSONObject

/**
 * 内置「路况红绿灯」插件：把默认导航应用后台运行时采集到的红绿灯倒计时、
 * 沿途路况与信号灯数量，通过 CardPlugins v3 协议送到灵动岛。
 *
 * - 插件页卡片：完整信息（当前灯色/倒计时、沿途拥堵、剩余里程、道路、来源）
 * - 常驻胶囊位：收起态/媒体态优先显示「红灯 28秒」，其次「路况 拥堵」
 * - 点击卡片或常驻位：拉起桌面当前默认导航应用（NavEngine.current）
 *
 * 数据源跟随默认导航：高德车机版走标准广播（免 Root）；百度地图汽车版走
 * LBSApiService 桥接（需 Root 授权，仅导航中提供，含后台导航）。默认导航为
 * 其它未接入应用，或百度缺少授权/服务不可用时，卡片如实提示，不拿别家数据冒充。
 */
object TrafficPlugin {
    const val PKG = "com.example.carlauncher.traffic"
    const val CARD_ID = "traffic"
    const val KEY = "$PKG/$CARD_ID"
    private const val TAG = "TrafficPlugin"
    private const val MANIFEST_VERSION = "1.1"
    private const val ACTIVE_TICK_MS = 1_000L
    private const val IDLE_TICK_MS = 30_000L

    // 延迟初始化：buildCard 是纯数据构造，JVM 单测直接调用时不需要主线程 Looper
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var appCtx: Context? = null
    private var started = false

    private val tick = object : Runnable {
        override fun run() {
            val ctx = appCtx ?: return
            val now = System.currentTimeMillis()
            TrafficRepo.prune(now)
            runCatching { push(now) }.onFailure { Log.w(TAG, "插件数据推送失败", it) }
            handler.removeCallbacks(this)
            handler.postDelayed(this, if (TrafficRepo.hasVisualData(now)) ACTIVE_TICK_MS else IDLE_TICK_MS)
        }
    }

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        if (started) return
        started = true
        registerManifest()
        NavEngine.current(app)?.let { TrafficRepo.setDefaultSource(it.id, it.label) }
        TrafficRepo.addListener {
            handler.removeCallbacks(tick)
            handler.post(tick)
        }
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private fun registerManifest() {
        runCatching {
            val manifest = JSONObject().apply {
                put("protocol", 3)
                put("name", "路况红绿灯")
                put("version", MANIFEST_VERSION)
                put("cards", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", CARD_ID)
                        put("title", "路口路况")
                        put("hint", "默认导航后台运行时显示红绿灯倒计时与沿途路况；高德免 Root，百度需 Root 授权且仅导航中可用")
                        put("w", 3)
                        put("h", 2)
                        put("ttl", 60)
                    })
                })
            }.toString()
            CardPlugins.registerInternal(PKG, manifest)
        }.onFailure { Log.w(TAG, "内置路况插件注册失败", it) }
    }

    /** 插件页卡片、灵动岛常驻位或桌面插件卡被点击：拉起当前默认导航应用。 */
    fun openCard(ctx: Context, cardId: String? = null): Boolean {
        Log.i(TAG, "打开默认导航（card=${cardId ?: CARD_ID}）")
        return NavEngine.open(ctx)
    }

    private fun push(now: Long) {
        val o = buildCard(now)
        CardPlugins.pushInternalData(PKG, o.toString())
    }

    internal fun buildCard(now: Long): JSONObject {
        val snap = TrafficRepo.pruned(now)
        val light = snap.light.takeIf { it.fresh(now) }
        val road = snap.road.takeIf { it.fresh(now) }
        val remain = snap.remainLights.takeIf { snap.remainLightsFresh(now) && it >= 0 }
        val nav = NavStateRepo.state.value
        val sourceId = snap.sourceId
        val sourceLabel = snap.sourceLabel.ifBlank { "默认导航" }
        val supported = sourceId == NavApp.AMAP_AUTO.id || sourceId == NavApp.BAIDU_AUTO.id
        val unavailable = snap.access == TrafficAccess.UNAVAILABLE

        val color = light?.color ?: TrafficLightColor.NONE
        val seconds = light?.secondsAt(now) ?: -1
        val lightLabel = color.label
        val lightValue = when {
            light == null -> ""
            seconds >= 0 -> "$lightLabel ${seconds}秒"
            else -> lightLabel
        }
        val congestion = road?.congestion ?: RoadCongestion.UNKNOWN

        val detail = ArrayList<String>()
        if (road != null && congestion != RoadCongestion.UNKNOWN) {
            val meters = when (congestion) {
                RoadCongestion.SLOW -> road.slowMeters
                RoadCongestion.CONGESTED, RoadCongestion.SEVERE -> road.congestedMeters
                RoadCongestion.CLEAR -> road.totalMeters
                else -> -1
            }
            detail += "沿途${congestion.label}" + if (meters > 0) " ${fmtMeters(meters)}" else ""
        }
        if (nav.active) {
            val remaining = NavText.remaining(nav)
            if (remaining.isNotBlank()) detail += remaining
            val roadName = nav.road.ifBlank { nav.turnRoad }
            if (roadName.isNotBlank()) detail += roadName.take(18)
        }
        if (remain != null && remain > 0) detail += "前方${remain}个红绿灯"
        if (light != null && light.waitRound > 1) detail += "等待第${light.waitRound}轮"

        val dataValue = when {
            lightValue.isNotBlank() -> lightValue
            congestion != RoadCongestion.UNKNOWN -> "沿途${congestion.label}"
            nav.active -> "导航中"
            else -> ""
        }
        val value = if (unavailable) "无法获取" else dataValue
        val subtitle = when {
            unavailable -> snap.accessMessage.ifBlank { "缺少授权或权限" }
            detail.isNotEmpty() -> detail.joinToString(" · ")
            dataValue.isNotBlank() -> sourceLabel
            snap.access == TrafficAccess.CONNECTING && supported -> "正在连接百度导航"
            snap.access == TrafficAccess.WAITING_NAV && sourceId == NavApp.BAIDU_AUTO.id -> "等待百度导航"
            supported -> "等待导航数据"
            sourceId.isNotBlank() -> "默认导航 $sourceLabel · 暂未接入实时红绿灯"
            else -> "等待导航数据"
        }
        val badge = if (!unavailable && value.isNotBlank()) sourceBadge(sourceId, sourceLabel) else ""
        val accent = if (unavailable) "#64748B" else when {
            light != null -> when (color) {
                TrafficLightColor.RED -> "#EF4444"
                TrafficLightColor.GREEN -> "#22C55E"
                TrafficLightColor.YELLOW -> "#F59E0B"
                else -> "#38BDF8"
            }
            congestion != RoadCongestion.UNKNOWN -> when (congestion) {
                RoadCongestion.CLEAR -> "#22C55E"
                RoadCongestion.SLOW -> "#F59E0B"
                RoadCongestion.CONGESTED, RoadCongestion.SEVERE -> "#EF4444"
                else -> "#38BDF8"
            }
            else -> "#38BDF8"
        }

        return JSONObject().apply {
            put("id", CARD_ID)
            put("value", value)
            put("subtitle", subtitle)
            put("badge", badge)
            put("color", accent)
            val pin = if (unavailable) null else buildPinned(light, color, seconds, congestion, remain)
            if (pin != null) put("pinned", pin)
        }
    }

    private fun buildPinned(
        light: com.example.carlauncher.nav.TrafficLightSnapshot?,
        color: TrafficLightColor,
        seconds: Int,
        congestion: RoadCongestion,
        remain: Int?
    ): JSONObject? {
        val title: String
        val value: String
        when {
            light != null -> {
                if (seconds >= 0) {
                    title = color.label.ifBlank { "红绿灯" }
                    value = "${seconds.coerceAtLeast(0)}秒"
                } else {
                    title = "红绿灯"
                    value = color.label.ifBlank { "信号" }
                }
            }
            congestion != RoadCongestion.UNKNOWN -> {
                title = "路况"
                value = congestion.label
            }
            remain != null && remain > 0 -> {
                title = "红绿灯"
                value = "${remain}个"
            }
            else -> return null
        }
        if (title.isBlank() || value.isBlank()) return null
        return JSONObject().apply {
            put("title", title)
            put("value", value)
        }
    }

    private fun sourceBadge(sourceId: String, sourceLabel: String): String = when (sourceId) {
        NavApp.AMAP_AUTO.id -> "高德"
        NavApp.BAIDU_AUTO.id -> "百度"
        NavApp.TENCENT.id -> "腾讯"
        else -> sourceLabel.take(4)
    }

    private fun fmtMeters(m: Int): String =
        if (m >= 1000) String.format(java.util.Locale.US, "%.1fkm", m / 1000.0) else "${m}m"
}