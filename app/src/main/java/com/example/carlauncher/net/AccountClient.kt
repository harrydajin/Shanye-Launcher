package com.example.carlauncher.net

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** `/voice/ping` 返回的云端服务 / API Key 最近一次实际调用状态。 */
data class CloudServiceStatus(
    val id: String,
    val label: String,
    val provider: String,
    val state: String,
    val message: String,
    val hint: String = "",
    val credential: String = "",
    val checkedAt: Long = 0L
) {
    val isOk: Boolean get() = state == "ok"
    val isUnknown: Boolean get() = state == "unknown" || state.isBlank()
    val isIssue: Boolean get() = !isOk && !isUnknown

    val stateLabel: String
        get() = when (state) {
            "ok" -> "正常"
            "invalid_key" -> "Key 失效"
            "quota_exhausted" -> "额度用尽"
            "config_error" -> "配置有误"
            "unconfigured" -> "未配置"
            "network" -> "连接异常"
            "rate_limited" -> "请求受限"
            "upstream_error" -> "上游异常"
            else -> "未检测"
        }
}

/** 账号今日某项云端能力的额度使用情况（-1 表示不限）。 */
data class QuotaUsage(
    val used: Int,
    val dailyLimit: Int,
    val remaining: Int
) {
    val unlimited: Boolean get() = dailyLimit < 0
    val exhausted: Boolean get() = !unlimited && remaining <= 0

    val label: String
        get() = when {
            unlimited -> "不限（今日已用 $used 次）"
            exhausted -> "已用完（$used / $dailyLimit）"
            else -> "剩余 $remaining / $dailyLimit（已用 $used）"
        }
}

/** `/voice/ping` 返回的账号/接入信息（不包含令牌明文）。 */
data class AccountProfile(
    val accountId: String,
    val username: String,
    val name: String,
    val subject: String,
    val plan: String,
    val expiresAt: Long?,
    val authRequired: Boolean,
    val services: List<CloudServiceStatus> = emptyList(),
    val usage: Map<String, QuotaUsage> = emptyMap()
) {
    val displayName: String
        get() = subject.ifBlank { name }.ifBlank { username }.ifBlank { accountId }.ifBlank { "云端账号" }

    val planLabel: String
        get() = when (plan.trim().lowercase()) {
            "", "anonymous" -> "未开通"
            "shared" -> "共享凭证"
            "custom" -> "自定义额度"
            else -> plan.trim()
        }

    val expiryLabel: String
        get() = expiresAt?.let { ts ->
            runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(ts * 1000L))
            }.getOrNull() ?: "长期有效"
        } ?: "长期有效"
}

sealed class AccountResult {
    data class Ok(val profile: AccountProfile) : AccountResult()
    data class Rejected(val message: String) : AccountResult()
    data class Unreachable(val message: String) : AccountResult()
}

/** 账号密码登录结果；登录成功时由服务端签发本机独立的设备会话令牌。 */
sealed class PasswordLoginResult {
    data class Ok(val token: String, val profile: AccountProfile) : PasswordLoginResult()
    data class Rejected(val message: String) : PasswordLoginResult()
    data class Unreachable(val message: String) : PasswordLoginResult()
}

/** 车机扫码登录会话；二维码 PNG 由服务端生成，确认码在车机显示、由手机确认页输入。 */
data class QrLoginSession(
    val base: String,
    val sessionId: String,
    val pollSecret: String,
    val confirmCode: String,
    val qrPng: ByteArray,
    val expiresIn: Int,
    val pollIntervalMs: Int
)

sealed class QrStartResult {
    data class Ok(val session: QrLoginSession) : QrStartResult()
    data class Error(val message: String) : QrStartResult()
}

sealed class QrPollResult {
    data class Pending(val expiresIn: Int) : QrPollResult()
    data class Approved(val token: String, val profile: AccountProfile) : QrPollResult()
    object Expired : QrPollResult()
    data class Rejected(val message: String) : QrPollResult()
    data class Unreachable(val message: String) : QrPollResult()
}

/**
 * 账号客户端。
 *
 * 账号通过用户名 + 密码登录（或手机扫码后在确认页输入用户名 + 密码），服务端每次登录签发
 * 一枚设备会话令牌，仅通过 `X-CarCloud-Token` 发给当前云端服务。退出登录会撤销当前会话并
 * 清除本机保存的令牌，不会残留任何内置凭证。服务地址由用户在本机设置。
 */
object AccountClient {

    fun hasOfficialService(): Boolean = AppEndpoints.defaultServerBase().isNotBlank()

