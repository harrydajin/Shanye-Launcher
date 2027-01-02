package com.shanoye.voice.net

import android.content.Context
import com.shanoye.voice.AsrBackoff
import com.shanoye.voice.ListenPolicy
import android.os.SystemClock
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.shanoye.voice.VoiceServerConfig
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocketFactory
import kotlin.math.abs
import kotlin.math.log10

/**
 * 走服务端转发的语音识别（仅从同签名桌面读取自建地址）。
 *
 * 为什么不让 APK 直连讯飞：直连就得把 appid/apikey/apisecret 编进 APK，
 * 反编译一遍就全暴露，别人能拿去刷额度。现在密钥只在服务器环境变量里，
 * APK 里一个字符都没有；顺带讯飞换模型、改协议、加热词都只动服务端。
 *
 * 车机侧协议（服务是自己写的，可以定得很薄）：
 *   - 连上后一路发 40ms 的 16k/16bit/单声道 PCM 二进制帧
 *   - 说完发文本 "END"
 *   - 服务端回 {"t":"p","text":"整句累计"} / {"t":"f","text":"最终"} / {"t":"e",...}
 *
 * 仅使用用户配置的 TLS 信任链，语音流由本轮收音线程持有。
 */
object RelayIat {

    private const val TAG = "RelayIat"
    private val backoff = AsrBackoff()
    private const val FRAME_SAMPLES = 640 // 40ms -> 1280 字节
    /**
     * 已经开口之后：连续这么久没声音才认为这句说完了。
     *
     * 1.5 秒太急 —— 车里说长指令（"导航到晋城市城区凤台西街人民政府"）
     * 中间换个气、想一想就断在那半句上。3 秒是正常换气的两倍余量，
     * 又不至于让人以为没听见。真正的收口主要交给服务端 VAD，
     * 这里只是兜底（服务端没回来时才由本地切）。
     */
    private const val TAIL_SILENCE_MS = 3000L

    /** 还没开口：首次（唤醒/语音助手手动开启）耐心等用户开始说话 */
    private const val OPEN_TIMEOUT_MS = 9000L

    private const val MAX_MS = 25000L

    @Volatile
    private var ws: WsClient? = null

    @Volatile
    private var cancelled = false

    @Volatile
    private var busy = false

    @Volatile
    var lastCancelled = false
        private set

    /** 最近一轮云端识别的结构化错误，供 ListenService 决定是否提示用户。 */
    @Volatile
    var lastErrorKind: String = ""
        private set

    @Volatile
    var lastErrorMessage: String = ""
        private set

    @Volatile
    var lastErrorHint: String = ""
        private set

    private fun clearError() {
        lastErrorKind = ""
        lastErrorMessage = ""
        lastErrorHint = ""
    }

    private fun setError(kind: String, message: String, hint: String = ""): String {
        lastErrorKind = kind
        lastErrorMessage = message
        lastErrorHint = hint
        return message
    }

    fun available(ctx: Context): Boolean =
        VoiceServerConfig.serverBase(ctx).let { it.isNotBlank() && backoff.allow(it, SystemClock.elapsedRealtime()) } &&
            VoiceServerConfig.loginBlockedMessage(ctx) == null &&
            hasInternet(ctx)

