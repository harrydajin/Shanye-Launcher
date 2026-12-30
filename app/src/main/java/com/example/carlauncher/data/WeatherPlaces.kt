package com.example.carlauncher.data

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/** City lookup never receives GPS coordinates, identifiers, or the user's cloud credentials. */
internal object WeatherPlaces {
    fun lookupIp(): WeatherPoint? = parseIp(
        request("https://ipwho.is/?fields=success,city,latitude,longitude&lang=zh-CN", 3500)
    )

    // Match urban centers before online place names. A two-character name may only
    // match a smaller namesake in the online index even when the city exists there.
    internal fun localCities(query: String, rows: Sequence<String>): List<WeatherPoint> {
        val term = query.lowercase(java.util.Locale.ROOT)
            .replace(Regex("[\\s·，,/'’-]+"), "").replace('ü', 'v')
        if (term.length < 2) return emptyList()
        return rows.filterNot { it.startsWith('#') }.mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size != 5) return@mapNotNull null
            val (province, name, pinyin, lat, lon) = parts
            val key = listOf(province, province.removeSuffix("省"), province.take(if (province.startsWith("内蒙古") || province.startsWith("黑龙江")) 3 else 2))
                .firstOrNull { term.length > it.length + 1 && (term.startsWith(it) || term.endsWith(it)) }
                ?.let { term.removePrefix(it).removeSuffix(it) } ?: term
            val short = name.removeSuffix("市").removeSuffix("县")
            val match = key == name || key == short || key == pinyin ||
                (name.endsWith("市") && key == pinyin + "shi") ||
                ((name.endsWith("自治州") || name.endsWith("地区") || name.endsWith("盟")) &&
                    key.length >= 2 && name.startsWith(key))
            if (!match) return@mapNotNull null
            WeatherPoint.of(lat.toDoubleOrNull() ?: return@mapNotNull null,
                lon.toDoubleOrNull() ?: return@mapNotNull null, WeatherSource.CITY, name,
                if (name == province) "中国 · 直辖市" else "中国 · $province")
        }.distinct().toList()
    }

    fun search(ctx: android.content.Context, query: String): List<WeatherPoint> {
        val local = runCatching {
            ctx.assets.open("weather-cities.tsv").bufferedReader().useLines { localCities(query, it) }
        }.getOrDefault(emptyList())
        if (local.isNotEmpty()) return local
        if (!WeatherRepo.isEnabled(ctx)) return emptyList()
        return searchOnline(query)
    }

    private fun searchOnline(query: String): List<WeatherPoint> {
        val term = query.trim().take(48)
        if (term.length < 2) return emptyList()
        fun find(name: String): List<WeatherPoint> {
            val safe = URLEncoder.encode(name, "UTF-8")
            return parseCities(request(
                "https://geocoding-api.open-meteo.com/v1/search?name=$safe&count=12&language=zh&format=json", 5000
            ))
        }
        val exact = find(term)
        if (exact.isNotEmpty() || term.length <= 2 || term.last() !in "市县区") return exact
        return find(term.dropLast(1))
    }

    private fun request(url: String, timeout: Int): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.connectTimeout = timeout
        conn.readTimeout = timeout
        conn.setRequestProperty("Accept", "application/json")
        try {
            if (conn.responseCode !in 200..299) throw java.io.IOException("City lookup failed")
            return conn.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally {
            conn.disconnect()
        }
    }

    fun parseIp(obj: JSONObject): WeatherPoint? {
        if (!obj.optBoolean("success") || obj.isNull("city")) return null
        return WeatherPoint.of(obj.optDouble("latitude"), obj.optDouble("longitude"),
            WeatherSource.IP, obj.optString("city"))
    }

    fun parseCities(obj: JSONObject): List<WeatherPoint> {
        val rows = obj.optJSONArray("results") ?: return emptyList()
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val name = row.optString("name", "")
            val region = listOf("country", "admin1", "admin2", "admin3")
                .map { row.optString(it, "") }
                .filter { it.isNotBlank() && it != "null" && it != name }
                .distinct().joinToString(" · ")
            WeatherPoint.of(row.optDouble("latitude"), row.optDouble("longitude"),
                WeatherSource.CITY, name, region)
        }.distinct()
    }

    fun encode(point: WeatherPoint): String = JSONObject()
        .put("lat", point.lat).put("lon", point.lon)
        .put("name", point.name).put("region", point.region).toString()

    fun decode(json: String?, source: WeatherSource): WeatherPoint? = runCatching {
        val obj = JSONObject(json ?: return null)
        WeatherPoint.of(obj.getDouble("lat"), obj.getDouble("lon"), source,
            obj.optString("name"), obj.optString("region"))
    }.getOrNull()
}
