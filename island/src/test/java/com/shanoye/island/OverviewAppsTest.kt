package com.shanoye.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverviewAppsTest {
    @Test fun noCustomAppsMeansNoDefaultIcons() {
        assertTrue(OverviewApps.fromSaved(null).isEmpty())
        assertTrue(OverviewApps.fromSaved(" , , ").isEmpty())
        assertEquals("", OverviewApps.encode(emptyList()))
    }

    @Test fun preserveExistingAppsAndUserOrder() {
        val old = OverviewApps.fromSaved(" app.maps,app.voice,app.maps,app.radio,")
        assertEquals(listOf("app.maps", "app.voice", "app.radio"), old)
        val draft = OverviewApps.toggle(OverviewApps.toggle(old, "app.voice"), "app.voice")
        assertEquals("app.maps,app.radio,app.voice", OverviewApps.encode(draft))
        assertEquals("app.maps,app.voice,app.radio", OverviewApps.encode(old))
    }

    @Test fun fullStripCanStillRemoveAndReplaceApps() {
        val selected = (1..12).map { "app.$it" }
        assertEquals(selected, OverviewApps.toggle(selected, "extra"))
        val replaced = OverviewApps.toggle(OverviewApps.toggle(selected, "app.4"), "extra")
        assertEquals(12, replaced.size)
        assertEquals("extra", replaced.last())
        assertEquals(selected, OverviewApps.fromSaved(OverviewApps.encode(selected + "extra")))
    }

    @Test fun onlyOverviewUsesReducedPanelHeight() {
        assertEquals(264f, PanelLayout.overviewHeightDp(720f), .01f)
        assertEquals(304f, PanelLayout.baseExpandedHeightDp(720f), .01f)
        assertEquals(232f, PanelLayout.overviewHeightDp(240f), .01f)
    }
}
