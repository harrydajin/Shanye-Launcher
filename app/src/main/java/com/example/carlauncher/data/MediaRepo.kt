package com.example.carlauncher.data

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.view.KeyEvent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.example.carlauncher.music.AudioArbiter
import com.example.carlauncher.music.MusicSessions
import com.example.carlauncher.music.PlaybackActions
import com.example.carlauncher.music.KugouLink
import com.example.carlauncher.music.NeteaseLink
import com.example.carlauncher.music.NetLyric
import com.example.carlauncher.music.QQMusicCarLink
import com.example.carlauncher.music.lyric.Lrc
import com.example.carlauncher.service.NavNotificationListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL

/**
 * 系统里正在播放的东西。
 *
 * 桌面不自建播放器 —— 用户放歌用的是酷狗、QQ 音乐这些，桌面只做遥控器。
 * 数据分两层取：
 *
 * 1. **通用层**：MediaSessionManager 读正在出声的那个会话。歌名、歌手、进度、
 *    上一首下一首都有，但封面和歌词看各家心情（酷狗只给 150×150 的小图标，
 *    歌词字段干脆是空的）。
 * 2. **专用层**：对已知的音乐 App 走它自己开放的通道 ——
 *    QQ 音乐车机版有给桌面的广播接口（封面 URL + 完整歌词），
 *    酷狗把歌词缓存成文件（按歌曲 id 就能取到）。
 *
 * 专用层拿到的字段覆盖通用层，拿不到就退回通用层，不会因为一家没适配就整页空白。
 */
/**
 * 一句歌词：从第 at 毫秒开始唱。
 *
 * `translation` 是外语歌的译文，只有歌词源自带才会有（酷狗的 krc 里有，
 * QQ 音乐给的 LRC 没有）。没有就是 null，界面不占位。
 */
data class LyricLine(val at: Long, val text: String, val translation: String? = null)

data class MediaState(
    val available: Boolean = false,
    val denied: Boolean = false,
    /** 当前出声的包名。界面不用，调试和分派专用通道时用 */
    val pkg: String = "",
    val title: String = "",
    val artist: String = "",
    /** 文件格式标签（MP3 / FLAC / MP4…）。只有 U 盘这条路知道；别的音源留空 */
    val format: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val art: Bitmap? = null,
    val lyricLines: List<LyricLine> = emptyList(),
) {
    val progress: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /** 当前该唱的那一句；没有歌词或还没到第一句时返回空串 */
    val lyric: String
        get() {
            if (lyricLines.isEmpty()) return ""
            var cur = ""
            for (l in lyricLines) {
                if (l.at <= positionMs + 150) cur = l.text else break
            }
            return cur
        }

    /** 当前句在歌词表里的下标，-1 表示还没开始 */
    val lyricIndex: Int
        get() {
            if (lyricLines.isEmpty()) return -1
            var idx = -1
            for (i in lyricLines.indices) {
                if (lyricLines[i].at <= positionMs + 150) idx = i else break
            }
            return idx
        }

    val hasLyric: Boolean get() = lyricLines.isNotEmpty()

    fun elapsedText(): String = fmt(positionMs)
    fun totalText(): String = fmt(durationMs)

    private fun fmt(ms: Long): String {
        if (ms <= 0) return "0:00"
        val total = ms / 1000
        return "%d:%02d".format(total / 60, total % 60)
    }
}

object MediaRepo {

    val state = MutableStateFlow(MediaState())

    @Volatile private var ctrl: MediaController? = null
    fun sessionPackage(): String? = ctrl?.packageName

    /** A delayed retry belongs only to this exact session, track and gesture. */
    fun retryForSession(pkg: String, play: Boolean): (() -> Unit)? {
        val session = ctrl?.takeIf { it.packageName == pkg } ?: return null
        val action = actions.current()
        val stateAtSend = runCatching { session.playbackState }.getOrNull() ?: return null
        if (stateAtSend.state != (if (play) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING)) return null
        return retry@{
            if (ctrl !== session || actions.current() != action ||
                com.example.carlauncher.music.UsbPlayer.state.value.active) return@retry
            runCatching {
                val now = session.playbackState ?: return@runCatching
                if (now.state == stateAtSend.state && now.lastPositionUpdateTime == stateAtSend.lastPositionUpdateTime &&
                    now.activeQueueItemId == stateAtSend.activeQueueItemId) {
                    if (play) session.transportControls.play() else session.transportControls.pause()
                }
            }
            Unit
        }
    }
    internal fun sessionIdentity() = ctrl?.sessionToken

    /** 封面缓存：同一张图反复 refresh 时不要重复下载/解码 */
    private var artKey: String? = null
    private var artCache: Bitmap? = null

    /** URL 封面缓存（QQ 音乐给的是图床地址，每次换歌撤一次） */
    private var urlArtCache = HashMap<String, Bitmap>()

    /** 网易云的歌词靠会话事件推，回调得一直挂着，不能每秒换一个 */
    private var neCtrl: MediaController? = null
    private var neCb: MediaController.Callback? = null

    /** 上一轮看到的曲目，用来识别"换歌了" */
    private var trackKey = ""

    /**
     * 刚点过播放/暂停时的本地判断。
     *
     * 命令是异步的：transport 发出去到播放器真的改状态，中间有几十到几百毫秒。
     * 这段时间里如果轮询先回来了，拿到的还是旧状态，界面就会"点了不动、过一秒才变"。
     * 所以记一下这一次的点按，短窗口内以它为准。
     */
    @Volatile private var pendingPlaying = false
    @Volatile private var pendingUntil = 0L

    /**
     * 用户最近一次选定的音源（或最后一次真正出声的音源）。
     *
     * 切到酷狗后如果酷狗还没开始播，系统会话列表里可能只剩一条暂停的 QQ 会话；
     * 以前直接取 `sessions.firstOrNull()` 会把暂停的 QQ 歌名顶到灵动岛上，看起来
     * 像"切换没生效"。现在即使目标还没有歌，也按选定音源展示来源角标/空态。
     */
    @Volatile private var selectedSourcePkg: String = ""
    @Volatile private var sourceSwitchAt: Long = 0L
    private const val SOURCE_SWITCH_HOLD_MS = 3000L

