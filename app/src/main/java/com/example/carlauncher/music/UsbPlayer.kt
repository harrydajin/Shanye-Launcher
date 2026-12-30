package com.example.carlauncher.music

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 一首 U 盘里的歌 */
data class UsbTrack(
    val path: String,
    val title: String,
    val artist: String,
    val durationMs: Long
) {
    val file: File get() = File(path)

    /** 扩展名大写，给界面当"格式"标签用（MP3 / FLAC / MP4…）；认不出就是空串 */
    val format: String
        get() = path.substringAfterLast('.', "").lowercase().let {
            if (it.length in 2..5) it.uppercase() else ""
        }
}

/** 播放顺序 */
object UsbOrder {
    const val SEQUENTIAL = 0   // 顺序播放，放完最后一张停
    const val SINGLE = 1       // 单曲循环
    const val SHUFFLE = 2      // 随机

    fun name(o: Int) = when (o) {
        SINGLE -> "单曲循环"
        SHUFFLE -> "随机播放"
        else -> "顺序播放"
    }
}

/** U 盘播放器对外暴露的状态，音乐页和首页卡都读它 */
data class UsbPlayState(
    /** 是否由 U 盘接管播放。true 时 MediaRepo 不再看系统会话 */
    val active: Boolean = false,
    val playing: Boolean = false,
    val index: Int = -1,
    val track: UsbTrack? = null,
    val playlist: List<UsbTrack> = emptyList(),
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val order: Int = UsbOrder.SEQUENTIAL,
    val art: Bitmap? = null,
    val preparing: Boolean = false,
    /** 一次性提示（拔盘、格式不支持、文件读不到）。界面弹完调 [UsbPlayer.clearError] */
    val error: String? = null
)

/**
 * U 盘本地播放。
 *
 * 桌面上其它音源都是"遥控别人"（读 MediaSession 发 transport），U 盘没有那个
 * 进程，只能自己放：MediaPlayer 播文件，播放列表、顺序、进度都在这里管。
 *
 * v305 起它也算一个"正规播放器"了：
 * - 有 **MediaSession**，方向盘按键、蓝牙 AVRCP、系统媒体面板都控得到；
 * - 有 **音频焦点**，导航播报来电会把它压低/暂停，播报完自己接回来；
 * - 监听拔盘和耳机拔出，不会留下一首"显示在播、其实早没声"的幽灵曲目。
 *
 * 为什么不引 ExoPlayer：这台机器上只放本地 mp3/flac，MediaPlayer 够用，
 * 少一个几 MB 的依赖，也少一套生命周期要照顾。
 */
object UsbPlayer {

    /** 伪包名：MediaRepo 用它标记"这一轮的声音来自 U 盘"，界面据此显示"U盘音乐" */
    const val PKG = "usb.storage"

    /** 系统媒体面板里显示的会话名 */
    private const val SESSION_TAG = "山野 · U盘音乐"

    // ---- 与语音插件的 AEC 参考约定（跨 APK，字符串必须和 voice 的 VoiceBridge 一致） ----
    private const val VOICE_PKG = "com.shanoye.voice"
    private const val VOICE_WAKE_SERVICE = "com.shanoye.voice.WakeService"
    private const val VOICE_ACTION_AEC_REF = "com.shanoye.voice.AEC_REF"
    private const val VOICE_EXTRA_REF_PATH = "path"
    private const val VOICE_EXTRA_REF_POS = "pos"
    private const val VOICE_EXTRA_REF_PLAYING = "playing"

    val state = MutableStateFlow(UsbPlayState())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var mp: MediaPlayer? = null
    private var ticker: Job? = null
    private var generation = 0

    // ---------------- 焦点 / 会话 / 拔盘 ----------------

    private var appCtx: Context? = null
    private var am: AudioManager? = null
    private var focusReq: AudioFocusRequest? = null

    /** 因为丢了焦点而暂停：焦点回来时自动接着放 */
    @Volatile private var resumeOnGain = false

