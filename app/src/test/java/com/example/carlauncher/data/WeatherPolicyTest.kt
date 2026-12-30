package com.example.carlauncher.data

import org.junit.Assert.*
import org.junit.Test

class WeatherPolicyTest {
    @Test fun cloudLoginCannotReplaceWeatherConsent() {
        assertEquals(WeatherStatus.DISABLED, WeatherPolicy.blocker(false, true, true))
        assertEquals(WeatherStatus.DISABLED, WeatherPolicy.blocker(false, false, false))
    }

    @Test fun permissionAndDeviceSwitchAreSeparate() {
        assertEquals(WeatherStatus.PERMISSION, WeatherPolicy.blocker(true, false, false))
        assertEquals(WeatherStatus.PERMISSION, WeatherPolicy.blocker(true, false, true))
        assertEquals(WeatherStatus.LOCATION_OFF, WeatherPolicy.blocker(true, true, false))
        assertNull(WeatherPolicy.blocker(true, true, true))
    }

    @Test fun onlyRoundedCoordinatesCanReachWeatherServices() {
        assertEquals(32.1 to 118.8, WeatherPolicy.approximate(32.123456, 118.768412))
        assertEquals(-23.6 to -46.6, WeatherPolicy.approximate(-23.5612, -46.6123))
        assertEquals(0.0 to 110.0, WeatherPolicy.approximate(0.0, 110.0))
    }

    @Test fun noFabricatedCityWhenFixIsMissingOrInvalid() {
        assertNull(WeatherPolicy.approximate(0.0, 0.0))
        assertNull(WeatherPolicy.approximate(91.0, 111.0))
        assertNull(WeatherPolicy.approximate(4.0, -181.0))
        assertNull(WeatherPolicy.approximate(Double.NaN, 100.0))
        assertNull(WeatherPolicy.approximate(34.0, Double.POSITIVE_INFINITY))
    }
}
