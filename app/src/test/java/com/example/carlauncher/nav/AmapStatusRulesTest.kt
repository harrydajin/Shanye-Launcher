package com.example.carlauncher.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmapStatusRulesTest {

    private fun lane(advised: Boolean = true) = NavLane(number = 1, icon = 1, advised = advised)

    @Test
    fun navStale_exitsAfter6sWithoutState15() {
        val t = 1_000_000L
        val nav = NavState(
            active = true,
            turnRoad = "泽州路",
            lastFrameAt = t,
            amapState = 40,
            amapStateAt = t + 5_000L
        )
        assertTrue(AmapStatusRules.prune(nav, t + 5_000L).active)
        val gone = AmapStatusRules.prune(nav, t + 6_001L)
        assertFalse(gone.active)
        assertFalse(gone.cruising)
    }

    @Test
    fun navStale_graceWhen10019StillNavigating() {
        val t = 1_000_000L
        val nav = NavState(
            active = true,
            turnRoad = "泽州路",
            turnDistanceM = 300,
            lastFrameAt = t,
            amapState = 15,
            amapStateAt = t + 8_000L
        )
        // 10 秒无 10001，但 10019 刚确认仍在导航：保持导航态
        assertTrue(AmapStatusRules.prune(nav, t + 10_000L).active)
        // 超过 30 秒断流上限后退出
        assertFalse(AmapStatusRules.prune(nav, t + 30_001L).active)
    }

    @Test
    fun cruise_expiresAfter12sAndKeepsRoadWhileFresh() {
        val t = 1_000_000L
        val cruise = NavState(
            cruising = true,
            road = "迎宾街",
            curSpeed = 42,
            limitedSpeed = 50,
            lastFrameAt = t,
            rawText = "10001"
        )
        val kept = AmapStatusRules.prune(cruise, t + 11_000L)
        assertTrue(kept.cruising)
        assertEquals("迎宾街", kept.road)
        val gone = AmapStatusRules.prune(cruise, t + 12_001L)
        assertFalse(gone.cruising)
        assertEquals("", gone.road)
    }

    @Test
    fun laneKeepalive_sameSegment5min_changeClearsImmediately() {
        val t = 1_000_000L
        val nav = NavState(
            active = true,
            turnRoad = "泽州路",
            lanes = listOf(lane()),
            lanesAt = t,
            lanesRoad = "泽州路",
            lastFrameAt = t + 299_000L,
            amapState = 15,
            amapStateAt = t + 299_000L
        )
        // 4 分 59 秒仍在同一引导段：车道保留（实车 13012 约 2~3 帧/分钟）
        val same = AmapStatusRules.prune(nav, t + 299_000L)
        assertTrue(same.lanes.isNotEmpty())
        // 超过 5 分钟：清空
        val expired = AmapStatusRules.prune(nav.copy(lastFrameAt = t + 301_000L, amapStateAt = t + 301_000L), t + 301_000L)
        assertTrue(expired.lanes.isEmpty())

        // 换 NEXT_ROAD_NAME：即使刚收到也立即清空
        val changed = nav.copy(turnRoad = "迎宾街", lastFrameAt = t + 10_000L, amapStateAt = t + 10_000L)
        val after = AmapStatusRules.prune(changed, t + 10_000L)
        assertTrue(after.lanes.isEmpty())
    }

    @Test
    fun laneKeepalive_cruiseUses120sIdleTtl() {
        val t = 1_000_000L
        val cruise = NavState(
            cruising = true,
            road = "迎宾街",
            lanes = listOf(lane()),
            lanesAt = t,
            lastFrameAt = t + 119_000L
        )
        assertTrue(AmapStatusRules.prune(cruise, t + 119_000L).lanes.isNotEmpty())
        val expired = AmapStatusRules.prune(cruise.copy(lastFrameAt = t + 121_000L), t + 121_000L)
        assertTrue(expired.lanes.isEmpty())
    }

    @Test
    fun cruiseFrameDetectionAndIconNormalization() {
        assertTrue(AmapStatusRules.isCruiseFrame(0, 0, 0, 0, 0))
        assertFalse(AmapStatusRules.isCruiseFrame(0, 0, 3, 0, 0))
        assertFalse(AmapStatusRules.isCruiseFrame(1200, 60, 1, 120, 1200))
        assertEquals(4, AmapStatusRules.icon(65))
        assertEquals(5, AmapStatusRules.icon(66))
        assertEquals(9, AmapStatusRules.icon(15))
    }
}