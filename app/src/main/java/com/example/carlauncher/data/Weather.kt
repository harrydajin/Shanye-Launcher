package com.example.carlauncher.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class WeatherState(
    val ok: Boolean = false,
    /** 已经拿到过一次数据，即使这次刷新失败也还能显示旧的 */
    val hasData: Boolean = false,
    val tempC: Int? = null,
    val text: String = "",
    /** 当前天气的 WMO 代码，界面按它选图标 */
    val code: Int? = null,
    val place: String = "",
    val source: WeatherSource? = null,
    val updatedAt: Long = 0L,
    val status: WeatherStatus = WeatherStatus.DISABLED,
    /** 风向 + 风力（级），首页天气卡第二行用 */
    val windDir: String = "",
    val windScale: Int = 0,
    /** 明天 / 后天：最高温、最低温、天气代码 */
    val day1Max: Int? = null,
    val day1Min: Int? = null,
    val day1Code: Int? = null,
    val day2Max: Int? = null,
    val day2Min: Int? = null,
    val day2Code: Int? = null,
    /** 空气质量指数（US AQI），拿不到就是 null */
    val aqi: Int? = null,
    /** 相对湿度 %，稿子上天气卡写的是"空气 优 · 湿度 38%" */
    val humidity: Int? = null,
    /** 今天：最高温 / 最低温 */
    val day0Max: Int? = null,
    val day0Min: Int? = null,
) {
    val timeLabel: String
        get() = if (updatedAt > 0) {
            val format = if (android.text.format.DateUtils.isToday(updatedAt)) "HH:mm" else "MM-dd HH:mm"
            java.text.SimpleDateFormat(format, java.util.Locale.CHINA).format(java.util.Date(updatedAt))
        } else "时间未知"

    val locationLabel: String
        get() = when (source) {
            WeatherSource.IP -> "$place · IP"
            WeatherSource.CITY -> place
            WeatherSource.RECENT -> "上次位置"
            else -> if (place.isNotBlank()) place else "本地"
        }

    val summary: String
        get() = when {
            !hasData -> status.hint
            !ok -> if (updatedAt > 0) "$text · $timeLabel 缓存" else "$text · 上次天气"
            else -> text
        }

    val aqiText: String
        get() {
            val a = aqi ?: return ""
            val grade = when {
                a <= 50 -> "优"
                a <= 100 -> "良"
                a <= 150 -> "轻度"
                a <= 200 -> "中度"
                a <= 300 -> "重度"
                else -> "严重"
            }
            return "$grade $a"
        }
}

object WeatherRepo {

    private const val PREF = "car_launcher_prefs"
    private const val KEY_PLACE = "weather_place"
    private const val KEY_TEMP = "weather_temp"
    private const val KEY_TEXT = "weather_text"
    private const val KEY_EXTRA = "weather_extra"

    val state = MutableStateFlow(WeatherState())

    // Serialized on Main. Foreground taps may retry failures immediately.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var active: Job? = null
    private var retryAt = 0L

    private const val KEY_SOURCE = "weather_source"
    private const val KEY_TIME = "weather_updated"
    private const val KEY_IP = "allow_ip_city"
    private const val KEY_CITY = "home_city"
    private const val KEY_FIX = "rounded_fix"
    private const val KEY_FIX_TIME = "fix_at"

    // Keep consent, locations and weather outside the exportable desktop layout.
    private fun sp(ctx: Context) = ctx.applicationContext
        .getSharedPreferences("weather_access", Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context) = sp(ctx).getBoolean("approximate_weather", false)
    fun allowsIp(ctx: Context) = isEnabled(ctx) && sp(ctx).getBoolean(KEY_IP, false)
    internal fun city(ctx: Context) = WeatherPlaces.decode(sp(ctx).getString(KEY_CITY, null), WeatherSource.CITY)

    private fun discardLegacy(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .remove(KEY_TEMP).remove(KEY_PLACE).remove(KEY_TEXT).remove(KEY_EXTRA).apply()
    }

    @androidx.annotation.MainThread
    fun setEnabled(ctx: Context, enabled: Boolean) {
        active?.cancel()
        retryAt = 0L
        if (!enabled) {
            sp(ctx).edit().clear().apply()
            discardLegacy(ctx)
            state.value = WeatherState()
        } else {
            sp(ctx).edit().putBoolean("approximate_weather", true).apply()
            refreshAsync(ctx, force = true)
        }
    }

