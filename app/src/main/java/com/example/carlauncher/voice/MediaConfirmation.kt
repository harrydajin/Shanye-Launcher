package com.example.carlauncher.voice

/** 每个播放指令单独确认，过滤换曲时短暂的停止/缓冲。没有会话时只采信系统音频的真实变化。 */
internal class MediaConfirmation(private val play: Boolean) {
    private var firstMatch: Long? = null

    fun observe(now: Long, reported: Boolean?, before: Boolean?, active: Boolean?): Boolean? {
        val observed = when {
            // 无会话音源的私有回执可能滞后。和实际出声情况矛盾时不能报成功。
            active != null && active != play -> active
            reported != null -> reported
            before != null && active != before -> active
            else -> null
        }
        if (observed != play) {
            firstMatch = null
            return observed
        }
        val first = firstMatch ?: now.also { firstMatch = it }
        return if (now - first >= 200L) play else null
    }
}
