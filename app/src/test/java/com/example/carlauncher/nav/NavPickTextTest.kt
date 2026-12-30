package com.example.carlauncher.nav

import org.junit.Assert.*
import org.junit.Test

class NavPickTextTest {
    @Test fun onlyLiveMicInvitesSpeech() {
        for (mic in NavMic.values()) for (confirm in listOf(false, true)) for (count in listOf(false, true)) {
            val label = NavPickText.voice(mic, confirm, count)
            assertEquals(mic == NavMic.LISTENING, label.startsWith("正在听"))
            if (count && mic != NavMic.LISTENING) assertFalse(label.contains("说"))
        }
    }

    @Test fun audioRequiresAnOpenTurnAndEndsCleanly() {
        for (state in NavMic.values()) {
            if (state != NavMic.STARTING) assertEquals(state, state.onAudio())
        }
        assertEquals(NavMic.LISTENING, NavMic.STARTING.onAudio())
        assertEquals(NavMic.IDLE, NavMic.LISTENING.onEnd().onAudio())
        assertEquals(NavMic.REPLY, NavMic.REPLY.onEnd())
        assertEquals(NavMic.UNAVAILABLE, NavMic.STARTING.onEnd())
        assertEquals(NavMic.UNAVAILABLE, NavMic.REQUESTED.onEnd())
    }

    @Test fun distinguishBranches() {
        assertEquals(7, NavPickText.suffixStart("晋城市人民医院", "晋城市人民医院水陆院区"))
        assertEquals(8, NavPickText.suffixStart("晋城市人民医院", "晋城市人民医院-体检中心"))
        assertNull(NavPickText.suffixStart("医院", "晋城市人民医院"))
        assertNull(NavPickText.suffixStart("医院", "医院"))
    }

    @Test fun abbreviationsKeepCrossCityAddressesAndMissingDistances() {
        assertEquals("山西省晋城市", NavPickText.commonArea(listOf("山西省晋城市城区瑞丰路","山西省晋城市城区白水街")))
        assertEquals("", NavPickText.commonArea(listOf("晋城市城区瑞丰路","太原市中心街")))
        assertEquals("", NavPickText.distance(-1))
        assertEquals("约1.4 公里  ", NavPickText.distance(1400))
    }
}
