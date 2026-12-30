package com.example.carlauncher.music.lyric

import com.example.carlauncher.data.LyricLine

/**
 * 标准 LRC 解析。
 *
 * QQ 音乐、网易云会话、以及联网兜底拿到的都是这种格式，翻译另给一份同样带
 * 时间轴的 LRC，所以这里除了切行，还要会把译文并回正文。
 */
object Lrc {

    /** `[mm:ss]` / `[mm:ss.xx]` / `[mm:ss:xx]`，毫秒位 1~3 位都见过 */
    private val TAG = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")

    /**
     * 制作人员名单。网易云的 LRC 开头常有一串"作词 : xx / 作曲 : xx"，
     * 逐行滚出来很难看，而且第一句永远是名单不是歌词，直接跳过。
     */
    private val CREDIT = Regex(
        "^\\s*(作词|作曲|编曲|制作人|出品|监制|混音|母带|和声|录音|吉他|贝斯|鼓|键盘|" +
            "弦乐|OP|SP|发行|策划|统筹|视觉|封面|词|曲|Producer|Composer|Arranger)\\s*[:：]",
        RegexOption.IGNORE_CASE
    )

    /** 纯音乐占位，没有歌词可显示 */
    private val INSTRUMENTAL = Regex("^\\s*纯音乐[，,].*")

    fun parse(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<LyricLine>()
        raw.lineSequence().forEach { line ->
            val tags = TAG.findAll(line).toList()
            if (tags.isEmpty()) return@forEach
            val text = line.replace(TAG, "").trim()
            // 纯时间标记（间奏）不占一行，界面按"这一句还没唱"处理
            if (text.isEmpty()) return@forEach
            if (CREDIT.containsMatchIn(text) || INSTRUMENTAL.containsMatchIn(text)) return@forEach
            tags.forEach { m ->
                out.add(LyricLine(at(m), text))
            }
        }
        out.sortBy { it.at }
        // 有的 App 会把同一行塞两遍
        return out.distinctBy { it.at to it.text }
    }


    private fun at(m: MatchResult): Long {
        val min = m.groupValues[1].toLongOrNull() ?: 0L
        val sec = m.groupValues[2].toLongOrNull() ?: 0L
        val fracRaw = m.groupValues[3]
        val frac = when (fracRaw.length) {
            0 -> 0L
            1 -> fracRaw.toLongOrNull()?.times(100) ?: 0L
            2 -> fracRaw.toLongOrNull()?.times(10) ?: 0L
            else -> fracRaw.take(3).toLongOrNull() ?: 0L
        }
        return min * 60_000 + sec * 1000 + frac
    }

    /**
     * 没有时间轴的歌词（"纯文本 LRC"，网易云上不少翻唱/网络歌曲是这样）。
     *
     * 按行数把整首时长均分，唱到哪一句按时间近似推。准不到字，但比整页
     * 一句不显示强，而且滚动、高亮、译文三样都能正常工作。
     */
    fun plain(raw: String, durationMs: Long): List<LyricLine> {
        val texts = raw.lineSequence()
            .map { it.replace(TAG, "").trim() }
            .filter { it.isNotEmpty() && !CREDIT.containsMatchIn(it) && !INSTRUMENTAL.containsMatchIn(it) }
            .toList()
        if (texts.isEmpty()) return emptyList()
        val total = if (durationMs > 0) durationMs else texts.size * 4000L
        val step = (total * 0.94 / texts.size).toLong().coerceAtLeast(1200L)
        return texts.mapIndexed { i, t -> LyricLine(i * step, t) }
    }

    /**
     * 把译文按时间轴并到正文上。
     *
     * 两边的行数常常对不上（网易云的译文会把纯音乐行也丢掉），所以先按时间找，
     * 找不到再按序号配；时间差超过 0.7 秒就当中英不同步，宁可不要译文，
     * 也不要把上一句的翻译挂在下一句下面。
     */
    fun merge(main: List<LyricLine>, trans: List<LyricLine>): List<LyricLine> {
        if (main.isEmpty() || trans.isEmpty()) return main
        val sameCount = trans.size == main.size
        return main.mapIndexed { i, line ->
            val t = when {
                sameCount && kotlin.math.abs(trans[i].at - line.at) <= 900 -> trans[i].text
                else -> trans.firstOrNull { kotlin.math.abs(it.at - line.at) <= 700 }?.text
            }
            if (t.isNullOrBlank() || t == line.text) line else line.copy(translation = t)
        }
    }
}
