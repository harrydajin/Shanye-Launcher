package com.shanoye.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineStream
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import kotlin.math.abs
import kotlin.math.log10

/**
 * 离线语音识别：收音 → Sherpa 或已安装的 Vosk → 原始文字。
 *
 * 本 APK 只负责把声音转成文字，不理解这句话要干什么。识别结果原样交回桌面。
 * 首次安装从 APK 提取 Sherpa，后续独立更新模型，全离线识别。
 */
object VoiceEngine {

    private const val TAG = "VoiceEngine"
    private const val SR = 16000

    /** 说完了的判定：连续这么久低于门限，就当这一句结束 */
    private const val TAIL_SILENCE_MS = 900

    /** 帧能量门限下限（16bit PCM 绝对幅度均值）。实际门限按开机底噪自适应 */
    private const val SPEECH_RMS = 1200.0

    /** 前这么多毫秒只用来估底噪，不做判断 */
    private const val NOISE_PROBE_MS = 500

    /** 电平回传间隔：80ms 一次，够声纹跟得上，也不至于把广播打满 */
    private const val LEVEL_INTERVAL_MS = 80

    /** 唤醒监听里，"一句说完"的静音判定，比正式收音松一点，免得半句就切 */
    private const val WAKE_TAIL_MS = 800L

    /** 唤醒监听里单段最长多久强制收口，防止一直说个不停不判句 */
    private const val WAKE_SEG_MAX_MS = 8000L

    @Volatile
    private var model: Model? = null

    @Volatile
    private var loading = false

    @Volatile
    var listening = false
        private set

    @Volatile
    private var watching = false

    /** 桌面点了浮层外面：本轮收音/唤醒监听立刻收手 */
    @Volatile
    private var cancelRequested = false

    /** 上一轮是不是被用户主动取消的（ListenService 据此决定不发"没听清"） */
    @Volatile
    var lastCancelled = false
        private set

    /** 最近一次失败原因，界面直接用 */
    @Volatile
    var lastError: String? = null

    fun modelDir(ctx: Context): File =
        File(ctx.filesDir, "vosk-model-small-cn-0.22")

    fun isModelReady(ctx: Context): Boolean {
        val d = modelDir(ctx)
        return OfflineModelFiles.revision(d, OfflineModelFiles.vosk) > 0
    }

    /** 当前优先使用的本地识别引擎：流式 Zipformer 已装则优先，否则回退 Vosk。 */
    fun preferredLocalService(ctx: Context): String =
        if (!SherpaAsr.isModelReady(ctx) && isModelReady(ctx)) VoiceBridge.ASR_LOCAL_VOSK else VoiceBridge.ASR_LOCAL_SHERPA

    /** 模型加载要几百毫秒到一两秒，缓存住，别每次点麦克风都重来 */
    fun ensureModel(ctx: Context): Model? {
        model?.let { return it }
        synchronized(this) {
            model?.let { return it }
            if (loading) return null
            loading = true
            try {
                val dir = modelDir(ctx)
                if (!isModelReady(ctx)) {
                    lastError = "本地识别不可用，请在语音设置中恢复 Sherpa 或下载 Vosk 备用模型"
                    Log.w(TAG, lastError!!)
                    return null
                }
                val t0 = System.currentTimeMillis()
                val m = Model(dir.absolutePath)
                model = m
                lastError = null
                Log.i(TAG, "模型加载完成 ${System.currentTimeMillis() - t0}ms")
                return m
            } catch (t: Throwable) {
                lastError = "模型加载失败：${t.message}"
                Log.w(TAG, "模型加载失败", t)
                return null
            } finally {
                loading = false
            }
        }
    }

