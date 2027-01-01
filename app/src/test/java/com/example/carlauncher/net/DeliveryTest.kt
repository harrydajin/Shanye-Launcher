package com.example.carlauncher.net

import com.example.carshared.ResourceTransfer
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeliveryTest {
    @get:Rule val folder = TemporaryFolder()
    private val apk get() = File(folder.root, "test.apk")
    private val api = CommunityReleases
    private val hash = "ab".repeat(32)
    private val launcher = "$hash  Shanye-Launcher-0.7.56.apk"
    private val arm = "arm64-v8a"
    private val voice = "Shanye-Voice-1.0.77-$arm.apk"
    private val patch = voice.replace("Voice-", "Voice-update-")
    private val catalog = "$launcher\n$hash  $voice\n$hash  $patch"

    @Test fun cnbFirstAndGithubFallbackShareChecksums() {
        val urls = mutableListOf<String>()
        val result = api.fetch { urls += it; if (urls.size == 1) "<html></html>" else catalog }
        assertTrue(urls.first().startsWith(CommunityReleases.CNB_PAGE))
        assertEquals(CommunityReleases.PAGE, result.page)
        assertEquals(CommunityReleases.CNB_PAGE, api.fetch { catalog }.page)
        val light = api.select(result, "voice", listOf(arm), true)
        assertEquals(patch, light.name)
        for (github in listOf(true, false)) {
            val url = api.manualUrl(light.at(result.page), github)
            assertTrue(url.endsWith("/download/$voice"))
            assertFalse(url.contains("update-"))
            assertEquals(if (github) "GitHub" else "CNB", api.line(url))
        }
        for (bad in listOf("https://example.org/download/$voice", light.url + "?key=x", light.url + "/$voice"))
            assertThrows(IllegalArgumentException::class.java) { api.manualUrl(bad, false) }
    }

    @Test fun mirrorsStayBoundToFileAndOrigin() {
        val file = "SHA256SUMS.txt"
        val source = URI(CommunityReleases.CNB_PAGE + "/download/$file")
        assertTrue(api.allowed(source, file, false, true))
        val asset = URI("https://asset.cnb.cool/assets/t/key")
        assertTrue(api.allowed(asset, file, true, true))
        assertFalse(api.allowed(asset, file, false, true))
        assertFalse(api.allowed(asset, file, true, false))
        assertFalse(api.allowed(source, "other", true, true))
        for (bad in listOf("https://cnb.cool.evil/assets/t/key", "https://asset.cnb.cool/admin", "http://asset.cnb.cool/assets/t/key"))
            assertFalse(api.allowed(URI(bad), file, true, true))
        val attempts = mutableListOf<String>()
        val url = api.select(catalog, "voice", listOf(arm), true).url
        api.transfer(url, {false}) { attempts += it; if (attempts.size == 1) throw IOException() }
        assertEquals(listOf("CNB", "GitHub"), attempts.map(api::line))
        assertTrue(attempts.all { it.endsWith("/$patch") })
        attempts.clear()
        assertThrows(PackageTransfer.Stopped::class.java) {
            api.transfer(url, {false}) { attempts += it; throw PackageTransfer.Stopped() }
        }
        assertEquals(1, attempts.size)
    }

    @Test fun pauseKeepsBytesResumeAndDiscard() {
        val transfer = PackageTransfer
        fun run(id: String, pause: Boolean, offset: Long) {
            transfer.receive(id, apk, hash, 6, 1024, {false}, { _, _ -> }) { saved ->
                assertEquals(offset, saved)
                object : HttpURLConnection(URL("https://example.invalid")) {
                    override fun connect() = Unit
                    override fun disconnect() = Unit
                    override fun usingProxy() = false
                    override fun getResponseCode() = if (saved == 0L) 200 else 206
                    override fun getContentLengthLong() = 6 - saved
                    override fun getHeaderField(name:String) = "bytes $saved-5/6"
                    override fun getInputStream() = object : java.io.ByteArrayInputStream("abcdef".drop(saved.toInt()).toByteArray()) {
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            val count = super.read(b, off, minOf(3,len))
                            if (pause) transfer.cancel(id)
                            return count
                        }
                    }
                }
            }
        }
        assertThrows(PackageTransfer.Stopped::class.java) { run("pausing", true, 0) }
        val state = transfer.watch("pausing").value!!
        assertTrue(state.paused)
        assertEquals(50, state.percent)
        transfer.restore("afterRestart", apk)
        assertEquals(state, transfer.watch("afterRestart").value)
        run("afterRestart", false, 3)
        assertEquals("abcdef", apk.readText())
        assertNull(transfer.watch("afterRestart").value)
        apk.delete()
        assertThrows(PackageTransfer.Stopped::class.java) { run("again", true, 0) }
        assertTrue(transfer.discard("again", apk))
        assertFalse(File(apk.path + ".part").exists())
        assertNull(transfer.watch("again").value)
    }

    @Test fun modelsAndScenesVerifyPrefixBeforePublishing() {
        val data = "abcdef".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val r = ResourceTransfer
        assertEquals(3L, r.start(3,6,206,"bytes 3-5/6",3))
        assertEquals(0L, r.start(3,6,200,null,6))
        assertThrows(IOException::class.java) { r.start(3,6,206,"bytes 2-5/6",4) }
        apk.writeText("abc")
        val ticks = mutableListOf<Int>()
        r.copy("def".byteInputStream(),apk,3,6,digest,{}) { ticks += it.percent }
        assertEquals(listOf(50,100),ticks)
        assertArrayEquals(data, apk.readBytes())
        apk.writeText("bad")
        assertThrows(IOException::class.java) { r.copy("def".byteInputStream(),apk,3,6,digest,{}) {} }
        assertFalse(apk.exists())
    }

    @Test fun installsWaitForVisibleIdleDesktop() {
        assertNotNull(InstallAccess.pauseReason(true,false,true))
        assertNotNull(InstallAccess.pauseReason(false,true,true))
        assertNotNull(InstallAccess.pauseReason(false,false,false))
        assertNull(InstallAccess.pauseReason(false,false,true))
    }
}
