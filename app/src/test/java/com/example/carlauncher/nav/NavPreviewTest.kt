package com.example.carlauncher.nav

import com.example.carlauncher.nav.NavChoiceRules.Action
import org.junit.Assert.*
import org.junit.Test

class NavPreviewTest {
    private val places = (1..5).map { NavChoiceRules.Place("地点$it", "") }
    private fun parse(text: String, index: Int = 0, page: Int = 0) =
        NavChoiceRules.parse(text, places, false, index, page)

    @Test fun previewFollowsFocusAndKeepsAbsoluteNumbers() {
        assertEquals(NavChoiceRules.Choice(Action.ROUTE, 0), parse("看路线"))
        assertEquals(NavChoiceRules.Choice(Action.ROUTE, 2), parse("查看路线", 2))
        assertEquals(NavChoiceRules.Choice(Action.ROUTE, 3), parse("看一下路线", -1, 1))
        assertEquals(NavChoiceRules.Choice(Action.ROUTE, 1), parse("看看第二个的路线", 3, 1))
        assertEquals(NavChoiceRules.Choice(Action.ROUTE, 4), parse("预览第五个"))
        assertEquals(Action.UNKNOWN, parse("看第六个的路线").action)
        assertEquals(Action.UNKNOWN, NavChoiceRules.parse("看路线", emptyList(), false).action)
    }

    @Test fun confirmRouteUsesOnlyCurrentHighlightAndNeverStartsGuidance() {
        for (input in listOf("确认路线", "小野，确认路线吧", "确定路线")) {
            assertEquals(NavChoiceRules.Choice(Action.CONFIRM_ROUTE, 0), parse(input))
            assertEquals(NavChoiceRules.Choice(Action.CONFIRM_ROUTE, 1), parse(input, 1))
            assertEquals(NavChoiceRules.Choice(Action.CONFIRM_ROUTE, 4), parse(input, 4, 1))
            assertEquals(Action.CONFIRM_ROUTE, NavChoiceRules.parse(input, places, true, 1).action)
        }
        assertEquals(Action.UNKNOWN, parse("确认路线", -1).action)
        assertEquals(Action.UNKNOWN, parse("确认路线", 1, 1).action)
        assertEquals(Action.UNKNOWN, NavChoiceRules.parse("确认路线", emptyList(), false, 0).action)
        for (s in listOf("不要确认路线", "别确认路线", "等一下再确认路线", "确认路线不对"))
            assertFalse(s, parse(s).action in setOf(Action.CONFIRM_ROUTE, Action.CONFIRM, Action.ROUTE))
    }

    @Test fun ordinalFollowUpSurvivesLocationFailureButNotOtherTurnsOrNewLists() {
        val topic = com.example.carlauncher.voice.PickDistanceTopic()
        assertFalse(topic.take("那第一个呢", 0))
        topic.mark(100)
        assertTrue(topic.take("那第一个呢？", 2_000))
        topic.mark(2_000)
        assertTrue(topic.take("第三个呢", 4_000))
        topic.mark(4_000)
        assertFalse(topic.take("确认路线", 5_000))
        assertFalse(topic.take("那第一个呢", 6_000))
        topic.mark(6_000)
        val revision = topic.revision
        topic.clear()
        assertNotEquals(revision, topic.revision)
        assertFalse(topic.take("那第一个呢", 7_000))
        topic.mark(7_000)
        assertFalse(topic.take("那第一个呢", 55_000))
        assertTrue(RouteDialogue.mileage("这条路线有多远"))
    }

    @Test fun touchedItemIsAReferenceNotPermissionToDepart() {
        val f = com.example.carlauncher.voice.FollowUp
        for (s in listOf("这个离我多远","这里有多远","第二个有多远")) {
            assertTrue(s, f.distanceQuestion(s))
            assertTrue(s, f.distanceReference(s))
        }
        assertTrue(f.ordinalQuestion("那第一个呢"))
        assertFalse(f.ordinalQuestion("去第一个"))
        assertFalse(f.ordinalQuestion("不去第二个呢"))
        assertEquals(Action.UNKNOWN, parse("出发", 1).action)
    }

