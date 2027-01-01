package com.example.carlauncher.net

import com.example.carshared.ServiceConfigWire
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class CloudPolicyTest {
    private val root = "https://cloud.example"
    private val base = "$root/car/tools"
    private val services = ResolvedServices(ServiceMode.CUSTOM, "$root/speech", root)

    @Test fun noCredentialsNeededForAConfiguredService() {
        val cfg = ServiceConfigWire.Resolved(mode = "custom", voiceBase = root, contentBase = root)
        val accepted = ServiceConfigWire.selfHosted(cfg)
        assertNotNull(accepted)
        assertNull(ServiceConfigWire.loginBlockedMessage(accepted))
        assertEquals("", ServiceConfigWire.tokenFor(cfg, "$root/voice/understand"))
        assertEquals("", ServiceConfigWire.tokenFor(cfg, "$root/car/wallpapers/catalog.json", true))
        assertNotNull(ServiceConfigWire.loginBlockedMessage(ServiceConfigWire.selfHosted(cfg.copy(mode = "offline"))))
    }

    @Test fun onlyPositiveLoginEvidenceOpensLoginOptions() {
        val responses = listOf(
            Triple(200, """{"ok":true,"auth_required":false}""", ServiceProbe.Access.DIRECT),
            Triple(200, """{"ok":true,"auth_required":true}""", ServiceProbe.Access.REQUIRED),
            Triple(401, "", ServiceProbe.Access.REQUIRED),
            Triple(403, """{"error_code":"login_required"}""", ServiceProbe.Access.REQUIRED),
            Triple(403, "", ServiceProbe.Access.DENIED),
            Triple(404, "", ServiceProbe.Access.UNKNOWN),
            Triple(200, "<html>login</html>", ServiceProbe.Access.UNKNOWN),
            Triple(-1, "", ServiceProbe.Access.UNREACHABLE),
            Triple(502, "", ServiceProbe.Access.UNREACHABLE)
        )
        for ((code, body, result) in responses) assertEquals(result, ServiceProbe.classify(code, body))
    }

    @Test fun desktopAndToolsPreferTheSameReleaseRootWithoutChangingStoredCredentials() {
        val cfg = ServiceSettings(ServiceMode.CUSTOM, "$root/speech", root, "$root/geo")
        val implicit = ServiceConfigRules.resolve(cfg)
        assertEquals("", implicit.releaseBase)
        assertEquals(root, ServiceConfigRules.releaseRoot(implicit))
        assertEquals(base, ServiceConfigRules.toolsBase(implicit))
        val voiceOnly = ServiceConfigRules.resolve(cfg.copy(customContentBase = ""))
        assertEquals("$root/speech", ServiceConfigRules.releaseRoot(voiceOnly))
        assertEquals("$root/speech/car/tools", ServiceConfigRules.toolsBase(voiceOnly))
        val separate = ServiceConfigRules.resolve(cfg.copy(customReleaseBase = "$root/releases/"))
        assertEquals("$root/releases", ServiceConfigRules.releaseRoot(separate))
        assertEquals("$root/releases/car/tools", ServiceConfigRules.toolsBase(separate))
    }

    @Test fun offlineGeoOnlyAndInvalidConfigsNeverSelectACloudUpdateSource() {
        for (cfg in listOf(services.copy(mode = ServiceMode.OFFLINE, releaseBase = root),
            services.copy(mode = ServiceMode.OFFICIAL), ResolvedServices(ServiceMode.CUSTOM, geoBase = root),
            ServiceConfigRules.resolve(ServiceSettings(ServiceMode.CUSTOM, root, "https://other.example")))) {
            assertEquals("", ServiceConfigRules.releaseRoot(cfg))
            assertEquals("", ServiceConfigRules.toolsBase(cfg))
        }
    }

    @Test fun toolTokensNeverGoToGitHubOrUnrelatedPaths() {
        for (path in listOf("island.json", "releases/voice-12.apk"))
            assertTrue(ServiceConfigRules.toolTokenAllowed(base, "$base/$path"))
        for (bad in listOf("https://github.com/a.apk", "$root/car/tools2/voice.apk", "$base/../bad.apk",
            "$base/%2e%2e/bad.apk", "http://cloud.example/car/tools/v.apk", "$root:444/car/tools/a.apk"))
            assertFalse(bad, ServiceConfigRules.toolTokenAllowed(base, bad))
    }

    @Test fun eachToolPrefersAnAvailableCloudPackage() {
        val cloud = ToolInstaller.Info(source = base)
        assertSame(cloud, ToolInstaller.selectPackage(base, { cloud }, { error("unneeded") }, { fail() }))
        val public = ToolInstaller.Info(versionName = "1.0.0")
        val fallback = ToolInstaller.selectPackage(base, { throw ToolInstaller.NoCloudPackage("missing") },
            { public }, { assertEquals("missing", it) })
        assertTrue(fallback.source.isEmpty())
        assertTrue(fallback.current(base, fallback.epoch))
        assertFalse(fallback.current("", fallback.epoch))
        assertFalse(fallback.current(base, fallback.epoch + 1))
        assertEquals(public, ToolInstaller.selectPackage("", { error("no host") }, { public }, { fail() }))
    }

    @Test fun invalidManifestsMustNotInstallAnything() {
        val tool = requireNotNull(ToolInstaller.tool("wallpaper"))
        val json = JSONObject().put("versionCode",3).put("versionName","1.0.3")
            .put("sha256","c".repeat(64)).put("url","https://other.example/car/tools/test.apk")
        assertThrows(IllegalArgumentException::class.java) {
            ToolInstaller.selectPackage(base, { ToolInstaller.parseManifest(tool, json, base, emptyList()) },
                { error("invalid metadata must be rejected") }, { fail() })
        }
    }
}
