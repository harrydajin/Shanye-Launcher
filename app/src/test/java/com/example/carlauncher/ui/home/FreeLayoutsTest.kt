package com.example.carlauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeLayoutsTest {

    @Test
    fun format_startsWithVersionPrefixAndRoundTrips() {
        val boxes = listOf(
            FreeBox("pane", 0f, 0.056f, 0.472f, 0.86f),
            FreeBox("row", 0.5f, 0.1f, 0.48f, 0.2f, items = listOf("nav_mini", "weather")),
            FreeBox("app_card", 0.5f, 0.4f, 0.4f, 0.3f, apps = listOf("com.foo", "com.bar")),
        )
        val raw = FreeLayouts.format(boxes)
        assertTrue(raw.startsWith("v2;"))
        assertTrue(FreeLayouts.isVersioned(raw))
        val parsed = FreeLayouts.parse(raw)
        assertEquals(boxes.map { it.key }, parsed?.map { it.key })
        assertEquals(boxes[1].items, parsed?.get(1)?.items)
        assertEquals(boxes[2].apps, parsed?.get(2)?.apps)
        assertEquals(boxes[1].x, parsed!![1].x, 0.0002f)
        assertEquals(boxes[1].h, parsed[1].h, 0.0002f)
    }

    @Test
    fun parse_acceptsLegacyUnversionedFormat() {
        val parsed = FreeLayouts.parse("pane|0.0,0.0,0.5,1.0;nav|0.5,0.0,0.5,0.5")
        assertNotNull(parsed)
        assertEquals(listOf("pane", "nav"), parsed!!.map { it.key })
    }

    @Test
    fun parse_rejectsUnknownFutureVersion() {
        assertNull(FreeLayouts.parse("v3;pane|0.0,0.0,0.5,1.0"))
        assertNull(FreeLayouts.parse("vx;pane|0.0,0.0,0.5,1.0"))
    }

    @Test
    fun parse_clampsCoordinatesAndSkipsUnknownKeys() {
        val parsed = FreeLayouts.parse("pane|2, -1, 0, 9;bogus|0.1,0.1,0.2,0.2")
        assertNotNull(parsed)
        assertEquals(1, parsed!!.size)
        val box = parsed[0]
        assertEquals(1f, box.x, 0.0001f)
        assertEquals(0f, box.y, 0.0001f)
        assertEquals(0.05f, box.w, 0.0001f)
        assertEquals(1f, box.h, 0.0001f)
    }

    @Test
    fun parse_acceptsPluginKeys() {
        val parsed = FreeLayouts.parse("plugin:org.example.external/status|0.1,0.2,0.3,0.4")
        assertNotNull(parsed)
        assertEquals("plugin:org.example.external/status", parsed!![0].key)
    }

    @Test
    fun parse_blankOrAllInvalidReturnsNull() {
        assertNull(FreeLayouts.parse(""))
        assertNull(FreeLayouts.parse("   "))
        assertNull(FreeLayouts.parse("garbage"))
        assertNull(FreeLayouts.parse("pane|1,2,3"))
    }

    @Test
    fun bydDefaultLayout_matchesCurrentHomeAndDock() {
        val boxes = FreeLayouts.parse(com.example.carlauncher.theme.ThemeByd.defaultHome!!)
        assertNotNull(boxes)
        val clock = boxes!!.first { it.key == FreeLayouts.CLOCK }
        assertEquals(0.1063f, clock.x, 0.0001f)
        assertEquals(0.1301f, clock.y, 0.0001f)
        assertEquals(0.2444f, clock.w, 0.0001f)
        assertEquals(0.3464f, clock.h, 0.0001f)
        val row = boxes.first { it.key == FreeLayouts.ROW }
        assertEquals(listOf("app_card", "nav_mini", "music", "weather"), row.items)
        assertEquals(listOf("com.shanoye.island", "com.syu.bt"), row.apps)

        val seed = com.example.carlauncher.theme.ThemeByd.dockSeed.orEmpty()
        assertTrue(seed.contains("APP:com.autonavi.amapauto:CENTER"))
        assertTrue(seed.contains("APP:com.tencent.qqmusiccar:CENTER"))
        assertTrue(seed.contains("APP:com.example.carwallpaper:CENTER"))
        assertFalse(seed.contains("MIC"))
    }
}