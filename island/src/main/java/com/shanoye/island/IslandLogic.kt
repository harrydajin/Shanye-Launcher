package com.shanoye.island

import com.shanoye.uikit.DrivingSamples

/**
 * 灵动岛纯逻辑：不依赖 Android/Compose，便于 JVM 单测直接覆盖。
 */
object IslandGeometry {
    /** 视觉极细边实际绘制尺寸（主轮廓与流光层必须一致） */
    const val EDGE_VISUAL_W_DP = 108f
    const val EDGE_VISUAL_H_DP = 6f

    /** 极细边透明触摸代理热区（保持不变，方便点中） */
    const val EDGE_HOT_W_DP = 128f
    const val EDGE_HOT_PAD_DP = 16f
    const val EDGE_HOT_H_DP = 30f

    /** 防烧屏微位移周期与轨迹（0/0 → 右 1dp → 右下 → 下 0.8dp 循环，不向屏幕外偏移） */
    const val BURN_IN_PERIOD_MS = 180_000L

    fun burnInOffsetDp(step: Int): Pair<Float, Float> = when (((step % 4) + 4) % 4) {
        1 -> 1f to 0f
        2 -> 1f to 0.8f
        3 -> 0f to 0.8f
        else -> 0f to 0f
    }
}

object MediaClock {
    /**
     * 用「时间线快照 + 本地经过时间」推算播放位置。
     * 无有效时长时不伪造总长，只按自然时间前进；暂停时停在快照位置。
     */
    fun extrapolate(
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        receivedAtElapsedMs: Long,
        nowElapsedMs: Long
    ): Long {
        val base = positionMs.coerceAtLeast(0L)
        val p = if (isPlaying) {
            base + (nowElapsedMs - receivedAtElapsedMs).coerceAtLeast(0L)
        } else {
            base
        }
        return if (durationMs > 0L) p.coerceIn(0L, durationMs) else p
    }

    fun fraction(positionMs: Long, durationMs: Long): Float =
        if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /** 按时间轴找当前歌词下标；前奏返回 -1，时间轴乱序/为空时保守返回 -1。 */
    fun activeLyricIndex(lines: List<IslandLyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].atMs <= positionMs) idx = i else break
        }
        return idx
    }

    fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "0:00"
        val total = ms / 1000L
        return "%d:%02d".format(total / 60L, total % 60L)
    }
}

object NavCollapseLogic {
    /** 收起态当前导航或红绿灯/路况信息是否足够展示 */
    fun navHasContent(nav: IslandNav, nowMs: Long = System.currentTimeMillis()): Boolean =
        ((nav.active || nav.cruising) && (nav.turnRoad.isNotBlank() || nav.road.isNotBlank() ||
            nav.remaining.isNotBlank() || nav.destination.isNotBlank())) ||
            TrafficUiLogic.isActive(nav, nowMs)

    /** 「导航+媒体」模式下，有可播放媒体时右侧保留迷你播放条 */
    fun showMiniMedia(
        mode: String,
        nav: IslandNav,
        media: IslandMedia,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean =
        mode == Prefs.NAV_COLLAPSED_BOTH && navHasContent(nav, nowMs) &&
            media.available && media.title.isNotBlank()

    /** 「仅转向提示」模式下，仅在接近路口（有转向道路名且在 600 米内）时临时让位给导航 */
    fun nearTurn(nav: IslandNav): Boolean =
        navHasContent(nav) && nav.turnRoad.isNotBlank() && nav.turnDistanceM in 0..600
}

/** 导航台详细模式底部的附加信息（均可缺省，缺项不占位、不编造） */
data class NavMidDetail(
    val speedKph: Int? = null,
    val speedLimitKph: Int? = null,
    val overLimit: Boolean = false,
    val cameraText: String = "",
    val trafficText: String = "",
    val trafficSegments: List<IslandTrafficSegment> = emptyList()
) {
    val hasSpeed: Boolean get() = speedKph != null || speedLimitKph != null
    val hasAny: Boolean get() = hasSpeed || cameraText.isNotBlank() || trafficText.isNotBlank()
}

internal object VoicePriority {
    fun busy(phase: String) = phase in setOf("waking", "listening", "processing", "preparing", "speaking")
    fun threshold(nearTurn: Boolean, phase: String) = when {
        nearTurn -> 100
        busy(phase) -> 80
        else -> 0
    }

