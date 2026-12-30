package com.example.carlauncher.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceStartPolicyTest {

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