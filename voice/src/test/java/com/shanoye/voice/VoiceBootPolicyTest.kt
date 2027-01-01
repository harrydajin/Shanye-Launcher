package com.shanoye.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceBootPolicyTest {
    @Test fun iconNeverOpensSettingsAndBootNeverPromptsForPermission() {
        for (permission in listOf(false, true)) for (active in listOf(false, true)) {
            assertEquals(VoiceBootPolicy.Entry.AUTO, VoiceBootPolicy.entry(false, permission, active))
        }
        assertEquals(VoiceBootPolicy.Entry.REQUEST_MIC, VoiceBootPolicy.entry(true, false, false))
        assertEquals(VoiceBootPolicy.Entry.START, VoiceBootPolicy.entry(true, true, false))
        assertEquals(VoiceBootPolicy.Entry.ALREADY_STARTED, VoiceBootPolicy.entry(true, true, true))
    }

    @Test fun olderDevicesRequireAllPrerequisites() {
        for (sdk in 25..36) for (bits in 0..15) {
            assertEquals(sdk in 26..29 && bits == 7, VoiceBootPolicy.allow(sdk,
                bits and 1 != 0, bits and 2 != 0, bits and 4 != 0, bits and 8 != 0))
        }
    }
}
