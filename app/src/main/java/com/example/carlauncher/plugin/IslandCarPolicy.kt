package com.example.carlauncher.plugin

import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 灵动岛使用的车况精简模型：只带驾驶态判断与主动提醒需要的读数，
 * 避免把整份插件卡片数据重复塞进状态广播。
 */
data class IslandCarStatus(
    val connected: Boolean = false,
    val speedKph: Float? = null,
    val rpm: Int? = null,
    val fuelPct: Float? = null,
    val socPct: Float? = null,
    val coolantC: Int? = null,
    val voltageV: Float? = null,
    val driving: Boolean = false,
    val validUntilMs: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("connected", connected)
        if (validUntilMs > 0L) put("validUntilMs", validUntilMs)
        put("driving", driving)
        speedKph?.let { put("speedKph", it.toDouble()) }
        rpm?.let { put("rpm", it) }
        fuelPct?.let { put("fuelPct", it.toDouble()) }
        socPct?.let { put("socPct", it.toDouble()) }
        coolantC?.let { put("coolantC", it) }
        voltageV?.let { put("voltageV", it.toDouble()) }
    }
}

/** 行驶态判定：进入 8 km/h，退出 4 km/h，且切换后至少保持 6 秒，避免堵车蠕行在阈值附近来回切。 */
class DrivingTracker(
    private val enterKph: Float = IslandScenePolicy.DRIVE_SPEED_KPH,
    private val exitKph: Float = IslandScenePolicy.DRIVE_EXIT_SPEED_KPH,
    private val minHoldMs: Long = IslandScenePolicy.DRIVE_MIN_HOLD_MS
) {
    private var driving = false
    private var changedAt = Long.MIN_VALUE
    private var lastAt = Long.MIN_VALUE

    @Synchronized
    fun update(speedKph: Float?, atMs: Long): Boolean {
        // 同一快照被多个调用点重复读取时按时间幂等，时间倒退的旧快照不覆盖当前状态
        if (atMs < lastAt) return driving
        lastAt = atMs
        if (speedKph == null || speedKph.isNaN()) {
            driving = false
            changedAt = atMs
            return driving
        }
        if (!driving) {
            if (speedKph >= enterKph) {
                driving = true
                changedAt = atMs
            }
        } else if (speedKph <= exitKph && atMs - changedAt >= minHoldMs) {
            driving = false
            changedAt = atMs
        }
        return driving
    }

    @Synchronized
    fun reset() {
        driving = false
        changedAt = Long.MIN_VALUE
        lastAt = Long.MIN_VALUE
    }

    @Synchronized
    fun isDriving(): Boolean = driving
}

/** 把车况桥快照转成灵动岛模型，并按车速判断是否处于行驶态。 */
object IslandScenePolicy {
    /** 低于该车速按停车/蠕行处理，避免等红灯或挪车时误进“行驶精简”模式 */
    const val DRIVE_SPEED_KPH = 8f
    const val DRIVE_EXIT_SPEED_KPH = 4f
    const val DRIVE_MIN_HOLD_MS = 6_000L

    private val defaultDrivingTracker = DrivingTracker()

    fun isDriving(speedKph: Float?): Boolean = (speedKph ?: 0f) >= DRIVE_SPEED_KPH

    fun from(
        snapshot: VehicleDataBridge.Snapshot?,
        drivingTracker: DrivingTracker = defaultDrivingTracker
    ): IslandCarStatus {
        if (snapshot == null) {
            drivingTracker.reset()
            return IslandCarStatus()
        }
        val hasAny = snapshot.fuelPct != null || snapshot.socPct != null ||
            snapshot.coolantC != null || snapshot.voltageV != null ||
            snapshot.rpm != null || snapshot.speedKph != null
        if (!hasAny) return IslandCarStatus()
        return IslandCarStatus(
            connected = true,
            validUntilMs = snapshot.nextExpiryMs() ?: 0L,
            speedKph = snapshot.speedKph,
            rpm = snapshot.rpm,
            fuelPct = snapshot.fuelPct,
            socPct = snapshot.socPct,
            coolantC = snapshot.coolantC,
            voltageV = snapshot.voltageV,
            driving = drivingTracker.update(snapshot.speedKph, snapshot.receivedAtMs)
        )
    }
}

/**
 * 车况主动提醒策略（纯逻辑，便于 JVM 单测）。
 *
 * - 只有进入阈值档位或档位升级（偏低 → 严重）才触发，同档位持续上报不重复弹；
 * - 回差复位：油量回到 18% 以上、水温降到 98°C 以下、电压回到 12.4V 以上才重新布防，
 *   避免传感器在阈值附近抖动导致反复提醒；
 * - 同档位有冷却时间，严重提醒冷却更短；
 * - 输出自带优先级与展示时长，交给灵动岛气泡队列排序。
 */
