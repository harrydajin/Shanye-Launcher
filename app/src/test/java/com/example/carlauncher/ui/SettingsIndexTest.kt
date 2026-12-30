package com.example.carlauncher.ui

import org.junit.Assert.*
import org.junit.Test

class SettingsIndexTest {
    @Test fun commonShortcutsAndSearchTargets() {
        assertEquals(8, SettingsIndex.find("").size)
        assertTrue(SettingsIndex.find("   语音   识别 ").any { it.tab == 4 && it.sub == 1 })
        assertTrue(SettingsIndex.find("GPU").any { it.tab == 1 && it.sub == 2 })
        assertEquals(0, SettingsIndex.find("账号").first().tab)
        assertTrue(SettingsIndex.find("没有这个设置").isEmpty())
    }
}