    internal fun recentSource(): String? = selectedSourcePkg.takeIf {
        it.isNotBlank() && SystemClock.elapsedRealtime() - sourceSwitchAt in 0L until SOURCE_SWITCH_HOLD_MS
    }

    private val actions = PlaybackActions()
    internal fun playbackAction() = actions.current()

    /** 明确操作后，旧切源、旧导航的自动续播都应让位。 */
    internal fun userAction(): Long = synchronized(navPaused) {
        navPaused.clear()
        actions.begin()
    }

    fun noteSourceSwitch(pkg: String): Long {
        if (pkg.isBlank()) return actions.current()
        val action = userAction()
        pendingUntil = 0L
        selectedSourcePkg = pkg
        sourceSwitchAt = SystemClock.elapsedRealtime()
        if (ctrl?.packageName != pkg) ctrl = null
        return action
    }

    /** 短任务用的小作用域（发包后补一次刷新，不等下一秒轮询） */
    private val quick = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    /**
     * 共享轮询。
     *
     * 以前首页、音乐页、导航主页各自 `while(true){ refresh(); delay(1000) }`，
     * 而 HorizontalPager 的 beyondBoundsPageCount=1 会让相邻两页同时活着 ——
     * 等于每秒刷两三遍全量会话（Binder + 封面解码 + 可能联网查歌词）。
     * 现在谁要数据就 watch 一下，最后一个走了才停，全桌面只有一条 1 秒的线。
     */
    private var watchers = 0
    private var watchJob: kotlinx.coroutines.Job? = null
    private var watchCtx: Context? = null

    fun watch(ctx: Context) {
        watchCtx = ctx.applicationContext
        watchers++
        if (watchJob != null) return
        watchJob = scope.launch {
            while (true) {
                val c = watchCtx ?: break
                // 息屏后系统媒体会话不会变，没必要每秒唤醒一次；亮屏后再恢复轮询
                val interactive = runCatching {
                    (c.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive != false
                }.getOrDefault(true)
                if (interactive) {
                    runCatching { doRefresh(c) }
                    kotlinx.coroutines.delay(1000)
                } else {
                    kotlinx.coroutines.delay(2000)
                }
            }
        }
    }

    fun unwatch() {
        watchers = (watchers - 1).coerceAtLeast(0)
        if (watchers == 0) {
            watchJob?.cancel()
            watchJob = null
        }
    }

    /** 用户点了歌词区的"重试"：绕开退避，下一轮立刻去查 */
    private val lyricRetry = java.util.concurrent.atomic.AtomicBoolean(false)

    fun retryLyric(ctx: Context) {
        lyricRetry.set(true)
        refreshAsync(ctx)
    }

    /**
     * 切到 U 盘之前，把外面正在响的那一路按下去。
     *
     * 少了这一步，用户从 QQ 音乐切到 U 盘，两边会一起唱 —— 车机上听得非常明显。
     * 会话拿不到（QQ 车机版有的版本不注册）时，退到它自己的广播通道发一条暂停。
     */
    fun pauseOthers(ctx: Context, action: Long = noteSourceSwitch(com.example.carlauncher.music.UsbPlayer.PKG)) {
        scope.launch {
            if (!actions.valid(action)) return@launch
            var qqHasSession = false
            runCatching {
                val msm = ctx.getSystemService(MediaSessionManager::class.java)
                if (msm != null) {
                    val cn = ComponentName(ctx, NavNotificationListener::class.java)
                    @Suppress("DEPRECATION")
                    val list = msm.getActiveSessions(cn)
                    for (c in list) {
                        if (!actions.valid(action)) return@launch
                        if (c.packageName == QQMusicCarLink.PKG) qqHasSession = true
                        if (c.packageName == ctx.packageName || !MusicSessions.eligible(c.packageName)) continue
                        val st = c.playbackState?.state ?: continue
                        if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) {
                            runCatching { c.transportControls.pause() }
                        }
                    }
                }
            }
            if (!actions.valid(action)) return@launch
            if (!qqHasSession && (QQMusicCarLink.snap.value?.playing == true ||
                    AudioArbiter.currentHolder() == QQMusicCarLink.PKG)) {
                // 已暂停或有会话的 QQ 不发第二条私有指令，避免误切歌。
                runCatching { QQMusicCarLink.control(ctx, 2) }
            }
            ctrl = null
        }
    }

    /**
     * 灵动岛/桌面直接切换音源：不拉起任何界面，只把旧音源压停，并让目标音源
     * 在后台接着上次那首继续播。目标刚装好、还没有可恢复会话时，界面会停在
     * 目标音源的空态，等用户自己点「打开音乐」。
     */
    fun switchToSource(ctx: Context, pkg: String) {
        if (!MusicSessions.eligible(pkg) || pkg == com.example.carlauncher.music.UsbPlayer.PKG) return
        val action = noteSourceSwitch(pkg)
        scope.launch { switchToSourceNow(ctx.applicationContext, pkg, action) }
    }

    private suspend fun switchToSourceNow(ctx: Context, pkg: String, action: Long) {
        if (!actions.valid(action)) return
        val msm = ctx.getSystemService(MediaSessionManager::class.java)
        val cn = ComponentName(ctx, NavNotificationListener::class.java)

        fun sessionsOf(): List<MediaController> = runCatching {
            @Suppress("DEPRECATION")
            msm?.getActiveSessions(cn).orEmpty()
        }.getOrDefault(emptyList())

        // 1) 把除目标外的会话全部压停
        val initialSessions = sessionsOf()
        val qqHadSession = initialSessions.any { it.packageName == QQMusicCarLink.PKG }
        runCatching {
            for (c in initialSessions) {
                if (!actions.valid(action)) return
                if (c.packageName == ctx.packageName || c.packageName == pkg ||
                    !MusicSessions.eligible(c.packageName)) continue
                val st = c.playbackState?.state ?: continue
                if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) {
                    runCatching { c.transportControls.pause() }
                }
            }
        }
        // 只有 QQ 完全没有注册 MediaSession 时才走专用广播暂停。
        // 已经有会话且刚被 transport 暂停时再发广播，QQ 会把它当成"切下一首"重新播起来。
        if (!actions.valid(action)) return
        if (pkg != QQMusicCarLink.PKG && !qqHadSession) {
            val qqPlaying = QQMusicCarLink.snap.value?.playing == true ||
                AudioArbiter.currentHolder() == QQMusicCarLink.PKG
            if (qqPlaying) runCatching { QQMusicCarLink.control(ctx, 2) }
        }
        android.util.Log.i(
            "MediaRepo",
            "切换音源 $pkg：暂停前会话=" +
                initialSessions.joinToString { "${it.packageName}:${it.playbackState?.state}" }
        )
        ctrl = null
        // 先刷新一次：即使目标还没出声，也立刻把灵动岛切到目标音源（或其暂停曲目）
        doRefresh(ctx)

