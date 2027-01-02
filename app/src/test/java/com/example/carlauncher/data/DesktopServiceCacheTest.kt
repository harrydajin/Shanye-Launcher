package com.example.carlauncher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopServiceCacheTest {
    @Test fun frameReadsDoNotRepeatThePackageLookup() {
        val cache = DesktopServiceCache()
        var probes = 0
        repeat(100) { assertTrue(cache.ready { probes++; true }) }
        assertEquals(1, probes)
    }

    @Test fun packageChangesDiscardBothMissingAndPreviouslyTrustedResults() {
        val cache = DesktopServiceCache()
        assertFalse(cache.ready { false })
        assertFalse(cache.ready { error("No new package event yet") })
        cache.reset()
        assertTrue(cache.ready { true })
        cache.reset()
        assertFalse(cache.ready { false })
    }
}
