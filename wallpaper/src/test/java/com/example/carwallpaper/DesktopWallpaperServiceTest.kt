package com.example.carwallpaper

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopWallpaperServiceTest {
    @Test fun staleSessionCannotResizePauseOrStopANewSurface() {
        assertFalse(DesktopWallpaperService.ownsSurface(0L, 0L))
        assertFalse(DesktopWallpaperService.ownsSurface(2L, 1L))
        assertTrue(DesktopWallpaperService.ownsSurface(-2L, -2L))
    }

    @Test fun acceptsRealDisplaySizesAndRejectsInvalidFrames() {
        for ((w, h) in listOf(800 to 480, 1280 to 720, 1920 to 720, 3840 to 2160))
            assertTrue(DesktopWallpaperService.acceptSurface(1L, w, h))
        assertFalse(DesktopWallpaperService.acceptSurface(0L, 1280, 720))
        assertFalse(DesktopWallpaperService.acceptSurface(1L, 0, 720))
        assertFalse(DesktopWallpaperService.acceptSurface(1L, 1280, -1))
        assertFalse(DesktopWallpaperService.acceptSurface(1L, Int.MAX_VALUE, Int.MAX_VALUE))
    }
}
