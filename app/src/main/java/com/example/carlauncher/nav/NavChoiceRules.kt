package com.example.carlauncher.nav

import com.example.carshared.SpokenControls as Words
import com.example.carshared.NavigationWords as NavWords

/** 编号始终指向同一批搜索结果，翻页不会改变编号。 */
internal object NavChoiceRules {
    const val CONFIRM_ROUTE = NavWords.CONFIRM_ROUTE
    enum class Action { SELECT, PRESELECT, CONFIRM_ROUTE, ROUTE, BACK, CONFIRM, PREVIEW, WAIT, CANCEL, REPEAT, NEXT, PREVIOUS, SEARCH, UNKNOWN, OTHER, REPLACE, NO_FIX, ADDRESS, COUNTDOWN, MAP }
    data class Choice(val action: Action, val index: Int = -1, val query: String = "")
    data class Place(val name: String, val address: String, val distance: Int = -1)
    private val ordinal = Regex("""(?:我说的是|不对|不是这个|改成|改为|改选|换到|换成|还是|我要|就|换|选|去|要|请|帮我|导航到|那就|选择)*(?:第)?([一二两三四五六七八九十0-9])(?:个|条|家|项|号|座|处)?(?:吧|那个|好了|就行|出发)?""")
    private val search = Regex("""(?:不对|改成|帮我|重新|再|换成)*(?:导航到|导航去|带我去|搜一下|搜索|查一下|搜|我要去|想去|改去)(.+)""")
    private val correction = Regex("""^(?:(?:不是)?第?[一二两三四五1-5]个(?:不对|错了|是|换成|改成)|(?:先)?(?:等一下|等等|别出发|不要出发)(?:我想)?(?:换成|换|选|改成)|不对换成)(.+)$""")
    private val newPlace = Regex("(?:不对|说错了|我说错了|不是这个)(?:我要去的是|我说的是|改成|换成|是|去)(.{2,50})")
    private val nearest = Regex("(?:算了|不对|不是这个|我说的是|还是|那就|请|帮我|换成|改成|换到|换|选|选择|去){0,4}(?:离我|距离我|距离)?最近(?:的)?(?:那个|那家|一个|一家)?(?:吧|好了)?")
    private val local = Regex("""^(?:这页|本页|这一页)(?:的)?(.+)$""")
    fun stopGuidance(text: String, active: Boolean): Boolean {
        val command = Words.clean(text)
        return active && NavCommands.stop(command) && !command.endsWith("路线")
    }

