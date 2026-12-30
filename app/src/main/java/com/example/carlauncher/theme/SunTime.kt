package com.example.carlauncher.theme

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/**
 * 本地日出日落计算（NOAA 简化版，误差通常在 1-3 分钟内，车机场景足够）。
 * 不联网、不依赖定位回调，只要经纬度就能算。
 */
object SunTime {

    /** 返回 (日出, 日落)，极昼/极夜时返回兜底值 */
    fun sunriseSunset(
        date: LocalDate,
        lat: Double,
        lon: Double,
        zone: ZoneId = ZoneId.systemDefault()
    ): Pair<LocalTime, LocalTime> {
        val n = date.dayOfYear.toDouble()

        // 太阳赤纬（度）近似
        val declDeg = 23.44 * sin(Math.toRadians(360.0 / 365.0 * (n - 81)))
        val decl = Math.toRadians(declDeg)
        val latRad = Math.toRadians(lat)

        // 时角：cos(H) = (sin(-0.833°) - sin(lat)sin(decl)) / (cos(lat)cos(decl))
        val cosH = (sin(Math.toRadians(-0.833)) - sin(latRad) * sin(decl)) /
                (cos(latRad) * cos(decl))

        // 极昼 / 极夜兜底
        if (cosH > 1.0) return LocalTime.of(6, 0) to LocalTime.of(18, 0)   // 极夜
        if (cosH < -1.0) return LocalTime.of(0, 0) to LocalTime.of(23, 59)  // 极昼

        val hDeg = Math.toDegrees(acos(cosH))

        // 时区偏移（小时）：ZoneOffset 只有 totalSeconds，这里换算成小时
        val offsetSeconds = zone.rules.getOffset(date.atStartOfDay(zone).toInstant()).totalSeconds
        val offsetHours = offsetSeconds / 3600.0

        // 真太阳时正午（小时） ≈ 12 - 经度/15 + 时区偏移
        val solarNoon = 12.0 - lon / 15.0 + offsetHours
        val sunriseH = solarNoon - hDeg / 15.0
        val sunsetH = solarNoon + hDeg / 15.0

        return toLocalTime(sunriseH) to toLocalTime(sunsetH)
    }

    private fun toLocalTime(hours: Double): LocalTime {
        var h = hours
        while (h < 0) h += 24.0
        while (h >= 24.0) h -= 24.0
        val hh = h.toInt()
        val mm = ((h - hh) * 60).toInt().coerceIn(0, 59)
        return LocalTime.of(hh, mm)
    }

    /**
     * 计算 darkness：
     *  1.0 = 深夜，0.0 = 白天，中间连续变化。
     *
     * 过渡窗口只留日落/日出前后各 20 分钟（共 40 分钟）。原来给的是各 1 小时，
     * 加上没定位时那张"6:00/18:00"的固定表，实际会出现长达两小时的半灰状态 ——
     * 现在主题是按 0.5 分界的定版色板，窗口窄一点，天黑的时刻才跟眼睛对得上。
     */
    fun calcDarkness(
        now: LocalTime,
        sunrise: LocalTime,
        sunset: LocalTime
    ): Float {
        val nowMin = now.hour * 60f + now.minute
        val srMin = sunrise.hour * 60f + sunrise.minute
        val ssMin = sunset.hour * 60f + sunset.minute

        val dawnStart = srMin - 20f
        val dawnEnd = srMin + 20f
        val duskStart = ssMin - 20f
        val duskEnd = ssMin + 20f

        return when {
            nowMin < dawnStart -> 1f                       // 深夜
            nowMin < dawnEnd -> 1f - smooth((nowMin - dawnStart) / 40f)  // 清晨渐亮
            nowMin < duskStart -> 0f                       // 白天
            nowMin < duskEnd -> smooth((nowMin - duskStart) / 40f)       // 黄昏渐暗
            else -> 1f                                     // 入夜
        }
    }

    /** 平滑条带：让过渡起止不"折角" */
    private fun smooth(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 无定位时的兜底：按 6:00-18:00 判断 */
    fun fallbackDarkness(now: LocalTime): Float {
        val m = now.hour * 60 + now.minute
        return when {
            m < 6 * 60 -> 1f
            m < 7 * 60 -> 1f - (m - 360) / 60f
            m < 17 * 60 -> 0f
            m < 19 * 60 -> (m - 1020) / 120f
            else -> 1f
        }
    }
}
