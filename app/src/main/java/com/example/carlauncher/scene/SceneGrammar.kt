package com.example.carlauncher.scene

/** Recognize future requests before immediate media/navigation shortcuts. Parse every meaningful token. */
internal object SceneGrammar {
    private val punctuation = Regex("""[\s，,。.!！?？、；;：“”「」]+""")
    fun clean(raw: String) = raw.replace(punctuation, "").removePrefix("小野").removePrefix("请")
    private val future = Regex("以后|今后|每次|每当|每天|每日|工作日|周末|如果|只要|一旦|自动化|场景助手|场景规则|创建场景|添加场景|设置场景|新建场景|删除场景|上车|起步时|行程结束|休眠后|亮屏后|开机后|开机时|蓝牙.{0,5}(断开|连接).*(后|就|时|等|再)|导航(的时候|时|期间|结束后|开始后|过程中|一开始)|开始导航(时|后|就)|断开后|每晚|早上.{0,4}自动|到点自动|[点秒分]后|[点秒分]以后")
    private val operation = Regex("播放|放歌|听歌|歌词|音乐|播放器|壁纸|暂停|提醒|收起|打开|自动|续播|语音|音量|亮度|导航到|回家|去公司|静音|换歌|空调|关闭|恢复|启动|执行")
    private val eventWords = Regex("开机|亮屏|唤醒屏幕|蓝牙|手机连接|手机断开|行驶|上车|起步|行程结束|导航(时|的时候|期间|结束|开始|过程中)|开始导航|结束导航")
    fun ignitionRequest(t: String) = Regex("熄火|点火|拔钥匙|断电|停车后|停车时|挂[ＰPp]挡|[Aa][Cc][Cc]断开").containsMatchIn(t) &&
        operation.containsMatchIn(t)
    fun candidate(t: String) = ignitionRequest(t) || "自动化" in t || "场景规则" in t || "场景助手" in t ||
        Regex("(创建|添加|设置|新建|删除|取消|修改)场景").containsMatchIn(t) ||
        future.containsMatchIn(t) && operation.containsMatchIn(t) ||
        eventWords.containsMatchIn(t) && operation.containsMatchIn(t) &&
            Regex("就|自动|之后|一连|一断|的时候|时把|后再|等.{1,4}秒|断开.*暂停|连接.*播放|导航.*歌词").containsMatchIn(t)

