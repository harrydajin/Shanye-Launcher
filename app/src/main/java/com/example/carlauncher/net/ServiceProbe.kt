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

    data class Item(val label: String, val ok: Boolean, val detail: String, val loginRequired: Boolean = false)

    enum class Access { DIRECT, REQUIRED, DENIED, UNKNOWN, UNREACHABLE }

    internal fun classify(code: Int, body: String): Access {
        val json = runCatching { JSONObject(body) }.getOrNull()
        val needsLogin = json?.optBoolean("auth_required") == true ||
            json?.optString("error_code") == "login_required" || json?.optString("error") == "unauthorized"
        return when {
            code == 401 -> Access.REQUIRED
            code == 403 -> if (needsLogin) Access.REQUIRED else Access.DENIED
            code == -1 || code in 500..599 -> Access.UNREACHABLE
            code !in 200..299 -> Access.UNKNOWN
            needsLogin -> Access.REQUIRED
            json?.optBoolean("ok") == true || json?.opt("auth_required") == false -> Access.DIRECT
            else -> Access.UNKNOWN
        }
    }

    /** Only query a user-selected server, without credentials, model requests or location searches.
     * This controls presentation only. A service can protect individual resources separately. */
    fun access(ctx: Context, base: String, voice: Boolean): Access {
        if (base.isBlank()) return Access.UNKNOWN
        if (voice) {
            val ping = request(ctx, "$base/voice/ping", "POST", null)
            if (ping.code != 404 && ping.code != 405) return classify(ping.code, ping.body)
        }
        val verify = request(ctx, "$base/auth/verify", "GET", null)
        return classify(verify.code, verify.body)
    }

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
            val required = token.isBlank() && classify(res.code, res.body) == Access.REQUIRED
            out.add(Item("语音", res.ok && !res.hasServiceIssue && !required,
                if (required) CloudAccess.LOGIN_OR_SELF_HOSTED else detail, required))
        }

        if (services.contentBase.isBlank()) {
            out.add(Item("内容资源", false, "未启用"))
        } else {
            val res = request(ctx, "${services.contentBase}/car/wallpapers/catalog.json", "GET", token)
            val rows = runCatching { JSONObject(res.body).optJSONArray("wallpapers") }.getOrNull()
            out.add(Item("内容资源", res.ok && rows != null, when {
                !res.ok -> res.detail
                rows == null -> "已连接，无法读取壁纸目录"
                rows.length() == 0 -> "已连接，暂无云端壁纸，可导入本地文件"
                else -> "已连接，目录提供 ${rows.length()} 张壁纸"
            }, res.code == 401))
        }

        if (services.geoBase.isBlank()) {
            out.add(Item("地理查询", false, "未启用"))
        } else {
            val res = request(ctx, "${services.geoBase}/geo?probe=1", "GET", token)
            val configured = runCatching { JSONObject(res.body).opt("configured") as? Boolean }.getOrNull()
            out.add(geoStatus(res.code, configured, res.detail))
        }

        val manifest = AppEndpoints.updateManifestUrl(ctx)
        val tools = AppEndpoints.toolsBase(ctx)
        if (manifest.isBlank()) {
            out.add(Item("更新与工具", true, "使用 CNB / GitHub"))
        } else {
            val stable = AppEndpoints.updateChannel(ctx) == AppEndpoints.CHANNEL_STABLE
            val desktop = request(ctx, manifest, "GET", AppEndpoints.releaseToken(ctx, manifest))
            val valid = desktop.ok && UpdateCheck.desktopManifest(desktop.body) != null
            out.add(Item("桌面更新", valid, when {
                desktop.ok && !valid -> "云端更新清单无效，请检查发布地址和版本信息"
                valid -> if (stable) "云端稳定版清单可达" else "云端测试通道清单可达"
                stable && desktop.code in listOf(404, 410) -> "云端未提供桌面，检查时将改查 CNB / GitHub"
                else -> desktop.detail
            }, desktop.code == 401))
            if (tools.isNotBlank()) {
                val url = "$tools/island.json"
                val res = request(ctx, url, "GET", AppEndpoints.toolToken(ctx, url))
                out.add(Item("云端工具", res.ok, when (res.code) {
                    in 200..299 -> "灵动岛清单可达"
                    404, 410 -> "未提供灵动岛，检查更新时可从 CNB / GitHub 获取"
                    else -> res.detail
                }, res.code == 401))
            }
        }
        return out
    }

    internal fun geoStatus(code: Int, configured: Boolean?, detail: String) = when {
        code !in 200..299 -> Item("地理查询", false, detail, code == 401)
        configured == true -> Item("地理查询", true, "已配置高德服务，未发起实际搜索")
        configured == false -> Item("地理查询", false, "服务器尚未配置高德 Web 服务 Key")
        else -> Item("地理查询", false, "地址可达，旧服务未报告配置状态。可尝试地点搜索或升级服务")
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
            return "服务可达，" + issues.joinToString("；")
        }
        return "服务可达，云端服务正常"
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
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                val buffer = CharArray(4096)
                val result = StringBuilder()
                while (result.length < 65536) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    result.append(buffer, 0, count)
                }
                result.toString()
            }.orEmpty()
            when {
                code in 200..299 -> {
                    val obj = runCatching { JSONObject(body) }.getOrNull()
                    val services = obj?.optJSONObject("services")
                    val issue = services != null && listOf("asr", "ai", "tts", "geo").any { id ->
                        val st = services.optJSONObject(id)?.optString("state").orEmpty()
                        st.isNotBlank() && st != "ok" && st != "unknown"
                    }
                    Reply(code, true, if (token.isNullOrBlank()) "服务可达" else "可达，令牌通过", body, issue)
                }
                code == 401 || code == 403 -> Reply(code, false, com.example.carshared.ServiceConfigWire.rejection(code), body)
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