    @androidx.annotation.MainThread
    internal fun configure(ctx: Context, allowIp: Boolean, city: WeatherPoint?) {
        if (!isEnabled(ctx)) return
        require(city == null || city.source == WeatherSource.CITY)
        active?.cancel()
        val p = sp(ctx).edit().putBoolean(KEY_IP, allowIp)
        if (city == null) p.remove(KEY_CITY) else p.putString(KEY_CITY, WeatherPlaces.encode(city))
        // Don't show a previous city's temperature under a new label or after revoking IP lookup.
        if (state.value.source !in listOf(WeatherSource.DEVICE, WeatherSource.RECENT)) {
            p.remove(KEY_TEMP).remove(KEY_TEXT).remove(KEY_EXTRA).remove(KEY_PLACE).remove(KEY_TIME).remove(KEY_SOURCE)
            state.value = WeatherState(status = WeatherStatus.LOCATING)
        }
        p.apply()
        refreshAsync(ctx, force = true)
    }

    private fun permitted(ctx: Context, permission: String) =
        ctx.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun blocker(ctx: Context): WeatherStatus? {
        val enabled = isEnabled(ctx)
        val allowed = enabled && (permitted(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ||
            permitted(ctx, Manifest.permission.ACCESS_FINE_LOCATION))
        val locationOn = allowed && runCatching {
            val manager = ctx.getSystemService(LocationManager::class.java)
            manager != null && LocationManagerCompat.isLocationEnabled(manager)
        }.getOrDefault(false)
        return WeatherPolicy.blocker(enabled, allowed, locationOn)
    }

    private fun gate(ctx: Context): WeatherStatus? {
        val reason = blocker(ctx) ?: return null
        if (reason == WeatherStatus.DISABLED) return reason
        if (sp(ctx).contains(KEY_FIX)) sp(ctx).edit().remove(KEY_FIX).remove(KEY_FIX_TIME).apply()
        return reason.takeUnless { allowsIp(ctx) || city(ctx) != null }
    }

    /** A foreground-only check also handles a fix that arrives after the initial request. */
    suspend fun monitor(ctx: Context) {
        val app = ctx.applicationContext
        while (true) {
            if (isEnabled(app)) {
                val due = SystemClock.elapsedRealtime() >= retryAt
                val checkDevice = !due && active?.isActive != true &&
                    state.value.source != WeatherSource.DEVICE && blocker(app) == null
                val recovered = checkDevice && withContext(Dispatchers.IO) {
                    lastSystemFix(app)?.point?.source == WeatherSource.DEVICE
                }
                refreshAsync(app, force = recovered)
            }
            kotlinx.coroutines.delay(30_000)
        }
    }

    /** Import old temperature data once, without guessing its age or original location. */
    fun primeFromCache(ctx: Context) {
        if (state.value.hasData || !isEnabled(ctx)) return
        val p = sp(ctx)
        val old = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (old.contains(KEY_TEMP)) {
            if (!p.contains(KEY_TEMP)) runCatching {
                p.edit().putInt(KEY_TEMP, old.getInt(KEY_TEMP, Int.MIN_VALUE))
                    .putString(KEY_TEXT, old.getString(KEY_TEXT, null)).apply()
            }
            discardLegacy(ctx)
        }
        if (gate(ctx) != null) return
        val source = WeatherSource.values().firstOrNull { it.name == p.getString(KEY_SOURCE, null) }
        if (source == WeatherSource.IP && !allowsIp(ctx)) return
        if (source == WeatherSource.CITY && city(ctx) == null) return
        if (source in listOf(WeatherSource.DEVICE, WeatherSource.RECENT) && blocker(ctx) != null) return
        val t = p.getInt(KEY_TEMP, Int.MIN_VALUE)
        val text = p.getString(KEY_TEXT, null)
        if (t != Int.MIN_VALUE && !text.isNullOrBlank()) {
            val extra = parseExtra(p.getString(KEY_EXTRA, "").orEmpty())
            state.value = WeatherState(
                ok = false,
                hasData = true,
                tempC = t,
                place = p.getString(KEY_PLACE, "").orEmpty(),
                source = source,
                updatedAt = p.getLong(KEY_TIME, 0L),
                text = text,
                status = WeatherStatus.READY,
                windDir = extra.getOrNull(0).orEmpty(),
                windScale = extra.getOrNull(1)?.toIntOrNull() ?: 0,
                code = extra.getOrNull(9)?.toIntOrNull(),
                day1Max = extra.getOrNull(2)?.toIntOrNull(),
                day1Min = extra.getOrNull(3)?.toIntOrNull(),
                day1Code = extra.getOrNull(4)?.toIntOrNull(),
                day2Max = extra.getOrNull(5)?.toIntOrNull(),
                day2Min = extra.getOrNull(6)?.toIntOrNull(),
                day2Code = extra.getOrNull(7)?.toIntOrNull(),
                aqi = extra.getOrNull(8)?.toIntOrNull(),
                humidity = extra.getOrNull(10)?.toIntOrNull(),
                day0Max = extra.getOrNull(11)?.toIntOrNull(),
                day0Min = extra.getOrNull(12)?.toIntOrNull()
            )
        }
    }

    private fun parseExtra(s: String): List<String> = s.split('|')

    private fun encodeExtra(w: WeatherState): String = listOf(
        w.windDir,
        w.windScale.toString(),
        w.day1Max?.toString().orEmpty(),
        w.day1Min?.toString().orEmpty(),
        w.day1Code?.toString().orEmpty(),
        w.day2Max?.toString().orEmpty(),
        w.day2Min?.toString().orEmpty(),
        w.day2Code?.toString().orEmpty(),
        w.aqi?.toString().orEmpty(),
        w.code?.toString().orEmpty(),
        w.humidity?.toString().orEmpty(),
        w.day0Max?.toString().orEmpty(),
        w.day0Min?.toString().orEmpty()
    ).joinToString("|")

    fun refreshAsync(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        scope.launch {
            val gate = gate(app)
            val prev = state.value.source
            if (prev in listOf(WeatherSource.DEVICE, WeatherSource.RECENT) && blocker(app) != null) {
                active?.cancel()
                state.value = WeatherState(status = gate ?: WeatherStatus.LOCATING)
                retryAt = 0L
            }
            if (gate != null) {
                active?.cancel()
                state.value = WeatherState(status = gate)
                retryAt = 0L
                return@launch
            }
            if (active?.isActive == true || (!force && SystemClock.elapsedRealtime() < retryAt)) return@launch
            active = launch { refresh(app) }
        }
    }

    private fun failed(ctx: Context, reason: WeatherStatus) {
        val gate = gate(ctx)
        state.value = if (gate != null) WeatherState(status = gate)
            else state.value.copy(ok = false, status = reason)
        retryAt = if (gate == null) SystemClock.elapsedRealtime() + 90_000 else 0L
    }

    private suspend fun refresh(ctx: Context) {
        try {
            val deviceGate = blocker(ctx)
            val useIp = allowsIp(ctx)
            val fallback = city(ctx)
            if (!state.value.hasData) state.value = WeatherState(status = WeatherStatus.LOCATING)
            val point = WeatherPolicy.resolve(deviceGate, useIp, fallback,
                device = { resolveLocation(ctx, useIp || fallback != null) },
                ip = {
                    withContext(Dispatchers.IO) {
                        if (!allowsIp(ctx)) null else runCatching { WeatherPlaces.lookupIp() }.getOrNull()
                    }
                }
            ) ?: return failed(ctx, if (useIp) WeatherStatus.IP_FAILED else WeatherStatus.NO_FIX)
            if (!permittedSource(ctx, point)) return failed(ctx, WeatherStatus.NO_FIX)
            if (!state.value.hasData) state.value = WeatherState(status = WeatherStatus.LOADING, place = point.name)
            val zone = java.net.URLEncoder.encode(java.util.TimeZone.getDefault().id, "UTF-8")
            val weather = withContext(Dispatchers.IO) { doFetch(point.lat, point.lon, zone) }
                .copy(place = point.name, source = point.source, updatedAt = System.currentTimeMillis())
            if (!permittedSource(ctx, point)) return failed(ctx, WeatherStatus.NO_FIX)
            store(ctx, weather)
            retryAt = SystemClock.elapsedRealtime() + WeatherPolicy.FORECAST_MS
            val aqi = withContext(Dispatchers.IO) {
                if (permittedSource(ctx, point)) fetchAqi(point.lat, point.lon, zone) else null
            }
            if (aqi != null && permittedSource(ctx, point)) store(ctx, weather.copy(aqi = aqi))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            android.util.Log.w("WeatherRepo", "天气刷新失败 " + e.javaClass.simpleName)
            failed(ctx, if (e is java.io.IOException) WeatherStatus.NETWORK else WeatherStatus.UNAVAILABLE)
        }
    }

    private fun permittedSource(ctx: Context, point: WeatherPoint) = when (point.source) {
        WeatherSource.DEVICE, WeatherSource.RECENT -> blocker(ctx) == null
        WeatherSource.IP -> allowsIp(ctx)
        WeatherSource.CITY -> isEnabled(ctx) && city(ctx) == point
    }

    private fun doFetch(lat: Double, lon: Double, timezone: String): WeatherState {
        val url = java.net.URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code,wind_speed_10m,wind_direction_10m,relative_humidity_2m" +
                "&daily=temperature_2m_max,temperature_2m_min,weather_code" +
                "&forecast_days=3&timezone=$timezone"
        )
        val conn = url.openConnection() as java.net.HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        conn.requestMethod = "GET"
        val body = try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }

