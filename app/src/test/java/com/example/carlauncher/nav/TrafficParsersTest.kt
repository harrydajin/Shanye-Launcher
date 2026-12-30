package com.example.carlauncher.nav

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TrafficParsersTest {

    @Before
    fun setUp() {
        TrafficRepo.resetForTest()
    }

    @After
    fun tearDown() {
        TrafficRepo.resetForTest()
    }

    @Test
    fun resolveLight_usesStatusAndCountdownFields() {
        val red = TrafficParsers.resolveLight(1, 28, 0)
        assertEquals(TrafficLightColor.RED, red.color)
        assertEquals(28, red.seconds)
        assertFalse(red.inferred)

        val green = TrafficParsers.resolveLight(2, 0, 15)
        assertEquals(TrafficLightColor.GREEN, green.color)
        assertEquals(15, green.seconds)

        val yellow = TrafficParsers.resolveLight(3, 0, 3)
        assertEquals(TrafficLightColor.YELLOW, yellow.color)
        assertEquals(3, yellow.seconds)

        // INIT 且没有任何倒计时 -> 无灯态
        val none = TrafficParsers.resolveLight(0, 0, 0)
        assertEquals(TrafficLightColor.NONE, none.color)
        assertEquals(-1, none.seconds)

        // 状态为 INIT 但有唯一非零倒计时字段：按倒计时反推灯色
        val initRed = TrafficParsers.resolveLight(0, 22, 0)
        assertEquals(TrafficLightColor.RED, initRed.color)
        assertEquals(22, initRed.seconds)
        assertTrue(initRed.inferred)
        val initGreen = TrafficParsers.resolveLight(0, 0, 9)
        assertEquals(TrafficLightColor.GREEN, initGreen.color)
        assertEquals(9, initGreen.seconds)
        assertTrue(initGreen.inferred)
    }

    @Test
    fun resolveLight_correctsStatusCountdownConflict() {
        // 版本枚举顺序若与假设不同，以有值的倒计时字段纠正，避免红灯配绿倒计时
        val wrongRed = TrafficParsers.resolveLight(1, 0, 12)
        assertEquals(TrafficLightColor.GREEN, wrongRed.color)
        assertEquals(12, wrongRed.seconds)
        assertTrue(wrongRed.inferred)

        val wrongGreen = TrafficParsers.resolveLight(2, 15, 0)
        assertEquals(TrafficLightColor.RED, wrongGreen.color)
        assertEquals(15, wrongGreen.seconds)
        assertTrue(wrongGreen.inferred)
    }

    @Test
    fun parseTmc_primaryStructure() {
        val raw = """{"tmc_segment_enabled":true,"total_distance":2000,"residual_distance":1200,
            "finish_distance":800,"tmc_segment_size":3,"tmc_info":[
            {"tmc_segment_number":1,"tmc_status":1,"tmc_segment_distance":800,"tmc_traveltime":50,"tmc_segment_percent":40},
            {"tmc_segment_number":2,"tmc_status":2,"tmc_segment_distance":400,"tmc_traveltime":60,"tmc_segment_percent":20},
            {"tmc_segment_number":3,"tmc_status":3,"tmc_segment_distance":500,"tmc_traveltime":90,"tmc_segment_percent":25}
        ]}"""
        val snap = TrafficParsers.parseTmc(raw, 123L)
        assertEquals(123L, snap.updatedAt)
        assertTrue(snap.active)
        assertEquals(RoadCongestion.CONGESTED, snap.congestion)
        assertEquals(500, snap.congestedMeters)
        assertEquals(400, snap.slowMeters)
        assertEquals(3, snap.segments.size)
        assertEquals(RoadTrafficSegment(RoadCongestion.CLEAR, 800), snap.segments[0])
        assertEquals(RoadTrafficSegment(RoadCongestion.SLOW, 400), snap.segments[1])
        assertEquals(RoadTrafficSegment(RoadCongestion.CONGESTED, 500), snap.segments[2])
        assertEquals(1700, snap.totalMeters)
    }

    @Test
    fun parseTmc_legacyNestedStructureAndStringStatus() {
        val raw = """{"tmcInfoList":[{"totalDistance":1000,"tmcInfoList":[
            {"number":1,"status":"4","distance":300},
            {"number":2,"status":"2","distance":200}
        ]}]}"""
        val snap = TrafficParsers.parseTmc(raw, 456L)
        assertEquals(RoadCongestion.SEVERE, snap.congestion)
        assertEquals(300, snap.congestedMeters)
        assertEquals(200, snap.slowMeters)
        assertEquals(500, snap.totalMeters)
        assertEquals(2, snap.segments.size)
        assertEquals(RoadTrafficSegment(RoadCongestion.SEVERE, 300), snap.segments[0])
        assertEquals(RoadTrafficSegment(RoadCongestion.SLOW, 200), snap.segments[1])
    }

    @Test
    fun parseTmc_percentFallbackAndDisabledState() {
        val pct = """{"tmc_segment_enabled":"1","total_distance":1000,"tmc_segment_size":1,
            "tmc_info":[{"tmc_status":"4","tmc_segment_percent":30}]}"""
        val snap = TrafficParsers.parseTmc(pct, 100L)
        assertEquals(RoadCongestion.SEVERE, snap.congestion)
        assertEquals(300, snap.congestedMeters)
        assertEquals(300, snap.totalMeters)

        val disabled = """{"tmc_segment_enabled":0,"total_distance":1000,"tmc_info":[{"tmc_status":3,"tmc_segment_distance":500}]}"""
        val off = TrafficParsers.parseTmc(disabled, 100L)
        assertFalse(off.active)
        assertEquals(RoadCongestion.UNKNOWN, off.congestion)

        val empty = TrafficParsers.parseTmc("not-json", 100L)
        assertFalse(empty.active)
        assertFalse(TrafficParsers.parseTmc("", 100L).active)
    }

    @Test
    fun trafficState_prunesExpiredFieldsAndKeepsSource() {
        val base = 1_000_000L
        TrafficRepo.setDefaultSource("amap_auto", "高德车机版")
        TrafficRepo.updateLight(TrafficLightSnapshot(TrafficLightColor.RED, 10, updatedAt = base))
        TrafficRepo.updateRoad(
            RoadTrafficSnapshot(RoadCongestion.SLOW, congestedMeters = -1, slowMeters = 300, totalMeters = 900, updatedAt = base)
        )
        TrafficRepo.updateRemainLights(2, base)

        val fresh = TrafficRepo.pruned(base + 4_000L)
        assertEquals(TrafficLightColor.RED, fresh.light.color)
        assertEquals(RoadCongestion.SLOW, fresh.road.congestion)
        assertEquals(2, fresh.remainLights)
        assertEquals(6, fresh.light.secondsAt(base + 4_000L))
        assertTrue(fresh.hasVisualData(base + 4_000L))

        // 灯 10 秒、信号灯数 8 秒、TMC 12 秒依次过期，但默认来源标识保留
        val lightStill = TrafficRepo.pruned(base + 9_001L)
        assertTrue(lightStill.light.active)
        assertEquals(-1, lightStill.remainLights)

        val lightGone = TrafficRepo.pruned(base + 10_001L)
        assertFalse(lightGone.light.active)
        assertEquals(-1, lightGone.remainLights)
        assertTrue(lightGone.road.active)

        val roadGone = TrafficRepo.pruned(base + 12_001L)
        assertFalse(roadGone.road.active)
        assertFalse(roadGone.hasVisualData(base + 12_001L))
        assertEquals("amap_auto", roadGone.sourceId)
        assertEquals("高德车机版", roadGone.sourceLabel)
    }

    @Test
    fun trafficRepo_switchingDefaultSourceClearsOldData() {
        TrafficRepo.setDefaultSource("amap_auto", "高德车机版")
        TrafficRepo.updateLight(TrafficLightSnapshot(TrafficLightColor.GREEN, 12, updatedAt = 500L))
        TrafficRepo.updateRemainLights(1, 500L)
        assertTrue(TrafficRepo.state.value.hasVisualData(600L))

        TrafficRepo.setDefaultSource("baidu_auto", "百度地图汽车版")
        val now = TrafficRepo.state.value
        assertEquals("baidu_auto", now.sourceId)
        assertEquals("百度地图汽车版", now.sourceLabel)
        assertEquals(TrafficLightColor.NONE, now.light.color)
        assertEquals(-1, now.remainLights)
        assertFalse(now.hasVisualData(600L))
    }

    @Test
    fun tmc_noKnownStatusStaysUnknown() {
        val raw = """{"tmc_segment_enabled":true,"total_distance":500,"tmc_info":[
            {"tmc_status":99,"tmc_segment_distance":200}
        ]}"""
        val snap = TrafficParsers.parseTmc(raw, 10L)
        assertFalse(snap.active)
        assertEquals(RoadCongestion.UNKNOWN, snap.congestion)
    }

    @Test
    fun parseTmc_enforcesSizeItemCountAndValueRanges() {
        // 超长 JSON 直接丢弃，不进入 org.json 解析
        val huge = "x".repeat(TrafficParsers.MAX_TMC_JSON_CHARS + 1)
        assertFalse(TrafficParsers.parseTmc(huge, 10L).active)

        // 分段数超过上限只取前 MAX_TMC_ITEMS 条，且异常巨大/负距离/百分比被夹到合理范围
        val arr = StringBuilder("[")
        val count = TrafficParsers.MAX_TMC_ITEMS + 20
        for (i in 0 until count) {
            if (i > 0) arr.append(',')
            arr.append("""{"tmc_status":3,"tmc_segment_distance":999999999999}""")
        }
        arr.append(']')
        val snap = TrafficParsers.parseTmc(arr.toString(), 20L)
        assertTrue(snap.active)
        assertEquals(RoadCongestion.CONGESTED, snap.congestion)
        assertsRange(snap.totalMeters)
        assertsRange(snap.congestedMeters)

        val pct = """{"tmc_segment_enabled":true,"total_distance":-5,"tmc_info":[
            {"tmc_status":"2","tmc_segment_percent":9999}
        ]}"""
        val pctSnap = TrafficParsers.parseTmc(pct, 30L)
        assertTrue(pctSnap.active)
        // 非法的负总距离不参与百分比换算，避免算出负数或异常大值
        assertTrue(pctSnap.totalMeters == -1 || pctSnap.totalMeters in 0..5_000_000)
    }

    private fun assertsRange(v: Int) {
        assertTrue("distance out of range: $v", v == -1 || v in 0..5_000_000)
    }
}