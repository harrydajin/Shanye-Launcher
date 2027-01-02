package com.shanoye.island

/** 巡航仅使用地图实际发来的路口和车辆读数。路名用于桌面判断换路，不是提醒。 */
internal object CruisePolicy {
    private val empty = IslandNav()

    fun forDisplay(input: IslandNav, enabled: Boolean, now: Long): IslandNav {
        if (input.active || input.ending) return input
        if (!enabled || !input.amapBg) return empty
        // 兼容未携带到期时间的旧桌面，仍由旧桌面清理读数。
        val lanes = input.lanes.takeIf { input.lanesUntil == 0L || now < input.lanesUntil }.orEmpty()
        val lights = if (input.countUntil == 0L || now < input.countUntil) input.remainTrafficLights else -1
        return input.copy(road = "", turnRoad = "", lanes = lanes, remainTrafficLights = lights)
    }

    fun hasInfo(nav: IslandNav, now: Long, carSpeed: Float?): Boolean {
        if (!nav.amapBg || nav.active || nav.ending) return false
        return nav.lanes.isNotEmpty() || nav.remainTrafficLights > 0 ||
            TrafficUiLogic.lightText(nav, now).isNotBlank() ||
            NavMidLogic.detailInfo(nav, now, carSpeed.takeIf { nav.cruising }).hasAny
    }

    fun summary(nav: IslandNav, now: Long): String {
        if (nav.lanes.isNotEmpty()) return "前方 ${nav.lanes.size} 条车道"
        if (nav.remainTrafficLights > 0) return NavMidLogic.lightsText(nav)
        val detail = NavMidLogic.detailInfo(nav, now)
        return TrafficUiLogic.lightText(nav, now).ifBlank { detail.cameraText }
            .ifBlank { detail.trafficText }
            .ifBlank { detail.speedLimitKph?.let { "限速 $it km/h" }.orEmpty() }
            .ifBlank { detail.speedKph?.let { "$it km/h" }.orEmpty() }
    }

    fun lyric(media: IslandMedia, enabled: Boolean): String {
        if (!enabled || !media.available || !media.isPlaying) return ""
        val line = MediaClock.activeLyricIndex(media.lyricWindow, media.positionMs)
        return media.lyricWindow.getOrNull(line)?.text?.takeIf { it.isNotBlank() } ?: media.lyric
    }
}
