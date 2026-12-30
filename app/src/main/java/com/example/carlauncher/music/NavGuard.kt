package com.example.carlauncher.music

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.util.RootShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 导航播报时把音乐压下去 —— 不管当前放的是 U 盘、QQ、酷狗还是别的什么。
 *
 * 为什么不能只改自己的播放器：别的音源的声音不归我们管，改 `AudioManager`
 * 的流音量又会把导航自己的音量一起压下去（导航语音也走 STREAM_MUSIC），
 * 等于白压。真正管用的是"**替导航问系统要一次带 duck 的焦点**"：
 *
 * - 我们发一个 `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` 的请求，系统会把这件
 *   事记成"现在有个请求方只要别人小声点"，`PlaybackActivityMonitor` 随即
 *   把**除了请求方以外**所有在出声的播放器自动压下去（dumpsys audio 里的
 *   `ducked players piids` 就是它），播报结束我们放弃焦点，音量自动回来；
 * - 因此第三方音乐 App 不需要做任何适配，压在它们自己的 AudioTrack 上；
 * - 导航自己没有申请焦点时（这台车上的高德就是这样，焦点日志里一条都没有），
 *   它不受影响，语音照常清楚。
 *
 * 前提是得知道"导航正在播报"。没有哪个公开 API 能问出来，这台机器上 root 是
 * 现成的，就用 root 每 700ms 看一眼 `dumpsys audio` 里 `players:` 段：
 * 有导航包 uid 的播放器处于 `state:started`，就当它在说话。
 *
 * 三条保命的边界：
 * 1. **导航自己占着焦点时不动手** —— 那说明它自己申请过 duck/独占，系统已经
 *    处理过了；我们再插一脚会把它挤出焦点栈，语音可能直接断。
 * 2. **只在有音乐在放时才看、才压** —— 没声音可压的时候不做无谓的轮询。
 * 3. **连续 15 秒都"在播报"就当它是常驻播放器**（高德有些版本会一直挂着一个
 *    started 的轨），停止联动并冷却 30 秒，避免整趟路音乐都是小声的。
 */
object NavGuard {

    private const val TAG = "NavGuard"

    /**
     * 采样间隔。每次采样都是一条 `su -c dumpsys audio`：车机上单次 fork + su
     * 就要 100–200ms CPU，700ms 一轮等于常驻半个核 —— 实测 `app_process`
     * 一直是 CPU 榜前几名，这正是"什么都没干也觉得卡"的来源之一。
     * 导航一句话通常三五秒，1500ms 采样足够接住开头（最多晚一拍压低音量）。
     */
    private const val POLL_MS = 1500L

    /** 什么都没在放时的粗采样间隔 */
    private const val IDLE_MS = 3000L

    /** 播报结束后再多压一小会儿，句与句之间不要来回抬 */
    private const val TAIL_MS = 600L

    /** 一直 started 超过这个时长，判定为常驻播放器而不是真的在说话 */
    private const val MAX_SPEECH_MS = 15_000L

    /** 判定成常驻播放器后，冷却多久再重新认它 */
    private const val COOLDOWN_MS = 30_000L

    /** 压到几成。导航语音在这台车上本来就偏小，压太狠会听不见节奏 */
    const val DUCK_VOLUME = 0.15f

    private val NAV_PKGS = setOf(
        "com.autonavi.amapauto",     // 高德车机版
        "com.autonavi.amapautp",     // 高德车机版渠道包
        "com.autonavi.amapauto.car",
        "com.baidu.naviauto",        // 百度地图车机版
        "com.baidu.BaiduMap",
        "com.tencent.map",
        "com.tencent.wecarnavi",     // 腾讯随行
        "com.mapbar.android.mapbarcar"
    )

    /** 这个包是不是导航。暂停兜底要"只留导航"，靠它把导航摘出去 */
    fun isNavPkg(pkg: String): Boolean = pkg in NAV_PKGS

    /** 界面上"导航联动"那一行的状态，设置页读它 */
    val status = MutableStateFlow(NavDuckStatus())

