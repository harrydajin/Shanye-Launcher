package com.shanoye.island

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.shanoye.uikit.panelAccent
import com.shanoye.uikit.panelInk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelColorsTest {
    @Test
    fun darkBlueAndPurpleWallpapersKeepTheirHueAcrossOldCutoff() {
        for (source in listOf(0xFF586E8FL, 0xFF757B9FL, 0xFF122040L)) {
            val compact = paletteFor("dark", true, source, false)
            val navCard = panelAccent(Color(source.toInt()), dark = true)
            assertEquals(navCard, compact.readableAccent)
            assertTrue(navCard.blue > navCard.green && navCard.green > navCard.red)
            assertEquals(Color(source.toInt()), compact.accent)
        }
    }

    @Test
    fun lightAndDarkPanelsKeepTextAndSelectedButtonsLegible() {
        val seeds = listOf(Color.Black, Color.White, Color.Red, Color.Blue, Color.Green,
            Color(0xFF586E8F), Color(0xFF757B9F), Color(0xFFEF8D45))
        fun contrast(a: Color, b: Color): Float {
            val x = a.luminance() + .05f
            val y = b.luminance() + .05f
            return maxOf(x, y) / minOf(x, y)
        }
        for (dark in listOf(false, true)) {
            val surface = if (dark) Color(0xFF424752) else Color(0xFFE7EBF2)
            for (seed in seeds) {
                val result = panelAccent(seed, dark)
                assertTrue(contrast(result, surface) >= 4.5f)
                assertTrue(contrast(result, panelInk(dark)) >= 4.5f)
                assertEquals(result, panelAccent(result, dark))
                if (seed == Color.Black || seed == Color.White) {
                    assertEquals(result.red, result.green)
                    assertEquals(result.green, result.blue)
                }
            }
        }
    }

    @Test
    fun explicitSkinsIgnoreWallpaperAndReadableSeedsStayUnchanged() {
        for (mode in listOf("car", "rouge", "sky")) {
            val first = paletteFor(mode, true, 0xFF586E8FL, false)
            val second = paletteFor(mode, true, 0xFFDD3333L, false)
            assertEquals(first.readableAccent, second.readableAccent)
        }
        assertEquals(Color(0xFFFFDF78), panelAccent(Color(0xFFFFDF78), true))
        assertEquals(Color(0xFF13253C), panelAccent(Color(0xFF13253C), false))
    }
}
