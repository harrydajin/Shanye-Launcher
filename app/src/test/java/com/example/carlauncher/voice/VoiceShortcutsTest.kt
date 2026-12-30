package com.example.carlauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceShortcutsTest {
    @Test fun offlineMusicAndVolumePhrases() {
        for (text in listOf("你好小野，暂停一下音乐", "先把音乐停一下", "能不能帮我把音乐暂停一下", "停止播放音乐"))
            assertEquals(text, "media_pause", VoiceShortcuts.action(text))
        for (text in listOf("继续播", "恢复播放音乐", "接着放", "能否放首歌", "播放"))
            assertEquals(text, "media_play", VoiceShortcuts.action(text))
        assertEquals("time", VoiceShortcuts.action("现在几点"))
        assertEquals("unmute", VoiceShortcuts.action("小野，关闭静音"))
        assertEquals("volume_down", VoiceShortcuts.action("请小声点"))
        assertEquals("media_previous", VoiceShortcuts.action("切到上一首"))
        assertEquals(listOf("media_pause","volume_down"), VoiceShortcuts.compound("把音乐停一下然后声音小点"))
        for (text in listOf("音乐暂停了吗", "音乐别停", "暂停壁纸音乐", "暂停音乐再导航", "不想暂停音乐", "不要暂停"))
            assertNull(text, VoiceShortcuts.action(text))
    }

    @Test fun transientSilenceOrStaleSnapshotCannotConfirmPause() {
        val pause = MediaConfirmation(false)
        assertNull(pause.observe(0, false, true, false))
        assertEquals(true, pause.observe(110, false, true, true))
        assertNull(pause.observe(220, null, true, false))
        assertNull(pause.observe(330, null, true, false))
        assertEquals(false, pause.observe(440, null, true, false))
        val noSession = MediaConfirmation(false)
        assertNull(noSession.observe(1000, null, false, false))
        assertNull(noSession.observe(2000, null, false, false))
    }

    @Test fun explicitSessionOrSystemPlaybackTransitionCanConfirm() {
        val pause = MediaConfirmation(false)
        assertNull(pause.observe(1000, false, null, null))
        assertEquals(false, pause.observe(1210, false, null, null))
        val play = MediaConfirmation(true)
        assertNull(play.observe(1000, null, false, true))
        assertEquals(true, play.observe(1210, null, false, true))
    }

    @Test fun everydayCommandsWithAddressAndFillers() {
        val groups = mapOf(
            "home" to listOf("回到桌面","返回主页","回到首页","打开主页","回到主界面"),
            "show_apps" to listOf("打开应用列表","进入所有应用","调出应用抽屉","看看全部软件","显示应用中心"),
            "open_music" to listOf("打开音乐","进入音乐软件","打开播放器","打开音乐APP","启动音乐播放器"),
            "media_pause" to listOf("暂停音乐","停止播放音乐","暂停播放","停止音乐"),
            "media_play" to listOf("播放音乐","继续播放","放歌","开始播放音乐"),
            "media_next" to listOf("下一曲","切歌"),
            "media_previous" to listOf("上一首","上一曲"),
            "volume_up" to listOf("提高音量","音量调大"),
            "volume_down" to listOf("降低音量","声音小一点"),
            "mute" to listOf("静音","开启静音"),
            "unmute" to listOf("解除静音","恢复声音")
        )
        for ((type, phrases) in groups) for (phrase in phrases)
            for (prefix in listOf("", "小野，", "请", "帮我", "麻烦你"))
                for (suffix in listOf("", "吧。")) {
                    val input = prefix + phrase + suffix
                    assertEquals(input, type, VoiceShortcuts.action(input))
                }
    }

    @Test fun onlyExecuteCompleteCompatibleCommands() {
        assertEquals(listOf("media_pause","home"), VoiceShortcuts.compound("先暂停音乐，然后回到首页"))
        assertEquals(listOf("volume_down","media_next","time"), VoiceShortcuts.compound("声音小一点再下一首然后报时"))
        assertEquals(listOf("open_music","volume_up"), VoiceShortcuts.compound("打开播放器并且提高音量"))
        for (text in listOf("暂停音乐再继续播放","静音然后提高音量","先打开应用列表然后回首页",
            "先回到桌面再做别的","打开音乐然后暂停音乐","导航到再会路"))
            assertNull(text, VoiceShortcuts.compound(text))
        for (text in listOf("打开QQ音乐","打开音乐设置","壁纸音乐","现在播放的音乐叫什么"))
            assertNull(text, VoiceShortcuts.action(text))
    }

    @Test fun followUpNeedsMatchingContext() {
        fun follow(text: String, last: String? = null, playing: Boolean = false, nav: Boolean = false) =
            VoiceShortcuts.followUp(text, last, playing, nav)
        assertEquals("提高音量", follow("再来一点","声音大一点"))
        assertEquals("降低音量", follow("再调一档","降低音量"))
        assertEquals("下一首", follow("换一个", playing = true))
        assertEquals("导航剩余", follow("还有多久", nav = true))
        assertEquals("回到桌面", follow("退出来","打开应用列表"))
        assertEquals("打开QQ音乐", follow("算了，还是QQ音乐吧","打开酷我音乐"))
        assertNull(follow("再来一点","打开应用列表"))
        assertNull(follow("换一个"))
        assertNull(follow("还有多久"))
        assertNull(follow("换成酷狗音乐","今天天气"))
    }
}
