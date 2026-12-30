package com.example.carlauncher.nav

internal enum class NavMic {
    IDLE, REQUESTED, STARTING, LISTENING, REPLY, UNAVAILABLE;

    // BEGIN 先于录音器启动，只有本轮的实际音频回调才能进入 LISTENING。
    fun onAudio() = if (this == STARTING) LISTENING else this
    fun onEnd() = when (this) {
        REPLY, UNAVAILABLE -> this
        REQUESTED, STARTING -> UNAVAILABLE
        else -> IDLE
    }
}

internal object NavPickText {
    fun voice(mic: NavMic, confirm: Boolean, count: Boolean): String = when {
        count && mic != NavMic.LISTENING -> "倒计时中，点暂停可停止"
        count -> "正在听，说“等等”可暂停"
        mic == NavMic.REQUESTED || mic == NavMic.STARTING -> "正在打开麦克风…"
        mic == NavMic.UNAVAILABLE -> "语音暂不可用，点此重试"
        mic == NavMic.REPLY -> if (confirm) "播报中，也可手动确认" else "播报中，可点按切换地点"
        mic == NavMic.LISTENING -> if (confirm) "正在听，说“确认出发”或“重选”" else "正在听，说编号或“确认路线”"
        confirm -> "点此说“确认出发”或“重选”"
        else -> "点此说编号或“确认路线”"
    }

    /** 只省略本页相同的省市前缀，跨城市查询保留城市名。 */
    fun commonArea(addresses: List<String>): String {
        if (addresses.size < 2) return ""
        val prefix = Regex("""^(?:[^省市区县]{2,8}省)?[^省市区县]{2,8}市""")
            .find(addresses.first())?.value ?: return ""
        return if (addresses.all { it.startsWith(prefix) && it.length > prefix.length + 2 }) prefix else ""
    }

    fun suffixStart(query: String, name: String): Int? {
        if (query.length < 2 || !name.startsWith(query)) return null
        val start = name.indexOfFirstAfter(query.length)
        return start.takeIf { it < name.length }
    }

    private fun String.indexOfFirstAfter(offset: Int): Int {
        var i = offset
        while (i < length && this[i] in " ·-—（(") i++
        return i
    }

    fun distance(meters: Int): String = when {
        meters <= 0 -> ""
        meters < 1000 -> "约$meters 米  "
        else -> "约" + String.format(java.util.Locale.ROOT, "%.1f", meters / 1000.0) + " 公里  "
    }
}
