package com.example.carwallpaper

import org.junit.Assert.assertEquals
import org.junit.Test

class LakeSupportTest {
    @Test fun directPlaybackOnlyFillsTheMissingPickerCase() {
        for (active in listOf(true, false)) for (permitted in listOf(true, false))
            for (direct in listOf(true, false)) for (chooser in listOf(true, false)) {
                val system = LiveAccess.detect(active, permitted, direct, chooser)
                val upgraded = LiveAccess.detect(active, permitted, direct, chooser, desktop = true)
                assertEquals(if (system == LiveAccess.MISSING) LiveAccess.DESKTOP else system, upgraded)
            }
    }

    @Test fun legacyEnabledPreferenceDoesNotAutoStartDirectPlayback() {
        val direct = WallpaperSupport(0x30000, LiveAccess.DESKTOP)
        assertEquals(true, direct.canApplyScenes)
        assertEquals(false, direct.isPlaying(enabled = true, directEnabled = false))
        assertEquals(false, direct.isPlaying(enabled = false, directEnabled = true))
        assertEquals(true, direct.isPlaying(enabled = true, directEnabled = true))
        for (route in listOf(LiveAccess.BLOCKED, LiveAccess.MISSING, LiveAccess.CHOOSER, LiveAccess.DIRECT))
            assertEquals(false, WallpaperSupport(0x30000, route).isPlaying(true, true))
        assertEquals(true, WallpaperSupport(0x30000, LiveAccess.ACTIVE).isPlaying(true, false))
    }

    @Test fun desktopPlaybackKeepsLakeGraphicsLimits() {
        val es1 = WallpaperSupport(0x10000, LiveAccess.DESKTOP)
        assertEquals(false, es1.desktopPlayback)
        assertEquals(false, es1.isPlaying(true, true))
        val es2 = WallpaperSupport(0x20000, LiveAccess.DESKTOP)
        assertEquals(true, es2.desktopPlayback)
        assertEquals(true, es2.useLakePreview(true))
        assertEquals(false, es2.canApplyScenes)
        assertEquals(true, es2.isPlaying(true, true))
        assertEquals(LakeMode.COMPAT, WallpaperSupport(0x30000, LiveAccess.DESKTOP, true).desktopMode)
    }

    @Test fun noPickerStillAllowsFullLocalPreviewsAndSettings() {
        val support = WallpaperSupport(0x30001, LiveAccess.MISSING)
        assertEquals(LakeMode.STATIC, support.desktopMode)
        assertEquals(LakeMode.FULL, support.previewMode)
        assertEquals(false, support.canApplyScenes)
        assertEquals(false, support.useLakePreview(false))
        assertEquals(true, support.useLakePreview(true))
    }

    @Test fun activeServiceAndGenericPickerBothWorkWithoutDirectConfirm() {
        val active = LiveAccess.detect(true, false, false, false)
        assertEquals(LiveAccess.ACTIVE, active)
        val chooser = LiveAccess.detect(false, true, false, true)
        assertEquals(LiveAccess.CHOOSER, chooser)
        for (route in listOf(active, chooser, LiveAccess.DIRECT)) {
            assertEquals(true, WallpaperSupport(0x30000, route).canApplyScenes)
            assertEquals(false, WallpaperSupport(0x30000, route).useLakePreview(true))
        }
        assertEquals(LiveAccess.DIRECT, LiveAccess.detect(false, true, true, true))
        assertEquals(LiveAccess.BLOCKED, LiveAccess.detect(false, false, true, true))
        assertEquals(LiveAccess.MISSING, LiveAccess.detect(false, true, false, false))
    }

    @Test fun compatibilityIsOnlyForLakeAndNeverOverridesOtherPreviews() {
        for (support in listOf(WallpaperSupport(0x20000, LiveAccess.DIRECT),
            WallpaperSupport(0x30000, LiveAccess.ACTIVE, driverFallback = true))) {
            assertEquals(LakeMode.COMPAT, support.desktopMode)
            assertEquals(true, support.useLakePreview(true))
            assertEquals(false, support.useLakePreview(false))
            assertEquals(false, support.canApplyScenes)
        }
        assertEquals(LakeMode.STATIC, WallpaperSupport(0x10001, LiveAccess.DIRECT).desktopMode)
        assertEquals(LakeMode.FULL, WallpaperSupport(0, LiveAccess.CHOOSER).desktopMode)
    }
    @Test fun preferenceCannotExceedDeviceCapabilities() {
        assertEquals(LakeChoice.AUTO, LakeChoice.read(null))
        assertEquals(LakeChoice.AUTO, LakeChoice.read("other"))
        assertEquals(LakeChoice.STATIC, LakeChoice.read("STATIC"))
        for (choice in LakeChoice.values()) {
            assertEquals(LakeMode.STATIC, choice.resolve(LakeMode.STATIC))
        }
        assertEquals(LakeMode.COMPAT, LakeChoice.FULL.resolve(LakeMode.COMPAT))
        assertEquals(LakeMode.COMPAT, LakeChoice.COMPAT.resolve(LakeMode.FULL))
        assertEquals(LakeMode.STATIC, LakeChoice.STATIC.resolve(LakeMode.FULL))
        assertEquals(LakeMode.FULL, LakeChoice.FULL.resolve(LakeMode.FULL, true))
        assertEquals(LakeMode.COMPAT, LakeChoice.AUTO.resolve(LakeMode.FULL, true))
        assertEquals(LakeMode.FULL, LakeChoice.AUTO.resolve(LakeMode.FULL))
        assertEquals("3.1", LakeSupport.version(0x30001))
    }

    @Test fun autoRequiresThreeConsecutiveSlowWindows() {
        val speed = LakeSpeed()
        repeat(4) { org.junit.Assert.assertFalse(speed.sample(7f, false)) }
        for (fps in listOf(9f, 11f, 15f, 13f, 12f)) {
            org.junit.Assert.assertFalse(speed.sample(fps, true))
        }
        org.junit.Assert.assertTrue(speed.sample(9f, true))
        speed.reset()
        org.junit.Assert.assertFalse(speed.sample(8f, true))
    }
    @Test fun selectionDependsOnTheActualCapabilities() {
        assertEquals(LakeMode.FULL, LakeSupport.choose(0x30000, true, true, false))
        assertEquals(LakeMode.FULL, LakeSupport.choose(0, true, true, false))
        assertEquals(LakeMode.COMPAT, LakeSupport.choose(0x20000, true, true, false))
        assertEquals(LakeMode.STATIC, LakeSupport.choose(0x10001, true, true, false))
    }

    @Test fun missingPickerDoesNotDisableAnAlreadyActiveService() {
        assertEquals(LakeMode.COMPAT, LakeSupport.choose(0x20000, true, false, true))
        assertEquals(LakeMode.FULL, LakeSupport.choose(0x30002, true, false, true))
        assertEquals(LakeMode.STATIC, LakeSupport.choose(0x30002, true, false, false))
        assertEquals(LakeMode.STATIC, LakeSupport.choose(0x30002, false, true, false))
    }
}
