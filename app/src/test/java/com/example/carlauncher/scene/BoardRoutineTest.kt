package com.example.carlauncher.scene

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class BoardRoutineTest {
    private val monday = LocalDateTime.of(2026, 12, 21, 8, 35)
    private val map = "org.example.maps"
    private fun day(n: Int, target: String = map, hour: Int = 8) =
        BoardDay.at(monday.plusDays(n.toLong()).withHour(hour)).copy(target = target)
    private val end = monday.toLocalDate().plusDays(12)
    private fun matches(vararg days: BoardDay) = RoutineModel.matches(days.toList(), end)
    private val work = BoardRoutine(SceneTime(SceneDays.WEEK, 360, 540), map)

    @Test fun progressCountsDistinctDaysWithoutSuggestingEarly() {
        val rows = listOf(day(0), day(0), day(1), day(2, ""))
        assertEquals(RoutineMatch(work, 2, 3), RoutineModel.progress(rows, end).single())
        assertTrue(RoutineModel.matches(rows, end).isEmpty())
        assertEquals(RoutineMatch(work, 3, 4), RoutineModel.matches(rows + day(3), end).single())
        assertTrue(RoutineModel.progress(listOf(day(0, "")), end).isEmpty())
    }

    @Test fun onlyFirstDeliberateActionWithinThreeMinutes() {
        val window = BoardingWindow()
        val d = day(0, "")
        assertNull(window.take(10))
        assertTrue(window.begin(d, 1000L, emptySet()))
        assertEquals(d, window.take(1000L + 179999))
        assertNull(window.take(1000L + 179999))
        assertFalse(window.begin(d, 200000, listOf(day(0))))
        assertNull(window.take(200001))
        assertTrue(window.begin(d, 200000, emptyList()))
        assertNull(window.take(380000))
        window.begin(d, 500000, emptyList())
        window.clear()
        assertNull(window.take(500010))
    }

    @Test fun overlappingWakeAndBootKeepTheOriginalDeadline() {
        val w = BoardingWindow()
        val d = day(0, "")
        assertTrue(w.begin(d, 1000L, emptyList()))
        assertFalse(w.begin(d, 3000L, setOf(d)))
        assertEquals(d, w.take(3100L))
        w.begin(d, 1000L, emptyList())
        w.begin(d, 3000L, setOf(d))
        assertNull(w.take(181000L))
    }

    @Test fun daysWithoutActionOrWithDifferentChoiceCountAgainstSuggestion() {
        val three = arrayOf(day(0), day(1), day(2))
        assertEquals(RoutineMatch(work, 3, 3), matches(*three).single())
        assertEquals(RoutineMatch(work, 3, 4), matches(*three, day(3, "")).single())
        assertEquals(RoutineMatch(work, 3, 4), matches(*three, day(3, "org.example.radio")).single())
        assertTrue(matches(*three, day(3, ""), day(4, "")).isEmpty())
        assertTrue(matches(*three, day(3, BoardRoutine.NEXT), day(4, BoardRoutine.NEXT)).isEmpty())
    }

    @Test fun repeatedTapsDuplicateRowsAndContradictoryRowsCannotTrainIt() {
        assertTrue(matches(day(0), day(0), day(0), day(1)).isEmpty())
        assertTrue(matches(day(0), day(1), day(2), day(2, "another.app")).isEmpty())
        assertTrue(matches(day(0, ""), day(1, ""), day(2, "")).isEmpty())
    }

    @Test fun weekendAndMorningRemainIndependent() {
        assertTrue(matches(day(0), day(1), day(5), day(2,hour = 9)).isEmpty())
        val found = matches(day(0), day(1), day(2), day(5,BoardRoutine.NEXT),
            day(6,BoardRoutine.NEXT), day(12,BoardRoutine.NEXT))
        assertEquals(2, found.size)
        assertTrue(found.single { it.routine.slide }.routine.time.days == SceneDays.WEEKEND)
        assertEquals(work, found.single { !it.routine.slide }.routine)
    }

    @Test fun boundsAndPersistence() {
        val recent = RoutineModel.recent(listOf(day(-16),day(-15),day(0),day(13)), end)
        assertEquals(setOf(day(-15), day(0)), recent)
        for (target in listOf("", map, BoardRoutine.PREVIOUS, BoardRoutine.NEXT)) {
            val original = day(1, target)
            assertEquals(original, BoardDay.decode(original.encode()))
        }
        assertEquals(work, BoardRoutine.decode(work.key))
        assertNull(BoardDay.decode("7/26/bad.pkg"))
        assertNull(BoardDay.decode("7/18/intent://a"))
        for (key in listOf("WEEK,0,1440/ok.pkg", "WEEK,360,540/intent:test", "WEEK,360,540/@extra",
            "bad", "WEEK,360,540/", "WEEK,360,540/com.sample/app", "DAILY,0,180/ok.pkg"))
            assertNull(key, BoardRoutine.decode(key))
    }

    @Test fun existingLaunchOrHintWinsInOverlappingTime() {
        fun rule(action: SceneAction) = SceneRule(true, setOf(action))
        val nav = rule(SceneAction.OPEN_MAP)
        assertTrue(RoutineModel.conflicts(work, listOf(nav)))
        assertTrue(RoutineModel.conflicts(work, listOf(rule(SceneAction.WORK_HINT))))
        assertFalse(RoutineModel.conflicts(work, listOf(nav.copy(enabled = false), nav.copy(time = SceneTime.night))))
        assertFalse(RoutineModel.conflicts(work, listOf(rule(SceneAction.NEXT_WALL))))
        assertTrue(RoutineModel.conflicts(work.copy(target = BoardRoutine.NEXT), listOf(rule(SceneAction.PREV_WALL))))
    }

    @Test fun proactiveOffersRespectDailyAndWeeklyLimits() {
        assertTrue(RoutineModel.allowed(31, null, null))
        assertFalse(RoutineModel.allowed(31, 31, null))
        assertFalse(RoutineModel.allowed(31, 30, 25))
        assertTrue(RoutineModel.allowed(31, 30, 24))
        assertFalse(RoutineModel.allowed(31, 32, null))
    }
}
