package com.example.carlauncher.nav

import org.junit.Assert.*
import org.junit.Test

class AmapFrameReplayTest {
    private val idle = NavState()
    private val first = NavState(active = true, turnRoad = "泽州路", destination = "市医院", lastFrameAt = 3000L)
    private val cruise = NavState(cruising = true, road = "迎宾街", lastFrameAt = 3000L)
    private val advice = listOf(NavLane(1, 3), NavLane(2, 2, true))
    private val frames = AmapLaneFrames()

    @Test fun lanesBeforeFirstFrameAreBoundOnce() {
        assertSame(idle, frames.onLanes(idle, advice, 100, 2800))
        val merged = frames.onRoad(idle, first, 300)
        assertEquals(advice, merged.lanes)
        assertEquals(2800L, merged.lanesAt)
        assertEquals("泽州路", merged.lanesRoad)
        assertTrue(AmapStatusRules.lanesVisible(merged, 3000))
        assertTrue(frames.onRoad(idle, cruise, 310).lanes.isEmpty())
    }

    @Test fun emptyFrameTimeoutCancellationAndClockRollbackInvalidateEarlyLanes() {
        for (delay in listOf(-1L, 751L)) {
            frames.onLanes(idle, advice, 2000, 2800)
            assertTrue(frames.onRoad(idle, first, 2000 + delay).lanes.isEmpty())
        }
        frames.onLanes(idle, advice, 3000, 2800)
        frames.onLanes(idle, emptyList(), 3050, 2850)
        assertTrue(frames.onRoad(idle, first, 3100).lanes.isEmpty())
        frames.onLanes(idle, advice, 3200, 2900)
        frames.reset()
        assertTrue(frames.onRoad(idle, first, 3300).lanes.isEmpty())
    }

    @Test fun latestPacketWinsAndNeverLeaksBetweenModesOrRoads() {
        frames.onLanes(idle, advice.take(1), 10, 2000)
        frames.onLanes(idle, advice, 20, 2200)
        val c = frames.onRoad(idle, cruise, 110)
        assertEquals(advice, c.lanes)
        assertTrue(frames.onRoad(c, c.copy(road = "人民路"), 112).lanes.isEmpty())
        val n = frames.onRoad(c, c.copy(active = true, cruising = false), 115)
        assertTrue(n.lanes.isEmpty())
        val active = frames.onLanes(first, advice, 116, 3070)
        assertEquals(advice, frames.onRoad(active, active.copy(turnDistanceM = 76), 120).lanes)
        assertTrue(frames.onRoad(active, active.copy(turnRoad = "建设路"), 130).lanes.isEmpty())
        assertTrue(frames.onRoad(active, active.copy(destination = "火车站"), 131).lanes.isEmpty())
        assertTrue(frames.onRoad(active, active.copy(active = false, cruising = true), 140).lanes.isEmpty())
        assertTrue(frames.onLanes(active, emptyList(), 145, 3100).lanes.isEmpty())
    }

    @Test fun roundaboutDoesNotChangeExitOnPartialFramesOrCarryItIntoNextTurn() {
        val ring = first.copy(turnIcon = 10, roundaboutNum = 3, turnDistanceM = 200)
        with(AmapStatusRules) {
            assertEquals(3, roundaboutExit(3, 2))
            assertEquals(2, roundaboutExit(-1, 2))
            assertEquals(-1, roundaboutExit(0, 21))
            val icon = turnIcon(ring, 0, "泽州路", "")
            assertEquals(10, icon)
            assertEquals(3, exitForTurn(ring, icon, -1, "泽州路", 160, ""))
            assertEquals(2, exitForTurn(ring, 10, 2, "泽州路", 160, ""))
            assertEquals(0, turnIcon(ring, 0, "其他路", ""))
            assertEquals(-1, exitForTurn(ring, 10, -1, "泽州路", 300, ""))
            assertEquals(-1, exitForTurn(ring, 10, -1, "其他路", 150, ""))
            assertEquals(-1, exitForTurn(ring, 2, 3, "泽州路", 150, ""))
        }
    }

    @Test fun duplicateLightWithinOneSecondDoesNotRestartCountdown() {
        val red = TrafficLightSnapshot(TrafficLightColor.RED, 18, direction = 1, updatedAt = 10_000)
        val once = red.accept(red.copy(updatedAt = 10_899))
        assertEquals(17, once.secondsAt(11_000))
        for (packet in listOf(red.copy(color = TrafficLightColor.GREEN), red.copy(seconds = 16),
            red.copy(direction = 2), red.copy(waitRound = 1))) {
            val updated = packet.copy(updatedAt = 10_900)
            assertSame(updated, once.accept(updated))
        }
        assertEquals(11_050L, once.accept(red.copy(updatedAt = 11_050)).updatedAt)
        assertFalse(once.fresh(10_001 + TrafficTtl.LIGHT_MS))
    }
}
