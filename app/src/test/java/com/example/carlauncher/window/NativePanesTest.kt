package com.example.carlauncher.window

import org.junit.Assert.*
import org.junit.Test

class NativePanesTest {
    private val full = NativeLayer(0, 1280, 696, "player", focused = true)
    private val map = NativeLayer(0, 635, 696, "map")
    private val files = NativeLayer(645, 1280, 696, "files", focused = true)
    private val divider = NativeLayer(635, 645, 720, null, divider = true)

    private fun frame(vararg layers: NativeLayer) = NativePanes(1280, 720, layers.toList())

    @Test fun readsBothSplitSidesWithOrWithoutDivider() {
        for (state in listOf(frame(map, files), frame(divider, files, map))) {
            assertTrue(state.split)
            assertFalse(state.fullscreen)
            assertNull(state.foreground)
            assertEquals("files", state.rightPackage)
        }
    }

    @Test fun ignoresFloatingMediaAndShortDialogs() {
        val state = frame(NativeLayer(900, 1280, 250, "pip"), full)
        assertEquals("player", state.foreground)
        assertFalse(state.split)
        assertTrue(state.fullscreen)
        assertNull(frame(map, NativeLayer(900, 1280, 220, "pip")).rightPackage)
    }

    @Test fun android11TransientOverviewWithOffscreenDividerIsAlreadySplit() {
        val home = NativeLayer(114, 1280, 720, "launcher", focused = true)
        val collapsed = NativeLayer(1280, 1328, 96, null, divider = true)
        val recents = frame(home, map, collapsed)
        assertTrue(recents.split)
        assertFalse(recents.fullscreen)
        assertNull(recents.foreground)
        assertFalse(frame(home, collapsed).split)
    }

    @Test fun noEvidenceNeverTriggersAnotherToggle() {
        assertFalse(frame().fullscreen)
        assertFalse(frame().split)
        assertNull(frame(full.copy(focused = false)).foreground)
        assertFalse(frame(map).fullscreen)
        assertFalse(frame(files).split)
        assertFalse(frame(divider.copy(left = -20, right = -10)).split)
        assertFalse(NativePanes(720, 1280, listOf(divider)).split)
    }

    @Test fun rightPrimaryAndMinimizedHomeAreNotMistakenForFullscreen() {
        val dividerHidden = NativeLayer(0, 0, 0, null, divider = true)
        val home = NativeLayer(0, 1127, 720, "launcher", focused = true)
        val rightMap = NativeLayer(679, 1280, 720, "map")
        for (s in listOf(frame(rightMap, home, dividerHidden),
            frame(rightMap, dividerHidden, NativeLayer(411, 781, 688, "launcher", focused = true)))) {
            assertTrue(s.split)
            assertFalse(s.fullscreen)
            assertEquals(DockSide.RIGHT, s.sideOf("map"))
        }
        assertEquals(DockSide.LEFT, frame(map, files).sideOf("map"))
        assertFalse(frame(full, dividerHidden).split)
    }

    @Test fun detectsOnlyTheStaleWideDividerAfterReturningToAnEvenSplit() {
        val stale = NativeLayer(838, 886, 96, null, divider = true)
        assertTrue(frame(map, files, stale).staleWideDivider)
        assertFalse(frame(map, files, divider).staleWideDivider)
        assertFalse(frame(map.copy(right = 838), files.copy(left = 848), stale).staleWideDivider)
        assertFalse(frame(map, stale).staleWideDivider)
        assertFalse(frame(full, stale).staleWideDivider)
    }
}
