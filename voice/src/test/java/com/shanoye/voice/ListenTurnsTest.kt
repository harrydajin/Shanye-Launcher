package com.shanoye.voice

import org.junit.Assert.*
import org.junit.Test

class ListenTurnsTest {
    @Test fun cancelThenListenDropsLateCloudResultAndCompletesLocalOnce() {
        val turns = ListenTurns()
        val cloud = turns.begin()!!
        assertNull(turns.begin())
        turns.cancel()
        val local = turns.begin()!!
        assertFalse(turns.finish(cloud))
        assertTrue(turns.current(local))
        assertTrue(turns.finish(local))
        assertFalse(turns.finish(local))
        assertNotNull(turns.begin())
    }
}
