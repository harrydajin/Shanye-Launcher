package com.shanoye.voice

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.util.Base64
import java.util.zip.ZipFile

class SpeechModelReleaseTest {
    @get:Rule val tmp = TemporaryFolder()
    private val pair by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    private fun sign(payload: String) = payload + "\n" + Signature.getInstance("SHA256withRSA").run {
        initSign(pair.private)
        update(payload.toByteArray())
        Base64.getEncoder().encodeToString(sign())
    }
    private val payload = "shanye-asr-v1|sherpa|2|5|" + "a".repeat(64) + "|1,1,2,1"

    @Test fun independentVersionSignedForOneEngineOnly() {
        val signed = sign(payload)
        val release = SpeechModelRelease.verify(signed, "sherpa", pair.public)
        assertEquals(2, release.revision)
        assertTrue(release.urls.all { ModelHttp.allowed(URI(it)) })
        assertThrows(IllegalArgumentException::class.java) {
            SpeechModelRelease.verify(signed.replace("|2|", "|3|"), "sherpa", pair.public)
        }
        assertThrows(IllegalArgumentException::class.java) { SpeechModelRelease.verify(signed, "vosk", pair.public) }
        assertThrows(IllegalArgumentException::class.java) {
            SpeechModelRelease.verify(sign(payload.replace("|5|", "|999999999|")), "sherpa", pair.public)
        }
    }

    @Test fun laterModelLengthsMustSurviveAppUpgradeAndDetectMissingFiles() {
        val installed = tmp.newFolder()
        val release = SpeechModelRelease.verify(sign(payload), "sherpa", pair.public)
        release.lengths.forEach { (name, size) -> File(installed, name).writeBytes(ByteArray(size.toInt())) }
        assertEquals(0, OfflineModelFiles.revision(installed, OfflineModelFiles.sherpa))
        OfflineModelFiles.mark(installed, release)
        assertEquals(2, OfflineModelFiles.revision(installed, OfflineModelFiles.sherpa))
        File(installed, "tokens.txt").delete()
        assertEquals(0, OfflineModelFiles.revision(installed, OfflineModelFiles.sherpa))
    }

    @Test fun rejectTruncatedOversizedOrCorruptArchives() {
        val source = "model".toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(source).joinToString("") { "%02x".format(it) }
        val archive = tmp.newFile()
        val release = SpeechModelRelease("sherpa", 1, source.size.toLong(), sha, emptyMap())
        for (bad in listOf("mode", "model+", "modEl")) {
            assertThrows(IOException::class.java) { VerifiedModelCopy.copy(bad.byteInputStream(), archive, release) {} }
        }
        var percent = 0
        VerifiedModelCopy.copy(source.inputStream(), archive, release) { percent = it.percent }
        assertEquals(100, percent)
        assertArrayEquals(source, archive.readBytes())
    }

    @Test fun downloadsStayOnApprovedHttpsHosts() {
        assertTrue(ModelHttp.allowed(URI(SpeechModelRelease.VOSK_URL)))
        assertTrue(SpeechModelRelease.manifests("sherpa").all { ModelHttp.allowed(URI(it)) })
        for (url in listOf("http://github.com/a", "https://github.com.example.org/a",
            "https://a@github.com/b", "https://github.com:3000/a", "file:///sample"))
            assertFalse(ModelHttp.allowed(URI(url)))
    }

    /** Optional publisher integration test, run against generated ZIPs and the public APK certificate. */
    @Test fun releaseBundlesMatchSigningCertificateAndFileLayout() {
        val bundle = System.getenv("SHANYE_TEST_MODELS")?.let(::File) ?: return
        val cert = File(requireNotNull(System.getenv("SHANYE_TEST_CERT"))).inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        for (kind in listOf("sherpa", "vosk")) {
            val text = File("../docs/models/$kind.txt").readText()
            val rel = SpeechModelRelease.verify(text, kind, cert.publicKey)
            val zip = File(bundle, "$kind/model-$kind-r" + rel.revision + ".zip")
            val copy = tmp.newFile()
            zip.inputStream().use { VerifiedModelCopy.copy(it, copy, rel) {} }
            if (kind == "vosk" && rel.revision == 1) {
                assertEquals(SpeechModelRelease.VOSK_SIZE, rel.size)
                assertEquals(SpeechModelRelease.VOSK_SHA, rel.sha256)
            }
            val parent = tmp.newFolder()
            ModelDownloader.installVerifiedRelease(copy, parent, rel)
            val dest = parent.listFiles()!!.single()
            val base = if (kind == "sherpa") OfflineModelFiles.sherpa else OfflineModelFiles.vosk
            assertEquals(rel.revision, OfflineModelFiles.revision(dest, base))
            assertThrows(IllegalArgumentException::class.java) {
                ModelDownloader.installVerifiedRelease(copy, parent, rel)
            }
            val broken = tmp.newFile()
            broken.writeBytes(byteArrayOf(1, 2, 3))
            assertThrows(IOException::class.java) {
                ModelDownloader.installVerifiedRelease(broken, parent, rel.copy(revision = rel.revision + 1))
            }
            assertEquals(rel.revision, OfflineModelFiles.revision(dest, base))
            assertEquals(listOf(dest), parent.listFiles()!!.toList())
            ZipFile(copy).use { z ->
                val sizes = z.entries().asSequence().filterNot { it.isDirectory }
                    .associate { it.name.substringAfter("/") to it.size }
                assertEquals(rel.lengths, sizes)
                if (rel.revision == 1) assertEquals(
                    if (kind == "sherpa") OfflineModelFiles.sherpa else OfflineModelFiles.vosk, sizes)
            }
        }
    }
}