    /**
     * 打开麦克风。
     *
     * 原来用 VOICE_COMMUNICATION，那是通话音源：车机会挂上 AEC + 强降噪 + 自动增益，
     * 实测说话峰值只有 -68dBFS，识别的字都糊了。VOICE_RECOGNITION 是专给识别用的，
     * 不做通话那套处理；再不行退回 MIC（最原始的一路）。
     */
    private fun openRecord(cloud: Boolean = false): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SR / 4)
        // MIC 优先：VR 源会把 HAL 输入钉在 8kHz，识别和 AEC 都吃亏。
        val sources = if (cloud) intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC) else intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )
        for (src in sources) {
            val r = try {
                AudioRecord(
                    src, SR,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    if (cloud) maxOf(64_000, minBuf * 4) else minBuf * 4
                )
            } catch (_: SecurityException) {
                return null
            } catch (_: Exception) {
                continue
            }
            if (r.state == AudioRecord.STATE_INITIALIZED) {
                Log.i(TAG, "音源=$src 采样=$SR")
                return r
            }
            runCatching { r.release() }
        }
        lastError = "麦克风打不开（被占用或没权限）"
        Log.w(TAG, lastError!!)
        return null
    }

    /**
     * 帧能量 → 0..1 的电平。
     *
     * -62dBFS 当作 0，-20dBFS 当作满格：这两个数是从实机说话峰值（-48dB 上下）
     * 反推出来的，落在中间才有明显起伏，压到两端波形就不动了。
     */
    private fun levelOf(rms: Double): Float {
        if (rms <= 1.0) return 0f
        val db = 20 * log10(rms / 32768.0)
        return ((db + 62.0) / 42.0).toFloat().coerceIn(0f, 1f)
    }

    /** 中止当前收音 / 唤醒监听 */
    fun cancel() {
        cancelRequested = true
        watching = false
    }

    /** 建连和加载模型都不阻塞收音。回退时仍由同一录音线程接收后半句。 */
    internal fun startCapture(stream: SpeechStream, cloud: Boolean, muteMs: Long) {
        ListenService.handoff.launch("voice-capture") {
            var rec: AudioRecord? = null
            val frame = ShortArray(640)
            try {
                if (!stream.accepting) return@launch
                rec = openRecord(cloud) ?: return@launch
                rec.startRecording()
                var skip = muteMs.coerceIn(0L, 1000L).toInt() * (SR / 1000)
                while (stream.accepting) {
                    val n = rec.read(frame, 0, frame.size)
                    if (n <= 0) break
                    // 按实际样本数消除应答尾音，不从网络连接成功时重新计时。
                    val offset = minOf(n, skip)
                    skip -= offset
                    stream.append(frame, offset, n - offset)
                }
            } catch (e: Exception) {
                Log.w(TAG, "本轮收音失败", e)
            } finally {
                frame.fill(0)
                stream.endCapture()
                runCatching { rec?.stop() }
                runCatching { rec?.release() }
            }
        }
    }

    internal fun listenOnce(
        ctx: Context,
        openTimeoutMs: Long,
        onLevel: ((Float) -> Unit)? = null,
        onPartial: ((String) -> Unit)? = null,
        onEngine: ((String) -> Unit)? = null,
        input: SpeechStream,
        onDone: (String, Boolean) -> Unit
    ) {
        if (listening) return
        listening = true
        cancelRequested = false
        lastCancelled = false
        ListenService.handoff.launch("voice-listen") {
            var vosk: Recognizer? = null
            var sherpaRec: OnlineRecognizer? = null
            var sherpaStream: OnlineStream? = null
            try {
                var engineService = VoiceBridge.ASR_LOCAL_VOSK
                // 本地识别优先用流式 Zipformer（更准），模型没装或加载失败再回退 Vosk。
                if (SherpaAsr.isModelReady(ctx)) {
                    val sr = SherpaAsr.ensureModel(ctx)
                    val ss = sr?.let { SherpaAsr.createStream(it) }
                    if (sr != null && ss != null) {
                        sherpaRec = sr
                        sherpaStream = ss
                        engineService = VoiceBridge.ASR_LOCAL_SHERPA
                    }
                }
                if (sherpaStream == null) {
                    val m = ensureModel(ctx)
                    if (m == null) {
                        onDone("", false)
                        return@launch
                    }
                    vosk = Recognizer(m, SR.toFloat())
                    engineService = VoiceBridge.ASR_LOCAL_VOSK
                }
                onEngine?.invoke(engineService)
                Log.i(TAG, "本地识别引擎=${VoiceBridge.asrServiceLabel(engineService)}")

                val buf = ShortArray(1024)
                val bytes = ByteArray(2048)
                val floats = FloatArray(1024)
                val started = System.currentTimeMillis()
                var samples = 0L
                var heard = input.interrupt
                var quietSince = 0L
                var peak = 0
                var lastLevelAt = 0L
                // 底噪估出来之后门限跟着抬，固定门限会一直"听到声音"
                var noiseSum = 0.0
                var noiseFrames = 0
                var threshold = if (!input.interrupt) SPEECH_RMS else 155.0
                val endpoint = NavEndpoint(Dialog.choosingPlace())
                var lastPartial = ""
                var lastPartialAt = 0L

                while (true) {
                    if (cancelRequested) {
                        lastCancelled = true
                        Log.i(TAG, "收音被用户取消")
                        break
                    }
                    val n = input.read(buf, 0, buf.size)
                    if (n <= 0) break
                    samples += n
                    val audioMs = samples * 1000 / SR
                    var sum = 0.0
                    for (i in 0 until n) {
                        val v = buf[i]
                        bytes[i * 2] = (v.toInt() and 0xFF).toByte()
                        bytes[i * 2 + 1] = ((v.toInt() shr 8) and 0xFF).toByte()
                        floats[i] = v / 32768.0f
                        sum += abs(v.toInt())
                    }
                    if (n > 0) {
                        val rms = sum / n
                        if (rms > peak) peak = rms.toInt()
                        val now0 = audioMs
                        if (!input.interrupt && now0 < NOISE_PROBE_MS) {
                            noiseSum += rms
                            noiseFrames++
                            threshold = maxOf(SPEECH_RMS, noiseSum / noiseFrames * 3.0)
                        } else if (rms > threshold) {
                            heard = true
                            quietSince = 0
                        } else if (quietSince == 0L) {
                            quietSince = audioMs
                        }
                        // 电平回传：静音时也有底噪，声纹会轻微起伏；说话时拉开
                        if (onLevel != null && now0 - lastLevelAt >= LEVEL_INTERVAL_MS) {
                            lastLevelAt = now0
                            onLevel(levelOf(rms))
                        }
                    }
                    if (sherpaStream != null && sherpaRec != null) {
                        sherpaStream.acceptWaveform(floats.copyOf(n), SR)
                        while (sherpaRec.isReady(sherpaStream)) sherpaRec.decode(sherpaStream)
                    } else {
                        vosk?.acceptWaveForm(bytes, n * 2)
                    }

                    val now = audioMs
                    // 离线识别同样边听边出字：云端不可用时灵动岛/备用面板也能实时显示用户说的话
                    if (onPartial != null && now - lastPartialAt >= 150) {
                        lastPartialAt = now
                        val partial = if (sherpaStream != null && sherpaRec != null) {
                            runCatching { sherpaRec.getResult(sherpaStream).text }
                                .getOrDefault("")
                                .replace(" ", "")
                                .trim()
                        } else {
                            runCatching { vosk?.partialResult }
                                .getOrNull()
                                ?.let { extractText(it) }
                                .orEmpty()
                        }
                        endpoint.update(partial, now)
                        if (partial.isNotBlank() && partial != lastPartial) {
                            lastPartial = partial
                            heard = true
                            if (quietSince != 0L) quietSince = now
                            onPartial(partial)
                        }
                    }
                    if (input.replaying) continue
                    if (ListenPolicy.noWordsTimeout(now, openTimeoutMs, heard, lastPartial.isNotBlank())) {
                        lastError = "没有听到声音"
                        break
                    }
                    val quietMs = if (quietSince > 0) now - quietSince else 0L
                    if (heard && (quietMs > TAIL_SILENCE_MS || endpoint.canFinish(quietMs, now))) break
                    if (now >= 25_000L) break
                }

                // 竞态兜底：用户点取消的那一刻，这一轮可能刚好因为静音判完、正在
                // 跑 finalResult。循环已经退出了，上面的检查不会命中，这里再补一次，
                // 否则点了取消还是会弹出一个"识别结果"。
                if (cancelRequested) lastCancelled = true
                if (lastCancelled) {
                    // 取消不是"没听清"：把文字留空、标记置位，让上层别弹提示
                    onDone("", false)
                    return@launch
                }
                val raw = if (sherpaStream != null && sherpaRec != null) {
                    runCatching {
                        sherpaStream.inputFinished()
                        while (sherpaRec.isReady(sherpaStream)) sherpaRec.decode(sherpaStream)
                        sherpaRec.getResult(sherpaStream).text
                    }.getOrDefault("").replace(" ", "").trim()
                } else {
                    runCatching { vosk?.finalResult }
                        .getOrNull()
                        ?.let { extractText(it) }
                        ?: ""
                }
                // 小模型对「智」极不稳定：实机把整句听成过「你好小字」。
                // 回传前先把词形归一化，桌面才认得唤醒词，浮层上也不会显示错字。
                val text = normalizeWake(raw)
                val db = if (peak <= 0) -120.0 else 20 * log10(peak / 32768.0)
                Log.i(TAG, "识别完成 ${System.currentTimeMillis() - started}ms peak=${db.toInt()}dBFS 字数=${text.length} 引擎=${VoiceBridge.asrServiceLabel(engineService)}")
                onDone(text, samples > 0 && ListenPolicy.silent(heard, lastPartial, text))
            } catch (t: Throwable) {
                if (cancelRequested) {
                    lastCancelled = true
                    onDone("", false)
                } else {
                    lastError = "识别失败：${t.message}"
                    Log.w(TAG, "识别失败", t)
                    onDone("", false)
                }
            } finally {
                runCatching { vosk?.close() }
                runCatching { sherpaStream?.release() }
                listening = false
            }
        }
    }

    /**
     * 常驻唤醒词监听：连续普通识别，靠文本判断有没有说唤醒词。
     *
     * 为什么不再用 KWS 语法：Grammer 模式的 Recognizer(model, sr, grammar) 要求模型
     * 带可动态编译的词图。中文小模型（small-cn-0.22）没有这份图，词表里的词全被当成
     * OOV —— 实测每个端点都只吐 `[unk]`，日志里几十条 `KWS 命中: [unk][unk]`，
     * 所以不管说多少遍都唤不醒。现在退回到模型最擅长的普通识别，命中靠字符串匹配，
     * 识别能力一点没损失。
     *
     * 命中后回调 [onWake]，调用方负责转成一轮正常收音；本循环随即退出，
     * 由会话结束再重新挂回来。
     */
    fun watchWake(ctx: Context, onWake: () -> Unit) {
        if (SherpaWake.isRunning()) {
            Log.i(TAG, "关键词引擎已在监听，跳过本地唤醒")
            return
        }
        if (watching) return
        watching = true
        cancelRequested = false
        Thread({
            var rec: AudioRecord? = null
            var vosk: Recognizer? = null
            try {
                // 正式收音还没收尾时先别抢麦：等它结束再挂回来，
                // 否则这一挂会被 listening 挡住，之后再也叫不醒
                var guard = 0
                while (listening && watching && guard < 40) {
                    Thread.sleep(300)
                    guard++
                }
                if (!watching) return@Thread
                if (SherpaWake.isRunning()) {
                    Log.i(TAG, "关键词引擎已接管监听，取消本地唤醒兜底")
                    return@Thread
                }
                val m = ensureModel(ctx)
                if (m == null) {
                    Log.w(TAG, "模型未就绪，无法监听唤醒词")
                    return@Thread
                }
                vosk = runCatching { Recognizer(m, SR.toFloat()) }.getOrNull()
                if (vosk == null) {
                    Log.w(TAG, "识别器建不起来，无法监听唤醒词")
                    return@Thread
                }
                rec = openRecord() ?: return@Thread
                rec.startRecording()
                val targetWord = VoiceBridge.wakeWord(ctx)
                Log.i(TAG, "开始监听唤醒词: $targetWord")

                // 2048 samples（16k 采样下 128ms 一块）：acceptWaveForm 的调用次数减半，
                // Vosk 内部每块的帧边界处理也少一轮。代价是唤醒最多晚 64ms。
                val buf = ShortArray(2048)
                val bytes = ByteArray(4096)
                var heard = false
                var lastVoice = System.currentTimeMillis()
                var segStart = lastVoice
                var noiseSum = 0.0
                var noiseFrames = 0
                var threshold = 900.0

                while (watching && !cancelRequested) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) break
                    var sum = 0.0
                    for (i in 0 until n) {
                        val v = buf[i]
                        bytes[i * 2] = (v.toInt() and 0xFF).toByte()
                        bytes[i * 2 + 1] = ((v.toInt() shr 8) and 0xFF).toByte()
                        sum += abs(v.toInt())
                    }
                    val rms = sum / n
                    // 底噪自适应：车机怠速/空调的持续底噪各不相同，固定门限会一直"听见"
                    if (noiseFrames < 40) {
                        noiseSum += rms
                        noiseFrames++
                        threshold = maxOf(700.0, noiseSum / noiseFrames * 2.5)
                    }
                    val now = System.currentTimeMillis()
                    if (rms > threshold) {
                        heard = true
                        lastVoice = now
                    }
                    vosk.acceptWaveForm(bytes, n * 2)

                    val segDone = heard && now - lastVoice > WAKE_TAIL_MS
                    val segTooLong = now - segStart > WAKE_SEG_MAX_MS
                    if (segDone || segTooLong) {
                        val text = normalizeWake(
                            runCatching { vosk.finalResult }.getOrNull()?.let { extractText(it) } ?: ""
                        )
                        runCatching { vosk.reset() }
                        heard = false
                        segStart = now
                        if (text.isNotEmpty()) Log.i(TAG, "唤醒监听听到（${text.length} 字）")
                        if (isWake(text, targetWord)) {
                            Log.i(TAG, "唤醒词命中")
                            onWake()
                            break
                        }
                    } else if (!heard && now - segStart > 15000) {
                        // 十几秒没人说话，清一次上下文，防止残句越积越长
                        runCatching { vosk.reset() }
                        segStart = now
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "唤醒监听失败", t)
            } finally {
                runCatching { rec?.stop() }
                runCatching { rec?.release() }
                runCatching { vosk?.close() }
                watching = false
                Log.i(TAG, "停止监听唤醒词")
            }
        }, "voice-wake").apply { isDaemon = true }.start()
    }

    fun stopWake() {
        watching = false
    }

    /** 唤醒监听是否还在占用麦克风（测试收音前等它放干净） */
    fun isWakeWatching(): Boolean = watching

    /** 当前是不是有一轮收音正在进行（续麦前先看这个，别叠着开） */
    fun isListening(): Boolean = listening

    /** 仅用于 Vosk 兜底监听。避免普通问候或短句误触发。 */
    private fun isWake(text: String, targetWord: String = VoiceBridge.WAKE_WORD): Boolean {
        val target = targetWord.replace(" ", "").trim()
        if (target.isEmpty() || text.isEmpty()) return false
        if (text.contains(target)) return true
        return target == VoiceBridge.WAKE_WORD &&
            listOf("你好小也", "你好小叶", "你好晓野", "你好小夜").any(text::contains)
    }

    /**
     * 唤醒词里「智」的同音写法。
     *
     * 16k 小模型对 zh/ch/sh 分得不清，实测把「你好小智」整句听成「你好小字」。
     * 这一位本来就是开集，模型只能按声母韵母猜，同音的「字志至治制稚致置质」
     * 都会冒出来。统一压回「小智」，唤醒判定和桌面解析就只认一个词形。
     */
    private const val WAKE_TAIL = "字志至治制稚致置质智子只纸指止汁之支枝知蜘脂"

    /**
     * 把「小 + 同音字」压回「小智」。
     *
     * 只动紧跟「小」的那一个字：像「小区」「小声」这种后一个字不在同音表里的，
     * 原样留着，不会把正常句子改坏。
     */
    private fun normalizeWake(s: String): String {
        if (s.isEmpty()) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '小' && i + 1 < s.length && WAKE_TAIL.indexOf(s[i + 1]) >= 0) {
                sb.append("小智")
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    /** Vosk 返回 {"text":"..."} 或 {"partial":"..."}，抠出文本 */
    private fun extractText(json: String): String {
        val key = if (json.contains("\"text\"")) "\"text\"" else "\"partial\""
        val i = json.indexOf(key)
        if (i < 0) return ""
        val start = json.indexOf('"', i + key.length + 1)
        if (start < 0) return ""
        val sb = StringBuilder()
        var j = start + 1
        while (j < json.length) {
            val c = json[j]
            if (c == '\\' && j + 1 < json.length) {
                sb.append(json[j + 1])
                j += 2
                continue
            }
            if (c == '"') break
            sb.append(c)
            j++
        }
        // Vosk 中文输出词之间带空格，去掉
        return sb.toString().replace(" ", "").trim()
    }
}