    fun parse(raw: String, places: List<Place>, confirming: Boolean, index: Int = -1,
              page: Int = 0, pageSize: Int = 3, routeView: Boolean = false): Choice {
        val input = Words.clean(raw)
        fun pick(i: Int) = if (i in places.indices) Choice(Action.SELECT, i) else Choice(Action.UNKNOWN)
        fun confirmed(action: Action) = Choice(if (confirming) action else Action.UNKNOWN)
        val corrected = correction.matchEntire(input)?.groupValues?.get(1)
        if (nearest.matches(corrected ?: input)) {
            if (places.isEmpty() || places.any { it.distance < 0 }) return Choice(Action.NO_FIX)
            val min = places.minOf { it.distance }
            return pick(places.indices.singleOrNull { places[it].distance == min } ?: -1)
        }
        if (Words.endsDialog(input)) return Choice(Action.CANCEL)
        if (input in Words.cancel || input in setOf("取消选点", "关闭预览", "取消预览", "取消路线预览", "退出选点") || NavCommands.stop(input)) return Choice(Action.CANCEL)
        if (com.example.carlauncher.voice.VoiceIntentRules.explicitHome(input)) return Choice(Action.REPLACE)
        if (com.example.carlauncher.voice.VoiceShortcuts.action(input) in setOf("show_apps", "open_music"))
            return Choice(Action.REPLACE)
        newPlace.matchEntire(input)?.let {
            val place = it.groupValues[1]
            ordinalIndex(place)?.let { index -> return pick(index) }
            if (!Regex("^(?:第|不|别|取消|确认|出发|返回|打开|关闭|暂停|播放|路线|方案)").containsMatchIn(place))
                return Choice(Action.SEARCH, query = place)
        }
        val focus = if (index in places.indices) index else page * pageSize
        fun previewAt(action: Action, number: String): Choice {
            val i = if (number.isBlank()) focus else ordinalIndex(number) ?: -1
            return if (i in places.indices) Choice(action, i) else Choice(Action.UNKNOWN)
        }
        // 确认路线只进入算路和核对页，重复说也不当作“确认出发”。
        // 倒数临界点迟到的“确认”不能在新打开的路线页变成出发指令。
        val confirmPreview = (!confirming || routeView) && (input == "确认" || input == "确定")
        if (input in NavWords.confirmRoute || confirmPreview) {
            return if (index in places.indices && pageSize > 0 && index / pageSize == page)
                Choice(Action.CONFIRM_ROUTE, index) else Choice(Action.UNKNOWN)
        }
        NavWords.preselect.matchEntire(input)?.let { return previewAt(Action.PRESELECT, it.groupValues[1]) }
        (NavWords.route.matchEntire(input) ?: NavWords.numberedPreview.matchEntire(input))?.let {
            return previewAt(Action.ROUTE, it.groupValues[1])
        }
        if (!confirming && input in setOf("就这个","选这个","选择这个","选中这个","就选这个")) return pick(focus)
        if (input in Words.confirm || input in setOf("就走这条", "按这条路线出发", "确认开始导航", "好出发", "就按这个导航", "现在开始导航"))
            return confirmed(Action.CONFIRM)
        if (input in Words.countdown) return confirmed(Action.COUNTDOWN)
        if (input in Words.address) return confirmed(Action.ADDRESS)
        if (input in Words.preview) return when {
            confirming -> Choice(Action.PREVIEW)
            index >= 0 && index < places.size -> Choice(Action.PRESELECT, index)
            else -> Choice(Action.UNKNOWN)
        }
        if (input in Words.map) return Choice(Action.MAP)
        if (input in Words.search) return Choice(Action.SEARCH)
        if (input in Words.next || input in Words.prev) {
            return pick(focus + if (input in Words.next) 1 else -1)
        }
        val t = corrected ?: input
        if (t in listOf("暂停","暂停计时","暂停倒计时","停止倒计时","取消倒计时","取消自动确认","先暂停","停一下","我先想想","等会儿","稍等","等会","等一会","不要确认","别确认") ||
            t.contains("等等") || t.contains("等一下") || t.contains("别出发") || t.contains("不要出发") ||
            (t.contains("先别") && !t.contains("放歌") && !t.contains("音乐"))) return Choice(Action.WAIT)
        if (t in listOf("返回","退回上一步","重选","重新选择","返回列表","换一个","不对","不是","不是这个","不去这里","不","不确认","错了")) return Choice(Action.BACK)
        local.matchEntire(t)?.let {
            val start = page * pageSize
            val end = minOf(places.size, start + pageSize)
            val word = it.groupValues[1]
            val i = if (word == "最后一个") end - 1 else start + (ordinalIndex(word) ?: -1)
            return pick(if (i in start until end) i else -1)
        }
        if (t in listOf("换一批","下一页","后面几个","还有吗","下一批")) return Choice(Action.NEXT)
        if (t in listOf("上一批","上一页","前面几个")) return Choice(Action.PREVIOUS)
        if (t in listOf("再说一遍","帮我读一下","重复","有哪些","读一下","再说一次","再读一遍","读出选项","读出候选","读一遍","念一遍","念一下","读给我听","读一下选项","都有哪些")) return Choice(Action.REPEAT)
        if (t in listOf("最后一个","选最后一个","最后那个","最后一个吧")) return pick(places.lastIndex)
        ordinalIndex(t)?.let { return pick(it) }
        search.matchEntire(t)?.let { return Choice(Action.SEARCH, query = it.groupValues[1]) }
        if (t.startsWith("不") || t.startsWith("别") || t.startsWith("第")) return Choice(Action.UNKNOWN)
        val key = t.replace(Regex("^(?:就去|我要去|我要|选择|选|去|就要|要|在)"), "").replace(Regex("(?:的那个|那个|那家|这家|的|吧)$"), "")
        if (key.length >= 2) {
            val matches = places.indices.filter { key in places[it].name || key in places[it].address }
            if (matches.isNotEmpty()) return pick(matches.singleOrNull() ?: -1)
        }
        if (listOf("回家","去公司","打开应用","打开地图","回到桌面").any { it in t }) return Choice(Action.REPLACE)
        if (t in Words.quick || com.example.carlauncher.voice.VoiceIntentRules.relativeVolume(t) != null || listOf("音乐","音量","声音","静音","上一首","下一首","天气","几点","播放","放歌","切歌","调高","调低","调大","调小","撤销","恢复刚才","夜间模式","日间模式").any { it in t }) return Choice(Action.OTHER)
        if ("打开" in t) return Choice(Action.REPLACE)
        if (places.isEmpty() && t.length in 3..50 &&
            Regex("(医院|车站|东站|西站|南站|北站|学校|公园|商场|广场|酒店|机场|超市|街|路|小区|号)$").containsMatchIn(t))
            return Choice(Action.SEARCH, query = key)
        return Choice(Action.UNKNOWN)
    }

    private fun ordinalIndex(t: String): Int? {
        val d = ordinal.matchEntire(t)?.groupValues?.get(1)?.replace("两","二") ?: return null
        return (d.toIntOrNull() ?: "零一二三四五六七八九十".indexOf(d)) - 1
    }
}
