package com.example.carlauncher.voice

import org.junit.Assert.*
import org.junit.Test

class LauncherSpeechTest {
    @Test fun preservesPlaceNamesAndDoesNotStealShortcuts() {
        mapOf(
            "小野，帮我导航到晋城市人民政府吧" to "晋城市人民政府",
            "导航去市医院" to "市医院",
            "导航到晋城市公交公司" to "晋城市公交公司",
            "带我去第一人民医院" to "第一人民医院",
            "导航至人民路 128 号 A 座" to "人民路128号A座",
            "嗯，导航到火车站一下吧" to "火车站",
            "去那个太原南站" to "太原南站"
        ).forEach { (input, expected) -> assertEquals(input, expected, Nlu.extractNavDestination(input)) }
        for (input in listOf("", "导航", "回家", "导航回家", "导航到公司", "我去吃饭", "暂停音乐")) {
            assertNull(input, Nlu.extractNavDestination(input))
        }
    }

    @Test fun offlineHomophonesWorkWithoutTheVoiceApp() {
        for ((a, b) in listOf("音乐" to "阴月", "倒航" to "导航", "波放" to "播放",
            "音亮" to "音量", "条低" to "调低", "重播" to "虫波", "小智" to "小字",
            "灵动岛" to "玲动倒", "你好小野" to "你号晓也")) {
            assertTrue("$a ~ $b", VoiceFuzzy.sameSound(a,b))
        }
        assertTrue(VoiceFuzzy.hit("麻烦你赞停阴月", "暂停音乐"))
        assertTrue(VoiceFuzzy.hit("声音在大点", "声音大点"))
        assertFalse(VoiceFuzzy.hit("声音在的大点", "声音大点"))
        assertFalse(VoiceFuzzy.hit("音在月", "音乐"))
        assertFalse(VoiceFuzzy.hit("打开音乐", "暂停音乐"))
        assertFalse(VoiceFuzzy.hit("暂停音乐", "播放音乐"))
        assertFalse(VoiceFuzzy.hit("123", "12"))
    }
}
