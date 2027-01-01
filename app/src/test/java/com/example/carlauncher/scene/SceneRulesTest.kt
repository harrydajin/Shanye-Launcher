package com.example.carlauncher.scene

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import com.example.carlauncher.scene.SceneSignal.*

class SceneRulesTest {
    @Test fun screenWakeRequiresOneRealThirtySecondInterval() {
        val detector = SceneWake()
        assertFalse(detector.screen(true, 55_000L))
        assertFalse(detector.screen(false, 56_000L))
        assertFalse(detector.screen(true, 85_999L))
        assertFalse(detector.screen(false, 100_000L))
        assertFalse(detector.screen(false, 125_000L))
        assertTrue(detector.screen(true, 130_000L))
        assertFalse(detector.screen(true, 140_000L))
        detector.screen(false, 144_000L)
        assertFalse(detector.screen(true, 1L))
    }

    @Test fun compatibleRulesKeepActionsAndNoExtrasByDefault() {
        val saved = SceneEvent.NAV_START.decode("COLLAPSE,LYRICS_OFF,NEXT_WALL")
        val original = SceneRule(true, saved)
        assertEquals(original, SceneEvent.NAV_START.normalize(original))
        assertEquals("", original.limits())
        val previous = SceneEvent.WAKE.toggle(saved, SceneAction.PREV_WALL)
        assertTrue(SceneAction.PREV_WALL in previous)
        assertFalse(SceneAction.NEXT_WALL in previous)
        assertEquals(3, previous.size)
        val invalid = SceneRule(true, setOf(SceneAction.OPEN_MUSIC), -1, true, true)
        val phone = SceneEvent.DISCONNECT.normalize(invalid)
        assertFalse(phone.enabled)
        assertFalse(phone.requirePhone)
        assertTrue(phone.outsideNavigation)
        assertEquals(0, phone.delaySeconds)
        assertFalse(SceneEvent.NAV_END.normalize(invalid).outsideNavigation)
        assertEquals(0, SceneEvent.BOOT.normalize(invalid.copy(delaySeconds = 99999)).delaySeconds)
        for (s in SceneRule.delays) assertEquals(s, SceneEvent.BOOT.normalize(invalid.copy(delaySeconds = s)).delaySeconds)
    }

    @Test fun guardChecksFreshStateAfterDelay() {
        val both = SceneEvent.WAKE.normalize(SceneRule(true, SceneEvent.WAKE.suggested, 5, true, true))
        assertNotNull(both.skipAtExecution(SceneEvent.WAKE, OFF, OFF))
        assertNotNull(both.skipAtExecution(SceneEvent.WAKE, UNKNOWN, OFF))
        assertNotNull(both.skipAtExecution(SceneEvent.WAKE, ON, ON))
        assertNotNull(both.skipAtExecution(SceneEvent.WAKE, ON, UNKNOWN))
        assertNull(both.skipAtExecution(SceneEvent.WAKE, ON, OFF))
        val base = SceneRule(true, setOf(SceneAction.PAUSE))
        assertNotNull(base.skipAtExecution(SceneEvent.DISCONNECT, CHANGING, OFF))
        assertNotNull(base.skipAtExecution(SceneEvent.CONNECT, OFF, OFF))
        assertNotNull(base.skipAtExecution(SceneEvent.NAV_END, ON, ON))
        assertNotNull(base.skipAtExecution(SceneEvent.NAV_START, ON, UNKNOWN))
        assertNull(base.skipAtExecution(SceneEvent.NAV_END, UNKNOWN, OFF))
    }

    @Test fun pairingCancelsDisconnectEvenBeforePhoneReconnected() = runBlocking {
        assertEquals(CHANGING, SceneSignal.phone(1, false))
        assertEquals(CHANGING, SceneSignal.phone(6, false))
        assertEquals(UNKNOWN, SceneSignal.phone(-1, false))
        val emitted = mutableListOf<SceneEvent>()
        val cancelled = mutableListOf<SceneEvent>()
        var disconnectDelays = 0
        observeSceneEdges(flowOf(ON, OFF, CHANGING, ON, OFF, OFF, UNKNOWN, ON, OFF),
            SceneEvent.CONNECT, SceneEvent.DISCONNECT, 3000L, { cancelled += it }, { it },
            settle = { if (it == 3000L && ++disconnectDelays == 1) awaitCancellation() }
        ) { event, captured -> assertEquals(event, captured); emitted += event }
        assertEquals(3, disconnectDelays)
        assertEquals(listOf(SceneEvent.DISCONNECT, SceneEvent.DISCONNECT), emitted)
        assertTrue(SceneEvent.DISCONNECT in cancelled)
    }

