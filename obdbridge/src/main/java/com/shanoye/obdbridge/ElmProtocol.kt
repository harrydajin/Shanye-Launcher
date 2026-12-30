package com.shanoye.obdbridge

import java.io.Closeable
import java.io.IOException
import java.util.Locale

internal interface ElmLink : Closeable {
    fun connect()
    fun request(command: String, timeoutMs: Long): String
}

/** 不跨越 > 拼接。未完整结束的回答不能交给下一条请求。 */
internal class ElmReply {
    private val data = StringBuilder()
    fun add(bytes: ByteArray): String? {
        for (v in bytes) {
            if (v.toInt() == 62) return data.toString()
            if (data.length >= 4096) throw IOException("适配器响应超长")
            if (v.toInt() in 1..127) data.append(v.toInt().toChar())
        }
        return null
    }
}

/** 按服务选择可写与可订阅特征。不能跨服务乱配，未知多通道设备不盲写。 */
internal data class ElmPort(val service: String, val id: String, val write: Boolean, val notify: Boolean)
internal data class ElmPair(val tx: Int, val rx: Int)

internal object ElmPorts {
    private fun sig(hex: String) = "0000$hex-0000-1000-8000-00805f9b34fb"
    private fun uart(n: Int) = "6e40000$n-b5a3-f393-e0a9-e50e24dcca9e"
    // 顺序为服务、发送命令、接收数据。始终复核特征实际属性。
    private val known = listOf(
        Triple(sig("fff0"), sig("fff2"), sig("fff1")),
        Triple(sig("ffe0"), sig("ffe1"), sig("ffe1")),
        Triple(sig("ffe0"), sig("ffe2"), sig("ffe1")),
        Triple(sig("18f0"), sig("2af1"), sig("2af0")),
        Triple(uart(1), uart(2), uart(3))
    )

    fun choose(ports: List<ElmPort>): ElmPair? {
        for ((service, write, notify) in known) {
            val tx = ports.indexOfFirst { it.service == service && it.id == write && it.write }
            val rx = ports.indexOfFirst { it.service == service && it.id == notify && it.notify }
            if (tx >= 0 && rx >= 0) return ElmPair(tx, rx)
        }
        val candidates = ports.indices.groupBy { ports[it].service }.mapNotNull { (service, indices) ->
            if (service.startsWith("000018") && service != sig("18f0")) return@mapNotNull null
            val tx = indices.singleOrNull { ports[it].write } ?: return@mapNotNull null
            val rx = indices.singleOrNull { ports[it].notify } ?: return@mapNotNull null
            ElmPair(tx, rx)
        }
        return candidates.singleOrNull()
    }
}

internal data class ObdMetric(
    val pid: Int, val key: String, val label: String, val every: Int,
    val parse: (String) -> Number?
) {
    val command = String.format(Locale.ROOT, "01%02X", pid)
}

/** 只读取标准实时数据，适配器电压单独标注，不代替 ECU 电压。 */
internal object ElmMetrics {
    val items = listOf(
        ObdMetric(0x0C, "rpm", "转速", 1) { ObdParser.rpm(it)?.takeIf { v -> v in 0..12000 } },
        ObdMetric(0x0D, "speed_kph", "车速", 1) { ObdParser.speed(it) },
        ObdMetric(0x05, "coolant_c", "水温", 3) { ObdParser.coolant(it)?.takeIf { v -> v in -40..160 } },
        ObdMetric(0x42, "voltage_v", "控制模块电压", 3) { ObdParser.voltage(it)?.takeIf { v -> v in 6f..36f } },
        ObdMetric(0x2F, "fuel_pct", "油量", 5) { ObdParser.fuel(it) },
        ObdMetric(0x01, "monitor", "发动机故障灯", 5) { ObdParser.monitor(it) },
        ObdMetric(0x04, "load_pct", "发动机负荷", 2) { ObdParser.percent(it, "04") },
        ObdMetric(0x11, "throttle_pct", "节气门", 2) { ObdParser.percent(it, "11") },
        ObdMetric(0x0F, "intake_c", "进气温度", 5) { ObdParser.intake(it) }
    )

    fun display(key: String, value: Number): String = when (key) {
        "monitor" -> {
            val lamp = if (value.toInt() and 128 != 0) "已点亮" else "未点亮"
            val count = value.toInt() and 127
            "发动机故障灯 $lamp     ·     已确认排放故障码 $count 个（单模块最高）"
        }
        "rpm" -> "${value.toInt()} rpm"
        "coolant_c", "intake_c" -> "${value.toInt()} °C"
        "voltage_v", "adapter_v" -> String.format(Locale.US, "%.2f V", value.toFloat())
        "speed_kph" -> "${value.toInt()} km/h"
        else -> String.format(Locale.US, "%.1f%%", value.toFloat())
    }
}
