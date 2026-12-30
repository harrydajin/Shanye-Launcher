package com.example.carwallpaper

import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegacySamplesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun keepsModifiedSample() {
        val file = folder.newFile("cloud_earth_parallax.mpkg")
        file.writeText("custom copy")
        assertFalse(LegacySamples.matches(file))
    }

    @Test fun keepsOtherSources() {
        for (name in listOf("import_deep_space.mpkg", "cloud_other.mpkg", "cloud_deep_space.jpg")) {
            assertFalse(LegacySamples.matches(folder.newFile(name)))
        }
    }
}
