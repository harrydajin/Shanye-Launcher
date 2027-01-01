package com.shanoye.voice

import org.junit.Assert.*
import org.junit.Test

class VoiceReplayTest {
    @Test fun liveFailureReplaysFirstPartAndContinuesTheSameSentence() {
        val input = SpeechStream(interrupt = false)
        val audio = ShortArray(16000 * 4) { it.toShort() }
        val read = ShortArray(audio.size)
        input.append(audio, 0, 32000)
        assertEquals(24000, input.read(read, 0, 24000))
        input.rewind()
        assertTrue(input.replaying)
        input.append(audio, 32000, 32000)
        input.endCapture()
        assertEquals(64000, input.read(read, 0, read.size))
        assertFalse(input.replaying)
        assertArrayEquals(audio, read)
        assertEquals(-1, input.read(read, 0, 1))
    }

    @Test fun finalTimeoutDoesNotReplayTheNextSentence() {
        val input = SpeechStream(false)
        input.append(shortArrayOf(1, 2, 3, 4))
        val read = ShortArray(4)
        input.read(read, 0, 2)
        input.sealAtCursor()
        input.append(shortArrayOf(5, 6))
        input.rewind()
        assertFalse(input.accepting)
        assertEquals(2, input.read(read, 0, 4))
        assertArrayEquals(shortArrayOf(1, 2, 0, 0), read)
        input.close()
        input.rewind()
        assertEquals(-1, input.read(read, 0, 4))
    }

    @Test fun boundedAndNoWraparound() {
        val input = SpeechStream(false)
        input.append(ShortArray(16000 * 30) { if (it == 0) 42 else 1 })
        assertFalse(input.accepting)
        val buf = ShortArray(16000 * 30)
        assertEquals(16000 * 28, input.read(buf, 0, buf.size))
        assertEquals(42, buf[0].toInt())
    }

    @Test fun repeatedFailoverWithConcurrentCapturePreservesEverySample() {
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            repeat(100) { round ->
                val input = SpeechStream(false)
                val original = ShortArray(51000 + round) { (it * 29 + round).toShort() }
                val capture = worker.submit {
                    var start = 0
                    while (start < original.size) {
                        val n = minOf(640, original.size - start)
                        input.append(original, start, n)
                        start += n
                    }
                    input.endCapture()
                }
                val actual = ShortArray(original.size)
                val sent = 500 + round * 450
                var n = 0
                while (n < sent) {
                    val count = input.read(actual, n, minOf(640, sent - n))
                    assertTrue(count > 0)
                    n += count
                }
                input.rewind()
                n = 0
                while (n < original.size) {
                    val count = input.read(actual, n, minOf(1024, original.size - n))
                    assertTrue(count > 0)
                    n += count
                }
                capture.get()
                assertArrayEquals(original, actual)
                input.close()
                assertEquals(-1, input.read(actual, 0, 10))
            }
        } finally {
            worker.shutdownNow()
        }
    }

    @Test fun openingAndSilenceAreConsistent() {
        assertEquals(3000L, ListenPolicy.openMs(false,true))
        assertEquals(7000L, ListenPolicy.openMs(true,true))
        assertEquals(9000L, ListenPolicy.openMs(false,false))
        assertTrue(ListenPolicy.silent(false,"",""))
        assertFalse(ListenPolicy.silent(true,"",""))
        assertFalse(ListenPolicy.silent(false,"第二个",""))
        assertFalse(ListenPolicy.silent(false,"","取消"))
    }

    @Test fun twoRecentFailuresOnlyBlockTheSameServiceTemporarily() {
        val gate = AsrBackoff()
        gate.result("a", 0, true)
        gate.result("a", 61_000, true)
        assertTrue(gate.allow("a", 62_000))
        gate.result("a", 63_000, true)
        assertFalse(gate.allow("a", 92_999))
        assertTrue(gate.allow("b", 64_000))
        assertTrue(gate.allow("a", 93_000))
        gate.result("a", 94_000, false)
        gate.result("a", 95_000, true)
        assertTrue(gate.allow("a", 96_000))
    }
}
