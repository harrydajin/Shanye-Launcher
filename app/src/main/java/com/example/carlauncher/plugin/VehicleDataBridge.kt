package com.example.carlauncher.plugin

import android.content.Intent
import android.os.SystemClock
import kotlin.math.roundToInt

/**
 * 车况数据桥：不绑定具体车型/适配器，由外部 OBD/车机信号桥应用通过显式广播上报真实读数。
 *
 * 广播 action：com.example.carlauncher.VEHICLE_DATA
 * 可选 extra（按车类型自动取舍，读不到就不上报、桌面也就不会出现对应卡片）：
 *   energy      : "fuel"（默认，油车）/ "ev" / "hybrid"
 *   fuel_pct    : 0..100 剩余油量百分比（油车/混动）
 *   soc_pct     : 0..100 动力电池电量百分比（电车/混动）
 *   coolant_c   : 冷却液温度 ℃
 *   voltage_v   : 车辆上报的电压 V（OBD 为控制模块电压）
 *   rpm         : 发动机转速 r/min
 *   speed_kph   : 当前车速 km/h（保留字段，不单独做成卡片）
 *
 * 设计约束：油车不会出现 SOC，电车不会出现油量；所有卡片只在对应字段真实存在时出现。
 * 每个字段独立计时：超过 12 秒没有再次上报的单个字段会被撤下，其他仍在更新的字段不受影响；
 * 超过 30 秒没有任何广播则整组车况数据作废，避免展示过期或编造的数据。
 */
object VehicleDataBridge {
    const val ACTION_VEHICLE_DATA = "com.example.carlauncher.VEHICLE_DATA"
    const val STALE_MS = 30_000L

    /** 单字段宽限期：桥接端偶发一次 NO DATA 时不闪烁，持续断更 12 秒后撤掉该字段 */
    const val FIELD_STALE_MS = 12_000L

    const val EXTRA_ENERGY = "energy"
    const val EXTRA_FUEL_PCT = "fuel_pct"
    const val EXTRA_SOC_PCT = "soc_pct"
    const val EXTRA_COOLANT_C = "coolant_c"
    const val EXTRA_VOLTAGE_V = "voltage_v"
    const val EXTRA_RPM = "rpm"
    const val EXTRA_SPEED_KPH = "speed_kph"

