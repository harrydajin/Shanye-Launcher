package com.example.carlauncher.voice

import org.junit.Assert.*
import org.junit.Test

class VoiceResponseTest {
    @Test fun currentNavigationOnly() {
        val now = java.util.Calendar.getInstance().apply { clear(); set(2026, 11, 31, 23, 45) }.timeInMillis
        val nav = com.example.carlauncher.nav.NavState(active=true, road="湖滨路", routeRemainSeconds=1200)
        val traffic = com.example.carlauncher.nav.TrafficState(remainLights=7, remainLightsAt=now)
        fun ask(t: String) = VoiceQueryFormat.navigationDetail(t,nav,traffic,now)
        assertEquals("前方还有7个红绿灯", ask("还有几个红绿灯"))
        assertEquals("预计1月1日00点05分到达", ask("几点能到"))
        assertEquals("预计还需要20分钟", ask("还有多久到"))
        assertEquals("当前在湖滨路", ask("现在在哪条路上"))
        assertNull(ask("导航到红绿灯厂"))
        assertEquals("暂时没有剩余红绿灯数据",
            VoiceQueryFormat.navigationDetail("还有几个红绿灯",nav,traffic,now + 20000))
    }

    @Test fun completeSentencesOnly() {
        val head = "第一句有3.5公里，需要十分钟。"
        val s = head + "这是其余的回复。".repeat(7)
        assertEquals(head to s.drop(head.length), VoiceResponse.split(s))
        assertNull(VoiceResponse.split("好的，音乐已暂停。"))
        assertNull(VoiceResponse.split("内容没有完整句号，".repeat(8)))
        assertNull(VoiceResponse.split("“" + s + "”"))
    }

    @Test fun independentChecks() {
        assertTrue(VoiceResponse.coherent(listOf("media_pause","volume_set","navigate")))
        assertFalse(VoiceResponse.coherent(listOf("media_pause","media_play")))
        assertFalse(VoiceResponse.coherent(listOf("mute","volume_up")))
        assertEquals("音乐未暂停，音量 30%", VoiceResponse.summary(emptyList(), true,false,"音量 30%"))
        assertEquals("播放状态未确认，音量变化未确认", VoiceResponse.summary(emptyList(), null,true,"音量变化未确认"))
    }
}
