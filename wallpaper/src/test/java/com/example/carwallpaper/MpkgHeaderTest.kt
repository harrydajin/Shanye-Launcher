package com.example.carwallpaper

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpkgHeaderTest {
    @Test fun boundsAreCheckedBeforeNativeLoad() {
        val f = File.createTempFile("index", ".bin")
        try {
            val data = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(8).put("PKGM0019".toByteArray()).putInt(1)
                .putInt(5).put("a.txt".toByteArray()).putInt(0).putInt(4)
            f.writeBytes(data.array())
            assertTrue(MpkgHeader.valid(f))
            for (length in listOf(0, 12, 16, 24, 32, 36)) {
                f.writeBytes(data.array().copyOf(length))
                assertFalse(MpkgHeader.valid(f))
            }
            for (pos in listOf(0, 4, 12, 16, 25, 29)) {
                val invalid = data.array().clone()
                ByteBuffer.wrap(invalid).putInt(pos, -1)
                f.writeBytes(invalid)
                assertFalse(MpkgHeader.valid(f))
            }
        } finally { f.delete() }
    }
}
