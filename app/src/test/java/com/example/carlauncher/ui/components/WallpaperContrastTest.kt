package com.example.carlauncher.ui.components

import org.junit.Assert.*
import org.junit.Test

class WallpaperContrastTest {
    @Test fun usesLocalBrightnessAndAvoidsFlicker() {
        assertTrue(WallpaperContrast.whiteInk(WallpaperContrast.luma(0xff132d56.toInt()), null))
        assertFalse(WallpaperContrast.whiteInk(WallpaperContrast.luma(0xffeee9dd.toInt()), true))
        assertTrue(WallpaperContrast.whiteInk(137f, true))
        assertFalse(WallpaperContrast.whiteInk(127f, false))
    }
}
