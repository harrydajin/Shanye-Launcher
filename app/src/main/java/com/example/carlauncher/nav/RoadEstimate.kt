package com.example.carlauncher.nav

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import android.os.SystemClock
import org.json.JSONObject
import kotlin.math.cos

/** 只读的参考方案。没有地图的路线 ID，绝不能交给 10055 选线或出发。 */
internal data class RoadEstimate(val info: RoutePreview, val points: List<Point>) {
    data class Point(val x: Double, val y: Double)

    companion object {
        fun parse(obj: JSONObject): RoadEstimate? {
            if (!obj.optBoolean("ok")) return null
            val meters = obj.optInt("meters")
            val seconds = obj.optInt("seconds")
            if (meters !in 1..20_000_000 || seconds !in 1..2_592_000) return null
            val shape = obj.optJSONArray("points")
            val points = ArrayList<Point>()
            if (shape != null && shape.length() in 2..160) {
                val scale = cos(Math.toRadians(shape.optJSONArray(0)?.optDouble(1) ?: return null))
                for (i in 0 until shape.length()) {
                    val pair = shape.optJSONArray(i) ?: return null
                    val x = pair.optDouble(0)
                    val y = pair.optDouble(1)
                    if (x !in -180.0..180.0 || y !in -90.0..90.0) return null
                    points += Point(x * scale, -y)
                }
            }
            return RoadEstimate(RoutePreview(meters, seconds), points)
        }

        fun usable(ageMs: Long, accuracy: Float) = ageMs in 0L..120_000L && accuracy in 0f..500f

        private fun valid(fix: Location): Boolean {
            val age = SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos
            return age >= 0 && fix.hasAccuracy() && usable(age / 1_000_000, fix.accuracy) &&
                fix.latitude in -90.0..90.0 && fix.longitude in -180.0..180.0 &&
                (fix.latitude != 0.0 || fix.longitude != 0.0)
        }

        @android.annotation.SuppressLint("MissingPermission")
        suspend fun origin(ctx: Context): Pair<Double, Double>? {
            val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
            val enabled = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            if (enabled.isEmpty()) return null
            // 部分车机只有其他应用开启定位后，passive 才能收到系统坐标。
            val providers = enabled + LocationManager.PASSIVE_PROVIDER
            val cached = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .filter(::valid).maxByOrNull { it.elapsedRealtimeNanos }
            if (cached != null) return cached.latitude to cached.longitude

            // 只有点按或说“在线预览”才会走到这里。冷启动时限时取一次，绝不借用天气城市。
            val fresh = CompletableDeferred<Location>()
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (valid(location)) fresh.complete(location)
                }
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
                @Deprecated("Legacy Android callback")
                override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
            }
            return try {
                var requested = false
                for (provider in providers) {
                    runCatching {
                        lm.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                        requested = true
                    }
                }
                if (!requested) return null
                withTimeoutOrNull(2800L) { fresh.await() }?.let { it.latitude to it.longitude }
            } finally {
                fresh.cancel()
                runCatching { lm.removeUpdates(listener) }
            }
        }
    }
}