    fun embedded(active: Boolean, quiet: Boolean, nearTurn: Boolean, voice: IslandVoice): Boolean =
        active && (quiet || nearTurn || voice.phase in setOf("waking","listening","processing") ||
            (voice.reply.isNotBlank() && voice.reply.length <= 24))

    fun line(v: IslandVoice): String = when (v.phase) {
        "waking" -> "小野在"
        "listening" -> v.partial.ifBlank { if (v.micReady) "正在听" else "正在开麦" }
        "processing" -> v.progress.ifBlank { v.text.ifBlank { "正在处理" } }
        "preparing","speaking","done" -> v.reply
        else -> ""
    }
}

internal object NavFeedback {
    fun isReceipt(v: IslandVoice): Boolean = if (v.display.isEmpty()) isReceipt(v.phase, v.reply)
        else v.display == com.shanoye.uikit.VoiceDisplay.RECEIPT && v.phase in setOf("preparing","speaking","done")

    const val ENDING = "正在为你结束导航"
    // 仅匹配本地回执，不能将搜索错误、追问或普通 AI 回复一起折叠。
    fun isReceipt(phase: String, reply: String): Boolean =
        (phase == "preparing" || phase == "speaking" || phase == "done") &&
            when (reply.trim().removeSuffix("。")) {
                "已提交路线请求", "已取消选点", "正在结束导航", ENDING, "已结束导航演示" -> true
                else -> false
            }
}

/**
 * 隐藏中间态「导航速览」的纯逻辑：平时无法主动进入，只有高德在后台且仍在导航/巡航时
 * 才由收起态自动进入；用于展示比窄胶囊更完整的转向、剩余路程、红绿灯与路况信息。
 */
object NavMidLogic {
    /** 导航状态下收起态停留多久后自动进入中间态 */
    const val MID_AUTO_DELAY_MS = 5_000L

    fun eligible(
        nav: IslandNav,
        nowMs: Long,
        fullscreen: Boolean = false,
        launcherSettings: Boolean = false
    ): Boolean =
        !fullscreen && !launcherSettings && nav.amapBg &&
            (nav.active || nav.cruising || TrafficUiLogic.isActive(nav, nowMs) ||
                nav.remainTrafficLights >= 0)

    fun modeLabel(nav: IslandNav, nowMs: Long): String = when {
        !eligible(nav, nowMs) -> ""
        nav.active -> "导航中"
        else -> "巡航中"
    }

    /** 结合高德转向编码与下一条道路，生成带方向的动作文案（如“左转进入 泽州路”） */
    fun navTurnText(nav: IslandNav): String {
        val road = nav.turnRoad.trim()
        val action = turnActionLabel(nav.turnIcon)
        if (nav.turnIcon == 10) {
            val exit = nav.roundaboutNum.takeIf { it in 1..20 }
            val head = if (exit != null) "环岛第 $exit 出口" else "进入环岛"
            return if (road.isNotBlank()) "$head · 驶向 $road" else head
        }
        if (road.isNotBlank()) {
            return when (nav.turnIcon) {
                8 -> "掉头"
                9 -> "到达 $road"
                else -> if (action.isNotBlank()) "${action}进入 $road" else "转入 $road"
            }
        }
        return when (nav.turnIcon) {
            9 -> "到达目的地"
            else -> action
        }
    }

    /** 次级引导（下下个动作/道路），仅在导航态且确有数据时显示 */
    fun secondaryGuideText(nav: IslandNav): String {
        if (!nav.active || nav.turnIcon == 9) return ""
        val road = nav.nextNextRoad.trim()
        val action = turnActionLabel(nav.nextNextTurnIcon)
        if (road.isBlank() && action.isBlank()) return ""
        val next = when {
            road.isNotBlank() && action.isNotBlank() -> "${action}进入 $road"
            road.isNotBlank() -> "驶向 $road"
            else -> action
        }
        // 与当前动作完全重复时不再赘述
        val current = navTurnText(nav).trim()
        if (next == current) return ""
        return "随后 $next"
    }

    /** 当前道路行（顶部副标题里只出现一次，底部不再重复） */
    fun currentRoadText(nav: IslandNav): String {
        if (!nav.active) return ""
        val cur = nav.road.substringBefore(" → ").trim()
        if (cur.isBlank() || cur == nav.turnRoad.trim()) return ""
        return "当前 $cur"
    }

