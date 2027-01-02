package com.shanoye.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeChannelTextTest {
    @Test fun signalDistinguishesSilenceAndStaleFramesFromAStoppedService() {
        val level = WakeInputLevel(true)
        assertEquals("暂未监听", level.status(0, false))
        assertEquals("双声道 · 等待音频输入", level.status(0, true))
        level.accept(floatArrayOf(-0.5f, 0.01f), 0)
        level.accept(floatArrayOf(0f), 200)
        assertEquals("双声道 · 平均 -9 / 峰值 -6 dBFS", level.status(500, true))
        level.accept(floatArrayOf(0f), 1000)
        assertEquals("双声道 · 未检测到声音", level.status(1030, true))
        assertEquals("双声道 · 等待音频输入", level.status(3000, true))
    }

    @Test fun distinguishesOfflineFallbackFromAnUnavailableDetector() {
        val issue = detectorError(18701)
        assertEquals("Sherpa 监听中\n本机扩展 网络不通，联网后自动重试（18701）",
            wakeChannelText("本机扩展", false, true, issue))
        assertEquals("本机扩展 $issue", wakeChannelText("本机扩展", false, false, issue))
        assertEquals("本机扩展", wakeChannelText("本机扩展", true, true, issue))
    }

    @Test fun ignoresPreviousErrorsWhenExtensionIsOff() {
        assertEquals("Sherpa", wakeChannelText(null, false, true, detectorError(18701)))
        assertEquals("暂未监听", wakeChannelText(null, false, false, ""))
        assertEquals("请检查系统时间（18006）", detectorError(18006))
        assertEquals("服务不可用（42）", detectorError(42))
    }
}
