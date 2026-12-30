package com.example.carwallpaper

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaFormatTest {
    @Test fun supportedFormats() {
        listOf("a.jpg", "a.JPEG", "b.png", "x.WeBp", "v.mp4", "v.mkv", "v.webm",
            "https://example.org/wall.jpg?key=value").forEach { assertTrue(it, MediaFormat.isStandardMedia(it)) }
    }
    @Test fun separateScenePackagesAndPartialFiles() {
        listOf(null, "", "none", "b.mpkg", "a.MPKG", "a.mp4.part", "a.jpg.zip", "f.xyz?name=x.mp4")
            .forEach { assertFalse(MediaFormat.isStandardMedia(it)) }
    }
}