    fun primaryText(nav: IslandNav, nowMs: Long): String {
        if (nav.active) {
            val turn = navTurnText(nav)
            if (turn.isNotBlank()) return turn
            return when {
                nav.road.isNotBlank() -> "沿 ${nav.road} 行驶"
                nav.remaining.isNotBlank() -> "继续导航"
                else -> "导航中"
            }
        }
        // 巡航态：优先展示当前道路；没有路名时退回沿途路况/信号灯数
        val curRoad = nav.road.substringBefore(" → ").trim()
        if (curRoad.isNotBlank()) return "沿 $curRoad 巡航"
        val road = TrafficUiLogic.roadDistanceText(nav, nowMs)
        if (road.isNotBlank()) return road
        if (nav.remainTrafficLights > 0) return "前方 ${nav.remainTrafficLights} 个红绿灯"
        return "高德巡航中"
    }

    fun secondaryText(nav: IslandNav, nowMs: Long): String {
        if (!eligible(nav, nowMs)) return ""
        if (!nav.active) return ""
        val parts = ArrayList<String>()
        if (nav.remaining.isNotBlank()) parts += nav.remaining
        val dest = nav.destination.trim()
        if (dest.isNotBlank() && dest != nav.turnRoad.trim()) parts += "前往 $dest"
        return parts.distinct().joinToString(" · ")
    }

    fun lightsText(nav: IslandNav): String {
        if (nav.remainTrafficLights < 0) return ""
        return if (nav.remainTrafficLights == 0) "前方无红绿灯" else "前方 ${nav.remainTrafficLights} 个红绿灯"
    }

    /**
     * 底部补充信息行：只保留尚未在页面上展示的独有信息（沿途路况、信号灯数、等待轮次）。
     * 当前道路已在顶部副标题、红绿灯已在右侧药丸，这里不再重复；
     * 没有补充信息时整行隐藏，不用“点击展开完整面板”之类的废话占位。
     */
    fun trafficLine(nav: IslandNav, nowMs: Long): String {
        if (!eligible(nav, nowMs)) return ""
        val parts = ArrayList<String>()
        val primary = primaryText(nav, nowMs)
        if (TrafficUiLogic.isActive(nav, nowMs)) {
            val road = TrafficUiLogic.roadDistanceText(nav, nowMs)
            if (road.isNotBlank() && road != primary) parts += road
        }
        val lights = lightsText(nav)
        if (lights.isNotBlank() && lights != primary) parts += lights
        if (TrafficUiLogic.lightFresh(nav, nowMs) && nav.trafficWaitRound > 1) {
            parts += "等待第${nav.trafficWaitRound}轮"
        }
        return parts.distinct().joinToString(" · ")
    }

    fun arrival(nav: IslandNav, nowMs: Long): String? {
        if (!nav.active || nav.routeRemainSeconds !in 1..259200) return null
        val now = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
        val day = now.get(java.util.Calendar.DAY_OF_YEAR)
        now.add(java.util.Calendar.SECOND, nav.routeRemainSeconds)
        val pattern = if (now.get(java.util.Calendar.DAY_OF_YEAR) == day) "HH:mm" else "M/d HH:mm"
        return java.text.SimpleDateFormat(pattern, java.util.Locale.CHINA).format(now.time)
    }

    fun distanceText(nav: IslandNav): String =
        if (nav.active && nav.turnDistanceM > 0) fmtNavDist(nav.turnDistanceM) else ""

    fun lightSeconds(nav: IslandNav, nowMs: Long): Int? {
        if (!TrafficUiLogic.lightFresh(nav, nowMs)) return null
        return TrafficUiLogic.secondsLeft(nav, nowMs).takeIf { it >= 0 }
    }

    fun lightLabel(nav: IslandNav, nowMs: Long): String =
        if (TrafficUiLogic.lightFresh(nav, nowMs)) TrafficUiLogic.colorLabel(nav.trafficColor) else ""

    fun lightVisible(nav: IslandNav, nowMs: Long): Boolean = TrafficUiLogic.lightFresh(nav, nowMs)

