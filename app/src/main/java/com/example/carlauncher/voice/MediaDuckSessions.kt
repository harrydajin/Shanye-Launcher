package com.example.carlauncher.voice

/**
 * 从 `dumpsys audio` 与 `dumpsys media.audio_flinger` 中挑出“正在播放音乐”的 AudioTrack session。
 *
 * 额外压低不能再用全局 session 0 的 Equalizer：那会把语音播报、导航提示和系统提示音一起压掉。
 * 这里只认同时满足以下条件的轨道：
 *  - AudioService 播放器列表里 `state:started`、`usage=USAGE_MEDIA`、`content=CONTENT_TYPE_MUSIC`；
 *  - AudioFlinger 活跃输出轨道里客户端 pid 命中，且 usage=USAGE_MEDIA(1)、content type=MUSIC(2)。
 *
 * 拿到 session 后由桌面进程针对该 session 挂 Equalizer，只衰减对应播放器，不动语音和其它音源。
 */
internal object MediaDuckSessions {

    /** `dumpsys audio` 里正在播放的音乐 App 进程 pid */
    fun startedMusicPids(audioDump: String): Set<Int> {
        val out = HashSet<Int>()
        for (raw in audioDump.lineSequence()) {
            val line = raw.trim()
            if (!line.contains("u/pid:")) continue
            if (!line.contains("state:started")) continue
            if (!line.contains("usage=USAGE_MEDIA")) continue
            if (!line.contains("content=CONTENT_TYPE_MUSIC")) continue
            val pid = PID_RE.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            out += pid
        }
        return out
    }

    /**
     * 从 AudioFlinger 轨道表中返回活跃音乐轨道的 session 集合。
     * [musicPids] 为 [startedMusicPids] 的结果；[excludePids] 用于排除桌面自家 U 盘播放器
     * （它走 MediaPlayer.setVolume，不需要重复挂效果器）。
     */
    fun activeMusicSessions(
        flingerDump: String,
        musicPids: Set<Int>,
        excludePids: Set<Int> = emptySet()
    ): Set<Int> {
        if (musicPids.isEmpty()) return emptySet()
        val out = LinkedHashSet<Int>()
        for (raw in flingerDump.lineSequence()) {
            val m = TRACK_RE.find(raw) ?: continue
            val active = m.groupValues[1]
            if (active != "yes") continue
            val client = m.groupValues[2].toIntOrNull() ?: continue
            if (client !in musicPids || client in excludePids) continue
            val session = m.groupValues[3].toIntOrNull() ?: continue
            if (session <= 0) continue
            val usage = m.groupValues[5].toIntOrNull(16) ?: continue
            val contentType = m.groupValues[6].toIntOrNull(16) ?: continue
            if (usage != 1 || contentType != 2) continue // USAGE_MEDIA / CONTENT_TYPE_MUSIC
            out += session
        }
        return out
    }

    private val PID_RE = Regex("u/pid:\\d+/(\\d+)")

    // 行样例（Type 列可省略）：
    //  666 no 5439 4017 647 P 0x401 00000001 00000003 44100 3 1 2 -inf ...
    // 捕获：active、client pid、session、ST、Usg、CT
    private val TRACK_RE = Regex(
        "^\\s+(?:[A-Za-z]+\\s+)?\\d+\\s+(yes|no)\\s+(\\d+)\\s+(\\d+)\\s+\\d+\\s+[A-Za-z]\\s+" +
            "0x[0-9a-fA-F]+\\s+[0-9a-fA-F]+\\s+[0-9a-fA-F]+\\s+\\d+\\s+([0-9a-fA-F]+)\\s+" +
            "([0-9a-fA-F]+)\\s+([0-9a-fA-F]+)\\b"
    )
}