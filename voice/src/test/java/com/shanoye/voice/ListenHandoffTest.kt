package com.shanoye.voice

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ListenHandoffTest {
    @Test fun cancellingBeforeLocalOrCloudShutdownResumesExactlyOnce() {
        var resumes = 0
        val input = ListenHandoff { resumes++ }
        repeat(3) { index ->
            input.acquire() // service
            input.acquire() // recorder
            input.acquire() // local recognizer or network
            input.release()
            input.release()
            assertTrue(input.busy)
            assertEquals(index, resumes)
            input.release()
            assertFalse(input.busy)
            assertEquals(index + 1, resumes)
        }
    }

    @Test fun lateReleaseCannotReopenMicDuringNextCommand() {
        val returned = CountDownLatch(1)
        val input = ListenHandoff { returned.countDown() }
        val release = CountDownLatch(1)
        input.acquire()
        input.launch("record") { release.await(3, TimeUnit.SECONDS) }
        input.release()
        assertTrue(input.busy)
        input.acquire()
        release.countDown()
        assertFalse(returned.await(80, TimeUnit.MILLISECONDS))
        input.release()
        assertTrue(returned.await(3, TimeUnit.SECONDS))
        assertFalse(input.busy)
    }
}
