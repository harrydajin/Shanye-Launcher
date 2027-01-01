package com.example.carlauncher.net

import org.junit.Assert.*
import org.junit.Test

class UpdateCheckTest {
    @Test fun anEmptyOrHtmlSuccessIsNotAnUpToDateDesktop() {
        val manifest = org.json.JSONObject().put("versionCode", 517).put("versionName", "0.7.58")
            .put("url", "app.apk").put("sha256", "a".repeat(64))
        assertNotNull(UpdateCheck.desktopManifest(manifest.toString()))
        for (body in listOf("", "<html>ok</html>", "{}", """{"ok":true}""",
            manifest.put("versionCode", 0).toString(),
            manifest.put("versionCode", 517).put("sha256", "bad").toString(),
            manifest.put("sha256", "a".repeat(64)).put("versionName", "").toString())) {
            assertNull(UpdateCheck.desktopManifest(body))
        }
    }

    @Test fun aPublicComparisonOnlySwitchesForStrictlyNewerPackages() {
        assertTrue(UpdateCheck.keepCloud("0.7.58", null))
        assertTrue(UpdateCheck.keepCloud("0.7.58", "0.7.58"))
        assertTrue(UpdateCheck.keepCloud("0.7.58", "0.7.57"))
        assertTrue(UpdateCheck.keepCloud("0.7.58", "broken"))
        assertTrue(UpdateCheck.keepCloud("canary", "0.7.60"))
        assertFalse(UpdateCheck.keepCloud("0.7.58", "0.7.100"))
    }
}
