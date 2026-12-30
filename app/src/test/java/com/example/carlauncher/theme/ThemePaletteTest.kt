package com.example.carlauncher.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePaletteTest {

    @Test fun playingBadgeKeepsNoteLegibleWithoutDependingOnWallpaperOrAccent() {
        for (ink in listOf(Color.Black, Color.White)) {
            for (accent in listOf(Color.Black, Color.White, Color(0xFF10244D),
                Color(0xFFFF8C80), Color(0xFF35D0A5), Color.Transparent)) {
                val badge = ThemePalette.musicBadge(ink, accent)
                val note = ThemePalette.onAccent(badge)
                assertEquals(1f, badge.alpha, .001f)
                assertTrue(ThemePalette.contrast(note, badge) >= 7f)
                assertTrue(ThemePalette.contrast(badge, ink) < 2.5f)
            }
        }
    }

    private fun assertReadable(t: Tokens) {
        val flat = ThemePalette.flatten(t.bg, t.surface)
        assertTrue("正文对比度应 ≥ 4.5", ThemePalette.contrast(t.textPrimary, flat) >= 4.5f)
        assertTrue("次要正文对比度应 ≥ 4.5", ThemePalette.contrast(t.textSecondary, flat) >= 4.5f)
        assertTrue("辅助文字对比度应 ≥ 3.0", ThemePalette.contrast(t.textTertiary, flat) >= 3.0f)
        assertTrue("强调色对卡片面应 ≥ 3.0", ThemePalette.contrast(t.accent, flat) >= 3.0f)
        assertTrue("强调色上的文字应 ≥ 3.0", ThemePalette.contrast(t.onAccent, t.accent) >= 3.0f)
        assertTrue("success 应 ≥ 3.0", ThemePalette.contrast(t.success, flat) >= 3.0f)
        assertTrue("warning 应 ≥ 3.0", ThemePalette.contrast(t.warning, flat) >= 3.0f)
        assertTrue("danger 应 ≥ 3.0", ThemePalette.contrast(t.danger, flat) >= 3.0f)
    }

    @Test
    fun contrast_blackAndWhite_is21() {
        assertEquals(21f, ThemePalette.contrast(Color.Black, Color.White), 0.01f)
        assertEquals(1f, ThemePalette.contrast(Color(0xFF35D0A5), Color(0xFF35D0A5)), 0.001f)
    }

    @Test
    fun palette_darkBackground_usesLightInkEvenWhenMarkedAsDay() {
        val t = ThemePalette.palette(
            day = true,
            bg = 0xFF0B1018,
            surface = 0xFF141B24,
            accent = 0xFF35D0A5,
            surfaceAlpha = 0.80f,
        )
        val flat = ThemePalette.flatten(t.bg, t.surface)
        assertTrue("深底应自动选浅字", ThemePalette.contrast(t.textPrimary, flat) > 7f)
        assertTrue(t.textPrimary.red > 0.8f)
        assertReadable(t)
        assertEquals(Color(0xFF35D0A5), t.accent)
    }

    @Test
    fun palette_lightBackground_usesDarkInkEvenWhenMarkedAsNight() {
        val t = ThemePalette.palette(
            day = false,
            bg = 0xFFF2F5F8,
            surface = 0xFFFFFFFF,
            accent = 0xFF1E6FE0,
            surfaceAlpha = 0.90f,
        )
        val flat = ThemePalette.flatten(t.bg, t.surface)
        assertTrue("浅底应自动选深字", ThemePalette.contrast(t.textPrimary, flat) > 7f)
        assertTrue(t.textPrimary.red < 0.2f)
        assertReadable(t)
        assertEquals(Color(0xFF1E6FE0), t.accent)
    }

    @Test
    fun palette_correctsLowContrastAccent() {
        // 亮黄强调色放在白卡上几乎看不清，应自动压暗到 3:1
        val t = ThemePalette.palette(
            day = true,
            bg = 0xFFF2F5F8,
            surface = 0xFFFFFFFF,
            accent = 0xFFFFFF00,
            surfaceAlpha = 0.90f,
        )
        val flat = ThemePalette.flatten(t.bg, t.surface)
        assertTrue(ThemePalette.contrast(t.accent, flat) >= 3.0f)
        assertReadable(t)
    }

    @Test
    fun palette_correctsLightBackgroundWithBrightAccentForNightTone() {
        val t = ThemePalette.palette(
            day = false,
            bg = 0xFFFFFFFF,
            surface = 0xFFFFFFFF,
            accent = 0xFFB8F1FF,
            surfaceAlpha = 1f,
        )
        assertTrue(t.textPrimary.red < 0.2f)
        assertReadable(t)
    }

    @Test
    fun skyAndBydPalettes_keepExistingAccentAndPrimary() {
        val skyDay = ThemePalette.palette(true, 0xFFCFE3F1, 0xFFFFFFFF, 0xFF0E9F6E, 0.82f)
        val skyNight = ThemePalette.palette(false, 0xFF061020, 0xFF141B24, 0xFF35D0A5, 0.78f)
        val bydDay = ThemePalette.palette(true, 0xFFBFD5E8, 0xFFFFFFFF, 0xFF1E6FE0, 0.90f)
        val bydNight = ThemePalette.palette(false, 0xFF05080C, 0xFF141A22, 0xFF3B82F6, 0.85f)

        assertEquals(Color(0xFF0E9F6E), skyDay.accent)
        assertEquals(Color(0xFF35D0A5), skyNight.accent)
        assertEquals(Color(0xFF1E6FE0), bydDay.accent)
        assertEquals(Color(0xFF3B82F6), bydNight.accent)
        assertEquals(Color(0xFF101418), skyDay.textPrimary)
        assertEquals(Color.White, skyNight.textPrimary)
        assertEquals(Color(0xFF101418), bydDay.textPrimary)
        assertEquals(Color.White, bydNight.textPrimary)
        listOf(skyDay, skyNight, bydDay, bydNight).forEach { assertReadable(it) }
    }

    @Test
    fun keyThemeDual_usesSeparateSeedsForDayAndNight() {
        val theme = ThemePack.keyThemeDual(
            id = "follow_system",
            name = "跟随系统",
            dayPrimary = 0xFF5C85A8,
            nightPrimary = 0xFF223E61,
            dayNeutral = 0xFF9AA3AB,
            nightNeutral = 0xFF4A5560,
        )
        assertEquals("follow_system", theme.id)
        assertEquals("跟随系统", theme.name)
        assertTrue(theme.builtin)
        assertReadable(theme.day)
        assertReadable(theme.night)
        assertTrue(theme.day.accent != theme.night.accent)
    }

    @Test
    fun onAccent_keepsExistingGreenAndBlueButtonsReadable() {
        assertEquals(Color.White, ThemePalette.onAccent(Color(0xFF0E9F6E)))
        assertEquals(Color.White, ThemePalette.onAccent(Color(0xFF1E6FE0)))
        assertEquals(Color.White, ThemePalette.onAccent(Color(0xFF3B82F6)))
        val mintInk = ThemePalette.onAccent(Color(0xFF35D0A5))
        assertTrue(ThemePalette.contrast(mintInk, Color(0xFF35D0A5)) >= 3.0f)
        assertTrue(mintInk.red < 0.2f)
    }

    @Test
    fun ensureContrast_doesNotTouchCompliantColor() {
        val c = Color(0xFF5A6470)
        assertEquals(c, ThemePalette.ensureContrast(c, listOf(Color.White), 4.5f, Color.Black))
    }

    @Test
    fun flatten_compositesSurfaceOverBackground() {
        val flat = ThemePalette.flatten(Color.Black, Color.White.copy(alpha = 0.5f))
        assertEquals(0.5f, flat.red, 0.01f)
        assertEquals(0.5f, flat.green, 0.01f)
        assertEquals(0.5f, flat.blue, 0.01f)
    }
}