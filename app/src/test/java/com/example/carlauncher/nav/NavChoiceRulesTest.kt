package com.example.carlauncher.nav

import com.example.carlauncher.nav.NavChoiceRules.Action
import com.example.carlauncher.nav.NavChoiceRules.Place
import org.junit.Assert.assertEquals
import org.junit.Test

class NavChoiceRulesTest {
    private val choices = listOf(Place("市医院", "建设路", 500), Place("市医院北院","太行路", 240), Place("市医院分院","建设路", 600))
    private fun parse(text: String, confirm: Boolean = false) = NavChoiceRules.parse(text, choices, confirm)

    @Test fun exitSpeechWhileChoosingDoesNotStopAnActiveMap() {
        for (text in listOf("没事了", "没事儿了。", "小野，结束对话", "停止收音")) {
            for (route in listOf(true, false)) {
                assertEquals(text, Action.CANCEL, NavChoiceRules.parse(text, choices, route, routeView = route).action)
            }
            assertEquals(false, NavChoiceRules.stopGuidance(text, true))
        }
        assertEquals(true, NavChoiceRules.stopGuidance("取消导航", true))
    }

    @Test fun reviseWithoutCancellingOrStarting() {
        for (phrase in listOf("算了，换成最近的那个", "还是离我最近的", "不对换成最近那家", "我说的是最近的那个")) {
            val result = NavChoiceRules.parse(phrase, choices, true, 2, routeView = true)
            assertEquals(phrase, Action.SELECT, result.action)
            assertEquals(1, result.index)
        }
        assertEquals(Action.CANCEL, parse("算了").action)
        assertEquals(Action.UNKNOWN, parse("不要最近那个").action)
        assertEquals(Action.SEARCH, parse("导航到最近的加油站").action)
        assertEquals(Action.NO_FIX, NavChoiceRules.parse("改成最近的", listOf(Place("市医院","")), true).action)
    }

    @Test fun homeLeavesSelectionWithoutStartingOrStoppingGuidance() {
        for (text in listOf("回到桌面", "回到首页", "小野，请帮我返回主页吧")) {
            assertEquals(Action.REPLACE, parse(text).action)
            assertEquals(Action.REPLACE, NavChoiceRules.parse(text, choices, true, 0, routeView = true).action)
        }
        assertEquals(Action.CANCEL, parse("退出").action)
    }

    @Test fun correctPlaceOrLeavePicker() {
        assertEquals(Action.SEARCH, parse("不对，是人民医院").action)
        assertEquals("人民医院", parse("不对，是人民医院").query)
        assertEquals(1, parse("不对，是第二个").index)
        assertEquals(Action.REPLACE, parse("打开应用列表").action)
        assertEquals(Action.REPLACE, parse("打开播放器").action)
    }

    @Test fun ordinalAndCorrection() {
        for (t in listOf("第二个", "就选第2个吧", "第两个","不对，还是第二个","换第二个")) assertEquals(t, 1, parse(t, true).index)
        assertEquals(2, parse("最后一个").index)
        assertEquals(Action.UNKNOWN, parse("第5个").action)
        assertEquals(Action.UNKNOWN, parse("一百二十").action)
    }

    @Test fun requirePositiveConfirmationAfterSelection() {
        for (t in listOf("确认", "走吧", "开始导航")) {
            assertEquals(Action.UNKNOWN, parse(t).action)
            assertEquals(Action.CONFIRM, parse(t, true).action)
        }
        assertEquals(Action.BACK, parse("不确认", true).action)
        assertEquals(Action.WAIT, parse("先别出发", true).action)
        assertEquals(Action.CANCEL, parse("取消导航", true).action)
        assertEquals(Action.UNKNOWN, parse("不要选第二个", true).action)
    }

    @Test fun addressAndNearestMustBeUnique() {
        assertEquals(1, parse("太行路那个").index)
        assertEquals(-1, parse("建设路").index)
        assertEquals(-1, parse("市医院").index)
        assertEquals(1, parse("最近的").index)
        assertEquals(Action.NO_FIX, NavChoiceRules.parse("最近的", choices + Place("另一个",""), false).action)
    }

    @Test fun previewNeedsSelectionAndDoesNotConfirm() {
        assertEquals(Action.UNKNOWN, parse("看位置").action)
        assertEquals(Action.PREVIEW, parse("看位置", true).action)
    }

    @Test fun routing() {
        assertEquals(Action.NEXT, parse("换一批").action)
        assertEquals(Action.PREVIOUS, parse("上一页").action)
        assertEquals(Action.REPEAT, parse("再说一遍").action)
        assertEquals("万达广场", parse("重新搜索万达广场").query)
        assertEquals(Action.OTHER, parse("暂停音乐").action)
    }

    @Test fun buttonLabelsAreSpokenCommands() {
        for (s in listOf("确认出发","确认出发吧","立即出发")) {
            assertEquals(Action.CONFIRM, parse(s, true).action)
            assertEquals(Action.UNKNOWN, parse(s).action)
        }
        for (s in listOf("好的","好","可以","确定","对","是","好吧","不要出发","别确认","不确认","确认出发不对")) {
            org.junit.Assert.assertNotEquals(s, Action.CONFIRM, parse(s, true).action)
        }
        for (s in listOf("5 秒后出发","五秒后出发")) {
            assertEquals(Action.COUNTDOWN, parse(s, true).action)
            assertEquals(Action.UNKNOWN, parse(s).action)
        }
        assertEquals(Action.SEARCH, parse("重新查找").action)
        assertEquals(Action.MAP, parse("用地图搜索").action)
        assertEquals(Action.ADDRESS, parse("查看地址", true).action)
        assertEquals(Action.CANCEL, parse("小野，取消吧").action)
        assertEquals(Action.WAIT, parse("暂停", true).action)
    }

    @Test fun revisionsAndSideTasksNeverSubmitRoutes() {
        for (s in listOf("等一下换第一个","第二个不对换第一个","不是第二个，是第一个","先别出发换第一个"))
            assertEquals(s, 0, parse(s, true).index)
        for (s in listOf("小野第二个","我说的是第二个","就去北院")) assertEquals(s, 1, parse(s).index)
        for (s in listOf("暂停音乐","先别放歌","继续播放","把声音调小点","把音量调小点","静音"))
            assertEquals(s, Action.OTHER, parse(s, true).action)
        val five = choices + Place("东门","") + Place("西门","")
        fun at(s: String) = NavChoiceRules.parse(s, five, true, 3, 1)
        assertEquals(4, at("下一个").index)
        assertEquals(3, at("本页第一个").index)
        assertEquals(4, at("这一页最后一个").index)
        assertEquals(0, at("第一个").index)
        assertEquals(Action.UNKNOWN, at("这页第三个").action)
    }
}
