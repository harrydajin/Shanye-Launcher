package com.example.carlauncher.net

import org.junit.Assert.*
import org.junit.Test

class WallpaperRequirementTest {
    @Test fun allowCurrentPackagesEvenWithoutSystemWallpaperSupport() {
        for (version in listOf("", "0.2.92", "0.2.95", "0.2.100", "0.3.0")) {
            assertNull(wallpaperRequirement(version, 26) { error("Unnecessary hardware check") })
        }
    }

    @Test fun doNotOfferIncompatibleOlderBuilds() {
        assertNotNull(wallpaperRequirement("0.2.85", 26) { true })
        assertNull(wallpaperRequirement("0.2.85", 29) { true })
        assertNull(wallpaperRequirement("0.2.86", 26) { true })
        assertNotNull(wallpaperRequirement("0.2.91", 26) { false })
        assertNull(wallpaperRequirement("0.2.91", 26) { true })
    }
}
