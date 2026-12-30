package com.example.carlauncher.nav

import org.junit.Assert.*
import org.junit.Test

class NavCueTest {
    @Test fun defaultOnlySaysSearchTerm() {
        val cue = NavCue.found("晋城市人民医院")
        assertEquals("晋城市人民医院", cue.tail)
        assertEquals("已为你查找到晋城市人民医院", cue.text)
        assertEquals("pick_found", cue.clip)
    }

    @Test fun confirmHereRequiresSelection() {
        assertEquals(NavChoiceRules.Action.UNKNOWN, NavChoiceRules.parse("就是这里", emptyList(), false).action)
        assertEquals(NavChoiceRules.Action.CONFIRM, NavChoiceRules.parse("就是这里", emptyList(), true).action)
    }

    @Test fun localControlsDontRequireSynthesis() {
        assertEquals("已选择目的地，确认后出发。", NavCue.selected.text)
        listOf(NavCue.next, NavCue.previous, NavCue.back, NavCue.selected, NavCue.wait, NavCue.cancel,
            NavCue.count, NavCue.paused, NavCue.preview, NavCue.sent).forEach {
            assertNull(it.tail)
            assertTrue(it.clip.startsWith("pick_"))
        }
    }

    @Test fun explicitReadingUsesVisiblePageAndOriginalNumbers() {
        val cue = NavCue.readPage(listOf("医院北门","医院东门"), 3)
        assertEquals("4，医院北门。5，医院东门。", cue.tail)
        for (text in listOf("再说一遍", "读出选项", "读给我听", "念一遍")) {
            assertEquals(NavChoiceRules.Action.REPEAT, NavChoiceRules.parse(text, emptyList(), false).action)
        }
    }
}
