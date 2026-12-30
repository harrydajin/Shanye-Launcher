package com.example.carlauncher.plugin

import com.example.carlauncher.plugin.VehicleDataBridge.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleDataBridgeTest {

    @Test fun speedOnlyReportsExpireAndNextDeadlineTracksOldestField() {
        val speed = VehicleDataBridge.Snapshot(receivedAtMs = 1000L, speedKph = 5f, speedAtMs = 1000L)
        assertEquals(13000L, speed.nextExpiryMs())
        assertFalse(speed.fresh(13001L).hasAny)
        val mix = VehicleDataBridge.merge(speed, VehicleDataBridge.Snapshot(receivedAtMs = 3000L, fuelPct = 0f))
        assertEquals(13000L, IslandScenePolicy.from(mix, DrivingTracker()).validUntilMs)
        val remaining = IslandScenePolicy.from(mix.fresh(13001L), DrivingTracker())
        assertEquals(15000L, remaining.validUntilMs)
        assertNull(remaining.speedKph)
        assertEquals(0f, remaining.fuelPct)
    }

    private fun snap(
        energy: String? = "fuel",
        fuel: Float? = 62f,
        soc: Float? = null,
        coolant: Float? = 88f,
        voltage: Float? = 13.9f,
        rpm: Float? = 1800f,
        speed: Float? = null,
        now: Long = 1_000L
    ): VehicleDataBridge.Snapshot? = VehicleDataBridge.parseReadings(
        energyRaw = energy,
        fuelPctRaw = fuel,
        socPctRaw = soc,
        coolantRaw = coolant,
        voltageRaw = voltage,
        rpmRaw = rpm,
        speedRaw = speed,
        nowMs = now
    )

    @Test fun oilCarParsesRealFieldsAndNoSoc() {
        val s = snap(soc = 99f)!!
        assertEquals("fuel", s.energy)
        assertEquals(62f, s.fuelPct)
        assertNull("油车绝不能带 SOC 字段", s.socPct)
        assertEquals(listOf(Kind.FUEL, Kind.COOLANT, Kind.VOLTAGE, Kind.RPM), VehicleDataBridge.kindsOf(s))
        assertEquals(1_000L, s.fieldAtMs[Kind.FUEL])
    }

    @Test fun evCarDropsFuelAndShowsSoc() {
        val s = snap(energy = "ev", fuel = 62f, soc = 78f, coolant = null, voltage = 14.1f, rpm = null)!!
        assertEquals("ev", s.energy)
        assertNull(s.fuelPct)
        assertEquals(78f, s.socPct)
        assertFalse(VehicleDataBridge.kindsOf(s).contains(Kind.FUEL))
        assertTrue(VehicleDataBridge.kindsOf(s).contains(Kind.SOC))
    }

    @Test fun hybridKeepsBothFuelAndSoc() {
        val s = snap(energy = "hybrid", fuel = 50f, soc = 70f)!!
        assertTrue(VehicleDataBridge.kindsOf(s).containsAll(listOf(Kind.FUEL, Kind.SOC)))
    }

    @Test fun energyInferredFromOnlySoc() {
        val s = snap(energy = null, fuel = null, soc = 55f, coolant = null, voltage = null, rpm = null)!!
        assertEquals("ev", s.energy)
        assertEquals(listOf(Kind.SOC), VehicleDataBridge.kindsOf(s))
    }

    @Test fun invalidValuesDroppedAndNoFakeCards() {
        val s = snap(fuel = 150f, soc = 101f, coolant = 300f, voltage = 2f, rpm = -5f, speed = 999f)
        assertNull(s)
        val partial = snap(fuel = 50f, coolant = 999f, voltage = Float.NaN, rpm = null)!!
        assertEquals(50f, partial.fuelPct!!, 0.001f)
        assertEquals(listOf(Kind.FUEL), VehicleDataBridge.kindsOf(partial))
    }

    @Test fun mergeKeepsOldFieldWithinGrace() {
        val old = snap(fuel = 62f, coolant = 88f, voltage = 13.9f, rpm = 1800f, now = 1_000L)!!
        val fresh = VehicleDataBridge.parseReadings(null, null, null, null, null, 2200f, null, 5_000L)!!
        val merged = VehicleDataBridge.merge(old, fresh, 5_000L)
        assertEquals(62f, merged.fuelPct)
        assertEquals(88, merged.coolantC)
        assertEquals(13.9f, merged.voltageV)
        assertEquals(2200, merged.rpm)
        assertEquals(1_000L, merged.fieldAtMs[Kind.FUEL])
        assertEquals(5_000L, merged.fieldAtMs[Kind.RPM])
    }

    @Test fun mergeDropsSingleFieldAfterFieldGrace() {
        val old = snap(fuel = 62f, coolant = 88f, voltage = null, rpm = null, now = 1_000L)!!
        // 13 秒后只上报了转速：油量/水温已超过 12 秒字段宽限期，必须撤掉
        val fresh = VehicleDataBridge.parseReadings(null, null, null, null, null, 2000f, null, 14_000L)!!
        val merged = VehicleDataBridge.merge(old, fresh, 14_000L)
        assertNull(merged.fuelPct)
        assertNull(merged.coolantC)
        assertEquals(2000, merged.rpm)
        assertEquals(listOf(Kind.RPM), VehicleDataBridge.kindsOf(merged))
    }

    @Test fun mergeDropsAllAfterTotalGap() {
        val old = snap(fuel = 62f, coolant = 88f, voltage = 13.9f, rpm = 1800f, now = 1_000L)!!
        val fresh = VehicleDataBridge.parseReadings(null, null, null, null, null, 2000f, null, 32_000L)!!
        val merged = VehicleDataBridge.merge(old, fresh, 32_000L)
        assertNull(merged.fuelPct)
        assertEquals(listOf(Kind.RPM), VehicleDataBridge.kindsOf(merged))
    }

    @Test fun mergeEnergySwitchResetsFields() {
        val old = snap(fuel = 62f, coolant = 88f, voltage = null, rpm = null, now = 1_000L)!!
        val fresh = VehicleDataBridge.parseReadings("ev", 62f, 80f, null, 14.0f, null, null, 2_000L)!!
        val merged = VehicleDataBridge.merge(old, fresh, 2_000L)
        assertNull(merged.fuelPct)
        assertNull(merged.coolantC)
        assertEquals(80f, merged.socPct)
        assertEquals(14.0f, merged.voltageV)
        assertEquals(listOf(Kind.SOC, Kind.VOLTAGE), VehicleDataBridge.kindsOf(merged))
    }

    @Test fun freshExpiresFieldsIndependentlyAndNextExpiryWorks() {
        val old = snap(fuel = 62f, coolant = null, voltage = null, rpm = null, now = 1_000L)!!
        val fresh = VehicleDataBridge.parseReadings(null, null, null, null, null, 1800f, null, 4_000L)!!
        val merged = VehicleDataBridge.merge(old, fresh, 4_000L)
        // 油量 1s 上报，转速 4s 上报；最早到期是油量 13s
        assertEquals(1_000L + VehicleDataBridge.FIELD_STALE_MS, merged.nextExpiryMs())
        val at13001 = merged.fresh(13_001L)
        assertNull(at13001.fuelPct)
        assertEquals(1800, at13001.rpm)
        // fresh() 会同步清掉已过期字段的时间戳
        assertFalse(at13001.fieldAtMs.containsKey(Kind.FUEL))
        val at16001 = merged.fresh(16_001L)
        assertFalse(at16001.hasAny)
        assertNull(at16001.nextExpiryMs())
    }

    @Test fun speedUsesOwnTimestampInsteadOfRpmField() {
        val old = snap(fuel = 62f, coolant = null, voltage = null, rpm = 1800f, speed = 60f, now = 1_000L)!!
        val fresh = VehicleDataBridge.parseReadings(null, null, null, null, null, 2200f, null, 8_000L)!!
        val merged = VehicleDataBridge.merge(old, fresh, 8_000L)
        assertEquals(60f, merged.speedKph)
        assertEquals(1_000L, merged.speedAtMs)
        // 转速 8s 仍在；车速 1s 报的，13.001s 时已超过 12s 宽限期，必须单独撤下
        val later = merged.fresh(13_001L)
        assertNull(later.speedKph)
        assertEquals(0L, later.speedAtMs)
        assertEquals(2200, later.rpm)
    }

    @Test fun mergeDropsStaleSpeedWhenFreshOnlyHasRpm() {
        val old = snap(fuel = null, coolant = null, voltage = null, rpm = 1800f, speed = 60f, now = 1_000L)!!
        val fresh = VehicleDataBridge.parseReadings(null, null, null, null, null, 2000f, null, 14_000L)!!
        val merged = VehicleDataBridge.merge(old, fresh, 14_000L)
        assertNull(merged.speedKph)
        assertEquals(2000, merged.rpm)
    }

    @Test fun energyLabelMapsTypes() {
        assertEquals("油车", VehicleDataBridge.energyLabel("fuel"))
        assertEquals("电车", VehicleDataBridge.energyLabel("EV"))
        assertEquals("混动", VehicleDataBridge.energyLabel("hybrid"))
    }
}