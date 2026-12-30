package com.example.carlauncher.plugin

import kotlin.math.abs

/**
 * 播放位置广播降频器。
 *
 * 灵动岛已经用本地单调时钟外推播放进度，桌面不必每 700ms 重发整包状态：
 * - 播放状态、曲目等稳定字段变化由调用方直接推送；
 * - 这里只判断“纯位置变化”是否已经过了刷新间隔，或是否出现了跳转/暂停等不连续。
 */
class IslandPositionThrottle(
    private val refreshMs: Long = DEFAULT_REFRESH_MS,
    private val jumpToleranceMs: Long = DEFAULT_JUMP_TOLERANCE_MS
) {
    private var hasSnapshot = false
    private var lastPositionMs = 0L
    private var lastPlaying = false
    private var lastSentAtElapsed = 0L

    fun shouldSend(nowElapsed: Long, positionMs: Long, isPlaying: Boolean): Boolean {
        if (!hasSnapshot) return true
        if (isPlaying != lastPlaying) return true
        val elapsed = (nowElapsed - lastSentAtElapsed).coerceAtLeast(0L)
        val expected = if (lastPlaying) lastPositionMs + elapsed else lastPositionMs
        if (abs(positionMs - expected) > jumpToleranceMs) return true
        return elapsed >= refreshMs
    }

    fun onSent(nowElapsed: Long, positionMs: Long, isPlaying: Boolean) {
        hasSnapshot = true
        lastPositionMs = positionMs
        lastPlaying = isPlaying
        lastSentAtElapsed = nowElapsed
    }

    fun reset() {
        hasSnapshot = false
        lastPositionMs = 0L
        lastPlaying = false
        lastSentAtElapsed = 0L
    }

    companion object {
        const val DEFAULT_REFRESH_MS = 2000L
        const val DEFAULT_JUMP_TOLERANCE_MS = 1200L
    }
}