    private fun hasInternet(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val n = cm.activeNetwork ?: return false
        val cap = cm.getNetworkCapabilities(n) ?: return false
        cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    fun isBusy(): Boolean = busy

    internal fun start(
        ctx: Context,
        onPartial: (String) -> Unit,
        onLevel: (Float) -> Unit,
        /**
         * 没开口能等多久。续麦（上一次回答之后接着听）要传来短值 ——
         * 用户不开口就是不想再说了，不该把浮层挂在那一等等九秒。
         */
        openTimeoutMs: Long = OPEN_TIMEOUT_MS,
        /**
         * WebSocket 真正建立后回调：此时才确认本轮走云端识别，
         * 供界面把识别服务标签切到“讯飞云端”，避免连不上时先闪一下云端标签。
         */
        onReady: () -> Unit = {},
        input: com.shanoye.voice.SpeechStream,
        /**
         * [noSpeech] 仅在正常超时收尾且全程没检测到用户开口时为 true：
         * 用来区分"一直没说话"（直接安静收尾）和"开口了但没识别出来"（提示一次）。
         */
        onDone: (text: String, error: String?, noSpeech: Boolean) -> Unit
    ) {
        if (busy) {
            onDone("", "识别服务正忙", false)
            return
        }
        busy = true
        cancelled = false
        lastCancelled = false
        clearError()
        com.shanoye.voice.ListenService.handoff.launch("relay-iat") {
            run(ctx, onPartial, onLevel, openTimeoutMs, onReady, input, onDone)
        }
    }

    fun cancel() {
        cancelled = true
        lastCancelled = true
        ws?.abort()
    }

    private fun run(
        ctx: Context,
        onPartial: (String) -> Unit,
        onLevel: (Float) -> Unit,
        openTimeoutMs: Long,
        onReady: () -> Unit,
        input: com.shanoye.voice.SpeechStream,
        onDone: (String, String?, Boolean) -> Unit
    ) {
        var base = ""
        val lock = Object()
        val finished = AtomicBoolean(false)
        var finalText = ""
        val sawPartial = AtomicBoolean(false)
        var error: String? = null
        // 整轮都没过开口门限、也没收到任何识别文字 = 用户没说话，不是没听清。
        // 注意：车机麦克风增益偏低时峰峰值可能长期低于本地门限，但云端已经识别出文字，
        // 这种情况下绝不能把已识别的内容当“静音”丢掉。
        val spoken = AtomicBoolean(input.interrupt)
        val endpoint = com.shanoye.voice.NavEndpoint(com.shanoye.voice.Dialog.choosingPlace())

        fun finish() {
            synchronized(lock) {
                if (finished.compareAndSet(false, true)) {
                    lock.notifyAll()
                }
            }
        }

        try {
            base = VoiceServerConfig.serverBase(ctx)
            val asrUrl = VoiceServerConfig.asrUrl(ctx)
            if (asrUrl.isBlank()) {
                error = setError("config_error", "未配置云端语音服务地址")
                return
            }
            VoiceServerConfig.loginBlockedMessage(ctx)?.let {
                error = setError("login_required", it)
                return
            }
            val connecting = SystemClock.elapsedRealtime()
            val factory = com.example.carshared.LocalServiceTls.factory(ctx, asrUrl)
                ?: SSLSocketFactory.getDefault() as SSLSocketFactory
            val client = WsClient(
                url = asrUrl,
                onOpen = {
                    Log.i(TAG, "识别连接已建立，耗时 ${SystemClock.elapsedRealtime() - connecting}ms")
                    if (!cancelled && !finished.get()) runCatching { onReady() }
                },
                onText = { msg -> synchronized(lock) {
                    if (finished.get() || cancelled) return@synchronized
                    try {
                        val obj = JSONObject(msg)
                        when (obj.optString("t")) {
                            "p" -> {
                                val partial = obj.optString("text")
                                endpoint.update(partial, android.os.SystemClock.elapsedRealtime())
                                if (partial.isNotBlank()) {
                                    sawPartial.set(true)
                                    spoken.set(true)
                                }
                                onPartial(partial)
                            }
                            "f" -> {
                                finalText = obj.optString("text")
                                if (finalText.isNotBlank()) spoken.set(true)
                                else if (sawPartial.get()) {
                                    // 临时字幕不能直接触发指令，交给离线引擎重新听完整录音。
                                    input.sealAtCursor()
                                    error = setError("empty_result", "云端没有返回最终文字")
                                }
                                finish()
                            }
                            "e" -> {
                                val code = obj.opt("code")?.toString().orEmpty()
                                val kind = obj.optString("err_kind")
                                    .ifBlank { obj.optString("error_code") }
                                val errMsg = obj.optString("msg").trim()
                                    .ifBlank { obj.optString("message").trim() }
                                val hint = obj.optString("hint").trim()
                                error = setError(
                                    kind,
                                    errMsg.ifBlank { "识别服务异常（$code）" },
                                    hint
                                )
                                Log.w(TAG, "云端识别返回错误 kind=${kind.ifBlank { "-" }} code=$code")
                                finish()
                            }
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "解析响应失败", t)
                    }
                } },
                onClosed = { why -> synchronized(lock) {
                    if (!finished.get()) {
                        if (error == null) {
                            when {
                                why.contains("quota_exceeded") -> error = setError(
                                    "account_quota_exceeded",
                                    "今日语音识别额度已用完，请明天再试或在发布中心调整额度"
                                )
                                why.contains("rate limited") || why.contains("rate_limited") -> error = setError(
                                    "rate_limited", "语音识别请求过于频繁，请稍后再试"
                                )
                                why.contains("unauthorized") || why.contains("[1008]") -> error = setError(
                                    "login_required", "需要登录账号"
                                )
                                else -> error = setError("network", why)
                            }
                        }
                        finish()
                    }
                } },
                socketFactory = factory,
                extraHeaders = authHeaders(ctx, asrUrl)
            )
            ws = client
            if (cancelled) return
            client.connect()

            val buf = ShortArray(FRAME_SAMPLES)
            val pcm = ByteArray(FRAME_SAMPLES * 2)
            var lastVoice = 0L
            var lastLevelAt = 0L
            var samples = 0L
            var floor = 300.0
            while (!cancelled && !finished.get()) {
                var got = 0
                while (got < FRAME_SAMPLES) {
                    val r = input.read(buf, got, FRAME_SAMPLES - got)
                    if (r <= 0) break
                    got += r
                }
                if (got <= 0) break

                var sum = 0.0
                var peak = 0
                for (i in 0 until got) {
                    val v = buf[i].toInt()
                    pcm[i * 2] = (v and 0xFF).toByte()
                    pcm[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
                    val a = abs(v)
                    sum += a
                    if (a > peak) peak = a
                }
                val rms = sum / got
                samples += got
                val now = samples / 16L
                if (finished.get() || cancelled) break
                // 底噪只往下跟、慢慢往上爬，避免把自己说话的声音吸进基线
                if (peak < floor * 1.6) floor = floor * 0.92 + peak * 0.08
                val voiceGate = (floor * 3.0).coerceIn(900.0, 4000.0)
                if (peak > voiceGate || (input.interrupt && rms > 155.0)) {
                    lastVoice = now
                    spoken.set(true)
                }
                if (com.shanoye.voice.ListenPolicy.noWordsTimeout(now, openTimeoutMs, spoken.get(), sawPartial.get())) break
                val silenceLimit = if (spoken.get()) TAIL_SILENCE_MS else openTimeoutMs
                if (now - lastVoice > silenceLimit) break
                if (spoken.get() && endpoint.canFinish(now - lastVoice, android.os.SystemClock.elapsedRealtime())) {
                    Log.i(TAG, "语音指令稳定，提前收尾 quietMs=" + (now - lastVoice))
                    break
                }
                if (now >= MAX_MS) break
                if (now - lastLevelAt >= 80) {
                    lastLevelAt = now
                    onLevel(levelOf(rms))
                }

                client.sendBinary(pcm, got * 2)
            }

            if (!cancelled && !finished.get() && samples == 0L) {
                synchronized(lock) {
                    if (!finished.get()) {
                        error = setError("microphone", "麦克风没有返回音频")
                        finish()
                    }
                }
            }
            if (!cancelled && !finished.get()) {
                input.sealAtCursor()
                client.sendText("END")
                synchronized(lock) {
                    val until = SystemClock.elapsedRealtime() + ListenPolicy.FINAL_WAIT_MS
                    while (!finished.get() && !cancelled) {
                        val left = until - SystemClock.elapsedRealtime()
                        if (left <= 0L) {
                            error = setError("network", "语音识别等待超时")
                            finish()
                            break
                        }
                        lock.wait(left)
                    }
                }
            }
        } catch (t: Throwable) {
            synchronized(lock) {
                if (finished.get() || cancelled) return@synchronized
                val raw = t.message.orEmpty()
                error = when {
                    raw.contains("401") -> setError("login_required", com.example.carshared.ServiceConfigWire.LOGIN_OR_SELF_HOSTED)
                    raw.contains("403") -> setError("access_denied", com.example.carshared.ServiceConfigWire.ACCESS_DENIED)
                    raw.contains("429") || raw.contains("Too Many", ignoreCase = true) ->
                        setError("rate_limited", "语音识别请求过于频繁，请稍后再试")
                    raw.contains("握手失败") ->
                        setError("network", "云端识别连接失败，请检查网络")
                    else -> setError("network", raw.ifBlank { "识别异常" })
                }
                finish()
            }
            if (!cancelled) Log.w(TAG, "识别失败", t)
        } finally {
            finish()
            runCatching { ws?.close("收尾") }
            ws = null
            val stopped = cancelled
            if (!stopped) backoff.result(base, SystemClock.elapsedRealtime(), lastErrorKind == "network")
            busy = false
            if (stopped) onDone("", null, false)
            else onDone(finalText, error, error == null && finalText.isBlank() && !spoken.get())
        }
    }

    private fun authHeaders(ctx: Context, url: String): Map<String, String> {
        val token = VoiceServerConfig.tokenFor(ctx, url)
        return if (token.isEmpty()) emptyMap() else mapOf("X-CarCloud-Token" to token)
    }


    private fun levelOf(rms: Double): Float {
        if (rms <= 1.0) return 0f
        val db = 20 * log10(rms / 32768.0)
        return ((db + 62.0) / 42.0).toFloat().coerceIn(0f, 1f)
    }
}
