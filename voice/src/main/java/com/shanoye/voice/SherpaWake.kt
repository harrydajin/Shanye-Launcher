package com.shanoye.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.shanoye.voice.aec.SpeexAec
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 开源离线唤醒兜底：sherpa-onnx KWS（Apache-2.0）+ 官方中英双语 Zipformer 3M int8 模型。
 *
 * 模型随 APK 打包，唤醒不需要账号、网络或第三方鉴权。
 * 双声道先按车机接线整理成「播放参考、麦克风」，再做回声消除。
 * 单声道仅绑定本次录音会话的系统 AEC，不切换全局音频模式。
 */
object SherpaWake {
    @Volatile internal var interrupt: SpeechInterrupt? = null

    private const val TAG = "SherpaWake"
    private const val SR = 16000
    private const val AEC_FRAME = 320 // 20ms @16k
    private const val STEREO_READ = AEC_FRAME * 4 * 2 // 640 帧立体声 = 2560 字节 = 40ms
    private const val MONO_CHUNK = 640 // 40ms @16k
    private const val REF_CHANNEL = 0
    private const val MIC_CHANNEL = 1
    private const val KWS_DIR = "sherpa_kws"
    private const val KEYWORDS_ASSET = "$KWS_DIR/keywords.txt"

    private val stateLock = Any()
    private val initLock = Any()
    private val fired = AtomicBoolean(false)

    @Volatile
    private var spotter: KeywordSpotter? = null
    @Volatile
    private var running = false
    internal data class Profile(val word: String, val useExtension: Boolean, val detector: Boolean,
        val input: WakeInput = WakeInput.RIGHT, val systemAec: Boolean = true)
    internal fun monoInput(ctx: Context) =
        ctx.getSharedPreferences("voice_prefs", Context.MODE_PRIVATE).getBoolean("wake_mono_input", false)

    internal fun input(ctx: Context): WakeInput = when {
        monoInput(ctx) -> WakeInput.MONO
        ctx.getSharedPreferences("voice_prefs", Context.MODE_PRIVATE).getBoolean("wake_mic_left", false) -> WakeInput.LEFT
        else -> WakeInput.RIGHT
    }

    internal fun systemAec(ctx: Context) =
        ctx.getSharedPreferences("voice_prefs", Context.MODE_PRIVATE).getBoolean("wake_system_aec", true)

    private fun profile(ctx: Context, word: String, extension: Boolean): Profile {
        val saved = input(ctx)
        val route = if (probe != null && saved == WakeInput.MONO) WakeInput.RIGHT else saved
        return Profile(word, extension, WakeProvider.enabled(ctx), route, systemAec(ctx))
    }

    @Volatile private var probe: WakeChannels? = null
    @Volatile private var channels: WakeChannels? = null
    @Volatile private var actualInput = WakeInput.RIGHT
    @Volatile private var systemAecEnabled = false
    @Volatile private var actualAec = ""

    @Synchronized internal fun beginCheck(): WakeChannels? {
        if (probe != null || interrupt != null || !running) return null
        return WakeChannels().also { probe = it }
    }

    @Synchronized internal fun endCheck(test: WakeChannels) {
        if (test === probe) probe = null
    }

    internal fun channelLevels(): String? = if (!running) null else
        (probe ?: channels)?.levels(SystemClock.elapsedRealtime())

    internal fun activeAec(): String = when {
        !running -> "暂未监听"
        probe != null -> "检测声道中"
        actualInput != WakeInput.MONO -> "${actualInput.text}收音 · $actualAec"
        systemAecEnabled -> "单声道 · 系统回声消除已开启"
        activeProfile?.systemAec == true -> "单声道 · 系统未提供可用的回声消除"
        else -> "单声道 · 原始收音"
    }

    private fun attachAec(recorder: AudioRecord): AcousticEchoCanceler? {
        val effect = runCatching {
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(recorder.audioSessionId) else null
        }.getOrNull() ?: return null
        if (runCatching {
                if (!effect.enabled) effect.setEnabled(true)
                effect.enabled
            }.getOrDefault(false)) return effect
        runCatching { effect.release() }
        return null
    }

    // Only the post-processing peak and its age are exposed, never the audio samples.
    @Volatile private var signal = WakeInputLevel()
    fun inputStatus(): String = signal.status(android.os.SystemClock.elapsedRealtime(), running)
    @Volatile private var activeProfile: Profile? = null
    @Volatile
    private var onHit: (() -> Unit)? = null
    private var rec: AudioRecord? = null
    @Volatile private var stream: OnlineStream? = null
    private var worker: Thread? = null
    private var generation = 0

