package com.example.carlauncher.nav

import android.util.Log
import com.example.carlauncher.net.CloudServiceException
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 关键词 → 坐标 / 候选地点。
 *
 * 高德车机版只认坐标，不认地名：
 *  - arroundpoi 以当前位置为圆心搜周边，城区外的目的地召回不到
 *  - route 缺 dlat/dlon 就弹「路线请求失败」
 *  - searchBase 只能打开搜索页，关键词传不进去
 *
 * 所以由服务器（/opt/carcloud/geo.py）用高德 Web 服务把地名换成坐标，再交给
 * route 直接规划。Web 服务的 key 只存在服务器的 600 权限 env 里，APK 里没有。
 *
 * [lookupList] 是给"先选地点再走"用的：一次回多条候选，服务器已经按
 * 本地优先排好序（周边搜索的结果排前面，纯文本搜索对"万达广场"这种通用词
 * 会把北京那家排第一，实测过）。
 */
object GeoLookup {

    private const val TAG = "GeoLookup"

    /**
     * 最近一次查询失败的结构化原因（只保留最后一次）。
     * 服务端在高德 API Key 失效/额度耗尽时返回 error/error_code/message/hint，
     * 调用方据此明确提示用户，而不是当成普通「没搜到」。
     */
    @Volatile
    var lastError: CloudServiceException? = null
        private set

    data class Hit(
        val name: String,
        val lat: Double,
        val lon: Double,
        val addr: String = "",
        /** 距当前位置的米数，服务器算的；老接口没有就是 -1 */
        val dist: Int = -1
    )

    /** 老接口：只回一条。留着给不方便多选的地方用 */
    fun lookup(keyword: String): Hit? {
        val o = get(mapOf("q" to keyword)) ?: return null
        if (!o.optBoolean("ok")) {
            Log.w(TAG, "未命中：${o.optString("err")}")
            return null
        }
        val lat = o.optDouble("lat", Double.NaN)
        val lon = o.optDouble("lon", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return null
        return Hit(o.optString("name", keyword), lat, lon, o.optString("addr", ""))
    }

    /**
     * 多候选。lat/lon 是车机当前位置，用来让服务器做本地优先排序；
     * 拿不到定位就传 null，退回纯文本搜索的相关度顺序。
     */
    enum class Failure { NETWORK, SERVICE, AUTH, CONFIG }
    data class Results(val hits: List<Hit> = emptyList(), val failure: Failure? = null)

    fun lookupList(
        keyword: String,
        lat: Double? = null,
        lon: Double? = null,
        limit: Int = 5,
        retry: Boolean = false
    ): Results {
        val params = buildMap {
            put("q", keyword)
            put("n", limit.toString())
            if (lat != null && lon != null) {
                put("lat", lat.toString())
                put("lon", lon.toString())
            }
        }
        var failure = Failure.SERVICE
        val o = get(params, retry, onError = { kind ->
            failure = when (kind) {
                "login_required", "access_denied", "unauthorized" -> Failure.AUTH
                "unconfigured", "config_error", "invalid_key" -> Failure.CONFIG
                else -> Failure.SERVICE
            }
        }) { failure = Failure.NETWORK } ?: return Results(failure = failure)
        if (!o.optBoolean("ok")) {
            Log.w(TAG, "多候选未命中：${o.optString("err")}")
            return if (o.optString("err") == "no poi") Results() else Results(failure = Failure.SERVICE)
        }
        val arr = o.optJSONArray("list") ?: return Results(failure = Failure.SERVICE)
        val out = ArrayList<Hit>(arr.length())
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val la = p.optDouble("lat", Double.NaN)
            val lo = p.optDouble("lon", Double.NaN)
            if (la.isNaN() || lo.isNaN()) continue
            out.add(
                Hit(
                    name = p.optString("name", keyword),
                    lat = la,
                    lon = lo,
                    addr = p.optString("addr", ""),
                    dist = p.optInt("dist", -1)
                )
            )
        }
        return if (arr.length() > 0 && out.isEmpty()) Results(failure = Failure.SERVICE) else Results(out)
    }

