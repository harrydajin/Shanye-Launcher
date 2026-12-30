package com.example.carlauncher.nav

/**
 * 每次主动结束独立创建，时间均为 elapsedRealtime。事件及到期检查只在 amap-rx 排队。
 * 9 和 60021 是台架观测到的组合，不能单独解释为退出。40 在正常引导中也出现过。
 */
internal class AmapEndCheck(val started: Long) {
    companion object {
        const val TIMEOUT_MS = 6_000L
        private const val SIGNAL_WINDOW_MS = 1_500L
        private const val PAIR_MS = 400L
        private const val QUIET_MS = 1_200L
    }

    private var stateAt = -1L
    private var roadAt = -1L
    private var dueAt = -1L
    private var contradicted = false

    fun pending(now: Long) = now - started in 0L..TIMEOUT_MS

    /** 只在第一次配对成功时返回检查时刻，重复帧不能推迟检查。 */
    fun onState(state: Int, at: Long): Long? {
        if (state == 15) onGuidance(at)
        if (state != 9 || !accepts(at)) return null
        stateAt = at
        return pair(at, roadAt)
    }

    fun onRoad(at: Long): Long? {
        if (!accepts(at)) return null
        roadAt = at
        return pair(at, stateAt)
    }

    private fun accepts(at: Long) = !contradicted && dueAt < 0L &&
        at - started in 0L..SIGNAL_WINDOW_MS

    private fun pair(at: Long, other: Long): Long? {
        if (other < 0L || at - other !in 0L..PAIR_MS) return null
        dueAt = at + QUIET_MS
        return dueAt
    }

    /** 发出指令前排队的帧不参与本次判断。两信号之间也不能夹有引导数据。 */
    fun onGuidance(at: Long) {
        if (!pending(at)) return
        if (dueAt >= 0L) contradicted = true
        stateAt = -1L
        roadAt = -1L
    }

    fun ready(now: Long) = pending(now) && !contradicted && dueAt in 0L..now
}
