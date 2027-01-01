package com.shanoye.voice

internal object ListenPolicy {
    fun openMs(choosing: Boolean, continuation: Boolean) = when {
        choosing -> 7000L
        continuation -> 3000L
        else -> 9000L
    }
    const val FINAL_WAIT_MS = 2200L
    fun silent(heard: Boolean, partial: String, text: String) =
        !heard && partial.isBlank() && text.isBlank()
}

/** 连续两次网络故障后短时跳过同一服务。修改服务、成功或超过观察期均重新计数。 */
internal class AsrBackoff {
    private var server = ""
    private var lastFailure: Long? = null
    private var until = 0L

    @Synchronized fun allow(base: String, now: Long) = base != server || now >= until

    @Synchronized fun result(base: String, now: Long, networkFailure: Boolean) {
        val previous = lastFailure
        until = 0L
        lastFailure = if (!networkFailure) null else if (
            server == base && previous != null && now - previous in 0L..60_000L
        ) {
            until = now + 30_000L
            null
        } else now
        server = base
    }
}
