package com.example.carlauncher.voice

/** Keep the full POI name. Ordinals, numbers and non-nouns can all be part of an address. */
object Nlu {
    private val prefixes = listOf(
        "帮我导航到", "帮我导航去", "导航到", "导航去", "导航至",
        "带我去", "带我到", "帮我去", "前往", "开往", "导航", "去", "到"
    )
    private val tails = listOf("一下", "吧", "啊", "呀", "呢", "喽", "哦", "嘛", "了", "呗")

    fun extractNavDestination(raw: String): String? {
        val text = raw.filterNot { it.isWhitespace() || it in "，。！？" }
        if (text.isEmpty() || text.contains("回家")) return null
        // Single-character verbs must start the request. Longer verbs may follow a wake word.
        val prefix = prefixes.firstOrNull { text.startsWith(it) }
            ?: prefixes.firstOrNull { it.length > 1 && text.contains(it) }
            ?: return null
        var body = text.substringAfter(prefix).removePrefix("那个").removePrefix("这个").removePrefix("一下")
        while (body.isNotEmpty()) {
            val tail = tails.firstOrNull { body.endsWith(it) } ?: break
            body = body.removeSuffix(tail)
        }
        return body.takeIf { it.length >= 2 && it != "公司" }
    }
}
