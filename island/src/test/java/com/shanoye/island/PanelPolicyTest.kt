package com.shanoye.island

import org.junit.Assert.*
import org.junit.Test

class PanelPolicyTest {
    @Test fun bothWindowsRequiredAndRetriesAreFinite() {
        assertFalse(PanelPolicy.ready(false, false))
        assertFalse(PanelPolicy.ready(false, true))
        assertFalse(PanelPolicy.ready(true, false))
        assertTrue(PanelPolicy.ready(true, true))
        assertEquals(listOf(350L, 1200L, 3500L), (0..9).mapNotNull { PanelPolicy.retryMs(it) })
    }

    @Test fun noMediaClockWhenNothingVisibleUsesIt() {
        for (expanded in listOf(false, true)) {
            assertEquals(0L, PanelPolicy.clockMs(false, true, expanded, true, true))
            assertEquals(0L, PanelPolicy.clockMs(true, false, expanded, true, true))
            assertEquals(0L, PanelPolicy.clockMs(true, true, expanded, !expanded, expanded))
        }
        assertEquals(100L, PanelPolicy.clockMs(true, true, true, true, false))
        assertEquals(260L, PanelPolicy.clockMs(true, true, false, false, true))
    }
}
