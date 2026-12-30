package com.example.carlauncher.music.lyric

import android.util.Base64
import com.example.carlauncher.data.LyricLine
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * 酷狗 .krc 歌词解码。
 *
 * 酷狗车机版把歌词缓存在自己沙盒里，文件名就是歌曲 id：
 * `/sdcard/Android/data/com.kugou.android.auto/files/lyric/<mediaId>-0.krc`
 * 而它在 MediaSession 里正好把 MEDIA_ID 设成了同一个歌曲 id —— 两边能对上号。
 *
 * 文件结构：前 4 字节是 "krc1" 标识，之后整段用固定 16 字节密钥异或，
 * 异或完就是一段标准 zlib 流。解出来是纯文本，行级时间标签形如
 * `[起始ms,时长ms]<偏移,时长,0>字<偏移,时长,0>字…`，逐字带时间，
 * 做卡拉 OK 高亮也够用。
 *
 * 这里只取"行级"时间做滚动歌词；逐字时间先留着不动，界面上还没用到。
 */
object Krc {

    /** 固定密钥，所有版本的酷狗车机版都是这一串 */
    private val KEY = byteArrayOf(
        0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47,
        0x51, 0x36, 0x31, 0x2d, 0xce.toByte(), 0xd2.toByte(), 0x6e, 0x69
    )

    private val LINE_TAG = Regex("^\\[(\\d+),(\\d+)]")
    private val WORD_TAG = Regex("<\\d+,\\d+,\\d+>")

    private const val LANG_PREFIX = "[language:"

    /**
     * 解码成歌词行。失败返回空表 —— 歌词是锦上添花，解不出来就当没有，
     * 绝不能让一条坏文件把整首歌的界面拖垮。
     */
    fun parse(raw: ByteArray): List<LyricLine> {
        val text = runCatching { decode(raw) }.getOrNull() ?: return emptyList()
        if (text.isBlank()) return emptyList()

        // 先把时间轴和正文按顺序收起来，译文再按同一个序号贴上去。
        // 不能边解析边过滤空行 —— 空行占着序号，一跳过后面全体错位。
        val times = ArrayList<Long>(64)
        val bodies = ArrayList<String>(64)
        var translations: List<String>? = null

        text.lineSequence().forEach { line ->
            if (line.startsWith(LANG_PREFIX)) {
                if (translations == null) translations = decodeTranslation(line)
            } else {
                val m = LINE_TAG.find(line) ?: return@forEach
                val at = m.groupValues[1].toLongOrNull() ?: return@forEach
                // 去掉行首 [start,dur] 和行内逐字标签，剩下就是要显示的字
                val body = WORD_TAG.replace(line.substring(m.range.last + 1), "").trim()
                times.add(at)
                bodies.add(body)
            }
        }

        val out = ArrayList<LyricLine>(times.size)
        for (i in times.indices) {
            val body = bodies[i]
            // 空行、纯伴奏标记不显示，但序号照常往前走
            if (body.isEmpty() || body == "//" || body == " ") continue
            val tr = translations?.getOrNull(i)?.let { clean(it, body) }
            out.add(LyricLine(times[i], body, tr))
        }
        out.sortBy { it.at }
        return out.distinctBy { it.at to it.text }
    }

    /**
     * 解出译文数组。结构是
     * `{"content":[{"lyricContent":[["第1行"],["第2行"],…]}]}`，
     * 每一项自己是若干片段拼起来的一行，序号与带时间标签的歌词一一对应。
     */
    private fun decodeTranslation(line: String): List<String>? = runCatching {
        val b64 = line.removePrefix(LANG_PREFIX).trim().trimEnd(']')
        val json = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
        val arr = JSONObject(json)
            .optJSONArray("content")
            ?.optJSONObject(0)
            ?.optJSONArray("lyricContent")
            ?: return null

        val list = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val seg = arr.optJSONArray(i)
            val sb = StringBuilder()
            if (seg != null) {
                for (j in 0 until seg.length()) sb.append(seg.optString(j))
            }
            list.add(sb.toString())
        }
        list
    }.getOrNull()

    /** 过滤占位文案：署名行、空行、与原文完全相同的行（重复显示没意义） */
    private fun clean(translation: String, original: String): String? {
        val s = translation.trim()
        if (s.isEmpty()) return null
        if (s == original) return null
        if (s.contains("歌词翻译") || s.contains("翻译由")) return null
        return s
    }

    /** 只做解密 + 解压，返回 krc 原文 */
    private fun decode(raw: ByteArray): String {
        if (raw.size <= 4) return ""
        val n = raw.size - 4
        val plain = ByteArray(n)
        for (i in 0 until n) {
            plain[i] = (raw[i + 4].toInt() xor KEY[i % KEY.size].toInt()).toByte()
        }
        val inflater = Inflater()
        inflater.setInput(plain)
        val buf = ByteArray(16 * 1024)
        val out = ByteArrayOutputStream(n * 4)
        try {
            while (!inflater.finished()) {
                val len = inflater.inflate(buf)
                if (len == 0) {
                    // 数据不完整或已到底，别死循环
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buf, 0, len)
                }
            }
        } finally {
            inflater.end()
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}
