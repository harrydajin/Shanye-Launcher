package com.example.carlauncher.nav

import com.example.carlauncher.nav.AmapPollPolicy.Probe
import org.junit.Assert.*
import org.junit.Test

class AmapPollPolicyTest {
    private val now = 80_000L
    private val idle = NavState()
    private val active = NavState(active = true, rawText = "10001", lastFrameAt = now - 1500L)
    private val cruise = NavState(cruising = true, rawText = "10001", lastFrameAt = now - 5000L)
    private fun probe(nav: NavState = idle, screen: Boolean = true, shown: Boolean = false,
                      submit: Long = 0L, end: Boolean = false, low: Boolean = false) =
        AmapPollPolicy.choose(nav, now, screen, shown, submit, end, low)

    @Test fun idleDoesNotSelfScheduleFromResponse() {
        for (state in listOf(-1, 15, 40)) {
            assertEquals(Probe.PASSIVE, probe(idle.copy(amapState = state, amapStateAt = now)))
        }
    }

    @Test fun visibleAndIdleUsesSlowCadence() {
        assertEquals(Probe.BROWSE, probe(shown = true))
        assertFalse(AmapPollPolicy.due(Probe.BROWSE, Probe.BROWSE, 1000, 10999))
        assertTrue(AmapPollPolicy.due(Probe.BROWSE, Probe.BROWSE, 1000, 11000))
    }

    @Test fun freshGuidanceWinsEvenInForeground() {
        assertEquals(Probe.PASSIVE, probe(active, shown = true))
        assertEquals(Probe.PASSIVE, probe(active, submit = now - 2000))
    }

    @Test fun missedFramesProbeBeforeTimeout() {
        assertEquals(Probe.GAP, probe(active.copy(lastFrameAt = now - 2500)))
        assertFalse(AmapPollPolicy.due(Probe.GAP, Probe.GAP, 1000, 2999))
        assertTrue(AmapPollPolicy.due(Probe.GAP, Probe.GAP, 1000, 3000))
    }

    @Test fun noProbeAfterGraceOrTimeReversal() {
        assertEquals(Probe.PASSIVE, probe(active.copy(lastFrameAt = now - 30001)))
        assertEquals(Probe.PASSIVE, probe(active.copy(lastFrameAt = now + 1)))
        assertEquals(Probe.PASSIVE, probe(active.copy(rawText = "notification", lastFrameAt = now - 4000)))
    }

    @Test fun stationaryCruiseDoesNotKeepMapAlive() {
        assertEquals(Probe.PASSIVE, probe(cruise.copy(curSpeed = 0)))
        assertEquals(Probe.CRUISE, probe(cruise.copy(curSpeed = 30)))
        assertEquals(Probe.CRUISE, probe(cruise, shown = true))
        assertEquals(Probe.PASSIVE, probe(cruise.copy(lastFrameAt = now - 4000), shown = true))
        assertEquals(Probe.PASSIVE, probe(cruise.copy(curSpeed = 30, lastFrameAt = now - 12001)))
    }

    @Test fun screenOffOnlyRecoversExistingGuidance() {
        assertEquals(Probe.PASSIVE, probe(screen = false, shown = true))
        assertEquals(Probe.PASSIVE, probe(screen = false, submit = now - 1))
        assertEquals(Probe.PASSIVE, probe(cruise, screen = false, shown = true))
        assertEquals(Probe.GAP, probe(active.copy(lastFrameAt = now - 3_000), screen = false))
    }

    @Test fun userCommandsAreBoundedAndCanPreempt() {
        assertEquals(Probe.END, probe(active, end = true))
        assertEquals(Probe.SUBMIT, probe(submit = now - 5999))
        assertEquals(Probe.PASSIVE, probe(submit = now - 6000))
        assertTrue(AmapPollPolicy.due(Probe.END, Probe.SUBMIT, 1000, 1100))
        assertFalse(AmapPollPolicy.due(Probe.END, Probe.END, 1100, 1200))
    }

    @Test fun conserveDoesNotBlockGuidanceOrActions() {
        assertEquals(Probe.PASSIVE, probe(shown = true, low = true))
        assertEquals(Probe.PASSIVE, probe(cruise, shown = true, low = true))
        assertEquals(Probe.END, probe(active, end = true, low = true))
        assertEquals(Probe.SUBMIT, probe(submit = now, low = true))
        assertEquals(Probe.GAP, probe(active.copy(lastFrameAt = now - 3000), low = true))
    }

    @Test fun demoNeverSends() {
        assertEquals(Probe.PASSIVE, probe(active.copy(demo = true), shown = true, end = true))
        assertFalse(AmapPollPolicy.due(Probe.PASSIVE, Probe.GAP, -1, now))
    }

    private val pkg = "com.autonavi.amapauto"
    private val example = "** MEMINFO in pid 7913 [$pkg] **\r\n   TOTAL  3438058 1377984 33900 2017953 3424807\r\n   TOTAL: 3438058 TOTAL SWAP PSS: 2017953"
    @Test fun android10TotalIncludesSwapPss() {
        assertEquals(AmapMemory(7913, 3438058, 2017953), AmapMemory.parse(example, pkg))
    }

    @Test fun invalidCountersOrChangedPidContentsAreUnknown() {
        assertNull(AmapMemory.parse(example, "com.other"))
        assertNull(AmapMemory.parse(example + "\n" + example, pkg))
        assertNull(AmapMemory.parse(example.replace("2017953", "4017953"), pkg))
        assertNull(AmapMemory.parse("permission denied", pkg))
    }

    @Test fun thresholdHandling() {
        assertEquals(MapPressure.NORMAL, MapPressure.classify(null, false))
        assertEquals(MapPressure.WATCH, MapPressure.classify(600L*1024, false))
        assertEquals(MapPressure.REDUCE, MapPressure.classify(900L*1024, false))
        assertEquals(MapPressure.HIGH, MapPressure.classify(1600L*1024, false))
        assertEquals(MapPressure.HIGH, MapPressure.classify(null, true))
        assertEquals(MapPressure.CRITICAL, MapPressure.classify(1500L*1024, true))
    }

    @Test fun suppressOnlyAdjacentSuccessfulDuplicateMarkers() {
        val gate = AmapPreviewGate()
        var calls = 0
        fun send(id: Long, index: Int, ms: Long, ok: Boolean = true) =
            gate.send(id, index, ms) { calls++; ok }
        assertTrue(send(1, 0, 0))
        assertFalse(send(1, 0, 700))
        assertEquals(1, calls)
        assertTrue(send(1, 0, 750))
        assertTrue(send(1, 1, 751))
        assertTrue(send(1, 0, 752))
        assertTrue(send(2, 0, 753))
        gate.reset()
        assertFalse(send(2, 0, 754, false))
        assertTrue(send(2, 0, 755))
        assertEquals(7, calls)
    }
}
