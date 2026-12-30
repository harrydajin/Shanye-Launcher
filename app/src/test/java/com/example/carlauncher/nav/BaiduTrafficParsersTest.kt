package com.example.carlauncher.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BaiduTrafficParsersTest {

    @Test
    fun parseTrafficLights_prefersTargetDirectionAndMatchesBaiduColorEnum() {
        val raw = """[
            {"crossIndex":0,"isHotLight":true,"lightId":"16855666360","linkID":1539032253,"linkIndex":37,
             "mAddDist":1443,"mLightDirection":1,"mRemainDist":68,
             "mPeriodLights":[{"mBackupText":"等待","mBlinkPeriod":3,"mBlinkShowCountDown":true,"mBlinkText":"",
                "mLightType":1,"mPeriod":1797848467,"mRemainSec":83,"mShowCountDown":true}],
             "mTargetDirection":false,"mTimestamp":1797848384},
            {"crossIndex":1,"isHotLight":true,"lightId":"16855666360","linkID":1539032253,"linkIndex":37,
             "mAddDist":1443,"mLightDirection":0,"mRemainDist":68,
             "mPeriodLights":[{"mBackupText":"等待","mBlinkPeriod":3,"mBlinkShowCountDown":true,"mBlinkText":"",
                "mLightType":1,"mPeriod":1797848431,"mRemainSec":47,"mShowCountDown":true}],
             "mTargetDirection":true,"mTimestamp":1797848384}
        ]"""
        val parsed = BaiduTrafficParsers.parseTrafficLights(raw, 1_000L)
        assertEquals(BaiduTrafficParsers.ParseStatus.DATA, parsed.status)
        val snap = parsed.snapshot!!
        assertEquals(TrafficLightColor.RED, snap.color)
        assertEquals(47, snap.seconds)
        assertEquals(0, snap.direction)
        assertEquals(1, snap.rawStatus)
        assertEquals(1_000L, snap.updatedAt)
    }

    @Test
    fun parseTrafficLights_handlesGreenYellowFlashNoCountdownAndFallbackText() {
        val green = """[{"mRemainDist":10,"mLightDirection":0,"mPeriodLights":[
            {"mLightType":3,"mRemainSec":12,"mShowCountDown":true}
        ]}]"""
        val g = BaiduTrafficParsers.parseTrafficLights(green, 50L).snapshot!!
        assertEquals(TrafficLightColor.GREEN, g.color)
        assertEquals(12, g.seconds)

        // 4=黄闪；不显示倒计时时 seconds=-1
        val yellow = """[{"mRemainDist":10,"mLightDirection":2,"mPeriodLights":[
            {"mLightType":4,"mRemainSec":3,"mShowCountDown":false}
        ]}]"""
        val y = BaiduTrafficParsers.parseTrafficLights(yellow, 50L).snapshot!!
        assertEquals(TrafficLightColor.YELLOW, y.color)
        assertEquals(-1, y.seconds)

        // 枚举缺失时用备份文案推断灯色
        val byText = """[{"mRemainDist":10,"mPeriodLights":[
            {"mLightType":0,"mRemainSec":9,"mShowCountDown":true,"mBackupText":"绿灯"}
        ]}]"""
        val t = BaiduTrafficParsers.parseTrafficLights(byText, 50L).snapshot!!
        assertEquals(TrafficLightColor.GREEN, t.color)
        assertEquals(9, t.seconds)
    }

    @Test
    fun parseTrafficLights_emptyAndInvalid() {
        val empty = BaiduTrafficParsers.parseTrafficLights("[]", 1L)
        assertEquals(BaiduTrafficParsers.ParseStatus.EMPTY, empty.status)
        assertNull(empty.snapshot)

        val invalid = BaiduTrafficParsers.parseTrafficLights("not-json", 1L)
        assertEquals(BaiduTrafficParsers.ParseStatus.INVALID, invalid.status)
    }

    @Test
    fun parseRoadConditions_ignoresInvalidSegmentsAndAggregatesWorst() {
        val raw = """[
            {"addDist":0,"distance":6861,"roadConditionType":1,"travelTime":634},
            {"addDist":0,"distance":909,"roadConditionType":0,"travelTime":154}
        ]"""
        val clear = BaiduTrafficParsers.parseRoadConditions(raw, 123L)
        assertEquals(BaiduTrafficParsers.ParseStatus.DATA, clear.status)
        val c = clear.snapshot!!
        assertEquals(RoadCongestion.CLEAR, c.congestion)
        assertEquals(6861, c.totalMeters)
        assertEquals(-1, c.congestedMeters)
        assertEquals(-1, c.slowMeters)

        val mixed = """[
            {"distance":200,"roadConditionType":2},
            {"distance":300,"roadConditionType":3},
            {"distance":100,"roadConditionType":4},
            {"distance":400,"roadConditionType":1}
        ]"""
        val m = BaiduTrafficParsers.parseRoadConditions(mixed, 456L).snapshot!!
        assertEquals(RoadCongestion.SEVERE, m.congestion)
        assertEquals(400, m.congestedMeters)
        assertEquals(200, m.slowMeters)
        assertEquals(1000, m.totalMeters)

        assertEquals(
            BaiduTrafficParsers.ParseStatus.EMPTY,
            BaiduTrafficParsers.parseRoadConditions("[]", 1L).status
        )
        assertEquals(
            BaiduTrafficParsers.ParseStatus.INVALID,
            BaiduTrafficParsers.parseRoadConditions("oops", 1L).status
        )
    }

    @Test
    fun parseAppRoadCondition_skipsProgressAndReadsList() {
        val progress = """{"index":0,"progress":0.3295}"""
        assertEquals(
            BaiduTrafficParsers.ParseStatus.INVALID,
            BaiduTrafficParsers.parseAppRoadCondition(progress, 1L).status
        )
        val list = """{"index":1,"roadConditionList":[
            {"addDist":0,"distance":1200,"roadConditionType":2,"travelTime":100}
        ]}"""
        val p = BaiduTrafficParsers.parseAppRoadCondition(list, 77L)
        assertEquals(BaiduTrafficParsers.ParseStatus.DATA, p.status)
        assertEquals(RoadCongestion.SLOW, p.snapshot!!.congestion)
        assertEquals(1200, p.snapshot!!.slowMeters)
        assertEquals(77L, p.snapshot!!.updatedAt)
    }

    @Test
    fun parseRemainInfo_andTextHelpers() {
        val info = BaiduTrafficParsers.parseRemainInfo(
            """{"auxLabelInfo":["",""],"remainDistance":3496,"remainTime":838}"""
        )
        assertEquals(BaiduTrafficParsers.ParseStatus.DATA, info.status)
        assertEquals(3496, info.distanceM)
        assertEquals(838, info.remainSec)

        assertEquals(
            BaiduTrafficParsers.ParseStatus.EMPTY,
            BaiduTrafficParsers.parseRemainInfo("""{"remainDistance":0,"remainTime":0}""").status
        )

        assertEquals(5, BaiduTrafficParsers.parseRemainLightsText("离目的地剩余5个红绿灯"))
        assertEquals(0, BaiduTrafficParsers.parseRemainLightsText("离目的地剩余0个红绿灯"))
        assertNull(BaiduTrafficParsers.parseRemainLightsText("暂无红绿灯信息，请稍候再试"))

        assertEquals(RoadCongestion.SEVERE, BaiduTrafficParsers.parseRoadConditionText("前方道路严重拥堵"))
        assertEquals(RoadCongestion.CONGESTED, BaiduTrafficParsers.parseRoadConditionText("前方道路拥堵"))
        assertEquals(RoadCongestion.SLOW, BaiduTrafficParsers.parseRoadConditionText("前方道路缓行"))
        assertEquals(RoadCongestion.CLEAR, BaiduTrafficParsers.parseRoadConditionText("前方道路行驶畅通。"))
        assertNull(BaiduTrafficParsers.parseRoadConditionText("未知"))
    }

    @Test
    fun trafficRepo_clearDataKeepsAccessButSourceChangeResetsIt() {
        TrafficRepo.resetForTest()
        TrafficRepo.setDefaultSource("baidu_auto", "百度地图汽车版")
        TrafficRepo.setAccess(TrafficAccess.READY, "")
        TrafficRepo.updateLight(TrafficLightSnapshot(TrafficLightColor.RED, 9, updatedAt = 100L))
        TrafficRepo.clearData()
        assertEquals(TrafficAccess.READY, TrafficRepo.state.value.access)
        assertFalse(TrafficRepo.state.value.hasVisualData(100L))

        TrafficRepo.setAccess(TrafficAccess.UNAVAILABLE, "缺少 Root 授权")
        assertEquals("缺少 Root 授权", TrafficRepo.state.value.accessMessage)
        TrafficRepo.setDefaultSource("amap_auto", "高德车机版")
        assertEquals(TrafficAccess.IDLE, TrafficRepo.state.value.access)
        assertEquals("", TrafficRepo.state.value.accessMessage)
        assertTrue(TrafficRepo.state.value.light.color == TrafficLightColor.NONE)
        TrafficRepo.resetForTest()
    }
}