    data class Snapshot(
        val energy: String = "fuel",
        val fuelPct: Float? = null,
        val socPct: Float? = null,
        val coolantC: Int? = null,
        val voltageV: Float? = null,
        val rpm: Int? = null,
        val speedKph: Float? = null,
        val receivedAtMs: Long = 0L,
        /** 各车况字段最近一次真实上报的时间，用于字段级过期 */
        val fieldAtMs: Map<Kind, Long> = emptyMap(),
        /** 车速单独计时：不占 Kind 卡片位，但同样按字段宽限期过期 */
        val speedAtMs: Long = 0L
    ) {
        val isEvOnly: Boolean
            get() = energy.equals("ev", true)

        val hasAny: Boolean
            get() = fuelPct != null || socPct != null || coolantC != null ||
                voltageV != null || rpm != null || speedKph != null

        fun valueAt(kind: Kind): Float? = when (kind) {
            Kind.FUEL -> fuelPct
            Kind.SOC -> socPct
            Kind.COOLANT -> coolantC?.toFloat()
            Kind.VOLTAGE -> voltageV
            Kind.RPM -> rpm?.toFloat()
        }

        fun lastAt(kind: Kind): Long =
            fieldAtMs[kind] ?: if (valueAt(kind) != null) receivedAtMs else 0L

        /** 只保留仍在字段宽限期内的读数（时间轴使用单调时钟 elapsedRealtime，不受系统校时影响） */
        fun fresh(nowMs: Long = SystemClock.elapsedRealtime(), maxAgeMs: Long = FIELD_STALE_MS): Snapshot {
            fun keep(kind: Kind, present: Boolean): Boolean {
                if (!present) return false
                val at = fieldAtMs[kind] ?: receivedAtMs
                return nowMs - at <= maxAgeMs
            }
            val keepFuel = keep(Kind.FUEL, fuelPct != null)
            val keepSoc = keep(Kind.SOC, socPct != null)
            val keepCoolant = keep(Kind.COOLANT, coolantC != null)
            val keepVoltage = keep(Kind.VOLTAGE, voltageV != null)
            val keepRpm = keep(Kind.RPM, rpm != null)
            val newAt = buildMap {
                if (keepFuel) put(Kind.FUEL, lastAt(Kind.FUEL))
                if (keepSoc) put(Kind.SOC, lastAt(Kind.SOC))
                if (keepCoolant) put(Kind.COOLANT, lastAt(Kind.COOLANT))
                if (keepVoltage) put(Kind.VOLTAGE, lastAt(Kind.VOLTAGE))
                if (keepRpm) put(Kind.RPM, lastAt(Kind.RPM))
            }
            val speedAt = if (speedAtMs > 0L) speedAtMs else receivedAtMs
            val keepSpeed = speedKph != null && nowMs - speedAt <= maxAgeMs
            return copy(
                fuelPct = if (keepFuel) fuelPct else null,
                socPct = if (keepSoc) socPct else null,
                coolantC = if (keepCoolant) coolantC else null,
                voltageV = if (keepVoltage) voltageV else null,
                rpm = if (keepRpm) rpm else null,
                speedKph = if (keepSpeed) speedKph else null,
                fieldAtMs = newAt,
                speedAtMs = if (keepSpeed) speedAt else 0L
            )
        }

        /** 最近一个会到期的字段时间，用于精确安排下一次清理 */
        fun nextExpiryMs(maxAgeMs: Long = FIELD_STALE_MS): Long? {
            if (!hasAny) return null
            var next: Long? = null
            fun consider(kind: Kind, present: Boolean) {
                if (!present) return
                val at = lastAt(kind) + maxAgeMs
                if (next == null || at < next!!) next = at
            }
            consider(Kind.FUEL, fuelPct != null)
            consider(Kind.SOC, socPct != null)
            consider(Kind.COOLANT, coolantC != null)
            consider(Kind.VOLTAGE, voltageV != null)
            consider(Kind.RPM, rpm != null)
            if (speedKph != null) {
                val at = (if (speedAtMs > 0L) speedAtMs else receivedAtMs) + maxAgeMs
                if (next == null || at < next!!) next = at
            }
            return next
        }
    }

    enum class Kind { FUEL, SOC, COOLANT, VOLTAGE, RPM }

    /** 根据上报字段推导当前应该存在的卡片；油车不会出现 SOC，电车不会出现油量 */
    fun kindsOf(snapshot: Snapshot): List<Kind> {
        if (!snapshot.hasAny) return emptyList()
        val out = ArrayList<Kind>(4)
        val evOnly = snapshot.energy.equals("ev", true)
        val fuelOnly = snapshot.energy.equals("fuel", true)
        if (!evOnly && snapshot.fuelPct != null) out += Kind.FUEL
        if (!fuelOnly && snapshot.socPct != null) out += Kind.SOC
        if (snapshot.coolantC != null) out += Kind.COOLANT
        if (snapshot.voltageV != null) out += Kind.VOLTAGE
        if (snapshot.rpm != null) out += Kind.RPM
        return out
    }

    fun idOf(kind: Kind): String = when (kind) {
        Kind.FUEL -> "fuel"
        Kind.SOC -> "soc"
        Kind.COOLANT -> "coolant"
        Kind.VOLTAGE -> "voltage"
        Kind.RPM -> "rpm"
    }

    fun energyLabel(energy: String): String = when (energy.lowercase()) {
        "ev" -> "电车"
        "hybrid" -> "混动"
        else -> "油车"
    }

