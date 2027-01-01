package com.shanoye.island

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandBubbleQueueTest {

    private fun msg(id: String, text: String = "内容", duration: Long = 4600L) =
        IslandBubbleMessage(id = id, title = "标题", message = text, durationMs = duration)

    @Test
    fun parseBubble_rejectsOversizeAndBlank() {
        assertNull(IslandJson.parseBubble("x".repeat(IslandWireLimits.MAX_BUBBLE_JSON_CHARS + 1)))
        assertNull(IslandJson.parseBubble("{}"))
        assertNull(IslandJson.parseBubble("""{"title":"  ","message":"  "}"""))
    }

    @Test
    fun parseBubble_clampsDurationAndTruncatesText() {
        val raw = JSONObject().apply {
            put("id", "boot:pkg")
            put("title", "标".repeat(100))
            put("message", "内容".repeat(300))
            put("pkg", "com.example.plugin")
            put("durationMs", 999999)
        }.toString()
        val b = IslandJson.parseBubble(raw)!!
        assertEquals("boot:pkg", b.id)
        assertEquals(IslandWireLimits.MAX_BUBBLE_TITLE_CHARS, b.title.length)
        assertEquals(IslandWireLimits.MAX_BUBBLE_MESSAGE_CHARS, b.message.length)
        assertEquals(8000L, b.durationMs)

        val short = IslandJson.parseBubble("""{"title":"t","message":"m","durationMs":1}""")!!
        assertEquals(2200L, short.durationMs)
        assertTrue(short.id.startsWith("bubble:"))
    }

    @Test
    fun queue_serializesMessagesAndAdvancesOnDismiss() {
        val q = IslandBubbleQueue()
        assertTrue(q.enqueue(msg("a")))
        assertFalse(q.enqueue(msg("b")))
        assertEquals("a", q.current()?.id)
        assertEquals(1, q.waitingCount())

        val next = q.dismissCurrent()
        assertEquals("b", next?.id)
        assertEquals("b", q.current()?.id)
        assertEquals(0, q.waitingCount())
        assertNull(q.dismissCurrent())
        assertNull(q.current())
    }

    @Test
    fun queue_replacesSameIdInPlaceAndRefreshesCurrent() {
        val q = IslandBubbleQueue()
        assertTrue(q.enqueue(msg("a", "旧")))
        assertFalse(q.enqueue(msg("b")))
        // 更新排队中的同 id 消息：不改变队首，也不重复入队
        assertFalse(q.enqueue(msg("b", "新")))
        assertEquals(2, q.size())
        assertEquals("a", q.current()?.id)
        // 更新正在展示的同 id：内容替换且通知调用方重置计时
        val updated = msg("a", "更新")
        assertTrue(q.enqueue(updated))
        assertEquals("更新", q.current()?.message)
        assertEquals(2, q.size())
        assertEquals("新", q.dismissCurrent()?.message)
    }

    @Test
    fun queue_capsSizeWithoutInterruptingCurrent() {
        val q = IslandBubbleQueue(maxSize = 3)
        q.enqueue(msg("a"))
        q.enqueue(msg("b"))
        q.enqueue(msg("c"))
        assertFalse(q.enqueue(msg("d")))
        // 当前仍为 a，丢弃最早排队的 b，保留较新的 c/d
        assertEquals("a", q.current()?.id)
        assertEquals(listOf("a", "c", "d"), q.snapshot().map { it.id })
        // 队首之外的 id 已不在队列中
        assertFalse(q.dismiss("b"))
        assertTrue(q.dismiss("c"))
        assertEquals(listOf("a", "d"), q.snapshot().map { it.id })
    }

    @Test
    fun queue_ordersWaitingByPriorityAndPreemptsLowerCurrent() {
        val q = IslandBubbleQueue()
        assertTrue(q.enqueue(msg("a").copy(priority = 1)))
        assertFalse(q.enqueue(msg("b").copy(priority = 1)))
        // 高优先级消息抢占当前展示，返回 true 通知上层重置计时
        assertTrue(q.enqueue(msg("c").copy(priority = 3)))
        // 高优先级抢占队首，原队首回到等待区
        assertEquals("c", q.current()?.id)
        assertEquals(listOf("c", "a", "b"), q.snapshot().map { it.id })
        // 低优先级新消息排在等待末尾，不影响当前
        assertFalse(q.enqueue(msg("d").copy(priority = 0)))
        assertEquals(listOf("c", "a", "b", "d"), q.snapshot().map { it.id })
        // 同高优先级先来先展示；队列上限 4 条，满员时淘汰等待区最低优先级的 d
        assertFalse(q.enqueue(msg("e").copy(priority = 3)))
        assertEquals(listOf("c", "e", "a", "b"), q.snapshot().map { it.id })
    }

    @Test
    fun queue_boundedEvictsLowestPriorityWaitingFirst() {
        val q = IslandBubbleQueue(maxSize = 3)
        q.enqueue(msg("a").copy(priority = 3))
        q.enqueue(msg("b").copy(priority = 0))
        q.enqueue(msg("c").copy(priority = 1))
        // 满了以后进入更高优先级消息，先淘汰等待区里优先级最低的 b
        assertFalse(q.enqueue(msg("d").copy(priority = 2)))
        assertEquals("a", q.current()?.id)
        assertEquals(listOf("a", "d", "c"), q.snapshot().map { it.id })
    }

    @Test
    fun staleAndOutrankedMessagesDoNotObscureCurrent() {
        val q = IslandBubbleQueue(2)
        q.enqueue(msg("a").copy(priority=2,createdAt=50000))
        q.enqueue(msg("b").copy(priority=1,createdAt=50000))
        q.enqueue(msg("spam"))
        assertEquals(listOf("a","b"),q.snapshot().map { it.id })
        assertTrue(q.enqueue(msg("b").copy(priority=3,createdAt=40000)))
        assertEquals("b",q.current()?.id)
        assertEquals("a",q.discardExpired(75000)?.id)
        assertNull(q.discardExpired(90000))
    }

    @Test
    fun parseBubble_clampsPriority() {
        val high = IslandJson.parseBubble("""{"title":"水温偏高","message":"冷却液 106°C","priority":99}""")!!
        val normal = IslandJson.parseBubble("""{"title":"提示","message":"内容","priority":-2}""")!!
        assertEquals(3, high.priority)
        assertEquals(0, normal.priority)
    }
}