    @Test fun navigationDebounceRejectsTransientEndAndRebaselinesAfterDemo() = runBlocking {
        assertEquals(UNKNOWN, SceneSignal.navigation(true, true))
        val emitted = mutableListOf<SceneEvent>()
        var firstEnd = true
        var version = 0
        observeSceneEdges(flowOf(OFF, ON, ON, OFF, ON, UNKNOWN, OFF, ON, OFF),
            SceneEvent.NAV_START, SceneEvent.NAV_END, 6000L, {}, { version }, settle = {
                version++
                if (it == 6000L && firstEnd) {
                    firstEnd = false
                    awaitCancellation()
                }
            }
        ) { event, captured ->
            assertEquals(version - 1, captured)
            emitted += event
        }
        assertEquals(listOf(SceneEvent.NAV_START, SceneEvent.NAV_START, SceneEvent.NAV_END), emitted)
    }

    @Test fun historyIsBoundedAndSurvivesInvalidEntries() {
        val rows = (1..16).map { SceneRecord(SceneEvent.WAKE, it.toLong(), it % 2 == 0, "测试 · $it") }
        assertEquals(rows.take(12), SceneRecord.decode(SceneRecord.encode(rows)))
        assertTrue(SceneRecord.decode(null).isEmpty())
        assertTrue(SceneRecord.decode("bad-json").isEmpty())
        val partial = SceneRecord.encode(rows.take(1)).replaceFirst("[", "[null,{},")
        assertEquals(rows.take(1), SceneRecord.decode(partial))
    }
    @Test fun noReplayOnBootServiceLossOrDemo() {
        val edge = SceneEdge(SceneEvent.NAV_START, SceneEvent.NAV_END)
        assertNull(edge.accept(true))
        assertNull(edge.accept(true))
        assertNull(edge.accept(null))
        assertNull(edge.accept(false))
        assertEquals(SceneEvent.NAV_START, edge.accept(true))
        assertEquals(SceneEvent.NAV_END, edge.accept(false))
        assertNull(edge.accept(false))
    }

    @Test fun phoneEventsAreTransitionsAndNotPolls() {
        val edge = SceneEdge(SceneEvent.CONNECT, SceneEvent.DISCONNECT)
        val events = listOf(false, true, true, true, null, true, false, false).mapNotNull(edge::accept)
        assertEquals(listOf(SceneEvent.CONNECT, SceneEvent.DISCONNECT), events)
    }

    @Test fun mutuallyExclusiveActionsAndRestrictedAppLaunch() {
        val nav = SceneEvent.NAV_START
        assertTrue(nav.decode("OPEN_MUSIC,OPEN_MAP,unknown").isEmpty())
        assertEquals(setOf(SceneAction.LYRICS_ON), nav.toggle(nav.suggested, SceneAction.LYRICS_ON))
        assertEquals(setOf(SceneAction.RESUME), nav.toggle(setOf(SceneAction.PAUSE), SceneAction.RESUME))
        assertTrue(nav.toggle(nav.suggested, SceneAction.LYRICS_OFF).isEmpty())
        assertEquals(setOf(SceneAction.OPEN_MUSIC), SceneEvent.BOOT.toggle(
            SceneEvent.BOOT.suggested, SceneAction.OPEN_MUSIC))
        assertTrue(SceneEvent.BOOT.decode("").isEmpty())
        assertEquals(SceneEvent.CONNECT.suggested, SceneEvent.CONNECT.decode(null))
    }

    @Test fun quickReconnectAfterConfirmedDisconnectIsANewSession() {
        val cd = SceneCooldown()
        assertTrue(cd.allow(SceneEvent.CONNECT, 100L))
        assertTrue(cd.allow(SceneEvent.NAV_START, 100L))
        cd.stable(SceneEvent.DISCONNECT)
        assertTrue(cd.allow(SceneEvent.CONNECT, 5200L))
        assertFalse(cd.allow(SceneEvent.NAV_START, 5500L))
        cd.stable(SceneEvent.NAV_END)
        assertTrue(cd.allow(SceneEvent.NAV_START, 8200L))
    }

    @Test fun cooldownIsPerTrigger() {
        val cd = SceneCooldown()
        assertTrue(cd.allow(SceneEvent.CONNECT, 10L))
        assertFalse(cd.allow(SceneEvent.CONNECT, 9000L))
        assertTrue(cd.allow(SceneEvent.NAV_START, 9001L))
        assertTrue(cd.allow(SceneEvent.CONNECT, 10010L))
    }
}