    /** 解析一条车况广播；没有任何有效读数时返回 null（不制造空卡） */
    fun parse(intent: Intent, nowMs: Long): Snapshot? {
        fun num(key: String): Float? {
            if (!intent.hasExtra(key)) return null
            val d = when (val raw = intent.extras?.get(key)) {
                is Number -> raw.toDouble()
                is String -> raw.trim().toDoubleOrNull()
                else -> null
            } ?: return null
            if (d.isNaN() || d.isInfinite()) return null
            return d.toFloat()
        }
        val sampled = parseReadings(
            energyRaw = intent.getStringExtra(EXTRA_ENERGY),
            fuelPctRaw = num(EXTRA_FUEL_PCT),
            socPctRaw = num(EXTRA_SOC_PCT),
            coolantRaw = num(EXTRA_COOLANT_C),
            voltageRaw = num(EXTRA_VOLTAGE_V),
            rpmRaw = num(EXTRA_RPM),
            speedRaw = num(EXTRA_SPEED_KPH),
            nowMs = nowMs
        ) ?: return null
        // 车况桥按轮次发送。慢速协议同一轮的读数可能相差数秒，保留各自采样时间。
        if (intent.getStringExtra("source") != "obdbridge") return sampled
        fun stamp(key: String) = intent.getLongExtra("${key}_sample_ms", nowMs).coerceIn(0L, nowMs)
        return sampled.copy(
            fieldAtMs = sampled.fieldAtMs.mapValues { (kind, _) ->
                stamp(when (kind) {
                    Kind.FUEL -> EXTRA_FUEL_PCT
                    Kind.SOC -> EXTRA_SOC_PCT
                    Kind.COOLANT -> EXTRA_COOLANT_C
                    Kind.VOLTAGE -> EXTRA_VOLTAGE_V
                    Kind.RPM -> EXTRA_RPM
                })
            },
            speedAtMs = if (sampled.speedKph == null) 0L else stamp(EXTRA_SPEED_KPH)
        ).fresh(nowMs).takeIf { it.hasAny }
    }

    /**
     * 纯数据解析入口（不依赖 Android Intent，便于 JVM 单测）。
     * energy 未知/空白时按字段推断并归一化为 fuel/ev/hybrid；不合法的读数直接丢弃。
     */
    fun parseReadings(
        energyRaw: String?,
        fuelPctRaw: Float?,
        socPctRaw: Float?,
        coolantRaw: Float?,
        voltageRaw: Float?,
        rpmRaw: Float?,
        speedRaw: Float?,
        nowMs: Long
    ): Snapshot? {
        val declared = energyRaw?.trim()?.lowercase().orEmpty()
        val energy = when (declared) {
            "ev" -> "ev"
            "hybrid" -> "hybrid"
            "fuel" -> "fuel"
            else -> if (socPctRaw != null && fuelPctRaw == null) "ev" else "fuel"
        }
        val rawFuel = fuelPctRaw?.takeIf { !it.isNaN() && it in 0f..100f }
        val rawSoc = socPctRaw?.takeIf { !it.isNaN() && it in 0f..100f }
        // 按能源类型硬隔离：油车不上报 SOC 卡，电车不上报油量卡，混动两者都可出现
        val fuel = if (energy == "ev") null else rawFuel
        val soc = if (energy == "fuel") null else rawSoc
        val coolant = coolantRaw?.takeIf { !it.isNaN() && it in -40f..160f }?.roundToInt()
        val voltage = voltageRaw?.takeIf { !it.isNaN() && it in 6f..36f }
        val rpm = rpmRaw?.takeIf { !it.isNaN() && it in 0f..12000f }?.roundToInt()
        val speed = speedRaw?.takeIf { !it.isNaN() && it in 0f..300f }
        val fieldAt = buildMap {
            if (fuel != null) put(Kind.FUEL, nowMs)
            if (soc != null) put(Kind.SOC, nowMs)
            if (coolant != null) put(Kind.COOLANT, nowMs)
            if (voltage != null) put(Kind.VOLTAGE, nowMs)
            if (rpm != null) put(Kind.RPM, nowMs)
        }
        val snap = Snapshot(
            energy = energy,
            fuelPct = fuel,
            socPct = soc,
            coolantC = coolant,
            voltageV = voltage,
            rpm = rpm,
            speedKph = speed,
            receivedAtMs = nowMs,
            fieldAtMs = fieldAt,
            speedAtMs = if (speed != null) nowMs else 0L
        )
        return snap.takeIf { it.hasAny }
    }

