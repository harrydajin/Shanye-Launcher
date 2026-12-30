package com.example.carlauncher.nav

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class NavCountdownTest {
    @Test fun microphoneMeterDoesNotCancelPreviewButStillGuardsDeparture() {
        for (level in listOf(0f, .03f, .39f, .02f, 1f)) {
            assertFalse(NavCountdown.stopOnLevel(0, level))
            assertEquals(level > .30f, NavCountdown.stopOnLevel(4, level))
        }
    }

    @Test fun returningMicrophoneDoesNotNeedTheSpeechDoneBroadcastToWinTheRace() {
        assertTrue(NavCountdown.keepOnBegin(true, 4, false))
        assertFalse(NavCountdown.keepOnBegin(false, 4, false))
        assertFalse(NavCountdown.keepOnBegin(true, 0, false))
        assertTrue(NavCountdown.keepOnBegin(true, 0, true))
        assertFalse(NavCountdown.keepOnBegin(false, 0, true))
    }

    @Test fun blankTurnAndFillerAreNotASelectionButRealCorrectionsInterrupt() {
        for (s in listOf("", "  ", "。", "嗯", "呃。", "嗯，嗯")) {
            assertTrue(s, NavCountdown.ignoreNoise(2, s))
            assertFalse(s, NavCountdown.ignoreNoise(0, s))
        }
        for (s in listOf("等", "等等", "先别", "取消", "停", "不", "第二个", "嗯，改成第三个", "确认路线", "确认"))
            assertFalse(s, NavCountdown.ignoreNoise(3, s))
    }

    @Test fun fiveSecondsIncludeTimeSpentCheckingMap() = runBlocking {
        var now = 0L
        val ticks = mutableListOf<Pair<Int, Long>>()
        val ready = NavCountdown.await({ now }, { now += 60L; true }, { ticks += it to now }) { now += it }
        assertTrue(ready)
        assertEquals(listOf(5 to 0L, 4 to 1000L, 3 to 2000L, 2 to 3000L, 1 to 4000L), ticks)
        assertEquals(5060L, now)
    }

    @Test fun staleSelectionAndBackgroundMapCannotFinishEvenOnFinalCheck() = runBlocking {
        for (invalidAt in 0..5) {
            var now = 0L
            var checks = 0
            assertFalse(NavCountdown.await({ now }, { checks++ != invalidAt }, {}) { now += it })
        }
        var now = 0L
        assertFalse(NavCountdown.await({ now }, { now += 1300L; true }, {}) { now += it })
    }

    @Test fun cancelledTimerCannotRaceNewSelectionOrManualConfirmation() = runBlocking {
        val waiting = CompletableDeferred<Unit>()
        var completions = 0
        val prior = launch {
            var now = 0L
            if (NavCountdown.await({ now }, { true }, {}) {
                now += it
                if (now == 5000L) { waiting.complete(Unit); awaitCancellation() }
            }) completions++
        }
        waiting.await()
        prior.cancelAndJoin()
        var now = 0L
        if (NavCountdown.await({ now }, { true }, {}) { now += it }) completions++
        assertEquals(1, completions)
    }
}
