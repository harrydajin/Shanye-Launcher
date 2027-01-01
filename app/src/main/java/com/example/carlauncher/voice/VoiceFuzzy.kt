package com.example.carlauncher.voice

/**
 * Sound-alike matching for short offline commands. The resource groups Chinese
 * characters by sound at build time. Exact commands still work without it.
 */
object VoiceFuzzy {
    private class Sounds {
        val ids = CharArray(0xa000)
        val fillers = mutableSetOf<Char>()

        init {
            VoiceFuzzy::class.java.getResourceAsStream("/voice/command-sounds.txt")
                ?.bufferedReader()?.useLines { rows ->
                    val skip = setOf("zai", "de", "ge", "le", "a", "ya", "en", "ba",
                        "jiu", "you", "hai", "ye", "dou", "hen", "la", "ma", "o", "ei")
                    rows.forEachIndexed { index, row ->
                        val id = (index + 1).toChar()
                        val split = row.indexOf(' ')
                        if (row.substring(0, split) in skip) fillers.add(id)
                        for (i in split + 1..row.lastIndex) ids[row[i].code] = id
                    }
                }
            // The first reading in the character table is often the wrong one
            // for car controls. Use the reading of the command in those cases.
            ids['调'.code] = ids['条'.code]
        }

        fun encode(text: String): String = buildString(text.length) {
            for (i in text.indices) {
                val ch = text[i]
                val reading = when {
                    ch == '乐' && text.getOrNull(i - 1) == '音' -> '月'
                    ch == '重' && i < text.lastIndex && text[i + 1] in "新复播来启" -> '虫'
                    ch == '还' && text.getOrNull(i + 1) == '原' -> '环'
                    ch == '行' && text.getOrNull(i - 1) == '银' -> '航'
                    else -> ch
                }
                val id = ids.getOrNull(reading.code) ?: continue
                if (id.code != 0) append(id)
            }
        }
    }

    private val table by lazy { Sounds() }
    private val keywords = java.util.concurrent.ConcurrentHashMap<String, String>()
    // Only the current utterance is reused across the matching rules.
    private data class Utterance(val text: String, val sounds: String)
    @Volatile private var last: Utterance? = null

    private fun encode(text: String): String {
        last?.let { if (it.text == text) return it.sounds }
        val result = table.encode(text)
        if (text.length <= 256) last = Utterance(text, result)
        return result
    }

    fun sameSound(a: String, b: String): Boolean {
        val x = encode(a)
        return x.isNotEmpty() && x == encode(b)
    }

    fun hit(text: String, key: String): Boolean {
        if (key.length < 2 || text.isEmpty()) return false
        val hay = encode(text)
        val needle = keywords.getOrPut(key) { table.encode(key) }
        if (needle.length < 2 || hay.length < needle.length) return false
        if (hay.contains(needle)) return true
        // One filler inside a phrase of at least three syllables. Match both
        // sides directly without copying the entire utterance for each filler.
        if (needle.length < 3 || hay.length == needle.length) return false
        for (start in 0 until hay.length - needle.length) {
            if (hay[start] != needle[0]) continue
            for (gap in 1 until needle.length) {
                if (hay[start + gap] in table.fillers &&
                    hay.regionMatches(start + gap + 1, needle, gap, needle.length - gap)) return true
                if (hay[start + gap] != needle[gap]) break
            }
        }
        return false
    }
}
