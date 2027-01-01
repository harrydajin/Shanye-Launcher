package com.shanoye.voice.net

import org.junit.Assert.*
import org.junit.Test

class WsFrameTest {
    @Test fun actualLengthAndHeaderSizesStayCorrectIncludingTheLastShortPacket() {
        val mask = byteArrayOf(4, 31, 77, -6)
        for (size in listOf(0, 1, 125, 126, 127, 640, 1280, 65535, 65536)) {
            val pcm = ByteArray(size + 20) { it.toByte() }
            val frame = clientFrame(2, pcm, size, mask)
            assertEquals(0x82, frame[0].toInt() and 255)
            val marker = frame[1].toInt() and 255
            assertTrue(marker >= 128)
            val extra = when (marker and 127) { 126 -> 2; 127 -> 8; else -> 0 }
            var decoded = if (extra == 0) marker and 127 else 0
            for (n in 0 until extra) decoded = decoded * 256 + (frame[n + 2].toInt() and 255)
            assertEquals(size, decoded)
            assertEquals(6 + extra + size, frame.size)
            assertArrayEquals(mask, frame.copyOfRange(2 + extra, 6 + extra))
            assertArrayEquals(pcm.copyOf(size), ByteArray(size) { n ->
                (frame[6 + extra + n].toInt() xor mask[n % 4].toInt()).toByte()
            })
        }
    }
}
