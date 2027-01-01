package com.example.carlauncher.ui

import com.example.carlauncher.ui.home.FreeBox
import com.example.carlauncher.ui.home.FreeLayouts
import org.junit.Assert.*
import org.junit.Test

class RetiredCardTest {
    @Test fun preservesCardPositionsAndOrderInOldLayouts() {
        val clock = FreeBox("clock", .1f, .2f, .3f, .4f)
        val row = FreeBox("row", 0f, .6f, 1f, .3f, items = listOf("music", "drive", "nav_mini"))
        val box = FreeBox("drive", .4f, .2f, .5f, .4f)
        val legacy = FreeLayouts.format(listOf(clock, row, box))
        val saved = FreeLayouts.parse(legacy)
        assertEquals(listOf(clock, row.copy(items = listOf("music", "nav_mini"))), saved)
        assertEquals(saved, FreeLayouts.parse(FreeLayouts.format(requireNotNull(saved))))
        assertFalse("drive" in FreeLayouts.CATALOG)
        assertFalse("drive" in FreeLayouts.SCROLL_ITEMS)
        assertNull(FreeLayouts.cardOf("drive"))
    }

    @Test fun removedCardAloneDoesNotLeaveAnEmptyScrollContainer() {
        for (key in listOf("row", "col")) {
            val empty = FreeBox(key, 0f, 0f, .5f, .5f, items = listOf("drive"))
            val other = FreeBox("nav", .5f, 0f, .5f, .5f)
            assertEquals(listOf(other), FreeLayouts.parse(FreeLayouts.format(listOf(empty, other))))
            assertNull(FreeLayouts.parse(FreeLayouts.format(listOf(empty))))
        }
    }
}
