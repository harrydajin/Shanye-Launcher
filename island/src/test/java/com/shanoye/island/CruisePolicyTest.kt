package com.shanoye.island

import org.junit.Test
import org.junit.Assert.*

class CruisePolicyTest {
    private val base = IslandNav(amapBg = true, cruising = true, road = "迎宾街")
    private val now = 20_000L

    @Test fun disabledDoesNotAffectGuidanceOrShowBackgroundTraffic() {
        val withLight = base.copy(trafficColor = "green", trafficUpdatedAt = now)
        assertEquals(IslandNav(), CruisePolicy.forDisplay(withLight, false, now))
        val active = withLight.copy(active = true, cruising = false)
        assertSame(active, CruisePolicy.forDisplay(active, false, now))
        assertFalse(CruisePolicy.hasInfo(base, now, null))
        assertTrue(CruisePolicy.hasInfo(withLight, now, null))
        assertTrue(CruisePolicy.hasInfo(base, now, 24f))
        assertFalse(CruisePolicy.hasInfo(base.copy(amapBg = false), now, 24f))
        assertEquals("", NavMidLogic.primaryText(base, now))
    }

    @Test fun laneAndLightExpireIndependently() {
        val data = base.copy(lanes = listOf(IslandLane(1, 2, true)), lanesUntil = now + 500,
            trafficColor = "red", trafficUpdatedAt = now, trafficSeconds = -1,
            remainTrafficLights = 5, countUntil = now + 100)
        val displayed = CruisePolicy.forDisplay(data, true, now)
        assertEquals("", displayed.road)
        assertEquals("红灯", NavMidLogic.lightLabel(displayed, now))
        assertNull(NavMidLogic.lightSeconds(displayed, now))
        assertEquals(5, displayed.remainTrafficLights)
        val later = CruisePolicy.forDisplay(data, true, now + 101)
        assertEquals(-1, later.remainTrafficLights)
        assertTrue(later.lanes.single().advised)
        val expired = CruisePolicy.forDisplay(data, true, now + 11000)
        assertFalse(CruisePolicy.hasInfo(expired, now + 11000, null))
    }

    @Test fun mediaRespectsLyricsPreferenceAndUsesPlaybackTime() {
        val song = IslandMedia(available = true, isPlaying = true, receivedAtElapsedMs = 0,
            positionMs = 4000, lyricWindow = listOf(IslandLyricLine(0,"A"), IslandLyricLine(3000,"B")))
        assertEquals("B", CruisePolicy.lyric(song, true))
        assertEquals("", CruisePolicy.lyric(song, false))
        assertEquals("", CruisePolicy.lyric(song.copy(isPlaying = false), true))
    }
}