    /** 初始化 KWS 模型（只加载一次，后台线程调用；失败不会抛到主线程） */
    fun ensureInit(ctx: Context): Boolean {
        spotter?.let { return true }
        synchronized(initLock) {
            spotter?.let { return true }
            return try {
                val base = KWS_DIR
                val config = KeywordSpotterConfig(
                    featConfig = FeatureConfig(sampleRate = SR, featureDim = 80),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(
                            encoder = "$base/encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
                            decoder = "$base/decoder-epoch-13-avg-2-chunk-16-left-64.onnx",
                            joiner = "$base/joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
                        ),
                        tokens = "$base/tokens.txt",
                        numThreads = 2,
                        provider = "cpu",
                        modelType = "zipformer2",
                    ),
                    maxActivePaths = 4,
                    keywordsFile = KEYWORDS_ASSET,
                    keywordsScore = 1.5f,
                    keywordsThreshold = 0.25f,
                    numTrailingBlanks = 2,
                )
                val s = KeywordSpotter(assetManager = ctx.applicationContext.assets, config = config)
                spotter = s
                Log.i(TAG, "sherpa-onnx 开源 KWS 模型已加载")
                true
            } catch (t: Throwable) {
                Log.e(TAG, "加载 sherpa-onnx KWS 模型失败", t)
                false
            }
        }
    }

    /**
     * 唤醒词和回声消除方案都没有改变时才复用当前监听。
     * 没有可用的唤醒服务且无法建立本地模型时返回 false。
     */
    fun start(ctx: Context, keyword: String, hit: () -> Unit): Boolean {
        val w = keyword.trim().ifBlank { VoiceBridge.WAKE_WORD }
        VoiceNative.detect(ctx)
        val useExtension = VoiceBridge.aecEngine(ctx) == VoiceBridge.AEC_UNISOUND
        val profile = profile(ctx, w, useExtension)
        if (running && activeProfile == profile) {
            onHit = hit
            return true
        }
        if (running) stop()
        // Binding a separate detector does not require a Sherpa vocabulary or native model.
        WakeProvider.start(ctx, w)
        val newStream = runCatching {
            val line = SherpaKeyword.buildKeywordLine(ctx,w)
            if (line != null && ensureInit(ctx)) spotter?.createStream(line) else null
        }.onFailure { Log.w(TAG, "备用唤醒引擎初始化失败", it) }.getOrNull()
        val kws = spotter
        if (newStream == null && !WakeProvider.connecting()) return false
        val stereoRec = if (profile.input == WakeInput.MONO) null else openStereoRecord()
        val newRec = stereoRec ?: openMonoRecord()
        if (newRec == null) {
            WakeProvider.stop()
            runCatching { newStream?.release() }
            Log.w(TAG, "开源唤醒麦克风打不开")
            return false
        }
        val stereo = stereoRec != null
        var effect = if (!stereo && profile.systemAec) attachAec(newRec) else null
        try {
            try {
                newRec.startRecording()
                check(newRec.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            } catch (first: Exception) {
                if (effect == null) throw first
                runCatching { effect?.release() }
                effect = null
                newRec.startRecording()
                check(newRec.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            }
        } catch (t: Throwable) {
            runCatching { effect?.release() }
            WakeProvider.stop()
            runCatching { newStream?.release() }
            runCatching { newRec.release() }
            Log.w(TAG, "开源唤醒 startRecording 失败", t)
            return false
        }
        var startGen = 0
        val realThread = Thread({
            runWorker(startGen, kws, newStream, newRec, stereo, w, ctx.applicationContext, useExtension, effect)
        }, "sherpa-kws").apply { isDaemon = true }
        synchronized(stateLock) {
            startGen = ++generation
            activeProfile = profile
            actualInput = if (stereo) profile.input else WakeInput.MONO
            channels = if (stereo) WakeChannels() else null
            systemAecEnabled = effect != null
            actualAec = "正在准备"
            signal = WakeInputLevel(stereo)
            onHit = hit
            stream = newStream
            rec = newRec
            worker = realThread
            fired.set(false)
            running = true
        }
        realThread.start()
        Log.i(TAG, "开源唤醒已启动：$w（${if (stereo) "立体声" else "单声道"}）")
        return true
    }

    private fun runWorker(
        gen: Int,
        kws: KeywordSpotter?,
        myStream: OnlineStream?,
        myRec: AudioRecord,
        stereo: Boolean,
        w: String,
        context: Context,
        useExtension: Boolean,
        effect: AcousticEchoCanceler?,
    ) {
        try {
            if (!stereo) pumpMono(gen, kws, myStream, myRec)
            else if (!useExtension || !pumpExtension(context, gen, kws, myStream, myRec)) {
                if (useExtension) Log.w(TAG, "回声消除扩展不可用，回退 SpeexDSP")
                pumpStereo(gen, kws, myStream, myRec)
            }
        } catch (t: Throwable) {
            if (gen == generation) Log.w(TAG, "开源唤醒音频线程异常", t)
        } finally {
            runCatching { myRec.stop() }
            runCatching { effect?.release() }
            runCatching { myRec.release() }
            runCatching { myStream?.release() }
            synchronized(stateLock) {
                if (gen == generation) {
                    WakeProvider.stop()
                    running = false
                    if (rec === myRec) rec = null
                    if (stream === myStream) stream = null
                    if (worker === Thread.currentThread()) worker = null
                }
            }
            Log.i(TAG, "开源唤醒监听结束（$w）")
        }
    }

    // The extension, Speex and direct interruption must see exactly the same channel order.
    private fun prepareStereo(bytes: ByteArray): Boolean {
        val test = probe
        val now = SystemClock.elapsedRealtime()
        if (test != null) {
            test.accept(bytes, now, true)
            return false
        }
        channels?.accept(bytes, now, false)
        actualInput.normalize(bytes)
        return true
    }

    private fun pumpExtension(ctx: Context, gen: Int, kws: KeywordSpotter?, stream: OnlineStream?, rec: AudioRecord): Boolean {
        val processor = VoiceNative.open(ctx) ?: return false
        try {
            val stereo = ByteArray(600 * 4)
            var samples = FloatArray(600)
            var empty = 0
            var live = false
            while (running && gen == generation && !fired.get()) {
                var size = 0
                while (size < stereo.size && running && gen == generation) {
                    val n = rec.read(stereo, size, stereo.size - size)
                    if (n <= 0) return true
                    size += n
                }
                if (size != stereo.size || !running || gen != generation) return true
                if (!prepareStereo(stereo)) continue
                val mono = runCatching { processor.process(stereo, null) }.getOrElse { return false }
                if (mono == null || mono.isEmpty()) {
                    if (++empty >= 8) return false
                    continue
                }
                empty = 0
                if (mono.size % 2 != 0 || mono.size > stereo.size) return false
                if (!live) { actualAec = "云知声 AEC"; Log.i(TAG, "云知声扩展已输出音频"); live = true }
                val capture = interrupt
                capture?.accept(stereo, mono)
                if (capture?.stream != null) continue
                if (samples.size != mono.size / 2) samples = FloatArray(mono.size / 2)
                for (i in samples.indices) {
                    samples[i] = ((mono[i * 2 + 1].toInt() shl 8) or (mono[i * 2].toInt() and 255)) / 32768f
                }
                if (feed(gen, kws, stream, samples)) return true
            }
            return true
        } finally {
            runCatching { processor.release() }
        }
    }

    private fun pumpStereo(gen: Int, kws: KeywordSpotter?, s: OnlineStream?, r: AudioRecord) {
        var aec = 0L
        runCatching { SpeexAec.nativeCreate(AEC_FRAME, 8000, SR) }.onFailure {
            Log.w(TAG, "创建 Speex AEC 失败，开源兜底退化为直通", it)
        }.getOrNull()?.let { aec = it }

        val buf = ByteArray(STEREO_READ)
        val near = ShortArray(AEC_FRAME)
        val far = ShortArray(AEC_FRAME)
        val outBlock = ShortArray(AEC_FRAME)
        val outSamples = ShortArray(AEC_FRAME * 2)
        val floats = FloatArray(AEC_FRAME * 2)
        val clean = ByteArray(outSamples.size * 2)
        try {
            while (running && gen == generation && !fired.get()) {
                var got = 0
                while (got < STEREO_READ && running && gen == generation && !fired.get()) {
                    val n = r.read(buf, got, STEREO_READ - got)
                    if (n <= 0) break
                    got += n
                }
                if (got < STEREO_READ) break
                if (!prepareStereo(buf)) continue
                var pos = 0
                for (blk in 0 until 2) {
                    val base = blk * AEC_FRAME * 4
                    for (i in 0 until AEC_FRAME) {
                        val p = base + i * 4
                        val left = ((buf[p + 1].toInt() shl 8) or (buf[p].toInt() and 0xFF)).toShort()
                        val right = ((buf[p + 3].toInt() shl 8) or (buf[p + 2].toInt() and 0xFF)).toShort()
                        far[i] = if (REF_CHANNEL == 0) left else right
                        near[i] = if (MIC_CHANNEL == 0) left else right
                    }
                    val ok = aec != 0L && runCatching {
                        SpeexAec.nativeProcess(aec, near, far, outBlock) == 0
                    }.getOrDefault(false)
                    actualAec = if (ok) "SpeexDSP" else "未启用回声消除"
                    val src = if (ok) outBlock else near
                    for (i in 0 until AEC_FRAME) {
                        outSamples[pos++] = src[i]
                    }
                }
                // 双声道的回采参考和消回声后的近端语音交给插话检测。已接管时只续写语音流。
                val capture = interrupt
                if (capture != null && aec != 0L) {
                    for (i in outSamples.indices) {
                        val sample = outSamples[i].toInt()
                        clean[2 * i] = sample.toByte()
                        clean[2 * i + 1] = (sample shr 8).toByte()
                    }
                    capture.accept(buf, clean)
                    if (capture.stream != null) continue
                }
                for (i in 0 until outSamples.size) {
                    floats[i] = outSamples[i] / 32768.0f
                }
                if (feed(gen, kws, s, floats)) return
            }
        } finally {
            if (aec != 0L) runCatching { SpeexAec.nativeDestroy(aec) }
        }
    }

    private fun pumpMono(gen: Int, kws: KeywordSpotter?, s: OnlineStream?, r: AudioRecord) {
        val pcm = ShortArray(MONO_CHUNK)
        val floats = FloatArray(MONO_CHUNK)
        while (running && gen == generation && !fired.get()) {
            val n = r.read(pcm, 0, pcm.size)
            if (n <= 0) break
            for (i in 0 until n) floats[i] = pcm[i] / 32768.0f
            val chunk = if (n == floats.size) floats else floats.copyOf(n)
            if (feed(gen, kws, s, chunk)) return
        }
    }

    /** 送入一帧音频并解码；命中时触发一次回调并返回 true */
    private fun feed(gen: Int, kws: KeywordSpotter?, s: OnlineStream?, samples: FloatArray): Boolean {
        if (!running || gen != generation || fired.get()) return true
        if (probe != null) return false
        signal.accept(samples, android.os.SystemClock.elapsedRealtime())
        when (WakeProvider.feed(samples)) {
            WakeProvider.LISTENING -> return false
            WakeProvider.HIT -> {
                val callback = synchronized(stateLock) {
                    if (gen != generation || !running || !fired.compareAndSet(false,true)) return true
                    onHit
                }
                Log.i("WakeProvider", "local keyword hit")
                callback?.invoke()
                return true
            }
        }
        if (kws == null || s == null) return !WakeProvider.connecting()
        s.acceptWaveform(samples, SR)
        while (running && gen == generation && kws.isReady(s)) {
            kws.decode(s)
            val result = kws.getResult(s)
            if (result.keyword.isNotBlank()) {
                if (fired.compareAndSet(false, true)) {
                    synchronized(stateLock) {
                        if (gen != generation || !running) return true
                    }
                    Log.i(TAG, "开源唤醒命中：${result.keyword}")
                    val cb = onHit
                    cb?.invoke()
                }
                return true
            }
        }
        return false
    }

    fun stop() {
        val r: AudioRecord?
        val w: Thread?
        synchronized(stateLock) {
            if (!running && worker == null && rec == null) return
            WakeProvider.stop()
            running = false
            generation++
            r = rec
            w = worker
            rec = null
            stream = null
            worker = null
        }
        runCatching { r?.stop() }
        runCatching { w?.interrupt() }
        if (w != null && w !== Thread.currentThread()) {
            runCatching { w.join(800L) }
        }
        Log.i(TAG, "开源唤醒监听停止")
    }

    fun isRunning(): Boolean = running
    fun fallbackReady() = running && stream != null
    fun ready() = running && (stream != null || WakeProvider.ready())

    fun matches(ctx: Context, keyword: String, engine: String): Boolean {
        val w = keyword.trim().ifBlank { VoiceBridge.WAKE_WORD }
        return running && activeProfile == profile(ctx, w, engine == VoiceBridge.AEC_UNISOUND)
    }

    /** 释放模型，灭屏停服务时调用，避免常驻占内存 */
    fun release() {
        stop()
        synchronized(initLock) {
            val s = spotter
            spotter = null
            if (s != null) runCatching { s.release() }
        }
        Log.i(TAG, "sherpa-onnx 开源 KWS 模型已释放")
    }

    /** 立体声 16k：ch0=回采参考、ch1=麦克风，使用车机回采通道 */
    private fun openStereoRecord(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SR, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(6400)
        for (src in intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )) {
            val r = try {
                AudioRecord(src, SR, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 4)
            } catch (_: SecurityException) {
                return null
            } catch (_: Exception) {
                continue
            }
            if (r.state == AudioRecord.STATE_INITIALIZED) {
                Log.i(TAG, "开源唤醒录音源 source=$src stereo 16k")
                return r
            }
            runCatching { r.release() }
        }
        return null
    }

    private fun openMonoRecord(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SR / 2)
        for (src in intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )) {
            val r = try {
                AudioRecord(src, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 4)
            } catch (_: SecurityException) {
                return null
            } catch (_: Exception) {
                continue
            }
            if (r.state == AudioRecord.STATE_INITIALIZED) {
                Log.i(TAG, "开源唤醒录音源 source=$src mono 16k（回落）")
                return r
            }
            runCatching { r.release() }
        }
        return null
    }
}