    /**
     * 详细模式底部信息：车速优先取车况桥实时车速，缺失时回退高德 CUR_SPEED；
     * 限速/电子眼只在导航态使用高德 10001 数据，过期/缺失自动隐藏。
     */
    fun detailInfo(nav: IslandNav, nowMs: Long, carSpeedKph: Float? = null): NavMidDetail {
        val driving = nav.active || nav.cruising
        val at = nav.measurementAt
        // 老桌面没有采样时间，沿用其清理策略。
        val measurementFresh = driving && (at == 0L || DrivingSamples.fresh(at, nowMs, DrivingSamples.ROAD_MS))
        val speedFresh = driving && (at == 0L || DrivingSamples.fresh(at, nowMs, DrivingSamples.SPEED_MS))
        val carSpeed = carSpeedKph?.takeIf { it.isFinite() && it in 0f..300f }?.toInt()
        val speed = carSpeed ?: nav.curSpeed.takeIf { speedFresh && it in 0..300 }
        val limit = nav.limitedSpeed.takeIf { measurementFresh && it in 5..300 }
        val over = speed != null && limit != null && speed > limit
        val camera = if (measurementFresh && nav.cameraDist >= 0) {
            val kind = when (nav.cameraType) {
                1015 -> "测速"
                1017 -> "监控"
                else -> "电子眼"
            }
            buildString {
                append(kind)
                val dist = TrafficUiLogic.formatMeters(nav.cameraDist)
                if (dist.isNotBlank()) append(' ').append(dist)
                val camLimit = nav.cameraSpeed.takeIf { it in 20..300 }
                if (camLimit != null) append(" · 限 ").append(camLimit)
            }
        } else ""
        val roadFresh = TrafficUiLogic.roadFresh(nav, nowMs)
        val traffic = if (roadFresh) TrafficUiLogic.roadDistanceText(nav, nowMs) else ""
        val segments = if (roadFresh) {
            nav.trafficSegments
                .filter { it.distanceM > 0 && it.congestion in TRAFFIC_SEG_WIRE }
                .take(16)
        } else emptyList()
        return NavMidDetail(
            // 有效零速阻止回退到地图旧值，但停车时沿用原来隐藏速度徽标的约定。
            speedKph = speed?.takeIf { it > 0 },
            speedLimitKph = limit,
            overLimit = over,
            cameraText = camera,
            trafficText = traffic,
            trafficSegments = segments
        )
    }

    private val TRAFFIC_SEG_WIRE = setOf("clear", "slow", "congested", "severe")
}

/**
 * 红绿灯/沿途路况的灵动岛展示规则（纯逻辑，JVM 单测直接覆盖）。
 *
 * 主机每秒下发快照与 trafficUpdatedAt，灵动岛本地按墙钟 1Hz 倒推剩余秒数；
 * 超过有效期自动隐藏，避免地图停发后残留“红灯 3 秒”之类的旧路口数据。
 */
object TrafficUiLogic {
    const val LIGHT_FRESH_MS = 10_000L
    const val ROAD_FRESH_MS = 12_000L
    const val SUB_MAX_ACTIVE = 40
    const val SUB_MAX_PLAIN = 28

    fun lightFresh(nav: IslandNav, nowMs: Long): Boolean {
        if (nav.trafficColor.isBlank() || nav.trafficUpdatedAt <= 0L) return false
        val age = nowMs - nav.trafficUpdatedAt
        // 倒计时到零最多保留一秒。缺少下一帧时撤掉过期灯色，不猜测红绿灯变化。
        return age in 0..LIGHT_FRESH_MS &&
            (nav.trafficSeconds < 0 || age / 1000L <= nav.trafficSeconds)
    }

    fun roadFresh(nav: IslandNav, nowMs: Long): Boolean {
        if (nav.trafficCongestion.isBlank() || nav.trafficRoadUpdatedAt <= 0L) return false
        val age = nowMs - nav.trafficRoadUpdatedAt
        return age in 0..ROAD_FRESH_MS
    }

    fun isActive(nav: IslandNav, nowMs: Long): Boolean = lightFresh(nav, nowMs) || roadFresh(nav, nowMs)

    fun secondsLeft(nav: IslandNav, nowMs: Long): Int {
        if (!lightFresh(nav, nowMs)) return -1
        if (nav.trafficSeconds < 0) return -1
        val elapsed = ((nowMs - nav.trafficUpdatedAt).coerceAtLeast(0L) / 1000L).toInt()
        return (nav.trafficSeconds - elapsed).coerceAtLeast(0)
    }

