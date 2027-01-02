package com.shanoye.voice

import org.junit.Assert.*
import org.junit.Test

class WakeChannelsTest {
    private fun pair(left: Int, right: Int, frames: Int = 640, reversedPhase: Boolean = false): ByteArray {
        val samples = ByteArray(frames*4)
        repeat(frames) { i ->
            val a = if (i % 2 == 0) left else -left
            val b = if ((if (reversedPhase) i else i/2) % 2 == 0) -right else right
            samples[4*i] = a.toByte()
            samples[4*i+1] = (a shr 8).toByte()
            samples[4*i+2] = b.toByte()
            samples[4*i+3] = (b shr 8).toByte()
        }
        return samples
    }

    private fun classify(block: ByteArray): WakeChannels.Result {
        val check = WakeChannels()
        repeat(35) { check.accept(block, it * 40L, true) }
        return check.result()
    }

    @Test fun identifiesIndependentInputsAndRejectsCopiesOrSilence() {
        assertEquals(WakeChannels.Result.LEFT, classify(pair(1400, 3)))
        assertEquals(WakeChannels.Result.RIGHT, classify(pair(0, 900, 600)))
        assertEquals(WakeChannels.Result.SAME, classify(pair(1024, 64, 600, true)))
        assertEquals(WakeChannels.Result.UNCLEAR, classify(pair(1000, 1100)))
        assertEquals(WakeChannels.Result.SILENT, classify(pair(0, 0)))
        assertEquals(WakeChannels.Result.SILENT, classify(ByteArray(2560) { 75 }))
        assertEquals(WakeChannels.Result.MONO, WakeChannels().result())
    }

    @Test fun ignoresTransientsAndDoesNotGuessWhenTheDominantSideChanges() {
        val test = WakeChannels()
        repeat(24) { test.accept(if(it<6) pair(23000,0) else pair(0,0), it*40L,true) }
        assertEquals(WakeChannels.Result.SILENT, test.result())
        repeat(50) { test.accept(if(it%2==0) pair(1400,0) else pair(0,1400), it*40L+1000,true) }
        assertEquals(WakeChannels.Result.UNCLEAR,test.result())
        assertEquals("等待双声道输入",test.levels(5000))
    }

    @Test fun normalizeKeepsSignedLittleEndianAndUsesLeftAsReferenceForBothEngines() {
        for (size in listOf(600,640)) {
            val input = pair(-15964, 801, size)
            val raw = input.clone()
            WakeInput.RIGHT.normalize(input)
            assertArrayEquals(raw,input)
            WakeInput.LEFT.normalize(input)
            repeat(size) { i ->
                val k = i*4
                assertEquals(raw[k+2],input[k])
                assertEquals(raw[k+3],input[k+1])
                assertEquals(raw[k],input[k+2])
                assertEquals(raw[k+1],input[k+3])
            }
        }
    }

    @Test fun warningRequiresSustainedFullScaleAndClearsWithoutNewClipping() {
        val level = WakeInputLevel()
        level.accept(FloatArray(640) { if (it==0) 1f else .1f }, 0)
        assertFalse(level.status(0,true).contains("过载"))
        level.accept(FloatArray(640) { -1f }, 50)
        assertTrue(level.status(300,true).contains("过载"))
        level.accept(FloatArray(640) { 0.1f }, 1300)
        assertFalse(level.status(1300,true).contains("过载"))
    }
}
