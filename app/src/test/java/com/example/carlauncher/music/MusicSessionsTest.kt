package com.example.carlauncher.music

import org.junit.Assert.*
import org.junit.Test

class MusicSessionsTest {
    private data class Session(val pkg: String, val playing: Boolean)
    private val old = Session("player.a", true)
    private val current = Session("player.b", true)
    private val map = Session("com.autonavi.amapauto", true)

    private fun pick(list: List<Session>, selected: String = "", switching: Boolean = false, holder: String? = null) =
        MusicSessions.choose(list, selected, switching, holder, { it.pkg }, { it.playing })

    @Test fun neverControlsNavigationAssistantOrPhoneCalls() {
        val others = listOf(map, Session("com.baidu.naviauto", true),
            Session("com.shanoye.voice", true), Session("com.android.server.telecom", true))
        assertNull(pick(others))
        assertSame(current, pick(others + current))
        assertNull(pick(others, map.pkg, switching = true))
    }

    @Test fun selectedSourceStaysSelectedWhileBuffering() {
        val paused = current.copy(playing = false)
        assertSame(paused, pick(listOf(old, paused), current.pkg, true, old.pkg))
        assertNull(pick(listOf(old), current.pkg, true, old.pkg))
        assertSame(current, pick(listOf(old, paused, current), current.pkg, true))
        assertSame(old, pick(listOf(old, paused), current.pkg, false, current.pkg))
    }

    @Test fun playingHolderWinsAndPausedSourceIsRemembered() {
        assertSame(current, pick(listOf(old, current), holder = current.pkg))
        val paused = current.copy(playing = false)
        assertSame(paused, pick(listOf(old.copy(playing = false), paused), current.pkg))
        assertNull(pick(listOf(old.copy(playing = false)), current.pkg))
    }

    @Test fun rapidSwitchBackAndManualPauseInvalidatePreviousRetries() {
        val actions = PlaybackActions()
        val a = actions.begin()
        val b = actions.begin()
        val back = actions.begin()
        assertFalse(actions.valid(a))
        assertFalse(actions.valid(b))
        assertTrue(actions.valid(back))
        val beforeNavigation = actions.current()
        actions.begin()
        assertFalse(actions.valid(beforeNavigation))
    }
}
