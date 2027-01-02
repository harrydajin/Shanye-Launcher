package com.shanoye.voice

import com.example.carshared.SpokenControls
import org.junit.Assert.*
import org.junit.Test

class EndDialogTest {
    @Test fun explicitClosingsOnly() {
        for (s in listOf("没事了", "嗯，没事儿了", "你好小野，没事了。", "没事了，谢谢", "停止收音", "结束对话"))
            assertTrue(s, SpokenControls.endsDialog(s))
        for (s in listOf("没事了，继续导航", "取消导航", "结束导航", "没事了帮我打开音乐", "导航到美食街", "确认出发", ""))
            assertFalse(s, SpokenControls.endsDialog(s))
    }

    @Test fun noiseCannotHoldAStableExitButContinuedSpeechReplacesIt() {
        for (choosing in listOf(false, true)) {
            val ep = NavEndpoint(choosing)
            ep.update("没事了", 100L)
            assertFalse(ep.canFinish(600L, 250L))
            assertFalse(ep.canFinish(0L, 1300L))
            assertTrue(ep.canFinish(0L, 1450L))
            assertTrue(ep.canFinish(560L, 700L))
            ep.update("没事了继续导航", 1550L)
            assertFalse(ep.canFinish(0L, 4500L))
            ep.update("没事儿了", 4600L)
            ep.update("", 4660L)
            assertFalse(ep.canFinish(0L, 7800L))
        }
    }

    @Test fun backgroundNoiseDoesNotRestartOrCutOffLongAddresses() {
        assertFalse(ListenPolicy.noWordsTimeout(4799L, 3000L, true, false))
        assertTrue(ListenPolicy.noWordsTimeout(4800L, 3000L, true, false))
        assertTrue(ListenPolicy.noWordsTimeout(8800L, 7000L, true, false))
        assertFalse(ListenPolicy.noWordsTimeout(12000L, 7000L, true, true))
        assertFalse(ListenPolicy.quietExit(false, false, false))
        assertTrue(ListenPolicy.quietExit(false, true, false))
        assertTrue(ListenPolicy.quietExit(false, false, true))
    }
}
