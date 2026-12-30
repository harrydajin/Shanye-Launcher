package com.example.carwallpaper

import kotlin.math.*

/** NOAA 简化太阳位置算法，精度足够驱动壁纸明暗变化。 */
object Solar {
    data class Pos(val elevationDeg: Float, val azimuthDeg: Float)

    fun position(latDeg: Double, lonDeg: Double, utcMillis: Long): Pos {
        val d = utcMillis / 86_400_000.0 + 2_440_587.5
        val n = d - 2_451_545.0

        val meanLon = norm360(280.460 + 0.9856474 * n)
        val meanAnom = norm360(357.528 + 0.9856003 * n)
        val g = Math.toRadians(meanAnom)
        val eclLon = norm360(meanLon + 1.915 * sin(g) + 0.020 * sin(2.0 * g))
        val lambda = Math.toRadians(eclLon)
        val eps = Math.toRadians(23.439 - 0.0000004 * n)

        val sinDec = sin(eps) * sin(lambda)
        val dec = asin(sinDec)
        val ra = norm360(
            Math.toDegrees(atan2(cos(eps) * sin(lambda), cos(lambda)))
        )

        val gmstHours = norm360((18.697374558 + 24.06570982441908 * n) * 15.0) / 15.0
        val localSiderealDeg = norm360(gmstHours * 15.0 + lonDeg)
        val hourAngle = Math.toRadians(norm360(localSiderealDeg - ra))
        val lat = Math.toRadians(latDeg)

        val sinAlt = sin(lat) * sinDec + cos(lat) * cos(dec) * cos(hourAngle)
        val alt = asin(sinAlt.coerceIn(-1.0, 1.0))

        val az = atan2(
            sin(hourAngle),
            cos(hourAngle) * sin(lat) - tan(dec) * cos(lat)
        )
        val azDeg = norm360(Math.toDegrees(az) + 180.0)

        return Pos(Math.toDegrees(alt).toFloat(), azDeg.toFloat())
    }

    private fun norm360(v: Double): Double {
        var x = v % 360.0
        if (x < 0.0) x += 360.0
        return x
    }
}