package com.example.carlauncher.net

import org.junit.Assert.*
import org.junit.Test
import java.net.URI

class CommunityReleasesTest {
    private val hash = "ac".repeat(32)
    private fun sum(file: String) = "$hash  Shanye-$file.apk"
    private val arm = listOf("arm64-v8a", "armeabi-v7a")
    private val x86 = listOf("x86_64", "x86", "armeabi-v7a")
    private val old = listOf("Launcher-0.7.44", "Voice-1.0.71", "Island-1.2.60",
        "OBDBridge-1.0.8", "Wallpaper-0.2.82").joinToString("\r\n", transform = ::sum)
    private val split = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64", "universal")
        .joinToString("\n") { sum("Voice-1.0.72-$it") }

    @Test fun stableChecksumListCoversAllFiveAppsWithoutNetwork() {
        val listing = "\uFEFF$old\r\n$hash  Shanye-Launcher-0.7.44-Android.zip"
        for ((id, name) in mapOf("app" to "0.7.44", "voice" to "1.0.71", "island" to "1.2.60",
            "obdbridge" to "1.0.8", "wallpaper" to "0.2.82")) {
            val file = CommunityReleases.select(listing, id, arm)
            assertEquals(name, file.versionName)
            assertEquals(hash, file.sha256)
            assertTrue(file.url.endsWith("/download/${file.name}"))
        }
    }

    @Test fun picksNativeVoiceBeforeTranslationAndLegacyArmOnlyWhenSupported() {
        assertThrows(IllegalStateException::class.java) { CommunityReleases.select(old, "voice", x86) }
        assertThrows(IllegalStateException::class.java) { CommunityReleases.select(old, "voice", arm.take(1)) }
        for (order in listOf(arm, arm.drop(1), x86, x86.drop(1))) {
            assertEquals(order.first(), CommunityReleases.select(split, "voice", order).abi)
        }
        assertEquals("universal", CommunityReleases.select(split.lines().last(), "voice", x86).abi)
        assertThrows(IllegalStateException::class.java) { CommunityReleases.select(split.lines().first(), "voice", x86) }
    }

    @Test fun invalidChecksumDuplicateAndAmbiguousNamesFailClosed() {
        for (input in listOf("x  Shanye-Launcher-1.2.3.apk", "$hash  ../Shanye-Launcher-1.2.3.apk",
            old + "\n" + sum("Launcher-0.7.44"), old + "\n" + sum("Launcher-0.7.45"),
            sum("Launcher-0.7.44-universal"), sum("Launcher-0.7.44#test"), "")) {
            assertThrows(IllegalArgumentException::class.java) { CommunityReleases.select(input, "app", arm) }
        }
    }

    @Test fun numericVersionsCompareAcrossMinorReleases() {
        assertTrue(CommunityReleases.newer("0.8.0", "0.7.99"))
        assertTrue(CommunityReleases.newer("0.7.100", "0.7.99"))
        assertFalse(CommunityReleases.newer("0.7.44", "0.7.45"))
        assertFalse(CommunityReleases.newer("0.7.45", "0.7.45"))
        assertFalse(CommunityReleases.newer("0.7.45", "unknown"))
    }

    @Test fun onlySameArtifactAndApprovedHttpsRedirectsAreAllowed() {
        val file = "SHA256SUMS.txt"
        val src = CommunityReleases.PAGE + "/download/$file"
        val tagged = src.replace("latest/download", "download/v0.7.44")
        val asset = "https://release-assets.githubusercontent.com/github-production-release-asset/1?token=example"
        assertTrue(CommunityReleases.allowed(URI(src), file, false))
        assertTrue(CommunityReleases.allowed(URI(tagged), file, true))
        assertTrue(CommunityReleases.allowed(URI(asset), file, true))
        assertFalse(CommunityReleases.allowed(URI(asset), file, false))
        for (bad in listOf(src.replace("https:", "http:"), src.replace("github.com", "github.com.example.org"),
            src.replace("github.com", "other@github.com"), src.replace("github.com", "github.com:8080"),
            tagged.replace("harrydajin", "other"), tagged.replace(file, "other.apk"),
            tagged.replace("v0.7.44", ".."), src + "?url=other", "https://example.org/$file")) {
            assertFalse(CommunityReleases.allowed(URI(bad), file, true))
        }
    }
}
