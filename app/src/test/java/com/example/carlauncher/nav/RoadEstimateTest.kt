package com.example.carlauncher.nav

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RoadEstimateTest {
    @Test fun typedPreview() {
        val payload = JSONObject("""{"ok":true,"meters":6240,"seconds":932,"points":[[110,31],[111,32]]}""")
        val preview = requireNotNull(RoadEstimate.parse(payload))
        assertEquals("6.2 公里，16 分钟", preview.info.travel)
        assertTrue(preview.points[0].y > preview.points[1].y)
        assertNull(RoadEstimate.parse(payload.put("meters", -1)))
        assertNull(RoadEstimate.parse(payload.put("meters", 42).put("seconds", 0)))
        assertNull(RoadEstimate.parse(JSONObject("""{"ok":false,"err":"empty"}""")))
        assertNull(RoadEstimate.parse(JSONObject("""{"ok":true,"meters":80,"seconds":9,"points":[[110,31],[111,92]]}""")))
    }

    @Test fun noIpOrStaleFix() {
        assertTrue(RoadEstimate.usable(120_000, 30f))
        assertFalse(RoadEstimate.usable(120_001, 30f))
        assertFalse(RoadEstimate.usable(1000, 2100f))
        assertFalse(RoadEstimate.usable(-1, 30f))
    }

    @Test fun choosePreviewDepartAndCancel() {
        val places = listOf("南门", "北门").map { NavChoiceRules.Place(it, "") }
        fun parse(text: String, route: Boolean) =
            NavChoiceRules.parse(text, places, route, 1, routeView = route)
        assertEquals(1, parse("第二个", false).index)
        for (t in listOf("确认", "确认路线", "确定")) {
            assertEquals(NavChoiceRules.Action.CONFIRM_ROUTE, parse(t, false).action)
            assertEquals(NavChoiceRules.Action.CONFIRM_ROUTE, parse(t, true).action)
        }
        assertEquals(1, RouteDialogue.path("选择第一个路线", 2, 2))
        assertEquals(1, RouteDialogue.destinationIndex("换第二个目的地"))
        for (t in listOf("确认出发", "开始导航", "就走这条", "按这条路线出发")) {
            assertNotEquals(NavChoiceRules.Action.CONFIRM, parse(t, false).action)
            assertEquals(NavChoiceRules.Action.CONFIRM, parse(t, true).action)
        }
        for (t in listOf("取消", "取消选点", "取消预览", "退出选点", "取消路线")) {
            assertEquals(NavChoiceRules.Action.CANCEL, parse(t, true).action)
            assertFalse(NavChoiceRules.stopGuidance(t, true))
        }
        assertFalse(NavChoiceRules.stopGuidance("取消导航", false))
        assertTrue(NavChoiceRules.stopGuidance("取消导航", true))
    }
}
