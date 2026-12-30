package com.example.carlauncher.net

import org.junit.Assert.assertEquals
import org.junit.Test

class VoicePackageLimitTest {
    @Test fun offlineModelsOnlyRaiseTheVoiceLimit() {
        val voice = requireNotNull(ToolInstaller.tool("voice"))
        val standard = 128L * 1024 * 1024
        assertEquals(2 * standard, ToolInstaller.maxToolBytes(voice))
        assertEquals(standard, ToolInstaller.maxToolBytes(voice.copy(pkg = "other")))
        assertEquals(standard, ToolInstaller.maxToolBytes(voice.copy(id = "other")))
        assertEquals(standard, ToolInstaller.maxToolBytes(requireNotNull(ToolInstaller.tool("wallpaper"))))
    }
}