    /** 当前模式对应的账号/服务根地址（仅本地或未配置返回空串）。 */
    fun activeBase(ctx: Context): String = when (AppEndpoints.serviceMode(ctx)) {
        ServiceMode.OFFICIAL -> AppEndpoints.defaultServerBase()
        ServiceMode.CUSTOM -> AppEndpoints.resolvedServices(ctx).let {
            it.voiceBase.ifBlank { it.contentBase }.ifBlank { it.geoBase }.ifBlank { it.releaseBase }
        }
        ServiceMode.OFFLINE -> ""
    }

    /** 仅已配置的自建服务可用于账号登录。 */
    fun loginBase(ctx: Context): String = when (AppEndpoints.serviceMode(ctx)) {
        ServiceMode.OFFICIAL, ServiceMode.OFFLINE -> AppEndpoints.defaultServerBase()
        ServiceMode.CUSTOM -> activeBase(ctx)
    }

    /** 用户名 + 密码登录；成功后返回一次性设备会话令牌。 */
    fun loginWithPassword(
        ctx: Context,
        base: String,
        username: String,
        password: String,
        deviceName: String,
        platform: String
    ): PasswordLoginResult {
        val rootBase = base.trim().trimEnd('/')
        if (rootBase.isBlank()) return PasswordLoginResult.Rejected("当前没有可用的账号服务")
        if (!ServiceConfigRules.sameHttpsOrigin(rootBase, rootBase)) return PasswordLoginResult.Rejected("账号密码登录需要 HTTPS 服务")
        val cleanUser = username.trim()
        if (cleanUser.isEmpty() || password.isEmpty()) {
            return PasswordLoginResult.Rejected("请输入账号和密码")
        }
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject()
                .put("username", cleanUser.take(32))
                .put("password", password.take(128))
                .put("device_name", deviceName.ifBlank { "Android 设备" }.take(64))
                .put("platform", platform.take(32))
                .toString()
                .toByteArray(Charsets.UTF_8)
            conn = (URL("$rootBase/auth/login").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 10_000
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-store")
                setFixedLengthStreamingMode(payload.size)
            }
            ServerTls.configure(ctx, conn)
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            val obj = runCatching { JSONObject(body) }.getOrNull()
            when {
                code == 200 -> {
                    val token = obj?.optString("token")?.trim().orEmpty()
                    val account = obj?.optJSONObject("account")
                    if (token.isBlank() || account == null) {
                        PasswordLoginResult.Unreachable("账号服务返回了无法识别的数据")
                    } else {
                        PasswordLoginResult.Ok(token, parseAccountProfile(account, true))
                    }
                }
                code == 401 || code == 403 -> {
                    val reason = obj?.optString("reason").orEmpty()
                    PasswordLoginResult.Rejected(
                        when (reason) {
                            "invalid", "missing" -> "账号或密码不正确"
                            "no_password" -> "该账号尚未设置登录密码，请联系管理员在发布中心设置"
                            "revoked" -> "账号已停用"
                            "expired" -> "账号已过期"
                            "unavailable" -> "账号已停用或已过期"
                            else -> "账号或密码不正确"
                        }
                    )
                }
                code == 429 -> PasswordLoginResult.Rejected("尝试次数过多，请稍后再试")
                code == 404 -> PasswordLoginResult.Rejected("服务端不支持账号密码登录（HTTP 404）")
                code == 405 -> PasswordLoginResult.Rejected("该地址不是 CarCloud 账号服务（HTTP 405），请检查服务地址或改用自建服务")
                code in 500..599 -> PasswordLoginResult.Unreachable("账号服务暂时不可用（HTTP $code）")
                else -> PasswordLoginResult.Unreachable("账号服务返回 HTTP $code")
            }
        } catch (t: Throwable) {
            PasswordLoginResult.Unreachable("无法连接账号服务，请检查网络或稍后重试（${t.javaClass.simpleName}）")
        } finally {
            conn?.disconnect()
        }
    }

    /** 退出登录：通知服务端撤销当前设备会话；离线时静默忽略，客户端仍会清除本地令牌。 */
    fun logout(ctx: Context, base: String, token: String) {
        val rootBase = base.trim().trimEnd('/')
        val rawToken = token.trim()
        if (rootBase.isBlank() || rawToken.isBlank()) return
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$rootBase/auth/logout").openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 5_000
                requestMethod = "POST"
                doOutput = false
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-store")
                setRequestProperty("X-CarCloud-Token", rawToken)
            }
            ServerTls.configure(ctx, conn)
            conn.responseCode
            runCatching { conn.inputStream?.close() }
            runCatching { conn.errorStream?.close() }
        } catch (_: Throwable) {
            // 退出登录以清除本机令牌为准；服务端会话在可连接时已尽力撤销。
        } finally {
            conn?.disconnect()
        }
    }

    /** 用当前已保存的登录会话验证；无令牌或仅本地模式返回 null。 */
    fun verifySaved(ctx: Context): AccountResult? {
        val token = AppEndpoints.accountToken(ctx).trim()
        if (token.isBlank()) return null
        val base = when (AppEndpoints.serviceMode(ctx)) {
            ServiceMode.OFFLINE -> return null
            ServiceMode.OFFICIAL -> AppEndpoints.defaultServerBase()
            ServiceMode.CUSTOM -> activeBase(ctx)
        }
        if (base.isBlank()) return AccountResult.Rejected("当前没有可用的云端服务")
        return verify(ctx, base, token)
    }

    /** 指定服务根地址验证（自建服务保存前确认可用性）。 */
    fun verify(ctx: Context, base: String, rawToken: String): AccountResult {
        val token = rawToken.trim()
        if (token.isBlank()) return AccountResult.Rejected("请先登录账号")
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("${base.trimEnd('/')}/voice/ping").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-store")
                setRequestProperty("X-CarCloud-Token", token)
                setFixedLengthStreamingMode(2)
            }
            ServerTls.configure(ctx, conn)
            conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            when {
                code in 200..299 -> parseProfile(body)
                code == 401 || code == 403 -> {
                    val reason = runCatching { JSONObject(body).optString("reason") }.getOrNull()
                    val message = when (reason) {
                        "revoked" -> "登录会话已失效，请重新登录"
                        "expired" -> "账号已过期"
                        "missing" -> "请先登录账号"
                        else -> "登录会话无效或已过期，请重新登录"
                    }
                    AccountResult.Rejected(message)
                }
                code == 404 -> AccountResult.Rejected("服务端不支持账号验证（HTTP 404）")
                code == 405 -> AccountResult.Rejected("该地址不是 CarCloud 账号服务（HTTP 405），请检查服务地址或改用自建服务")
                code in 500..599 -> AccountResult.Unreachable("账号服务暂时不可用（HTTP $code）")
                else -> AccountResult.Unreachable("账号服务返回 HTTP $code")
            }
        } catch (t: Throwable) {
            // 不拼接底层异常消息，避免把服务主机名/IP 带到界面或截图里。
            AccountResult.Unreachable("无法连接账号服务，请检查网络或稍后重试（${t.javaClass.simpleName}）")
        } finally {
            conn?.disconnect()
        }
    }

    private fun parseAccountProfile(
        token: JSONObject?,
        authRequired: Boolean,
        root: JSONObject? = null
    ): AccountProfile {
        val expiresAt = token?.takeIf { it.has("expires_at") && !it.isNull("expires_at") }
            ?.optLong("expires_at", 0L)
            ?.takeIf { it > 0L }
        return AccountProfile(
            accountId = token?.optString("id").orEmpty(),
            username = token?.optString("username").orEmpty(),
            name = token?.optString("name").orEmpty(),
            subject = token?.optString("subject").orEmpty(),
            plan = token?.optString("plan").orEmpty(),
            expiresAt = expiresAt,
            authRequired = authRequired,
            services = parseServices(root),
            usage = parseUsage(root)
        )
    }

    private fun parseServices(root: JSONObject?): List<CloudServiceStatus> {
        val obj = root?.optJSONObject("services") ?: return emptyList()
        val labels = listOf(
            "asr" to "讯飞语音识别",
            "ai" to "云端 AI",
            "tts" to "语音合成",
            "geo" to "高德地图"
        )
        return labels.mapNotNull { (id, fallbackLabel) ->
            val item = obj.optJSONObject(id) ?: return@mapNotNull null
            CloudServiceStatus(
                id = id,
                label = fallbackLabel,
                provider = item.optString("provider").ifBlank { fallbackLabel },
                state = item.optString("state").ifBlank { "unknown" },
                message = item.optString("message"),
                hint = item.optString("hint"),
                credential = item.optString("credential"),
                checkedAt = item.optLong("checked_at", 0L)
            )
        }
    }

    private fun parseUsage(root: JSONObject?): Map<String, QuotaUsage> {
        val obj = root?.optJSONObject("usage") ?: return emptyMap()
        val out = LinkedHashMap<String, QuotaUsage>()
        for (id in listOf("ai", "tts", "asr")) {
            val item = obj.optJSONObject(id) ?: continue
            if (!item.has("used") && !item.has("daily_limit")) continue
            out[id] = QuotaUsage(
                used = item.optInt("used", 0),
                dailyLimit = item.optInt("daily_limit", -1),
                remaining = item.optInt("remaining", -1)
            )
        }
        return out
    }

    private fun parseProfile(body: String): AccountResult {
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: return AccountResult.Unreachable("账号服务返回了无法识别的数据")
        return AccountResult.Ok(
            parseAccountProfile(
                root.optJSONObject("token"),
                root.optBoolean("auth_required", false),
                root
            )
        )
    }

    // ------------------------------------------------------------ 扫码登录
    fun startQr(
        ctx: Context,
        deviceName: String,
        platform: String,
        baseOverride: String = ""
    ): QrStartResult {
        val base = baseOverride.trim().ifBlank { activeBase(ctx) }
        if (base.isBlank()) return QrStartResult.Error("当前没有可用的云端服务")
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject()
                .put("device_name", deviceName.take(64))
                .put("platform", platform.take(32))
                .toString()
                .toByteArray(Charsets.UTF_8)
            conn = (URL("${base.trimEnd('/')}/auth/qr/start").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 10_000
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-store")
                setFixedLengthStreamingMode(payload.size)
            }
            ServerTls.configure(ctx, conn)
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (code != 200) {
                val err = runCatching { JSONObject(body).optString("error") }.getOrNull().orEmpty()
                return QrStartResult.Error(
                    when {
                        code == 401 || code == 403 -> "当前服务未开放扫码登录，请使用账号密码登录"
                        code == 404 -> "账号服务版本较旧，暂不支持扫码登录"
                        code == 405 -> "该地址不是 CarCloud 账号服务（HTTP 405），请检查服务地址或改用自建服务"
                        code == 429 -> "请求过于频繁，请稍后再试"
                        err == "qr login unavailable" -> "账号服务暂未启用二维码登录组件"
                        code in 500..599 -> "账号服务暂时不可用（HTTP $code）"
                        else -> "账号服务返回 HTTP $code"
                    }
                )
            }
            val obj = runCatching { JSONObject(body) }.getOrNull()
                ?: return QrStartResult.Error("账号服务返回了无法识别的数据")
            val sessionId = obj.optString("session_id").trim()
            val pollSecret = obj.optString("poll_secret").trim()
            val confirmCode = obj.optString("confirm_code").trim()
            val png = runCatching {
                Base64.decode(obj.optString("qr_png_base64").trim(), Base64.DEFAULT)
            }.getOrNull()
            if (sessionId.isBlank() || pollSecret.isBlank() || confirmCode.length != 6 ||
                png == null || png.isEmpty()
            ) {
                return QrStartResult.Error("账号服务返回的登录二维码无效")
            }
            QrStartResult.Ok(
                QrLoginSession(
                    base = base.trimEnd('/'),
                    sessionId = sessionId,
                    pollSecret = pollSecret,
                    confirmCode = confirmCode,
                    qrPng = png,
                    expiresIn = obj.optInt("expires_in", 180),
                    pollIntervalMs = obj.optInt("poll_interval_ms", 2000).coerceIn(1000, 10_000)
                )
            )
        } catch (t: Throwable) {
            QrStartResult.Error("无法连接账号服务，请检查网络或稍后重试（${t.javaClass.simpleName}）")
        } finally {
            conn?.disconnect()
        }
    }

    fun pollQr(ctx: Context, session: QrLoginSession): QrPollResult {
        var conn: HttpURLConnection? = null
        return try {
            val query = URLEncoder.encode(session.sessionId, "UTF-8")
            conn = (URL("${session.base}/auth/qr/status?session_id=$query").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                requestMethod = "GET"
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-store")
                setRequestProperty("X-CarCloud-QR-Poll", session.pollSecret)
            }
            ServerTls.configure(ctx, conn)
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (code == 401 || code == 410) return QrPollResult.Expired
            if (code != 200) {
                return QrPollResult.Unreachable(
                    if (code == 405) "该地址不是 CarCloud 账号服务（HTTP 405），请检查服务地址或改用自建服务"
                    else "账号服务返回 HTTP $code"
                )
            }
            val obj = runCatching { JSONObject(body) }.getOrNull()
                ?: return QrPollResult.Unreachable("账号服务返回了无法识别的数据")
            when (obj.optString("status").trim()) {
                "pending" -> QrPollResult.Pending(obj.optInt("expires_in", 0))
                "approved" -> {
                    val token = obj.optString("token").trim()
                    val account = obj.optJSONObject("account")
                    if (token.isBlank() || account == null) {
                        return QrPollResult.Rejected("账号服务返回的账号信息无效")
                    }
                    QrPollResult.Approved(
                        token = token,
                        profile = parseAccountProfile(account, true)
                    )
                }
                "expired", "locked", "consumed" -> QrPollResult.Expired
                else -> QrPollResult.Rejected("账号服务返回未知状态")
            }
        } catch (t: Throwable) {
            QrPollResult.Unreachable("无法连接账号服务（${t.javaClass.simpleName}）")
        } finally {
            conn?.disconnect()
        }
    }
}