class IslandAlertPolicy(
    private val warningCooldownMs: Long = 15 * 60_000L,
    private val criticalCooldownMs: Long = 5 * 60_000L
) {
    enum class Severity(val priority: Int) {
        WARNING(1),
        CRITICAL(3)
    }

    data class Alert(
        val id: String,
        val title: String,
        val message: String,
        val severity: Severity,
        val durationMs: Long
    )

    private class Channel {
        var band: Severity? = null
        var lastSentAt: Long = Long.MIN_VALUE
        var lastSentBand: Severity? = null
    }

    private val channels = HashMap<String, Channel>()

    fun evaluate(car: IslandCarStatus, nowMs: Long): List<Alert> {
        if (!car.connected) return emptyList()
        val out = ArrayList<Alert>(4)
        fun step(
            id: String,
            band: Severity?,
            recovered: Boolean,
            build: (Severity) -> Alert
        ) {
            val ch = channels.getOrPut(id) { Channel() }
            if (band == null) {
                if (recovered) {
                    ch.band = null
                    ch.lastSentBand = null
                    ch.lastSentAt = Long.MIN_VALUE
                }
                return
            }
            val prev = ch.band
            if (prev == band) return
            // 严重 → 警告的降级不重复打扰，只记录当前档位，避免下一次又立刻弹
            if (prev != null && band.ordinal < prev.ordinal) {
                ch.band = band
                return
            }
            val cooldown = if (band == Severity.CRITICAL) criticalCooldownMs else warningCooldownMs
            if (ch.lastSentBand == band && ch.lastSentAt > 0L && nowMs - ch.lastSentAt < cooldown) return
            if (ch.lastSentAt > 0L && nowMs - ch.lastSentAt < 2_000L) return
            ch.band = band
            ch.lastSentBand = band
            ch.lastSentAt = nowMs
            out += build(band)
        }

        car.fuelPct?.let { fuel ->
            val band = when {
                fuel <= 8f -> Severity.CRITICAL
                fuel <= 15f -> Severity.WARNING
                else -> null
            }
            step("car:fuel", band, fuel >= 18f) { sev ->
                val pct = fuel.roundToInt()
                if (sev == Severity.CRITICAL) {
                    Alert("car:fuel", "油量不足", "剩余油量约 $pct%，请尽快寻找加油站", sev, 6500L)
                } else {
                    Alert("car:fuel", "油量偏低", "剩余油量约 $pct%，建议尽快加油", sev, 5200L)
                }
            }
        }
        car.socPct?.let { soc ->
            val band = when {
                soc <= 10f -> Severity.CRITICAL
                soc <= 20f -> Severity.WARNING
                else -> null
            }
            step("car:soc", band, soc >= 25f) { sev ->
                val pct = soc.roundToInt()
                if (sev == Severity.CRITICAL) {
                    Alert("car:soc", "电量不足", "剩余电量约 $pct%，请尽快充电", sev, 6500L)
                } else {
                    Alert("car:soc", "电量偏低", "剩余电量约 $pct%，建议规划充电", sev, 5200L)
                }
            }
        }
        car.coolantC?.let { c ->
            val band = when {
                c >= 112 -> Severity.CRITICAL
                c >= 105 -> Severity.WARNING
                else -> null
            }
            step("car:coolant", band, c <= 98) { sev ->
                if (sev == Severity.CRITICAL) {
                    Alert("car:coolant", "水温过高", "冷却液 ${c}°C，请尽快靠边停车检查", sev, 7000L)
                } else {
                    Alert("car:coolant", "水温偏高", "冷却液 ${c}°C，请留意仪表变化", sev, 5600L)
                }
            }
        }
        car.voltageV?.let { v ->
            val band = when {
                v <= 11.2f -> Severity.CRITICAL
                v <= 12.0f -> Severity.WARNING
                else -> null
            }
            val txt = String.format(Locale.US, "%.1f", v)
            step("car:voltage", band, v >= 12.4f) { sev ->
                if (sev == Severity.CRITICAL) {
                    Alert("car:voltage", "车辆电压过低", "车辆上报 ${txt}V，请核对仪表提示", sev, 6500L)
                } else {
                    Alert("car:voltage", "车辆电压偏低", "车辆上报 ${txt}V，请留意电压变化", sev, 5200L)
                }
            }
        }
        return out
    }
}