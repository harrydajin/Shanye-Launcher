package com.example.carlauncher.net

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 设置页的轻量连通性测试：不产生 AI/语音合成调用，只确认各能力端点可达、
 * 语音令牌是否被服务端接受（优先请求 `/voice/ping`，老服务端没有该路径时按 404 降级提示）。
 */
object ServiceProbe {

    data class Item(val label: String, val ok: Boolean, val detail: String)

    fun test(ctx: Context): List<Item> {
        val blocked = CloudAccess.blockedMessage(ctx)
        if (blocked != null) {
            return listOf(
                Item("语音", false, blocked),
                Item("内容资源", false, blocked),
                Item("地理查询", false, blocked),
                Item("更新与工具", false, blocked)
            )
        }
        val out = ArrayList<Item>(4)
        val services = AppEndpoints.wireSnapshot(ctx)
        val token = services.voiceToken

        if (services.voiceBase.isBlank()) {
            out.add(Item("语音", false, "未启用"))
        } else {
            val url = "${services.voiceBase}/voice/ping"
            val res = request(ctx, url, "POST", token)
            val detail = if (res.ok) summarizePing(res.body) ?: res.detail else res.detail
            out.add(Item("语音", res.ok && !res.hasServiceIssue, detail))
        }

        if (services.contentBase.isBlank()) {
            out.add(Item("内容资源", false, "未启用"))
        } else {
            val res = request(ctx, "${services.contentBase}/car/wallpapers/catalog.json", "GET", token)
            val ok = res.code in 200..299
            out.add(Item("内容资源", ok, if (ok) "可达" else res.detail))
        }

        if (services.geoBase.isBlank()) {
            out.add(Item("地理查询", false, "未启用"))
        } else {
            val res = request(ctx, "${services.geoBase}/geo?q=ping&n=1", "GET", token)
            val ok = res.code in 200..299
            out.add(Item("地理查询", ok, if (ok) "可达" else res.detail))
        }

        if (services.releaseBase.isBlank()) {
            out.add(Item("更新与工具", false, "未启用"))
        } else {
            val manifest = AppEndpoints.updateManifestUrl(ctx)
            if (manifest.isBlank()) {
                out.add(Item("更新与工具", false, "未配置"))
            } else {
                val res = request(ctx, manifest, "GET", AppEndpoints.releaseToken(ctx, manifest))
                val ok = res.code in 200..299
                out.add(Item("更新与工具", ok, if (ok) "可达" else res.detail))
            }
        }
        return out
    }

    private data class Reply(
        val code: Int,
        val ok: Boolean,
        val detail: String,
        val body: String = "",
        val hasServiceIssue: Boolean = false
    )

    private fun summarizePing(body: String): String? {
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val services = obj.optJSONObject("services") ?: return null
        val labels = mapOf(
            "asr" to "讯飞语音识别",
            "ai" to "云端 AI",
            "tts" to "语音合成",
            "geo" to "高德地图"
        )
        val issues = ArrayList<String>()
        for ((id, label) in labels) {
            val item = services.optJSONObject(id) ?: continue
            val state = item.optString("state")
            if (state.isBlank() || state == "ok" || state == "unknown") continue
            val message = item.optString("message").ifBlank { "状态异常（$state）" }
            issues.add("$label：$message")
        }
        if (issues.isNotEmpty()) {
            return "令牌通过，但" + issues.joinToString("；")
        }
        return "可达，令牌通过，云端服务正常"
    }

    private fun errorSummary(body: String): String {
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return ""
        val message = obj.optString("message").trim()
        val hint = obj.optString("hint").trim()
        return listOf(message, hint).filter { it.isNotBlank() }.joinToString("；")
    }

    private fun request(ctx: Context, url: String, method: String, token: String?): Reply {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 6_000
                requestMethod = method
                instanceFollowRedirects = false
                useCaches = false
                if (method == "POST") {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setFixedLengthStreamingMode(2)
                }
                if (!token.isNullOrBlank() && url.startsWith("https://", true)) {
                    setRequestProperty("X-CarCloud-Token", token)
                }
            }
            ServerTls.configure(ctx, conn)
            if (method == "POST") {
                conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            when {
                code in 200..299 -> {
                    val obj = runCatching { JSONObject(body) }.getOrNull()
                    val services = obj?.optJSONObject("services")
                    val issue = services != null && listOf("asr", "ai", "tts", "geo").any { id ->
                        val st = services.optJSONObject(id)?.optString("state").orEmpty()
                        st.isNotBlank() && st != "ok" && st != "unknown"
                    }
                    Reply(code, true, "可达，令牌通过", body, issue)
                }
                code == 401 || code == 403 -> Reply(code, false, CloudAccess.LOGIN_OR_SELF_HOSTED, body)
                code == 404 && url.endsWith("/voice/ping") ->
                    Reply(code, true, "服务可达（服务端未提供 /voice/ping，无法校验令牌）", body)
                code == 404 -> Reply(code, false, "返回 404（检查地址或服务端路径）", body)
                code in 500..599 -> {
                    val detail = errorSummary(body).ifBlank { "服务端异常（HTTP $code）" }
                    Reply(code, false, detail, body)
                }
                else -> {
                    val detail = errorSummary(body).ifBlank { "返回 HTTP $code" }
                    Reply(code, false, detail, body)
                }
            }
        } catch (t: Throwable) {
            // 不拼接底层异常消息，避免把服务主机名/IP 带到界面。
            Reply(-1, false, "连接失败（${t.javaClass.simpleName}）")
        } finally {
            conn?.disconnect()
        }
    }
}