package com.shanoye.obdbridge

/** 首页保留车主常用项，0 表示真实读数，未上报的字段不参与布局。 */
internal object VehicleOverview {
    private val priority = listOf("fuel_pct", "coolant_c", "voltage_v")
    private val motion = listOf("speed_kph", "rpm")
    private val diagnostics = listOf("load_pct", "throttle_pct", "intake_c", "adapter_v")
    private val labels = ElmMetrics.items.associate { it.key to it.label } +
        mapOf("fuel_pct" to "剩余油量", "coolant_c" to "冷却液温度", "adapter_v" to "适配器供电")
    fun label(key: String) = labels.getValue(key)
    data class Layout(val primary: List<String>, val secondary: List<String>, val details: List<String>, val monitor: Boolean)
    fun arrange(keys: Set<String>): Layout {
        val monitor = "monitor" in keys
        val owner = priority.filter { it in keys }
        val live = motion.filter { it in keys }
        val more = diagnostics.filter { it in keys }
        // 有些旧车只返回少数 PID，仍然能看到真实读数。
        return when {
            owner.isNotEmpty() -> Layout(owner, live, more, monitor)
            live.isNotEmpty() -> Layout(live, emptyList(), more, monitor)
            else -> Layout(more.filterNot { it == "adapter_v" }, emptyList(), more.filter { it == "adapter_v" }, monitor)
        }
    }
}