    private val triggerWords = listOf(
        "手机蓝牙断开" to SceneEvent.DISCONNECT, "蓝牙断开连接" to SceneEvent.DISCONNECT,
        "手机断开连接" to SceneEvent.DISCONNECT, "蓝牙断开" to SceneEvent.DISCONNECT,
        "手机断开" to SceneEvent.DISCONNECT, "断开蓝牙" to SceneEvent.DISCONNECT,
        "手机蓝牙连接成功" to SceneEvent.CONNECT, "手机蓝牙连接" to SceneEvent.CONNECT,
        "蓝牙连上手机" to SceneEvent.CONNECT, "手机连接蓝牙" to SceneEvent.CONNECT,
        "连接手机蓝牙" to SceneEvent.CONNECT, "手机连上蓝牙" to SceneEvent.CONNECT,
        "蓝牙连接" to SceneEvent.CONNECT, "蓝牙连上" to SceneEvent.CONNECT, "手机连接" to SceneEvent.CONNECT,
        "手机连上" to SceneEvent.CONNECT, "连接蓝牙" to SceneEvent.CONNECT,
        "导航结束" to SceneEvent.NAV_END, "结束导航" to SceneEvent.NAV_END,
        "开始导航" to SceneEvent.NAV_START, "导航开始" to SceneEvent.NAV_START,
        "导航过程中" to SceneEvent.NAV_START, "导航期间" to SceneEvent.NAV_START,
        "导航的时候" to SceneEvent.NAV_START, "导航时" to SceneEvent.NAV_START,
        "启动桌面" to SceneEvent.BOOT, "开机" to SceneEvent.BOOT, "休眠后亮屏" to SceneEvent.WAKE,
        "亮屏" to SceneEvent.WAKE, "上车" to SceneEvent.BOARD,
        "开始行驶" to SceneEvent.DEPART, "起步" to SceneEvent.DEPART, "行程结束" to SceneEvent.TRIP_END,
        "行驶后长停" to SceneEvent.TRIP_END
    )
    private val actions = listOf(
        "提醒我导航回家" to SceneAction.HOME_HINT, "提醒导航回家" to SceneAction.HOME_HINT,
        "提醒我回家" to SceneAction.HOME_HINT, "提醒回家" to SceneAction.HOME_HINT,
        "提醒我导航去公司" to SceneAction.WORK_HINT, "提醒我去公司" to SceneAction.WORK_HINT, "提醒去公司" to SceneAction.WORK_HINT,
        "按需续播" to SceneAction.RESTORE, "恢复之前的音乐" to SceneAction.RESTORE,
        "继续播放音乐" to SceneAction.RESUME, "恢复播放音乐" to SceneAction.RESUME,
        "暂停播放音乐" to SceneAction.PAUSE, "停止播放音乐" to SceneAction.PAUSE, "暂停音乐" to SceneAction.PAUSE,
        "暂停播放" to SceneAction.PAUSE, "把音乐暂停" to SceneAction.PAUSE, "播放音乐" to SceneAction.RESUME,
        "继续音乐" to SceneAction.RESUME, "继续播放" to SceneAction.RESUME, "放音乐" to SceneAction.RESUME, "放歌" to SceneAction.RESUME,
        "收起灵动岛" to SceneAction.COLLAPSE, "把灵动岛收起" to SceneAction.COLLAPSE,
        "隐藏歌词" to SceneAction.LYRICS_OFF, "把歌词关掉" to SceneAction.LYRICS_OFF,
        "关掉歌词" to SceneAction.LYRICS_OFF, "关闭歌词" to SceneAction.LYRICS_OFF, "把歌词隐藏" to SceneAction.LYRICS_OFF,
        "打开歌词" to SceneAction.LYRICS_ON, "显示歌词" to SceneAction.LYRICS_ON,
        "下一张壁纸" to SceneAction.NEXT_WALL, "换一张壁纸" to SceneAction.NEXT_WALL, "上一张壁纸" to SceneAction.PREV_WALL,
        "打开地图" to SceneAction.OPEN_MAP, "打开播放器" to SceneAction.OPEN_MUSIC
    ).sortedByDescending { it.first.length }
    private val number = "[零〇一二两三四五六七八九十0-9]{1,3}"
    private val clock = Regex("($number)点(半|(?:$number)分)?")
    private val delay = Regex("(?:等|等待|延时|延迟|过)?($number)秒(?:钟)?(?:后)?")
    private val parts = listOf("早上", "早晨", "上午", "中午", "下午", "傍晚", "晚上", "夜间", "凌晨")
    private val days = mapOf("工作日" to SceneDays.WEEK, "周一至周五" to SceneDays.WEEK, "周末" to SceneDays.WEEKEND,
        "每天" to SceneDays.DAILY, "每日" to SceneDays.DAILY)
    private fun int(raw: String): Int? {
        raw.toIntOrNull()?.let { return it }
        val s = raw.replace('两','二').replace('〇','零')
        val digits = "零一二三四五六七八九"
        if ('十' !in s) return s.map { digits.indexOf(it).takeIf { n -> n >= 0 } ?: return null }.joinToString("").toIntOrNull()
        if (!s.matches(Regex("[一二三四五]?十[一二三四五六七八九]?"))) return null
        return (s.substringBefore("十").firstOrNull()?.let { digits.indexOf(it) } ?: 1) * 10 +
            (s.substringAfter("十").firstOrNull()?.let { digits.indexOf(it) } ?: 0)
    }

