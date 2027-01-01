package com.shanoye.voice.net

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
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
 * 证书是自签的（服务器没有域名），这里用 res/raw 里的证书做 pinning，
 * 不用系统 CA、也不放行任意证书。
 */
object RelayIat {

    private const val TAG = "RelayIat"
    private const val SR = 16000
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
        VoiceServerConfig.serverBase(ctx).isNotBlank() &&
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
         * 开头多少毫秒的音频不上送。唤醒时麦克风先开、应答后播，
         * 自己那句"我在"（约 950ms）会被录进去，变成识别的第一个词。
         * 这段直接丢，用户是听完应答才开口的，不会误伤。
         */
        muteMs: Long = 0,
        /**
         * WebSocket 真正建立后回调：此时才确认本轮走云端识别，
         * 供界面把识别服务标签切到“讯飞云端”，避免连不上时先闪一下云端标签。
         */
        onReady: () -> Unit = {},
        input: com.shanoye.voice.SpeechStream? = null,
        /**
         * [noSpeech] 仅在正常超时收尾且全程没检测到用户开口时为 true：
         * 用来区分"一直没说话"（直接安静收尾）和"开口了但没识别出来"（提示一次）。
         */
        onDone: (text: String, error: String?, noSpeech: Boolean) -> Unit
    ) {
        if (busy) return
        busy = true
        cancelled = false
        lastCancelled = false
        clearError()
        Thread({ run(ctx, onPartial, onLevel, openTimeoutMs, muteMs, onReady, input, onDone) }, "relay-iat")
            .apply { isDaemon = true }.start()
    }

    fun cancel() {
        cancelled = true
        lastCancelled = true
        runCatching { ws?.close("取消") }
        ws = null
    }

    private fun run(
        ctx: Context,
        onPartial: (String) -> Unit,
        onLevel: (Float) -> Unit,
        openTimeoutMs: Long,
        muteMs: Long,
        onReady: () -> Unit,
        input: com.shanoye.voice.SpeechStream?,
        onDone: (String, String?, Boolean) -> Unit
    ) {
        var rec: AudioRecord? = null
        val lock = Object()
        var finished = false
        var finalText = ""
        var error: String? = null
        // 整轮都没过开口门限、也没收到任何识别文字 = 用户没说话，不是没听清。
        // 注意：车机麦克风增益偏低时峰峰值可能长期低于本地门限，但云端已经识别出文字，
        // 这种情况下绝不能把已识别的内容当“静音”丢掉。
        val spoken = AtomicBoolean(input != null)
        val endpoint = com.shanoye.voice.NavEndpoint(com.shanoye.voice.Dialog.choosingPlace())

        fun finish() {
            synchronized(lock) {
                if (!finished) {
                    finished = true
                    lock.notifyAll()
                }
            }
        }

        try {
            val asrUrl = VoiceServerConfig.asrUrl(ctx)
            if (asrUrl.isBlank()) {
                error = setError("config_error", "未配置云端语音服务地址")
                return
            }
            VoiceServerConfig.loginBlockedMessage(ctx)?.let {
                error = setError("login_required", it)
                return
            }
            // 先把麦克风打开，再去建连接。
            //
            // 顺序反了会丢字：建连接要走 TLS 握手 + WebSocket 升级，几百毫秒，
            // 而用户是听到唤醒应答就开始说的 —— 这段正好被吞掉，于是"导航到"
            // 没了，只剩一个地名。AudioRecord 自己的环形缓冲能兜住这一两秒，
            // 连接建好后再读，开头的音频还在。
            if (input == null) {
                rec = openRecord()
                if (rec == null) {
                    error = "麦克风打不开"
                    return
                }
                rec.startRecording()
            }
            val recStartedAt = System.currentTimeMillis()

            val factory = com.example.carshared.LocalServiceTls.factory(ctx, asrUrl)
                ?: SSLSocketFactory.getDefault() as SSLSocketFactory
            val client = WsClient(
                url = asrUrl,
                onOpen = {
                    Log.i(TAG, "识别连接已建立（麦克风已提前 ${System.currentTimeMillis() - recStartedAt}ms 打开）")
                    if (!cancelled && !finished) runCatching { onReady() }
                },
                onText = { msg ->
                    try {
                        val obj = JSONObject(msg)
                        when (obj.optString("t")) {
                            "p" -> {
                                val partial = obj.optString("text")
                                endpoint.update(partial, android.os.SystemClock.elapsedRealtime())
                                if (partial.isNotBlank()) spoken.set(true)
                                onPartial(partial)
                            }
                            "f" -> {
                                finalText = obj.optString("text")
                                if (finalText.isNotBlank()) spoken.set(true)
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
                },
                onClosed = { why ->
                    if (!finished) {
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
                                else -> error = why
                            }
                        }
                        finish()
                    }
                },
                socketFactory = factory,
                extraHeaders = authHeaders(ctx, asrUrl)
            )
            ws = client
            client.connect()

            val buf = ShortArray(FRAME_SAMPLES)
            val pcm = ByteArray(FRAME_SAMPLES * 2)
            var lastVoice = System.currentTimeMillis()
            var lastLevelAt = 0L
            val started = System.currentTimeMillis()
            // 还没开口和「说完了」是两件事：没开口时要耐心等，开口之后才按静音收口
            // 环境底噪的慢速估计，门限跟着它走，安静车库和跑高速都能用同一套判断
            var floor = 300.0
            // 静音到哪个时刻为止（0 = 不静音）
            var muteUntil = if (muteMs > 0) System.currentTimeMillis() + muteMs else 0L
            if (muteUntil > 0) Log.i(TAG, "开头静音 ${muteMs}ms（避开唤醒应答）")

            while (!cancelled && !finished) {
                var got = 0
                while (got < FRAME_SAMPLES) {
                    val r = input?.read(buf, got, FRAME_SAMPLES - got)
                        ?: rec!!.read(buf, got, FRAME_SAMPLES - got)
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
                val now = System.currentTimeMillis()

                // 唤醒应答还在播：麦克风是提前开的，这段录到的是自己那句
                //「我在」，不能当用户说的第一句送去识别。静音期也不参与
                // 开口判断，"等开口"的计时从静音结束才开始。
                if (muteUntil > 0) {
                    if (now < muteUntil) {
                        lastVoice = now
                        continue
                    }
                    muteUntil = 0
                }

                // 底噪只往下跟、慢慢往上爬，避免把自己说话的声音吸进基线
                if (peak < floor * 1.6) floor = floor * 0.92 + peak * 0.08
                val voiceGate = (floor * 3.0).coerceIn(900.0, 4000.0)
                if (peak > voiceGate || (input != null && rms > 155.0)) {
                    lastVoice = now
                    spoken.set(true)
                }
                val silenceLimit = if (spoken.get()) TAIL_SILENCE_MS else openTimeoutMs
                if (now - lastVoice > silenceLimit) break
                if (spoken.get() && endpoint.canFinish(now - lastVoice, android.os.SystemClock.elapsedRealtime())) {
                    Log.i(TAG, "语音指令稳定，提前收尾 quietMs=" + (now - lastVoice))
                    break
                }
                if (now - started > MAX_MS) break
                if (now - lastLevelAt >= 80) {
                    lastLevelAt = now
                    onLevel(levelOf(rms))
                }

                client.sendBinary(pcm.copyOf(got * 2))
            }

            if (!cancelled && !finished) {
                client.sendText("END")
                synchronized(lock) {
                    if (!finished) lock.wait(6000)
                }
            }
        } catch (t: Throwable) {
            if (error == null) {
                val raw = t.message.orEmpty()
                error = when {
                    raw.contains("401") -> setError("login_required", com.example.carshared.ServiceConfigWire.LOGIN_OR_SELF_HOSTED)
                    raw.contains("403") -> setError("access_denied", com.example.carshared.ServiceConfigWire.ACCESS_DENIED)
                    raw.contains("429") || raw.contains("Too Many", ignoreCase = true) ->
                        setError("rate_limited", "语音识别请求过于频繁，请稍后再试")
                    raw.contains("握手失败") ->
                        setError("network", "云端识别连接失败，请检查网络")
                    else -> raw.ifBlank { "识别异常" }
                }
            }
            Log.w(TAG, "识别失败", t)
        } finally {
            runCatching { ws?.close("收尾") }
            ws = null
            runCatching { rec?.stop() }
            runCatching { rec?.release() }
            busy = false
            if (cancelled) onDone("", null, false)
            else onDone(finalText, error, error == null && finalText.isBlank() && !spoken.get())
        }
    }

    private fun authHeaders(ctx: Context, url: String): Map<String, String> {
        val token = VoiceServerConfig.tokenFor(ctx, url)
        return if (token.isEmpty()) emptyMap() else mapOf("X-CarCloud-Token" to token)
    }


    private fun openRecord(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SR / 2)
        // 缓冲给到 64KB（约 2 秒 16k/16bit）。建连接的那几百毫秒里没人读
        // AudioRecord，缓冲不够就会把用户开头的字覆盖掉 —— 这是"导航到"被吞
        // 的直接原因，光挪顺序不够，还得留得下这段。
        val bufBytes = maxOf(minBuf * 4, 64_000)
        for (src in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
            val r = try {
                AudioRecord(src, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes)
            } catch (_: SecurityException) {
                return null
            } catch (_: Exception) {
                continue
            }
            if (r.state == AudioRecord.STATE_INITIALIZED) return r
            runCatching { r.release() }
        }
        return null
    }

    private fun levelOf(rms: Double): Float {
        if (rms <= 1.0) return 0f
        val db = 20 * log10(rms / 32768.0)
        return ((db + 62.0) / 42.0).toFloat().coerceIn(0f, 1f)
    }
}
