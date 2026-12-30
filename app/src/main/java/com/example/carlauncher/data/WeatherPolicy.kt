package com.example.carlauncher.data

enum class WeatherStatus(val hint: String) {
    DISABLED("点击开启天气"),
    PERMISSION("点击授权或选城市"),
    LOCATION_OFF("定位关闭，点击选城市"),
    LOCATING("正在定位…"),
    NO_FIX("暂未定位，点击选城市"),
    IP_FAILED("IP 定位失败，点击选城市"),
    LOADING("正在更新…"),
    NETWORK("网络不可用，点按重试"),
    UNAVAILABLE("获取失败，点按重试"),
    READY(""),
}

enum class WeatherSource(val label: String) {
    DEVICE("设备定位"), RECENT("上次位置"), IP("IP 估算"), CITY("常驻城市")
}

internal data class WeatherPoint private constructor(
    val lat: Double,
    val lon: Double,
    val source: WeatherSource,
    val name: String,
    val region: String,
) {
    companion object {
        fun of(lat: Double, lon: Double, source: WeatherSource, name: String = "", region: String = ""): WeatherPoint? {
            val pair = WeatherPolicy.approximate(lat, lon) ?: return null
            val city = name.trim().filterNot(Char::isISOControl).take(40)
            if ((source == WeatherSource.CITY || source == WeatherSource.IP) &&
                (city.isBlank() || city.equals("null", true))) return null
            return WeatherPoint(pair.first, pair.second, source, city, region.filterNot(Char::isISOControl).take(72))
        }
    }
}

internal object WeatherPolicy {
    const val FRESH_MS = 120_000L
    const val RECENT_MS = 3_600_000L
    const val FORECAST_MS = 600_000L

    fun blocker(enabled: Boolean, permission: Boolean, locationOn: Boolean): WeatherStatus? = when {
        !enabled -> WeatherStatus.DISABLED
        !permission -> WeatherStatus.PERMISSION
        !locationOn -> WeatherStatus.LOCATION_OFF
        else -> null
    }

    fun sourceForAge(ageMs: Long): WeatherSource? = when (ageMs) {
        in 0L..FRESH_MS -> WeatherSource.DEVICE
        in (FRESH_MS + 1)..RECENT_MS -> WeatherSource.RECENT
        else -> null
    }

    // Lazy lookups keep the IP service out of the request path until explicitly allowed.
    suspend fun resolve(
        gate: WeatherStatus?, allowIp: Boolean, city: WeatherPoint?,
        device: suspend () -> WeatherPoint?, ip: suspend () -> WeatherPoint?
    ): WeatherPoint? {
        if (gate == WeatherStatus.DISABLED) return null
        if (gate == null) device()?.let { return it }
        if (allowIp) ip()?.let { return it }
        return city
    }

    fun approximate(lat: Double, lon: Double): Pair<Double, Double>? {
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val pair = kotlin.math.round(lat * 10) / 10 to kotlin.math.round(lon * 10) / 10
        return pair.takeUnless { it.first == 0.0 && it.second == 0.0 }
    }
}
