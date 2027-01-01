package com.example.carlauncher.voice

import android.content.Context
import android.util.Log
import com.example.carlauncher.net.AppEndpoints
import com.example.carlauncher.net.CloudAccess
import com.example.carlauncher.net.CloudServiceException
import com.example.carlauncher.net.ServerTls
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * 请求只含本句、有限的短期问答与相应状态。模型凭据留在服务器，返回值会再次按动作白名单校验。
 */
object AiVoiceClient {

    private const val TAG = "AiVoiceClient"
    private const val MAX_RESPONSE_BYTES = 16 * 1024
    private const val MAX_TTS_RESPONSE_BYTES = 256 * 1024
    private const val MAX_SPEECH_TEXT = 120
    private val allowedActions = setOf(
        "navigate", "navigate_home", "open_music", "show_apps", "home", "open_app",
        "media_play", "media_pause", "media_next", "media_previous",
        "volume_up", "volume_down", "mute", "unmute", "volume_set", "time"
    )

    data class Action(val type: String, val target: String? = null, val value: Int? = null)
    data class Result(val status: String, val reply: String, val actions: List<Action>, val places: List<String> = emptyList())

    @Throws(IOException::class)
    internal fun understand(ctx: Context, text: String, body: ByteArray, epoch: Long, track: ((HttpURLConnection) -> Boolean)? = null): Result {
        val clean = text.trim()
        if (clean.isEmpty()) throw CloudServiceException("没有可识别的说话内容", service = "ai", kind = "config_error")
        if (clean.length > 240) throw CloudServiceException("这句话太长了，请缩短后再试", service = "ai", kind = "config_error")
        CloudAccess.blockedMessage(ctx)?.let { throw CloudServiceException(it, service = "ai", kind = "login_required") }
        if (epoch != AppEndpoints.authEpoch) throw IOException("账号已变更")
        val endpoint = voiceEndpoint(ctx, "/voice/understand")
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4_000
            // 服务端默认模型超时 14s，外层 wait_for 16s；客户端留 18s，避免服务端已出结果前先报失败。
            readTimeout = 18_000
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            applyClientAuth(this, ctx)
        }
        try {
            if (track?.invoke(connection) == false) throw IOException("本轮请求已结束")
            ServerTls.configure(ctx, connection)
            if (epoch != AppEndpoints.authEpoch || endpoint != voiceEndpoint(ctx, "/voice/understand"))
                throw IOException("账号或服务已变更")
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            if (code == 401 || code == 403) {
                throw CloudServiceException(com.example.carshared.ServiceConfigWire.rejection(code), service = "ai",
                    kind = if (code == 401) "login_required" else "access_denied")
            }
            if (code !in 200..299) throw serviceError(connection, code, "ai", "云端 AI")
            val response = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(2048)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_RESPONSE_BYTES) {
                        throw CloudServiceException("云端 AI 返回内容过大，请稍后再试", service = "ai", kind = "upstream_error")
                    }
                    output.write(buffer, 0, count)
                }
                output.toString(Charsets.UTF_8.name())
            }
            return parseResult(JSONObject(response))
        } catch (t: Throwable) {
            Log.w(TAG, "意图服务请求失败：${t.javaClass.simpleName} kind=${(t as? CloudServiceException)?.kind.orEmpty()}")
            throw mapFailure(t, "ai", "云端 AI")
        } finally {
            connection.disconnect()
        }
    }

    /** 只合成 AI 的动态回复文字，返回 MP3 字节；凭据和音色选择都留在服务器。 */
    @Throws(IOException::class)
    fun synthesizeSpeech(ctx: Context, text: String, track: ((HttpURLConnection) -> Boolean)? = null): ByteArray {
        val clean = text.trim()
        if (clean.isEmpty()) {
            throw CloudServiceException("没有可播报的文字", service = "tts", kind = "config_error")
        }
        if (clean.length > MAX_SPEECH_TEXT) {
            throw CloudServiceException("播报内容过长，无法合成语音", service = "tts", kind = "config_error")
        }
        CloudAccess.blockedMessage(ctx)?.let {
            throw CloudServiceException(it, service = "tts", kind = "login_required")
        }
        val endpoint = voiceEndpoint(ctx, "/voice/tts")
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 14_000
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "audio/mpeg")
            setRequestProperty("Cache-Control", "no-store")
            applyClientAuth(this, ctx)
        }
        try {
            if (track?.invoke(connection) == false) throw IOException("本轮请求已结束")
            ServerTls.configure(ctx, connection)
            val body = JSONObject().put("text", clean).toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            if (code == 401 || code == 403) {
                throw CloudServiceException(com.example.carshared.ServiceConfigWire.rejection(code), service = "tts",
                    kind = if (code == 401) "login_required" else "access_denied")
            }
            if (code !in 200..299) throw serviceError(connection, code, "tts", "语音合成")
            val audio = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_TTS_RESPONSE_BYTES) {
                        throw CloudServiceException("语音合成返回内容过大，请稍后再试", service = "tts", kind = "upstream_error")
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            if (audio.size < 128 || !looksLikeMp3(audio)) {
                throw CloudServiceException("语音合成返回的音频无效，请稍后再试", service = "tts", kind = "upstream_error")
            }
            return audio
        } catch (t: Throwable) {
            Log.w(TAG, "语音合成请求失败：${t.javaClass.simpleName} kind=${(t as? CloudServiceException)?.kind.orEmpty()}")
            throw mapFailure(t, "tts", "语音合成")
        } finally {
            connection.disconnect()
        }
    }

    private fun voiceEndpoint(ctx: Context, suffix: String): String {
        val base = AppEndpoints.voiceBase(ctx)
        if (base.isBlank()) {
            val blocked = CloudAccess.blockedMessage(ctx)
            if (blocked != null) {
                throw CloudServiceException(blocked, kind = "login_required")
            }
            throw CloudServiceException(
                "未配置云端语音服务地址，请先登录账号或配置自建服务",
                kind = "config_error"
            )
        }
        return "$base$suffix"
    }

    /**
     * 读取服务端结构化错误：优先用服务端给出的 message，其次按状态码给中文兜底，
     * 不再把 HTTP 文本直接展示到语音播报里。
     */
    private fun serviceError(
        connection: HttpURLConnection,
        code: Int,
        service: String,
        label: String
    ): CloudServiceException {
        val body = runCatching {
            connection.errorStream?.use { input ->
                val buf = ByteArray(8192)
                val n = input.read(buf).coerceAtLeast(0)
                String(buf, 0, n, Charsets.UTF_8)
            }.orEmpty()
        }.getOrDefault("")
        val obj = runCatching { JSONObject(body) }.getOrNull()
        val kind = obj?.optString("error_code").orEmpty()
            .ifBlank { obj?.optString("error").orEmpty() }
        val message = obj?.optString("message").orEmpty().trim()
        val hint = obj?.optString("hint").orEmpty().trim()
        val fallback = when {
            code == 429 -> "请求过于频繁，请稍后再试"
            code in 500..599 -> "${label}暂时不可用，请稍后再试"
            else -> "${label}请求失败（HTTP $code）"
        }
        return CloudServiceException(
            message = message.ifBlank { fallback },
            service = obj?.optString("service").orEmpty().ifBlank { service },
            kind = kind,
            hint = hint
        )
    }

    private fun mapFailure(t: Throwable, service: String, label: String): CloudServiceException {
        if (t is CloudServiceException) return t
        return when (t) {
            is SocketTimeoutException -> CloudServiceException(
                "连接${label}超时，请检查网络", service = service, kind = "network", cause = t
            )
            is UnknownHostException -> CloudServiceException(
                "网络不可用，无法连接${label}", service = service, kind = "network", cause = t
            )
            is IOException -> {
                val raw = t.message.orEmpty()
                when {
                    raw.contains("too large", ignoreCase = true) -> CloudServiceException(
                        "${label}返回内容过大，请稍后再试", service = service, kind = "upstream_error", cause = t
                    )
                    raw.contains("missing actions", true) ||
                        raw.contains("AI", true) && raw.contains("invalid", true) ||
                        raw.contains("unsupported AI", true) ||
                        raw.contains("too many AI", true) -> CloudServiceException(
                        "${label}返回格式异常，请稍后再试", service = service, kind = "upstream_error", cause = t
                    )
                    else -> CloudServiceException(
                        "连接${label}失败，请检查网络", service = service, kind = "network", cause = t
                    )
                }
            }
            else -> CloudServiceException(
                "${label}返回格式异常，请稍后再试", service = service, kind = "upstream_error", cause = t
            )
        }
    }

    private fun applyClientAuth(connection: HttpURLConnection, ctx: Context) {
        val token = AppEndpoints.accountToken(ctx).trim()
        if (token.isNotEmpty()) connection.setRequestProperty("X-CarCloud-Token", token)
    }

    private fun looksLikeMp3(data: ByteArray): Boolean {
        if (data.size < 128) return false
        if ((data[0].toInt() and 0xFF) == 0x49 &&
            data[1].toInt() == 0x44 &&
            data[2].toInt() == 0x33
        ) return true
        val b0 = data[0].toInt() and 0xFF
        val b1 = data[1].toInt() and 0xFF
        return b0 == 0xFF && (b1 and 0xE0) == 0xE0
    }

    private fun parseResult(root: JSONObject): Result {
        val status = root.optString("status")
        val reply = root.optString("reply").trim()
        val rawActions = root.optJSONArray("actions") ?: throw IOException("missing actions")
        if (status !in setOf("execute", "answer", "clarify") || reply.isBlank() || reply.length > 120) {
            throw IOException("invalid AI result")
        }
        if (rawActions.length() > 3) throw IOException("too many AI actions")
        val actions = ArrayList<Action>(rawActions.length())
        for (index in 0 until rawActions.length()) {
            val item = rawActions.optJSONObject(index) ?: throw IOException("invalid AI action")
            val type = item.optString("type")
            if (type !in allowedActions) throw IOException("unsupported AI action")
            var target: String? = null
            var value: Int? = null
            if (type == "navigate" || type == "open_app") {
                target = item.optString("target").trim()
                val maxLength = if (type == "navigate") 80 else 40
                if (target.isBlank() || target.length > maxLength) throw IOException("invalid AI target")
            }
            if (type == "volume_set") {
                val raw = item.opt("value") as? Number ?: throw IOException("invalid AI volume")
                val amount = raw.toInt()
                if (amount !in 0..100 || raw.toDouble() != amount.toDouble()) {
                    throw IOException("invalid AI volume")
                }
                value = amount
            }
            actions += Action(type, target, value)
        }
        if ((status == "execute") != actions.isNotEmpty()) throw IOException("invalid AI action set")
        val names = root.optJSONArray("places")
        val places = if (status == "answer" && names != null && names.length() in 1..3) {
            (0 until names.length()).mapNotNull { names.opt(it) as? String }
                .filter { it.length in 2..40 && it in reply }.distinct()
                .takeIf { it.size == names.length() && it.zipWithNext().all { (a, b) -> reply.indexOf(a) < reply.indexOf(b) } }
                .orEmpty()
        } else emptyList()
        return Result(status, reply, actions, places)
    }

}
