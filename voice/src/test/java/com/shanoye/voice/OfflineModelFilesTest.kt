package com.shanoye.voice

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineModelFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun lengthsMatchBothSignedAssets() {
        for ((prefix, files) in listOf("sherpa" to OfflineModelFiles.sherpa, "vosk" to OfflineModelFiles.vosk)) {
            val zip = File("src/main/assets/offline").listFiles()!!.single {
                it.name.startsWith(prefix) && it.extension == "zip"
            }
            ZipFile(zip).use { z ->
                val lengths = z.entries().asSequence().associate { it.name.substringAfter("/") to it.size }
                assertEquals(lengths, files)
            }
        }
    }

    @Test fun acceptEmptyConfigButRejectMissingAndTruncatedFiles() {
        val name = "ivector/online_cmvn.conf"
        assertEquals(0L, OfflineModelFiles.vosk.getValue(name))
        val dir = tmp.newFolder()
        val config = File(dir, name)
        config.parentFile!!.mkdirs()
        val spec = mapOf(name to 0L, "graph" to 2L)
        val graph = File(dir, "graph")
        graph.writeBytes(byteArrayOf(1, 2))
        assertFalse(OfflineModelFiles.complete(dir, spec))
        config.createNewFile()
        assertTrue(OfflineModelFiles.complete(dir, spec))
        graph.writeBytes(byteArrayOf(1))
        assertFalse(OfflineModelFiles.complete(dir, spec))
    }
}
