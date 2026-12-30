package com.example.carlauncher.voice

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ConversationTest {
    private var clock = 0L
    private val memory = Conversation { clock }
    private fun history() = memory.recent(1)

    @Test fun boundedPerTurnEvenIfTheConversationNeverStops() {
        repeat(7) { memory.add(1, "问题$it", "回答$it"); clock += 10_000 }
        assertEquals((1..6).map { "问题$it" }, history().map { it.user })
        clock = 190_000
        assertEquals("问题2", history().first().user)
        clock = 240_000
        assertTrue(history().isEmpty())
    }

    @Test fun clearAndAccountChangesForgetOldTurns() {
        memory.add(1,"问","答")
        assertTrue(memory.recent(2).isEmpty())
        assertTrue(history().isEmpty())
        memory.add(1,"问","答")
        memory.clear()
        assertTrue(history().isEmpty())
    }

    @Test fun invalidOrSensitiveTurnsAreNotRetained() {
        listOf("验证码123456","密码","歌词", "13812345678", "  ").forEach { memory.add(1, it, "答") }
        memory.add(1,"问","")
        assertTrue(history().isEmpty())
        memory.add(1, "推荐\n景点", "珏山和皇城相府", listOf("珏山","别的地方","珏山","皇城相府"))
        assertEquals(listOf("珏山","皇城相府"), history().single().places)
        assertEquals("推荐 景点", history().single().user)
    }

    @Test fun serializesCurrentQuestionOnlyOnceWithNoModelOrActionRecords() {
        memory.add(1, "你推荐哪儿", "可以去珏山")
        val json = JSONObject(Conversation.payload("它在哪", history(), mapOf("volume" to 14, "choices" to listOf("珏山")), "brief").decodeToString())
        assertEquals("它在哪",json.getString("text"))
        val ctx = json.getJSONObject("context")
        val turn = ctx.getJSONArray("history").getJSONObject(0)
        assertEquals(2, turn.length())
        assertEquals("可以去珏山",turn.getString("assistant"))
        assertEquals("brief",ctx.getString("style"))
        assertEquals("珏山",ctx.getJSONObject("state").getJSONArray("choices").getString(0))
    }

    @Test fun dropsOldestWholePairsToKeepUtf8BodyUnder4K() {
        repeat(6) { memory.add(1, "问".repeat(240), "答".repeat(119) + it) }
        val bytes = Conversation.payload("新".repeat(240),history(), mapOf("route" to "路".repeat(120)), null)
        assertTrue(bytes.size <= 4096)
        val turns = JSONObject(bytes.decodeToString()).getJSONObject("context").getJSONArray("history")
        assertTrue(turns.length() in 1..5)
        assertTrue(turns.getJSONObject(turns.length()-1).getString("assistant").endsWith("5"))
    }

    @Test fun explicitControlDoesNotSwallowNormalQuestions() {
        assertEquals(FollowUp.Control.RESET, FollowUp.control("小野，清空对话。"))
        assertEquals(FollowUp.Control.DISABLE, FollowUp.control("关闭对话记忆"))
        assertEquals(FollowUp.Control.BRIEF, FollowUp.control("以后回答简短一点"))
        assertNull(FollowUp.control("怎么清空对话"))
        assertNull(FollowUp.control("我不想清空对话"))
    }

    @Test fun referencesNeverBecomeLiteralDestinations() {
        listOf("去那里","就去那儿吧","那就去那儿吧","导航到刚才说的第二个","去第一个","导航到你推荐的地方","带我去最后一个").forEach {
            assertTrue(it, FollowUp.referentialTrip(it))
        }
        listOf("导航到人民医院","第一个","先别去那里","去那里要多久","第二个多远").forEach {
            assertFalse(it, FollowUp.referentialTrip(it))
        }
        assertEquals(1, FollowUp.ordinal("那第二个呢"))
        assertTrue(FollowUp.isQuestionForCloud("去那里好玩吗"))
        assertTrue(FollowUp.isQuestionForCloud("我刚才让你暂停音乐了吗"))
        assertFalse(FollowUp.isQuestionForCloud("停止播放音乐"))
    }

    @Test fun distanceQuestionDoesNotRebindUnrelatedPlace() {
        listOf("哪个近一点","哪一个离我最近","那第一个距离我多远","第二个有多远","这几个哪个更近").forEach {
            assertTrue(it,FollowUp.distanceQuestion(it))
            assertTrue(it,FollowUp.distanceReference(it))
        }
        assertFalse(FollowUp.distanceReference("上海离北京多远"))
        assertFalse(FollowUp.distanceQuestion("去第二个"))
    }

    @Test fun oldOrUnrelatedActionsAreNotAuthorized() {
        memory.add(1, "暂停音乐", "已暂停")
        for (t in listOf("好","继续说","为什么","再讲讲","那个呢","明天呢","打开的话会怎样","调大是什么意思","刚才暂停音乐了吗","那就去第一个")) {
            for (action in listOf("volume_up","volume_down","media_pause","media_play","open_app","navigate","navigate_home","mute"))
                assertFalse("$t $action", FollowUp.permitted(t,action,"旧地点",history()))
        }
        assertTrue(FollowUp.permitted("先暂停音乐然后导航到晋城","media_pause",null,history()))
        assertTrue(FollowUp.permitted("先暂停音乐然后导航到晋城","navigate","晋城",history()))
        assertFalse(FollowUp.permitted("先暂停音乐然后导航到晋城","media_play",null,history()))
    }

    @Test fun shortPlaceListsSurviveMissingModelMetadata() {
        val places = listOf("皇城相府","珏山")
        assertEquals(places, FollowUp.mentionedPlaces("晋城两个景点", "皇城相府、珏山。", emptyList(), emptyList()))
        assertEquals(listOf("珏山"), FollowUp.mentionedPlaces("第二个有什么特色？","珏山以双峰闻名。",emptyList(),places))
        assertTrue(FollowUp.mentionedPlaces("讲个笑话","番茄、土豆。",emptyList(),places).isEmpty())
        assertTrue(FollowUp.mentionedPlaces("景点推荐","这里有两个景点，分别是珏山和皇城相府。",emptyList(),emptyList()).isEmpty())
        assertEquals(listOf("颐和园","和谐广场"), FollowUp.mentionedPlaces("两个景点","颐和园、和谐广场。",emptyList(),emptyList()))
        assertFalse(FollowUp.isQuestionForCloud("现在播放的是什么歌"))
    }

    @Test fun contextualNavigationRequiresGroundedTarget() {
        assertFalse(FollowUp.permitted("那就去那儿吧","navigate","上海",history()))
        memory.add(1,"晋城有什么景点","可以去珏山")
        assertTrue(FollowUp.permitted("那就去那儿吧","navigate","珏山",history()))
        assertFalse(FollowUp.permitted("那就去那儿吧","navigate","那里",history()))
        assertFalse(FollowUp.permitted("那就去那儿吧","navigate_home",null,history()))
        memory.add(1,"讲个笑话","笑话")
        assertFalse(FollowUp.permitted("那就去那儿吧","navigate","珏山",history()))
    }
}
