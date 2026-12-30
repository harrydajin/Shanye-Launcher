package com.example.carlauncher.voice

import android.util.Log
import com.hankcs.hanlp.HanLP
import com.hankcs.hanlp.dictionary.py.Pinyin
import java.util.concurrent.ConcurrentHashMap

/**
 * 关键词的"按音比对"。
 *
 * Vosk 16k 小模型认字只到音节这一级：同一个音节落到哪个汉字，全靠语言模型猜。
 * 于是「小智」被写成「小字」、「导航」写成「倒航」、「音乐」写成「阴月」，
 * 拿汉字做包含匹配，一个同音字就把整句作废。
 *
 * 这里把文字折成"归一音节序列"再比：声母 zh/ch/sh 并入 z/c/s，n 并入 l，
 * f 并入 h，韵母的前后鼻音 ang/eng/ing 并入 an/en/in。同音字、平翘舌、鼻音
 * 韵尾的差别全部吃掉，比较的粒度正好落在"人耳本来就分不出来"的那一层。
 *
 * 另外小模型还会零散插字（「声音大点」→「声音在大点」）。三音节以上的关键词
 * 因此允许句中多出一个音节；两音节的不放松 —— 「音乐」要是也允许跳字，
 * 几乎随便一句都能命中，得不偿失。
 */
object VoiceFuzzy {

    private const val TAG = "VoiceFuzzy"

    /** 音节缓存：关键词就那几十个，整句也缓存，省得每轮重算 */
    private val cache = ConcurrentHashMap<String, List<String>>()

    /** 一句话 → 归一音节序列；标点、数字、字母这些非汉字直接跳过 */
    fun syllables(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        cache[text]?.let { return it }
        val out = ArrayList<String>(text.length)
        runCatching {
            val list: List<Pinyin> = HanLP.convertToPinyinList(text)
            for (p in list) {
                val s = fold(p)
                if (s.isNotEmpty()) out.add(s)
            }
        }.onFailure { Log.w(TAG, "转拼音失败") }
        if (cache.size > 256) cache.clear()
        cache[text] = out
        return out
    }

    /**
     * 一个音节折成"听起来一样"的一节。
     *
     * 平翘舌（zh/z、ch/c、sh/s）、n/l、f/h 这三组是 Vosk 小模型最常混的；
     * 前后鼻音（ang/an、eng/en、ing/in）跟着一起并，因为它们只差一个鼻音尾，
     * 单独混进来时更像"听错一个字"而不是"听错一句话"。
     */
    private fun fold(p: Pinyin): String {
        val sm = when (val s = p.shengmu.toString()) {
            "zh" -> "z"
            "ch" -> "c"
            "sh" -> "s"
            "n" -> "l"
            "f" -> "h"
            "none" -> ""
            else -> s
        }
        val ym = when (val y = p.yunmu.toString()) {
            "ang" -> "an"
            "eng" -> "en"
            "ing" -> "in"
            "iang" -> "ian"
            "uang" -> "uan"
            "ueng" -> "uen"
            "ve" -> "ue"
            else -> y
        }
        return sm + ym
    }

    /** 两个词听起来是不是一回事（音节数相同、逐节归一后相等） */
    fun sameSound(a: String, b: String): Boolean {
        val x = syllables(a)
        return x.isNotEmpty() && x == syllables(b)
    }

    /** 一句话里是否有一段音节，听起来就是 key */
    fun hit(text: String, key: String): Boolean {
        if (key.length < 2) return false
        val hay = syllables(text)
        val needle = syllables(key)
        if (needle.isEmpty() || hay.size < needle.size) return false

        if (indexOfSeq(hay, needle) >= 0) return log(text, key)

        // 三音节以上才容忍插字，而且只肯放过虚词那一拍：小模型最爱在命令词中间
        // 塞「在/的/个/了」。要是随便哪个音节都能跳，比对面就太宽了。
        if (needle.size >= 3) {
            for (i in hay.indices) {
                if (hay[i] !in FILLER) continue
                val cut = ArrayList(hay).apply { removeAt(i) }
                if (indexOfSeq(cut, needle) >= 0) return log(text, key)
            }
        }
        return false
    }

    /** 可以当成"没说的虚词"放过的音节（已按折叠规则归一过） */
    private val FILLER = setOf(
        "zai", "de", "ge", "le", "shi", "a", "ya", "ne", "en", "ba",
        "jiu", "you", "hai", "ye", "dou", "hen", "la", "ma", "o", "ei"
    )

    private fun indexOfSeq(hay: List<String>, needle: List<String>): Int {
        if (hay.size < needle.size) return -1
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun log(text: String, key: String): Boolean {
        Log.i(TAG, "音近命中（${text.length} 字）")
        return true
    }
}