    fun colorLabel(wire: String): String = when (wire.trim().lowercase()) {
        "red" -> "红灯"
        "green" -> "绿灯"
        "yellow" -> "黄灯"
        "unknown" -> "红绿灯"
        else -> ""
    }

    /** 圆形图标底色（ARGB），未知/空返回 0 表示沿用主题强调色 */
    fun colorArgb(wire: String): Long = when (wire.trim().lowercase()) {
        "red" -> 0xFFEF4444L
        "green" -> 0xFF22C55EL
        "yellow" -> 0xFFF59E0BL
        "unknown" -> 0xFF38BDF8L
        else -> 0L
    }

    fun congestionLabel(wire: String): String = when (wire.trim().lowercase()) {
        "clear" -> "畅通"
        "slow" -> "缓行"
        "congested" -> "拥堵"
        "severe" -> "严重拥堵"
        else -> ""
    }

    private fun congestionMeters(nav: IslandNav): Int = when (nav.trafficCongestion.trim().lowercase()) {
        "slow" -> nav.trafficSlowMeters
        "clear" -> nav.trafficTotalMeters
        else -> nav.trafficCongestedMeters
    }

    fun formatMeters(m: Int): String = when {
        m <= 0 -> ""
        m >= 1000 -> String.format(java.util.Locale.US, "%.1fkm", m / 1000.0)
        else -> "${m}m"
    }

    fun lightText(nav: IslandNav, nowMs: Long): String {
        if (!lightFresh(nav, nowMs)) return ""
        val label = colorLabel(nav.trafficColor)
        if (label.isBlank()) return ""
        val sec = secondsLeft(nav, nowMs)
        return if (sec >= 0) "$label ${sec}秒" else label
    }

    fun roadText(nav: IslandNav, nowMs: Long): String {
        if (!roadFresh(nav, nowMs)) return ""
        val label = congestionLabel(nav.trafficCongestion)
        return if (label.isBlank()) "" else "沿途$label"
    }

    fun roadDistanceText(nav: IslandNav, nowMs: Long): String {
        val base = roadText(nav, nowMs)
        if (base.isBlank()) return ""
        val dist = formatMeters(congestionMeters(nav))
        return if (dist.isNotBlank()) "$base $dist" else base
    }

    /** 收起态主标题：有导航时保留转向/道路，纯路况时显示当前灯色倒计时或沿途拥堵 */
    fun primaryText(nav: IslandNav, nowMs: Long): String =
        listOf(lightText(nav, nowMs), roadDistanceText(nav, nowMs)).firstOrNull { it.isNotBlank() }.orEmpty()

    /** 收起态副标题：灯色倒计时 + 沿途路况 + 剩余里程 + 前方信号灯数 + 等待轮次 + 目的地 */
    fun compactSubText(nav: IslandNav, nowMs: Long, maxLen: Int = -1): String {
        val parts = ArrayList<String>()
        val active = isActive(nav, nowMs)
        val light = if (active) lightText(nav, nowMs) else ""
        val road = if (active) roadDistanceText(nav, nowMs) else ""
        val pureTraffic = active && !(nav.active && (nav.turnRoad.isNotBlank() || nav.road.isNotBlank() ||
            nav.remaining.isNotBlank() || nav.destination.isNotBlank()))
        if (active) {
            if (light.isNotBlank()) parts += light
            if (road.isNotBlank()) parts += road
            if (pureTraffic) {
                // 纯路况态的主标题已经是第一项，副标题只放其余信息
                if (parts.isNotEmpty()) parts.removeAt(0)
            }
        }
        if (nav.active && nav.remaining.isNotBlank()) parts += nav.remaining
        if (active) {
            if (nav.remainTrafficLights > 0) parts += "前方${nav.remainTrafficLights}个红绿灯"
            if (light.isNotBlank() && nav.trafficWaitRound > 1) parts += "等待第${nav.trafficWaitRound}轮"
        }
        if (nav.active && nav.destination.isNotBlank()) parts += nav.destination
        val limit = if (maxLen > 0) maxLen else if (active) SUB_MAX_ACTIVE else SUB_MAX_PLAIN
        return joinWholeParts(parts.filter { it.isNotBlank() }.distinct(), limit)
    }

