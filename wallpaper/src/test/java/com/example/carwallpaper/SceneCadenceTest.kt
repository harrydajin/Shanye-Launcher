package com.example.carwallpaper

import org.junit.Assert.assertTrue
import org.junit.Test

class SceneCadenceTest {
    @Test fun unevenFramesUseWholeRefreshStepsUntilResume() {
        val slow = SceneCadence(59f)
        slow.reset(0)
        for (i in 0L..45L) slow.interval(i*29_000_000L)
        assertTrue(slow.interval(1_400_000_000L) in 17_000_000L..33_000_000L)
        assertTrue(slow.presentation(10_000_000_000L) in 10_050_000_000L..10_066_000_000L)
        slow.reset(5_000_000_000L)
        assertTrue(slow.presentation(10_000_000_000L) == 0L)
        for (i in 0L..80L) slow.interval(5_000_000_000L+i*16_900_000L)
        assertTrue(slow.interval(6_400_000_000L) < 16_000_000L)
    }

    @Test fun lowRefreshIsNeverHalved() {
        val slow = SceneCadence(30f)
        slow.reset(0)
        for (i in 0L..24L) slow.interval(i*55_000_000L)
        assertTrue(slow.interval(1_400_000_000L) < 33_000_000L)
    }
}
