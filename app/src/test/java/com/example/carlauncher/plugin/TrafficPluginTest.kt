package com.example.carlauncher.plugin

import com.example.carlauncher.nav.NavState
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.nav.RoadCongestion
import com.example.carlauncher.nav.RoadTrafficSnapshot
import com.example.carlauncher.nav.TrafficAccess
import com.example.carlauncher.nav.TrafficLightColor
import com.example.carlauncher.nav.TrafficLightSnapshot
import com.example.carlauncher.nav.TrafficRepo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TrafficPluginTest {

    @Before
    fun setUp() {
        TrafficRepo.resetForTest()
        NavStateRepo.clear()
    }

    @After
    fun tearDown() {
        TrafficRepo.resetForTest()
        NavStateRepo.clear()
    }

    @Test
    fun buildCard_amapActiveNavigation_combinesLightRoadAndPinned() {
        val now = 1_800_000_000_000L
        TrafficRepo.setDefaultSource("amap_auto", "高德车机版")
        TrafficRepo.updateLight(
            TrafficLightSnapshot(
                color = TrafficLightColor.RED,
                seconds = 28,
                direction = 0,
                waitRound = 2,
                updatedAt = now - 2_000L
            )
        )
        TrafficRepo.updateRoad(
            RoadTrafficSnapshot(
                congestion = RoadCongestion.CONGESTED,
                congestedMeters = 500,
                totalMeters = 1_700,
                updatedAt = now - 1_000L
            )
        )
        TrafficRepo.updateRemainLights(3, now - 1_000L)
        NavStateRepo.state.value = NavState(
            active = true,
            minutes = 7,
            distanceKm = "3.2",
            distanceMeters = 3_200,
            turnRoad = "泽州路",
            road = "建设路 → 泽州路",
            destination = "测试目的地"
        )

        val card = TrafficPlugin.buildCard(now)
        assertEquals("红灯 26秒", card.getString("value"))
        assertEquals("高德", card.getString("badge"))
        assertEquals("#EF4444", card.getString("color"))
        val subtitle = card.getString("subtitle")
        assertTrue(subtitle.contains("沿途拥堵 500m"))
        assertTrue(subtitle.contains("3.2 公里 · 剩余 7 分钟"))
        assertTrue(subtitle.contains("建设路 → 泽州路"))
        assertTrue(subtitle.contains("前方3个红绿灯"))
        assertTrue(subtitle.contains("等待第2轮"))
        val pinned = card.getJSONObject("pinned")
        assertEquals("红灯", pinned.getString("title"))
        assertEquals("26秒", pinned.getString("value"))
    }

    @Test
    fun buildCard_roadOnly_showsCongestionWithoutLight() {
        val now = 1_800_000_000_000L
        TrafficRepo.setDefaultSource("amap_auto", "高德车机版")
        TrafficRepo.updateRoad(
            RoadTrafficSnapshot(
                congestion = RoadCongestion.SEVERE,
                congestedMeters = 1_200,
                totalMeters = 2_000,
                updatedAt = now
            )
        )

        val card = TrafficPlugin.buildCard(now)
        assertEquals("沿途严重拥堵", card.getString("value"))
        assertEquals("沿途严重拥堵 1.2km", card.getString("subtitle"))
        val pinned = card.getJSONObject("pinned")
        assertEquals("路况", pinned.getString("title"))
        assertEquals("严重拥堵", pinned.getString("value"))
    }

    @Test
    fun buildCard_baiduDefault_waitsForNavigationAndDoesNotLeakAmapData() {
        val now = 1_800_000_000_000L
        // 先写入高德数据，再切到百度：来源切换必须清空旧来源的实时数据
        TrafficRepo.setDefaultSource("amap_auto", "高德车机版")
        TrafficRepo.updateLight(
            TrafficLightSnapshot(TrafficLightColor.RED, 28, updatedAt = now)
        )
        TrafficRepo.setDefaultSource("baidu_auto", "百度地图汽车版")

        val card = TrafficPlugin.buildCard(now)
        assertEquals("", card.getString("value"))
        assertEquals("等待导航数据", card.getString("subtitle"))
        assertFalse(card.has("pinned"))
    }

    @Test
    fun buildCard_baiduWaitingNav_showsWaitingSubtitle() {
        val now = 1_800_000_000_000L
        TrafficRepo.setDefaultSource("baidu_auto", "百度地图汽车版")
        TrafficRepo.setAccess(TrafficAccess.WAITING_NAV, "")

        val card = TrafficPlugin.buildCard(now)
        assertEquals("", card.getString("value"))
        assertEquals("等待百度导航", card.getString("subtitle"))
        assertFalse(card.has("pinned"))
    }

    @Test
    fun buildCard_baiduMissingRoot_showsUnableToGetWithoutFakePinned() {
        val now = 1_800_000_000_000L
        TrafficRepo.setDefaultSource("baidu_auto", "百度地图汽车版")
        TrafficRepo.setAccess(TrafficAccess.UNAVAILABLE, "缺少 Root 授权")

        val card = TrafficPlugin.buildCard(now)
        assertEquals("无法获取", card.getString("value"))
        assertEquals("缺少 Root 授权", card.getString("subtitle"))
        assertEquals("", card.getString("badge"))
        assertEquals("#64748B", card.getString("color"))
        assertFalse(card.has("pinned"))
    }

    @Test
    fun buildCard_baiduNavigation_showsLightRoadAndBaiduBadge() {
        val now = 1_800_000_000_000L
        TrafficRepo.setDefaultSource("baidu_auto", "百度地图汽车版")
        TrafficRepo.setAccess(TrafficAccess.READY, "")
        TrafficRepo.updateLight(
            TrafficLightSnapshot(
                color = TrafficLightColor.RED,
                seconds = 30,
                direction = 0,
                rawStatus = 1,
                updatedAt = now - 1_000L
            )
        )
        TrafficRepo.updateRoad(
            RoadTrafficSnapshot(
                congestion = RoadCongestion.SLOW,
                slowMeters = 300,
                totalMeters = 1_200,
                updatedAt = now
            )
        )
        TrafficRepo.updateRemainLights(5, now)
        NavStateRepo.state.value = NavState(
            active = true,
            minutes = 7,
            distanceKm = "3.5",
            distanceMeters = 3_500
        )

        val card = TrafficPlugin.buildCard(now)
        assertEquals("红灯 29秒", card.getString("value"))
        assertEquals("百度", card.getString("badge"))
        val subtitle = card.getString("subtitle")
        assertTrue(subtitle.contains("沿途缓行 300m"))
        assertTrue(subtitle.contains("3.5 公里 · 剩余 7 分钟"))
        assertTrue(subtitle.contains("前方5个红绿灯"))
        val pinned = card.getJSONObject("pinned")
        assertEquals("红灯", pinned.getString("title"))
        assertEquals("29秒", pinned.getString("value"))
    }
}