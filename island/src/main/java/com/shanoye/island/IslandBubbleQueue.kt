package com.shanoye.island

/**
 * 灵动岛气泡提示队列（纯逻辑，便于 JVM 单测）。
 *
 * - 同 id 的消息原位替换并刷新计时，不重复堆叠；
 * - 一次只展示队首一条；高优先级消息可以插队到当前消息之前；
 * - 队列有上限，超出时优先丢弃优先级最低、排队最久的消息，保留当前正在展示的一条；
 * - 手动关闭或到点只移除队首，然后自动展示下一条。
 */
class IslandBubbleQueue(
    private val maxSize: Int = IslandWireLimits.MAX_BUBBLE_QUEUE
) {
    private val items = ArrayDeque<IslandBubbleMessage>()

    /** 入队；返回 true 表示当前展示的消息发生变化（新消息上屏、抢占或被同 id 更新） */
    fun enqueue(msg: IslandBubbleMessage): Boolean {
        val existing = items.indexOfFirst { it.id == msg.id }
        if (existing >= 0) {
            items.removeAt(existing)
            // 同 id 原位替换：不改变其他排队项，也不因为重复上报反复抢占队首
            items.add(existing.coerceAtMost(items.size), msg)
            return existing == 0
        }
        if (items.size >= maxSize.coerceAtLeast(1)) {
            if (items.size <= 1) return false
            // 丢弃等待区里优先级最低的最早一条；同优先级仍维持原来的丢弃最早排队策略
            var victim = 1
            for (i in 2 until items.size) {
                if (items[i].priority < items[victim].priority) victim = i
            }
            items.removeAt(victim)
        }
        if (items.isEmpty()) {
            items.addLast(msg)
            return true
        }
        if (msg.priority > items.first().priority) {
            items.addFirst(msg)
            return true
        }
        // 插到所有优先级不低于自己的等待项之后，同优先级保持先来先展示
        var idx = items.size
        for (i in 1 until items.size) {
            if (items[i].priority < msg.priority) {
                idx = i
                break
            }
        }
        items.add(idx, msg)
        return false
    }

    fun current(): IslandBubbleMessage? = items.firstOrNull()

    /** 关闭当前气泡并返回新的队首；队列为空时返回 null */
    fun dismissCurrent(): IslandBubbleMessage? {
        if (items.isNotEmpty()) items.removeFirst()
        return current()
    }

    fun dismiss(id: String): Boolean {
        val idx = items.indexOfFirst { it.id == id }
        if (idx < 0) return false
        items.removeAt(idx)
        return true
    }

    fun size(): Int = items.size

    /** 当前气泡后面还排着几条 */
    fun waitingCount(): Int = (items.size - 1).coerceAtLeast(0)

    fun clear() = items.clear()

    fun snapshot(): List<IslandBubbleMessage> = items.toList()
}