    /**
     * 按“整段”拼接到长度上限：超预算的尾部项整项舍弃，绝不把“3.2 公里”之类截成半截。
     * 低优先级信息（等待轮次、目的地等）留给展开页/插件卡片展示。
     */
    private fun joinWholeParts(parts: List<String>, limit: Int): String {
        val sb = StringBuilder()
        for (p in parts) {
            val add = if (sb.isEmpty()) p else " · $p"
            if (sb.length + add.length > limit) {
                if (sb.isEmpty()) return p.take(limit)
                break
            }
            sb.append(add)
        }
        return sb.toString()
    }

    /** 供 LaunchedEffect 判断是否需要触发重组：秒数变化或新鲜度变化时返回新 key */
    fun tickKey(nav: IslandNav, nowMs: Long): String =
        "${lightFresh(nav, nowMs)}:${secondsLeft(nav, nowMs)}:${roadFresh(nav, nowMs)}"
}

/** 临时活动队列的优先级淘汰规则 */
object ActivityArbiter {
    data class Entry(
        val key: String,
        val priority: Int,
        val createdAt: Long
    )

    /** 队列已满需要让位时：优先淘汰优先级最低的，其次是最早创建的 */
    fun evictionIndex(entries: List<Entry>): Int {
        if (entries.isEmpty()) return -1
        return entries.indices.minWithOrNull(
            compareBy<Int> { entries[it].priority }.thenBy { entries[it].createdAt }
        ) ?: 0
    }
}

/** 收起态媒体宽度迟滞：避免逐句歌词切换时胶囊宽度频繁伸缩，同时保留长句完整展示。 */
object MediaWidthGate {
    const val HYSTERESIS_DP = 20f
    const val STABLE_MS = 260L

    fun shouldUpdate(currentDp: Float, candidateDp: Float): Boolean =
        kotlin.math.abs(candidateDp - currentDp) >= HYSTERESIS_DP
}

/**
 * 展开面板尺寸策略：
 * - 面板宽度按屏幕宽度留边后限幅到 640dp；
 * - 概览收紧到 264dp，其他页面保持 304dp（小屏按可用高度收敛）；
 * - 语音导航候选按条目数增高，到屏幕可用高度后再内部滚动，字号始终不变。
 */
object PanelLayout {
    const val EXPANDED_W_DP = 640f
    const val EXPANDED_H_DP = 304f
    const val OVERVIEW_H_DP = 264f
    /** 隐藏中间态（导航速览）尺寸：比收起胶囊高出一截，又不做成全屏大面板；车道多/文字长时自适应加宽 */
    const val NAV_MID_W_DP = 560f
    const val NAV_MID_MAX_W_DP = 640f
    const val NAV_MID_H_DP = 200f
    const val NAV_MID_DETAIL_H_DP = 246f
    const val HEADER_H_DP = 60f
    const val NAVPICK_HEADER_H_DP = 40f
    const val NAVPICK_ROW_H_DP = 52f
    const val NAVPICK_GAP_DP = 6f
    const val NAVPICK_FOOTER_H_DP = 20f

    fun expandedWidthDp(screenWdp: Float, sideMarginDp: Float = 12f): Float =
        minOf(EXPANDED_W_DP, (screenWdp - sideMarginDp * 2f).coerceAtLeast(320f))

    fun maxExpandedHeightDp(screenHdp: Float, topBottomMarginDp: Float = 8f): Float =
        (screenHdp - topBottomMarginDp).coerceAtLeast(220f)

    fun baseExpandedHeightDp(screenHdp: Float): Float =
        minOf(EXPANDED_H_DP, maxExpandedHeightDp(screenHdp))

    fun overviewHeightDp(screenHdp: Float): Float =
        minOf(OVERVIEW_H_DP, maxExpandedHeightDp(screenHdp))

    /** 先留足转向、距离和倒计时的空间。车道按整组展示，避免截掉一边后误读位置。 */
    fun guidanceLaneWidth(width: Float, count: Int, arrow: Float, signal: Float): Float {
        if (count <= 0) return 0f
        val turnSpace = if (arrow > 0f) arrow + 8f else 0f
        val lightSpace = if (signal > 0f) signal + (if (width < 425f) 8f else 14f) else 0f
        val available = width - turnSpace - lightSpace - 8f - 108f
        val target = minOf(navMidLaneWidthDp(count), width * (if (signal > 0f) .36f else .46f), available)
        return if (target >= count * 14f) target else 0f
    }

