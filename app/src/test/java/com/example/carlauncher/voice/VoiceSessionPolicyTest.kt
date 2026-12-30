package com.example.carlauncher.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSessionPolicyTest {

    @Test
    fun keepsDuckWhileProcessingOrSpeaking() {
        assertFalse(VoiceSessionPolicy.shouldRestoreDuck(false, false, "processing"))
        assertFalse(VoiceSessionPolicy.shouldRestoreDuck(false, false, "preparing"))
        assertFalse(VoiceSessionPolicy.shouldRestoreDuck(false, true, "speaking"))
        assertFalse(VoiceSessionPolicy.shouldRestoreDuck(true, false, "processing"))
    }

    @Test
    fun keepsDuckAcrossContinuousDialogUntilSessionEnds() {
        // 播报结束但仍在连续对话会话里：等 END 或下一轮 BEGIN 再决定
        assertFalse(VoiceSessionPolicy.shouldRestoreDuck(true, false, "done"))
        assertFalse(VoiceSessionPolicy.shouldRestoreDuck(false, true, "done"))
    }

    @Test
    fun restoresWhenManualTurnOrSessionReallyEnds() {
        assertTrue(VoiceSessionPolicy.shouldRestoreDuck(false, false, "done"))
        assertTrue(VoiceSessionPolicy.shouldRestoreDuck(false, false, "listening"))
        assertTrue(VoiceSessionPolicy.shouldRestoreDuck(false, false, "idle"))
    }

    @Test
    fun wakePreDoesNotGetRestoredByStrayEnd() {
        assertFalse(VoiceSessionPolicy.shouldRestoreDuck(false, false, "wake_pre"))
    }
}