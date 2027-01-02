package com.shanoye.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class WakeProfileTest {
    @Test fun bothStagesOfPackageReplacementGetAFastRetry() {
        assertEquals(3000L, wakeRetryDelay(true, 0))
        assertEquals(30000L, wakeRetryDelay(false, 0))
        assertEquals(5000L, wakeRetryDelay(true, 1))
        assertEquals(30000L, wakeRetryDelay(false, 1))
        assertEquals(60000L, wakeRetryDelay(true, 2))
        assertEquals(60000L, wakeRetryDelay(false, 3))
        assertEquals(300000L, wakeRetryDelay(true, 128))
    }
    @Test fun changingEitherSettingRequiresANewListener() {
        val running = SherpaWake.Profile("你好小野", false, false)
        assertNotEquals(running, running.copy(input = WakeInput.MONO))
        assertNotEquals(running, running.copy(input = WakeInput.LEFT))
        assertNotEquals(running, running.copy(systemAec = false))
        assertNotEquals(running, SherpaWake.Profile("你好小野", false, true))
        assertEquals(running, SherpaWake.Profile("你好小野", false, false))
        assertNotEquals(running, SherpaWake.Profile("你好小野", true, false))
        assertNotEquals(running, SherpaWake.Profile("小野小野", false, false))
    }
}
