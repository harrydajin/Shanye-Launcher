package com.shanoye.island

import org.junit.Assert.*
import org.junit.Test

class NavFeedbackTest {
    @Test fun noZeroSpeedBadgeAndLimitStaysVisible() {
        val still = IslandNav(active=true, curSpeed=0, limitedSpeed=60)
        val status = NavMidLogic.detailInfo(still, 0)
        assertNull(status.speedKph)
        assertEquals(60, status.speedLimitKph)
        assertEquals(XiaoYe.LISTENING, XiaoYe.voiceMood("waking"))
    }

    @Test fun priorityCoversSynthesisAndNearTurns() {
        for (p in listOf("waking","listening","processing","preparing","speaking")) {
            assertEquals(80, VoicePriority.threshold(false, p))
            assertEquals(100, VoicePriority.threshold(true, p))
        }
        assertEquals(0, VoicePriority.threshold(false, "idle"))
        val mic = IslandVoice(phase = "listening", micReady = false)
        assertTrue(VoicePriority.embedded(true,false,false,mic))
        assertEquals("正在开麦", VoicePriority.line(mic))
        assertEquals("正在听", VoicePriority.line(mic.copy(micReady=true)))
        val long = mic.copy(phase="speaking", reply="长回答".repeat(10))
        assertFalse(VoicePriority.embedded(true,false,false,long))
        assertTrue(VoicePriority.embedded(true,false,true,long))
        assertEquals("正在查找", VoicePriority.line(mic.copy(phase="processing", text="地点", progress="正在查找")))
    }

    @Test fun desktopCanChangeWordsWithoutChangingTheLayout() {
        val v = IslandVoice(phase="preparing",reply="新文案",display="receipt")
        assertTrue(quickResult(v))
        assertTrue(quickResult(v.copy(display="brief")))
        assertFalse(quickResult(v.copy(display="panel", reply="已提交路线请求")))
        assertFalse(quickResult(v.copy(phase="listening")))
    }

    @Test fun arrivalOnlyUsesValidRemainingTime() {
        val now = java.util.Calendar.getInstance().apply { clear(); set(2026, 11, 31, 23, 45) }.timeInMillis
        val nav = IslandNav(active = true, routeRemainSeconds = 300)
        assertEquals("23:50", NavMidLogic.arrival(nav, now))
        assertEquals("1/1 00:05", NavMidLogic.arrival(nav.copy(routeRemainSeconds = 1200), now))
        assertNull(NavMidLogic.arrival(nav.copy(routeRemainSeconds = -1), now))
        assertNull(NavMidLogic.arrival(nav.copy(active = false), now))
    }

    @Test fun receiptsAreCompactAcrossPlayback() {
        for (p in listOf("preparing","speaking","done")) {
            for (r in listOf("已提交路线请求。","已取消选点。","正在结束导航","正在为你结束导航"))
                assertTrue(NavFeedback.isReceipt(p, r))
            for (r in listOf("未能打开路线，请重试。","已选择目的地，确认后出发。","已提交路线请求。还有其他问题吗？"))
                assertFalse(NavFeedback.isReceipt(p, r))
        }
        assertFalse(NavFeedback.isReceipt("listening", "已提交路线请求。"))
    }
}
