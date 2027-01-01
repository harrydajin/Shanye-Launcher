package com.shanoye.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandLogicTest {
    @Test fun tripOnlySuppressesVisibleLyricsUntilManualEditOrExit() {
        val trip = IslandNav(active = true, quietLyricsSince = 200L)
        assertFalse(trip.showLyrics(true, 100L))
        assertTrue(trip.showLyrics(true, 250L))
        assertFalse(trip.showLyrics(false, 250L))
        assertTrue(trip.copy(active = false).showLyrics(true, 0L))
        assertFalse(trip.copy(active = false).showLyrics(false, 0L))
        assertTrue(IslandNav(active = true).showLyrics(true, 0L))
        assertFalse(trip.copy(quietLyricsSince = 300L).showLyrics(true, 250L))
    }

    @Test
    fun glassOpacity_collapsedKeepsOriginalAndExpandedHonorsSetting() {
        // 收起态保持原始渐变浓度，不因展开背景设置改变胶囊观感
        assertEquals(1f, IslandGlassOpacity.layerAlpha(0f, 0.70f), 0.0001f)
        assertEquals(1f, IslandGlassOpacity.layerAlpha(0f, 1f), 0.0001f)
        // 完全展开后按用户设置缩放
        assertEquals(0.70f, IslandGlassOpacity.layerAlpha(1f, 0.70f), 0.0001f)
        assertEquals(Prefs.DEFAULT_EXPANDED_BG_OPACITY, IslandGlassOpacity.layerAlpha(1f, 0.90f), 0.0001f)
        assertEquals(0.90f, IslandGlassOpacity.layerAlpha(1f, 0.90f), 0.0001f)
        assertEquals(1f, IslandGlassOpacity.layerAlpha(1f, 1f), 0.0001f)
        // 展开过渡按进度线性插值，收尾无跳变
        assertEquals(0.95f, IslandGlassOpacity.layerAlpha(0.5f, 0.90f), 0.0001f)
        // 越界值按安全范围收敛
        assertEquals(0.50f, IslandGlassOpacity.layerAlpha(1f, 0.10f), 0.0001f)
        assertEquals(1f, IslandGlassOpacity.layerAlpha(1f, 1.50f), 0.0001f)
    }

    @Test
    fun edgeGeometry_visualReferenceAndHotZone() {
        assertEquals(108f, IslandGeometry.EDGE_VISUAL_W_DP, 0f)
        assertEquals(6f, IslandGeometry.EDGE_VISUAL_H_DP, 0f)
        assertEquals(128f, IslandGeometry.EDGE_HOT_W_DP, 0f)
        assertEquals(16f, IslandGeometry.EDGE_HOT_PAD_DP, 0f)
        assertEquals(30f, IslandGeometry.EDGE_HOT_H_DP, 0f)
    }

    @Test
    fun extrapolate_playingAdvancesAndClampsAtDuration() {
        assertEquals(4240L, MediaClock.extrapolate(1000L, 10_000L, true, 500L, 3740L))
        // 已到结尾时不再越过总长
        assertEquals(10_000L, MediaClock.extrapolate(9_800L, 10_000L, true, 0L, 5000L))
        // 收到时钟比当前位置还晚时不会倒扣
        assertEquals(1000L, MediaClock.extrapolate(1000L, 10_000L, true, 5000L, 4000L))
    }

    @Test
    fun extrapolate_pausedStaysAtSnapshot() {
        assertEquals(1234L, MediaClock.extrapolate(1234L, 10_000L, false, 0L, 99_000L))
    }

    @Test
    fun extrapolate_unknownDurationAdvancesWithoutFakeClamp() {
        assertEquals(12_500L, MediaClock.extrapolate(0L, 0L, true, 100L, 12_600L))
    }

    @Test
    fun fraction_handlesUnknownAndOutOfRange() {
        assertEquals(0f, MediaClock.fraction(5000L, 0L), 0f)
        assertEquals(0.5f, MediaClock.fraction(5000L, 10_000L), 0.0001f)
        assertEquals(1f, MediaClock.fraction(20_000L, 10_000L), 0f)
        assertEquals(0f, MediaClock.fraction(-20L, 10_000L), 0f)
    }

    @Test
    fun formatDuration_formatsMinutesAndSeconds() {
        assertEquals("0:00", MediaClock.formatDuration(0L))
        assertEquals("0:05", MediaClock.formatDuration(5_400L))
        assertEquals("1:05", MediaClock.formatDuration(65_000L))
        assertEquals("10:00", MediaClock.formatDuration(600_000L))
    }

    @Test
    fun activeLyricIndex_handlesEmptyPreludeAndBoundary() {
        val lines = listOf(
            IslandLyricLine(1000L, "第一句"),
            IslandLyricLine(5000L, "第二句"),
            IslandLyricLine(9000L, "第三句")
        )
        assertEquals(-1, MediaClock.activeLyricIndex(emptyList(), 1000L))
        assertEquals(-1, MediaClock.activeLyricIndex(lines, 999L))
        assertEquals(0, MediaClock.activeLyricIndex(lines, 1000L))
        assertEquals(0, MediaClock.activeLyricIndex(lines, 4999L))
        assertEquals(1, MediaClock.activeLyricIndex(lines, 5000L))
        assertEquals(2, MediaClock.activeLyricIndex(lines, 50_000L))
    }

    @Test
    fun media_localPositionAndLyricUseMonotonicClock() {
        val lines = listOf(
            IslandLyricLine(0L, "A"),
            IslandLyricLine(3000L, "B")
        )
        val media = IslandMedia(
            available = true,
            title = "歌",
            isPlaying = true,
            positionMs = 1000L,
            durationMs = 10_000L,
            lyricWindow = lines,
            lyricCurrent = 0,
            receivedAtElapsedMs = 1000L
        )
        val shown = media.withLocalPosition(3000L)
        assertEquals(3000L, shown.positionMs)
        assertEquals(0.3f, shown.progress, 0.0001f)
        assertEquals(1, media.lyricIndexAt(3000L))
        // 暂停时位置不变，歌词也不前进
        val paused = media.copy(isPlaying = false, positionMs = 1000L)
        assertEquals(1000L, paused.withLocalPosition(9000L).positionMs)
        assertEquals(0, paused.lyricIndexAt(9000L))
    }

    @Test
    fun media_unknownDurationUsesPlaceholderTotal() {
        val unknown = IslandMedia(available = true, title = "电台", positionMs = 61_000L, durationMs = 0L, receivedAtElapsedMs = 0L)
        assertFalse(unknown.durationKnown)
        assertEquals("--:--", unknown.totalText())
        assertEquals("1:01", unknown.elapsedText())
        val known = unknown.copy(durationMs = 125_000L)
        assertTrue(known.durationKnown)
        assertEquals("2:05", known.totalText())
    }

    @Test
    fun navCollapseMode_bothKeepsMiniMedia() {
        val nav = IslandNav(active = true, turnRoad = "人民路", turnDistanceM = 300, road = "建设街", remaining = "5 公里")
        val media = IslandMedia(available = true, title = "晴天", isPlaying = true, receivedAtElapsedMs = 0L)
        assertTrue(NavCollapseLogic.navHasContent(nav))
        assertTrue(NavCollapseLogic.showMiniMedia(Prefs.NAV_COLLAPSED_BOTH, nav, media))
        assertFalse(NavCollapseLogic.showMiniMedia(Prefs.NAV_COLLAPSED_NAV, nav, media))
        assertFalse(NavCollapseLogic.showMiniMedia(Prefs.NAV_COLLAPSED_TURN, nav, media))
        // 无媒体时任何模式都不显示迷你播放条
        assertFalse(NavCollapseLogic.showMiniMedia(Prefs.NAV_COLLAPSED_BOTH, nav, IslandMedia(receivedAtElapsedMs = 0L)))
        // 导航未激活时不显示
        assertFalse(NavCollapseLogic.showMiniMedia(Prefs.NAV_COLLAPSED_BOTH, nav.copy(active = false), media))
    }

    @Test
    fun navMid_onlyWhenAmapBackgroundAndDataActive() {
        val now = 1_000_000L
        val nav = IslandNav(
            active = true, turnRoad = "人民路", turnDistanceM = 300,
            road = "建设街 → 人民路", remaining = "5 公里", destination = "市政府"
        )
        // 没有高德后台标记时，即使正在导航也不进入中间态
        assertFalse(NavMidLogic.eligible(nav, now))
        val bgNav = nav.copy(amapBg = true)
        assertTrue(NavMidLogic.eligible(bgNav, now))
        // 导航应用全屏（桌面不可见）时资格失效，不出现中间态
        assertFalse(NavMidLogic.eligible(bgNav, now, fullscreen = true))
        assertEquals("导航中", NavMidLogic.modeLabel(bgNav, now))
        assertEquals("转入 人民路", NavMidLogic.primaryText(bgNav, now))
        assertEquals("5 公里 · 前往 市政府", NavMidLogic.secondaryText(bgNav, now))
        assertEquals("300 米", NavMidLogic.distanceText(bgNav))
        assertEquals("当前 建设街", NavMidLogic.currentRoadText(bgNav))
        // 无路况/灯数补充信息时底栏为空，不重复当前道路，也不出现“点击展开”废话
        assertEquals("", NavMidLogic.trafficLine(bgNav, now))
    }

    @Test
    fun navMid_dedupeInfoAndLanesModel() {
        val now = 1_000_000L
        val nav = IslandNav(
            active = true, amapBg = true, turnIcon = 2, turnRoad = "泽州路", turnDistanceM = 300,
            road = "迎宾街 → 泽州路", destination = "晋城市人民政府",
            remaining = "13 公里 · 剩余 26 分钟",
            trafficColor = "red", trafficSeconds = 18, trafficUpdatedAt = now,
            trafficSource = "amap_auto", remainTrafficLights = 7, trafficWaitRound = 1,
            lanes = listOf(
                IslandLane(1, 1, true), IslandLane(2, 0, false), IslandLane(3, 4, false)
            )
        )
        assertEquals("左转进入 泽州路", NavMidLogic.primaryText(nav, now))
        assertEquals("13 公里 · 剩余 26 分钟 · 前往 晋城市人民政府", NavMidLogic.secondaryText(nav, now))
        assertEquals("当前 迎宾街", NavMidLogic.currentRoadText(nav))
        val line = NavMidLogic.trafficLine(nav, now)
        assertEquals("前方 7 个红绿灯", line)
        assertFalse(line.contains("红灯"))
        assertFalse(line.contains("当前"))
        assertFalse(line.contains("点击展开"))
        // 车道组合编码映射
        assertEquals(listOf(TurnDir.STRAIGHT, TurnDir.LEFT), laneDirs(2))
        assertEquals(listOf(TurnDir.STRAIGHT, TurnDir.LEFT, TurnDir.RIGHT), laneDirs(7))
        assertEquals(emptyList<TurnDir>(), laneDirs(21))
        assertEquals(emptyList<TurnDir>(), laneDirs(23))
    }

    @Test
    fun navMid_cruiseUsesAmapTrafficAndLights() {
        val now = 1_000_000L
        val cruise = IslandNav(
            trafficColor = "red", trafficSeconds = 25, trafficUpdatedAt = now,
            trafficSource = "amap_auto", remainTrafficLights = 4, amapBg = true
        )
        assertTrue(NavMidLogic.eligible(cruise, now))
        assertEquals("巡航中", NavMidLogic.modeLabel(cruise, now))
        // 巡航态主文案不重复红绿灯倒计时（倒计时只在右侧药丸里展示）
        assertEquals("前方 4 个红绿灯", NavMidLogic.primaryText(cruise, now))
        assertEquals("", NavMidLogic.secondaryText(cruise, now))
        assertEquals("", NavMidLogic.trafficLine(cruise, now))
        assertEquals(25, NavMidLogic.lightSeconds(cruise, now))
        // 宿主只下发原始秒数和 updatedAt，倒计时只由灵动岛本地扣减一次
        assertEquals(21, NavMidLogic.lightSeconds(cruise, now + 4_000L))
        assertEquals(15, NavMidLogic.lightSeconds(cruise, now + 10_000L))
        assertEquals(0, NavMidLogic.lightSeconds(cruise.copy(trafficSeconds = 2), now + 2_000L))
        assertNull(NavMidLogic.lightSeconds(cruise.copy(trafficSeconds = 2), now + 4_000L))
        assertNull(NavMidLogic.lightSeconds(cruise, now + 10_001L))
        // 数据过期后（宿主下发 remainTrafficLights=-1）不再符合中间态条件
        assertFalse(NavMidLogic.eligible(cruise.copy(remainTrafficLights = -1), now + 60_000L))
    }

    @Test
    fun navMid_turnArrowMappingAndDirectionText() {
        val now = 1_000_000L
        val base = IslandNav(active = true, amapBg = true, turnRoad = "泽州路", turnDistanceM = 300)
        val left = base.copy(turnIcon = 2)
        assertEquals("左转", turnActionLabel(2))
        assertEquals("左转进入 泽州路", NavMidLogic.primaryText(left, now))
        assertEquals("右转进入 泽州路", NavMidLogic.primaryText(base.copy(turnIcon = 3), now))
        assertEquals("直行进入 泽州路", NavMidLogic.primaryText(base.copy(turnIcon = 1), now))
        assertEquals("向左前方进入 泽州路", NavMidLogic.primaryText(base.copy(turnIcon = 4), now))
        assertEquals("掉头", NavMidLogic.primaryText(base.copy(turnIcon = 8), now))
        assertEquals("到达 泽州路", NavMidLogic.primaryText(base.copy(turnIcon = 9), now))
        assertEquals("进入环岛 · 驶向 泽州路", NavMidLogic.primaryText(base.copy(turnIcon = 10), now))
        // 未识别编码不猜方向，退回通用“转入”文案与通用箭头
        assertEquals("转入 泽州路", NavMidLogic.primaryText(base.copy(turnIcon = 99), now))
        org.junit.Assert.assertNotNull(turnIconOf(3))
        org.junit.Assert.assertNotNull(turnIconOf(10))
        org.junit.Assert.assertNull(turnIconOf(99))
    }

    @Test
    fun navMid_launcherSettingsKeepGuidanceButBlockAutoExpansion() {
        val nav = """{"active":true,"turnRoad":"泽州路","amapBg":true}"""
        fun state(settingsOpen: Boolean? = null): IslandState {
            val page = settingsOpen?.let { """, "launcherSettings":$it""" }.orEmpty()
            return IslandJson.parseState("""{"nav":$nav$page}""", elapsedNow = 0L)!!
        }
        fun eligible(s: IslandState) =
            NavMidLogic.eligible(s.nav, 1000L, s.fullscreen, s.launcherSettings)

        assertTrue(eligible(state())) // 旧桌面没有 launcherSettings 字段
        val settings = state(settingsOpen = true)
        assertFalse(settings.fullscreen)
        assertTrue(settings.nav.active && settings.nav.amapBg)
        assertEquals("泽州路", settings.nav.turnRoad)
        assertFalse(eligible(settings))
        assertFalse(eligible(settings.copy(nav = IslandNav(amapBg = true, cruising = true))))
        assertFalse(eligible(settings.copy(nav = IslandNav(amapBg = true, remainTrafficLights = 3))))
        assertTrue(eligible(state(settingsOpen = false)))
    }

    @Test
    fun navMid_parseAmapBgAndSizesStayBetweenCollapsedAndExpanded() {
        val state = IslandJson.parseState(
            """{"nav":{"active":true,"turnIcon":3,"turnRoad":"泽州路","amapBg":true,
               "lanes":[{"number":1,"icon":1,"advised":false},{"number":2,"icon":0,"advised":true}]}}""",
            elapsedNow = 0L
        )
        assertTrue(state!!.nav.amapBg)
        assertEquals(3, state.nav.turnIcon)
        assertEquals(2, state.nav.lanes.size)
        assertEquals(1, state.nav.lanes[0].icon)
        assertFalse(state.nav.lanes[0].advised)
        assertTrue(state.nav.lanes[1].advised)
        val w = PanelLayout.navMidWidthDp(1280f)
        val h = PanelLayout.navMidHeightDp(720f)
        assertTrue(w > 300f && w < PanelLayout.expandedWidthDp(1280f))
        assertTrue(h > 42f && h < PanelLayout.baseExpandedHeightDp(720f))
        // 小屏也收敛在可用范围内
        assertTrue(PanelLayout.navMidWidthDp(400f) <= 360f)
        assertTrue(PanelLayout.navMidHeightDp(200f) <= 132f)
        // 详细模式给底部详情条留出额外高度，仍低于完整展开面板；小屏按可用高度收敛
        assertEquals(200f, PanelLayout.navMidHeightDp(720f, detailed = false), 0.01f)
        assertEquals(246f, PanelLayout.navMidHeightDp(720f, detailed = true), 0.01f)
        assertTrue(PanelLayout.navMidHeightDp(720f, detailed = true) < PanelLayout.baseExpandedHeightDp(720f))
        assertTrue(PanelLayout.navMidHeightDp(200f, detailed = true) <= 176f)
    }

    @Test
    fun roadOnlyRefreshDoesNotRenewSpeedLimitOrCamera() {
        val state = IslandJson.parseState(
            """{"car":{"connected":true,"speedKph":0,"speedUntilMs":8000,"validUntilMs":18000},
              "nav":{"cruising":true,"road":"迎宾街","curSpeed":55,"measurementAt":10000,
              "cameraDist":104,"limitedSpeed":50}}""", elapsedNow = 7000L)!!
        val nav = state.nav
        assertEquals(0f, state.car.freshSpeed(7999))
        assertNull(NavMidLogic.detailInfo(nav, 11900, state.car.freshSpeed(7999)).speedKph)
        assertEquals(55, NavMidLogic.detailInfo(nav, 12000, state.car.freshSpeed(8000)).speedKph)
        val partial = NavMidLogic.detailInfo(nav.copy(road = "新路名"), 13000)
        assertNull(partial.speedKph)
        assertEquals(50, partial.speedLimitKph)
        assertTrue(partial.cameraText.isNotBlank())
        assertFalse(NavMidLogic.detailInfo(nav, 16000).hasAny)
        assertFalse(NavMidLogic.detailInfo(nav, 9999).hasAny)
        assertEquals(55, NavMidLogic.detailInfo(nav.copy(measurementAt = 0L), 16000).speedKph)
    }

    @Test
    fun narrowGuidanceKeepsTurnAndEitherAllLanesOrNone() {
        assertTrue(PanelLayout.guidanceLaneWidth(332f, 4, 36f, 62f) in 56f..102f)
        assertEquals(0f, PanelLayout.guidanceLaneWidth(332f, 12, 36f, 62f), .01f)
        assertTrue(PanelLayout.guidanceLaneWidth(552f, 12, 52f, 80f) >= 168f)
    }

    @Test
    fun navMidDetail_parsesHudFieldsAndDerivesSpeedCameraTraffic() {
        val raw = """{"car":{"connected":true,"speedKph":72},"nav":{"active":true,"amapBg":true,
            "turnIcon":4,"turnRoad":"泽州路","turnDistanceM":300,"road":"泽州路","remaining":"5 公里",
            "limitedSpeed":60,"curSpeed":65,"cameraDist":200,"cameraSpeed":60,"cameraType":1015,
            "trafficColor":"red","trafficSeconds":30,"trafficUpdatedAt":1700000000000,
            "trafficCongestion":"slow","trafficRoadUpdatedAt":1700000000000,
            "trafficSlowMeters":500,"trafficTotalMeters":1000,
            "trafficSegments":[{"congestion":"clear","distanceM":300},{"congestion":"slow","distanceM":500}]}}"""
        val nav = IslandJson.parseState(raw, elapsedNow = 0L)!!.nav
        assertEquals(60, nav.limitedSpeed)
        assertEquals(65, nav.curSpeed)
        assertEquals(200, nav.cameraDist)
        assertEquals(60, nav.cameraSpeed)
        assertEquals(1015, nav.cameraType)
        assertEquals(2, nav.trafficSegments.size)
        assertEquals("clear", nav.trafficSegments[0].congestion)
        assertEquals(300, nav.trafficSegments[0].distanceM)

        val now = 1_700_000_001_000L
        val detail = NavMidLogic.detailInfo(nav, now, carSpeedKph = 72f)
        assertEquals(72, detail.speedKph)
        assertEquals(60, detail.speedLimitKph)
        assertTrue(detail.overLimit)
        assertEquals("测速 200m · 限 60", detail.cameraText)
        assertEquals("沿途缓行 500m", detail.trafficText)
        assertEquals(2, detail.trafficSegments.size)
        assertTrue(detail.hasAny)
        assertTrue(NavMidLogic.lightVisible(nav, now))
        assertEquals(29, NavMidLogic.lightSeconds(nav, now))
        assertEquals("红灯", NavMidLogic.lightLabel(nav, now))

        // 车况桥缺失时才回退高德；停车时的零速是有效读数。
        val noCar = NavMidLogic.detailInfo(nav.copy(cameraSpeed = 10), now, null)
        assertEquals(65, noCar.speedKph)
        assertTrue(noCar.overLimit)
        assertEquals("测速 200m", noCar.cameraText)
        val zeroCar = NavMidLogic.detailInfo(nav, now, 0f)
        assertNull(zeroCar.speedKph)
        assertFalse(zeroCar.overLimit)

        // 路况过期后不再展示路况条；导航结束后不展示限速/电子眼
        val expired = NavMidLogic.detailInfo(nav, now + 13_000L, 72f)
        assertEquals("", expired.trafficText)
        assertTrue(expired.trafficSegments.isEmpty())
        val cruise = NavMidLogic.detailInfo(nav.copy(active = false), now, 40f)
        assertEquals(40, cruise.speedKph)
        assertNull(cruise.speedLimitKph)
        assertEquals("", cruise.cameraText)
        assertFalse(cruise.overLimit)
        // 三项全缺时 hasAny=false，面板不预留详情条高度
        val empty = NavMidLogic.detailInfo(IslandNav(), now, null)
        assertFalse(empty.hasAny)
    }

    @Test
    fun navCollapseMode_turnOnlyNearIntersection() {
        val near = IslandNav(active = true, turnRoad = "人民路", turnDistanceM = 600)
        val far = near.copy(turnDistanceM = 601)
        val unknown = near.copy(turnDistanceM = -1)
        val noRoad = near.copy(turnRoad = "")
        assertTrue(NavCollapseLogic.nearTurn(near))
        assertFalse(NavCollapseLogic.nearTurn(far))
        assertFalse(NavCollapseLogic.nearTurn(unknown))
        assertFalse(NavCollapseLogic.nearTurn(noRoad))
    }

    @Test
    fun activityArbiter_evictsLowestPriorityThenOldest() {
        val entries = listOf(
            ActivityArbiter.Entry("nav", priority = 80, createdAt = 1L),
            ActivityArbiter.Entry("plugin", priority = 10, createdAt = 30L),
            ActivityArbiter.Entry("hud", priority = 30, createdAt = 20L)
        )
        assertEquals(1, ActivityArbiter.evictionIndex(entries))
        val samePriority = listOf(
            ActivityArbiter.Entry("a", priority = 10, createdAt = 30L),
            ActivityArbiter.Entry("b", priority = 10, createdAt = 10L),
            ActivityArbiter.Entry("c", priority = 20, createdAt = 5L)
        )
        assertEquals(1, ActivityArbiter.evictionIndex(samePriority))
        assertEquals(-1, ActivityArbiter.evictionIndex(emptyList()))
    }

    @Test
    fun navPick_parseVisibleAndFilterBlank() {
        val raw = """{"visible":true,"keyword":"市政府","seq":123,"items":[
            {"name":"晋城市人民政府","addr":"凤台西街","dist":3200},
            {"name":"","addr":"无效项","dist":10},
            {"name":"城区政务服务大厅","addr":"新市西街","dist":800}
        ]}"""
        val pick = IslandJson.parseNavPick(raw)
        assertEquals("市政府", pick?.keyword)
        assertEquals(123L, pick?.seq)
        assertEquals(2, pick?.items?.size)
        assertEquals("晋城市人民政府", pick?.items?.first()?.name)
        assertEquals(3200, pick?.items?.first()?.distM)
        // 关闭广播与空列表都返回 null
        assertEquals(null, IslandJson.parseNavPick("""{"visible":false}"""))
        assertEquals(null, IslandJson.parseNavPick("""{"visible":true,"items":[]}"""))
        assertEquals(null, IslandJson.parseNavPick(null))
    }

    @Test
    fun lyricLines_parseSkipsBlankAndKeepsTranslation() {
        val raw = """[
            {"at":0,"text":"前奏"},
            {"at":1200,"text":""},
            {"at":4500,"text":"第一句","tr":"First line"}
        ]"""
        val lines = IslandJson.parseLyricLines(raw)
        assertEquals(2, lines.size)
        assertEquals(0L, lines[0].atMs)
        assertEquals(4500L, lines[1].atMs)
        assertEquals("First line", lines[1].translation)
        assertTrue(IslandJson.parseLyricLines("").isEmpty())
        assertTrue(IslandJson.parseLyricLines("not-json").isEmpty())
    }

    @Test
    fun pinnedList_parseFallsBackToSinglePinned() {
        val raw = """{"plugins":[{"pkg":"a.plugin","name":"A","cards":[],
            "pinned":{"title":"温度","value":"21°"}},
            {"pkg":"b.plugin","name":"B","cards":[],
            "pinned":{"title":"旧","value":"1"},
            "pinnedList":[
              {"title":"存储","value":"12G","pkg":"b.plugin","pluginName":"B","cardKey":"plugin:b.plugin/storage"},
              {"title":"已运行","value":"3h","pkg":"b.plugin","pluginName":"B","cardKey":"plugin:b.plugin/uptime"},
              {"title":"","value":""}
            ]}]}"""
        val st = IslandJson.parseState(raw, elapsedNow = 0L)!!
        assertEquals(2, st.plugins.size)
        assertEquals(1, st.plugins[0].pinnedList.size)
        assertEquals("温度", st.plugins[0].pinnedList[0].title)
        assertEquals(2, st.plugins[1].pinnedList.size)
        assertEquals("plugin:b.plugin/storage", st.plugins[1].pinnedList[0].cardKey)
        assertEquals("b.plugin", st.plugins[1].pinnedList[1].pkg)
    }

    @Test
    fun configConstants_edgeHeightAndOutsideTapDefaults() {
        assertEquals(10, Prefs.DEFAULT_EDGE_HEIGHT_DP)
        assertEquals(6, Prefs.MIN_EDGE_HEIGHT_DP)
        assertEquals(16, Prefs.MAX_EDGE_HEIGHT_DP)
        assertEquals("consume", Prefs.OUTSIDE_CONSUME)
        assertEquals("pass", Prefs.OUTSIDE_PASS)
    }

    @Test
    fun burnInOffset_cyclesWithin1dpAndNeverNegative() {
        assertEquals(180_000L, IslandGeometry.BURN_IN_PERIOD_MS)
        assertEquals(0f to 0f, IslandGeometry.burnInOffsetDp(0))
        assertEquals(1f to 0f, IslandGeometry.burnInOffsetDp(1))
        assertEquals(1f to 0.8f, IslandGeometry.burnInOffsetDp(2))
        assertEquals(0f to 0.8f, IslandGeometry.burnInOffsetDp(3))
        // 回到原点且负下标安全归一
        assertEquals(0f to 0f, IslandGeometry.burnInOffsetDp(4))
        assertEquals(0f to 0.8f, IslandGeometry.burnInOffsetDp(-1))
        val period = IslandGeometry.BURN_IN_PERIOD_MS
        assertTrue(period in 120_000L..300_000L)
    }

    @Test
    fun mediaWidthGate_ignoresSmallLyricWidthChanges() {
        assertEquals(20f, MediaWidthGate.HYSTERESIS_DP, 0f)
        assertEquals(260L, MediaWidthGate.STABLE_MS)
        assertFalse(MediaWidthGate.shouldUpdate(420f, 439f))
        assertTrue(MediaWidthGate.shouldUpdate(420f, 440f))
        assertTrue(MediaWidthGate.shouldUpdate(420f, 390f))
    }

    @Test
    fun panelLayout_expandsForNavPickWithoutShrinkingFont() {
        assertEquals(640f, PanelLayout.expandedWidthDp(1113f), 0f)
        assertEquals(640f, PanelLayout.expandedWidthDp(1280f), 0f)
        // 窄屏按左右各留 12dp 限幅
        assertEquals(509f, PanelLayout.expandedWidthDp(533f), 0f)
        assertEquals(304f, PanelLayout.baseExpandedHeightDp(626f), 0f)
        // 4 个候选需要超过 304dp，面板随内容增高；8 个候选继续增高
        val h4 = PanelLayout.navPickHeightDp(4, 304f, 618f)
        val h8 = PanelLayout.navPickHeightDp(8, 304f, 618f)
        assertTrue(h4 > 304f)
        assertTrue(h8 > h4)
        assertEquals(584f, h8, 0f)
        // 超过屏幕可用高度时封顶，由列表内部滚动承接，字号不缩
        assertEquals(618f, PanelLayout.navPickHeightDp(12, 304f, 618f), 0f)
        // 只有 1~3 条时仍维持基础高度
        assertEquals(304f, PanelLayout.navPickHeightDp(2, 304f, 618f), 0f)
    }

    @Test
    fun autoCollapse_policyAndTempLock() {
        assertFalse(AutoCollapseLogic.pageKeepsOpen(Prefs.COLLAPSE_ALL, "media", false))
        assertTrue(AutoCollapseLogic.pageKeepsOpen(Prefs.COLLAPSE_MEDIA, "media", false))
        assertFalse(AutoCollapseLogic.pageKeepsOpen(Prefs.COLLAPSE_MEDIA, "plugins", false))
        assertTrue(AutoCollapseLogic.pageKeepsOpen(Prefs.COLLAPSE_CONTENT, "plugins", false))
        // 导航候选不受常驻页策略影响
        assertFalse(AutoCollapseLogic.pageKeepsOpen(Prefs.COLLAPSE_CONTENT, "media", true))
        assertTrue(AutoCollapseLogic.shouldKeepOpen(false, true, Prefs.COLLAPSE_ALL, "overview", false, false))
        assertTrue(AutoCollapseLogic.shouldKeepOpen(false, false, Prefs.COLLAPSE_ALL, "overview", false, true))
        assertFalse(AutoCollapseLogic.shouldKeepOpen(false, false, Prefs.COLLAPSE_ALL, "overview", false, false))
        assertEquals(Prefs.COLLAPSE_ALL, Prefs.COLLAPSE_ALL)
    }

    @Test
    fun trafficLight_extrapolatesSecondsAndExpires() {
        val base = 1_000_000L
        val nav = IslandNav(
            trafficColor = "red",
            trafficSeconds = 28,
            trafficUpdatedAt = base
        )
        assertTrue(TrafficUiLogic.lightFresh(nav, base + 500L))
        assertEquals("红灯 28秒", TrafficUiLogic.lightText(nav, base + 500L))
        assertEquals("红灯 25秒", TrafficUiLogic.lightText(nav, base + 3_900L))
        // 第零秒仍显示，过后不保留失效的信号灯。
        val almost = nav.copy(trafficSeconds = 1, trafficUpdatedAt = base + 5_000L)
        assertEquals(0, TrafficUiLogic.secondsLeft(almost, base + 6_000L))
        assertEquals("红灯 0秒", TrafficUiLogic.lightText(almost, base + 6_000L))
        // 超过 10 秒没有新报文自动隐藏（覆盖实车 4.6 秒最大帧间隔，避免倒计时闪烁）
        assertTrue(TrafficUiLogic.lightFresh(nav, base + 9_500L))
        assertFalse(TrafficUiLogic.lightFresh(nav, base + 10_001L))
        assertEquals(-1, TrafficUiLogic.secondsLeft(nav, base + 10_001L))
        assertEquals("", TrafficUiLogic.lightText(nav, base + 10_001L))
        assertEquals(0L, TrafficUiLogic.colorArgb(""))
        assertEquals(0xFFEF4444L, TrafficUiLogic.colorArgb("red"))
    }

    @Test
    fun trafficRoad_secondaryTextAndCombination() {
        val now = 2_000_000L
        val roadOnly = IslandNav(
            trafficCongestion = "congested",
            trafficCongestedMeters = 320,
            trafficRoadUpdatedAt = now,
            remainTrafficLights = 2
        )
        assertTrue(TrafficUiLogic.isActive(roadOnly, now))
        assertTrue(NavCollapseLogic.navHasContent(roadOnly, now))
        assertEquals("沿途拥堵 320m", TrafficUiLogic.primaryText(roadOnly, now))
        assertEquals("前方2个红绿灯", TrafficUiLogic.compactSubText(roadOnly, now))

        val both = roadOnly.copy(
            trafficColor = "green",
            trafficSeconds = 12,
            trafficUpdatedAt = now,
            trafficCongestion = "slow",
            trafficCongestedMeters = -1,
            trafficWaitRound = 1
        )
        assertEquals("绿灯 12秒", TrafficUiLogic.primaryText(both, now))
        assertEquals("沿途缓行 · 前方2个红绿灯", TrafficUiLogic.compactSubText(both, now))
        val slowWithDistance = both.copy(trafficSlowMeters = 1_200)
        assertEquals("沿途缓行 1.2km · 前方2个红绿灯",
            TrafficUiLogic.compactSubText(slowWithDistance, now))

        val navActive = both.copy(active = true, turnRoad = "泽州路", remaining = "剩余 2.3 公里")
        assertEquals("绿灯 12秒", TrafficUiLogic.primaryText(navActive, now))
        assertTrue(TrafficUiLogic.compactSubText(navActive, now).contains("绿灯 12秒"))
        assertTrue(TrafficUiLogic.compactSubText(navActive, now).contains("剩余 2.3 公里"))

        // 超长时整项舍弃低优先级信息，绝不把里程/地点截成半截
        val crowded = navActive.copy(
            turnRoad = "泽州路",
            destination = "测试目的地",
            remaining = "3.2 公里",
            trafficColor = "red",
            trafficSeconds = 21,
            trafficCongestion = "congested",
            trafficCongestedMeters = 500,
            trafficWaitRound = 2,
            remainTrafficLights = 3
        )
        val sub = TrafficUiLogic.compactSubText(crowded, now)
        assertEquals("红灯 21秒 · 沿途拥堵 500m · 3.2 公里 · 前方3个红绿灯", sub)
        assertFalse(sub.endsWith("3"))
        assertFalse(sub.contains("等待第"))
        assertEquals("红灯 21秒", TrafficUiLogic.compactSubText(crowded, now, maxLen = 14))

        // 路况过期后自动消失
        assertFalse(TrafficUiLogic.roadFresh(both, now + 12_001L))
        assertEquals("", TrafficUiLogic.roadText(both, now + 12_001L))
    }

    @Test
    fun trafficJson_parsesNewNavFieldsWithClamp() {
        val raw = """{"nav":{"active":false,"trafficColor":"red","trafficSeconds":28,
            "trafficUpdatedAt":1700000000000,"trafficWaitRound":2,"trafficCongestion":"congested",
            "trafficRoadUpdatedAt":1700000000000,"trafficCongestedMeters":320,"trafficTotalMeters":900,
            "trafficSource":"amap_auto","remainTrafficLights":2}}"""
        val st = IslandJson.parseState(raw, elapsedNow = 0L)!!
        val nav = st.nav
        assertEquals("red", nav.trafficColor)
        assertEquals(28, nav.trafficSeconds)
        assertEquals(2, nav.trafficWaitRound)
        assertEquals("congested", nav.trafficCongestion)
        assertEquals(320, nav.trafficCongestedMeters)
        assertEquals("amap_auto", nav.trafficSource)
        assertEquals(2, nav.remainTrafficLights)
    }

    @Test
    fun cruiseState_showsRoadSpeedCameraLanesAndLights() {
        val now = 1_000_000L
        val cruise = IslandNav(
            cruising = true,
            road = "迎宾街",
            curSpeed = 42,
            limitedSpeed = 50,
            cameraDist = 180,
            cameraType = 1015,
            cameraSpeed = 60,
            lanes = listOf(IslandLane(1, 1, true), IslandLane(2, 1, false)),
            trafficColor = "green",
            trafficSeconds = 18,
            trafficUpdatedAt = now,
            remainTrafficLights = 3,
            amapBg = true
        )
        assertTrue(NavMidLogic.eligible(cruise, now))
        assertEquals("巡航中", NavMidLogic.modeLabel(cruise, now))
        assertEquals("沿 迎宾街 巡航", NavMidLogic.primaryText(cruise, now))
        assertEquals("", NavMidLogic.currentRoadText(cruise))
        val detail = NavMidLogic.detailInfo(cruise, now)
        assertEquals(42, detail.speedKph)
        assertEquals(50, detail.speedLimitKph)
        assertTrue(detail.cameraText.contains("测速"))
        assertFalse(detail.overLimit)
        assertTrue(NavCollapseLogic.navHasContent(cruise, now))
    }

    @Test
    fun secondaryGuideAndRoundaboutArrival() {
        val now = 1_000_000L
        val left = IslandNav(
            active = true,
            amapBg = true,
            turnIcon = 2,
            turnRoad = "泽州路",
            nextNextRoad = "迎宾街",
            nextNextTurnIcon = 3
        )
        assertEquals("左转进入 泽州路", NavMidLogic.primaryText(left, now))
        assertEquals("随后 右转进入 迎宾街", NavMidLogic.secondaryGuideText(left))

        val roundabout = left.copy(turnIcon = 10, roundaboutNum = 3, turnRoad = "中原街")
        assertEquals("环岛第 3 出口 · 驶向 中原街", NavMidLogic.primaryText(roundabout, now))

        val arrival = left.copy(turnIcon = 9, nextNextRoad = "", nextNextTurnIcon = 0)
        assertEquals("到达 泽州路", NavMidLogic.primaryText(arrival, now))
        assertEquals("", NavMidLogic.secondaryGuideText(arrival))
    }

    @Test
    fun trafficLight_staysFreshForTenSeconds() {
        val now = 1_000_000L
        val nav = IslandNav(
            trafficColor = "red",
            trafficSeconds = 30,
            trafficUpdatedAt = now,
            amapBg = true
        )
        assertTrue(TrafficUiLogic.lightFresh(nav, now + 9_500L))
        assertFalse(TrafficUiLogic.lightFresh(nav, now + 10_001L))
    }

    @Test
    fun jsonParsesCruiseAndSecondaryGuideFields() {
        val raw = """{"nav":{"active":false,"cruising":true,"road":"迎宾街","curSpeed":42,
            "limitedSpeed":50,"cameraDist":180,"nextNextRoad":"泽州路","nextNextTurnIcon":2,
            "roundaboutNum":2,"amapBg":true}}"""
        val nav = IslandJson.parseState(raw, elapsedNow = 0L)!!.nav
        assertTrue(nav.cruising)
        assertEquals("迎宾街", nav.road)
        assertEquals(42, nav.curSpeed)
        assertEquals("泽州路", nav.nextNextRoad)
        assertEquals(2, nav.turnIcon.let { nav.roundaboutNum })
    }
}
