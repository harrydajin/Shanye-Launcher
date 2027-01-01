package com.shanoye.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class WakeProfileTest {
    @Test fun changingEitherSettingRequiresANewListener() {
        val running = SherpaWake.Profile("你好小野", false)
        assertEquals(running, SherpaWake.Profile("你好小野", false))
        assertNotEquals(running, SherpaWake.Profile("你好小野", true))
        assertNotEquals(running, SherpaWake.Profile("小野小野", false))
    }
}
