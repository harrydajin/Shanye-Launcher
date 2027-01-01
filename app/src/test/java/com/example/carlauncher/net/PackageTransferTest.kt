package com.example.carlauncher.net

import com.example.carlauncher.ui.UpdateSchedule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.URL

class PackageTransferTest {
    @get:Rule val folder = TemporaryFolder()
    private val apk get() = folder.root.resolve("tool.apk")
    private val sha = "a".repeat(64)
    private fun reply(data: String, status:Int = 200, range:String? = null, length: Int = data.length) =
        object:HttpURLConnection(URL("https://example.invalid")) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getResponseCode() = status
            override fun getContentLengthLong() = length.toLong()
            override fun getHeaderField(key:String) = if (key == "Content-Range") range else null
            override fun getInputStream() = data.byteInputStream()
        }
    private fun fetch(hash:String = sha, request: (Long)->HttpURLConnection) =
        PackageTransfer.receive("test",apk,hash,6,1024,{false},{_,_->},request)
    private fun interrupted() {
        val e = runCatching { fetch { reply("abc",length=6) } }.exceptionOrNull()
        assertTrue(e is java.io.EOFException)
        assertFalse(apk.exists())
        assertFalse(PackageTransfer.active("test"))
    }
    @Test fun resumeAndReuseOnlySameDigest() {
        interrupted()
        fetch { assertEquals(3L,it);reply("def",206,"bytes 3-5/6") }
        assertEquals("abcdef",apk.readText())
        fetch { error("already cached") }
        fetch("b".repeat(64)) { assertEquals(0L,it);reply("123456") }
        assertEquals("123456",apk.readText())
    }
    @Test fun ignoredRangeReplacesFile() {
        interrupted()
        fetch { assertEquals(3L,it);reply("123456") }
        assertEquals("123456", apk.readText())
    }
    @Test fun invalidRangeRetriesOnceFromZero() {
        interrupted()
        val calls = mutableListOf<Long>()
        fetch { calls += it; if (it>0) reply("abc",206,"bytes 1-3/6") else reply("123456") }
        assertEquals(listOf(3L,0L),calls)
        assertEquals("123456",apk.readText())
    }
    @Test fun cancelledOrWrongSizeCannotInstall() {
        assertTrue(runCatching { fetch { PackageTransfer.cancel("test");reply("abcdef") } }.exceptionOrNull() is PackageTransfer.Stopped)
        assertTrue(runCatching { fetch { reply("abc") } }.exceptionOrNull() is PackageTransfer.Invalid)
        assertFalse(apk.exists())
        assertFalse(PackageTransfer.active("test"))
        assertNull(PackageTransfer.validRange("bytes 2-5/6",2,3,6,64))
        assertNull(PackageTransfer.validRange("bytes 2-5/6",2,4,6,5))
    }
    @Test fun changedBuildWithSameNameIsNew() {
        val identity = UpdateSchedule.identity("0.7.54",511)
        assertTrue(UpdateSchedule.newer(identity,"0.7.54",510))
        assertFalse(UpdateSchedule.newer(identity,"0.7.54",511))
        assertFalse(UpdateSchedule.newer("0.7.54","0.7.54",510))
    }
}
