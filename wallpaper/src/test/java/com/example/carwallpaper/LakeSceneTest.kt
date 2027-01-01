package com.example.carwallpaper

import com.example.carshared.DayNightTransition
import org.junit.Assert.*
import org.junit.Test

class LakeSceneTest {
    @Test fun firstLaunchUsesBundledLakeWithoutAnyFileLookup() {
        for (saved in listOf(null, "", "   ", LakeScene.PATH)) {
            assertEquals(LakeScene.PATH, SceneStore.resolveKey(saved) { error("Unexpected file lookup") })
        }
    }

    @Test fun explicitSelectionWinsAndUnavailableFilesCanRecover() {
        assertEquals(MtFujiScene.PATH, SceneStore.resolveKey(MtFujiScene.PATH) { it })
        val saved = "/wallpapers/import_drive.mpkg"
        assertEquals(saved, SceneStore.resolveKey(saved) { it })
        assertEquals(LakeScene.PATH, SceneStore.resolveKey(saved) { null })
        assertEquals(saved, SceneStore.resolveKey(saved) { it })
        assertEquals(LakeScene.PATH, SceneStore.resolveKey("special:unknown") { null })
    }

    @Test fun nativeSpecialPathsAreExplicit() {
        assertTrue(LakeScene.isLandscape(LakeScene.PATH))
        assertTrue(LakeScene.isLandscape(MtFujiScene.PATH))
        assertFalse(LakeScene.isLandscape("special:unknown"))
        assertFalse(LakeScene.isLandscape(null))
        assertEquals(3, LakeScene.assets.distinct().size)
        assertTrue(LakeScene.assets.all { it.startsWith("wallpapers/lake/") })
    }

    @Test fun solarCurveHasThreePlateausAndNoDiscontinuity() {
        assertEquals(LakeScene.Light.DAY, LakeScene.light(30f))
        assertEquals(LakeScene.Light.DAY, LakeScene.light(Float.NaN))
        assertEquals(LakeScene.Light.DUSK, LakeScene.light(0f))
        assertEquals(LakeScene.Light.NIGHT, LakeScene.light(-20f))
        var previous = LakeScene.Light.NIGHT
        for (i in -1000..1100) {
            val l = LakeScene.light(i / 100f)
            assertEquals(1f, l.day + l.dusk + l.night, .00001f)
            assertTrue(l.day - previous.day in 0f..0.002f)
            assertTrue(previous.night - l.night in 0f..0.002f)
            assertEquals(0f, l.day * l.night, 0f)
            previous = l
        }
    }

    @Test fun reversingDuringFadeStartsFromVisibleColor() {
        val blend = LakeScene.Lighting()
        val duration = DayNightTransition.DURATION_MS
        blend.update(100L, LakeScene.Light.NIGHT)
        assertEquals(1f, blend.night, 0f)
        blend.update(120L, LakeScene.Light.DAY)
        val mid = 120L + duration / 2
        blend.update(mid, LakeScene.Light.DUSK)
        assertEquals(.5f, blend.day, .001f)
        assertEquals(.5f, blend.night, .001f)
        blend.update(mid + duration)
        assertEquals(0f, blend.day + blend.night, 0f)
    }

    @Test fun hearthHasSmoothLocalMotionAndSlowerReflectedLightAfterLongUptime() {
        val hearth = LakeScene.Hearth()
        val start = 100L * 24 * 60 * 60 * 1000
        hearth.update(start)
        var low = 1f
        var high = 0f
        for (i in 1..3600) {
            val flame = hearth.flame
            val glow = hearth.warmth
            val drift = hearth.drift
            hearth.update(start + i * 33L)
            assertTrue(hearth.flame in 0f..1f && hearth.warmth in 0f..1f)
            assertTrue(kotlin.math.abs(hearth.drift) < .0028f)
            assertEquals(flame, hearth.flame, .04f)
            assertEquals(glow, hearth.warmth, .029f)
            assertEquals(drift, hearth.drift, .00015f)
            low = minOf(low, hearth.warmth)
            high = maxOf(high, hearth.warmth)
        }
        assertTrue(low < .1f && high > .9f)
    }

    @Test fun hearthKeepsVisibleContrastAcrossShortViewingWindows() {
        val hearth = LakeScene.Hearth()
        for (start in 0L..180_000L step 500L) {
            var low = 1f
            var high = 0f
            for (ms in start..start + 8_000L step 100L) {
                hearth.update(ms)
                low = minOf(low, hearth.flame)
                high = maxOf(high, hearth.flame)
            }
            assertTrue("Low contrast at ${start}ms", high - low > .60f)
        }
    }

    @Test fun birdsGlideBetweenBurstsAndLeaveTheScreen() {
        assertTrue(LakeBirds.visibility(0f, 1f) > .5f)
        assertEquals(13, LakeBirds.flights.size)
        for (bird in LakeBirds.flights) {
            assertTrue(bird.crossing < bird.period)
            val frames = (0..bird.crossing * 30).map { LakeBirds.frame(it / 30f, bird) }
            assertTrue(frames.all { it in 0 until LakeBirds.ROWS * LakeBirds.COLS })
            assertTrue(frames.count { it == 0 } > frames.size / 3)
            assertTrue(frames.distinct().size >= 10)
        }
    }
}
