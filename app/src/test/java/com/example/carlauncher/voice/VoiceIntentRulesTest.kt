package com.example.carlauncher.voice

import com.example.carlauncher.nav.NavState
import com.example.carlauncher.plugin.VehicleDataBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceIntentRulesTest {
    @Test fun slideshowCommandsDoNotInterceptMusicOrOpeningTheApp() {
        listOf("换壁纸", "切换壁纸", "下一张壁纸", "换一张壁纸", "帮我换个桌面壁纸", "壁纸换一张",
            "换张背景图", "把壁纸切换到下一张", "切到下一张壁纸", "山野壁纸下一张").forEach {
            assertEquals(it, VoiceIntentRules.Slide.NEXT, VoiceIntentRules.wallpaperStep(it))
        }
        listOf("上一张壁纸", "换回上一张壁纸", "把壁纸换成上一张", "返回上一张桌面壁纸").forEach {
            assertEquals(it, VoiceIntentRules.Slide.PREVIOUS, VoiceIntentRules.wallpaperStep(it))
        }
        listOf("打开山野壁纸", "下一首", "上一张", "壁纸音乐下一首", "不要切换壁纸",
            "我不想换壁纸", "关闭壁纸音乐", "导航到壁纸店", "换壁纸的功能在哪里").forEach {
            assertEquals(it, null, VoiceIntentRules.wallpaperStep(it))
        }
    }

    @Test fun mediaNegationAndSequence() {
        listOf("音乐别停", "不要暂停音乐", "别把音乐关掉").forEach {
            assertTrue(VoiceIntentRules.keepsMusic(it))
            assertFalse(VoiceIntentRules.isMediaPauseRequest(it))
        }
        assertTrue(VoiceIntentRules.isWakeOnly("你好小智"))
        assertFalse(VoiceIntentRules.isWakeOnly("小智暂停音乐"))
        assertFalse(VoiceIntentRules.isMediaPauseRequest("播放关于夏天的歌"))
        assertFalse(VoiceIntentRules.isMediaPauseRequest("播放永不停歇这首歌"))
        assertTrue(VoiceIntentRules.isMediaPauseRequest("不要再播放音乐"))
        assertTrue(VoiceIntentRules.isMediaPauseRequest("不要放音乐"))
        assertTrue(VoiceIntentRules.isMediaPauseRequest("停止播放音乐"))
        assertTrue(VoiceIntentRules.multiAction("先暂停音乐再导航"))
        assertFalse(VoiceIntentRules.multiAction("接着播放音乐"))
    }

    @Test
    fun volumeQueryDoesNotSwallowVolumeSetting() {
        assertTrue(VoiceIntentRules.isVolumeQuery("现在音量多大"))
        assertTrue(VoiceIntentRules.isVolumeQuery("当前音量是多少"))
        assertTrue(VoiceIntentRules.isVolumeQuery("音量几格"))

        // 同一个「当前音量」词根，带设置动作时必须走控制分支
        assertFalse(VoiceIntentRules.isVolumeQuery("把当前音量调到30"))
        assertFalse(VoiceIntentRules.isVolumeQuery("现在音量调到百分之五十"))
        assertFalse(VoiceIntentRules.isVolumeQuery("音量调大一点"))
        assertFalse(VoiceIntentRules.isVolumeQuery("静音"))
    }

    @Test
    fun queryRulesClassifyCommonPhrases() {
        assertTrue(VoiceIntentRules.isTimeQuery("现在几点了"))
        assertTrue(VoiceIntentRules.isMediaQuery("现在放的是什么歌"))
        assertTrue(VoiceIntentRules.isMediaQuery("音乐暂停了吗"))
        assertTrue(VoiceIntentRules.isNavQuery("导航到哪了"))
        assertTrue(VoiceIntentRules.isNavQuery("还有多久到"))
        assertTrue(VoiceIntentRules.isWeatherQuery("现在天气怎么样"))
        assertTrue(VoiceIntentRules.isWeatherQuery("外面多少度"))

        assertFalse(VoiceIntentRules.isMediaQuery("下一首"))
        assertFalse(VoiceIntentRules.isNavQuery("导航回家"))
        assertFalse(VoiceIntentRules.isWeatherQuery("把空调调到多少度"))
    }

    @Test
    fun navSpeechFormattingCoversInactiveAndActiveStates() {
        assertEquals(
            VoiceQueryFormat.NAV_NONE,
            VoiceQueryFormat.navSpeech(NavState(active = false))
        )
        assertEquals(
            "正在导航去晋城东站，剩余280米，预计还有3分钟",
            VoiceQueryFormat.navSpeech(
                NavState(
                    active = true,
                    destination = "晋城东站",
                    distanceMeters = 280,
                    minutes = 3
                )
            )
        )
        assertEquals(
            "正在导航中，剩余12.4公里",
            VoiceQueryFormat.navSpeech(
                NavState(active = true, distanceKm = "12.4", minutes = 0)
            )
        )
    }

    @Test
    fun vehicleAndIslandQueriesAreClassifiedWithoutStealingControls() {
        assertEquals(VehicleQueryKind.FUEL, VoiceIntentRules.vehicleQueryKind("还有多少油"))
        assertEquals(VehicleQueryKind.FUEL, VoiceIntentRules.vehicleQueryKind("当前油量多少"))
        assertEquals(VehicleQueryKind.SOC, VoiceIntentRules.vehicleQueryKind("电池电量还有多少"))
        assertEquals(VehicleQueryKind.COOLANT, VoiceIntentRules.vehicleQueryKind("水温多少"))
        assertEquals(VehicleQueryKind.VOLTAGE, VoiceIntentRules.vehicleQueryKind("电瓶电压多大"))
        assertEquals(VehicleQueryKind.VOLTAGE, VoiceIntentRules.vehicleQueryKind("控制模块电压"))
        assertEquals(VehicleQueryKind.VOLTAGE, VoiceIntentRules.vehicleQueryKind("现在的车辆电压"))
        assertEquals(VehicleQueryKind.RPM, VoiceIntentRules.vehicleQueryKind("发动机转速多少"))
        assertEquals(VehicleQueryKind.SPEED, VoiceIntentRules.vehicleQueryKind("现在车速多少"))

        assertTrue(VoiceIntentRules.isIslandStatusQuery("灵动岛状态怎么样"))
        assertTrue(VoiceIntentRules.isIslandStatusQuery("灵动岛在线吗"))
        assertFalse(VoiceIntentRules.isIslandStatusQuery("收起灵动岛"))
        assertFalse(VoiceIntentRules.isIslandStatusQuery("隐藏歌词"))
        assertTrue(VoiceIntentRules.isMediaPauseRequest("停止播放音乐"))
        assertTrue(VoiceIntentRules.isMediaPauseRequest("把音乐停了"))
        assertTrue(VoiceIntentRules.isMediaPauseRequest("音乐关掉"))
        assertTrue(VoiceIntentRules.isMediaPauseRequest("别放歌了"))
        assertTrue(VoiceIntentRules.isMediaPauseRequest("关闭音乐"))
        assertTrue(VoiceIntentRules.isMediaPauseRequest("暂停"))
        assertTrue(VoiceIntentRules.isMediaPauseRequest("停一下"))
        assertFalse(VoiceIntentRules.isMediaPauseRequest("放首歌"))
        assertFalse(VoiceIntentRules.isMediaPauseRequest("播放音乐"))
        assertFalse(VoiceIntentRules.isMediaPauseRequest("音乐暂停了吗"))
        assertFalse(VoiceIntentRules.isMediaPauseRequest("播放音乐音量关小"))
        assertFalse(VoiceIntentRules.isMediaPauseRequest("调大音量"))
        assertTrue(VoiceIntentRules.isDismissal("没事儿了"))
        assertTrue(VoiceIntentRules.isDismissal("没事了"))
        assertTrue(VoiceIntentRules.isDismissal("算了"))
        assertTrue(VoiceIntentRules.isDismissal("不用了"))
        assertTrue(VoiceIntentRules.isDismissal("好了谢谢"))
        assertTrue(VoiceIntentRules.isDismissal("再见"))
        assertTrue(VoiceIntentRules.isDismissal("退出语音"))
        assertTrue(VoiceIntentRules.isDismissal("取消吧"))
        assertFalse(VoiceIntentRules.isDismissal("取消导航"))
        assertFalse(VoiceIntentRules.isDismissal("不用开空调"))
        assertFalse(VoiceIntentRules.isDismissal("关闭音乐"))
        assertFalse(VoiceIntentRules.isDismissal("导航回家"))
        assertFalse(VoiceIntentRules.isDismissal("把音乐停了"))
        assertFalse(VoiceIntentRules.isDismissal("今天天气怎么样"))
        assertTrue(VoiceIntentRules.isHomeRequest("回到桌面"))
        assertTrue(VoiceIntentRules.isHomeRequest("回到首页"))
        assertTrue(VoiceIntentRules.isHomeRequest("小野，请帮我返回主页吧"))
        assertFalse(VoiceIntentRules.isHomeRequest("不要回到桌面"))
        assertFalse(VoiceIntentRules.isHomeRequest("先别回到首页"))
        assertFalse(FollowUp.permitted("别回到桌面", "home", null, emptyList()))
        assertTrue(VoiceIntentRules.isHomeRequest("回桌面"))
        assertTrue(VoiceIntentRules.isHomeRequest("返回桌面"))
        assertTrue(VoiceIntentRules.isHomeRequest("回首页"))
        assertTrue(VoiceIntentRules.isHomeRequest("回到主界面"))
        assertTrue(VoiceIntentRules.isHomeRequest("返回主屏"))
        assertTrue(VoiceIntentRules.isHomeRequest("回主屏幕"))
        assertTrue(VoiceIntentRules.isHomeRequest("回主页"))
        assertTrue(VoiceIntentRules.isHomeRequest("退出当前应用"))
        assertTrue(VoiceIntentRules.isHomeRequest("退出"))
        assertTrue(VoiceIntentRules.isHomeRequest("桌面"))
        assertFalse(VoiceIntentRules.isHomeRequest("桌面设置"))
        assertFalse(VoiceIntentRules.isHomeRequest("打开桌面壁纸"))
        assertFalse(VoiceIntentRules.isHomeRequest("退出语音"))
        assertFalse(VoiceIntentRules.isHomeRequest("回家"))
        assertFalse(VoiceIntentRules.isHomeRequest("导航回家"))
        assertFalse(VoiceIntentRules.isWeatherQuery("水温多少度"))
    }

    @Test
    fun wallpaperMusicSwitchCommandsStaySeparateFromNormalMusic() {
        assertEquals(false, VoiceIntentRules.wallpaperMusicPower("关闭壁纸音乐"))
        assertEquals(false, VoiceIntentRules.wallpaperMusicPower("把壁纸音乐关掉"))
        assertEquals(false, VoiceIntentRules.wallpaperMusicPower("关闭壁纸音乐播放"))
        assertEquals(false, VoiceIntentRules.wallpaperMusicPower("暂停壁纸音乐"))
        assertEquals(true, VoiceIntentRules.wallpaperMusicPower("打开壁纸音乐"))
        assertEquals(true, VoiceIntentRules.wallpaperMusicPower("开启壁纸音乐"))
        assertEquals(true, VoiceIntentRules.wallpaperMusicPower("播放壁纸音乐"))
        assertEquals(true, VoiceIntentRules.wallpaperMusicPower("把壁纸音乐开关打开"))
        assertEquals(null, VoiceIntentRules.wallpaperMusicPower("关闭音乐"))
        assertEquals(null, VoiceIntentRules.wallpaperMusicPower("暂停音乐"))
        assertEquals(null, VoiceIntentRules.wallpaperMusicPower("打开音乐"))

        assertTrue(VoiceIntentRules.isWallpaperMusicQuery("壁纸音乐开着吗"))
        assertTrue(VoiceIntentRules.isWallpaperMusicQuery("壁纸音乐关了吗"))
        assertTrue(VoiceIntentRules.isWallpaperMusicQuery("壁纸音乐状态"))
        assertFalse(VoiceIntentRules.isWallpaperMusicQuery("关闭壁纸音乐"))
        assertFalse(VoiceIntentRules.isWallpaperMusicQuery("音乐在播放吗"))
    }

    @Test
    fun vehicleAndIslandSpeechFormatting() {
        val snap = VehicleDataBridge.Snapshot(
            energy = "fuel",
            fuelPct = 58.4f,
            socPct = 82.6f,
            coolantC = 89,
            voltageV = 13.84f,
            rpm = 1850,
            speedKph = 42.3f
        )
        assertEquals("当前剩余油量58%", VoiceQueryFormat.vehicleSpeech(VehicleQueryKind.FUEL, snap))
        assertEquals("当前电池电量83%", VoiceQueryFormat.vehicleSpeech(VehicleQueryKind.SOC, snap))
        assertEquals("当前水温89度", VoiceQueryFormat.vehicleSpeech(VehicleQueryKind.COOLANT, snap))
        assertEquals("车辆上报的电压是13.8伏", VoiceQueryFormat.vehicleSpeech(VehicleQueryKind.VOLTAGE, snap))
        assertEquals("当前发动机转速1850转", VoiceQueryFormat.vehicleSpeech(VehicleQueryKind.RPM, snap))
        assertEquals("当前车速42公里每小时", VoiceQueryFormat.vehicleSpeech(VehicleQueryKind.SPEED, snap))

        assertEquals(null, VoiceQueryFormat.vehicleSpeech(VehicleQueryKind.FUEL, null))
        assertEquals("暂时没有读到剩余油量", VoiceQueryFormat.vehicleMissingSpeech(VehicleQueryKind.FUEL))
        assertEquals("暂时没有读到电池电量", VoiceQueryFormat.vehicleMissingSpeech(VehicleQueryKind.SOC))
        assertEquals("灵动岛在线，连接正常", VoiceQueryFormat.islandSpeech(true, true))
        assertEquals("灵动岛在线，但协议不兼容", VoiceQueryFormat.islandSpeech(true, false))
        assertEquals("灵动岛未连接", VoiceQueryFormat.islandSpeech(false, false))
    }

    @Test fun pauseThenNavValidatesBothParts() {
        assertEquals("晋城市人民医院", VoiceIntentRules.pauseDestination("先把音乐暂停然后导航到晋城市人民医院"))
        assertEquals("火车站", VoiceIntentRules.pauseDestination("暂停音乐再带我去火车站"))
        for (s in listOf("不要暂停音乐再导航到医院","暂停音乐然后导航到","暂停音乐然后导航到医院然后继续播放音乐"))
            assertEquals(null, VoiceIntentRules.pauseDestination(s))
        for (s in listOf("不播放音乐了","先别放歌","停止播放音乐")) assertTrue(s, VoiceIntentRules.isMediaPauseRequest(s))
        assertFalse(VoiceIntentRules.isMediaPauseRequest("能不能播放音乐"))
    }

    @Test fun relativeVolumeWords() {
        assertEquals(1, VoiceIntentRules.relativeVolume("声音还是太小了"))
        assertEquals(1, VoiceIntentRules.relativeVolume("再高一点"))
        assertEquals(-1, VoiceIntentRules.relativeVolume("声音太大了"))
        assertEquals(-1, VoiceIntentRules.relativeVolume("再小一点"))
        assertEquals(null, VoiceIntentRules.relativeVolume("不要再小一点了"))
        assertTrue(VoiceIntentRules.keepsVolume("不要再小一点了"))
        assertTrue(VoiceIntentRules.keepsVolume("别把声音调小"))
        assertFalse(VoiceIntentRules.keepsVolume("调小一点"))
    }
}