    /** 被压低时记一下是不是我们压的，回来要还原 */
    @Volatile private var ducked = false

    /**
     * 被外部要求压低（[NavGuard] 代导航申请 duck 时）。
     *
     * 为什么单独记一个：系统自动压制会跳过"请求方自己 uid"的播放器，而导航联动
     * 那一次焦点请求就是我们自己发的，所以自家 MediaPlayer 只能自己压。
     */
    @Volatile private var extDucked = false

    /** 语音会话期间由 [VoiceMediaDuck] 代申请 duck 焦点时，自己家的 U 盘播放器也要压 */
    @Volatile private var voiceDucked = false

    private fun isDuckedNow(): Boolean = ducked || extDucked || voiceDucked

    /** 当前实际音量，做渐变时要用 */
    @Volatile private var curVolume = 1f
    private var volumeJob: Job? = null

    @Volatile
    private var session: MediaSession? = null
    private var noisy: BroadcastReceiver? = null

    /**
     * 焦点回调。
     *
     * - LOSS：别的播放器要独占（用户开了 QQ 音乐），停掉并放弃焦点，不抢；
     * - LOSS_TRANSIENT：导航播报、来电，暂停，回来再接上；
     * - LOSS_TRANSIENT_CAN_DUCK：只把音量压到 25%，不断流；
     * - GAIN：还原音量，必要时续播。
     */
    private val focusListener = AudioManager.OnAudioFocusChangeListener { f ->
        when (f) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                if (state.value.playing) {
                    resumeOnGain = false
                    pauseInternal(savePos = true)
                }
                abandonFocus()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (state.value.playing) {
                    resumeOnGain = true
                    pauseInternal(savePos = true)
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (state.value.playing) {
                    ducked = true
                    applyDuckVolume()
                }
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                if (ducked) {
                    ducked = false
                    applyDuckVolume()
                }
                if (resumeOnGain && mp != null && !state.value.playing) {
                    resumeOnGain = false
                    startInternal()
                }
            }
        }
    }

    /** 申请焦点。返回 false 表示没拿到，这时不要抢着出声 */
    private fun requestFocus(ctx: Context): Boolean {
        appCtx = ctx.applicationContext
        val mgr = am ?: (ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.also { am = it }
        ?: return true
        val req = focusReq ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
            .also { focusReq = it }
        val r = runCatching { mgr.requestAudioFocus(req) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        return r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        val mgr = am ?: return
        runCatching { focusReq?.let { mgr.abandonAudioFocusRequest(it) } }
    }

    /**
     * 把"正在放哪首歌、放到第几毫秒"报给语音插件，当 AEC 的参考信号。
     *
     * 为什么不用 AudioPlaybackCapture：那个 API 强制要 MediaProjection，抓自家音频
     * 也得弹一次系统授权框。这里是让语音端自己解码这首歌（它只要一个路径），
     * 完全零权限，也不动我们这边的出声链路。
     *
     * 只在播放/暂停/跳转/切歌这几个时刻发，不按帧推流，所以开销可以忽略。
     */
    private fun reportRef(playing: Boolean, posMs: Long) {
        val ctx = appCtx ?: return
        val i = Intent(VOICE_ACTION_AEC_REF)
            .setClassName(VOICE_PKG, VOICE_WAKE_SERVICE)
            .putExtra(VOICE_EXTRA_REF_PATH, state.value.track?.path)
            .putExtra(VOICE_EXTRA_REF_POS, posMs)
            .putExtra(VOICE_EXTRA_REF_PLAYING, playing)
        runCatching {
            // 语音那边是前台服务，用 startForegroundService 才能在被冻结/后台时也收到
            if (android.os.Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
            else ctx.startService(i)
        }
    }

    /**
     * 把音量渐变到"该有的那个值"：正常 1.0，被压低就是 [NavGuard.DUCK_VOLUME]。
     *
     * 直接 setVolume 会"咔"一下，导航一句话说完又"咔"回来，很出戏；这里 200ms
     * 分 8 步走完。MediaPlayer.setVolume 不要求主线程，放在 IO 上就行。
     */
    private fun applyDuckVolume() {
        val p = mp ?: return
        val target = if (isDuckedNow()) NavGuard.DUCK_VOLUME else 1f
        val from = curVolume
        if (kotlin.math.abs(target - from) < 0.01f) return
        volumeJob?.cancel()
        volumeJob = scope.launch {
            val steps = 8
            for (i in 1..steps) {
                val v = from + (target - from) * i / steps
                curVolume = v
                runCatching { p.setVolume(v, v) }
                delay(25)
            }
        }
    }

    /** 导航播报联动：外部（[NavGuard]）要求压低 / 恢复 */
    fun setExternalDuck(on: Boolean) {
        if (extDucked == on) return
        extDucked = on
        android.util.Log.i("UsbPlayer", "导航联动压低=$on（内部 duck=$ducked 语音 duck=$voiceDucked）")
        applyDuckVolume()
    }

    /** 语音唤醒会话联动：只动自家播放器，其它音源由系统 duck 焦点统一压低 */
    fun setVoiceDuck(on: Boolean) {
        if (voiceDucked == on) return
        voiceDucked = on
        android.util.Log.i("UsbPlayer", "语音联动压低=$on（内部 duck=$ducked 导航 duck=$extDucked）")
        applyDuckVolume()
    }

    /**
     * 暂停兜底：播报期间直接停下来（[NavGuard] 用的是 GAIN_TRANSIENT 焦点，
     * 同 uid 的自己人收不到 LOSS，只能显式停）。
     */
    @Volatile private var pausedByNav = false

    fun pauseByNav() {
        if (!state.value.playing) return
        pausedByNav = true
        pauseInternal(savePos = true)
        android.util.Log.i("UsbPlayer", "导航联动暂停=true")
    }

    /** 播报结束：把我们按停的那首接上。用户自己又点了暂停的不会被硬拉起来 */
    fun resumeByNav() {
        if (!pausedByNav) return
        pausedByNav = false
        if (mp != null && !state.value.playing) startInternal()
        android.util.Log.i("UsbPlayer", "导航联动暂停=false（恢复播放）")
    }

    /**
     * 被别的音源抢占时暂停（AudioArbiter 调）。
     *
     * 和 pauseByNav 的区别：不置 pausedByNav 标记，所以导航播报结束后
     * resumeByNav 不会把这首歌又拉起来，避免和用户新开的音乐打架。
     */
    fun pauseForOther(): Boolean {
        if (!state.value.playing) return false
        pauseInternal(savePos = true)
        android.util.Log.i("UsbPlayer", "被其它音源抢占，暂停")
        return true
    }

    /** 焦点被别人抢走时用：只清标记，不恢复播放 */
    fun forgetNavPause() {
        if (!pausedByNav) return
        pausedByNav = false
        android.util.Log.i("UsbPlayer", "导航联动暂停标记清除（焦点被抢，不自动恢复）")
    }

    /** 拔耳机 / 断开蓝牙外放：立刻停，别把歌放到车里的喇叭上 */
    private fun registerNoisy(ctx: Context) {
        if (noisy != null) return
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (i?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                    if (state.value.playing) pauseInternal(savePos = true)
                }
            }
        }
        runCatching {
            ctx.applicationContext.registerReceiver(rx, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            noisy = rx
        }
    }

    private fun unregisterNoisy() {
        noisy?.let { runCatching { appCtx?.unregisterReceiver(it) } }
        noisy = null
    }

    /**
     * 建会话。只建一次，之后靠 [publish] 往里面推状态。
     *
     * 这一步是"方向盘能不能切歌"的分水岭：没有会话，系统只当我们是个普通应用，
     * 按键事件全都落到别的播放器（或者干脆没人接）。
     *
     * 必须在有 Looper 的线程建：MediaSession.setCallback 内部 new Handler()，
     * 在纯 IO 线程调会直接抛 "Can't create handler inside thread ..."。
     * 所以统一 post 到主线程，回调也显式绑主线程 Handler。
     */
    private fun ensureSession(ctx: Context) {
        appCtx = ctx.applicationContext
        session?.let {
            it.isActive = true
            return
        }
        val app = ctx.applicationContext
        val build = Runnable {
            if (session != null) {
                session?.isActive = true
                return@Runnable
            }
            val s = runCatching { MediaSession(app, SESSION_TAG) }.getOrNull() ?: return@Runnable
            s.setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            val cb = object : MediaSession.Callback() {
                override fun onPlay() {
                    val c = appCtx ?: return
                    if (!state.value.playing) toggle(c)
                }

                override fun onPause() {
                    if (state.value.playing) pauseInternal(savePos = true)
                }

                override fun onSkipToNext() {
                    appCtx?.let { next(it) }
                }

                override fun onSkipToPrevious() {
                    appCtx?.let { prev(it) }
                }

                override fun onSeekTo(pos: Long) {
                    appCtx?.let { seek(it, pos) }
                }

                override fun onStop() {
                    stop()
                }
            }
            s.setCallback(cb, android.os.Handler(android.os.Looper.getMainLooper()))
            s.isActive = true
            session = s
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) build.run()
        else android.os.Handler(android.os.Looper.getMainLooper()).post(build)
    }

    /** 把当前曲目和进度推给系统（每 500ms 一次，跟 ticker 同频） */
    private fun publish() {
        val s = session ?: return
        val st = state.value
        val t = st.track
        runCatching {
            val md = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, t?.title ?: "")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, t?.artist ?: "")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, st.durationMs)
            st.art?.let { md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
            s.setMetadata(md.build())

            val actions = PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP

            val ps = PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    when {
                        st.preparing -> PlaybackState.STATE_BUFFERING
                        st.playing -> PlaybackState.STATE_PLAYING
                        st.track != null -> PlaybackState.STATE_PAUSED
                        else -> PlaybackState.STATE_NONE
                    },
                    st.positionMs,
                    if (st.playing) 1f else 0f
                )
                .build()
            s.setPlaybackState(ps)
        }
    }

    /**
     * 盘拔了。
     *
     * 不处理的话 MediaPlayer 会报错、状态停在"播放中"，界面上那首歌永远卡在
     * 那一秒 —— 用户看到的是"桌面死了"。这里统一收口：停、清列表、给一句提示。
     */
    fun onStorageRemoved() {
        val had = state.value.active || state.value.track != null
        generation++
        enrichJob?.cancel()
        stopTicker()
        // 关键：先把引用摘掉，再异步释放。
        // - 摘引用是为了让后续所有操作立刻认为"没有播放器了"，不被卡在一个读不了
        //   的 fd 上；
        // - 释放放 IO 线程：MediaPlayer.release() 会等解码器退出，在广播接收器
        //   （主线程）上做可能几百毫秒，期间界面是死的；
        // - 这一步越早做完越好 —— 这台机器上 vold 卸载公共卷时会对"还开着卷上
        //   文件的进程"发 SIGTERM（实测直接打死了整个桌面），我们提前松手就有
        //   机会不被点名。
        val dead = mp
        mp = null
        abandonFocus()
        unregisterNoisy()
        silenceSession()
        state.value = UsbPlayState(
            order = state.value.order,
            error = if (had) "U 盘已拔出，播放已停止" else null
        )
        if (dead != null) {
            scope.launch {
                runCatching { dead.stop() }
                runCatching { dead.release() }
                android.util.Log.i("UsbPlayer", "拔盘收尾：播放器已释放")
            }
        }
    }

    /**
     * 收声之后把会话也"归零"。
     *
     * 只把 isActive 置 false 是不够的：系统里那个 PlaybackState 还停在 PLAYING，
     * 方控的"媒体键会话"会一直挂在我们身上 —— 用户切到 QQ 音乐后按方向盘下一首，
     * 事件还是打到已经停掉的 U 盘播放器上。所以先推一个 STATE_NONE 再停用。
     */
    private fun silenceSession() {
        runCatching {
            val s = session ?: return
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_NONE, 0L, 0f)
                    .build()
            )
            s.isActive = false
        }
    }

    fun clearError() {
        if (state.value.error != null) state.value = state.value.copy(error = null)
    }

    // ---------------- 对外操作 ----------------

    /** 顺序 / 单曲 / 随机，跟着一次播放会话走，也会被写进偏好 */
    fun setOrder(ctx: Context, order: Int) {
        com.example.carlauncher.data.Prefs.setUsbOrder(ctx, order)
        state.value = state.value.copy(order = order)
    }

    /** 从第一首开始放整个列表 */
    fun playList(ctx: Context, tracks: List<UsbTrack>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        val order = state.value.order.takeIf { it in 0..2 }
            ?: com.example.carlauncher.data.Prefs.usbOrder(ctx)
        state.value = state.value.copy(playlist = tracks, order = order, active = true, error = null)
        enrich()
        playAt(ctx, startIndex.coerceIn(0, tracks.lastIndex))
    }

    /**
     * 插着 U 盘时"进这一路音源"的入口。
     *
     * 和 [playList] 的区别：先看上次听到哪，接着放那一首的那个位置。
     * 以前每次点"U盘音乐"都从第一首开始，开一路歌单想续听只能自己翻列表。
     */
    fun resume(ctx: Context, tracks: List<UsbTrack>) {
        if (tracks.isEmpty()) return
        val lastPath = com.example.carlauncher.data.Prefs.usbLastPath(ctx)
        val idx = tracks.indexOfFirst { it.path == lastPath }
        val order = com.example.carlauncher.data.Prefs.usbOrder(ctx)
        state.value = state.value.copy(playlist = tracks, order = order, active = true, error = null)
        enrich()
        if (idx >= 0) {
            val pos = com.example.carlauncher.data.Prefs.usbLastPos(ctx)
            playAt(ctx, idx, startAtMs = pos)
        } else {
            playAt(ctx, 0)
        }
    }

    private var enrichJob: Job? = null

    /**
     * 后台补标签：先用文件名拼一个能看的列表，再一首首把 ID3 里的真歌名/歌手
     * 盖上去。
     *
     * 为什么不在扫描时一次读完：88 首都跑 MediaMetadataRetriever 要好几秒，
     * 插上盘得干等；而列表先用文件名给出来，"01 3D环绕"这种至少能点。
     * 每条一有结果就推一次 state，列表里的名字是逐条"变对"的。
     */
    fun enrich() {
        enrichJob?.cancel()
        val snapshot = state.value.playlist
        if (snapshot.isEmpty()) return
        enrichJob = scope.launch {
            val out = snapshot.toMutableList()
            var changed = false
            for (i in snapshot.indices) {
                val t = snapshot[i]
                val meta = runCatching { readMeta(t) }.getOrNull() ?: continue
                val fixed = meta.first
                // 标签里只有一个字的（有些盗版 mp3 的 title 就写了半个名）
                // 还不如文件名，跳过
                if (fixed.title.length >= 2 && (fixed.title != t.title || fixed.artist != t.artist)) {
                    out[i] = t.copy(
                        title = fixed.title,
                        artist = fixed.artist,
                        durationMs = meta.second.takeIf { it > 0 } ?: t.durationMs
                    )
                    changed = true
                    state.value = state.value.copy(playlist = out.toList())
                }
                delay(20)
            }
            // 一轮下来一个字都没改就别再动 state 了
            if (!changed) return@launch
        }
    }

    fun playAt(ctx: Context, index: Int, startAtMs: Long = 0L) {
        val list = state.value.playlist
        if (index !in list.indices) return
        val g = ++generation
        val track = list[index]

        release()
        state.value = state.value.copy(
            active = true,
            index = index,
            track = track,
            playing = false,
            positionMs = startAtMs.coerceAtLeast(0L),
            durationMs = track.durationMs,
            art = null,
            preparing = true,
            error = null
        )
        ensureSession(ctx)
        registerNoisy(ctx)

        scope.launch {
            val meta = readMeta(track)
            if (g != generation) return@launch
            state.value = state.value.copy(
                track = meta.first,
                durationMs = meta.second.takeIf { it > 0 } ?: track.durationMs,
                art = meta.third
            )
            publish()
        }

        val player = MediaPlayer()
        mp = player
        runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setDataSource(track.path)
            player.setOnPreparedListener { p ->
                if (g != generation) return@setOnPreparedListener
                if (startAtMs > 0) runCatching { p.seekTo(startAtMs.toInt()) }
                // 拿不到焦点就别抢着出声：让正在导航播报/打电话的那一路先说
                val granted = requestFocus(ctx)
                if (granted) {
                    // 和 startInternal 同一个道理：焦点到手不代表别的播放器会让。
                    // 汽水音乐这类拿到焦点也不停，开播前先把它清掉，保证只有一个声源。
                    AudioSolo.evictAndWait(ctx)
                    runCatching { p.start() }
                }
                curVolume = if (isDuckedNow()) NavGuard.DUCK_VOLUME else 1f
                runCatching { p.setVolume(curVolume, curVolume) }
                state.value = state.value.copy(
                    playing = granted,
                    preparing = false,
                    positionMs = if (granted) startAtMs else 0L,
                    durationMs = runCatching { p.duration.toLong() }.getOrDefault(0L)
                )
                startTicker()
                publish()
                // 开始出声了：把曲目和起点报给语音，AEC 才有参考
                reportRef(granted, if (granted) startAtMs else 0L)
            }
            player.setOnCompletionListener {
                if (g != generation) return@setOnCompletionListener
                onComplete(ctx)
            }
            player.setOnErrorListener { _, _, _ ->
                if (g != generation) return@setOnErrorListener true
                // 放不出来：文件没了（拔盘）、或者这台 ROM 解不了 ape/wma。
                // 以前只是静默置成暂停，看起来像桌面卡死；现在给提示并试着跳下一首。
                val gone = !File(track.path).exists()
                state.value = state.value.copy(playing = false, preparing = false)
                if (gone) {
                    onStorageRemoved()
                } else {
                    val more = state.value.playlist.size > 1
                    state.value = state.value.copy(
                        error = if (more) "这首歌放不了（格式或文件有问题），已跳过"
                        else "这首歌放不了（不支持该格式）"
                    )
                    if (more) {
                        // 不能在 onError 回调里当场把这只播放器 release 掉，
                        // 挪到 IO 线程下一拍再切，避开 MediaPlayer 的内部锁
                        scope.launch {
                            delay(80)
                            if (g == generation) next(ctx, auto = true)
                        }
                    }
                }
                true
            }
            player.prepareAsync()
        }.onFailure {
            if (g != generation) return@onFailure
            val gone = !File(track.path).exists()
            if (gone) onStorageRemoved()
            else state.value = state.value.copy(
                playing = false,
                preparing = false,
                error = "打不开这个文件，可能格式不支持"
            )
        }
    }

    fun toggle(ctx: Context) {
        val p = mp
        if (p == null) {
            // 没有活着的播放器：把列表里那首重开
            if (state.value.playlist.isNotEmpty()) playAt(ctx, state.value.index.coerceAtLeast(0))
            return
        }
        runCatching {
            if (p.isPlaying) {
                pauseInternal(savePos = true)
            } else {
                startInternal()
            }
        }
    }

    /** 真正开声：先要焦点，拿到了才 start */
    private fun startInternal() {
        val p = mp ?: return
        val ctx = appCtx ?: return
        val granted = requestFocus(ctx)
        if (!granted) return
        // 焦点拿到只说明系统认了。不守规矩的播放器（Luna 等）不会自己停，
        // 实测通用暂停广播和媒体暂停键对它都没用，只能强制清场，保证只有一个声源。
        AudioSolo.evictAndWait(ctx)
        curVolume = if (isDuckedNow()) NavGuard.DUCK_VOLUME else 1f
        runCatching { p.setVolume(curVolume, curVolume); p.start() }
        state.value = state.value.copy(
            playing = true,
            positionMs = runCatching { p.currentPosition.toLong() }.getOrDefault(state.value.positionMs)
        )
        startTicker()
        publish()
        reportRef(true, state.value.positionMs)
    }

    /** 收声。savePos=true 时顺手记下"听到哪"，下次插同一支盘能接着放 */
    private fun pauseInternal(savePos: Boolean) {
        val p = mp
        val pos = runCatching { p?.currentPosition?.toLong() }.getOrNull() ?: state.value.positionMs
        runCatching { p?.pause() }
        stopTicker()
        state.value = state.value.copy(playing = false, positionMs = pos)
        if (savePos) saveLast()
        publish()
        reportRef(false, pos)
    }

    private fun saveLast() {
        val ctx = appCtx ?: return
        val t = state.value.track ?: return
        com.example.carlauncher.data.Prefs.setUsbLast(ctx, t.path, state.value.positionMs)
    }

    fun next(ctx: Context, auto: Boolean = false) {
        val s = state.value
        val list = s.playlist
        if (list.isEmpty()) return
        val nextIndex = when (s.order) {
            UsbOrder.SHUFFLE -> if (list.size <= 1) s.index else randomOther(list.size, s.index)
            UsbOrder.SINGLE -> if (auto) s.index else (s.index + 1) % list.size
            else -> (s.index + 1) % list.size
        }
        playAt(ctx, nextIndex)
    }

    fun prev(ctx: Context) {
        val s = state.value
        val list = s.playlist
        if (list.isEmpty()) return
        // 放过 3 秒以上，"上一首"先回到本首开头，和主流播放器一致
        if (s.positionMs > 3000) {
            seek(ctx, 0)
            return
        }
        val idx = when (s.order) {
            UsbOrder.SHUFFLE -> if (list.size <= 1) s.index else randomOther(list.size, s.index)
            else -> (s.index - 1 + list.size) % list.size
        }
        playAt(ctx, idx)
    }

    fun seek(ctx: Context, ms: Long) {
        val p = mp ?: return
        val d = state.value.durationMs
        val t = if (d > 0) ms.coerceIn(0, d) else ms.coerceAtLeast(0)
        runCatching { p.seekTo(t.toInt()) }
        state.value = state.value.copy(positionMs = t)
        publish()
        reportRef(state.value.playing, t)
    }

    /** 交给别的音源之前，先把自己停掉（不然两路声音会叠在一起） */
    fun stop() {
        reportRef(false, 0L)
        saveLast()
        generation++
        enrichJob?.cancel()
        release()
        abandonFocus()
        unregisterNoisy()
        silenceSession()
        pausedByNav = false
        state.value = UsbPlayState(order = state.value.order)
    }

    /** 只是收声，不动播放列表（用户从 U 盘切到 QQ 音乐时用） */
    fun release() {
        stopTicker()
        runCatching { mp?.stop() }
        runCatching { mp?.release() }
        mp = null
    }

    // ---------------- 内部 ----------------

    private fun onComplete(ctx: Context) {
        val s = state.value
        if (s.order == UsbOrder.SINGLE) {
            playAt(ctx, s.index)
            return
        }
        val last = s.index >= s.playlist.lastIndex
        if (s.order == UsbOrder.SEQUENTIAL && last) {
            // 顺序播放放到头：停在最后一首的开头，别自己绕回第一首把人吵醒
            state.value = s.copy(playing = false, positionMs = 0L)
            publish()
            return
        }
        next(ctx, auto = true)
    }

    private fun startTicker() {
        stopTicker()
        ticker = scope.launch {
            var sinceSave = 0
            var lastRef = 0L
            while (true) {
                delay(500)
                val p = mp ?: break
                val pos = runCatching { p.currentPosition.toLong() }.getOrDefault(0L)
                state.value = state.value.copy(positionMs = pos)
                publish()
                // 每 2 秒把真实进度报给语音：只报一次起始点不够，播放时钟和语音侧
                // 的墙钟会慢慢漂，漂过滤波器尾长（500ms）参考就对不上了
                val nowRt = android.os.SystemClock.elapsedRealtime()
                if (nowRt - lastRef >= 2000) {
                    lastRef = nowRt
                    reportRef(true, pos)
                }
                // 每 5 秒记一次进度：进程被系统杀掉也能续上，不至于每次都从头
                sinceSave += 500
                if (sinceSave >= 5000) {
                    sinceSave = 0
                    saveLast()
                }
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    private fun randomOther(size: Int, current: Int): Int {
        if (size <= 1) return current
        var n = current
        while (n == current) n = (Math.random() * size).toInt().coerceIn(0, size - 1)
        return n
    }

    /**
     * 读标签：标题、歌手、时长、内嵌封面。
     *
     * 只在切歌时读一次（IO 线程），不要放进每秒的刷新里 ——
     * MediaMetadataRetriever 对每个文件都要解析一遍 ID3，几百毫秒起步。
     */
    private suspend fun readMeta(track: UsbTrack): Triple<UsbTrack, Long, Bitmap?> =
        withContext(Dispatchers.IO) {
            val mmr = MediaMetadataRetriever()
            // MV 转出来的 mp4 标签很脏：title 常常只有歌手缩写（hc），artist 是站名
            // （yinyuetai.com），照它显示列表就全是 "hc / yinyuetai.com"。
            // 视频一律以文件名为准，标签不参与；时长和封面照读。
            val isVideo = track.format.lowercase() in VIDEO_EXTS
            try {
                mmr.setDataSource(track.path)
                val title = if (isVideo) track.title else
                    mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        ?.takeIf { it.isNotBlank() } ?: track.title
                val artist = if (isVideo) track.artist else
                    mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                        ?.takeIf { it.isNotBlank() } ?: track.artist
                val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val art = runCatching {
                    mmr.embeddedPicture?.let { b ->
                        BitmapFactory.decodeByteArray(b, 0, b.size)
                    }
                }.getOrNull()
                Triple(track.copy(title = title, artist = artist, durationMs = dur), dur, art)
            } catch (e: Throwable) {
                Triple(track, track.durationMs, null)
            } finally {
                runCatching { mmr.release() }
            }
        }

    /** 视频扩展名：这类文件的标签不可信，标题歌手一律以文件名为准 */
    private val VIDEO_EXTS = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "ts", "m4v", "3gp",
        "rmvb", "rm", "webm", "mpg", "mpeg", "f4v", "vob"
    )

    /** 文件名当歌名的清洗：`01 - 歌名 - 歌手` 这种常见命名拆一下 */
    fun guessName(path: String): Pair<String, String> {
        val base = path.substringAfterLast('/').substringBeforeLast('.')
        val ext = path.substringAfterLast('.', "").lowercase()
        val cleaned = base.replace(Regex("^\\d{1,3}[\\s._-]+"), "").trim()
        val parts = cleaned.split(" - ").map { it.trim() }.filter { it.isNotEmpty() }
        return when {
            // 这批 MV 的命名是"上传者/歌手 - 歌名"（hc - 一晃就老了 (DJ版).mp4），
            // 和 mp3 惯用的"歌名 - 歌手"反着来。列表第一行要显眼的是歌名，
            // 所以视频这边把两段对调。
            parts.size >= 2 && ext in VIDEO_EXTS -> parts[1] to parts[0]
            parts.size >= 2 -> parts[0] to parts[1]
            else -> cleaned.ifBlank { base } to ""
        }
    }
}