    @Test fun spokenPlaceStaysSeparateFromPreviewAndDeparture() {
        for (phrase in listOf("第二个", "选第二个", "换成第二个", "改成第二个", "改选第二个", "不对换第二个", "第二个吧"))
            assertEquals(phrase, NavChoiceRules.Choice(Action.SELECT, 1), parse(phrase))
        for (phrase in listOf("确认", "确定", "确认路线", "确定路线")) {
            assertEquals(phrase, NavChoiceRules.Choice(Action.CONFIRM_ROUTE, 1), parse(phrase, 1))
            assertEquals(phrase, Action.CONFIRM_ROUTE, NavChoiceRules.parse(phrase, places, true, 1, routeView = true).action)
            assertEquals(phrase, Action.UNKNOWN, parse(phrase, -1).action)
        }
        assertEquals(Action.CONFIRM, NavChoiceRules.parse("确认出发", places, true, 1, routeView = true).action)
        for (s in listOf("等等", "暂停计时", "取消倒计时", "不要确认", "先别出发"))
            assertEquals(s, Action.WAIT, parse(s, 1).action)
    }

    @Test fun preselectionNeverConfirms() {
        assertEquals(NavChoiceRules.Choice(Action.PRESELECT, 1), parse("预选第二个"))
        assertEquals(NavChoiceRules.Choice(Action.PRESELECT, 3), parse("看位置", 3, 1))
        assertEquals(NavChoiceRules.Choice(Action.SELECT, 1), parse("就这个", 1))
        assertEquals(NavChoiceRules.Choice(Action.SELECT, 2), parse("下一个", 1))
        for (s in listOf("走吧","确认出发","不要看路线","先别出发","五秒后出发","出发")) {
            assertFalse(s, parse(s).action in setOf(Action.CONFIRM, Action.COUNTDOWN, Action.ROUTE))
        }
    }

    private val target = GeoLookup.Hit("市医院", 35.4907,112.8512)
    private val valid = """{"ToPoiName":"市医院","ToPoiLatitude":35.4907,"ToPoiLongitude":112.8512,"path_info":[{"ditance":40498,"time":3060}]}"""

    @Test fun acceptsAmapRouteOnlyForCurrentTarget() {
        val preview = RoutePreview.parse(valid, target)
        assertEquals(RoutePreview(40498, 3060), preview)
        assertTrue(preview!!.summary.contains("40.4 公里"))
        assertNull(RoutePreview.parse(valid, target.copy(name = "另一个医院")))
        assertNull(RoutePreview.parse(valid, target.copy(lat = 35.499)))
        assertNull(RoutePreview.parse(valid, target.copy(lon = 112.801)))
    }

    @Test fun colloquialRouteNumbersOnlyChangeThePreview() {
        for (phrase in listOf("选择第一个路线", "选择第一条路线", "选第1个路线", "小野，选择第 1 个路线吧。",
            "选择第一个的路线", "帮我选第一个线路", "请帮我切换到第一个方案", "换成一号路线", "选择路线一")) {
            assertEquals(phrase, 1, RouteDialogue.path(phrase, 2, 3))
            assertNull(phrase, RouteDialogue.destinationIndex(phrase))
        }
        assertEquals(2, RouteDialogue.path("选第2个路线", 1, 3))
        assertEquals(3, RouteDialogue.path("切换到第三个路线", 1, 3))
        assertEquals(4, RouteDialogue.path("选择第四个路线", 1, 3)) // 上层负责提示超出可选范围
        for (phrase in listOf("不要选择第一个路线", "选择第一个路线不对", "选择第一个路线然后出发",
            "选择第一个地点", "第一个路线有多远", "选择第一个路线还是第二个路线", "选择第一个路线吗")) {
            assertNull(phrase, RouteDialogue.path(phrase, 2, 3))
        }
    }

    @Test fun routeNumbersCannotSwitchTheDestination() {
        for (s in listOf("第二个","二","第二条","选第二条路线","第二条路线","切到第2条","看看第二个的路线"))
            assertEquals(s, 2, RouteDialogue.path(s, 1, 3))
        assertEquals(1, RouteDialogue.destinationIndex("换成第二个地点"))
        for (s in listOf("换成第二个地点","不选第二个","第二条不行","不要出发","确认","确认路线"))
            assertNull(s, RouteDialogue.path(s, 1, 3))
        assertTrue(RouteDialogue.travel("开车需要多久"))
        val two = valid.replace("]}", """,{"distance":33000,"time":2400}]}""")
        assertEquals(RoutePreview(33000,2400,2), RoutePreview.parseAll(two,target)?.get(1))
        assertNull(RoutePreview.parseAll(two.replace("40498","0"),target))
    }

    @Test fun rejectsMissingOrInvalidFields() {
        for (raw in listOf("{}", "garbage", valid.repeat(700), valid.replace("3060", "-1"),
            valid.replace("ToPoiLatitude", "x"), valid.replace("112.8512", "null"), valid.replace("40498", "0")))
            assertNull(RoutePreview.parse(raw, target))
    }
}