        // 2) 让目标音源在后台接着放，最多试三轮，覆盖会话刚建好/刚被唤醒的情况
        var playing = false
        var qqBroadcastTried = false
        for (attempt in 0 until 3) {
            if (!actions.valid(action)) return
            var sessionState: Int? = null
            var hasSession = false
            runCatching {
                val c = sessionsOf().firstOrNull { it.packageName == pkg }
                if (c != null) {
                    if (!actions.valid(action)) return
                    hasSession = true
                    sessionState = c.playbackState?.state
                    if (sessionState == PlaybackState.STATE_PLAYING ||
                        sessionState == PlaybackState.STATE_BUFFERING
                    ) {
                        playing = true
                    } else {
                        runCatching { c.transportControls.play() }
                    }
                }
            }
            if (!actions.valid(action)) return
            if (!playing && pkg == QQMusicCarLink.PKG && !hasSession && !qqBroadcastTried) {
                qqBroadcastTried = true
                runCatching { QQMusicCarLink.control(ctx, 1) }
            }
            if (playing) break
            if (attempt < 2) kotlinx.coroutines.delay(if (attempt == 0) 450L else 650L)
            if (!actions.valid(action)) return
            val nowState = runCatching {
                sessionsOf().firstOrNull { it.packageName == pkg }?.playbackState?.state
            }.getOrNull()
            android.util.Log.i(
                "MediaRepo",
                "切换音源续播 $pkg 第${attempt + 1}轮：hasSession=$hasSession state=$sessionState -> $nowState"
            )
            if (nowState == PlaybackState.STATE_PLAYING || nowState == PlaybackState.STATE_BUFFERING) {
                playing = true
                break
            }
            // QQ 有会话但 transport.play() 没拉动时，下一轮用专用广播兜底一次
            if (pkg == QQMusicCarLink.PKG && hasSession && !qqBroadcastTried && attempt == 0) {
                qqBroadcastTried = true
                runCatching { QQMusicCarLink.control(ctx, 1) }
            }
        }
        doRefresh(ctx)
    }

    /**
     * 压低不管用时的兜底：播报期间把**所有**正在响的音源按暂停。
     *
     * 为什么需要：`MAY_DUCK` 只是"请别人小声点"的礼貌请求，第三方播放器
     * 完全可以不理（酷狗部分版本、以及把音量写死在解码器后的机器）。
     * 这条路不礼貌但一定有效 —— 停掉就是停掉。
     *
     * 按下去的包名记在 [navPaused]，播报结束由 [resumePausedByNav] 还回去，
     * 只还我们按的，不碰用户自己按的暂停。
     */
    private val navPaused = LinkedHashSet<String>()

    fun pauseOthersForNav(ctx: Context) {
        val action = actions.current()
        scope.launch {
            val done = LinkedHashSet<String>()
            runCatching {
                val msm = ctx.getSystemService(MediaSessionManager::class.java) ?: return@runCatching
                val cn = ComponentName(ctx, NavNotificationListener::class.java)
                @Suppress("DEPRECATION")
                val list = msm.getActiveSessions(cn)
                for (c in list) {
                    if (c.packageName == ctx.packageName) continue
                    if (!actions.valid(action)) return@launch
                    if (!MusicSessions.eligible(c.packageName)) continue
                    val st = c.playbackState?.state ?: continue
                    if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) {
                        runCatching { c.transportControls.pause() }.onSuccess { done += c.packageName }
                    }
                }
            }
            // 别再补一条 QQ 的暂停广播：QQ 车机版是守焦点的，GAIN_TRANSIENT 已经让它
            // 自己停了，再发一条广播它会当成"要我暂停"的指令反手重新抢焦点，
            // 实测会把我们的代理焦点直接顶掉（日志里那句"代理焦点被拿走（-1）"）。
            synchronized(navPaused) { if (actions.valid(action)) navPaused += done }
            if (done.isNotEmpty()) {
                android.util.Log.i("MediaRepo", "暂停兜底：${done.joinToString()}")
            }
        }
    }

    /** 播报结束：把我们按暂停的那几路放回去。已经被用户自己播起来的跳过 */
    fun resumePausedByNav(ctx: Context) {
        val action = actions.current()
        val pkgs = synchronized(navPaused) {
            navPaused.toList().also { navPaused.clear() }
        }
        if (pkgs.isEmpty()) return
        scope.launch {
            fun sessionsOf(): List<MediaController> = runCatching {
                val msm = ctx.getSystemService(MediaSessionManager::class.java) ?: return emptyList()
                val cn = ComponentName(ctx, NavNotificationListener::class.java)
                @Suppress("DEPRECATION")
                msm.getActiveSessions(cn)
            }.getOrDefault(emptyList())

            fun push() {
                var qqHasSession = false
                for (c in sessionsOf()) {
                    if (!actions.valid(action)) return
                    if (c.packageName !in pkgs) continue
                    if (c.packageName == QQMusicCarLink.PKG) qqHasSession = true
                    if (c.playbackState?.state == PlaybackState.STATE_PLAYING) continue
                    runCatching { c.transportControls.play() }
                }
                // 只有确实没有 QQ 会话时才走它的专用广播。这台车上的 QQ 在已经有
                // MediaSession 时再收一条专用广播，会触发它自身解析异常并把刚拉起的
                // 播放立刻按停（日志：BroadcastReceiverCenterForThird.parseUrlObject
                // ClassCastException → AudioTrack.pause）。
                if (actions.valid(action) && QQMusicCarLink.PKG in pkgs && !qqHasSession) {
                    runCatching { QQMusicCarLink.control(ctx, 1) }
                }
            }

            push()
            android.util.Log.i("MediaRepo", "暂停兜底恢复：${pkgs.joinToString()}")

            // 复核一次再收手：播放器拿到 play() 后要重新请求音频焦点，
            // 如果这一刻焦点还没从语音端/导航播报手里还回来，它会自己又暂停
            // （实测出现过"恢复 6ms 又被按下去"）。900ms 后还没响就补推一次。
            kotlinx.coroutines.delay(900)
            if (!actions.valid(action)) return@launch
            val playing = sessionsOf().any {
                it.packageName in pkgs &&
                    it.playbackState?.state == PlaybackState.STATE_PLAYING
            }
            if (!playing) {
                push()
                kotlinx.coroutines.delay(350)
                val still = sessionsOf().none {
                    it.packageName in pkgs &&
                        it.playbackState?.state == PlaybackState.STATE_PLAYING
                }
                if (still && actions.valid(action)) {
                    // 最后兜底：发一次系统媒体播放键，等价用户按下播放键
                    runCatching {
                        val am = ctx.getSystemService(android.media.AudioManager::class.java)
                        am?.dispatchMediaKeyEvent(
                            android.view.KeyEvent(
                                android.view.KeyEvent.ACTION_DOWN,
                                android.view.KeyEvent.KEYCODE_MEDIA_PLAY
                            )
                        )
                        am?.dispatchMediaKeyEvent(
                            android.view.KeyEvent(
                                android.view.KeyEvent.ACTION_UP,
                                android.view.KeyEvent.KEYCODE_MEDIA_PLAY
                            )
                        )
                    }
                    android.util.Log.i("MediaRepo", "恢复没生效，补推媒体播放键：${pkgs.joinToString()}")
                } else {
                    android.util.Log.i("MediaRepo", "恢复没生效，补推一次：${pkgs.joinToString()}")
                }
            }
        }
    }

    /**
     * 通路卡住时的最后一下：挑一个"停着但本该在放"的会话推回播放。
     *
     * 只给 NavGuard 的通道回切用，且只在"播报前有声音、播报后没声音"时调用，
     * 平时不会自动把用户暂停的歌播起来。
     */
    internal fun recoverPlayback(ctx: Context, action: Long) {
        val pkg = state.value.pkg
        if (!MusicSessions.eligible(pkg) || pkg == ctx.packageName ||
            pkg == com.example.carlauncher.music.UsbPlayer.PKG) return
        scope.launch {
            if (!actions.valid(action)) return@launch
            val sessions = runCatching {
                val msm = ctx.getSystemService(MediaSessionManager::class.java) ?: return@launch
                @Suppress("DEPRECATION")
                msm.getActiveSessions(ComponentName(ctx, NavNotificationListener::class.java))
            }.getOrNull() ?: return@launch
            // 不猜测任意暂停会话。播报间换过源或已有音乐出声时，旧的恢复任务直接结束。
            val target = sessions.firstOrNull { it.packageName == pkg }
            if (sessions.any { MusicSessions.eligible(it.packageName) &&
                    it.playbackState?.state == PlaybackState.STATE_PLAYING }) return@launch
            if (!actions.valid(action) || pkg != state.value.pkg) return@launch
            if (target?.playbackState?.state == PlaybackState.STATE_PAUSED) {
                runCatching { target.transportControls.play() }
            } else if (target == null && pkg == QQMusicCarLink.PKG) {
                runCatching { QQMusicCarLink.control(ctx, 1) }
            }
        }
    }

    /**
     * 拉一次当前会话。
     *
     * 注意：`getActiveSessions` 是 Binder 调用，封面要解码或下载，
     * 两件事都必须在 IO 线程做 —— 之前这里是主线程同步执行，还每 3 秒一次，
     * 主页常驻就等于一直在给主线程添堵。
     */
    suspend fun refresh(ctx: Context) = kotlinx.coroutines.withContext(
        kotlinx.coroutines.Dispatchers.IO
    ) { doRefresh(ctx) }

    /** 给点击回调用的发后不管版本 */
    fun refreshAsync(ctx: Context) {
        scope.launch { doRefresh(ctx) }
    }

    private fun doRefresh(ctx: Context) {
        val action = actions.current()
        appCtx = ctx.applicationContext
        QQMusicCarLink.ensure(ctx)
        val retry = lyricRetry.getAndSet(false)

        // ---- U 盘接管时，一切以本地播放器为准 ----
        // 这时候系统里可能还有别的会话（用户之前放过 QQ 音乐），不去抢：
        // 声音是 MediaPlayer 出的，界面就该显示 U 盘那一首。
        val usb = com.example.carlauncher.music.UsbPlayer.state.value
        if (usb.active && usb.track != null) {
            val t = usb.track
            val lines = applyOffset(ctx, usbLyric(ctx, t, retry))
            if (!actions.valid(action)) return
            state.value = MediaState(
                available = true,
                denied = false,
                pkg = com.example.carlauncher.music.UsbPlayer.PKG,
                title = t.title,
                artist = t.artist,
                format = t.format,
                isPlaying = usb.playing,
                positionMs = usb.positionMs,
                durationMs = usb.durationMs,
                art = usb.art,
                lyricLines = lines
            )
            return
        }

        val msm = ctx.getSystemService(MediaSessionManager::class.java)
        var denied = false
        var sessions: List<MediaController> = emptyList()
        if (msm != null) {
            val cn = ComponentName(ctx, NavNotificationListener::class.java)
            sessions = try {
                @Suppress("DEPRECATION")
                msm.getActiveSessions(cn)
            } catch (e: SecurityException) {
                // 通知使用权没开。QQ 音乐的专用通道不依赖它，下面还会再试一次
                denied = true
                emptyList()
            } catch (e: Exception) {
                emptyList()
            }
            // 从 v305 起 U 盘播放也挂了自己的 MediaSession。不排掉的话，
            // "遥控别人"这一层会把自己当成音源去遥控，状态来回打架。
            sessions = sessions.filter { it.packageName != ctx.packageName && MusicSessions.eligible(it.packageName) }
        }

        val selectedPkg = selectedSourcePkg
        val switching = recentSource() == selectedPkg
        val target = MusicSessions.choose(sessions, selectedPkg, switching, AudioArbiter.currentHolder(),
            { it.packageName }, { it.playbackState?.state == PlaybackState.STATE_PLAYING })
        if (!actions.valid(action)) return
        if (target != null && target.playbackState?.state == PlaybackState.STATE_PLAYING &&
            selectedSourcePkg == selectedPkg) selectedSourcePkg = target.packageName
        // 目标音源还没注册会话（刚装好/刚拉起）：用选定包名占位，避免退回旧音源的暂停曲目
        val placeholderPkg = if (target == null) selectedPkg else ""

        // 记住控制句柄。没会话时清掉，免得点播放还去戳一个已经死掉的快捷键
        ctrl = target

        // 网易云的歌词是"换歌时推一次"，回调必须提前挂着；它默认还不往会话里送，
        // 需要周期性发一条它自己的广播把开关打开。
        sessions.firstOrNull { it.packageName == NeteaseLink.PKG }?.let { bindNetease(ctx, it) }

        val md = target?.metadata
        val ps = target?.playbackState
        var pkg = target?.packageName.orEmpty()
        if (pkg.isBlank() && placeholderPkg.isNotBlank()) pkg = placeholderPkg

        var title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        var artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
            .ifBlank { md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty() }

        // 网易云车机版为了让车机 HMI 显示滚动歌词，会把**当前这一句**塞进 TITLE，
        // 歌手位这时变成"歌名 - 歌手"。真名要看 DISPLAY_TITLE（它一直是对的），
        // ALBUM 是专辑名，合辑里会变成"Now That's What I Call Music! 68"这种。
        if (pkg == NeteaseLink.PKG) {
            val real = md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty()
                .ifBlank { md?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty() }
            if (real.isNotBlank()) {
                title = real
                // 歌手位这时候是"歌名 - 歌手"，只把前半段（跟歌名对得上的那截）切掉；
                // 歌手自己带连字符的（A - B 合唱）后半段还能留着
                val cut = artist.indexOf(" - ")
                if (cut > 0) {
                    val head = normKey(artist.substring(0, cut))
                    val r = normKey(real)
                    if (head.isNotEmpty() && r.isNotEmpty() &&
                        (head == r || head.contains(r.take(6)) || r.contains(head.take(6)))
                    ) {
                        artist = artist.substring(cut + 3).trim()
                    }
                }
            }
        }
        var duration = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        var position = ps?.position ?: 0L
        var playing = ps?.state == PlaybackState.STATE_PLAYING
        var available = title.isNotBlank()
        val mediaId = md?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty()

        // ---- 专用层：QQ 音乐 ----
        val qq = QQMusicCarLink.snap.value
        val qqFresh = qq != null && System.currentTimeMillis() - qq.receivedAt < 120_000
        // 选定的是别的音源时，过期的 QQ 快照不能把来源和歌名顶回去
        val qqTurn = when {
            placeholderPkg.isNotBlank() -> placeholderPkg == QQMusicCarLink.PKG
            else -> pkg == QQMusicCarLink.PKG || (!available && qqFresh)
        }

        if (qqTurn) {
            // 让它继续推（带节流）。QQ 音乐没在跑时这条广播也无害，直接被系统忽略
            QQMusicCarLink.ask(ctx)
            // QQ 车机版部分版本不注册 media session，只有它自己的广播通道。
            // 这种时候 pkg 是空的，音源标签就会退回到设置里绑定过的那个（可能早就
            // 换成别的播放器了，于是出现"在放 QQ 音乐、界面写着酷狗"）。这里补上。
            if (pkg.isBlank()) pkg = QQMusicCarLink.PKG
            if (qqFresh) {
                if (qq!!.title.isNotBlank()) {
                    title = qq.title
                    artist = qq.artist
                    available = true
                }
                if (qq.durationMs > 0) duration = qq.durationMs
                position = qq.positionNow()
                playing = qq.playing
            }
        }

        // 刚点过播放/暂停：播放器自己还没跟上，短窗口内以用户这一下为准，
        // 否则轮询会拿旧状态把按钮和唱臂打回去，看着像"点了两下"
        if (SystemClock.elapsedRealtime() < pendingUntil) playing = pendingPlaying

        // ---- 封面：Bitmap 优先，其次小图标，最后才是各种 URI ----
        val key = "$title|$artist|${pkg}"
        if (key != artKey) {
            artKey = key
            artCache = pickBitmap(md)
        }
        // QQ 给了高清封面地址，优先用它（酷狗的小图标只有 150×150，放大就是糊的）
        var art = artCache
        if (qqTurn && qqFresh) {
            val url = qq!!.coverUrl
            if (!url.isNullOrBlank()) {
                val bmp = urlArtCache[url]
                    ?: fetchBitmap(url)?.also {
                        if (urlArtCache.size > 6) urlArtCache.clear()
                        urlArtCache[url] = it
                    }
                if (bmp != null) art = bmp
            }
        }

        // ---- 歌词：谁能给就用谁的 ----
        // 换歌了就别把上一首的歌词挂在下一首上。网易云推得很快（换歌即推），
        // 所以只在手里的歌词明显比换歌旧时才清，免得把刚到的歌词清掉。
        val tk = "$pkg|$title|$artist"
        if (tk != trackKey) {
            trackKey = tk
            if (pkg == NeteaseLink.PKG &&
                System.currentTimeMillis() - NeteaseLink.stamp() > 4000
            ) {
                NeteaseLink.reset()
            }
        }

        var lines: List<LyricLine> = when {
            // QQ 的歌词是整首 LRC，直接解析
            qqTurn && qqFresh && !qq!!.lyric.isNullOrBlank() -> parseLrc(qq.lyric!!)
            // 酷狗：先读它自己的 krc 缓存（按歌曲 id），没有就走嘟嘟那套
            // lyrics.kugou.com 搜索 + 下载（歌名-歌手 + 时长匹配）
            pkg == KugouLink.PKG -> KugouLink.lyric(mediaId, title, artist, duration)
            // 网易云：它把整首歌词通过会话事件推下来，回调在 bindNetease 里挂着
            pkg == NeteaseLink.PKG -> NeteaseLink.lyric()
            // 剩下的碰运气：有些 App 会在 extras 里塞
            else -> extrasLyric(md)?.let { parseLrc(it) } ?: emptyList()
        }
        // 谁都不给就联网查一次。
        // 这里以前加了 `!qqTurn`：QQ 音乐会推整首 LRC，就不去网上找。问题是它只在
        // 应用活着、并且愿意推的时候才给；应用被冻结/切后台后推的就断了，界面于是
        // "有歌没词"，用户点开音源 App 词又回来了。所以不管哪个源，手里没词就去查。
        if (lines.isEmpty() && title.isNotBlank()) {
            lines = NetLyric.get(ctx, title, artist, duration, force = retry)
        }
        // 联网也查不到（冷门/翻唱）：网易云至少每句都推过"当前这句"，用它凑
        if (lines.isEmpty() && pkg == NeteaseLink.PKG) {
            lines = NeteaseLink.liveLyric()
        }
        // 歌词偏移：LRC 的轴天生对不齐，正数=提前（把 at 往前挪），负数=推后
        lines = applyOffset(ctx, lines)

        // 只在"这一首变了"的时候打一行。每秒刷一次全打出来，几小时就把系统日志
        // 环形缓冲挤满了，真出问题时反而查不到东西。
        val logKey = "$pkg|$title|${lines.size}|${art?.width}"
        if (available && logKey != lastLogKey) {
            lastLogKey = logKey
            android.util.Log.i(
                "MediaProbe",
                "pkg=$pkg title=$title artist=$artist qq=$qqTurn art=${art?.let { "${it.width}x${it.height}" }}" +
                    " lyric=${lines.size} pos=$position/$duration playing=$playing"
            )
            dumpMeta(md)
            dumpExtras("desc", md?.description?.extras)
            dumpExtras("ps", ps?.extras)
        }

        if (!actions.valid(action)) return
        state.value = MediaState(
            available = available,
            denied = denied && !available,
            pkg = pkg,
            title = title,
            artist = artist,
            isPlaying = playing,
            positionMs = position,
            durationMs = duration,
            art = art,
            lyricLines = lines,
        )
    }

    /**
     * 给网易云的会话挂歌词回调。
     *
     * `getActiveSessions` 每次都返回新的 controller 对象，所以不能"每秒挂一次"，
     * 否则回调越积越多；按 session token 判断还是同一个会话就不动。
     */
    private fun bindNetease(ctx: Context, c: MediaController) {
        NeteaseLink.ensure(ctx)
        // 一分钟最多要一次，所以放外面每次刷新调用都没事
        NeteaseLink.attach(c)
        val same = neCtrl != null && neCb != null && runCatching {
            neCtrl?.sessionToken == c.sessionToken
        }.getOrDefault(false)
        if (same) return
        neCb?.let { old -> runCatching { neCtrl?.unregisterCallback(old) } }
        val cb = object : MediaController.Callback() {
            override fun onSessionEvent(event: String, extras: android.os.Bundle?) {
                NeteaseLink.onSessionEvent(event, extras, state.value.positionMs)
            }
        }
        runCatching { c.registerCallback(cb, Handler(Looper.getMainLooper())) }
        neCtrl = c
        neCb = cb
    }

    /** 比对歌名用的规范化：去空白、标点、括号，全小写 */
    private fun normKey(s: String): String = s.lowercase()
        .replace(Regex("\\s+"), "")
        .replace(Regex("[\\-—_()（）\\[\\]【】,.、·'\"!?？！/&+]"), "")

    /**
     * 从元数据里挖一张能用的封面。
     *
     * 顺序不是随便排的：`ALBUM_ART`/`ART` 是标准字段但很多车机 App 不给；
     * `DISPLAY_ICON` 本来是通知栏小图标，酷狗却把真正的方图放在这里（150×150）；
     * 最后才是 URI —— 有的 App 只给 `content://` 或 `file://`，得自己打开读。
     */
    private fun pickBitmap(md: MediaMetadata?): Bitmap? {
        if (md == null) return null
        val bmp = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        val uri = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: md.getString(MediaMetadata.METADATA_KEY_ART_URI)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)

        // 位图太小就先去拿地址上的大图：网易云给的是 320 的位图 + 640 的地址，
        // 在 720 宽的屏上放大 320 一定糊。拿不到再退回小图。
        if (!uri.isNullOrBlank() && (bmp == null || bmp.width < 500)) {
            fetchBitmap(uri)?.let { return capArt(it) }
        }
        if (bmp != null) return capArt(bmp)
        if (!uri.isNullOrBlank()) return capArt(fetchBitmap(uri))
        return null
    }

    /**
     * 封面显示尺寸上限。
     *
     * 唱片最大也就 300dp 上下，720 宽已经给了 2 倍余量；而各家给的封面动辄
     * 1000~1500 见方，全尺寸留着纯属占内存 —— 一张 1500² 的 ARGB 就是 9MB，
     * 桌面进程的原生堆大头正是这么来的。
     * 超过上限才缩放，未超的原样返回，所以看到的画面和以前完全一样。
     */
    private fun capArt(src: Bitmap?): Bitmap? {
        if (src == null) return null
        val w = src.width
        val h = src.height
        if (w <= ART_MAX_PX && h <= ART_MAX_PX) return src
        val k = ART_MAX_PX.toFloat() / (if (w > h) w else h)
        return runCatching {
            Bitmap.createScaledBitmap(
                src, (w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1), true
            )
        }.getOrNull() ?: src
        // 不 recycle 原图：md.getBitmap() 交来的位图归框架管，回收会踩别人的引用。
        // 返回小图后原图没有引用了，交给 GC 就行。
    }

    /** 下载一张图。超时给得很短：拿不到就先用占位色块，不能拖住整页 */
    private fun fetchBitmap(url: String): Bitmap? = runCatching {
        if (url.startsWith("content://") || url.startsWith("file://")) {
            val resolver = appCtx?.contentResolver
            val u = android.net.Uri.parse(url)
            return when {
                url.startsWith("file://") -> BitmapFactory.decodeFile(u.path)
                resolver != null -> resolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it) }
                else -> null
            }
        }
        val raw = url.trim()
        // 应用已关闭明文流量：外部音源（如 QQ 音乐车机版）广播里的旧 http 封面统一尝试走 https
        val safeUrl = when {
            raw.startsWith("https://", ignoreCase = true) -> raw
            raw.startsWith("http://", ignoreCase = true) -> "https://" + raw.substring(7)
            else -> return null
        }
        val uri = runCatching { java.net.URI(safeUrl) }.getOrNull()
        if (uri?.host.isNullOrBlank()) return null
        val conn = URL(safeUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 2500
            conn.readTimeout = 3000
            conn.instanceFollowRedirects = false
            val code = conn.responseCode
            if (code !in 200..299) return null
            val limit = 4 * 1024 * 1024
            val bytes = java.io.ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (bytes.size() + n > limit) return null
                    bytes.write(buf, 0, n)
                }
            }
            BitmapFactory.decodeByteArray(bytes.toByteArray(), 0, bytes.size())
        } finally {
            runCatching { conn.disconnect() }
        }
    }.getOrNull()

    private var appCtx: Context? = null

    /** 封面位图最大边长，见 capArt 的说明 */
    private const val ART_MAX_PX = 720

    /**
     * 把 Bundle 里的每一项打出来（换歌时一次）。
     *
     * 各家把歌词/封面塞在什么 key 上完全没标准，靠猜不如直接看 —— 这行日志就是
     * 适配新播放器时的探针，平时只在换歌时输出一次，不会刷屏。
     */
    /**
     * 把 MediaMetadata 的每个 key 和数据类型打出来（换歌时一次）。
     *
     * 各家把歌词/封面塞在什么 key 上完全没标准，靠猜不如直接看 —— 这行日志就是
     * 适配新播放器时的探针，平时只在换歌时输出一次，不会刷屏。
     */
    private fun dumpMeta(md: MediaMetadata?) {
        if (md == null) {
            android.util.Log.i("MediaProbe", "  meta <null>")
            return
        }
        android.util.Log.i("MediaProbe", "  meta keys=${md.keySet()}")
        for (k in md.keySet()) {
            val s = runCatching { md.getString(k) }.getOrNull()
            val bmp = runCatching { md.getBitmap(k) }.getOrNull()
            val n = runCatching { md.getLong(k) }.getOrNull()
            val txt = when {
                bmp != null -> "bitmap ${bmp.width}x${bmp.height}"
                !s.isNullOrBlank() -> s.replace("\n", "\\n").take(120)
                n != null -> n.toString()
                else -> "-"
            }
            android.util.Log.i("MediaProbe", "  meta[$k] = $txt")
        }
    }

    private fun dumpExtras(tag: String, b: android.os.Bundle?) {
        if (b == null) return
        for (k in b.keySet()) {
            val v = runCatching { b.get(k)?.toString() ?: "null" }.getOrElse { "<err>" }
            android.util.Log.i("MediaProbe", "  $tag.$k = ${v.take(160)}")
        }
    }

    /** 上次打诊断日志时的曲目指纹 */
    private var lastLogKey = ""

    /** 记录一下 applicationContext，封面走 content:// 时需要 */
    fun attach(ctx: Context) {
        appCtx = ctx.applicationContext
    }

    /** 各家塞歌词的 key，按可能性排，全试一遍 */
    private val LYRICS_KEYS = listOf(
        // 网易云官方 mediacontrollersdk 读的就是这个（j.java:238）
        "android.media.metadata.LYRIC",
        "android.media.metadata.LYRICS",
        "android.media.metadata.lyrics",
        "lyrics",
        "lyric",
        "LYRIC",
        "kugou.lyric",
        "qqmusic.lyric",
    )

    private fun extrasLyric(md: MediaMetadata?): String? = runCatching {
        md?.description?.extras?.let { ex ->
            LYRICS_KEYS.firstNotNullOfOrNull { k ->
                ex.getString(k)?.takeIf { it.isNotBlank() }
            }
        }
    }.getOrNull()

    /**
     * 解析 LRC —— 实现在 [Lrc]，这里保留入口只是为了让各处调用少写一个 import。
     * 一行里可能有多个时间标签（副歌重复），全都会展开。
     */
    private fun parseLrc(raw: String): List<LyricLine> = Lrc.parse(raw)

    /**
     * U 盘那首歌的歌词。
     *
     * 优先同目录同名 `.lrc`（拷歌的时候顺手带上最准），没有再按"歌名 + 歌手"
     * 走联网那套 —— 和本地播放器一样，谁的词都不给时界面才承认"没有歌词"。
     */
    private fun usbLyric(
        ctx: Context,
        t: com.example.carlauncher.music.UsbTrack,
        retry: Boolean = false
    ): List<LyricLine> {
        runCatching {
            val side = java.io.File(t.path.substringBeforeLast('.') + ".lrc")
            if (side.isFile && side.canRead()) {
                val txt = side.readText()
                if (txt.isNotBlank()) {
                    val p = parseLrc(txt)
                    if (p.isNotEmpty()) return p
                }
            }
        }
        return NetLyric.get(ctx, t.title, t.artist, t.durationMs, force = retry)
    }

    /**
     * 歌词整体平移。UI 那边一句一句按 positionMs 比对，所以挪 at 就等于挪时间轴。
     * 偏移值来自设置（外观 → 歌词 → 偏移），单位毫秒，正数表示词要提前出。
     */
    private fun applyOffset(ctx: Context, lines: List<LyricLine>): List<LyricLine> {
        if (lines.isEmpty()) return lines
        val off = Prefs.lyricOffsetMs(ctx)
        if (off == 0) return lines
        return lines.map { it.copy(at = (it.at - off).coerceAtLeast(0L)) }
    }

    /**
     * 播放控制。
     *
     * 优先用系统会话（各家的上一首/下一首都走它，行为最标准）；
     * QQ 音乐如果没有注册会话（部分车机版就是不给），退到它自己的广播命令。
     */
    fun toggle(ctx: Context) {
        userAction()
        // U 盘接管时，控制的是自己的播放器，不是系统会话
        if (com.example.carlauncher.music.UsbPlayer.state.value.active) {
            com.example.carlauncher.music.UsbPlayer.toggle(ctx)
            quick.launch { kotlinx.coroutines.delay(120); doRefresh(ctx) }
            return
        }
        val next = !state.value.isPlaying
        // 先改本地状态：命令是一次 binder 往返，等轮询回来才变的话，
        // 按钮图标和唱臂要慢半拍才动，手指已经抬起来了
        state.value = state.value.copy(isPlaying = next)
        pendingPlaying = next
        pendingUntil = SystemClock.elapsedRealtime() + 900L

        val c = ctrl
        if (c != null) {
            runCatching {
                if (!next) {
                    c.transportControls.pause()
                } else {
                    c.transportControls.play()
                }
            }
        } else {
            systemKey(ctx, if (next) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE)
        }
        // 不要立刻全量刷新 —— 那时候播放器多半还没改状态，刷回来还是旧的。
        // 等一小会儿再拉，比干等到下一秒的轮询快得多。
        quick.launch {
            kotlinx.coroutines.delay(140)
            doRefresh(ctx)
        }
        // 兜底：命令没生效（比如会话已经死了），900ms 后按真实状态纠正
        quick.launch {
            kotlinx.coroutines.delay(950)
            doRefresh(ctx)
        }
    }

    // 无通知使用权时仍可控制当前系统音源。QQ 车机版不同版本对私有命令号的解释不同，
    // 暂停可能变成切歌。只发一次明确的系统按键，不追加私有广播或播放/暂停切换键。
    private fun systemKey(ctx: Context, key: Int): Boolean {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return false
        return runCatching {
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, key, 0))
            true
        }.getOrDefault(false)
    }

    /** 不使用界面乐观状态确认语音命令。null 表示该会话无法确认。 */
    fun actualPlaying(pkg: String, since: Long = 0L): Boolean? {
        val usb = com.example.carlauncher.music.UsbPlayer.state.value
        if (usb.active) return if (pkg == com.example.carlauncher.music.UsbPlayer.PKG) usb.playing else null
        val controller = ctrl
        if (controller == null) {
            if (pkg != QQMusicCarLink.PKG) return null
            return QQMusicCarLink.snap.value?.takeIf {
                it.playbackAt > 0 && it.playbackAt >= since &&
                    SystemClock.elapsedRealtime() - it.playbackAt in 0L..2000L
            }?.playing
        }
        if (controller.packageName != pkg) return null
        return when (runCatching { controller.playbackState?.state }.getOrNull()) {
            PlaybackState.STATE_PLAYING -> true
            PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED -> false
            else -> null
        }
    }

    fun pause(ctx: Context): Boolean {
        userAction()
        if (com.example.carlauncher.music.UsbPlayer.state.value.active) {
            com.example.carlauncher.music.UsbPlayer.forgetNavPause()
            com.example.carlauncher.music.UsbPlayer.pauseForOther()
            quick.launch { kotlinx.coroutines.delay(120); doRefresh(ctx) }
            return true
        }
        return requestPlayback(ctx, play = false)
    }

    /** 语音明确要求继续播放：幂等播放，只恢复当前音源，不拉起新界面。 */
    fun play(ctx: Context): Boolean {
        userAction()
        if (com.example.carlauncher.music.UsbPlayer.state.value.active) {
            if (!com.example.carlauncher.music.UsbPlayer.state.value.playing) {
                com.example.carlauncher.music.UsbPlayer.toggle(ctx)
            }
            quick.launch { kotlinx.coroutines.delay(120); doRefresh(ctx) }
            return true
        }
        return requestPlayback(ctx, play = true)
    }

    private fun requestPlayback(ctx: Context, play: Boolean): Boolean {
        pendingUntil = 0L
        val c = ctrl
        val sent = if (c != null) runCatching {
            if (play) c.transportControls.play() else c.transportControls.pause()
        }.isSuccess else systemKey(ctx, if (play) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE)
        if (sent) {
            quick.launch { kotlinx.coroutines.delay(140); doRefresh(ctx) }
            quick.launch { kotlinx.coroutines.delay(950); doRefresh(ctx) }
        }
        return sent
    }

    fun next(ctx: Context) {
        userAction()
        if (com.example.carlauncher.music.UsbPlayer.state.value.active) {
            com.example.carlauncher.music.UsbPlayer.next(ctx)
            quick.launch { kotlinx.coroutines.delay(150); doRefresh(ctx) }
            return
        }
        val c = ctrl
        if (c != null) {
            runCatching { c.transportControls.skipToNext() }
        } else {
            systemKey(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
        }
        refreshAsync(ctx)
    }

    fun prev(ctx: Context) {
        userAction()
        if (com.example.carlauncher.music.UsbPlayer.state.value.active) {
            com.example.carlauncher.music.UsbPlayer.prev(ctx)
            quick.launch { kotlinx.coroutines.delay(150); doRefresh(ctx) }
            return
        }
        val c = ctrl
        if (c != null) {
            runCatching { c.transportControls.skipToPrevious() }
        } else {
            systemKey(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
        refreshAsync(ctx)
    }

    /**
     * 拖进度条：跳到指定毫秒。
     *
     * 先把本地位置改掉再发命令 —— seekTo 是一次 binder 往返，等它回来才动游标的话，
     * 手指松开到画面跟上之间会有一段空档，看着像"没接住"。下一秒的 refresh 会用
     * 会话里的真实位置覆盖掉这个乐观值。
     */
    fun seek(ctx: Context, ms: Long) {
        if (com.example.carlauncher.music.UsbPlayer.state.value.active) {
            com.example.carlauncher.music.UsbPlayer.seek(ctx, ms)
            quick.launch { kotlinx.coroutines.delay(120); doRefresh(ctx) }
            return
        }
        val d = state.value.durationMs
        val target = if (d > 0) ms.coerceIn(0L, d) else ms.coerceAtLeast(0L)
        ctrl?.let { c -> runCatching { c.transportControls.seekTo(target) } }
        state.value = state.value.copy(positionMs = target)
        refreshAsync(ctx)
    }
}
