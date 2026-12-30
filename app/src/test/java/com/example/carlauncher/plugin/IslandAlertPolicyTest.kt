package com.example.carlauncher.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandAlertPolicyTest {

    private fun car(
        speed: Float? = 0f,
        fuel: Float? = null,
        soc: Float? = null,
        coolant: Int? = null,
        voltage: Float? = null
    ) = IslandCarStatus(
        connected = true,
        speedKph = speed,
        fuelPct = fuel,
        socPct = soc,
        coolantC = coolant,
        voltageV = voltage,
        driving = IslandScenePolicy.isDriving(speed)
    )

    @Test
    fun scenePolicy_drivingThresholdAndSnapshotMapping() {
        assertEquals(false, IslandScenePolicy.isDriving(null))
        assertEquals(false, IslandScenePolicy.isDriving(7.9f))
        assertEquals(true, IslandScenePolicy.isDriving(8f))
        val snap = VehicleDataBridge.Snapshot(fuelPct = 12f, speedKph = 42f, coolantC = 90, voltageV = 12.2f)
        val model = IslandScenePolicy.from(snap)
        assertTrue(model.connected)
        assertTrue(model.driving)
        assertEquals(12f, model.fuelPct)
        assertEquals(42f, model.speedKph)
        assertEquals(false, IslandScenePolicy.from(null).connected)
    }

    @Test
    fun drivingTracker_hasHysteresisAndMinimumHold() {
        val t = DrivingTracker(enterKph = 8f, exitKph = 4f, minHoldMs = 6_000L)
        assertTrue(t.update(10f, 1_000L))
        // 刚进入 6 秒内即使车速掉到 0 也保持行驶态
        assertTrue(t.update(0f, 3_000L))
        assertTrue(t.update(0f, 6_500L))
        // 超过最短保持且低于退出阈值才退出
        assertFalse(t.update(0f, 7_000L))
        // 退出后 4~8 km/h 的回差区间保持非行驶，避免阈值抖动
        assertFalse(t.update(6f, 8_000L))
        assertTrue(t.update(8f, 9_000L))
    }

    @Test
    fun fuelWarningOnceThenEscalateAndRearmWithHysteresis() {
        val p = IslandAlertPolicy()
        // 第一次进入偏低档位 → 提醒一次
        val first = p.evaluate(car(fuel = 14f), 10_000L)
        assertEquals(1, first.size)
        assertEquals("car:fuel", first[0].id)
        assertEquals(IslandAlertPolicy.Severity.WARNING, first[0].severity)
        // 同档位持续上报不重复
        assertTrue(p.evaluate(car(fuel = 13f), 11_000L).isEmpty())
        // 回差未复位（16% 仍处于 15~18 的回差带）后重新掉到 14% 不重复
        assertTrue(p.evaluate(car(fuel = 16f), 12_000L).isEmpty())
        assertTrue(p.evaluate(car(fuel = 14f), 13_000L).isEmpty())
        // 升级到严重档位立即再提醒
        val critical = p.evaluate(car(fuel = 7f), 14_000L)
        assertEquals(1, critical.size)
        assertEquals(IslandAlertPolicy.Severity.CRITICAL, critical[0].severity)
        // 降到警告档位不重复打扰
        assertTrue(p.evaluate(car(fuel = 10f), 15_000L).isEmpty())
        // 加满到 18% 以上复位，下次再低可重新提醒
        assertTrue(p.evaluate(car(fuel = 20f), 16_000L).isEmpty())
        val again = p.evaluate(car(fuel = 14f), 17_000L)
        assertEquals(1, again.size)
        assertEquals(IslandAlertPolicy.Severity.WARNING, again[0].severity)
    }

    @Test
    fun coolantVoltageAndSocAlertsUseIndependentChannels() {
        val p = IslandAlertPolicy()
        val alerts = p.evaluate(
            car(coolant = 106, voltage = 11.8f, soc = 18f),
            100_000L
        )
        assertEquals(setOf("car:coolant", "car:voltage", "car:soc"), alerts.map { it.id }.toSet())
        assertTrue(alerts.all { it.severity == IslandAlertPolicy.Severity.WARNING })
        // 1 秒内同时升级严重档位：被 2 秒总防抖压住，避免同一瞬间连弹多条
        assertTrue(p.evaluate(car(coolant = 113, voltage = 11.0f, soc = 9f), 101_000L).isEmpty())
        // 防抖窗口过后再补发三条严重提醒
        val crit = p.evaluate(car(coolant = 113, voltage = 11.0f, soc = 9f), 103_000L)
        assertEquals(3, crit.size)
        assertTrue(crit.all { it.severity == IslandAlertPolicy.Severity.CRITICAL })
        // 2 秒内不连续弹出多个严重提醒（防抖）
        val p2 = IslandAlertPolicy()
        assertEquals(1, p2.evaluate(car(coolant = 106), 1_000L).size)
        // 1 秒内从警告升到严重：先被 2 秒总防抖压住，冷却窗口过后再补发严重提醒
        assertTrue(p2.evaluate(car(coolant = 113), 2_000L).isEmpty())
        assertEquals(1, p2.evaluate(car(coolant = 113), 4_000L).size)
        // 同档位持续上报不重复
        assertTrue(p2.evaluate(car(coolant = 113), 5_000L).isEmpty())
    }

    @Test
    fun disconnectedCarProducesNoAlerts() {
        val p = IslandAlertPolicy()
        assertTrue(p.evaluate(IslandCarStatus(connected = false, fuelPct = 5f), 1_000L).isEmpty())
    }
}