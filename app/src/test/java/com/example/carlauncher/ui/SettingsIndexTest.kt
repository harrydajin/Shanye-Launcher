package com.example.carlauncher.ui

import org.junit.Assert.*
import org.junit.Test

class SettingsIndexTest {
    @Test fun sceneSettingsAreReachable() {
        val scene = SettingsIndex.find("蓝牙 联动").single()
        assertTrue(scene in SettingsIndex.find(""))
        assertEquals(4, scene.tab)
        assertEquals(3, scene.sub)
        assertTrue(SettingsIndex.find("驾驶信息").isEmpty())
        assertEquals(1, SettingsIndex.find("导航卡片").first().sub)
    }

    @Test fun websiteAndProjectSearchOpenDeviceInfo() {
        for (query in listOf("官网", "山野官网", "官方网站", "网址", "GitHub", "项目主页")) {
            val result = SettingsIndex.find(query).first()
            assertEquals(query, 6, result.tab)
            assertEquals(query, 0, result.sub)
        }
    }

    @Test fun commonShortcutsAndSearchTargets() {
        assertEquals(8, SettingsIndex.find("").size)
        assertTrue(SettingsIndex.find("   语音   识别 ").any { it.tab == 4 && it.sub == 1 })
        assertTrue(SettingsIndex.find("GPU").any { it.tab == 1 && it.sub == 2 })
        assertEquals(0, SettingsIndex.find("账号").first().tab)
        assertTrue(SettingsIndex.find("没有这个设置").isEmpty())
    }
}
