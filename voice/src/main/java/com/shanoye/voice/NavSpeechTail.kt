package com.shanoye.voice

/** 主线程串行使用，只接收同一播报序号的第一份地名或失败通知。 */
internal class NavSpeechTail private constructor(
    private val speechId: Long, val fallback: String, val waitMs: Long
) {
    var received = false
        private set
    var audio: ByteArray? = null
        private set

    fun accept(id: Long, bytes: ByteArray?): Boolean {
        if (speechId != id || received) return false
        received = true
        audio = bytes?.takeIf { it.size in 128..262144 }
        return true
    }

    companion object {
        fun create(key: String, id: Long): NavSpeechTail? = when (key) {
            "answer_tail" -> if (id > 0L) NavSpeechTail(id, "status_on_screen", 2600L) else null
            "pick_found" -> NavSpeechTail(id, "pick_related", 480L)
            "pick_read" -> NavSpeechTail(id, "status_on_screen", 2400L)
            else -> null
        }
    }
}
