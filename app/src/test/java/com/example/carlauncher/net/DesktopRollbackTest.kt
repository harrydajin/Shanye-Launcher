package com.example.carlauncher.net

import com.example.carlauncher.net.DesktopRollback.History
import org.junit.Assert.*
import org.junit.Test

class DesktopRollbackTest {
    private val rollback = DesktopRollback
    private val digest = "b".repeat(64)
    private val stable = rollback.parse("0.7.58 120 $digest")!!
    private val known = History("0.7.59", "0.7.58")
    @Test fun launchesNotDownloadsShiftHistory() {
        assertEquals(known, rollback.observed(known, "0.7.59"))
        assertEquals(known, rollback.observed(known, ""))
        assertEquals(History("0.7.64", "0.7.59"), rollback.observed(known, "0.7.64"))
    }
    @Test fun neverSubstituteWrongBuildAfterSkippingARelease() {
        val skipped = known.copy(previous = "0.7.56")
        assertNull(rollback.choose(skipped, true, listOf(stable)).bundle)
        val actual = stable.copy(version = "0.7.56")
        assertEquals(actual, rollback.choose(skipped, true, listOf(stable,actual)).bundle)
    }
    @Test fun legacyUpgradeFallbackIsExplicitAndNeverOfferedOnFreshInstall() {
        val old = known.copy(previous = "")
        assertNull(rollback.choose(old, false, listOf(stable)).bundle)
        val target = rollback.choose(old, true, listOf(stable))
        assertTrue(target.fallback)
        assertEquals(stable, target.bundle)
        assertFalse(rollback.choose(known, true, listOf(stable)).fallback)
    }
    @Test fun badIndexesInvalidPathsAndForwardBuildsAreRefused() {
        for (s in listOf("../a 1 $digest","0.7.58 -1 $digest", "0.7.58 1 bad", "0.7.58 8000000000 $digest"))
            assertNull(rollback.parse(s))
        assertNull(rollback.choose(known, true, listOf(stable,stable)).bundle)
        assertNull(rollback.choose(History("0.7.57","0.7.58"),true,listOf(stable)).bundle)
    }
}
