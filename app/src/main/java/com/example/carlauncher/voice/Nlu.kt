package com.example.carlauncher.voice

import android.util.Log
import com.hankcs.hanlp.HanLP
import com.hankcs.hanlp.seg.common.Term

/**
 * 文字层 NLU：Vosk 只负责把语音转成文字，这句话"想干什么、对象是什么"
 * 交给这里切。导航目的地这种开放词表不要求本地认识，只要把动作词后面
 * 的名词性片段整体留下，最后交给高德联网搜。
 *
 * HanLP portable 词典随包打进 APK，首次 segment 时懒加载，加载结果缓存。
 */
object Nlu {

    private const val TAG = "Nlu"

    @Volatile
    private var ready = false

    /** 首次调用时触发词典加载，放后台预热，别卡在点击路径上 */
    fun warmUp() {
        Thread({
            val t0 = System.currentTimeMillis()
            runCatching {
                val terms = HanLP.segment("导航到晋城")
                ready = true
                Log.i(TAG, "HanLP 预热完成 ${System.currentTimeMillis() - t0}ms 样例=$terms")
            }.onFailure {
                Log.w(TAG, "HanLP 预热失败", it)
            }
            // 拼音表是另一份词典（PinyinDictionary 自己的静态初始化），
            // 分词预热不会顺带加载它。这里一起踩掉，免得第一次说话卡在主线程上。
            runCatching {
                val t1 = System.currentTimeMillis()
                val s = VoiceFuzzy.syllables("你好小野")
                Log.i(TAG, "拼音预热完成 ${System.currentTimeMillis() - t1}ms 样例=$s")
            }.onFailure {
                Log.w(TAG, "拼音预热失败", it)
            }
        }, "nlu-warmup").apply { isDaemon = true }.start()
    }

    /**
     * 从一句导航说法里抠目的地。
     *
     * 策略：先用动作词前缀粗定位（导航到/带我去/去…），再用 HanLP 词性
     * 把前缀之后的名词性片段（名词 ns 地名/n 名词/nt 机构/nr 人名）拼起来。
     * 词性拿不到或没加载好时，退回朴素前缀剥离，保证能用。
     *
     * 抽不到返回 null。
     */
    fun extractNavDestination(raw: String): String? {
        val t = raw.replace(" ", "").replace("，", "").replace("。", "")
            .replace("！", "").replace("？", "")
        if (t.isEmpty() || t.contains("回家")) return null

        // 动作前缀（长的在前），命中后从这里往后取目的地
        val prefixes = listOf(
            "帮我导航到", "帮我导航去", "导航到", "导航去", "导航至",
            "带我去", "带我到", "帮我去", "前往", "开往", "导航", "去", "到"
        )
        val prefix = prefixes.firstOrNull { t.startsWith(it) }
            // 兜底：句首带了应答声/口头语（「我在导航到…」「嗯，导航到…」）时，
            // 允许在句中找动作词。只认两个字以上的前缀，单字的「去」「到」
            // 仍必须开头就出现，不然"我去吃饭"这种会被当成导航。
            ?: prefixes.firstOrNull { it.length >= 2 && t.contains(it) }
            ?: return null
        val rest = t.substring(t.indexOf(prefix) + prefix.length)

        // 剥掉前缀后残留的指代词
        var body = rest.removePrefix("那个").removePrefix("这个").removePrefix("一下")

        // 有 HanLP 就按词性拼名词片段
        if (ready) {
            val nouns = runCatching {
                val segs = HanLP.segment(body)
                val nounLen = segs.filter { isNounLike(it) }.sumOf { it.word.length }
                android.util.Log.i(
                    "Nlu",
                    "分词完成：长度=${body.length} 名词字数=$nounLen"
                )
                nounLen
            }.getOrDefault(0)
            // 不再按词性重建字符串。HanLP 会把「人民政府」标成 l（习用语）、
            // 「第一」标成 mq（数量词），照词性拼就会把它们整段丢掉 ——
            // 「晋城市人民政府」只剩「晋城市」。所以分词只用来判断"像不像地名"，
            // 输出永远用原文：名词字数占比过四成就当整句是地名。
            if (nouns >= 2 && nouns * 10 >= body.length * 4 && !body.contains("公司")) {
                val whole = trimTails(body)
                if (whole.length >= 2) return whole
            }
        }

        // 兜底：朴素去尾语气词
        val trimmed = trimTails(body)
        return if (trimmed.length >= 2 && !trimmed.contains("公司")) trimmed else null
    }

    /** 去掉句尾的语气词/口头语，别把「吧」「啊」当地名 */
    private fun trimTails(src: String): String {
        var body = src
        val tails = listOf("一下", "吧", "啊", "呀", "呢", "喽", "哦", "嘛", "了", "呗")
        while (body.isNotEmpty()) {
            val tail = tails.firstOrNull { body.endsWith(it) } ?: break
            body = body.removeSuffix(tail)
        }
        return body.trim()
    }

    /** 名词性词性：ns 地名、n 普通名词、nt 机构、nr 人名、nz 专名 */
    private fun isNounLike(term: Term): Boolean {
        val p = term.nature?.toString() ?: return false
        return p == "ns" || p == "n" || p == "nt" || p == "nr" || p == "nz" ||
            p.startsWith("n")
    }
}
