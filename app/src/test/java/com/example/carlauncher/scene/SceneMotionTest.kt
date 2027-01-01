package com.example.carlauncher.scene

import org.junit.Assert.*
import org.junit.Test

class SceneMotionTest {
    private val model = SceneMotion()
    private fun sample(at: Long, speed: Float = 15f, rpm: Int? = 1200, nav: Boolean = false, rpmAt: Long = at) =
        SceneSample(speed, at, rpm, rpmAt, navigating = nav).read(at, 1000000 + at)
    private fun feed(from: Long, until: Long, speed: Float, rpm: Int?, nav: Boolean = false) =
        (from..until step 1000).mapNotNull { model.accept(sample(it, speed, rpm, nav), it) }

    @Test fun independentClocksPreferRealZeroRejectDemoAndStaleFrames() {
        val raw = SceneSample(0f, 1000, 0, 1, 45, 1000000)
        val car = raw.read(3999, 1000100)
        assertEquals(0f, car.speed)
        assertFalse(car.stopped)
        assertEquals(MotionSource.OBD, car.source)
        assertEquals(MotionSource.MAP, raw.read(4000, 1000100).source)
        assertEquals(MotionSource.NONE, raw.read(4000, 1003000).source)
        assertEquals(MotionSource.NONE, raw.read(4000, 999999).source)
        assertEquals(MotionSource.NONE, raw.copy(demo = true).read(4000, 1000100).source)
        assertNull(raw.read(7000, 1008000).rpm)
    }

    @Test fun consecutiveRealSamplesOnly() {
        assertNull(model.accept(sample(1000), 1000))
        assertNull(model.accept(sample(1000), 6000))
        assertNull(model.accept(sample(7000), 7000))
        assertTrue(feed(8000,9000,8f,900).isEmpty())
        assertEquals(listOf(SceneEvent.DEPART), feed(10000,20000,8f,900))
        assertTrue(feed(21000,180000,0f,700).isEmpty())
        assertEquals(MotionPhase.WAITING, model.phase)
        assertTrue(feed(181000,190000,10f,950).isEmpty())
    }

    @Test fun movingThenStoppedWithNoEngineAndNoNavigation() {
        assertEquals(listOf(SceneEvent.DEPART), feed(1000,5000,5f,800))
        assertTrue(feed(6000,130000,0f,0,true).isEmpty())
        assertTrue(feed(131000,260000,0f,null).isEmpty())
        assertTrue(feed(261000,350000,0f,0).isEmpty())
        assertEquals(listOf(SceneEvent.TRIP_END), feed(351000,361000,0f,0))
        assertEquals(MotionPhase.ENDED, model.phase)
        assertEquals(listOf(SceneEvent.DEPART), feed(362000,375000,30f,1000))
    }

    @Test fun screenOffInterruptsEvidenceAndWakeNeverReplaysEnd() {
        assertEquals(listOf(SceneEvent.DEPART), feed(1000,5000,15f,900))
        model.interrupted(newSession = false)
        assertTrue(feed(7000,14000,15f,1000).isEmpty())
        assertTrue(feed(15000,100000,0f,0).isEmpty())
        model.interrupted(newSession = true)
        assertTrue(feed(200000,360000,0f,0).isEmpty())
        assertEquals(listOf(SceneEvent.DEPART), feed(361000,366000,20f,1000))
    }

    @Test fun noEndFromDisconnectedOrFrozenRpm() {
        feed(1000,5000,12f,1200)
        assertTrue(feed(6000,70000,0f,0).isEmpty())
        assertTrue(feed(79000,130000,0f,0).isEmpty())
        for (now in 131000L..239000L step 1000)
            assertNull(model.accept(sample(now, 0f, 0, rpmAt = 130000L), now))
        assertNull(model.accept(SceneSample().read(250000,300000),250000))
        assertEquals(MotionPhase.UNKNOWN, model.phase)
    }
}
