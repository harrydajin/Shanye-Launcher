package com.shanoye.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * 说一句话。
 *
 * 这台车机出厂没有任何 TTS 引擎（`tts_default_synth` 是 null，系统里也没有
 * 合成包），所以用不了 TextToSpeech。这里退一步：把助手所有固定回复
 * 预录成短音频放进 assets/tts，按 key 取名，播的时候按名称找文件。
 *
 * 好处是零依赖、零下载、几十 KB 一个、立刻出声；代价是只能播这些话，
 * 动态内容（比如"好的，去晋城"里的地名）念不出来 —— 那种情况改播
 * 通用句（"好的，开始导航"）。
 *
 * 唤醒应答这类要求"立刻出声"的片段会提前 [preload] 好：MediaPlayer 在后台
 * 完成 prepare 后停在 prepared 状态，不占音频焦点也不出声；命中时直接 start()，
 * 不再把几百毫秒的 prepare 延迟算进唤醒响应里。
 *
 * 所有 MediaPlayer 操作都放在独立的音频线程（[audioThread]）串行执行：
 * 唤醒回调线程只负责把起播请求投递过去，不再经过主线程 Looper —— 桌面/语音的
 * 主线程即使正忙（广播、界面刷新、其它服务回调），应答声也不会被拖着晚出来。
 *
 * 播放期间不停唤醒词监听：KWS 的词表只有「你好小野」，自己的音色不会命中；
 * 反过来如果在这里 stopWake，播完还得负责把它拉回来，一旦某条路径漏了，
 * 麦克风就静默死掉，代价比这点回声风险大得多。
 */
object Speaker {

    private const val TAG = "Speaker"

    /** 专用音频线程：MediaPlayer 创建/准备/起播/释放都在这条线程上串行完成 */
    private val audioThread = HandlerThread(
        "voice-audio",
        Process.THREAD_PRIORITY_URGENT_AUDIO
    ).apply { start() }

    private val audio = Handler(audioThread.looper)

    @Volatile
    private var player: MediaPlayer? = null
    private var navTrack: AudioTrack? = null
    private var navTimeout: Runnable? = null
    private var ackGeneration = -1L
    private var afterAck: Runnable? = null

    /** 动态合成 MP3 的临时缓存文件；只在音频线程读写 */
    private var audioFile: File? = null

    @Volatile
    private var am: AudioManager? = null

    @Volatile
    private var focus: AudioFocusRequest? = null

    /** 当前播报代次：stop/新播报都会推进，旧 MediaPlayer 的异步回调不再触发 onDone */
    private val generation = AtomicLong(0L)

    /** 最近一次播报真正起播的单调时间，用于精确计算唤醒应答还要 mute 多久 */
    @Volatile
    private var lastStartedAt = 0L

    /** 预加载槽位：一次只预加载一个 key（当前是唤醒应答），播完后自动重新预热 */
    private class PreloadSlot(val key: String, val player: MediaPlayer) {
        @Volatile var ready = false
        @Volatile var released = false
    }

    /** 以下字段只在音频线程读写 */
    @Volatile
    private var preloaded: PreloadSlot? = null
    private var preloadCtx: Context? = null
    private var preloadKey: String? = null

    /** 唤醒提示音是否已 prepare 完成，可随时无等待 start() */
    fun isPreloadReady(key: String): Boolean {
        val slot = preloaded ?: return false
        return !slot.released && slot.key == key && slot.ready
    }

    fun lastStartedElapsedRealtime(): Long = lastStartedAt

    /** assets 里有没有这句 */
    fun has(ctx: Context, key: String): Boolean = runCatching {
        ctx.assets.open("tts/$key.wav").close()
        true
    }.getOrDefault(false)

