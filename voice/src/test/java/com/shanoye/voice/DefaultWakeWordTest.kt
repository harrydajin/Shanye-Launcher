package com.shanoye.voice

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DefaultWakeWordTest {
    @Test fun defaultAndMigration() {
        assertEquals("你好小野", VoiceBridge.resolveWakeWord(null, false))
        assertEquals("你好小野", VoiceBridge.resolveWakeWord("你好小智", false))
        assertEquals("你好小智", VoiceBridge.resolveWakeWord("你好小智", true))
        assertEquals("你好山野", VoiceBridge.resolveWakeWord(" 你好山野 ", false))
        assertEquals("你好小野", VoiceBridge.resolveWakeWord(" ", true))
    }

    @Test fun defaultHasValidSherpaTokens() {
        val base = File("src/main/assets/sherpa_kws")
        val tokens = File(base, "tokens.txt").readLines().map { it.substringBefore(" ") }.toSet()
        val keyword = File(base, "keywords.txt").readLines().first().split(" ")
        assertEquals("@" + VoiceBridge.WAKE_WORD, keyword.last())
        assertTrue(keyword.dropLast(1).all { it in tokens })
    }
}
