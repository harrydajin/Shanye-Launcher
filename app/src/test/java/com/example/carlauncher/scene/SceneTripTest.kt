package com.example.carlauncher.scene

import org.junit.Assert.*
import org.junit.Test

class SceneTripTest {
    private val original = SceneAudio("session1", "player", "song1", true, 4L)
    private val stopped = original.copy(playing = false)
    private val end = SceneEvent.NAV_END

    @Test fun onlyAConfirmedOriginalCanResumeAndOnlyOnce() {
        val r = SceneRecall()
        for (a in listOf(stopped, original.copy(playing = null), original.copy(session = null), original.copy(source = ""))) {
            r.remember(end, a, 10)
            assertFalse(r.has(end))
        }
        r.remember(end, original, 11)
        r.observe(stopped)
        assertNull(r.consume(end, stopped, 50))
        assertNotNull(r.consume(end, stopped, 51))
    }

    @Test fun changedPlayerSongSessionAndManualActionsWin() {
        val r = SceneRecall()
        for (a in listOf(original, stopped.copy(playing = null), stopped.copy(source = "radio"),
            stopped.copy(session = "session2"), stopped.copy(track = "song2"), stopped.copy(revision = 5))) {
            r.remember(end, original, 0)
            assertNotNull(r.consume(end, a, 1))
        }
        r.remember(end, original, 10)
        r.observe(original)
        r.observe(stopped)
        assertFalse(r.has(end))
    }

    @Test fun shortReconnectCanRestoreButNeverUsesWakeOrTripTickets() {
        val r = SceneRecall()
        r.remember(SceneEvent.CONNECT, original, 0)
        assertNotNull(r.consume(SceneEvent.WAKE, stopped, 1))
        assertNull(r.consume(SceneEvent.CONNECT, stopped, 60_000L))
        r.remember(SceneEvent.CONNECT, original, 1)
        assertNotNull(r.consume(SceneEvent.CONNECT, stopped, 900_002L))
        r.remember(SceneEvent.WAKE, original, 1)
        assertNotNull(r.consume(SceneEvent.WAKE, stopped, 0))
        r.remember(end, original, 1)
        r.clear()
        assertFalse(r.has(end))
    }

    @Test fun onlyProtectActionsThatWerePairedForThisNavigation() {
        val rule = SceneRule(true, setOf(SceneAction.PAUSE, SceneAction.LYRICS_OFF), restoreTrip = true)
        val trip = SceneTrip.start(rule)!!
        assertTrue(trip.protects(SceneAction.RESUME))
        assertTrue(trip.protects(SceneAction.LYRICS_ON))
        assertFalse(trip.protects(SceneAction.PAUSE))
        assertFalse(trip.protects(SceneAction.NEXT_WALL))
        assertFalse(SceneTrip.start(rule.copy(actions = setOf(SceneAction.LYRICS_OFF)))!!.protects(SceneAction.RESUME))
        assertNull(SceneTrip.start(rule.copy(enabled = false)))
        assertNull(SceneTrip.start(rule.copy(restoreTrip = false)))
        assertNull(SceneTrip.start(SceneEvent.NAV_END.normalize(rule)))
    }

    @Test fun explicitPlayRemainsAvailableAndRestoreIsOnlyForPairedEvents() {
        val wake = SceneEvent.WAKE
        assertEquals(setOf(SceneAction.RESTORE), wake.decode(null))
        assertEquals(setOf(SceneAction.RESUME), wake.decode("RESUME"))
        assertEquals(setOf(SceneAction.RESTORE), wake.toggle(setOf(SceneAction.RESUME), SceneAction.RESTORE))
        assertTrue(SceneEvent.CONNECT.accepts(SceneAction.RESTORE))
        assertFalse(SceneEvent.BOOT.accepts(SceneAction.RESTORE))
        assertFalse(SceneEvent.NAV_END.accepts(SceneAction.RESTORE))
    }
}