    data class NavDuckStatus(
        /** on=开着；off=用户关了；noRoot=没 root 且拿不到回调，检测不了 */
        val state: String = "init",
        val note: String = "还没开始检测",
        val speaking: Boolean = false,
        val ducked: Boolean = false
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Volatile
    private var appCtx: Context? = null
    @Volatile
    private var am: AudioManager? = null
    @Volatile
    private var navUids: Set<Int> = emptySet()

    /** 当前是否因为我们而压着 */
    @Volatile
    private var ducking = false

    private var proxy: AudioFocusRequest? = null

    /** 暂停兜底用的那份请求（GAIN_TRANSIENT），和压低那份分开存 */
    private var pauseProxy: AudioFocusRequest? = null

    /** 这一次真正发出去的请求，放开时按它来放，不要放错 */
    private var activeReq: AudioFocusRequest? = null

    /** 上一次真的检测到"在播报"的时刻 */
    @Volatile
    private var lastSpeechAt = 0L

    /** 连续 started 的起点，用来识别常驻播放器 */
    private var speechSince = 0L
    private var cooldownUntil = 0L

    /** 调试压低的截止时刻。窗口内不允许别的分支把它放开，否则测不出东西 */
    @Volatile
    private var debugUntil = 0L

    /** 压之前音乐是不是真在放。只有"本来有声音"才值得做通道回切 */
    @Volatile
    private var musicWasPlaying = false

    /** 压之前的音频模式。有的导航会把 mode 设成 MODE_NAVIGATION 就不还了 */
    @Volatile
    private var prevMode = AudioManager.MODE_NORMAL

    /** 通道回切的延时任务，一次只留一个 */
    private var routeFixJob: Job? = null

    /** 只在第一次失败时打一行日志，别刷屏 */
    private var loggedNoRoot = false

    // ---------------- 对外 ----------------

    fun install(ctx: Context) {
        appCtx = ctx.applicationContext
        am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (job != null) return
        resolveNavUids(ctx)
        job = scope.launch { loop() }
    }

    fun stop() {
        job?.cancel()
        job = null
        duckOff("stop")
    }

    /**
     * 调试用：假装导航播报 [ms] 毫秒。
     * 装机后拿 `am start ... --ez navtest true` 触发，看 focus 栈和 duct 列表。
     */
    fun debugDuck(ms: Long) {
        debugUntil = System.currentTimeMillis() + ms + 300
        scope.launch {
            duckOn("debug")
            delay(ms)
            duckOff("debug 结束")
        }
    }

    /**
     * 调试用：强制走一次通道回切。
     * `am start ... --ez routefixtest true`，看日志里有没有"执行通道回切"。
     */
    fun debugRouteFix() {
        musicWasPlaying = true
        scheduleRouteFix("debug")
    }

    // ---------------- 检测 ----------------

    private fun resolveNavUids(ctx: Context) {
        val pm = ctx.packageManager
        val uids = mutableSetOf<Int>()
        for (p in NAV_PKGS) {
            runCatching {
                uids += pm.getApplicationInfo(p, 0).uid
            }
        }
        navUids = uids
        if (uids.isEmpty()) Log.i(TAG, "没有可识别的导航包，导航联动不会生效")
    }

    /**
     * 检测只走 root 这一条路。
     *
     * 试过 `AudioManager.registerAudioPlaybackCallback`：普通应用能注册上，但
     * `AudioPlaybackConfiguration` 里能判断"在不在放"的 `isActive()/playerState`
     * 都是 @SystemApi，编译期就调不到；只靠 `audioAttributes` 又分不清"正在播报"
     * 和"播报完还挂着的轨迹"。与其做一个半瞎的检测，不如老实每 700ms 读一次
     * `dumpsys audio`（本身 40ms，开销主要在起 su，而且只在真有音乐时才跑）。
     */
    private data class Sample(
        val speaking: Boolean,
        val navInFocus: Boolean,
        val otherDucked: Boolean,
        /** 有没有任何一个播放器在出声（导航、音乐、系统提示音都算） */
        val anyStarted: Boolean
    )

    private fun sampleByRoot(): Sample? {
        // 走常驻 shell：一次几毫秒。以前每次 exec 都要 fork 一个 su 再 fork 一个 sh
        // （实测 100~200ms 的纯进程开销），1.5 秒一次，是整个桌面最规律的 CPU 尖峰。
        // execFast 内部拿不到常驻通道时会自动退回原来的 exec，行为不变。
        val out = RootShell.execFast("dumpsys audio", 1000) ?: return null
        var speaking = false
        var navInFocus = false
        var otherDucked = false
        var anyStarted = false

        val lines = out.lines()
        for (l in lines) {
            if (!l.contains("state:started")) continue
            anyStarted = true
            val uid = UID_RE.find(l)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (uid in navUids) speaking = true
        }

        val start = lines.indexOfFirst { it.contains("Audio Focus stack entries") }
        if (start >= 0) {
            var seen = 0
            for (i in start + 1 until lines.size) {
                val l = lines[i]
                if (l.isBlank()) {
                    if (seen > 0) break else continue
                }
                val pkg = PACK_RE.find(l)?.groupValues?.get(1) ?: continue
                seen++
                if (pkg in NAV_PKGS) navInFocus = true
                if (pkg !in NAV_PKGS && l.contains("loss: LOSS_TRANSIENT_CAN_DUCK")) otherDucked = true
                if (seen >= 8) break
            }
        }
        return Sample(speaking, navInFocus, otherDucked, anyStarted)
    }

    private suspend fun loop() {
        while (true) {
            val ctx = appCtx
            if (ctx == null) {
                delay(2000)
                continue
            }
            if (!Prefs.navDuck(ctx)) {
                duckOff("用户关掉了导航联动")
                status.value = status.value.copy(state = "off", note = "已关闭", speaking = false)
                // 关了以后这里只是空转，没必要 2 秒醒一次
                delay(5000)
                continue
            }

            val now = System.currentTimeMillis()
            if (now < cooldownUntil) {
                duckOff("冷却中")
                delay(1000)
                continue
            }
            // 未授权 root 的设备不要由后台轮询主动弹 su；只保留标准音频焦点回调
            if (!RootShell.isKnownRooted()) {
                if (!loggedNoRoot) {
                    loggedNoRoot = true
                    Log.i(TAG, "未启用 root，导航联动仅使用系统焦点回调")
                }
                status.value = status.value.copy(
                    state = "noRoot",
                    note = "标准模式仅使用焦点回调；需要高级联动时再授权 root"
                )
                delay(8000)
                continue
            }

            val s = sampleByRoot()
            if (s == null) {
                if (!loggedNoRoot) {
                    loggedNoRoot = true
                    Log.w(TAG, "读不到 dumpsys audio（没 root？），导航联动只能靠焦点回调")
                }
                status.value = status.value.copy(state = "noRoot", note = "读不到音频状态，需要 root")
                delay(3000)
                continue
            }

            onSample(s.speaking, s.navInFocus, via = "root")

            // 有东西在出声就细看（导航一句话就三五秒，别漏开头）；
            // 静悄悄的时候只看个大概，省掉大部分 dumpsys
            val busy = s.anyStarted ||
                UsbPlayer.state.value.playing || MediaRepo.state.value.isPlaying
            delay(if (busy) POLL_MS else IDLE_MS)
        }
    }

    /** 一次采样结果统一从这里落到动作上 */
    private fun onSample(speaking: Boolean, navInFocus: Boolean, via: String) {
        val now = System.currentTimeMillis()
        if (speaking) {
            lastSpeechAt = now
            if (speechSince == 0L) speechSince = now
            val tooLong = now - speechSince > MAX_SPEECH_MS
            when {
                tooLong -> {
                    // 一直 started：多半导航挂了个常驻播放器，别再压了
                    cooldownUntil = now + COOLDOWN_MS
                    speechSince = 0L
                    duckOff("持续过久，当常驻播放器")
                    Log.i(TAG, "连续 started 超过 ${MAX_SPEECH_MS}ms，暂停联动 ${COOLDOWN_MS}ms")
                }
                navInFocus -> duckOff("导航自己占着焦点")
                else -> duckOn("导航播报($via)")
            }
        } else {
            if (speechSince != 0L) speechSince = 0L
            if (ducking && now - lastSpeechAt > TAIL_MS) duckOff("播报结束")
        }
        status.value = status.value.copy(
            state = "on",
            note = "root 采样",
            speaking = speaking,
            ducked = ducking
        )
    }

    // ---------------- 压制 ----------------

    private fun duckOn(reason: String) {
        if (ducking) return
        val mgr = am ?: return
        val ctx = appCtx
        val pauseMode = ctx != null && Prefs.navPause(ctx)

        ducking = true
        // 这两件事必须在"暂停兜底"动手之前记，否则记到的是已经被按停的状态
        musicWasPlaying = UsbPlayer.state.value.playing || MediaRepo.state.value.isPlaying
        prevMode = runCatching { am?.mode ?: AudioManager.MODE_NORMAL }
            .getOrDefault(AudioManager.MODE_NORMAL)

        // 压低走 MAY_DUCK（让别人小声）；兜底走 GAIN_TRANSIENT（让别的播放器按规矩
        // 自己暂停）。后者才是真正"一定有效"的那条 —— 只要 App 守焦点，它就得停。
        val req = if (pauseMode) {
            pauseProxy ?: buildProxy(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .also { pauseProxy = it }
        } else {
            proxy ?: buildProxy(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .also { proxy = it }
        }
        activeReq = req
        val r = runCatching { mgr.requestAudioFocus(req) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        Log.i(
            TAG,
            "压下去（$reason）模式=${if (pauseMode) "暂停兜底" else "压低"}" +
                "焦点=${if (r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) "granted" else "failed"}"
        )

        if (pauseMode) {
            // 自己家的播放器同 uid，系统不会给它发 LOSS，只能自己停
            UsbPlayer.pauseByNav()
            // 注册了会话的 App 再补一刀（有的 App 有会话却不守焦点）
            ctx?.let { MediaRepo.pauseOthersForNav(it) }
        } else {
            // 压低模式下自家 U 盘也只能自己压
            UsbPlayer.setExternalDuck(true)
        }
    }

    private fun buildProxy(gain: Int): AudioFocusRequest =
        AudioFocusRequest.Builder(gain)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener(proxyListener, Handler(Looper.getMainLooper()))
            .build()

    private fun duckOff(reason: String) {
        if (!ducking) return
        if (System.currentTimeMillis() < debugUntil) return
        ducking = false
        UsbPlayer.setExternalDuck(false)
        UsbPlayer.resumeByNav()
        appCtx?.let { MediaRepo.resumePausedByNav(it) }
        val mgr = am ?: return
        runCatching { activeReq?.let { mgr.abandonAudioFocusRequest(it) } }
        activeReq = null
        Log.i(TAG, "放开（$reason）")
        scheduleRouteFix(reason)
    }

    /**
     * 通道回切 —— 对应嘟嘟桌面的"导航声道修复"。
     *
     * 现象：播报结束后焦点放开了，系统里却一点声音都没有（`isMusicActive` 还是
     * false），要等切一次 App 或来回按暂停才恢复。原因是音频通路/焦点栈被导航
     * 那次请求留在了别的状态（这台 ROM 上 `PlaybackActivityMonitor` 的 duck 本来
     * 就不生效，更容易卡）。做法是等 1.2 秒确认真的没声音，再按三步复位：
     *
     * 1. 把 `AudioManager.mode` 还原成压之前的模式；
     * 2. 拿一次 `GAIN` 立刻放开 —— 逼系统把焦点栈重算一遍，把残留的 duck/静音清掉；
     * 3. 把停着的那一路推回播放。
     *
     * 只在"压之前确实有音乐在放"时才做，用户自己暂停着的歌不会被偷偷播起来。
     */
    private fun scheduleRouteFix(reason: String) {
        val ctx = appCtx ?: return
        if (!Prefs.navRouteFix(ctx)) return
        if (!musicWasPlaying) return
        routeFixJob?.cancel()
        routeFixJob = scope.launch {
            delay(1200)
            val mgr = am ?: return@launch
            if (runCatching { mgr.isMusicActive }.getOrDefault(false)) {
                musicWasPlaying = false
                return@launch
            }
            Log.i(TAG, "播报结束后仍没有声音，执行通道回切（$reason）")
            runCatching { mgr.mode = prevMode }
            runCatching {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setOnAudioFocusChangeListener({ }, Handler(Looper.getMainLooper()))
                    .build()
                mgr.requestAudioFocus(req)
                mgr.abandonAudioFocusRequest(req)
            }
            MediaRepo.recoverPlayback(ctx)
            musicWasPlaying = false
        }
    }

    /**
     * 我们只是个"代导航申请 duck"的中间人，自己不出声。焦点被别人拿走就说明
     * 有更强的请求（导航独占、来电、用户手动播放）进来了 —— 立刻收手，别跟它抢。
     */
    private val proxyListener = AudioManager.OnAudioFocusChangeListener { f ->
        if (f == AudioManager.AUDIOFOCUS_LOSS || f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (ducking) {
                ducking = false
                activeReq = null
                UsbPlayer.setExternalDuck(false)
                // 焦点被别人拿走了（来电、导航独占）：这时候绝不能把音乐放起来，
                // 只把"我们按过暂停"的标记清掉，免得下次播报结束莫名其妙自己响
                UsbPlayer.forgetNavPause()
                Log.i(TAG, "代理焦点被拿走（$f），自动收手")
            }
        }
    }

    private val UID_RE = Regex("u/pid:(\\d+)/")
    private val PACK_RE = Regex("-- pack: (\\S+) --")
}
