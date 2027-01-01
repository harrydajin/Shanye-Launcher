package com.shanoye.voice.net

import android.content.Context
import android.util.Log
import com.shanoye.voice.VoiceServerConfig
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 语音助手状态页的「云端服务与 API Key」数据源。
 *
 * 请求 `/voice/ping`（不触发上游计费调用），服务端在 `services` 里汇总最近一次
 * 实际调用时记录的凭据/额度状态；网络异常只作为当前展示层的临时错误，不覆盖
 * 服务端已记录的状态。
 */
object VoiceCloudStatus {

    private const val TAG = "VoiceCloudStatus"
    private const val THROTTLE_MS = 12_000L
    private val ORDER_KEYS = listOf("asr", "ai", "tts", "geo")

    data class CloudService(
        val key: String,
        val provider: String,
        val credential: String,
        val state: String,
        val message: String,
        val hint: String,
        val checkedAt: Long
    ) {
        val isIssue: Boolean get() = state != "ok" && state != "unknown"

        val stateLabel: String
            get() = when (state) {
                "ok" -> "正常"
                "invalid_key" -> "密钥失效"
                "quota_exhausted" -> "额度耗尽"
                "config_error" -> "配置错误"
                "unconfigured" -> "未配置"
                "network" -> "网络异常"
                "rate_limited" -> "请求频繁"
                "upstream_error" -> "服务异常"
                else -> "未检测"
            }
    }

    data class Snapshot(
        val loaded: Boolean,
        val error: String,
        val services: List<CloudService>,
        val usageLine: String
    ) {
        val issues: List<CloudService> get() = services.filter { it.isIssue }
        val allOk: Boolean get() = loaded && error.isBlank() && issues.isEmpty()
    }

    @Volatile
    private var cached: Snapshot? = null

    @Volatile
    private var cachedAt = 0L

    @Volatile
    private var fetching = false

    fun cached(): Snapshot? = cached

    /** 节流刷新：12 秒内重复调用直接回缓存；返回后台拉取的结果（如有变化）。 */
    fun refresh(ctx: Context, force: Boolean = false, onDone: ((Snapshot) -> Unit)? = null) {
        val now = System.currentTimeMillis()
        val hit = cached
        if (!force && hit != null && now - cachedAt in 0 until THROTTLE_MS) {
            onDone?.invoke(hit)
            return
        }
        if (fetching) return
        val blocked = VoiceServerConfig.loginBlockedMessage(ctx)
        if (blocked != null) {
            val snap = Snapshot(false, blocked, emptyList(), "")
            cached = snap
            cachedAt = now
            onDone?.invoke(snap)
            return
        }
        val base = VoiceServerConfig.serverBase(ctx).trim().trimEnd('/')
        if (base.isBlank()) {
            val snap = Snapshot(false, "未配置云端服务地址", emptyList(), "")
            cached = snap
            cachedAt = now
            onDone?.invoke(snap)
            return
        }
        fetching = true
        Thread({
            val snap = fetch(ctx.applicationContext, base)
            cached = snap
            cachedAt = System.currentTimeMillis()
            fetching = false
            onDone?.invoke(snap)
        }, "voice-cloud-status").apply { isDaemon = true }.start()
    }

    private fun fetch(ctx: Context, base: String): Snapshot {
        val urlText = "$base/voice/ping"
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlText)
            if (url.protocol != "https") {
                return Snapshot(false, "云端服务地址协议不支持", emptyList(), "")
            }
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 4_000
                readTimeout = 6_000
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                VoiceServerConfig.tokenFor(ctx, urlText).takeIf { it.isNotEmpty() }?.let {
                    setRequestProperty("X-CarCloud-Token", it)
                }
            }
            com.example.carshared.LocalServiceTls.configure(ctx, conn)
            conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let { BufferedInputStream(it).use { s -> s.readBytes().toString(Charsets.UTF_8) } }.orEmpty()
            if (code == 401 || code == 403) {
                return Snapshot(false, com.example.carshared.ServiceConfigWire.rejection(code), emptyList(), "")
            }
            if (code !in 200..299) {
                return Snapshot(false, errorFromBody(text).ifBlank { "云端状态查询失败（HTTP $code）" }, emptyList(), "")
            }
            parse(text)
        } catch (t: Throwable) {
            Log.w(TAG, "查询云端服务状态失败", t)
            Snapshot(false, "无法连接云端服务：${t.message ?: "网络异常"}", emptyList(), "")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun errorFromBody(text: String): String = runCatching {
        val root = JSONObject(text)
        root.optString("message").trim().ifBlank { root.optString("error").trim() }
    }.getOrDefault("")

    private fun parse(text: String): Snapshot {
        val root = JSONObject(text)
        val servicesObj = root.optJSONObject("services")
            ?: return Snapshot(false, "云端未返回服务状态", emptyList(), "")
        val list = ArrayList<CloudService>()
        for (key in ORDER_KEYS) {
            val obj = servicesObj.optJSONObject(key) ?: continue
            list.add(
                CloudService(
                    key = key,
                    provider = obj.optString("provider").ifBlank { defaultLabel(key) },
                    credential = obj.optString("credential"),
                    state = obj.optString("state").ifBlank { "unknown" },
                    message = obj.optString("message"),
                    hint = obj.optString("hint"),
                    checkedAt = obj.optLong("checked_at")
                )
            )
        }
        return Snapshot(true, "", list, usageLine(root.optJSONObject("usage")))
    }

    private fun defaultLabel(key: String): String = when (key) {
        "asr" -> "讯飞语音听写"
        "ai" -> "云端 AI 意图模型"
        "tts" -> "语音合成"
        "geo" -> "高德 Web 服务"
        else -> key
    }

    private fun usageLine(usage: JSONObject?): String {
        if (usage == null) return ""
        val parts = ArrayList<String>()
        for ((key, label) in listOf("ai" to "AI", "tts" to "播报", "asr" to "识别")) {
            val obj = usage.optJSONObject(key) ?: continue
            val limit = obj.optInt("daily_limit", 0)
            val used = obj.optInt("used", 0)
            parts.add(if (limit < 0) "$label 不限量（今日 $used）" else "$label $used/$limit")
        }
        return parts.joinToString(" · ")
    }

}
