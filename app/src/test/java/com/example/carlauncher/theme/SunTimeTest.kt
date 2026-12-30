package com.example.carlauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class SunTimeTest {

    @Test
    fun calcDarkness_dayAndNightAreStable() {
        val sr = LocalTime.of(6, 0)
        val ss = LocalTime.of(18, 0)
        assertEquals(1f, SunTime.calcDarkness(LocalTime.of(23, 0), sr, ss), 0.0001f)
        assertEquals(1f, SunTime.calcDarkness(LocalTime.of(0, 0), sr, ss), 0.0001f)
        assertEquals(0f, SunTime.calcDarkness(LocalTime.of(12, 0), sr, ss), 0.0001f)
        assertEquals(0f, SunTime.calcDarkness(LocalTime.of(17, 30), sr, ss), 0.0001f)
    }

    @Test
    fun calcDarkness_transitionsAreSmoothAndMonotonic() {
        val sr = LocalTime.of(6, 0)
        val ss = LocalTime.of(18, 0)
        // 日出窗口 5:40~6:20，正中间 6:00 应为 0.5
        assertEquals(0.5f, SunTime.calcDarkness(LocalTime.of(6, 0), sr, ss), 0.0001f)
        assertEquals(0.5f, SunTime.calcDarkness(LocalTime.of(18, 0), sr, ss), 0.0001f)
        val dawn = listOf(5 to 35, 5 to 40, 5 to 50, 6 to 0, 6 to 10, 6 to 20, 6 to 25)
            .map { (h, m) -> SunTime.calcDarkness(LocalTime.of(h, m), sr, ss) }
        for (i in 1 until dawn.size) assertTrue("清晨应单调变亮", dawn[i] <= dawn[i - 1] + 0.0001f)
        val dusk = listOf(17 to 35, 17 to 40, 17 to 50, 18 to 0, 18 to 10, 18 to 20, 18 to 25)
            .map { (h, m) -> SunTime.calcDarkness(LocalTime.of(h, m), sr, ss) }
        for (i in 1 until dusk.size) assertTrue("黄昏应单调变暗", dusk[i] >= dusk[i - 1] - 0.0001f)
    }

    @Test
    fun fallbackDarkness_matchesFixedSchedule() {
        assertEquals(1f, SunTime.fallbackDarkness(LocalTime.of(5, 0)), 0.0001f)
        assertEquals(0.5f, SunTime.fallbackDarkness(LocalTime.of(6, 30)), 0.0001f)
        assertEquals(0f, SunTime.fallbackDarkness(LocalTime.of(12, 0)), 0.0001f)
        assertEquals(0.5f, SunTime.fallbackDarkness(LocalTime.of(18, 0)), 0.0001f)
        assertEquals(1f, SunTime.fallbackDarkness(LocalTime.of(20, 0)), 0.0001f)
    }

    @Test
    fun sunriseSunset_jinchengSummerAndWinterAreReasonable() {
        val zone = ZoneId.of("Asia/Shanghai")
        val summer = SunTime.sunriseSunset(LocalDate.of(2026, 6, 21), 35.49, 112.85, zone)
        val winter = SunTime.sunriseSunset(LocalDate.of(2026, 12, 21), 35.49, 112.85, zone)
        assertTrue("夏天日出应在 5 点前后", summer.first < LocalTime.of(6, 0))
        assertTrue("夏天日落应在 19 点之后", summer.second > LocalTime.of(19, 0))
        assertTrue("冬天日出应在 7 点之后", winter.first > LocalTime.of(7, 0))
        assertTrue("冬天日落应在 18 点之前", winter.second < LocalTime.of(18, 0))
        assertTrue(winter.first.isBefore(winter.second))
    }

    @Test
    fun sunriseSunset_polarDayAndNightFallBack() {
        val zone = ZoneId.of("UTC")
        val day = SunTime.sunriseSunset(LocalDate.of(2026, 6, 21), 80.0, 0.0, zone)
        assertEquals(LocalTime.of(0, 0), day.first)
        assertEquals(LocalTime.of(23, 59), day.second)
        val night = SunTime.sunriseSunset(LocalDate.of(2026, 12, 21), 80.0, 0.0, zone)
        assertEquals(LocalTime.of(6, 0), night.first)
        assertEquals(LocalTime.of(18, 0), night.second)
    }
}