    /**
     * 新广播只带部分字段时与上一帧合并：
     * - 能源类型变化或与上一帧间隔超过 STALE_MS：完全以新帧为准；
     * - 同一帧里没出现的字段保留旧值，但只有旧字段仍在 FIELD_STALE_MS 内才保留，
     *   这样某个字段断更后不会因为其他字段持续上报而永远留在界面上。
     */
    fun merge(old: Snapshot?, fresh: Snapshot, nowMs: Long = fresh.receivedAtMs): Snapshot {
        if (old == null) return fresh
        if (!old.energy.equals(fresh.energy, ignoreCase = true)) return fresh
        if (fresh.receivedAtMs - old.receivedAtMs > STALE_MS) return fresh

        fun pickFloat(kind: Kind, freshValue: Float?, oldValue: Float?, oldAt: Long): Pair<Float?, Long> {
            if (freshValue != null) return freshValue to (fresh.fieldAtMs[kind] ?: fresh.receivedAtMs)
            if (oldValue != null && nowMs - oldAt <= FIELD_STALE_MS) return oldValue to oldAt
            return null to 0L
        }
        fun pickInt(kind: Kind, freshValue: Int?, oldValue: Int?, oldAt: Long): Pair<Int?, Long> {
            if (freshValue != null) return freshValue to (fresh.fieldAtMs[kind] ?: fresh.receivedAtMs)
            if (oldValue != null && nowMs - oldAt <= FIELD_STALE_MS) return oldValue to oldAt
            return null to 0L
        }
        val (fuel, fuelAt) = pickFloat(Kind.FUEL, fresh.fuelPct, old.fuelPct, old.lastAt(Kind.FUEL))
        val (soc, socAt) = pickFloat(Kind.SOC, fresh.socPct, old.socPct, old.lastAt(Kind.SOC))
        val (coolant, coolantAt) = pickInt(Kind.COOLANT, fresh.coolantC, old.coolantC, old.lastAt(Kind.COOLANT))
        val (voltage, voltageAt) = pickFloat(Kind.VOLTAGE, fresh.voltageV, old.voltageV, old.lastAt(Kind.VOLTAGE))
        val (rpm, rpmAt) = pickInt(Kind.RPM, fresh.rpm, old.rpm, old.lastAt(Kind.RPM))
        fun pickSpeed(): Pair<Float?, Long> {
            if (fresh.speedKph != null) {
                val at = if (fresh.speedAtMs > 0L) fresh.speedAtMs else fresh.receivedAtMs
                return fresh.speedKph to at
            }
            val oldAt = if (old.speedAtMs > 0L) old.speedAtMs else old.receivedAtMs
            if (old.speedKph != null && nowMs - oldAt <= FIELD_STALE_MS) return old.speedKph to oldAt
            return null to 0L
        }
        val (speed, speedAt) = pickSpeed()
        val mergedAt = buildMap {
            if (fuel != null) put(Kind.FUEL, fuelAt)
            if (soc != null) put(Kind.SOC, socAt)
            if (coolant != null) put(Kind.COOLANT, coolantAt)
            if (voltage != null) put(Kind.VOLTAGE, voltageAt)
            if (rpm != null) put(Kind.RPM, rpmAt)
        }
        return Snapshot(
            energy = fresh.energy,
            fuelPct = fuel,
            socPct = soc,
            coolantC = coolant,
            voltageV = voltage,
            rpm = rpm,
            speedKph = speed,
            receivedAtMs = fresh.receivedAtMs,
            fieldAtMs = mergedAt,
            speedAtMs = speedAt
        ).fresh(nowMs)
    }
}