    private data class Parsed(val time: SceneTime, val rest: String)
    private fun time(raw: String, previous: SceneTime? = null): Parsed? {
        var t = raw
        val day = days.keys.singleOrNull { it in t }
        if (day != null) t = t.replaceFirst(day, "")
        val part = parts.singleOrNull { it in t }
        if (part != null) t = t.replaceFirst(part, "")
        val range = day?.let { days[it] } ?: previous?.days ?: SceneDays.DAILY
        val match = clock.find(t)
        if (match != null) {
            val h = int(match.groupValues[1])?.takeIf { it in 0..23 } ?: return null
            val minute = when (val text = match.groupValues[2]) {
                "" -> 0
                "半" -> 30
                else -> int(text.removeSuffix("分"))?.takeIf { it in 0..59 } ?: return null
            }
            val pm = part in listOf("下午", "傍晚", "晚上", "夜间", "中午") || part == null && (previous?.start ?: 0) >= 720
            val hour = when {
                part == "凌晨" && h == 12 -> 0
                h in 1..11 && pm -> h + 12
                h > 12 && part in listOf("凌晨", "早上", "上午", "早晨") -> return null
                else -> h
            }
            val from = hour * 60 + minute
            t = t.replaceFirst(match.value, "").replaceFirst("以后","").replaceFirst("之后","").replaceFirst("后","")
            if ("前" in t || "之前" in t) return null
            return Parsed(SceneTime(range, from, previous?.end?.takeIf { it != from } ?: 1440), t)
        }
        val window = when (part) {
            "早上", "早晨", "上午" -> SceneTime.morning
            "下午" -> SceneTime(start = 720, end = 1080)
            "中午" -> SceneTime(start = 660, end = 840)
            "傍晚", "晚上", "夜间" -> SceneTime.night
            "凌晨" -> SceneTime(start = 0, end = 360)
            else -> previous ?: SceneTime.ALL
        }
        return Parsed(window.copy(days = range), t)
    }

    fun adjust(t: String, previous: SceneRule): SceneRule? {
        val rest = t.removePrefix("把").removePrefix("刚才的").removePrefix("这条").removePrefix("时间").removePrefix("改成").removePrefix("改为")
        if (rest == t || rest.isBlank()) return null
        delay.matchEntire(rest)?.let {
            val d = int(it.groupValues[1])?.takeIf { n -> n in SceneRule.delays } ?: return null
            return previous.copy(delaySeconds = d)
        }
        val parsed = time(rest, previous.time) ?: return null
        if (parsed.rest.isNotEmpty()) return null
        return previous.copy(time = parsed.time)
    }

    data class Proposal(val event: SceneEvent, val rule: SceneRule)
    private val filler = Regex("帮我|给我|为我|就|自动|的时候|之后|以后|每次|每当|如果|只要|一旦|同时|并且|然后|今后|再|和|并|了|时|后|都|请")
    fun parse(raw: String): Proposal? {
        if (raw.length > 96) return null
        var t = clean(raw).replace(Regex("^(?:帮我)?(?:创建|设置|添加|新建)(?:一个)?(?:自动化|场景规则|场景)"), "")
        val restore = Regex("(?:导航)?结束(?:导航)?(?:后|时)?(?:自动)?恢复(?:原设置|原状|播放)?$").find(t)
        if (restore != null) t = t.removeSuffix(restore.value)
        val requiresPhone = "手机已连接" in t || "手机连接着" in t
        val outside = "未在导航" in t || "没有导航" in t
        t = t.replace("手机已连接","").replace("手机连接着","").replace("未在导航","").replace("没有导航","")
        val (window, left) = time(t) ?: return null
        t = left
        val trigger = triggerWords.firstOrNull { it.first in t } ?: return null
        val event = trigger.second
        t = t.replaceFirst("一" + trigger.first, trigger.first).replaceFirst(trigger.first, "")
        val seconds = delay.find(t)?.let {
            t = t.replaceFirst(it.value, "")
            int(it.groupValues[1])?.takeIf { n -> n in SceneRule.delays } ?: return null
        } ?: 0
        val selected = linkedSetOf<SceneAction>()
        for ((word, action) in actions) {
            if (word !in t) continue
            if (!event.accepts(action) || selected.any { it.group == action.group }) return null
            selected.add(action)
            t = t.replaceFirst(word, "")
        }
        if (selected.isEmpty() || filler.replace(t, "").isNotEmpty()) return null
        val rule = SceneRule(true, selected, seconds, requiresPhone, outside, restore != null, window)
        if (rule.restoreTrip && !rule.reversible || event.normalize(rule) != rule) return null
        return Proposal(event, rule)
    }
}
