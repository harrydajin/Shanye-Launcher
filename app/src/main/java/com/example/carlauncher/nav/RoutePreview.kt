package com.example.carlauncher.nav

import org.json.JSONObject
import kotlin.math.abs

/** 高德 10056 也会在别的算路操作中发出。仅接收与本次终点一致的结果。 */
internal data class RoutePreview(val meters: Int, val seconds: Int, val number: Int = 1) {
    val travel: String get() {
        // 高德车机 9.5 路线页以百米截断展示。
        val distance = if (meters < 1000) "$meters 米" else "${meters / 1000}.${meters / 100 % 10} 公里"
        val minutes = (seconds + 59) / 60
        val duration = if (minutes >= 60) "${minutes / 60} 小时 ${minutes % 60} 分钟" else "$minutes 分钟"
        return "$distance，$duration"
    }
    val summary: String get() = "路线 $number  ·  " + travel.replace("，", "  ·  ")

    companion object {
        fun parse(raw: String, target: GeoLookup.Hit) = parseAll(raw, target)?.firstOrNull()

        fun parseAll(raw: String, target: GeoLookup.Hit): List<RoutePreview>? {
            if (raw.length !in 2..65536) return null
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            if (obj.optString("ToPoiName") != target.name ||
                !(abs(obj.optDouble("ToPoiLatitude") - target.lat) <= .0001) ||
                !(abs(obj.optDouble("ToPoiLongitude") - target.lon) <= .0001)) return null
            val paths = obj.optJSONArray("path_info") ?: return null
            if (paths.length() !in 1..5 || obj.optInt("pathNum", paths.length()) != paths.length()) return null
            // 保持高德给出的顺序，不能跳过坏数据导致后面的序号错位。
            return List(paths.length()) { i ->
                val path = paths.optJSONObject(i) ?: return null
                val meters = path.optInt("ditance", path.optInt("distance", -1))
                val seconds = path.optInt("time", -1)
                if (meters !in 1..5000000 || seconds !in 1..259200) return null
                RoutePreview(meters, seconds, i + 1)
            }
        }
    }
}
