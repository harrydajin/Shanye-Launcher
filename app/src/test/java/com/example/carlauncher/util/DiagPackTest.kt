package com.example.carlauncher.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class DiagPackTest {

    @Test
    fun zipBytes_writesAllEntriesReadable() {
        val out = ByteArrayOutputStream()
        DiagPack.zipBytes(
            listOf(
                "device.txt" to "设备信息".toByteArray(),
                "config.txt" to "a=s:b".toByteArray(),
            ),
            out
        )
        val read = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                read[e.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertEquals(2, read.size)
        assertEquals("设备信息", read["device.txt"])
        assertEquals("a=s:b", read["config.txt"])
    }

    @Test
    fun zipBytes_emptyListStillWritesValidZip() {
        val out = ByteArrayOutputStream()
        DiagPack.zipBytes(emptyList(), out)
        assertTrue(out.size() > 0)
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            assertEquals(null, zip.nextEntry)
        }
    }
}