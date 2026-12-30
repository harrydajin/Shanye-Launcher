package com.shanoye.obdbridge

import java.io.IOException

/** ELM 请求严格串行，始终读完整个提示符后才发送下一条。 */
internal class ElmSession(private val link: ElmLink) {
    private val supported = mutableSetOf<Int>()
    private val known = mutableSetOf<Int>()
    private val observed = mutableSetOf<Int>()
    private val misses = mutableMapOf<Int, Int>()
    private var lastSuccess = -1
    private var cycle = 0
    var protocol = ""
        private set
    var adapterVolts: Float? = null
        private set

    fun initialize(progress: (String) -> Unit) {
        progress("蓝牙已连接，正在确认 ELM327…")
        val reset = link.request("ATZ", 4800)
        val echo = link.request("ATE0", 2200)
        if (!echo.contains("OK", true) && !reset.contains("ELM", true) && !reset.contains("STN", true)) {
            throw IOException("蓝牙已连通，未识别到 ELM327")
        }
        for (cmd in listOf("ATL0", "ATS0", "ATH0", "ATSP0")) link.request(cmd, 2000)
        adapterVolts = ObdParser.adapterVoltage(link.request("ATRV", 2000))
        progress("ELM327 已响应，正在搜索车辆协议…")
        for (base in listOf(0, 32, 64)) {
            if (base != 0 && base !in supported) break
            val raw = link.request("01" + base.toString(16).padStart(2, '0'), if (base == 0) 15000 else 3000)
            val pids = ObdParser.supported(raw, base) ?: break
            known.addAll(base + 1..base + 32)
            supported.addAll(pids)
        }
        protocol = link.request("ATDP", 2000).lineSequence().map { it.trim() }
            .firstOrNull { it.length in 2..48 && it.uppercase() !in listOf("ATDP", "OK", "NO DATA", "ERROR")
                && it.all { c -> c.isLetterOrDigit() || c in " /.,()-" } }.orEmpty()
    }

    /** 位图缺失或不完整的设备会实际试读，失败的项目逐步降频。 */
    fun poll(onData: (ObdMetric, Number) -> Unit): Boolean {
        var available = 0
        for (item in ElmMetrics.items) {
            val pid = item.pid
            val absent = pid in known && pid !in supported && pid !in observed
            val period = when {
                absent || (misses[pid] ?: 0) >= 2 -> 20
                else -> item.every
            }
            if (cycle % period != 0) continue
            val value = item.parse(link.request(item.command, 3000))
            if (value == null) {
                misses[pid] = (misses[pid] ?: 0) + 1
            } else {
                misses.remove(pid)
                observed += pid
                available++
                onData(item, value)
            }
        }
        if (cycle % 8 == 7) adapterVolts = ObdParser.adapterVoltage(link.request("ATRV", 2000))
        if (available > 0) lastSuccess = cycle
        cycle++
        if ((lastSuccess < 0 && cycle >= 3) || (lastSuccess >= 0 && cycle - lastSuccess > 22)) throw IOException("ELM327 已响应，车辆无有效数据，请检查点火和协议")
        return available > 0
    }
}
