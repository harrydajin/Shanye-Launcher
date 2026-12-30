package com.example.carlauncher.nav

import org.junit.Assert.*
import org.junit.Test

class AmapEndCheckTest {
    private val start = 57_000L
    private val check = AmapEndCheck(start)

    @Test fun backgroundRoadFirst() {
        assertNull(check.onRoad(start + 99))
        assertEquals(start + 1307, check.onState(9, start + 107))
        for (s in listOf(316, 14, 308, 35, 18, 104, 18, 46, 18)) {
            assertNull(check.onState(s, start + 180))
        }
        assertNull(check.onRoad(start + 207))
        assertFalse(check.ready(start + 1306))
        assertTrue(check.ready(start + 1307))
    }

    @Test fun foregroundStateFirst() {
        check.onState(9, start + 62)
        assertEquals(start + 1360, check.onRoad(start + 160))
        check.onState(40, start + 845)
        assertFalse(check.ready(start + 845))
        assertTrue(check.ready(start + 1360))
    }

    @Test fun noState40Needed() {
        check.onRoad(start + 53)
        assertEquals(start + 1259, check.onState(9, start + 59))
        assertTrue(check.ready(start + 1259))
    }

    @Test fun emptyRoadNameDoesNotInvalidateBroadcast() {
        check.onState(9, start + 67)
        assertEquals(start + 1359, check.onRoad(start + 159))
        assertTrue(check.ready(start + 1359))
    }

    @Test fun singleSignalsNeverSuffice() {
        for (state in listOf(9, 15, 40, 104, 308, 316, -1)) {
            val c = AmapEndCheck(start)
            c.onState(state, start + 80)
            assertFalse(c.ready(start + 2000))
        }
        check.onRoad(start + 10)
        check.onState(40, start + 59)
        assertFalse(check.ready(start + 2000))
    }

    @Test fun frameBetweenSignalsDoesNotConfirm() {
        check.onRoad(start + 30)
        check.onGuidance(start + 42)
        assertNull(check.onState(9, start + 66))
        assertFalse(check.ready(start + 2200))
    }

    @Test fun renewedGuidanceVetoesDuplicateExit() {
        check.onRoad(start + 30)
        check.onState(9, start + 65)
        check.onGuidance(start + 950)
        check.onRoad(start + 1200)
        check.onState(9, start + 1220)
        assertFalse(check.ready(start + 1300))
        assertFalse(check.ready(start + 4800))
    }

    @Test fun state15VetoesExit() {
        check.onRoad(start + 20)
        check.onState(9, start + 100)
        check.onState(15, start + 800)
        assertFalse(check.ready(start + 1800))
    }

    @Test fun rejectsStaleAndUnrelatedEvents() {
        check.onState(9, start - 10)
        assertNull(check.onRoad(start + 90))
        assertNull(check.onState(9, start + 491))
        assertNull(check.onState(9, start + 1490))
        assertNull(check.onRoad(start + 1501))
        assertFalse(check.ready(start + 3000))
    }

    @Test fun pairAndWindowBoundariesAreInclusive() {
        check.onRoad(start + 1100)
        assertEquals(start + 2700, check.onState(9, start + 1500))
        assertTrue(check.ready(start + 2700))
        assertFalse(check.ready(start + 6001))
        assertFalse(check.pending(start - 1))
    }

    @Test fun homeAndReplanWithoutExitSequence() {
        for (code in listOf(51, 4, 14, 40, 108, 107, 104, 18, 46, 5, 6, 47, 103, 15, 16)) {
            assertNull(check.onState(code, start + 110))
        }
        assertFalse(check.ready(start + 3000))
    }
}
