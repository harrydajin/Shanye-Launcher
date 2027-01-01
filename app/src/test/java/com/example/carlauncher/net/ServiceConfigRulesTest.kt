package com.example.carlauncher.net

import com.example.carshared.ServiceConfigWire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceConfigRulesTest {
    @Test
    fun quickConnectAcceptsOnlyASecureRoot() {
        assertEquals("https://cloud.example.com", ServiceConfigRules.quickBase(" Cloud.Example.com:443/ "))
        assertEquals("https://cloud.example:9443", ServiceConfigRules.quickBase("https://cloud.example:9443/"))
        for (bad in listOf("", "http://cloud.example", "https://u:p@c.test", "a.test?token=1",
            "a.test/path", "a.test:65536", "a.test:0", "ftp://a.test", "a.test#frag", "a.test/.."))
            assertNull(bad, ServiceConfigRules.quickBase(bad))
    }

    @Test
    fun tokenIsScopedToTheSelectedSecureService() {
        val c = ServiceConfigWire.Resolved(voiceBase = "https://voice.example", contentBase = "https://cdn.example:9443", voiceToken = "sample")
        assertEquals("sample", ServiceConfigWire.tokenFor(c, "wss://VOICE.example:443/asr"))
        assertEquals("sample", ServiceConfigWire.tokenFor(c, "https://cdn.example:9443/car", content = true))
        for (url in listOf("ws://voice.example/asr", "http://voice.example", "https://voice.example:8080",
                "https://cdn.example:9443/", "https://a@voice.example", "https://voice.example.invalid", "bad url")) {
            assertEquals(url, "", ServiceConfigWire.tokenFor(c, url))
        }
        assertEquals("", ServiceConfigWire.tokenFor(c.copy(mode = ServiceConfigWire.MODE_OFFLINE), "https://voice.example"))
        assertEquals("", ServiceConfigWire.tokenFor(c, "https://voice.example", content = true))
    }


    private val official = "https://service.example.com"

    @Test
    fun normalizeBase_acceptsBasicFormsAndRejectsUnsafe() {
        assertEquals("https://example.com", ServiceConfigWire.normalizeBase(" https://example.com/ "))
        assertEquals("http://192.168.1.8:8080", ServiceConfigWire.normalizeBase("192.168.1.8:8080/"))
        assertEquals("https://example.com/api", ServiceConfigWire.normalizeBase("https://example.com/api/"))
        assertEquals("", ServiceConfigWire.normalizeBase(""))
        assertEquals("", ServiceConfigWire.normalizeBase("ftp://example.com"))
        assertEquals("", ServiceConfigWire.normalizeBase("https://user:pass@example.com"))
        assertEquals("", ServiceConfigWire.normalizeBase("https://example.com/?a=1"))
        assertEquals("", ServiceConfigWire.normalizeBase("https://example.com/a/../b"))
        assertEquals("", ServiceConfigWire.normalizeBase("https://example.com/#frag"))
        assertTrue(ServiceConfigWire.isValidBaseOrBlank(""))
        assertTrue(ServiceConfigWire.isValidBaseOrBlank("https://example.com"))
        assertFalse(ServiceConfigWire.isValidBaseOrBlank("not a url:::"))
    }

    @Test
    fun wire_roundTripAndParseValidation() {
        val original = ServiceConfigWire.Resolved(
            mode = ServiceConfigWire.MODE_CUSTOM,
            voiceBase = "https://voice.example.com/",
            contentBase = "",
            geoBase = "http://10.0.0.2:8080/geo-root",
            releaseBase = "https://release.example.com",
            voiceToken = "  token-123  ",
            updatedAt = 1_700_000_000_000L
        )
        val encoded = ServiceConfigWire.encode(original)
        val parsed = ServiceConfigWire.parse(encoded)
        assertNotNull(parsed)
        requireNotNull(parsed)
        assertEquals(ServiceConfigWire.MODE_CUSTOM, parsed.mode)
        assertEquals("https://voice.example.com", parsed.voiceBase)
        assertEquals("", parsed.contentBase)
        assertEquals("http://10.0.0.2:8080/geo-root", parsed.geoBase)
        assertEquals("https://release.example.com", parsed.releaseBase)
        assertEquals("token-123", parsed.voiceToken)
        assertEquals(1_700_000_000_000L, parsed.updatedAt)

        assertNull(ServiceConfigWire.parse(null))
        assertNull(ServiceConfigWire.parse(""))
        assertNull(ServiceConfigWire.parse("not json"))
        assertNull(ServiceConfigWire.parse("""{"version":0}"""))
        assertNull(ServiceConfigWire.parse("""{"version":99}"""))
        val fallbackMode = ServiceConfigWire.parse("""{"version":1,"mode":"unknown","voiceBase":""}""")
        assertNotNull(fallbackMode)
        assertEquals(ServiceConfigWire.MODE_OFFICIAL, fallbackMode!!.mode)
        assertEquals("", fallbackMode.voiceBase)
    }

    @Test fun freshAndLegacyModesNeverActivateCloud() {
        assertEquals(ServiceMode.OFFLINE, ServiceSettings().mode)
        assertEquals(ServiceMode.OFFLINE, ServiceMode.fromWire("official"))
        assertEquals(ServiceMode.OFFLINE, ServiceMode.fromWire(null))
        for (mode in listOf(ServiceMode.OFFICIAL, ServiceMode.OFFLINE)) {
            val stored = ServiceSettings(mode, official, official, official, official)
            assertEquals(ResolvedServices(), ServiceConfigRules.resolve(stored))
        }
        assertEquals(ResolvedServices(), ServiceConfigRules.resolve(ServiceSettings(ServiceMode.CUSTOM)))
    }

    @Test fun explicitlyEnabledServicesAreIndependent() {
        val custom = ServiceConfigRules.resolve(ServiceSettings(ServiceMode.CUSTOM,
            "$official/voiceapi/", "", "$official/map", ""))
        assertEquals(ServiceMode.CUSTOM, custom.mode)
        assertEquals("$official/voiceapi", custom.voiceBase)
        assertEquals("$official/map", custom.geoBase)
        assertEquals("", custom.contentBase)
        assertEquals("", custom.releaseBase)
    }

    @Test fun invalidOrUnrelatedHostsCannotReceiveCredentials() {
        for (bad in listOf("http://service.example.com", "https://second.example",
                "$official:8888", "$official:65536", "$official/%2e%2e", "$official/../secret",
                "https://user:pass@service.example.com", "$official?q=1", "domain.invalid")) {
            assertFalse(bad, ServiceConfigRules.validateDrafts(official, bad, "", ""))
            assertEquals(ResolvedServices(), ServiceConfigRules.resolve(
                ServiceSettings(ServiceMode.CUSTOM, official, bad)))
        }
        assertTrue(ServiceConfigRules.validateDrafts(official, "$official:443/path", "", ""))
    }

    @Test fun sharedClientsRejectNonCustomAndMixedProfiles() {
        val base = ServiceConfigWire.Resolved(voiceBase = official, voiceToken = "session")
        assertNull(ServiceConfigWire.selfHosted(base))
        assertNull(ServiceConfigWire.selfHosted(base.copy(mode = "offline")))
        val safe = base.copy(mode = "custom")
        assertEquals(safe, ServiceConfigWire.selfHosted(safe))
        assertNull(ServiceConfigWire.selfHosted(safe.copy(contentBase = "https://other.example")))
    }

    @Test
    fun effectiveVoiceToken_onlyUsesRuntimeLoginSession() {
        assertEquals("runtime-token", ServiceConfigRules.effectiveVoiceToken("runtime-token"))
        assertEquals("runtime-token", ServiceConfigRules.effectiveVoiceToken(" runtime-token "))
        assertEquals("", ServiceConfigRules.effectiveVoiceToken(null))
        assertEquals("", ServiceConfigRules.effectiveVoiceToken(""))
        assertEquals("", ServiceConfigRules.effectiveVoiceToken("   "))
    }

    @Test
    fun onboarding_onlyShowsUntilDismissedOrConfigured() {
        assertTrue(ServiceConfigRules.shouldShowServiceOnboarding(ServiceSettings(), false))
        assertFalse(ServiceConfigRules.shouldShowServiceOnboarding(ServiceSettings(), true))
        assertFalse(ServiceConfigRules.shouldShowServiceOnboarding(
            ServiceSettings(ServiceMode.CUSTOM, customGeoBase = official), false))
    }
}
