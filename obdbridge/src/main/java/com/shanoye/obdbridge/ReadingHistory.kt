package com.shanoye.obdbridge

internal data class TrendSample(val time: Long, val value: Float)

/** 仅在本次车辆会话的内存中保存最近一分钟。缺失超过有效期时不跨空档连线。 */
internal class ReadingHistory {
    private val series = mutableMapOf<String, ArrayDeque<TrendSample>>()
    private var cached: Map<String, List<TrendSample>> = emptyMap()

    fun record(key: String, now: Long, value: Number) {
        if (key != "coolant_c" && key != "voltage_v") return
        val samples = series.getOrPut(key) { ArrayDeque() }
        if (samples.isNotEmpty() && now - samples.last().time !in 0L until 12_000L) samples.clear()
        while (samples.isNotEmpty() && (now - samples.first().time > 60_000L || samples.size >= 65)) {
            samples.removeFirst()
        }
        samples.addLast(TrendSample(now, value.toFloat()))
        cached = cached + (key to samples.toList())
    }
    fun snapshot() = cached
}
