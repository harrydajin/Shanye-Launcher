package com.example.carlauncher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconSizeTest {
    @Test fun oldValuesSnapToNearestStopAndDefaultHasItsOwnMark() {
        assertEquals(listOf(44, 50, 56, 60, 66, 72, 80), AppIconSize.stops)
        assertEquals(56, AppIconSize.stops[AppIconSize.defaultIndex])
        for (dp in 0..120) {
            val snapped = AppIconSize.normalized(dp.toFloat())
            assertTrue(snapped in AppIconSize.stops)
            assertTrue(AppIconSize.stops.all { kotlin.math.abs(dp - snapped) <= kotlin.math.abs(dp - it) })
        }
        assertEquals(56, AppIconSize.normalized(56.7f))
        assertEquals(60, AppIconSize.normalized(60f))
    }

    @Test fun headerUsesPanelWidthAndAllowsForHiddenAppsAndLargerText() {
        // 经典桌面两侧共 72dp，1920×1080 @240dpi 同 1280×720 @160dpi。
        for (width in listOf(800f, 1024f, 1280f, 1920f, 1920f / 1.5f)) {
            val header = AppIconSize.header(width - 72f, 1.28f, true, false)
            assertTrue(header.inline)
            assertEquals(width >= 1280f, header.title)
            assertTrue(header.searchWidth in 132f..280f)
            assertEquals(width == 800f, header.shortLabels)
        }
        assertTrue(!AppIconSize.header(728f, 1.28f, true, true).inline)
        assertTrue(!AppIconSize.header(728f, 1.6f, true, false).inline)
        assertTrue(!AppIconSize.header(400f, 1f, false, false).inline)
    }

    @Test fun benchKeepsSixColumnsFromSmallToLarge() {
        for (grouped in listOf(true, false)) {
            for (dp in 44..80) {
                assertTrue(AppIconSize.maxColumns(1208f, dp, grouped) >= 6)
            }
        }
    }

    @Test fun denseGridFreesSpaceAndReturnsToConfiguredColumns() {
        val configured = 12
        val actual = listOf(56, 80, 56).map { minOf(configured, AppIconSize.maxColumns(1208f, it, true)) }
        assertEquals(listOf(12, 11, 12), actual)
        assertEquals(12, AppIconSize.maxColumns(1208f, 80, false))
    }

    @Test fun narrowPanelsRemainUsableAndLargerIconsNeverAddColumns() {
        for (width in listOf(0f, 200f, 520f, 720f, 960f, 1280f, 1920f)) {
            for (grouped in listOf(true, false)) {
                val caps = (44..80).map { AppIconSize.maxColumns(width, it, grouped) }
                assertTrue(caps.all { it >= 1 })
                assertTrue(caps.zipWithNext().all { (a, b) -> a >= b })
            }
        }
    }
}