        val root = org.json.JSONObject(body)
        val cur = root.getJSONObject("current")
        val temp = Math.round(cur.getDouble("temperature_2m")).toInt()
        val code = cur.optInt("weather_code", -1)
        val text = describe(code)

        // 风：代码里只有 km/h，换算成"几级"更像车机上习惯的说法
        val windKmh = cur.optDouble("wind_speed_10m", 0.0)
        val windDir = windDirName(cur.optDouble("wind_direction_10m", -1.0))
        val windScale = beaufort(windKmh)
        val humidity = cur.optDouble("relative_humidity_2m", -1.0)
            .takeIf { it >= 0 }?.let { Math.round(it).toInt() }

        // 明天 / 后天：daily 是三个等长数组，下标 0 是今天
        var d1Max: Int? = null; var d1Min: Int? = null; var d1Code: Int? = null
        var d2Max: Int? = null; var d2Min: Int? = null; var d2Code: Int? = null
        var d0Max: Int? = null; var d0Min: Int? = null
        runCatching {
            val daily = root.getJSONObject("daily")
            val maxs = daily.getJSONArray("temperature_2m_max")
            val mins = daily.getJSONArray("temperature_2m_min")
            val codes = daily.getJSONArray("weather_code")
            if (maxs.length() >= 3) {
                d0Max = Math.round(maxs.getDouble(0)).toInt()
                d0Min = Math.round(mins.getDouble(0)).toInt()
                d1Max = Math.round(maxs.getDouble(1)).toInt()
                d1Min = Math.round(mins.getDouble(1)).toInt()
                d1Code = codes.optInt(1, -1)
                d2Max = Math.round(maxs.getDouble(2)).toInt()
                d2Min = Math.round(mins.getDouble(2)).toInt()
                d2Code = codes.optInt(2, -1)
            }
        }

