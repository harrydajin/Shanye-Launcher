package com.example.carlauncher.ui

import com.example.carlauncher.data.ConfigCodec
import com.example.carlauncher.data.ConfigMigrations
import com.example.carlauncher.plugin.PluginCardSpec
import com.example.carlauncher.plugin.PluginPack
import com.example.carlauncher.plugin.PluginProtocol
import com.example.carlauncher.ui.home.FreeBox
import com.example.carlauncher.ui.home.FreeLayouts
import org.junit.Assert.*
import org.junit.Test

class RetiredCardTest {
    private val retired = listOf(
        "plugin:com.example.carlauncher/uptime",
        "plugin:com.example.carlauncher/memory",
        "plugin:com.shanoye.island/island",
        "plugin:com.shanoye.island/status",
        "plugin:com.shanoye.voice/status",
        "plugin:com.example.carlauncher.traffic/traffic"
    )
    private val fuel = "plugin:com.example.carlauncher/fuel"
    private val other = "plugin:org.example.monitor/status"

    @Test fun systemDataRemainsAvailableButNotInPageCatalogs() {
        val specs = (retired + fuel + other + "plugin:org.example.monitor/memory").map { key ->
            val (pkg, id) = requireNotNull(PluginProtocol.parseKey(key))
            PluginCardSpec(pkg, id, id, "", 3, 2, 60)
        }
        val packs = specs.groupBy { it.pkg }.map { (pkg, cards) -> PluginPack(pkg, pkg, "1", cards) }
        assertEquals(specs.toSet(), packs.flatMap { it.cards }.toSet())
        val visible = packs.flatMap { it.pageCards }.map { it.key }
        assertEquals(listOf(fuel, other, "plugin:org.example.monitor/memory"), visible)
        assertTrue(retired.all { PluginProtocol.isPluginKey(it) && !PluginProtocol.isPageCard(it) })
        assertEquals(visible, packs.flatMap { it.copy().pageCards }.map { it.key })
    }

    @Test fun oldStandaloneAndNestedStatusCardsDisappearWithoutMovingOtherCards() {
        val clock = FreeBox("clock", .1f, .2f, .3f, .4f)
        val row = FreeBox("row", 0f, .6f, 1f, .3f,
            items = listOf("music", fuel, "app_card", other), apps = listOf("org.example.player"))
        val old = retired.map { FreeBox(it, 0f, .1f, .1f, .1f) }
        for (key in listOf("row", "col")) {
            val kept = row.copy(key = key)
            val mixed = kept.copy(items = listOf("music") + retired + kept.items.drop(1))
            val raw = FreeLayouts.format(old + clock + mixed)
            assertEquals(listOf(clock, kept), FreeLayouts.parse(raw))
            assertEquals(FreeLayouts.format(listOf(clock, kept)), FreeLayouts.withoutStatusCards(raw))
            assertEquals(listOf(clock), FreeLayouts.parse(FreeLayouts.format(listOf(
                kept.copy(items = retired + "drive"), clock))))
            assertNull(FreeLayouts.parse(FreeLayouts.format(listOf(kept.copy(items = retired)))))
            assertEquals("", FreeLayouts.withoutStatusCards(FreeLayouts.format(old)))
            assertEquals(listOf(kept.copy(items = emptyList())),
                FreeLayouts.parse(FreeLayouts.format(listOf(kept.copy(items = emptyList())))))
        }
    }

    @Test fun importingCurrentBackupsCleansOnlyAffectedLayouts() {
        val raw = "v2;row|0,0,1,1|weather," + retired.joinToString(",")
        val custom = "v2;$other|.2,.3,.4,.5"
        val future = "v99;" + retired.first() + "|0,0,1,1"
        val entries = mapOf("home_free_layout_byd" to "s:$raw", "music_free_layout" to "s:$custom",
            "apps_free_layout" to "s:" + retired.first() + "|0,0,1,1", "theme:name" to "s:$raw")
        val cleaned = ConfigMigrations.migrateEntries(entries, ConfigCodec.CURRENT_SCHEMA)
        assertEquals("s:" + FreeLayouts.format(listOf(FreeBox("row", 0f, 0f, 1f, 1f, items = listOf("weather")))),
            cleaned["home_free_layout_byd"])
        assertEquals("s:", cleaned["apps_free_layout"])
        assertEquals("s:$custom", cleaned["music_free_layout"])
        assertEquals("s:$raw", cleaned["theme:name"])
        assertEquals(cleaned, ConfigMigrations.migrateEntries(cleaned, ConfigCodec.CURRENT_SCHEMA))
        assertEquals(future, FreeLayouts.withoutStatusCards(future))
    }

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