    internal fun drive(origin: Pair<Double, Double>, destination: Hit): RoadEstimate? {
        val body = JSONObject().put("op", "drive")
            .put("lat", origin.first).put("lon", origin.second)
            .put("dlat", destination.lat).put("dlon", destination.lon)
        val obj = get(emptyMap(), postData = body.toString().toByteArray(Charsets.UTF_8)) ?: return null
        return RoadEstimate.parse(obj)
    }

    private fun get(params: Map<String, String>, retry: Boolean = false, postData: ByteArray? = null, onError: (String) -> Unit = {}, networkFailure: () -> Unit = {}): JSONObject? {
        lastError = null
        val query = params.entries.joinToString("&") { (k, v) ->
            "$k=" + (runCatching { URLEncoder.encode(v, "UTF-8") }.getOrDefault(""))
        }
        val geoBase = com.example.carlauncher.net.AppEndpoints.geoBase()
        if (geoBase.isBlank()) {
            onError("config_error")
            Log.w(TAG, "未配置地理查询服务")
            lastError = CloudServiceException(
                "未配置地理查询服务，请先登录账号或配置自建服务",
                service = "geo", kind = "config_error"
            )
            return null
        }
        val appCtx = com.example.carlauncher.net.AppEndpoints.appContext()
        if (appCtx != null && com.example.carlauncher.net.CloudAccess.blockedMessage(appCtx) != null) {
            Log.w(TAG, "未配置云端服务，地理查询已停用")
            return null
        }
        var conn: HttpURLConnection? = null
        return try {
            val url = if (postData == null) "$geoBase?$query" else geoBase
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = if (retry) 1500 else 4000
                readTimeout = if (retry) 2500 else 5000
                if (postData != null) {
                    requestMethod = "POST"
                    instanceFollowRedirects = false
                    doOutput = true
                    setFixedLengthStreamingMode(postData.size)
                    setRequestProperty("Content-Type", "application/json")
                    readTimeout = 9500
                } else requestMethod = "GET"
                setRequestProperty("Cache-Control", "no-cache")
                val token = com.example.carlauncher.net.AppEndpoints.accountToken()
                if (token.isNotBlank()) setRequestProperty("X-CarCloud-Token", token)
            }
            com.example.carlauncher.net.ServerTls.configure(null, conn)
            if (postData != null) conn.outputStream.use { it.write(postData) }
            val code = conn.responseCode
            if (code == 401 || code == 403) {
                onError(if (code == 401) "login_required" else "access_denied")
                lastError = CloudServiceException(com.example.carshared.ServiceConfigWire.rejection(code),
                    "geo", if (code == 401) "login_required" else "access_denied")
                null
            } else if (code != 200) {
                val body = conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                val obj = runCatching { JSONObject(body) }.getOrNull()
                val message = obj?.optString("message").orEmpty().trim()
                    .ifBlank { "地理查询服务异常（HTTP $code）" }
                val kind = obj?.optString("error_code").orEmpty()
                    .ifBlank { obj?.optString("error").orEmpty() }
                    .ifBlank { if (code in 500..599) "upstream_error" else "" }
                val hint = obj?.optString("hint").orEmpty()
                lastError = CloudServiceException(message, "geo", kind, hint)
                onError(kind)
                Log.w(TAG, "HTTP $code kind=$kind")
                null
            } else {
                val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                val obj = runCatching { JSONObject(body) }.getOrNull()
                if (obj != null && !obj.optBoolean("ok")) {
                    val kind = obj.optString("error_code").ifBlank { obj.optString("error") }
                    if (kind.isNotBlank() && kind != "no poi") {
                        val message = obj.optString("message").trim().ifBlank { obj.optString("err").trim() }
                        if (message.isNotBlank()) {
                            lastError = CloudServiceException(message, "geo", kind, obj.optString("hint"))
                        }
                    }
                }
                obj
            }
        } catch (e: Exception) {
            if (e is java.io.IOException) networkFailure()
            Log.w(TAG, "查询失败：${e.javaClass.simpleName}")
            lastError = CloudServiceException("无法连接地理查询服务，请检查网络", "geo", "network", cause = e)
            null
        } finally {
            conn?.disconnect()
        }
    }
}
