package com.example.carlauncher.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StopCheckTest {
    @Test fun requiresExitAndPackageConfirmation() = runBlocking {
        for (reply in listOf(null, "", "STOP_FAILED", "NO_PRIVILEGE", "Permission denied", "SecurityException\nSTOP_SENT")) {
            assertNotEquals(StopCheck.Result.STOPPED, StopCheck.verify(reply) { true })
        }
        assertEquals(StopCheck.Result.UNKNOWN, StopCheck.verify("STOP_SENT") { false })
        var count = 0
        assertEquals(StopCheck.Result.STOPPED, StopCheck.verify("STOP_SENT\n") { ++count == 2 })
    }

    @Test fun onlyVisibleThirdPartyPackages() {
        for (pkg in listOf("", "foo", "com.android.systemui", "com.example.self", "foo.bar;other", "com.syu.music"))
            assertFalse(StopCheck.allowed(pkg, "com.example.self"))
        assertTrue(StopCheck.allowed("com.autonavi.amapauto", "com.example.self"))
    }
}