        return WeatherState(
            status = WeatherStatus.READY,
            ok = true,
            hasData = true,
            tempC = temp,
            text = text,
            code = code,
            windDir = windDir,
            windScale = windScale,
            day1Max = d1Max, day1Min = d1Min, day1Code = d1Code,
            day2Max = d2Max, day2Min = d2Min, day2Code = d2Code,
            humidity = humidity,
            day0Max = d0Max,
            day0Min = d0Min
        )

    }

    private fun store(ctx: Context, w: WeatherState) {
        sp(ctx).edit()
            .putInt(KEY_TEMP, requireNotNull(w.tempC))
            .putString(KEY_TEXT, w.text)
            .putString(KEY_PLACE, w.place)
            .putLong(KEY_TIME, w.updatedAt)
            .putString(KEY_SOURCE, w.source?.name)
            .putString(KEY_EXTRA, encodeExtra(w))
            .apply()

        state.value = w
    }

    private data class TimedFix(val point: WeatherPoint, val at: Long)

    private fun fix(location: Location): TimedFix? {
        val age = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L
        val source = WeatherPolicy.sourceForAge(age) ?: return null
        val point = WeatherPoint.of(location.latitude, location.longitude, source) ?: return null
        return TimedFix(point, System.currentTimeMillis() - age)
    }

    @SuppressLint("MissingPermission")
    private fun lastSystemFix(ctx: Context): TimedFix? {
        val manager = ctx.getSystemService(LocationManager::class.java) ?: return null
        return listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { name -> runCatching { manager.getLastKnownLocation(name)?.let(::fix) }.getOrNull() }
            .maxByOrNull { it.at }
    }

    /** A saved fix retains its original timestamp across refreshes and reboots. */
    private suspend fun resolveLocation(ctx: Context, hasFallback: Boolean): WeatherPoint? {
        val p = sp(ctx)
        val previous = p.getLong(KEY_FIX_TIME, 0L)
        val saved = if (System.currentTimeMillis() - previous in 0L..WeatherPolicy.RECENT_MS) {
            WeatherPlaces.decode(p.getString(KEY_FIX, null), WeatherSource.RECENT)?.let { TimedFix(it, previous) }
        } else {
            if (previous != 0L) p.edit().remove(KEY_FIX).remove(KEY_FIX_TIME).apply()
            null
        }
        val best = withContext(Dispatchers.IO) {
            val last = lastSystemFix(ctx)
            val fresh = if (last?.point?.source == WeatherSource.DEVICE) last else {
                currentFix(ctx, if (hasFallback || saved != null || last != null) 2_000L else 10_000L)
            }
            listOfNotNull(fresh, last, saved).maxByOrNull { it.at }
        } ?: return null
        if (blocker(ctx) != null) return null
        if (best.at > previous || saved == null) {
            p.edit().putString(KEY_FIX, WeatherPlaces.encode(best.point)).putLong(KEY_FIX_TIME, best.at).apply()
        }
        return best.point
    }

    @SuppressLint("MissingPermission")
    private suspend fun currentFix(ctx: Context, timeout: Long): TimedFix? {
        val manager = ctx.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return null
        var listener: android.location.LocationListener? = null
        return try {
            withTimeoutOrNull(timeout) {
                suspendCancellableCoroutine<TimedFix?> { cont ->
                    val updates = object : android.location.LocationListener {
                        override fun onLocationChanged(location: Location) {
                            val result = fix(location) ?: return
                            if (result.point.source == WeatherSource.DEVICE && cont.isActive) {
                                cont.resume(result)
                            }
                        }
                        override fun onProviderDisabled(provider: String) = Unit
                        override fun onProviderEnabled(provider: String) = Unit
                        @Deprecated("Legacy Android callback")
                        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
                    }
                    listener = updates
                    var any = false
                    for (provider in providers) {
                        runCatching {
                            manager.requestLocationUpdates(provider, 1_000L, 0f, updates, android.os.Looper.getMainLooper())
                            any = true
                        }
                    }
                    if (!any && cont.isActive) cont.resume(null)
                }
            }
        } finally {
            listener?.let { runCatching { manager.removeUpdates(it) } }
        }
    }

    private fun fetchAqi(lat: Double, lon: Double, timezone: String): Int? = runCatching {
        val u = java.net.URL(
            "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon" +
                "&current=us_aqi&timezone=$timezone"
        )
        val c = u.openConnection() as java.net.HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 3000
        c.readTimeout = 3000
        val txt = try {
            if (c.responseCode !in 200..299) return null
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            runCatching { c.disconnect() }
        }
        org.json.JSONObject(txt).getJSONObject("current").optDouble("us_aqi", -1.0)
            .takeIf { it >= 0 }?.let { Math.round(it).toInt() }
    }.getOrNull()

    /** 蒲福风级：车机上"3 级"比"12 km/h"直观 */
    private fun beaufort(kmh: Double): Int = when {
        kmh < 1 -> 0
        kmh < 6 -> 1
        kmh < 12 -> 2
        kmh < 20 -> 3
        kmh < 29 -> 4
        kmh < 39 -> 5
        kmh < 50 -> 6
        kmh < 62 -> 7
        kmh < 75 -> 8
        kmh < 89 -> 9
        kmh < 103 -> 10
        kmh < 118 -> 11
        else -> 12
    }

    private fun windDirName(deg: Double): String {
        if (deg < 0) return ""
        val names = arrayOf("北", "东北", "东", "东南", "南", "西南", "西", "西北")
        val i = (((deg + 22.5) % 360) / 45).toInt().coerceIn(0, 7)
        return names[i] + "风"
    }

    /** WMO 天气代码 → 中文 */
    private fun describe(code: Int): String = when (code) {
        0 -> "晴"
        1 -> "晴间多云"
        2 -> "多云"
        3 -> "阴"
        45, 48 -> "雾"
        51, 53, 55 -> "毛毛雨"
        56, 57 -> "冻毛毛雨"
        61 -> "小雨"
        63 -> "中雨"
        65 -> "大雨"
        66, 67 -> "冻雨"
        71 -> "小雪"
        73 -> "中雪"
        75 -> "大雪"
        77 -> "米雪"
        80, 81 -> "阵雨"
        82 -> "强阵雨"
        85, 86 -> "阵雪"
        95 -> "雷阵雨"
        96, 99 -> "雷暴冰雹"
        else -> "未知"
    }
}
