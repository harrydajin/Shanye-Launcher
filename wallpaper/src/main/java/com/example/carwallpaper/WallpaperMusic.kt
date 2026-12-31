package com.example.carwallpaper

import com.shanye.scene.SceneArchive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaFormat
import android.media.MediaPlayer
import android.media.MediaExtractor
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random

/**
 * 山野壁纸背景音乐。
 *
 * 支持两类来源：
 * 1. 场景壁纸：mpkg 内 scene.json 的 sound 对象（Wallpaper Engine 音频层），
 *    从包里按需解出 sounds/ 下的音频，用 MediaPlayer 播放，支持 loop / random / single。
 * 2. 视频壁纸：直接使用视频文件自带的音轨（由 [videoAudioGain] 控制静音/音量）。
 *
 * 所有播放都走系统音乐通道（USAGE_MEDIA / CONTENT_TYPE_MUSIC），导航播报等由车机
 * 自带的混音/闪避逻辑处理。外部音乐播放器抢焦点时收到 AUDIOFOCUS_LOSS，自动暂停；
 * 导航等短时闪避（AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK）只压低音量，不中断播放。
 */
object WallpaperMusic {
    private const val TAG = "CarWallpaperMusic"
    private const val DUCK_VOLUME = 0.28f
    private const val MAX_SCENE_LAYERS = 4
    private const val PREFS_NAME = "wallpaper_music"
    private const val KEY_MASTER_VOLUME = "master_volume"
    private const val KEY_MUSIC_ENABLED = "music_enabled"
    private const val FADE_INTERVAL_MS = 35L
    private const val MAX_CACHE_BYTES = 32L * 1024L * 1024L
    private const val VOICE_PAUSE_TIMEOUT_MS = 120_000L

    data class State(
        val active: Boolean = false,
        val hasMusic: Boolean = false,
        val playing: Boolean = false,
        val title: String = "",
        val enabled: Boolean = true
    )

    private enum class Kind { NONE, SCENE, VIDEO }

    private val lock = Any()
    private var appCtx: Context? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    private var kind = Kind.NONE
    private var active = false
    private var visible = false
    private var available = false
    private var userPaused = false
    private var pausedByExternal = false
    private var hasFocus = false
    private var focusRegistered = false
    private var ducked = false
    private var playingScene = false
    private var title = ""
    private var token = 0
    private var retryScheduled = false
    /** 用户在状态栏手动暂停后，本次运行期间跨壁纸/日夜切换保持暂停，直到再次点击恢复。 */
    private var sessionPaused = false
    private var masterGain = 1f
    /** 壁纸音乐总开关：关闭后所有场景壁纸音乐与视频音轨均不再播放，且状态栏无法单独恢复。 */
    private var musicEnabled = true
    /** 语音会话期间临时暂停（独立于总开关与用户手动暂停），会话结束后按需恢复。 */
    private var voicePaused = false
    private var voiceResumeWanted = false
    private var voicePauseGen = 0
    private var voiceTimeout: Runnable? = null

    // 仅工作线程访问的字段
    private class ActiveLayer(
        val id: Int,
        val layer: SoundLayer,
        /** 响度保护后的单层基准音量（已按总音量归一化）。 */
        val baseVolume: Float
    ) {
        var media: MediaPlayer? = null
        var currentIndex = -1
        var trackGen = 0
        var startedOnce = false
        var finished = false
        var waiting = false
        var currentGain = 0f
        var targetGain = 0f
    }
    private var layers: List<ActiveLayer> = emptyList()
    private var scenePrepared = false

