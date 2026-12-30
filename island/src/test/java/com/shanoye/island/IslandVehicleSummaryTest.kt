package com.shanoye.island

import org.junit.Assert.*
import org.junit.Test

class IslandVehicleSummaryTest {
    @Test fun zeroIsRealAndOnlyOwnerReadingsAreIncluded() {
        val car = IslandCar(connected = true, fuelPct = 0f, coolantC = 0, voltageV = 13.91f, rpm = 1800)
        val rows = IslandVehicleSummary.readings(car)
        assertEquals(listOf(VehicleMetric.FUEL, VehicleMetric.COOLANT, VehicleMetric.VOLTAGE), rows.map { it.metric })
        assertEquals(listOf("0%", "0°C", "13.9 V"), rows.map { it.value })
        assertTrue(IslandVehicleSummary.readings(car.copy(connected = false)).isEmpty())
    }

    @Test fun skipsMissingAndInvalidFields() {
        val car = IslandCar(connected = true, voltageV = Float.NaN, coolantC = 900, fuelPct = -1f)
        assertTrue(IslandVehicleSummary.readings(car).isEmpty())
        assertEquals(listOf(VehicleReading(VehicleMetric.CHARGE, "72%")), IslandVehicleSummary.readings(car.copy(socPct = 72f)))
        assertTrue(IslandVehicleSummary.readings(IslandCar(connected = true, rpm = 1500)).isEmpty())
    }

    @Test fun hybridSeparatesFuelChargeAndSupplyEvenWhenPercentagesMatch() {
        val items = IslandVehicleSummary.readings(
            IslandCar(connected = true, fuelPct = 42f, socPct = 42f, voltageV = 14f))
        assertEquals(listOf(VehicleMetric.FUEL, VehicleMetric.CHARGE, VehicleMetric.VOLTAGE),
            items.map { it.metric })
        assertEquals(listOf("42%", "42%", "14.0 V"), items.map { it.value })
    }

    @Test fun onlyBuiltinVehicleCardsReceiveDashboardSymbols() {
        val prefix = "plugin:com.example.carlauncher/"
        assertEquals(VehicleMetric.FUEL, IslandVehicleSummary.metricFor(prefix + "fuel"))
        assertEquals(VehicleMetric.COOLANT, IslandVehicleSummary.metricFor(prefix + "coolant"))
        assertEquals(VehicleMetric.VOLTAGE, IslandVehicleSummary.metricFor(prefix + "voltage"))
        assertEquals(VehicleMetric.CHARGE, IslandVehicleSummary.metricFor(prefix + "soc"))
        assertEquals(VehicleMetric.RPM, IslandVehicleSummary.metricFor(prefix + "rpm"))
        assertNull(IslandVehicleSummary.metricFor("plugin:other.app/fuel"))
        assertNull(IslandVehicleSummary.metricFor(prefix + "traffic"))
    }
}
