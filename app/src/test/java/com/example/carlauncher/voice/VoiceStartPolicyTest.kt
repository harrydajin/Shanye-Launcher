package com.example.carlauncher.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceStartPolicyTest {
    @Test
    fun bootRetryIsBoundedAndStopsAfterServiceAck() {
        val times = (0..4).mapNotNull { VoiceStartPolicy.bootCheckDelay(29, 24_000, it, false) }
        org.junit.Assert.assertEquals(listOf(1_200L, 4_600L, 6_600L), times)
        for (attempt in 0..3) {
            org.junit.Assert.assertNull(VoiceStartPolicy.bootCheckDelay(29, 24_000, attempt, true))
            org.junit.Assert.assertNull(VoiceStartPolicy.bootCheckDelay(30, 24_000, attempt, false))
            org.junit.Assert.assertNull(VoiceStartPolicy.bootCheckDelay(29, 120_001, attempt, false))
        }
    }

    @Test
    fun bootEntryOnlyForAuthorizedColdHome() {
        for (sdk in 25..36) for (mask in 0..15) {
            org.junit.Assert.assertEquals(sdk in 26..29 && mask == 15,
                VoiceStartPolicy.allowBootEntry(sdk, 25_000, mask and 1 != 0, mask and 2 != 0,
                    mask and 4 != 0, mask and 8 != 0))
        }
        assertFalse(VoiceStartPolicy.allowBootEntry(29, 120_001, true, true, true, true))
    }

    @Test
    fun allVersionsRequireVisibleDesktop() {
        for (sdk in intArrayOf(26, 29, 30, 31, 32, 33, 34, 35)) {
            assertTrue(VoiceStartPolicy.requiresVisibleUi(sdk))
            assertFalse(VoiceStartPolicy.canStartMicrophoneFgs(sdk, desktopVisible = false))
            assertTrue(VoiceStartPolicy.canStartMicrophoneFgs(sdk, desktopVisible = true))
        }
    }

    @Test
    fun pendingIntentOnlyOnAndroid14Plus() {
        for (sdk in 26..33) {
            assertFalse(VoiceStartPolicy.shouldUsePendingIntent(sdk))
        }
        for (sdk in intArrayOf(34, 35)) {
            assertTrue(VoiceStartPolicy.shouldUsePendingIntent(sdk))
        }
    }
}
