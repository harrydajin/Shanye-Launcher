package com.example.carlauncher.net

import com.example.carshared.LocalExtensions
import com.example.carshared.LocalServiceTls
import org.junit.Assert.*
import org.junit.Test

class ExtensionPolicyTest {
    @Test fun trustAppliesOnlyToTheExactOrigin() {
        val base = "https://example.org"
        assertTrue(LocalServiceTls.sameOrigin(base, "https://EXAMPLE.ORG:443/auth/login"))
        assertTrue(LocalServiceTls.sameOrigin(base, "wss://example.org/voice/asr"))
        assertTrue(LocalServiceTls.sameOrigin("$base:8443", "wss://example.org:8443/"))
        for (url in listOf("http://example.org", "ws://example.org/voice", "https://example.org.evil.org",
            "https://example.org@evil.org", "https://bad@example.org", "$base:8443/voice", "https://github.com/"))
            assertFalse(url, LocalServiceTls.sameOrigin(base, url))
    }

    @Test fun noCredentialOrPathInLocalProfile() {
        for (s in listOf("", "http://example.org", "https://user:pw@example.org",
                "https://example.org?a=1", "https://example.org:0", "https://example.org:99999",
                "https://example.org/xyz", "https://example.org#f", "file:///test", "https://a\nb"))
            assertNull(s, LocalExtensions.endpoint(s))
        assertEquals("https://example.org:8443", LocalExtensions.endpoint(" https://example.org:8443/ "))
    }

    @Test fun profileUsesCloudForUpdatesWithoutWritingAnOverride() {
        val url = "https://example.org"
        val services = ServiceConfigRules.resolve(ServiceSettings(mode = ServiceMode.CUSTOM,
            customVoiceBase = url, customContentBase = url, customGeoBase = url, customReleaseBase = ""))
        assertEquals(url, services.voiceBase)
        assertEquals(url, services.contentBase)
        assertEquals(url, services.geoBase)
        assertEquals("", services.releaseBase)
        assertEquals(url, ServiceConfigRules.releaseRoot(services))
        assertEquals("$url/car/tools", ServiceConfigRules.toolsBase(services))
    }

    @Test fun translatedArmDoesNotOverrideNativeIntelUpdatesOrLoadArmCode() {
        val translated = listOf("x86_64", "x86", "arm64-v8a", "armeabi-v7a")
        assertFalse(LocalExtensions.nativeArm("armeabi-v7a", translated))
        assertFalse(LocalExtensions.compatible("arm64-v8a", true, translated))
        assertFalse(LocalExtensions.compatible("armeabi-v7a", false, translated))
        assertFalse(LocalExtensions.nativeArm("armeabi-v7a", listOf("arm64-v8a")))
        assertFalse(LocalExtensions.nativeArm("arm64-v8a", emptyList()))
    }

    @Test fun bothDeviceAndHostMustSupportExtension() {
        val arm = listOf("arm64-v8a","armeabi-v7a")
        val intel = listOf("x86","x86_64")
        assertTrue(LocalExtensions.compatible("armeabi-v7a", false, arm))
        assertTrue(LocalExtensions.compatible("arm64-v8a", true, arm))
        assertFalse(LocalExtensions.compatible("arm64-v8a", false, arm))
        assertFalse(LocalExtensions.compatible("armeabi-v7a", true, arm))
        assertFalse(LocalExtensions.compatible("armeabi-v7a", false, intel))
        assertFalse(LocalExtensions.compatible("x86", false, intel))
    }
}
