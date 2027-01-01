package com.example.carlauncher.ui

import org.junit.Assert.*
import org.junit.Test

class UpdateScheduleTest {
    @Test fun respectsDailyLimitAndClockCorrection() {
        val h = UpdateSchedule.HOUR
        assertTrue(UpdateSchedule.due(2*h, 0, true))
        assertFalse(UpdateSchedule.due(24*h, h, true))
        assertTrue(UpdateSchedule.due(25*h, h, true))
        assertFalse(UpdateSchedule.due(h+1, h, false))
        assertTrue(UpdateSchedule.due(2*h, h, false))
        assertTrue(UpdateSchedule.due(h, 2*h, true))
    }
    @Test fun separateNoticesForDifferentToolsAndVersions() {
        val tools = mapOf("app" to "0.7.53", "voice" to "1.0.75", "wallpaper" to "")
        assertEquals(mapOf("voice" to "1.0.75"), UpdateSchedule.fresh(tools) {
            if (it == "app") "0.7.53" else "1.0.74"
        })
    }
}
