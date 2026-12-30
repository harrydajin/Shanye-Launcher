package com.example.carlauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopThemeTest {
    private val custom = ThemeSky.copy(id = "outside", name = "A", builtin = false)
    private val palette = ThemeAurora.copy(id = "amber")
    private val themes = listOf(custom, ThemeSky, palette, ThemeByd)

    @Test fun classicIsFirstAndLegacyKeepsItsOriginalLayout() {
        val options = ThemeStore.orderedUiThemes(themes)
        assertEquals(listOf("byd", "sky", "outside"), options.map { it.id })
        assertEquals(listOf("经典桌面", "旧版桌面", "A"), options.map { it.name })
        assertFalse(options.first().paging)
        assertTrue(options[1].paging)
    }

    @Test fun newInstallUsesClassicAndImplicitUpgradeKeepsLegacy() {
        assertEquals("byd", ThemePrefs.initialDesktopId(existingInstall = false))
        assertEquals("sky", ThemePrefs.initialDesktopId(existingInstall = true))
    }

    @Test fun existingSelectionsKeepTheirLayoutKeys() {
        for (id in listOf("sky", "byd", "outside")) {
            assertEquals(id, ThemePrefs.resolveDesktopId(id, themes))
        }
    }

    @Test fun legacyPaletteKeepsLegacyLayoutAndMissingThemeUsesClassic() {
        assertEquals("sky", ThemePrefs.resolveDesktopId("amber", themes))
        assertEquals("byd", ThemePrefs.resolveDesktopId("removed", themes))
        assertEquals("byd", ThemePrefs.resolveDesktopId("", themes))
    }
}