    /**
     * 读取 WAV 片段实际时长，唤醒后按真实时长决定识别端要跳过多少开头音频，
     * 避免换素材后时长对不上：短了会录进自己的应答声，长了会吞掉用户开口第一个字。
     */
    fun durationMs(ctx: Context, key: String): Long {
        return try {
            val bytes = ctx.assets.open("tts/$key.wav").use { it.readBytes() }
            if (bytes.size < 44) return 0L
            if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE"
            ) return 0L
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var i = 12
            var byteRate = 0L
            var dataSize = 0L
            while (i + 8 <= bytes.size) {
                val id = String(bytes, i, 4, Charsets.US_ASCII)
                val sz = buf.getInt(i + 4)
                if (id == "fmt " && i + 20 <= bytes.size) {
                    byteRate = buf.getInt(i + 16).toLong() and 0xFFFFFFFFL
                } else if (id == "data") {
                    dataSize = sz.toLong() and 0xFFFFFFFFL
                    break
                }
                if (sz < 0) break
                i += 8 + sz + (sz and 1)
            }
            if (byteRate > 0L && dataSize > 0L) dataSize * 1000L / byteRate else 0L
        } catch (t: Throwable) {
            Log.w(TAG, "读取音频时长失败 key=$key", t)
            0L
        }
    }

    /**
     * 提前把一个片段准备到 prepared 状态。
     * 只是准备好解码器和音频数据，不申请音频焦点、不出声；之后 [speak] 同 key
     * 可以直接 start()。播完/被 stop 后会自动重新预热同一个 key。
     */
    fun preload(ctx: Context, key: String, onReady: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        audio.post { preloadOnAudio(app, key, onReady) }
    }

    private fun preloadOnAudio(app: Context, key: String, onReady: (() -> Unit)? = null) {
        preloadCtx = app
        preloadKey = key
        val cur = preloaded
        if (cur != null && !cur.released && cur.key == key) {
            if (cur.ready) onReady?.invoke()
            return
        }
        releasePreloadedLocked()
        val mp = MediaPlayer()
        val slot = PreloadSlot(key, mp)
        try {
            mp.setAudioAttributes(attrs())
            val afd = asset(app, key)
            if (afd == null) {
                Log.w(TAG, "预加载缺少音频: $key")
                runCatching { mp.release() }
                return
            }
            afd.use { mp.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            mp.setOnPreparedListener { p ->
                if (preloaded !== slot || slot.released) {
                    runCatching { p.release() }
                    return@setOnPreparedListener
                }
                slot.ready = true
                Log.i(TAG, "预加载就绪: $key")
                onReady?.invoke()
            }
            mp.setOnErrorListener { p, what, extra ->
                Log.w(TAG, "预加载出错 what=$what extra=$extra key=$key")
                if (preloaded === slot) {
                    slot.released = true
                    preloaded = null
                }
                runCatching { p.release() }
                true
            }
            preloaded = slot
            mp.prepareAsync()
            Log.i(TAG, "预加载开始: $key")
        } catch (t: Throwable) {
            Log.w(TAG, "预加载失败 key=$key", t)
            slot.released = true
            if (preloaded === slot) preloaded = null
            runCatching { mp.release() }
        }
    }

    private fun releasePreloadedLocked() {
        val slot = preloaded ?: return
        preloaded = null
        slot.released = true
        runCatching { slot.player.release() }
    }

    /** 取走指定 key 的预加载实例；没有或已失效返回 null */
    private fun takePreloaded(key: String?): PreloadSlot? {
        if (key == null) return null
        val slot = preloaded ?: return null
        if (slot.released || slot.key != key) return null
        preloaded = null
        return slot
    }

    private fun rearmIfIdle() {
        val ctx = preloadCtx ?: return
        val key = preloadKey ?: return
        val cur = preloaded
        if (cur != null && !cur.released && cur.key == key) return
        if (player == null && navTrack == null) preloadOnAudio(ctx, key)
    }

    /**
     * 播一句。
     *
     * 导航短句用静态 PCM，命中预加载槽位时直接 start()；其余片段走 prepareAsync()，不阻塞调用线程。
     * 真正的播放动作全部投递到音频线程执行；起播和完成时间都打点，方便排查唤醒应答延迟。
     *
     * @param fallbackKey 主片段不存在时改播这句。桌面按地名选的片段（nav_xxx）可能
     *                    对不上这版语音包的资源，这时候退回通用句，别整句不出声。
     * @param onDone 播完（或播不了）时回调，**一定会被调一次** —— 唤醒和连续对话
     *               都靠它决定什么时候开麦，漏调就等于麦克风永远不开。
     */
    fun speak(
        ctx: Context,
        key: String,
        fallbackKey: String? = null,
        onStart: (() -> Unit)? = null,
        onDone: (() -> Unit)? = null
    ) {
        // 记下调用方发起时刻，用来量从"要播"到"真正 start()"的完整耗时
        val t0 = SystemClock.elapsedRealtime()
        val app = ctx.applicationContext
        audio.post {
            val play = Runnable { speakOnAudio(app, key, fallbackKey, onStart, onDone, t0) }
            // 地点秒回时让“好的”自然读完。选点、取消或其他指令立即抢占并清空排队结果。
            if ((key == "pick_found" || key == "pick_empty") && ackGeneration == generation.get()) {
                afterAck = play
            } else play.run()
        }
    }

    /**
     * 播放 relay 合成好的动态回复 MP3。与预录片段共用音频线程、音频焦点和
     * 压低/恢复逻辑；解码或播放失败时回退 [fallbackKey] 对应的预录提示音。
     * 不占用唤醒应答的预加载槽位。
     */
    fun speakAudio(
        ctx: Context,
        audioBytes: ByteArray,
        fallbackKey: String? = null,
        onStart: (() -> Unit)? = null,
        onDone: (() -> Unit)? = null
    ) {
        val t0 = SystemClock.elapsedRealtime()
        val app = ctx.applicationContext
        audio.post { speakAudioOnAudio(app, audioBytes, fallbackKey, onStart, onDone, t0) }
    }

    private fun speakAudioOnAudio(
        ctx: Context,
        audioBytes: ByteArray,
        fallbackKey: String?,
        onStart: (() -> Unit)?,
        onDone: (() -> Unit)?,
        t0: Long
    ) {
        val gen = generation.incrementAndGet()
        releaseCurrentPlayer()
        // 额外压低只作用在其它播放器的音乐 session 上（不含语音播报），整轮会话保持；
        // 这里不能清掉，否则每句播报前音乐都会回升一下再被压下去。
        if (audioBytes.isEmpty()) {
            fallbackAudio(ctx, fallbackKey, onStart, onDone, t0, "empty")
            return
        }
        val file = try {
            File.createTempFile("tts_reply_", ".mp3", ctx.cacheDir).also { f ->
                FileOutputStream(f).use { it.write(audioBytes) }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "动态音频写入失败", t)
            fallbackAudio(ctx, fallbackKey, onStart, onDone, t0, "write")
            return
        }
        // 音频焦点由桌面整轮会话统一管理：唤醒时等媒体额外压低落轨后再一起申请系统 duck，
        // 语音端这里不再自行申请焦点，避免抢先触发系统先把音乐压一档。
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(attrs())
            mp.setDataSource(file.absolutePath)
            audioFile = file
            mp.setOnPreparedListener { p ->
                if (generation.get() != gen) return@setOnPreparedListener
                lastStartedAt = SystemClock.elapsedRealtime()
                val wait = lastStartedAt - t0
                Log.i(TAG, "动态播报起播 bytes=${audioBytes.size} 等待=${wait}ms")
                val ok = runCatching { p.start() }.isSuccess
                if (!ok) {
                    Log.w(TAG, "动态播报起播失败")
                    cleanupAudioPlayer(p)
                    fallbackAudio(ctx, fallbackKey, onStart, onDone, t0, "start")
                } else {
                    notifyStarted(onStart, "tts", wait)
                }
            }
            mp.setOnCompletionListener { p -> done(p, onDone, gen, "tts") }
            mp.setOnErrorListener { p, what, extra ->
                Log.w(TAG, "动态播报出错 what=$what extra=$extra")
                if (generation.get() != gen) {
                    runCatching { p.release() }
                    return@setOnErrorListener true
                }
                cleanupAudioPlayer(p)
                fallbackAudio(ctx, fallbackKey, onStart, onDone, t0, "player")
                true
            }
            player = mp
            Log.i(TAG, "动态播报准备 bytes=${audioBytes.size} +${SystemClock.elapsedRealtime() - t0}ms")
            mp.prepareAsync()
        } catch (t: Throwable) {
            Log.w(TAG, "动态播报失败", t)
            runCatching { mp.release() }
            if (player === mp) player = null
            audioFile?.let { runCatching { it.delete() } }
            audioFile = null
            releaseFocus()
            if (generation.get() == gen) {
                fallbackAudio(ctx, fallbackKey, onStart, onDone, t0, "exception")
            }
        }
    }

    private fun cleanupAudioPlayer(p: MediaPlayer) {
        if (player === p) player = null
        runCatching { p.release() }
        audioFile?.let { runCatching { it.delete() } }
        audioFile = null
        releaseFocus()
        lastStartedAt = 0L
    }

    private fun fallbackAudio(
        ctx: Context,
        fallbackKey: String?,
        onStart: (() -> Unit)?,
        onDone: (() -> Unit)?,
        t0: Long,
        reason: String
    ) {
        val key = fallbackKey?.takeIf { it.isNotBlank() } ?: "ok"
        Log.w(TAG, "动态播报失败($reason)，回退预录提示音: $key")
        speakOnAudio(ctx, key, null, onStart, onDone, t0)
    }

    private fun speakOnAudio(
        ctx: Context,
        key: String,
        fallbackKey: String?,
        onStart: (() -> Unit)?,
        onDone: (() -> Unit)?,
        t0: Long
    ) {
        val gen = generation.incrementAndGet()
        releaseCurrentPlayer()
        if (key.startsWith("pick_") && playNavClip(ctx, key, gen, t0, onStart, onDone)) return
        if (key == "pick_ack") {
            // 可选的搜索应答不占用普通解码器，也不能拖延实际结果。
            onDone?.invoke()
            return
        }
        // 预录提示音同样保持整轮会话的媒体额外压低，不清除
        var used = key
        var slot = takePreloaded(key)
        if (slot == null && fallbackKey != null) {
            slot = takePreloaded(fallbackKey)
            if (slot != null) {
                used = fallbackKey
                Log.i(TAG, "没有 $key，改播 $fallbackKey")
            }
        }
        if (slot != null) {
            startSlot(ctx, slot, used, t0, gen, onStart, onDone)
            return
        }
        Log.w(TAG, "未命中预加载槽位: $key（当前预加载=${preloaded?.key} ready=${preloaded?.ready}）")

        var afd = asset(ctx, key)
        if (afd == null && fallbackKey != null) {
            afd = asset(ctx, fallbackKey)
            if (afd != null) {
                used = fallbackKey
                Log.i(TAG, "没有 $key，改播 $fallbackKey")
            }
        }
        if (afd == null) {
            Log.w(TAG, "没有这句音频: $key")
            onDone?.invoke()
            return
        }
        // 系统 duck 由桌面整轮会话统一申请，语音播报不再单独抢焦点
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(attrs())
            afd.use { mp.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            mp.setOnPreparedListener { p ->
                if (generation.get() != gen) return@setOnPreparedListener
                lastStartedAt = SystemClock.elapsedRealtime()
                Log.i(TAG, "播报起播: $used 等待=${lastStartedAt - t0}ms")
                val ok = runCatching { p.start() }.isSuccess
                if (!ok) {
                    Log.w(TAG, "起播失败 key=$used")
                    done(p, onDone, gen, used)
                } else {
                    notifyStarted(onStart, used, lastStartedAt - t0)
                }
            }
            mp.setOnCompletionListener { p -> done(p, onDone, gen, used) }
            mp.setOnErrorListener { p, what, extra ->
                Log.w(TAG, "播放出错 what=$what extra=$extra key=$used")
                done(p, onDone, gen, used)
                true
            }
            player = mp
            Log.i(TAG, "播报准备: $used +${SystemClock.elapsedRealtime() - t0}ms")
            mp.prepareAsync()
        } catch (t: Throwable) {
            Log.w(TAG, "播放失败 key=$used", t)
            runCatching { mp.release() }
            if (generation.get() == gen) {
                if (player === mp) player = null
                releaseFocus()
                onDone?.invoke()
            }
        }
    }

    private fun startSlot(
        ctx: Context,
        slot: PreloadSlot,
        used: String,
        t0: Long,
        gen: Long,
        onStart: (() -> Unit)?,
        onDone: (() -> Unit)?
    ) {
        val mp = slot.player
        // 不再调用 requestFocus：系统 duck 由桌面整轮会话统一申请，和媒体额外压低同一时刻生效
        player = mp
        val startNow = {
            lastStartedAt = SystemClock.elapsedRealtime()
            val wait = lastStartedAt - t0
            Log.i(TAG, "播报起播(预加载): $used 等待=${wait}ms ready=${slot.ready}")
            val ok = runCatching { mp.start() }.isSuccess
            if (!ok) {
                Log.w(TAG, "起播失败 key=$used")
                done(mp, onDone, gen, used)
            } else {
                notifyStarted(onStart, used, wait)
            }
        }
        mp.setOnCompletionListener { p -> done(p, onDone, gen, used) }
        mp.setOnErrorListener { p, what, extra ->
            Log.w(TAG, "播放出错 what=$what extra=$extra key=$used")
            done(p, onDone, gen, used)
            true
        }
        if (slot.ready) {
            startNow()
        } else {
            // 预加载还没 prepare 完（极少数刚启动就被唤醒）：就绪后立刻起播
            mp.setOnPreparedListener { p ->
                if (generation.get() != gen) {
                    runCatching { p.release() }
                    return@setOnPreparedListener
                }
                startNow()
            }
        }
    }

    private fun notifyStarted(onStart: (() -> Unit)?, used: String, waitMs: Long) {
        if (onStart == null) return
        runCatching { onStart() }.onFailure { Log.w(TAG, "起播回调异常 key=$used", it) }
    }

    private fun requestFocus(ctx: Context) {
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am = audio
        // 连续播报时旧焦点先归还，避免焦点栈里残留多条请求互相打架
        releaseFocus()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs())
            .setOnAudioFocusChangeListener { change ->
                Log.i(TAG, "音频焦点变化: $change")
            }
            .build()
        val result = runCatching { audio.requestAudioFocus(req) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        Log.i(TAG, "申请音频焦点结果=$result")
        focus = req
    }

    /** assets 里取一个音频描述符，取不到返回 null */
    private fun asset(ctx: Context, key: String): android.content.res.AssetFileDescriptor? =
        runCatching { ctx.assets.openFd("tts/$key.wav") }.getOrNull()

    /** 掐断当前这句（新的一句进来时先调）；预加载槽位保持不动，留给下一句 */
    fun stop() {
        // 先推进代次，旧播放器的异步回调随即失效
        generation.incrementAndGet()
        audio.post {
            releaseCurrentPlayer()
            rearmIfIdle()
        }
    }

    /** 固定短句可以直接送给混音器，跳过车机逐句准备解码器的延迟。仅在音频线程调用。 */
    private fun playNavClip(
        ctx: Context, key: String, gen: Long, t0: Long,
        onStart: (() -> Unit)?, onDone: (() -> Unit)?
    ): Boolean {
        try {
            val assetKey = if (key == "pick_ack") "ok" else key
            val bytes = ctx.assets.open("tts/$assetKey.wav").use {
                if (it.available() > NavPcm.MAX_BYTES) return false
                it.readBytes()
            }
            val clip = NavPcm.parse(bytes) ?: return false
            if (key == "pick_ack" && clip.durationMs > 900) return false
            val mask = if (clip.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs())
                .setAudioFormat(AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(mask)
                    .setSampleRate(clip.rate).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(clip.size)
                .build()
            navTrack = track
            check(track.write(bytes, NavPcm.HEADER, clip.size) == clip.size)
            val finish = Runnable {
                if (gen != generation.get() || navTrack !== track) return@Runnable
                val next = afterAck
                releaseCurrentPlayer()
                Log.i(TAG, "播报完成: $key")
                if (next != null && generation.get() == gen) next.run() else onDone?.invoke()
            }
            track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(t: AudioTrack) = finish.run()
                override fun onPeriodicNotification(t: AudioTrack) = Unit
            }, audio)
            check(track.setNotificationMarkerPosition(clip.frames) == AudioTrack.SUCCESS)
            track.play()
            lastStartedAt = SystemClock.elapsedRealtime()
            val wait = lastStartedAt - t0
            Log.i(TAG, "播报起播: $key 等待=$wait ms PCM")
            // 少数固件在静态缓冲区末尾不发标记，保留一次超时收尾，避免卡住下一轮对话。
            if (key == "pick_ack") ackGeneration = gen
            navTimeout = finish
            audio.postDelayed(finish, clip.durationMs + 160L)
            notifyStarted(onStart, key, wait)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "导航短句改用常规播放器: $key", e)
            releaseCurrentPlayer()
            return false
        }
    }

    private fun releaseCurrentPlayer() {
        navTimeout?.let { audio.removeCallbacks(it) }
        navTimeout = null
        ackGeneration = -1L
        afterAck = null
        val track = navTrack
        navTrack = null
        if (track != null) {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
        lastStartedAt = 0L
        val p = player
        player = null
        if (p != null) {
            runCatching { p.stop() }
            runCatching { p.release() }
        }
        audioFile?.let { runCatching { it.delete() } }
        audioFile = null
        releaseFocus()
    }

    private fun done(p: MediaPlayer, onDone: (() -> Unit)?, gen: Long, used: String) {
        if (generation.get() != gen) {
            // 已经被 stop() 或新一句替换：只释放旧实例，不再触发旧的 onDone
            runCatching { p.release() }
            return
        }
        if (player === p) player = null
        runCatching { p.release() }
        audioFile?.let { runCatching { it.delete() } }
        audioFile = null
        releaseFocus()
        lastStartedAt = 0L
        Log.i(TAG, "播报完成")
        if (used == preloadKey) rearmIfIdle()
        onDone?.invoke()
    }

    private fun releaseFocus() {
        val f = focus ?: return
        am?.let { runCatching { it.abandonAudioFocusRequest(f) } }
        focus = null
    }

    private fun attrs(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
}