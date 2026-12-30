package com.example.carlauncher.voice

import com.example.carlauncher.nav.NavState
import com.example.carlauncher.plugin.VehicleDataBridge
import java.util.Locale
import kotlin.math.roundToInt

internal enum class VehicleQueryKind {
    FUEL, SOC, COOLANT, VOLTAGE, RPM, SPEED
}

/** 查询类回复的纯格式化逻辑，方便 JVM 单测覆盖导航进行中/未导航等分支。 */
internal object VoiceQueryFormat {
    const val NAV_NONE = "当前没有正在进行的导航"

    /** 仅引用当前导航及有效期内的路况帧，数据缺失时不猜测。 */
    fun navigationDetail(raw: String, nav: NavState, traffic: com.example.carlauncher.nav.TrafficState,
                         now: Long): String? {
        val t = com.example.carshared.SpokenControls.clean(raw)
        val words = com.example.carshared.NavigationWords
        if (!words.routeQuery(t)) return null
        if (t in words.road) {
            val name = nav.road.substringBefore(" → ").trim()
            return if ((nav.active || nav.cruising) && name.isNotBlank()) "当前在${name}" else "暂时没有当前路名"
        }
        if (!nav.active) return NAV_NONE
        if (t in words.lights) return when {
            !traffic.remainLightsFresh(now) -> "暂时没有剩余红绿灯数据"
            traffic.remainLights == 0 -> "前方没有红绿灯"
            else -> "前方还有${traffic.remainLights}个红绿灯"
        }
        val seconds = nav.routeRemainSeconds.takeIf { it in 1..259200 }
            ?: nav.minutes.takeIf { it in 1..4320 }?.times(60) ?: return "暂时没有预计到达时间"
        if (t in words.remaining) return "预计还需要${(seconds + 59) / 60}分钟"
        val date = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val day = date.get(java.util.Calendar.DAY_OF_YEAR)
        date.add(java.util.Calendar.SECOND, seconds)
        val pattern = if (date.get(java.util.Calendar.DAY_OF_YEAR) == day) "HH点mm分" else "M月d日HH点mm分"
        return "预计" + java.text.SimpleDateFormat(pattern, Locale.CHINA).format(date.time) + "到达"
    }

    fun navSpeech(nav: NavState): String {
        if (!nav.active) return NAV_NONE
        val parts = ArrayList<String>(4)
        val dest = nav.destination.trim()
        parts += if (dest.isNotEmpty()) "正在导航去$dest" else "正在导航中"
        val dist = when {
            nav.distanceMeters in 1..999 -> "${nav.distanceMeters}米"
            nav.distanceKm.isNotBlank() -> "${nav.distanceKm.trim()}公里"
            else -> ""
        }
        if (dist.isNotEmpty()) parts += "剩余$dist"
        if (nav.minutes > 0) parts += "预计还有${nav.minutes}分钟"
        return parts.joinToString("，")
    }

    /** 车况读数播报；对应字段缺失时返回 null，由调用方给出「暂时没有读到」的兜底。 */
    fun vehicleSpeech(kind: VehicleQueryKind, snap: VehicleDataBridge.Snapshot?): String? {
        if (snap == null) return null
        return when (kind) {
            VehicleQueryKind.FUEL -> fuelLine(snap.fuelPct, "当前剩余油量")
            VehicleQueryKind.SOC -> fuelLine(snap.socPct, "当前电池电量")
            VehicleQueryKind.COOLANT -> snap.coolantC?.let { "当前水温${it}度" }
            VehicleQueryKind.VOLTAGE -> snap.voltageV?.let {
                "车辆上报的电压是${oneDecimal(it.coerceIn(0f, 40f))}伏"
            }
            VehicleQueryKind.RPM -> snap.rpm?.takeIf { it >= 0 }?.let { "当前发动机转速${it}转" }
            VehicleQueryKind.SPEED -> snap.speedKph?.takeIf { it >= 0f }?.let {
                "当前车速${it.roundToInt()}公里每小时"
            }
        }
    }

    fun vehicleMissingSpeech(kind: VehicleQueryKind): String = when (kind) {
        VehicleQueryKind.FUEL -> "暂时没有读到剩余油量"
        VehicleQueryKind.SOC -> "暂时没有读到电池电量"
        VehicleQueryKind.COOLANT -> "暂时没有读到水温"
        VehicleQueryKind.VOLTAGE -> "暂时没有读到车辆电压"
        VehicleQueryKind.RPM -> "暂时没有读到发动机转速"
        VehicleQueryKind.SPEED -> "暂时没有读到当前车速"
    }

    /**
     * 灵动岛状态播报。online 为桌面当前是否收到灵动岛握手；compatible 为协议是否兼容。
     * 只在在线时区分协议兼容性，离线时不暴露协议细节。
     */
    fun islandSpeech(online: Boolean, compatible: Boolean): String = when {
        !online -> "灵动岛未连接"
        compatible -> "灵动岛在线，连接正常"
        else -> "灵动岛在线，但协议不兼容"
    }

    private fun fuelLine(value: Float?, prefix: String): String? {
        if (value == null) return null
        val pct = value.coerceIn(0f, 100f).roundToInt()
        return "$prefix${pct}%"
    }

    private fun oneDecimal(v: Float): String = String.format(Locale.US, "%.1f", v)
}