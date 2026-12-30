package com.example.carlauncher.nav

import com.example.carshared.NavigationWords
import com.example.carshared.SpokenControls

/** “第二个”在路线页指路线，明确说“第二个地点”才能换终点。 */
internal object RouteDialogue {
    private val bare = Regex("""(?:那|就|换成|选|换|选择|看|看看|预览|走|还是|切到)*第?([一二两三四五六七八九1-9])(?:个|条|号|个方案|条路线)?(?:呢)?""")
    private val destination = Regex("""(?:换成|换|选择|选|去|改成|返回)?第?([一二两三四五1-5])个?(?:目的地|地点|地址)""")
    private fun number(s: String) = s.toIntOrNull() ?: "零一二三四五六七八九".indexOf(s.replace("两","二"))
    fun destinationIndex(text: String) = destination.matchEntire(SpokenControls.clean(text))?.let { number(it.groupValues[1]) - 1 }
    fun path(text: String, current: Int, total: Int): Int? {
        val s = SpokenControls.clean(text)
        if (s in SpokenControls.next || s == "下一条") return current + 1
        if (s in SpokenControls.prev || s == "上一条") return current - 1
        if (s in setOf("最后一条","最后一个","最后一条路线")) return total
        NavigationWords.pathNumber(s)?.let { return number(it) }
        val m = bare.matchEntire(s) ?:
            NavigationWords.route.matchEntire(s) ?: return null
        val n = m.groupValues[1].trimStart('第').take(1)
        return if (n.isBlank()) null else number(n)
    }
    fun travel(text: String) = NavigationWords.duration.matches(SpokenControls.clean(text))
    fun mileage(text: String) = SpokenControls.clean(text) in setOf(
        "多少公里","还有多少公里","全程多少公里","有多远","这个有多远","这条有多远","这条路线有多远","这条路线多少公里","这个离我多远","这条路线多远","多远")
}
