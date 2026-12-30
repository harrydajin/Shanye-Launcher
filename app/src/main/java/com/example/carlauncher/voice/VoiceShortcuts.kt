package com.example.carlauncher.voice

import com.example.carshared.SpokenControls

/** 只匹配完整的高频说法。复合句和单句共用同一份桌面、应用和媒体别名。 */
internal object VoiceShortcuts {
    private val prefix = Regex("^(?:能不能|能否|可不可以|麻烦你|麻烦|请你|请|帮我|给我|现在|先)+")
    private val separator = Regex("然后再|然后|之后再|之后|同时|并且|接着|再")
    private val open = Regex("(?:打开|开启|启动|进入|切换到|切到|调出|显示|查看|看看|去)(.+)")
    private val apps = setOf("应用", "应用页", "应用页面", "应用列表", "所有应用", "全部应用",
        "应用中心", "应用抽屉", "所有软件", "全部软件", "软件列表", "程序列表", "应用菜单")
    private val player = setOf("音乐", "音乐软件", "音乐播放器", "播放器", "音源", "音乐app", "音乐应用")
    private val aliases = mapOf(
        "media_pause" to setOf("暂停音乐", "把音乐暂停", "暂停播放音乐", "暂停播放", "停止播放音乐",
            "停止播放", "暂停歌曲", "把音乐停了", "停止音乐", "暂停", "暂停放歌", "音乐暂停",
            "把音乐停", "音乐停", "停歌", "停止放歌", "停下音乐", "暂停下音乐", "暂停一下音乐",
            "把歌暂停", "把歌停", "暂停这首歌", "把音乐关掉", "关闭音乐", "暂停当前播放", "停止"),
        "media_play" to setOf("播放音乐", "播放歌曲", "继续播放", "继续播放音乐", "恢复播放",
            "恢复音乐", "开始播放音乐", "开始播放", "放歌", "听歌", "播放", "继续放歌", "继续播",
            "开始放歌", "恢复播放音乐", "继续放音乐", "接着放", "接着播放", "放音乐", "放首歌", "来首歌"),
        "media_next" to setOf("下一首", "切歌", "换一首", "下一曲", "下一首歌", "换首歌", "切到下一首", "下首歌"),
        "media_previous" to setOf("上一首", "上一曲", "上一首歌", "切到上一首", "上首歌"),
        "volume_up" to setOf("调大音量", "提高音量", "音量调高", "音量调大", "声音大一点", "增大音量", "音量加大", "音量加", "调高音量", "音量调高点", "大声点", "声音大点", "把声音调大点"),
        "volume_down" to setOf("调小音量", "降低音量", "音量调低", "音量调小", "声音小一点", "减小音量", "音量减小", "音量减", "调低音量", "音量调低点", "小声点", "声音小点", "把声音调小点"),
        "mute" to setOf("静音", "打开静音", "开启静音"),
        "unmute" to setOf("解除静音", "取消静音", "恢复声音", "关闭静音", "退出静音", "关掉静音", "恢复音量"),
        "time" to setOf("几点", "几点了", "报时", "什么时间", "时间是多少")
    )

    fun action(raw: String): String? {
        val t = SpokenControls.clean(raw).removePrefix("你好小智").removePrefix("小智")
            .replaceFirst(prefix, "").removeSuffix("好不好").removeSuffix("好吗")
            .removeSuffix("一下").lowercase()
        if (VoiceIntentRules.explicitHome(t) || t in setOf("打开首页","打开主页","返回车机桌面","回到主界面")) return "home"
        val target = open.matchEntire(t)?.groupValues?.get(1) ?: t
        if (target in apps) return "show_apps"
        if (target in player) return "open_music"
        return aliases.entries.firstOrNull { t in it.value }?.key
    }

    // 只有每一步都能确定、并且互不冲突时才离线执行，绝不只执行半句。
    fun compound(raw: String): List<String>? {
        val text = SpokenControls.clean(raw)
        if (!separator.containsMatchIn(text)) return null
        val parts = separator.split(text)
        if (parts.size !in 2..3) return null
        val actions = parts.map { action(it) ?: return null }
        if (!VoiceResponse.coherent(actions)) return null
        return actions
    }

    private val changeApp = Regex("(?:不对|算了|说错了|不是这个)?(?:还是|改成|换成|我要的是|打开的是)(.{2,25})")
    private val musicName = Regex("(?:qq音乐|酷我音乐|酷狗音乐|网易云音乐|汽水音乐|咪咕音乐|酷我|酷狗|网易云)", RegexOption.IGNORE_CASE)

    /** 只解释紧接上一轮的省略句，不把历史内容自动重放成新命令。 */
    fun followUp(raw: String, previous: String?, playing: Boolean, guiding: Boolean): String? {
        val t = SpokenControls.clean(raw)
        if (guiding && t in setOf("还有多久","还要多久","多久能到","还有多远","还剩多远")) return "导航剩余"
        if (playing && t in setOf("换一个","换一首吧","换一个听听","来首别的")) return "下一首"
        if (previous == null) return null
        val last = action(previous)
        if (t in setOf("再来一点","再来点","再调一点","再调一档","再来一档")) {
            return when (last ?: VoiceIntentRules.relativeVolume(previous)?.let { if (it > 0) "volume_up" else "volume_down" }) {
                "volume_up" -> "提高音量"
                "volume_down" -> "降低音量"
                else -> null
            }
        }
        val wasOpening = last in setOf("show_apps", "open_music") ||
            open.matches(SpokenControls.clean(previous).replaceFirst(prefix, ""))
        if (!wasOpening) return null
        if (t in setOf("退出来","退回去","退出这个","回桌面")) return "回到桌面"
        val name = changeApp.matchEntire(t)?.groupValues?.get(1) ?: return null
        return if (musicName.matches(name)) "打开$name" else null
    }
}