    /** 车道块宽度：少车道收窄把空间让给文字，多车道加宽到上限后内部等比缩小 */
    fun navMidLaneWidthDp(laneCount: Int): Float {
        if (laneCount <= 0) return 0f
        return (laneCount * 43f).coerceAtMost(225f)
    }

    /**
     * 导航态面板宽度：在 560~640dp 之间按车道数量和主/次文案长度自适应。
     * 4 车道 + 常规文案保持原来的 560dp；长路名、多车道才向右扩展，避免文字被压成省略号。
     */
    fun navMidWidthDp(
        screenWdp: Float,
        laneCount: Int = 4,
        primaryText: String = "",
        secondaryText: String = ""
    ): Float {
        val maxAllowed = minOf(NAV_MID_MAX_W_DP, (screenWdp - 48f).coerceAtLeast(360f))
        val minBase = minOf(NAV_MID_W_DP, maxAllowed)
        val laneW = navMidLaneWidthDp(laneCount)
        val primaryNeed = (weightedTextWidthDp(primaryText, 17f) / 2f).coerceIn(168f, 225f)
        val secondaryNeed = weightedTextWidthDp(secondaryText, 12.5f) + 126f
        // 始终给信号灯预留宽度，避免每次灯态变化时面板左右跳动。
        val fixed = 30f + (if (laneW > 0f) laneW + 8f else 0f) + 52f + 8f + 14f + 80f
        val contentNeed = fixed + primaryNeed
        return maxOf(minBase, minOf(maxAllowed, maxOf(contentNeed, secondaryNeed)))
    }

    private fun weightedTextWidthDp(text: String, fontSizeSp: Float): Float {
        if (text.isEmpty()) return 0f
        var units = 0f
        for (ch in text) {
            units += when {
                ch == ' ' -> 0.35f
                ch.code <= 0x7F -> 0.58f
                else -> 1f
            }
        }
        return units * fontSizeSp
    }

    fun navMidHeightDp(
        screenHdp: Float,
        topBottomMarginDp: Float = 80f,
        detailed: Boolean = false
    ): Float {
        val base = if (detailed) NAV_MID_DETAIL_H_DP else NAV_MID_H_DP
        val minH = if (detailed) 176f else 132f
        return minOf(base, (screenHdp - topBottomMarginDp).coerceAtLeast(minH))
    }

    fun navPickHeightDp(itemCount: Int, baseH: Float, maxH: Float): Float {
        val n = itemCount.coerceAtLeast(1)
        val listH = n * NAVPICK_ROW_H_DP + (n - 1) * NAVPICK_GAP_DP
        val contentH = NAVPICK_HEADER_H_DP + NAVPICK_GAP_DP + listH + NAVPICK_FOOTER_H_DP
        return (HEADER_H_DP + contentH).coerceIn(baseH, maxOf(baseH, maxH))
    }
}

/** 自动收起页面策略与临时锁定 */
object AutoCollapseLogic {
    fun pageKeepsOpen(policy: String, tabKey: String, navPickOpen: Boolean): Boolean {
        // 导航候选有独立的 10 秒超时，始终遵循自动收起秒数，不受常驻页策略影响
        if (navPickOpen) return false
        return when (policy) {
            Prefs.COLLAPSE_MEDIA -> tabKey == "media"
            Prefs.COLLAPSE_CONTENT -> tabKey == "media" || tabKey == "plugins"
            else -> false
        }
    }

    fun shouldKeepOpen(
        pinned: Boolean,
        tempLocked: Boolean,
        policy: String,
        tabKey: String,
        navPickOpen: Boolean,
        voiceBusy: Boolean
    ): Boolean = pinned || tempLocked || voiceBusy ||
        pageKeepsOpen(policy, tabKey, navPickOpen)
}

/**
 * 展开态半透明玻璃的背景浓度：
 * 收起态（expandProgress=0）保持原样，随展开进度平滑过渡到用户设置的不透明度，
 * 避免展开途中底色跳变或收起胶囊外观被连带改变。
 */
object IslandGlassOpacity {
    fun layerAlpha(expandProgress: Float, opacity: Float): Float {
        val p = expandProgress.coerceIn(0f, 1f)
        val o = opacity.coerceIn(Prefs.MIN_EXPANDED_BG_OPACITY, 1f)
        return 1f - p * (1f - o)
    }
}