    private val workerThread by lazy { HandlerThread("WallpaperMusic").apply { start() } }
    private val worker by lazy { Handler(workerThread.looper) }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        worker.post {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> onFocusLost(permanent = true)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onFocusLost(permanent = false)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> onFocusDuck()
                AudioManager.AUDIOFOCUS_GAIN -> onFocusGain()
            }
        }
    }

    // ---------------------------------------------------------------- 对外接口

    fun snapshot(): State = synchronized(lock) {
        State(
            active = active,
            hasMusic = active && available,
            playing = playingNowLocked(),
            title = title,
            enabled = musicEnabled
        )
    }

    /** 视频壁纸外部音量系数：0=静音，DUCK_VOLUME=导航闪避，1=正常。 */
    fun videoAudioGain(): Float = synchronized(lock) {
        if (kind != Kind.VIDEO || !active || !visible || !available || userPaused) return 0f
        if (!musicEnabled || voicePaused || pausedByExternal || !hasFocus) return 0f
        (if (ducked) DUCK_VOLUME else 1f) * masterGain.coerceIn(0f, 1f)
    }

    fun isMusicEnabled(ctx: Context): Boolean {
        ensureCtx(ctx)
        return synchronized(lock) { musicEnabled }
    }

    /**
     * 壁纸音乐总开关：关闭时立即停掉当前壁纸音乐并释放音频焦点，后续切换任何壁纸都不会自动播放；
     * 重新打开时主动恢复当前壁纸的音乐（清除状态栏手动暂停状态，按用户意图重新播放）。
     */
    fun setMusicEnabled(ctx: Context, enabled: Boolean): State {
        ensureCtx(ctx)
        val changed = synchronized(lock) {
            if (musicEnabled == enabled) false else {
                musicEnabled = enabled
                true
            }
        }
        appCtx?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putBoolean(KEY_MUSIC_ENABLED, enabled)?.apply()
        if (changed) {
            worker.post {
                if (!enabled) {
                    pauseSceneRuntime()
                    abandonFocus()
                    synchronized(lock) {
                        pausedByExternal = false
                        ducked = false
                        playingScene = false
                        voiceResumeWanted = false
                    }
                } else {
                    synchronized(lock) {
                        userPaused = false
                        sessionPaused = false
                        pausedByExternal = false
                        ducked = false
                        // 语音会话中重新打开总开关：先记下恢复意图，等会话结束再起播
                        if (voicePaused) voiceResumeWanted = true
                    }
                    ensurePlaying(restartFinished = false, forceTakeFocus = true)
                }
            }
        }
        return snapshot()
    }

    private fun finishVoiceResume(wantStart: Boolean, reason: String) {
        val should = synchronized(lock) {
            wantStart && musicEnabled && active && visible && available && !userPaused && !voicePaused
        }
        Log.i(TAG, "[$reason] 恢复壁纸音乐 want=$wantStart should=$should")
        if (should) ensurePlaying(restartFinished = false, fromRetry = true)
    }

    /**
     * 语音会话开始：临时暂停当前正在播放的壁纸音乐并释放焦点。
     * 只在确实正在播放时记录恢复意图，用户手动暂停/总开关关闭/外部音乐占用都不会被这里改写。
     */
    fun pauseForVoiceSession(ctx: Context): Boolean {
        ensureCtx(ctx)
        val gen: Int
        val timeout: Runnable
        synchronized(lock) {
            if (!active || !available || !visible || !musicEnabled || voicePaused) return false
            if (!playingNowLocked()) return false
            voicePaused = true
            voiceResumeWanted = true
            gen = ++voicePauseGen
            voiceTimeout?.let { worker.removeCallbacks(it) }
            timeout = Runnable {
                val want: Boolean
                synchronized(lock) {
                    if (!voicePaused || voicePauseGen != gen) return@Runnable
                    voicePaused = false
                    voicePauseGen++
                    voiceTimeout = null
                    want = voiceResumeWanted
                    voiceResumeWanted = false
                }
                finishVoiceResume(want, "语音暂停超时兜底")
            }
            voiceTimeout = timeout
        }
        worker.post {
            synchronized(lock) {
                if (!voicePaused || voicePauseGen != gen) return@post
                pausedByExternal = false
                ducked = false
            }
            pauseSceneRuntime()
            abandonFocus()
            Log.i(TAG, "语音会话开始，暂停壁纸音乐 gen=$gen")
            worker.postDelayed(timeout, VOICE_PAUSE_TIMEOUT_MS)
        }
        return true
    }

    /** 语音会话结束：仅当开始时壁纸确实在播放、且未被用户手动暂停/关闭总开关时恢复。 */
    fun resumeForVoiceSession(ctx: Context): Boolean {
        ensureCtx(ctx)
        val want: Boolean
        synchronized(lock) {
            if (!voicePaused) return false
            voicePaused = false
            voicePauseGen++
            voiceTimeout?.let { worker.removeCallbacks(it) }
            voiceTimeout = null
            want = voiceResumeWanted
            voiceResumeWanted = false
        }
        worker.post { finishVoiceResume(want, "语音会话结束") }
        return true
    }

    fun getMasterVolume(ctx: Context): Float {
        ensureCtx(ctx)
        return synchronized(lock) { masterGain.coerceIn(0f, 1f) }
    }

    fun setMasterVolume(ctx: Context, volume: Float) {
        ensureCtx(ctx)
        val v = volume.coerceIn(0f, 1f)
        val ctxNow = synchronized(lock) {
            masterGain = v
            appCtx
        }
        ctxNow?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putFloat(KEY_MASTER_VOLUME, v)?.apply()
        worker.post { applyDuckToPlayer() }
    }

    /** 场景壁纸切换：先登记状态，再异步解析音频层并播放。 */
    fun onSceneLoaded(ctx: Context, file: File, visible: Boolean, title: String) {
        ensureCtx(ctx)
        val tk: Int
        synchronized(lock) {
            token++
            tk = token
            kind = Kind.SCENE
            active = true
            this.visible = visible
            available = false
            userPaused = sessionPaused
            pausedByExternal = false
            ducked = false
            playingScene = false
            this.title = title
            retryScheduled = false
        }
        worker.post { prepareScene(file, tk) }
    }

    /** 视频壁纸切换：hasAudio 表示视频文件里有音轨。 */
    fun onVideoLoaded(ctx: Context, hasAudio: Boolean, visible: Boolean, title: String) {
        ensureCtx(ctx)
        val tk: Int
        synchronized(lock) {
            token++
            tk = token
            kind = Kind.VIDEO
            active = true
            this.visible = visible
            available = hasAudio
            userPaused = sessionPaused
            pausedByExternal = false
            ducked = false
            playingScene = false
            this.title = title
            retryScheduled = false
        }
        worker.post {
            if (tk != synchronized(lock) { token }) return@post
            stopSceneRuntime()
            abandonFocus()
            if (hasAudio && synchronized(lock) { active && visible && !userPaused }) {
                ensurePlaying(restartFinished = false)
            }
        }
    }

    /** 无音乐壁纸（内置雪山/静态）。仍算「山野壁纸运行中」，状态栏图标暗淡显示。 */
    fun onNoMusicLoaded(ctx: Context, visible: Boolean, title: String) {
        ensureCtx(ctx)
        synchronized(lock) {
            token++
            kind = Kind.NONE
            active = true
            this.visible = visible
            available = false
            userPaused = sessionPaused
            pausedByExternal = false
            ducked = false
            playingScene = false
            this.title = title
            retryScheduled = false
        }
        worker.post {
            stopSceneRuntime()
            abandonFocus()
        }
    }

    /** 壁纸服务销毁 / 壁纸被停用。 */
    fun detach() {
        synchronized(lock) {
            token++
            kind = Kind.NONE
            active = false
            available = false
            userPaused = sessionPaused
            pausedByExternal = false
            ducked = false
            playingScene = false
            title = ""
            retryScheduled = false
            voicePaused = false
            voiceResumeWanted = false
            voicePauseGen++
            voiceTimeout?.let { worker.removeCallbacks(it) }
            voiceTimeout = null
        }
        worker.post {
            stopSceneRuntime()
            abandonFocus()
        }
    }

    fun setVisible(ctx: Context?, v: Boolean) {
        if (ctx != null) ensureCtx(ctx)
        val changed = synchronized(lock) {
            if (visible == v) false else {
                visible = v
                true
            }
        }
        if (!changed) return
        worker.post {
            val activeNow = synchronized(lock) { active }
            if (!activeNow) return@post
            if (!v) {
                // 不可见时只暂停播放，保留音频焦点：
                // 这样离开桌面期间有外部音乐开始时仍能收到 LOSS 并标记暂停，
                // 回到桌面时也不会盲目抢走外部音乐播放器的焦点。
                pauseSceneRuntime()
                synchronized(lock) { playingScene = false }
            } else {
                // 保留失焦状态；若仍持有焦点则直接恢复，失焦则走外部音乐判断/重试
                ensurePlaying(restartFinished = false, fromRetry = true)
            }
        }
    }

    /** 状态栏点击：播放/暂停壁纸音乐。总开关关闭时保持停播，状态由设置或语音开关重新打开。 */
    fun toggle(ctx: Context): State {
        ensureCtx(ctx)
        var wantStart = false
        synchronized(lock) {
            if (!active || !available || !musicEnabled || voicePaused) {
                return State(
                    active = active,
                    hasMusic = active && available,
                    playing = playingNowLocked(),
                    title = title,
                    enabled = musicEnabled
                )
            }
            if (playingNowLocked()) {
                userPaused = true
                sessionPaused = true
                pausedByExternal = false
                ducked = false
            } else {
                userPaused = false
                sessionPaused = false
                pausedByExternal = false
                ducked = false
                wantStart = true
            }
        }
        worker.post {
            if (wantStart) {
                // 用户主动点击图标：即使外部音乐在播放也由用户意图优先
                ensurePlaying(restartFinished = true, forceTakeFocus = true)
            } else {
                pauseSceneRuntime()
                abandonFocus()
                synchronized(lock) {
                    pausedByExternal = false
                    ducked = false
                    playingScene = false
                }
            }
        }
        return snapshot()
    }

    // ---------------------------------------------------------------- 焦点与状态

    private fun ensureCtx(ctx: Context) {
        synchronized(lock) {
            if (appCtx == null) {
                appCtx = ctx.applicationContext
                audioManager = appCtx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val prefs = appCtx?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                masterGain = prefs?.getFloat(KEY_MASTER_VOLUME, 1f)?.coerceIn(0f, 1f) ?: 1f
                musicEnabled = prefs?.getBoolean(KEY_MUSIC_ENABLED, true) ?: true
            }
        }
    }

    private fun playingNowLocked(): Boolean {
        if (!active || !available || userPaused || !musicEnabled || voicePaused) return false
        return when (kind) {
            Kind.VIDEO -> visible && !pausedByExternal && hasFocus
            Kind.SCENE -> visible && playingScene
            Kind.NONE -> false
        }
    }

    private fun buildFocusRequest(): AudioFocusRequest {
        focusRequest?.let { return it }
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setWillPauseWhenDucked(false)
            // 音乐通道；导航混音交给车机系统，本应用只按焦点回调暂停/让出
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener(focusListener, mainHandler)
            .build()
        focusRequest = req
        return req
    }

    /** 仅在工作线程调用，请求永久焦点（车机音乐混音由系统处理）。 */
    private fun requestFocusOnWorker(): Boolean {
        val mgr = audioManager ?: return false
        val r = runCatching { mgr.requestAudioFocus(buildFocusRequest()) }.getOrDefault(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED
        )
        return r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        val mgr = audioManager
        val req = focusRequest
        if (mgr != null && req != null) {
            runCatching { mgr.abandonAudioFocusRequest(req) }
        }
        synchronized(lock) {
            hasFocus = false
            focusRegistered = false
            ducked = false
        }
    }

    private fun onFocusLost(permanent: Boolean) {
        synchronized(lock) {
            hasFocus = false
            if (permanent) focusRegistered = false
            pausedByExternal = true
            ducked = false
        }
        pauseSceneRuntime()
        applyDuckToPlayer()
        if (permanent || !ducked) {
            // 永久丢失时重新登记；短时丢失保留请求，等系统发 GAIN 后再恢复
            if (permanent) {
                scheduleRetry(1500)
            }
        }
        synchronized(lock) {
            if (kind == Kind.VIDEO) playingScene = false
        }
    }

    private fun onFocusDuck() {
        // 导航等短时语音：沿用车机混音逻辑，只压低音乐通道音量，不中断播放
        synchronized(lock) {
            if (!musicEnabled) return
            ducked = true
            hasFocus = true
        }
        applyDuckToPlayer()
    }

    private fun onFocusGain() {
        synchronized(lock) {
            hasFocus = true
            focusRegistered = true
            pausedByExternal = false
            ducked = false
        }
        if (synchronized(lock) { musicEnabled && active && visible && available && !userPaused }) {
            ensurePlaying(restartFinished = false)
        } else {
            applyDuckToPlayer()
        }
    }

    private val retryRunnable = Runnable {
        synchronized(lock) { retryScheduled = false }
        val should = synchronized(lock) {
            active && visible && available && !userPaused && pausedByExternal && !hasFocus
        }
        if (should) ensurePlaying(restartFinished = false, fromRetry = true)
    }

    private fun scheduleRetry(delayMs: Long = 1500) {
        synchronized(lock) {
            if (retryScheduled) return
            retryScheduled = true
        }
        worker.postDelayed(retryRunnable, delayMs)
    }

    /**
     * 确保当前壁纸音乐处于播放状态。
     *
     * [fromRetry] 为 true 时会在重新申请焦点前检查系统音乐是否仍在播放，
     * 避免壁纸循环抢走外部音乐播放器的焦点。
     */
    private fun ensurePlaying(
        restartFinished: Boolean,
        fromRetry: Boolean = false,
        forceTakeFocus: Boolean = false
    ) {
        val isScene: Boolean
        val prepared: Boolean
        var registered: Boolean
        val focused: Boolean
        synchronized(lock) {
            if (!active || !visible || !available || userPaused || !musicEnabled || voicePaused) {
                pauseSceneRuntime()
                return
            }
            isScene = kind == Kind.SCENE
            prepared = scenePrepared
            registered = focusRegistered
            focused = hasFocus
        }
        if (isScene && !prepared) return

        if (!focused) {
            if (registered) {
                // 短时失焦，保留请求等系统回 GAIN；无需重复抢焦点
                return
            }
            val mgr = audioManager
            if (!forceTakeFocus && mgr != null && (isScene || fromRetry)) {
                val externalActive = runCatching { mgr.isMusicActive }.getOrDefault(false)
                if (externalActive) {
                    synchronized(lock) { pausedByExternal = true }
                    scheduleRetry(1500)
                    return
                }
            }
            if (!requestFocusOnWorker()) {
                synchronized(lock) { pausedByExternal = true }
                scheduleRetry(1500)
                return
            }
            synchronized(lock) {
                hasFocus = true
                focusRegistered = true
                pausedByExternal = false
            }
        }

        if (isScene) {
            startOrResumeScene(restartFinished)
        }
        synchronized(lock) {
            pausedByExternal = false
        }
    }

    private var fadeScheduled = false

    private val fadeRunnable = object : Runnable {
        override fun run() {
            var any = false
            for (al in layers) {
                val mp = al.media
                if (mp == null) {
                    al.currentGain = 0f
                    continue
                }
                val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                if (!playing) {
                    if (al.currentGain != 0f) {
                        al.currentGain = 0f
                        runCatching { mp.setVolume(0f, 0f) }
                    }
                    continue
                }
                val target = al.targetGain
                val cur = al.currentGain
                val next = if (kotlin.math.abs(target - cur) < 0.002f) {
                    target
                } else {
                    cur + (target - cur) * 0.32f
                }
                al.currentGain = next
                runCatching { mp.setVolume(next, next) }
                if (kotlin.math.abs(target - next) >= 0.002f) any = true
            }
            if (any && layers.isNotEmpty()) {
                worker.postDelayed(this, FADE_INTERVAL_MS)
            } else {
                fadeScheduled = false
            }
        }
    }

    private fun ensureFadeLoop() {
        if (fadeScheduled) return
        fadeScheduled = true
        worker.postDelayed(fadeRunnable, FADE_INTERVAL_MS)
    }

    private fun applyDuckToPlayer() {
        val factor = synchronized(lock) { if (ducked) DUCK_VOLUME else 1f }
        val master = synchronized(lock) { masterGain.coerceIn(0f, 1f) }
        var anyMedia = false
        for (al in layers) {
            val mp = al.media ?: continue
            anyMedia = true
            al.targetGain = al.baseVolume * factor * master
            runCatching { mp.setVolume(al.currentGain, al.currentGain) }
        }
        if (anyMedia) ensureFadeLoop()
    }

    private fun selectSceneLayers(all: List<SoundLayer>): List<SoundLayer> {
        if (all.size <= MAX_SCENE_LAYERS) return all
        // 超出并发上限时优先保留循环环境底噪，其次 single，最后 random 点缀；同类保持原始顺序。
        fun priority(mode: String): Int = when (mode) {
            "loop" -> 0
            "single" -> 1
            else -> 2
        }
        return all.withIndex()
            .sortedWith(compareBy({ priority(it.value.mode) }, { it.index }))
            .take(MAX_SCENE_LAYERS)
            .sortedBy { it.index }
            .map { it.value }
    }

    // ---------------------------------------------------------------- 场景音频运行时

    private fun prepareScene(pkg: File, tk: Int) {
        stopSceneRuntime()
        synchronized(lock) {
            scenePrepared = false
            available = false
            playingScene = false
        }
        val ctx = synchronized(lock) { appCtx } ?: return
        val newLayers = runCatching { SceneAudioParser.prepare(ctx, pkg) }
            .onFailure { Log.w(TAG, "解析壁纸音频失败 ${pkg.name}", it) }
            .getOrNull()
            .orEmpty()
        val stillCurrent = synchronized(lock) { tk == token && kind == Kind.SCENE && active }
        if (!stillCurrent) return
        if (newLayers.isEmpty()) {
            synchronized(lock) { available = false }
            Log.i(TAG, "当前壁纸无音频层: ${pkg.name}")
            return
        }
        val selected = selectSceneLayers(newLayers)
        if (selected.size < newLayers.size) {
            Log.i(TAG, "音频层数超限: ${pkg.name} 共 ${newLayers.size} 层，仅播放前 ${selected.size} 层（上限 $MAX_SCENE_LAYERS）")
        }
        val totalVolume = selected.sumOf { it.volume.coerceIn(0f, 1f).toDouble() }.toFloat()
        val mixScale = if (totalVolume > 1f) 1f / totalVolume else 1f
        layers = selected.mapIndexed { i, l ->
            ActiveLayer(i, l, l.volume.coerceIn(0f, 1f) * mixScale)
        }
        synchronized(lock) {
            available = true
            scenePrepared = true
        }
        val desc = layers.joinToString("; ") {
            "files=${it.layer.files.size},mode=${it.layer.mode},vol=${it.layer.volume},gain=${"%.3f".format(it.baseVolume)},silent=${it.layer.startSilent}"
        }
        Log.i(TAG, "壁纸音频已装载: ${pkg.name}, layers=${layers.size}, mixScale=$mixScale [$desc]")
        ensurePlaying(restartFinished = true)
    }

    private fun startOrResumeScene(restartFinished: Boolean) {
        if (!scenePrepared || layers.isEmpty()) return
        for (al in layers) {
            if (al.finished) {
                if (restartFinished) {
                    al.finished = false
                    al.startedOnce = false
                    al.currentIndex = -1
                    startInitialLayer(al)
                }
                continue
            }
            val mp = al.media
            if (mp != null) {
                if (!runCatching { mp.isPlaying }.getOrDefault(false)) {
                    runCatching {
                        al.currentGain = 0f
                        mp.setVolume(0f, 0f)
                        mp.start()
                    }.onFailure {
                        Log.w(TAG, "壁纸音频恢复失败 layer=${al.id}", it)
                    }
                }
            } else if (!al.waiting) {
                if (!al.startedOnce) {
                    startInitialLayer(al)
                } else {
                    resumeLayerWithoutMedia(al)
                }
            }
        }
        applyDuckToPlayer()
        updateScenePlayingState()
    }

    private fun startInitialLayer(al: ActiveLayer) {
        al.startedOnce = true
        val l = al.layer
        val idx = if (l.mode == "random" && l.files.size > 1) Random.nextInt(l.files.size) else 0
        val delay = if (l.startSilent && l.mode != "loop") randomDelayMs(l) else 0L
        if (delay > 0L) scheduleLayerStart(al, idx, delay) else launchLayer(al, idx)
    }

    private fun resumeLayerWithoutMedia(al: ActiveLayer) {
        val l = al.layer
        when (l.mode) {
            "loop" -> launchLayer(al, nextIndex(l, al, random = false))
            "random" -> scheduleLayerStart(al, nextIndex(l, al, random = true), randomDelayMs(l))
            else -> {
                al.finished = true
                updateScenePlayingState()
            }
        }
    }

    private fun randomDelayMs(l: SoundLayer): Long {
        if (l.maxDelayMs >= l.minDelayMs && l.maxDelayMs > 0) {
            if (l.maxDelayMs == l.minDelayMs) return l.minDelayMs
            return Random.nextLong(l.minDelayMs, l.maxDelayMs + 1)
        }
        return 0L
    }

    private fun scheduleLayerStart(al: ActiveLayer, index: Int, delayMs: Long) {
        al.waiting = true
        val gen = ++al.trackGen
        val run = Runnable {
            if (gen != al.trackGen) return@Runnable
            if (layers.none { it === al }) return@Runnable
            al.waiting = false
            if (!isScenePlayable()) {
                updateScenePlayingState()
                return@Runnable
            }
            launchLayer(al, index)
        }
        if (delayMs <= 0L) worker.post(run) else worker.postDelayed(run, delayMs)
        updateScenePlayingState()
    }

    private fun isScenePlayable(): Boolean = synchronized(lock) {
        active && visible && available && !userPaused && musicEnabled && !voicePaused &&
            kind == Kind.SCENE && !pausedByExternal && hasFocus
    }

    private fun launchLayer(al: ActiveLayer, index: Int) {
        if (!isScenePlayable()) {
            updateScenePlayingState()
            return
        }
        releaseLayerMedia(al)
        val l = al.layer
        val idx = index.coerceIn(0, l.files.size - 1)
        al.currentIndex = idx
        al.waiting = false
        val gen = ++al.trackGen
        val mp = MediaPlayer()
        al.media = mp
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            mp.setAudioAttributes(attrs)
            val factor = synchronized(lock) { if (ducked) DUCK_VOLUME else 1f }
            val master = synchronized(lock) { masterGain.coerceIn(0f, 1f) }
            al.currentGain = 0f
            al.targetGain = al.baseVolume * factor * master
            mp.setVolume(0f, 0f)
            mp.setDataSource(l.files[idx].absolutePath)
            if (l.mode == "loop" && l.files.size == 1) {
                mp.isLooping = true
            }
            mp.setOnCompletionListener {
                worker.post { onLayerTrackCompleted(al, gen) }
            }
            mp.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "壁纸音频播放错误 what=$what extra=$extra layer=${al.id}")
                worker.post { onLayerTrackError(al, gen) }
                true
            }
            mp.prepare()
            mp.start()
            al.startedOnce = true
            ensureFadeLoop()
        } catch (t: Throwable) {
            Log.w(TAG, "壁纸音频启动失败 layer=${al.id} ${l.files.getOrNull(idx)?.name}", t)
            releaseLayerMedia(al)
            al.finished = true
        }
        updateScenePlayingState()
    }

    private fun onLayerTrackCompleted(al: ActiveLayer, gen: Int) {
        if (gen != al.trackGen) return
        if (layers.none { it === al }) return
        val l = al.layer
        releaseLayerMedia(al)
        al.startedOnce = true
        when (l.mode) {
            "single" -> {
                al.finished = true
                updateScenePlayingState()
            }
            "random" -> {
                val next = nextIndex(l, al, random = true)
                scheduleLayerStart(al, next, randomDelayMs(l))
            }
            else -> { // loop（多文件循环）
                if (!isScenePlayable()) {
                    updateScenePlayingState()
                    return
                }
                launchLayer(al, nextIndex(l, al, random = false))
            }
        }
    }

    private fun onLayerTrackError(al: ActiveLayer, gen: Int) {
        if (gen != al.trackGen) return
        if (layers.none { it === al }) return
        releaseLayerMedia(al)
        al.finished = true
        updateScenePlayingState()
    }

    private fun nextIndex(l: SoundLayer, al: ActiveLayer, random: Boolean): Int {
        if (l.files.size <= 1) return 0
        if (random) {
            var idx = Random.nextInt(l.files.size)
            if (idx == al.currentIndex) idx = (idx + 1) % l.files.size
            return idx
        }
        return (al.currentIndex + 1).coerceAtLeast(0) % l.files.size
    }

    private fun updateScenePlayingState() {
        var any = false
        for (al in layers) {
            if (al.finished) continue
            val mp = al.media
            if (mp != null) {
                if (runCatching { mp.isPlaying }.getOrDefault(false)) {
                    any = true
                    break
                }
            } else if (al.waiting) {
                any = true
                break
            }
        }
        synchronized(lock) { playingScene = any }
    }

    private fun pauseSceneRuntime() {
        for (al in layers) {
            // 只取消尚未启动的延迟任务；正在播放的 MediaPlayer 保留以便恢复时接着播
            if (al.waiting) {
                al.trackGen++
                al.waiting = false
            }
            val mp = al.media
            if (mp != null) {
                // 不依赖 isPlaying 判断：部分 ROM 在静音/失焦后 isPlaying 与底层轨道不同步，
                // 这里直接 pause，未处于可暂停状态时抛出的异常忽略，随后仍强制归零音量。
                runCatching { mp.pause() }
                runCatching { mp.setVolume(0f, 0f) }
                al.currentGain = 0f
                al.targetGain = 0f
            }
        }
        synchronized(lock) { playingScene = false }
    }

    private fun releaseLayerMedia(al: ActiveLayer) {
        val mp = al.media
        al.media = null
        al.currentGain = 0f
        al.targetGain = 0f
        if (mp != null) {
            runCatching { mp.setOnCompletionListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
    }

    private fun stopSceneRuntime() {
        worker.removeCallbacks(fadeRunnable)
        fadeScheduled = false
        for (al in layers) {
            al.trackGen++
            al.waiting = false
            releaseLayerMedia(al)
        }
        layers = emptyList()
        scenePrepared = false
        synchronized(lock) {
            available = if (kind == Kind.SCENE) false else available
            playingScene = false
        }
    }

    // ---------------------------------------------------------------- 音乐标记检测

    private val detectLock = Any()
    private val detectCache = HashMap<String, Boolean>()

    /**
     * 壁纸是否自带音频（用于管理页预览图上的音乐角标）。
     * 场景包只解析 mpkg 索引和 scene.json 的 sound 字段，不解出音频文件；
     * 视频壁纸读取视频音轨信息；结果按文件大小/修改时间缓存。
     */
    fun detectHasMusic(path: String): Boolean {
        val file = File(path)
        if (!file.isFile) return false
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        synchronized(detectLock) { detectCache[key]?.let { return it } }
        val has = runCatching {
            if (VideoWallpaper.isVideoPath(path)) videoHasAudioTrack(path)
            else SceneAudioParser.hasMusic(file)
        }.getOrDefault(false)
        synchronized(detectLock) {
            if (detectCache.size > 96) detectCache.clear()
            detectCache[key] = has
        }
        return has
    }

    private fun videoHasAudioTrack(path: String): Boolean {
        val ex = MediaExtractor()
        return try {
            VideoWallpaper.setSource(ex, path)
            for (i in 0 until ex.trackCount) {
                val mime = runCatching { ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) }.getOrNull()
                if (mime != null && mime.startsWith("audio/")) return true
            }
            false
        } finally {
            runCatching { ex.release() }
        }
    }

    // ---------------------------------------------------------------- mpkg 音频解析

    private data class SoundLayer(
        val files: List<File>,
        val mode: String,
        val volume: Float,
        val minDelayMs: Long,
        val maxDelayMs: Long,
        val startSilent: Boolean,
    )

    private data class MpkgEntry(val name: String, val offset: Long, val size: Long)

    private data class MpkgIndex(val base: Long, val entries: Map<String, MpkgEntry>)

    private object SceneAudioParser {
        private val AUDIO_EXT = setOf("mp3", "ogg", "wav", "m4a", "aac", "flac", "opus")

        private data class Candidate(
            val paths: List<String>,
            val mode: String,
            val volume: Float,
            val minDelayMs: Long,
            val maxDelayMs: Long,
            val startSilent: Boolean,
        )

        fun prepare(ctx: Context, pkg: File): List<SoundLayer> {
            val cacheRoot = File(ctx.filesDir, "wallpaper_music")
            val idx = readIndex(pkg)
            if (idx == null) {
                cleanupCache(cacheRoot, null)
                return emptyList()
            }
            val candidates = readCandidates(pkg, idx)
                ?.filter { it.volume > 0f && it.paths.isNotEmpty() }
                .orEmpty()
            if (candidates.isEmpty()) {
                // 切到无音频壁纸时也清掉上一张壁纸解出的音频，避免长期占空间
                cleanupCache(cacheRoot, null)
                return emptyList()
            }

            val dirKey = "${pkg.name.hashCode()}_${pkg.length()}_${pkg.lastModified()}"
            val outDir = File(cacheRoot, dirKey)
            cleanupCache(cacheRoot, dirKey)
            if (!outDir.exists()) outDir.mkdirs()

            // 一个场景可以同时有多个音频对象（如 宁静沙滩：随机海鸥 + 循环海浪 + 循环背景音乐）。
            // 全部解出并各自作为一个独立声部，由播放层同时混播。
            val result = ArrayList<SoundLayer>()
            val expected = HashSet<String>()
            var slot = 0
            for (c in candidates) {
                val files = ArrayList<File>()
                for (path in c.paths) {
                    val entry = idx.entries[path] ?: continue
                    val baseName = File(entry.name).name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val out = File(outDir, "${slot}_${baseName}")
                    slot++
                    expected.add(out.name)
                    if (!out.isFile || out.length() != entry.size) {
                        val ok = extractEntry(pkg, idx, entry, out)
                        if (!ok) {
                            Log.w(TAG, "音频解出失败: ${entry.name}")
                            continue
                        }
                    }
                    files.add(out)
                }
                if (files.isNotEmpty()) {
                    result.add(
                        SoundLayer(
                            files = files,
                            mode = c.mode,
                            volume = c.volume,
                            minDelayMs = c.minDelayMs,
                            maxDelayMs = c.maxDelayMs,
                            startSilent = c.startSilent
                        )
                    )
                }
            }
            runCatching {
                outDir.listFiles()?.forEach { f ->
                    if (f.isFile && f.name !in expected) f.delete()
                }
            }
            cleanupCache(cacheRoot, dirKey)
            return result
        }

        private fun dirSize(dir: File): Long =
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

        private fun cleanupCache(cacheRoot: File, keepDirKey: String?) {
            runCatching {
                if (!cacheRoot.exists()) return
                val children = cacheRoot.listFiles()?.toList() ?: return
                // 只保留当前壁纸目录
                for (f in children) {
                    if (f.name != keepDirKey) runCatching { f.deleteRecursively() }
                }
                // 总缓存上限，超出时按修改时间清理最旧目录（不清理当前正在使用的目录）
                var remaining = cacheRoot.listFiles()?.toList().orEmpty()
                var total = remaining.sumOf { if (it.isFile) it.length() else dirSize(it) }
                if (total > MAX_CACHE_BYTES) {
                    remaining.sortedBy { it.lastModified() }.forEach { f ->
                        if (total <= MAX_CACHE_BYTES) return@forEach
                        if (f.name == keepDirKey) return@forEach
                        val size = if (f.isFile) f.length() else dirSize(f)
                        if (runCatching { f.deleteRecursively() }.getOrDefault(false) || f.isFile) {
                            total -= size
                        }
                    }
                }
            }
        }

        fun hasMusic(pkg: File): Boolean {
            val idx = readIndex(pkg) ?: return false
            return readCandidates(pkg, idx)?.isNotEmpty() == true
        }

        private fun readCandidates(pkg: File, idx: MpkgIndex): List<Candidate>? {
            val projectText = idx.entries["project.json"]?.let { readEntryText(pkg, idx, it, 2_000_000) }
            val sceneName = projectText?.let { t ->
                runCatching { JSONObject(t).optString("file", "scene.json") }.getOrDefault("scene.json")
            }?.let { normalizePath(it) } ?: "scene.json"
            val sceneEntry = idx.entries[sceneName]
                ?: idx.entries["scene.json"]
                ?: return null
            val sceneText = readEntryText(pkg, idx, sceneEntry, 80_000_000) ?: return null
            val candidates = ArrayList<Candidate>()
            val objects = runCatching { JSONObject(sceneText).optJSONArray("objects") }.getOrNull()
            if (objects != null) {
                for (i in 0 until objects.length()) {
                    val o = objects.optJSONObject(i) ?: continue
                    val rawSound = o.opt("sound") ?: continue
                    val soundPaths = ArrayList<String>()
                    if (rawSound is JSONArray) {
                        for (j in 0 until rawSound.length()) {
                            val p = rawSound.optString(j, "")
                            if (p.isNotBlank()) soundPaths.add(p)
                        }
                    } else if (rawSound is String && rawSound.isNotBlank()) {
                        soundPaths.add(rawSound)
                    }
                    if (soundPaths.isEmpty()) continue
                    val valid = soundPaths.map { normalizePath(it) }
                        .filter { isAudioPath(it) && idx.entries.containsKey(it) }
                        .distinct()
                    if (valid.isEmpty()) continue
                    val mode = o.optString("playbackmode", "single").lowercase().let {
                        when (it) {
                            "loop", "random", "single" -> it
                            else -> "single"
                        }
                    }
                    val vol = o.optDouble("volume", 1.0)
                        .let { if (it.isNaN()) 1.0 else it }
                        .toFloat().coerceIn(0f, 1f)
                    val minSec = o.optDouble("mintime", 0.0).let { if (it.isNaN()) 0.0 else it }
                        .coerceIn(0.0, 86400.0)
                    val maxSec = o.optDouble("maxtime", 0.0).let { if (it.isNaN()) 0.0 else it }
                        .coerceIn(0.0, 86400.0)
                    val minMs = (minSec * 1000).toLong()
                    val maxMs = (maxSec * 1000).toLong().coerceAtLeast(minMs)
                    candidates.add(
                        Candidate(
                            paths = valid,
                            mode = mode,
                            volume = vol,
                            minDelayMs = minMs,
                            maxDelayMs = maxMs,
                            startSilent = o.optBoolean("startsilent", false),
                        )
                    )
                }
            }
            return candidates
        }

        private fun normalizePath(p: String): String =
            p.replace('\\', '/').trim().trimStart('/').removePrefix("./").lowercase()

        private fun isAudioPath(p: String): Boolean {
            val ext = p.substringAfterLast('.', "").lowercase()
            return ext in AUDIO_EXT
        }

        private fun readIndex(pkg: File): MpkgIndex? = runCatching {
            SceneArchive(pkg).use { archive ->
                MpkgIndex(0L, archive.entries.map { (name, entry) ->
                    normalizePath(name) to MpkgEntry(name,entry.offset,entry.length.toLong())
                }.toMap())
            }
        }.getOrNull()

        private fun readEntryText(pkg: File, idx: MpkgIndex, entry: MpkgEntry, maxBytes: Long): String? {
            if (entry.size <= 0 || entry.size > maxBytes) return null
            return runCatching {
                RandomAccessFile(pkg, "r").use { raf ->
                    raf.seek(idx.base + entry.offset)
                    val bytes = ByteArray(entry.size.toInt())
                    raf.readFully(bytes)
                    String(bytes, Charsets.UTF_8)
                }
            }.getOrNull()
        }

        private fun extractEntry(pkg: File, idx: MpkgIndex, entry: MpkgEntry, out: File): Boolean {
            if (entry.size < 0 || entry.size > 512L * 1024 * 1024) return false
            val tmp = File(out.parentFile, out.name + ".tmp")
            return runCatching {
                RandomAccessFile(pkg, "r").use { src ->
                    src.seek(idx.base + entry.offset)
                    tmp.outputStream().use { dst ->
                        val buf = ByteArray(64 * 1024)
                        var left = entry.size
                        while (left > 0) {
                            val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n <= 0) break
                            dst.write(buf, 0, n)
                            left -= n
                        }
                    }
                }
                if (tmp.length() != entry.size) {
                    tmp.delete()
                    return false
                }
                if (out.exists()) out.delete()
                tmp.renameTo(out)
            }.getOrDefault(false)
        }
    }
}