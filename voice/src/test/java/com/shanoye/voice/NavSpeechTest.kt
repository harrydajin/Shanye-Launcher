package com.shanoye.voice

import org.junit.Assert.*
import org.junit.Test

class NavSpeechTest {
    @Test fun navigationPromptsCanPlayAsPcmButMalformedWavsCannot() {
        val clips = java.io.File("src/main/assets/tts").listFiles().orEmpty()
            .filter { it.name.startsWith("pick_") && it.extension == "wav" }
        assertTrue(clips.size >= 19)
        clips.forEach { file ->
            val bytes = file.readBytes()
            assertNotNull(file.name, NavPcm.parse(bytes))
            assertNull(NavPcm.parse(bytes.copyOf(bytes.size - 2)))
            bytes[22] = 3
            assertNull(NavPcm.parse(bytes))
        }
        val ok = java.io.File("src/main/assets/tts/ok.wav").readBytes()
        assertTrue(requireNotNull(NavPcm.parse(ok)).durationMs <= 900)
        assertNull(NavPcm.parse(ByteArray(0)))
    }

    @Test fun segmentedAnswerCannotReplayAfterInterruption() {
        val part = requireNotNull(NavSpeechTail.create("answer_tail", 19L))
        assertFalse(part.accept(18L, ByteArray(200)))
        assertTrue(part.accept(19L, ByteArray(200)))
        assertFalse(part.accept(19L, ByteArray(200)))
        assertNull(NavSpeechTail.create("answer_tail", 0L))
    }

    @Test fun nameIsConsumedOnlyOnceForTheRightTurn() {
        val part = requireNotNull(NavSpeechTail.create("pick_found", 15L))
        val audio = ByteArray(200)
        assertFalse(part.accept(12L, audio))
        assertTrue(part.accept(15L, audio))
        assertFalse(part.accept(15L, null))
        assertSame(audio, part.audio)
        assertNull(NavSpeechTail.create("pick_selected", 16L))
    }

    @Test fun missingOrMalformedAudioUsesAppropriateFallback() {
        val part = requireNotNull(NavSpeechTail.create("pick_found", 17L))
        assertTrue(part.accept(17L, ByteArray(0)))
        assertNull(part.audio)
        assertEquals("pick_related", part.fallback)
        assertEquals("status_on_screen", NavSpeechTail.create("pick_read",18L)?.fallback)
    }

    @Test fun shortReplyRequiresBothSilenceAndStableText() {
        val e = NavEndpoint(true)
        e.update("第2个。", 1000)
        assertFalse(e.canFinish(410, 1520))
        assertFalse(e.canFinish(510, 1100))
        assertTrue(e.canFinish(450, 1520))
        e.update("第二个不对", 1530)
        assertFalse(e.canFinish(900, 2530))
        e.update("确认", 3000)
        assertFalse(e.canFinish(450, 3600))
        assertTrue(e.canFinish(650, 3700))
    }

    @Test fun routeWordsOnlyShortenCompletedTurns() {
        for (text in listOf("确认路线", "预览第二个", "走第二条", "选择第一个路线", "选第2个路线", "切换到第三个方案", "看路线", "开车要多久", "预选第三个")) {
            val active = NavEndpoint(true)
            active.update(text, 50)
            assertFalse(text, active.canFinish(559, 800))
            assertTrue(text, active.canFinish(560, 800))
            active.update(text + "后还要", 810)
            assertFalse(text, active.canFinish(1100, 2200))
            val idle = NavEndpoint(false)
            idle.update(text, 50)
            assertFalse(text, idle.canFinish(1000, 1100))
        }
        val stop = NavEndpoint(false)
        stop.update("帮我结束导航", 10)
        assertTrue(stop.canFinish(650, 950))
        stop.update("不要结束导航", 960)
        assertFalse(stop.canFinish(1000, 2500))
    }

    @Test fun ordinaryConversationAndIncompleteAddressesKeepTheirTimeout() {
        val e = NavEndpoint(false)
        for (t in listOf("第一个","确认","导航到晋城市","导航到医院的","导航到晋城人民医院附近的")) {
            e.update(t, 0)
            assertFalse(t, e.canFinish(1600, 2000))
        }
        e.update("导航到晋城市人民医院", 2300)
        assertFalse(e.canFinish(520, 3000))
        assertTrue(e.canFinish(870, 3200))
    }

    @Test fun shortQuestionsAfterInterruptionNeedSilenceAndStableRecognition() {
        val e = NavEndpoint(false)
        for (t in listOf("现在几点了？","小野，现在几点了","这是什么歌","结束对话")) {
            e.update(t, 1000)
            assertFalse(e.canFinish(1000, 1120))
            assertFalse(e.canFinish(559, 1700))
            assertTrue(e.canFinish(560, 1700))
            e.update(t + "然后", 1800)
            assertFalse(e.canFinish(2000, 4000))
        }
        e.update("现在", 100)
        assertFalse(e.canFinish(1000, 1200))
    }

    @Test fun quickCommandsOnlyCommitStableWholeText() {
        for (t in listOf("停止播放音乐","调高音量","静音","下一首")) {
            val e = NavEndpoint(false)
            e.update(t, 1L)
            assertFalse(e.canFinish(559, 1000))
            assertTrue(e.canFinish(560, 1000))
            e.update(t + "然后", 1100)
            assertFalse(e.canFinish(2000, 3500))
        }
        for (t in listOf("好的","可以","不要确认","确认出发不对")) {
            val e = NavEndpoint(true)
            e.update(t, 1)
            assertFalse(t, e.canFinish(1000, 1300))
        }
    }
}
