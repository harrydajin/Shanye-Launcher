package com.example.carlauncher.scene

import org.junit.Assert.*
import org.junit.Test

class SceneGoalsTest {
    private val nav = SceneRule(false, SceneEvent.NAV_START.suggested, restoreTrip = true)
    private fun SceneGoal.status(rule: SceneRule) = state(rule, emptyList())

    @Test fun simpleControlsRoundTripThroughRealRules() {
        for (goal in SceneGoal.values()) {
            val event = goal.event ?: continue
            val base = SceneRule(false, event.suggested, restoreTrip = goal.isNav)
            assertEquals(GoalState.OFF, goal.status(base))
            val next = requireNotNull(goal.change(base, emptyList(), true))
            assertEquals(GoalState.ON, goal.status(next))
            assertEquals(setOf(goal.action), next.actions)
            assertEquals(next, event.normalize(next))
            assertNull(goal.change(next, emptyList(), true))
            assertEquals(base, goal.change(next, emptyList(), false))
        }
    }

    @Test fun navigationShortcutsNeverEraseEachOther() {
        val music = SceneGoal.NAV_MUSIC
        val lyrics = SceneGoal.LYRICS
        val first = requireNotNull(music.change(nav, emptyList(), true))
        assertEquals(GoalState.OFF, lyrics.status(first))
        val both = requireNotNull(lyrics.change(first, emptyList(), true))
        assertTrue(both.restoreTrip)
        assertEquals(setOf(SceneAction.PAUSE, SceneAction.LYRICS_OFF), both.actions)
        assertEquals(first, lyrics.change(both, emptyList(), false))
        val onlyLyrics = requireNotNull(music.change(both, emptyList(), false))
        assertTrue(onlyLyrics.enabled && onlyLyrics.restoreTrip)
        assertEquals(GoalState.ON, lyrics.status(onlyLyrics))
    }

    @Test fun existingSchedulesConditionsOrNonTemporaryLyricsAlwaysOpenEditor() {
        val custom = listOf(nav.copy(delaySeconds = 5), nav.copy(time = SceneTime.night),
            nav.copy(requirePhone = true), nav.copy(enabled = true, restoreTrip = false),
            nav.copy(actions = setOf(SceneAction.COLLAPSE)), nav.copy(enabled = true,
                actions = setOf(SceneAction.LYRICS_OFF, SceneAction.PAUSE, SceneAction.NEXT_WALL)))
        for (rule in custom) for (g in listOf(SceneGoal.NAV_MUSIC, SceneGoal.LYRICS)) {
            assertEquals(GoalState.CUSTOM, g.status(rule))
            assertNull(g.change(rule, emptyList(), true))
            assertNull(g.change(rule, emptyList(), false))
        }
        assertNull(SceneGoal.NAV_MUSIC.change(nav, listOf(nav.copy(time = SceneTime.morning)), true))
    }
}
