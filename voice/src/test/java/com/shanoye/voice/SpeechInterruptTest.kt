package com.shanoye.voice

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class SpeechInterruptTest {
    private fun clip(name: String): ShortArray {
        val bytes = File("src/main/assets/tts/$name.wav").readBytes()
        val info = requireNotNull(NavPcm.parse(bytes))
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(info.frames * 16000 / info.rate) {
            data.getShort(NavPcm.HEADER + (it * info.rate / 16000) * info.channels * 2)
        }
    }

    private fun pump(gate: SpeechInterrupt, count: Int, block: Int, far: (Int) -> Int, near: (Int) -> Int) {
        var i = 0
        while (i < count) {
            val n = minOf(count - i, block)
            val ref = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
            val clean = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
            repeat(n) {
                ref.putShort(far(i).toShort()).putShort(0)
                clean.putShort(near(i).toShort())
                i++
            }
            gate.accept(ref.array(), clean.array())
        }
    }

    @Test fun ignoreSilenceClicksNoiseAndClosedCapture() {
        val random = Random(34)
        val gate = SpeechInterrupt(4) { fail("unexpected hit") }
        pump(gate, 32000, 640, { 0 }) { if (it % 4000 == 0) 23000 else random.nextInt(-115,115) }
        pump(gate, 32000, 600, { 0 }) { random.nextInt(-4000,4000) }
        gate.close()
        val clip = clip("pick_selected")
        pump(gate, clip.size, 640, { 0 }) { clip[it].toInt() }
        assertNull(gate.stream)
    }

    @Test fun doNotInterruptOnOwnSpeechEvenWithDelayedReference() {
        val far = clip("pick_confirm")
        for (lag in listOf(0, 513, 1234, 2400)) {
            val gate = SpeechInterrupt(4) { fail("echo at lag $lag") }
            pump(gate, far.size, 600, { far[it].toInt() }) {
                if (it < lag) 0 else far[it-lag].toInt()/3
            }
            assertNull(gate.stream)
        }
    }

    @Test fun detectSpeechOverPlaybackAndKeepAudioIncludingOnsetAndTail() {
        val far = clip("pick_confirm")
        val voice = clip("pick_cancel")
        for (block in listOf(600, 640)) {
            var hits = 0
            lateinit var gate: SpeechInterrupt
            var onset = -1
            gate = SpeechInterrupt(5) { hits++; onset = gate.frames * 320 }
            val samples = ShortArray(320*90) { i ->
                val speech = voice.getOrNull(i-6400)?.toInt() ?: 0
                (speech / 2 + (far.getOrNull(i-610)?.toInt() ?: 0) / 32).toShort()
            }
            pump(gate, samples.size, block, { far.getOrNull(it)?.toInt() ?: 0 }) { samples[it].toInt() }
            assertEquals(gate.stats, 1, hits)
            assertTrue("onset $onset", onset in 6401..15500)
            val from = maxOf(0,onset-4800)
            val input = requireNotNull(gate.stream)
            val actual = ShortArray(samples.size-from)
            assertEquals(actual.size, input.read(actual, 0, actual.size))
            assertArrayEquals(samples.copyOfRange(from,samples.size),actual)
            input.rewind()
            val first = ShortArray(640)
            assertEquals(640, input.read(first,0,640))
            assertArrayEquals(actual.copyOfRange(0,640),first)
            gate.close()
            assertEquals(-1,input.read(first,0,640))
        }
    }

    @Test fun detectsSeveralShortSpokenPhrases() {
        for (name in listOf("pick_pause","pick_back","pick_next","pick_cancel","pick_wait","pick_page")) {
            val pcm = clip(name)
            var hits = 0
            val gate = SpeechInterrupt(12) { hits++ }
            pump(gate, pcm.size, 600, {0}) {pcm[it].toInt()/2}
            assertEquals(name + " " + gate.stats, 1,hits)
        }
    }

    @Test fun newPlaybackCannotReadPreviousAudio() {
        val a = SpeechStream()
        a.append(shortArrayOf(1,2,3))
        a.close()
        a.rewind()
        val b = SpeechStream()
        b.append(shortArrayOf(9))
        val out = ShortArray(2)
        assertEquals(-1, a.read(out,0,2))
        assertEquals(1, b.read(out,0,2))
        assertEquals(9, out.first().toInt())
    }
}
