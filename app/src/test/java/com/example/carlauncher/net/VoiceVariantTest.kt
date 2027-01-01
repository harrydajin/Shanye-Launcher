package com.example.carlauncher.net

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VoiceVariantTest {
    private val voice = requireNotNull(ToolInstaller.tool("voice"))
    private val base = "https://updates.example.org/car/tools"
    private val arm = listOf("arm64-v8a", "armeabi-v7a")
    private val intel = listOf("x86_64", "x86") + arm
    private fun item(name: String) = JSONObject()
        .put("url", "releases/voice-$name.apk").put("size", 1024).put("sha256", "b".repeat(64))

    private fun listing(abis: List<String>): JSONObject {
        val variants = JSONObject()
        for (abi in abis) variants.put(abi, item(abi))
        return JSONObject().put("versionName", "1.0.72").put("versionCode", 73)
            .put("note", "说明").put("url", "universal.apk").put("size", 2048)
            .put("sha256", "a".repeat(64)).put("variants", variants)
    }

    @Test fun appOnlyRequiresAReadyModelAndMatchingFullArtifact() {
        val abi = arm.first()
        val patch = "Shanye-Voice-update-1.0.72-$abi.apk"
        val data = listing(arm)
        val update = item(abi).put("url", patch).put("size", 27)
        data.getJSONObject("variants").getJSONObject(abi).put("appOnly", update)
        assertFalse(ToolInstaller.parseManifest(voice, data, base, arm).appOnly)
        val compact = ToolInstaller.parseManifest(voice, data, base, arm, true)
        assertTrue(compact.appOnly)
        assertEquals(27L, compact.size)
        assertEquals("$base/$patch", compact.url)
        update.put("url", patch.replace("1.0.72","1.0.73"))
        assertFalse(ToolInstaller.parseManifest(voice, data, base, arm, true).appOnly)

        val full = "Shanye-Voice-1.0.72-$abi.apk"
        val sums = "a".repeat(64) + "  " + full + "\n" + "b".repeat(64) + "  " + patch
        assertEquals(full, CommunityReleases.select(sums, "voice", arm).name)
        assertEquals(patch, CommunityReleases.select(sums, "voice", arm, true).name)
        assertEquals(full, CommunityReleases.select(sums.replace(patch, patch.replace(abi, "x86")), "voice", arm, true).name)
        assertEquals(full, CommunityReleases.select(sums.replace(patch, patch.replace("1.0.72","1.0.73")), "voice", arm, true).name)
        assertTrue(runCatching { CommunityReleases.select(sums.substringAfter("\n"), "voice", arm, true) }.isFailure)
    }

    @Test fun followsNativeAbiOrderAndUsesTheWholeMatchingArtifact() {
        for (order in listOf(arm, arm.reversed(), intel, listOf("x86"))) {
            val result = ToolInstaller.parseManifest(voice, listing(intel), base, order)
            assertEquals("$base/releases/voice-${order.first()}.apk", result.url)
            assertEquals(1024L, result.size)
            assertEquals("b".repeat(64), result.sha256)
            assertEquals(73, result.versionCode)
            assertEquals("说明", result.note)
        }
    }

    @Test fun noArmTranslationOnIntelOrUnsupportedIsa() {
        for (abis in listOf(intel, emptyList(), listOf("riscv64"), listOf("arm64-v8a"))) {
            val json = listing(listOf("armeabi-v7a"))
            assertThrows(IllegalStateException::class.java) {
                ToolInstaller.parseManifest(voice, json, base, abis)
            }
        }
        val fallback = ToolInstaller.parseManifest(voice, listing(listOf("x86")), base, intel)
        assertEquals("$base/releases/voice-x86.apk", fallback.url)
    }

    @Test fun legacyManifestsAndOtherToolsStillUseTopLevelFields() {
        val old = listing(arm).apply { remove("variants"); remove("url") }
        val info = ToolInstaller.parseManifest(voice, old, base, arm)
        assertEquals("$base/voice.apk", info.url)
        assertEquals(2048L, info.size)
        assertEquals("a".repeat(64), info.sha256)
        val island = requireNotNull(ToolInstaller.tool("island"))
        assertEquals("$base/universal.apk", ToolInstaller.parseManifest(island, listing(arm), base, intel).url)
    }

    @Test fun malformedOrMixedVersionNeverFallsBackToDifferentPayload() {
        for ((field, value) in listOf("url" to "../other.apk", "url" to "https://example.org/other.apk",
            "versionCode" to 72, "versionName" to "1.0.71", "size" to 0, "size" to 268435457L,
            "sha256" to "broken")) {
            val json = listing(arm)
            json.getJSONObject("variants").getJSONObject(arm.first()).put(field, value)
            assertThrows(IllegalArgumentException::class.java) {
                ToolInstaller.parseManifest(voice, json, base, arm)
            }
        }
    }
}
