package com.example.carlauncher.nav

/** 不靠“上次收到查询回包”的时间续租，避免 10019 自己把轮询永久维持下去。 */
internal object AmapPollPolicy {
    enum class Probe(val intervalMs: Long) {
        PASSIVE(0), BROWSE(10_000), CRUISE(5_000), GAP(2_000), SUBMIT(1_000), END(1_000)
    }

    fun choose(
        nav: NavState, now: Long, interactive: Boolean, visible: Boolean,
        submitted: Long, ending: Boolean, conserve: Boolean
    ): Probe {
        if (nav.demo) return Probe.PASSIVE
        val own = nav.rawText == "10001"
        val age = if (nav.lastFrameAt > 0) now - nav.lastFrameAt else Long.MAX_VALUE
        val guidance = nav.active && own
        if (!interactive && !guidance) return Probe.PASSIVE
        if (ending) return Probe.END
        if (guidance && age in 0L until 2_500L) return Probe.PASSIVE
        if (submitted > 0 && now - submitted in 0L until 6_000L && nav.lastFrameAt <= submitted)
            return Probe.SUBMIT
        if (guidance && age in 2_500L..AmapStatusRules.NAV_GRACE_MS) return Probe.GAP
        if (!interactive || conserve) return Probe.PASSIVE
        // 停车时有的车机会持续发路名，不能把路名当作后台主动查询的理由。
        if (own && nav.cruising && (visible || nav.curSpeed > 0) &&
            age in 0L..AmapStatusRules.CRUISE_STALE_MS) {
            return if (age >= 5_000L) Probe.CRUISE else Probe.PASSIVE
        }
        return if (visible) Probe.BROWSE else Probe.PASSIVE
    }

    /** 短时间切换场景时不连发，提交/结束指令允许提前确认一次。 */
    fun due(probe: Probe, previous: Probe, lastElapsed: Long, elapsed: Long): Boolean {
        if (probe == Probe.PASSIVE) return false
        if (lastElapsed < 0 || elapsed < lastElapsed) return true
        if (previous != probe && (probe == Probe.END || probe == Probe.SUBMIT)) return true
        return elapsed - lastElapsed >= probe.intervalMs
    }
}

/** Android 10 的 TOTAL 已包含 SwapPss，绝不能再加一次。 */
internal data class AmapMemory(val pid: Int, val totalKiB: Long, val swapKiB: Long) {
    companion object {
        private val header = Regex("""MEMINFO in pid (\d+) \[([^\]]+)]""")
        private val row = Regex("""(?m)^\s*TOTAL\s+(\d+)\s+\d+\s+\d+\s+(\d+)\b""")
        fun parse(text: String, pkg: String): AmapMemory? {
            val head = header.find(text) ?: return null
            if (head.groupValues[2] != pkg || header.find(text, head.range.last + 1) != null) return null
            val pid = head.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val r = row.find(text, head.range.last + 1) ?: return null
            val total = r.groupValues[1].toLongOrNull()?.takeIf { it > 0L } ?: return null
            val swap = r.groupValues[2].toLongOrNull()?.takeIf { it in 0..total } ?: return null
            return AmapMemory(pid, total, swap)
        }
    }
}

/** 每一档都只用于采样和节流。任何压力等级都不终止进程。 */
internal enum class MapPressure {
    NORMAL, WATCH, REDUCE, HIGH, CRITICAL;
    companion object {
        fun classify(totalKiB: Long?, low: Boolean): MapPressure {
            val mib = (totalKiB ?: 0L) / 1024L
            return when {
                low && mib >= 1500 -> CRITICAL
                low || mib >= 1200 -> HIGH
                mib >= 900 -> REDUCE
                mib >= 600 -> WATCH
                else -> NORMAL
            }
        }
    }
}

/** 只合并同一会话的相邻重复标点。不同候选和用户主动的“再显示”不受影响。 */
internal class AmapPreviewGate {
    private var session = -1L
    private var item = -1
    private var delivered = -1L

    fun send(id: Long, index: Int, elapsed: Long, action: () -> Boolean): Boolean {
        if (id == session && item == index && elapsed - delivered in 0L until 750L) return false
        if (!action()) return false
        session = id
        item = index
        delivered = elapsed
        return true
    }

    fun reset() { session = -1L }
}
