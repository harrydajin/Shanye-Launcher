package com.example.carlauncher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DockLayoutTest {

    @Test
    fun legacyMicSlotIsDroppedOnDecode() {
        val raw = "BACK||LEAD;MIC||TRAIL;HOME||CENTER;APP|com.example.demo|LEAD"
        val slots = DockLayout.decode(raw)
        assertEquals(
            listOf(DockKind.BACK, DockKind.HOME, DockKind.APP),
            slots.map { it.kind }
        )
        assertEquals("com.example.demo", slots.last().pkg)
    }

    @Test
    fun allDecodedSlotsAreRemovable() {
        val slots = DockLayout.decode("BACK||LEAD;MIC||TRAIL;SETTINGS||TRAIL")
        assertTrue(slots.all { it.removable })
        assertEquals(listOf(DockKind.BACK, DockKind.SETTINGS), slots.map { it.kind })
    }
}