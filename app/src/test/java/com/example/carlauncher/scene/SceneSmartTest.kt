package com.example.carlauncher.scene

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class SceneSmartTest {
    private val monday = LocalDateTime.of(2026, 12, 28, 8, 0)
    private val morning = SceneTime(SceneDays.WEEK, 360, 720)
    private val base = SceneRule(true, setOf(SceneAction.RESUME))

    @Test fun weekdaysAfterMidnightBelongToPreviousDay() {
        val late = SceneTime(SceneDays.WEEK, 1320, 120)
        assertFalse(late.includes(monday.withHour(1)))
        assertTrue(late.includes(monday.plusDays(5).withHour(1)))
        assertFalse(late.includes(monday.plusDays(5).withHour(2)))
        assertTrue(late.overlaps(SceneTime(SceneDays.WEEKEND, 0, 60)))
        assertFalse(late.overlaps(SceneTime(SceneDays.WEEKEND, 120, 180)))
        assertFalse(morning.overlaps(SceneTime(SceneDays.WEEK, 720, 780)))
        assertFalse(morning.overlaps(SceneTime(SceneDays.WEEKEND)))
        assertTrue(morning.includes(monday.withHour(6)))
        assertFalse(morning.includes(monday.withHour(12)))
    }

    @Test fun firstSlotWinsThenBaseFallback() {
        val rule = base.copy(time = morning, actions = setOf(SceneAction.WORK_HINT))
        val later = rule.copy(actions = setOf(SceneAction.PAUSE))
        val slots = listOf(rule.copy(enabled = false), rule, later)
        assertSame(rule, selectedScene(base, slots, monday))
        assertSame(base, selectedScene(base, slots, monday.withHour(15)))
        assertNull(selectedScene(base.copy(enabled = false), slots, monday.plusDays(5)))
    }

    @Test fun corruptPeriodsNeverBecomeAnUnrestrictedRule() {
        assertNull(SceneTime.decode("WEEK,60,60"))
        assertNull(SceneTime.decode("WEEK,-1,65"))
        assertNull(SceneTime.decode("WEEK,60,2880"))
        assertNull(SceneTime.decode("OTHER,60,120"))
        assertEquals(SceneTime.ALL, SceneTime.decode(null))
        val list = listOf(base.copy(time = morning), base.copy(time = SceneTime.night, delaySeconds = 5))
        val encoded = SceneSlots.encode(list)
        assertEquals(list, SceneSlots.decode(SceneEvent.BOARD, encoded))
        assertEquals(1, SceneSlots.decode(SceneEvent.BOARD, encoded.replace("WEEK,360,720", "WEEK,0,0")).size)
    }

    @Test fun grammarPreservesPeriodsAndCompoundActions() {
        fun read(raw: String): SceneGrammar.Proposal {
            assertTrue(raw, SceneGrammar.candidate(SceneGrammar.clean(raw)))
            return requireNotNull(SceneGrammar.parse(raw)) { raw }
        }
        val a = read("以后每天早上上车，帮我播放音乐")
        assertEquals(SceneEvent.BOARD, a.event)
        assertEquals(base.copy(time = SceneTime.morning), a.rule)
        val b = read("导航的时候把歌词关掉，导航结束后恢复")
        assertEquals(SceneEvent.NAV_START, b.event)
        assertTrue(b.rule.restoreTrip)
        assertEquals(setOf(SceneAction.LYRICS_OFF), b.rule.actions)
        val c = read("如果手机蓝牙断开了，等十秒再暂停音乐")
        assertEquals(SceneEvent.DISCONNECT, c.event)
        assertEquals(SceneRule(true, setOf(SceneAction.PAUSE), 10), c.rule)
        val d = read("工作日下午五点以后上车，提醒我导航回家")
        assertEquals(setOf(SceneAction.HOME_HINT), d.rule.actions)
        assertEquals(SceneTime(SceneDays.WEEK, 1020, 1440), d.rule.time)
        assertEquals(1080, SceneGrammar.adjust("把刚才的时间改成六点", d.rule)?.time?.start)
        assertEquals(1110, SceneGrammar.adjust("改成下午六点半", d.rule)?.time?.start)
        assertEquals(5, SceneGrammar.adjust("改成五秒", c.rule)?.delaySeconds)
        val e = read("以后上车手机已连接，未在导航就收起灵动岛并播放音乐")
        assertTrue(e.rule.requirePhone && e.rule.outsideNavigation)
        assertEquals(setOf(SceneAction.COLLAPSE, SceneAction.RESUME), e.rule.actions)
        assertEquals(SceneEvent.DEPART, read("每次开始行驶后收起灵动岛").event)
        assertEquals(SceneEvent.TRIP_END, read("行程结束后暂停音乐").event)
        assertEquals(SceneEvent.NAV_END, read("导航结束后显示歌词").event)
    }

    @Test fun immediateCommandsStayImmediate() {
        for (raw in listOf("暂停音乐","回家","导航回家","去公司","导航到市医院","第二个","帮我连接蓝牙",
            "退出导航","开始导航","取消导航","打开地图","导航还有多远","上一张壁纸","灵动岛自动收起","导航到上海车站")) {
            assertFalse(raw, SceneGrammar.candidate(raw))
        }
    }

    @Test fun ambiguousFutureCannotFallThroughOrExecute() {
        for (s in listOf("熄火后暂停音乐", "停车后打开播放器", "以后上车不要播放音乐", "如果导航时打开地图", "以后每天早上五点前上车播放音乐",
            "每次蓝牙断开等八秒暂停音乐", "以后上车播放音乐并暂停音乐", "工作日下午二十五点上车提醒我回家",
            "如果手机断开就暂停音乐并打开空调", "导航时隐藏歌词并下载应用", "以后上车导航回家", "导航时不隐藏歌词")) {
            assertTrue(s, SceneGrammar.candidate(s))
            assertNull(s, SceneGrammar.parse(s))
        }
        assertNull(SceneGrammar.parse("上车播放音乐;rm -rf"))
        assertNull(SceneGrammar.parse("以后上车播放音乐和打开地图"))
    }

    @Test fun noLearningFromRepeatedEventsOnOneDayOrDifferentTime() {
        val one = HabitSample.of(monday, Commute.WORK)
        val two = HabitSample.of(monday.plusDays(1), Commute.WORK)
        val later = HabitSample.of(monday.plusDays(2).withHour(14), Commute.WORK)
        val last = monday.plusDays(4).toLocalDate()
        assertTrue(HabitModel.patterns(listOf(one, one, two, later), last).isEmpty())
        val three = HabitSample.of(monday.plusDays(2), Commute.WORK)
        val pattern = HabitModel.patterns(listOf(one, two, three, one), last).single()
        assertEquals(Habit(Commute.WORK, SceneTime(SceneDays.WEEK, 360, 540), 3), pattern)
        assertTrue(pattern.rule().outsideNavigation)
        assertEquals(setOf(SceneAction.WORK_HINT), pattern.rule().actions)
        assertEquals(one, HabitSample.decode(one.encode()))
        assertNull(HabitSample.decode("unknown"))
    }

    @Test fun noAmbiguousOrStaleSuggestion() {
        val samples = (0L..2L).map { HabitSample.of(monday.plusDays(it), Commute.HOME) }
        val others = (0L..1L).map { HabitSample.of(monday.plusDays(it), Commute.WORK) }
        val today = monday.plusDays(4).toLocalDate()
        assertTrue(HabitModel.patterns(samples + others, today).isEmpty())
        assertTrue(HabitModel.patterns(samples, today.plusDays(28)).isEmpty())
        assertTrue(HabitModel.recent(samples, LocalDate.of(2001,1,1)).isEmpty())
        assertEquals(2, HabitModel.recent(samples, monday.toLocalDate().plusDays(28)).size)
    }
}
