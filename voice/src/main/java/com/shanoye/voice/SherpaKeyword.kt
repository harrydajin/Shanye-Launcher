package com.shanoye.voice

import android.content.Context
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * 把中文唤醒词转成 sherpa-onnx KWS 需要的 ppinyin token 串。
 *
 * 数据来源：
 *  - mozillazg/phrase-pinyin-data（MIT）：常用词组的整体读音，解决「同学/重庆/音乐」这类多音字；
 *  - mozillazg/pinyin-data（MIT）：单字默认读音，覆盖没有词条的自定义唤醒词。
 *
 * 输出格式与 sherpa-onnx 的 keywords.txt 一致：
 *   n ǐ h ǎo x iǎo y ě @你好小野
 */
object SherpaKeyword {

    private const val TAG = "SherpaKeyword"
    private const val KWS_DIR = "sherpa_kws"
    private const val PINYIN_DIR = "pinyin"
    private const val TOKENS_ASSET = "$KWS_DIR/tokens.txt"
    private const val CHARS_ASSET = "$PINYIN_DIR/chars.txt"
    private const val PHRASES_ASSET = "$PINYIN_DIR/phrases.txt"

    private val TWO_CHAR_INITIALS = arrayOf("zh", "ch", "sh")
    private val ONE_CHAR_INITIALS = setOf(
        'b', 'p', 'm', 'f', 'd', 't', 'n', 'l', 'g', 'k', 'h',
        'j', 'q', 'x', 'r', 'z', 'c', 's', 'y', 'w'
    )

    /** 唤醒词转换结果很小，按「词 + token 集合版本」缓存；换词最多做两次毫秒级扫描 */
    private val cache = ConcurrentHashMap<String, String>()
    @Volatile
    private var tokenSet: Set<String>? = null

    fun buildKeywordLine(ctx: Context, word: String): String? {
        val raw = word.trim()
        if (raw.isEmpty() || raw.length > 12) return null
        val tokens = loadTokens(ctx) ?: return null
        cache[raw]?.let { cached ->
            // tokens 文件随 APK 固定不变，缓存可直接复用
            return cached
        }
        val line = convert(ctx, raw, tokens)
        if (line != null) cache[raw] = line
        return line
    }

    private fun convert(ctx: Context, raw: String, tokens: Set<String>): String? {
        val needed = HashSet<Int>()
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.HAN) {
                Log.w(TAG, "开源兜底仅支持中文唤醒词：$raw")
                return null
            }
            needed.add(cp)
            i += Character.charCount(cp)
        }

        val phrases = loadPhrases(ctx, raw)
        val chars = loadChars(ctx, needed)

        val readings = ArrayList<String>()
        i = 0
        while (i < raw.length) {
            var matched: String? = null
            val maxLen = minOf(6, raw.length - i)
            for (len in maxLen downTo 2) {
                val candidate = raw.substring(i, i + len)
                if (phrases.containsKey(candidate)) {
                    matched = candidate
                    break
                }
            }
            if (matched != null) {
                readings.addAll(phrases.getValue(matched))
                i += matched.length
            } else {
                val cp = raw.codePointAt(i)
                val py = chars[cp] ?: run {
                    Log.w(TAG, "拼音数据缺少汉字：${String(Character.toChars(cp))}")
                    return null
                }
                readings.add(py)
                i += Character.charCount(cp)
            }
        }

        val out = ArrayList<String>()
        for (reading in readings) {
            val parts = splitSyllable(reading, tokens) ?: run {
                Log.w(TAG, "无法拆分/校验音节：$reading（唤醒词=$raw）")
                return null
            }
            out.addAll(parts)
        }
        if (out.isEmpty()) return null
        return out.joinToString(" ") + " @$raw"
    }

    /** 只保留和当前唤醒词有交集的词组，避免把整份 47k 词条常驻内存 */
    private fun loadPhrases(ctx: Context, raw: String): Map<String, List<String>> {
        val result = HashMap<String, List<String>>()
        runCatching {
            ctx.applicationContext.assets.open(PHRASES_ASSET).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    if (line.isEmpty() || line.startsWith("#")) return@forEach
                    val colon = line.indexOf(':')
                    if (colon <= 0) return@forEach
                    val phrase = line.substring(0, colon).trim()
                    if (phrase.length !in 2..raw.length || !raw.contains(phrase)) return@forEach
                    val pinyinList = line.substring(colon + 1)
                        .substringBefore('#')
                        .trim()
                        .split(Regex("\\s+"))
                        .filter { it.isNotBlank() }
                        .map { normalizeSyllable(it) }
                    if (pinyinList.size == phrase.codePointCount(0, phrase.length)) {
                        result[phrase] = pinyinList
                    }
                }
            }
        }.onFailure { Log.w(TAG, "读取词组拼音数据失败", it) }
        return result
    }

    /** 只取当前唤醒词用到的汉字，逐行扫描 44k 单字表，不常驻内存 */
    private fun loadChars(ctx: Context, needed: Set<Int>): Map<Int, String> {
        val result = HashMap<Int, String>()
        runCatching {
            ctx.applicationContext.assets.open(CHARS_ASSET).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    if (!line.startsWith("U+")) return@forEach
                    val colon = line.indexOf(':')
                    if (colon <= 2) return@forEach
                    val cp = line.substring(2, colon).toIntOrNull(16) ?: return@forEach
                    if (cp !in needed || result.containsKey(cp)) return@forEach
                    val first = line.substring(colon + 1)
                        .substringBefore('#')
                        .substringBefore(',')
                        .trim()
                        .takeIf { it.isNotEmpty() }
                        ?: return@forEach
                    result[cp] = normalizeSyllable(first)
                }
            }
        }.onFailure { Log.w(TAG, "读取单字拼音数据失败", it) }
        return result
    }

    private fun loadTokens(ctx: Context): Set<String>? {
        tokenSet?.let { return it }
        synchronized(this) {
            tokenSet?.let { return it }
            val loaded = runCatching {
                val set = HashSet<String>()
                ctx.applicationContext.assets.open(TOKENS_ASSET).bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        val token = line.trim().substringBefore(' ')
                        if (token.isNotEmpty()) set.add(token)
                    }
                }
                set
            }.onFailure { Log.w(TAG, "读取 sherpa tokens 失败", it) }.getOrNull() ?: return null
            if (loaded.isEmpty()) return null
            tokenSet = loaded
            return loaded
        }
    }

    private fun normalizeSyllable(raw: String): String =
        raw.trim().lowercase()
            .replace("u:", "ü")
            .replace('v', 'ü')

    private fun splitSyllable(syllable: String, tokens: Set<String>): List<String>? {
        val s = normalizeSyllable(syllable)
        if (s.isEmpty()) return null
        // ň / m / ng / er 等音节本身就是 tokens 中的单 token
        if (s in tokens) return listOf(s)
        val initial = when {
            s.length >= 3 && s.substring(0, 2) in TWO_CHAR_INITIALS -> s.substring(0, 2)
            s[0] in ONE_CHAR_INITIALS -> s.substring(0, 1)
            else -> ""
        }
        val final = s.substring(initial.length)
        if (final.isEmpty()) return null
        val parts = if (initial.isEmpty()) listOf(final) else listOf(initial, final)
        return if (parts.all { it in tokens }) parts else null
    }
}