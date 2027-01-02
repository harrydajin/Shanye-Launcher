package com.shanoye.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 常驻唤醒词监听服务。
 *
 * 只在亮屏时跑（桌面发 [VoiceBridge.ACTION_SCREEN_ON] 拉起，[ACTION_SCREEN_OFF] 停止），
 * 灭屏释放麦克风。使用随包提供的 sherpa-onnx 关键词模型，不需要云端授权或联网校时。
 * 命中后：
 *   1. [VoiceBridge.sendWake] 通知桌面弹出麦克风浮层；
 *   2. 直接进入一轮正常收音（复用 ListenService），识别文字原样回传桌面。
 *
 * 唤醒监听和正式收音不会同时占麦：命中后先停 KWS 再生效一轮收音。
 */
class WakeService : Service() {

    enum class WakePhase { STOPPED, STARTING, READY, AUTH_FAILED }
    enum class WakeEngine { NONE, SHERPA }
    data class WakeUi(
        val phase: WakePhase,
        val detail: String,
        val engine: WakeEngine = WakeEngine.NONE
    )

    private val chId = "voice_wake"

    /** 服务还活着才允许会话结束后重挂 KWS，避免灭屏后把麦克风又拉起来 */
    @Volatile
    private var alive = true
    private val serviceToken = android.os.Binder()

    /** 当前唤醒引擎状态：桌面状态卡、通知栏、语音设置页都从这里取 */
    @Volatile
    private var ui = WakeUi(WakePhase.STOPPED, "")

    private val mainHandler = Handler(Looper.getMainLooper())
    private var foregroundPosted = false
    private var lastToastKey: String? = null

    private val wakeRetryTask = Runnable {
        if (!alive) return@Runnable
        Log.i(TAG, "自动重试初始化唤醒引擎")
        startWake()
    }

    /** 唤醒词存放在语音 APK 自己的偏好里，桌面没下发时也能独立工作 */
    private var prefs: android.content.SharedPreferences? = null

    /** 保活和亮屏同时触发时只允许一个启动任务。 */
    private val wakeLock = Any()
    private val wakeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "wake-start").apply { isDaemon = true }
    }
    @Volatile private var startGeneration = 0
    private var startPending = false

    /** 用户取消/收起语音时，无论当前处于应答、处理还是播报阶段都立刻收尾 */
    private val stopRx = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, i: Intent?) {
            if (i?.action == "com.shanoye.voice.NAV_LISTEN") {
                // 仅响应已签名桌面的即时点按。服务未启用时不自行启动，也不申请新权限。
                val age = android.os.SystemClock.elapsedRealtime() - i.getLongExtra("requestedAt", -5000L)
                if (!alive || age !in 0L..2500L || Dialog.isActive() || VoiceEngine.isListening() ||
                    checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED ||
                    getSystemService(android.os.PowerManager::class.java)?.isInteractive != true) return
                Dialog.resumeSelection(this@WakeService) { if (alive) startWake() }
                return
            }
            if (i?.action != VoiceBridge.ACTION_STOP) return
            Log.i(TAG, "收到取消广播，停止应答/播报并收尾会话")
            // 先把唤醒引擎与播报插话监听都收掉，再让会话收尾重新挂回待命唤醒
            stopEngines()
            runCatching { Speaker.stop() }
            VoiceOutputDuck.clear("取消会话")
            if (Dialog.isActive()) Dialog.finish() else startWake()
            PluginReport.standby(this@WakeService, currentWord())
        }
    }

    /** 播报中唤醒插话监听状态：active 表示本轮播报希望监听，running 表示 离线唤醒 已实际拉起 */
    @Volatile
    private var bargeInActive = false
    @Volatile
    private var bargeInRunning = false
    private var handedOff = 0
    private var claimed = false

    private fun clearCapture() {
        val previous = SherpaWake.interrupt
        SherpaWake.interrupt = null
        handedOff = 0
        claimed = false
        previous?.close()
        if (previous != null) Log.i(TAG, "插话检测结束 " + previous.stats)
    }

    override fun onCreate() {
        super.onCreate()
        // 首次启动不一定经过设置页：由后台服务补一次扫描，确保之后打开设置页能出现“系统语音”页
        SystemVoiceController.scanOnStartup(this)
        prefs = getSharedPreferences("voice_prefs", Context.MODE_PRIVATE)
        val f = IntentFilter(VoiceBridge.ACTION_STOP).apply { addAction("com.shanoye.voice.NAV_LISTEN") }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(stopRx, f, VoiceBridge.PERM_IPC, null, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(stopRx, f, VoiceBridge.PERM_IPC, null)
        }
        alive = true
        instance = this
        ui = WakeUi(WakePhase.STARTING, "正在准备唤醒引擎…", WakeEngine.NONE)
        // 插件协议 v1：把"语音状态"卡也挂上，桌面能看见待命/识别中/等待校时
        PluginReport.register(this)
        PluginReport.standby(this, currentWord())
        // 唤醒应答提前 prepare 好，命中时直接 start，避免几百毫秒的起播等待
        Speaker.preload(applicationContext, KEY_WAKE)
        // 提前在后台加载本地流式识别模型（冷加载约 8 秒），避免第一次唤醒后等模型而漏掉前几个字
        Thread({
            ModelDownloader.awaitPrimary()
            if (SherpaAsr.isModelReady(applicationContext)) {
                val t0 = System.currentTimeMillis()
                val r = SherpaAsr.ensureModel(applicationContext)
                Log.i(TAG, "本地流式识别模型预热${if (r != null) "完成" else "失败"} ${System.currentTimeMillis() - t0}ms")
            }
        }, "sherpa-asr-warmup").apply { isDaemon = true }.start()
    }

    private fun setUi(phase: WakePhase, detail: String, engine: WakeEngine = WakeEngine.NONE) {
        val next = WakeUi(phase, detail, engine)
        if (ui == next) return
        ui = next
        if (phase == WakePhase.READY) lastToastKey = null
        runCatching { updateForegroundNotice() }
        runCatching { PluginReport.standby(this, currentWord()) }
        if (phase == WakePhase.AUTH_FAILED) {
            val key = "$phase|$detail"
            if (lastToastKey != key) {
                lastToastKey = key
                mainHandler.post {
                    if (!alive) return@post
                    val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                    if (pm?.isInteractive == false) return@post
                    Toast.makeText(applicationContext, detail, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun scheduleWakeRetry(delayMs: Long) {
        mainHandler.removeCallbacks(wakeRetryTask)
        mainHandler.postDelayed(wakeRetryTask, delayMs)
    }

    // Keep the recorder alive during reconnects, but never announce a non-listening channel.
    private val checkDetector = Runnable { if (alive) startWake() }
    private fun reportDetector() {
        mainHandler.removeCallbacks(checkDetector)
        if (SherpaWake.ready()) markReady()
        else setUi(WakePhase.STARTING, WakeProvider.status())
        // Recorder can be closed by another audio client, even with a loaded local model.
        mainHandler.postDelayed(checkDetector, if (SherpaWake.ready()) 3000L else 500L)
    }

    private fun markReady(engine: WakeEngine = WakeEngine.SHERPA, detail: String = "") {
        mainHandler.removeCallbacks(wakeRetryTask)
        lastToastKey = null
        if (ui.phase != WakePhase.READY || ui.engine != engine || ui.detail != detail) {
            Log.i(TAG, "唤醒就绪 engine=$engine uptimeMs=${android.os.SystemClock.elapsedRealtime()}")
            setUi(WakePhase.READY, detail, engine)
        }
    }

    private fun currentWord(): String = VoiceBridge.wakeWord(this)

    private fun currentEngine(): String =
        VoiceBridge.normalizeEngine(prefs?.getString(KEY_AEC_PREF, null))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotice()
        when (intent?.action) {
            VoiceBridge.ACTION_SCREEN_ON -> {
                // 桌面拉起时会把当前唤醒词带过来；没带就沿用上次存下的
                val w = intent.getStringExtra(VoiceBridge.EXTRA_WAKE_WORD)
                if (!w.isNullOrBlank() && !prefs!!.contains(KEY_WORD_PREF)) {
                    prefs!!.edit().putString(KEY_WORD_PREF, w.trim()).apply()
                    Log.i(TAG, "唤醒词下发：$w")
                    startForegroundNotice()   // 通知文案里带着唤醒词，跟着刷一下
                }
                startWake()
            }
            VoiceBridge.ACTION_SCREEN_OFF -> {
                stopEngines()
                stopSelf()
            }
            ACTION_RETRY -> {
                Log.i(TAG, "手动重试初始化唤醒引擎")
                startWake()
            }
            VoiceBridge.ACTION_AEC_REF -> {
                // 由双声道输入直接提供回采参考。
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun inputInUse() = Dialog.isActive() || bargeInActive || ListenService.handoff.busy ||
        VoiceEngine.isListening() || com.shanoye.voice.net.RelayIat.isBusy()

    private fun startWake() {
        if (!alive) return
        val word = currentWord()
        // Dialog、插话和正式收音各自在最后释放时通知。取消广播到达时可能仍在释放录音设备。
        if (inputInUse()) {
            if (!Dialog.isActive() && !bargeInActive && ListenService.handoff.busy)
                setUi(WakePhase.STARTING, "正在恢复唤醒监听")
            Log.i(TAG, "收音/会话/播报插话监听进行中，暂缓挂唤醒监听")
            return
        }
        if (SherpaWake.matches(this, word, currentEngine())) {
            reportDetector()
            return
        }
        val gen: Int
        synchronized(wakeLock) {
            if (!alive) return
            if (startPending) return
            startPending = true
            startGeneration++
            gen = startGeneration
        }
        wakeExecutor.execute {
            runCatching { startWakeBlocking(gen, word) }
                .onFailure { Log.w(TAG, "启动唤醒监听失败", it) }
            synchronized(wakeLock) {
                if (gen == startGeneration) startPending = false
            }
            // A second selection can arrive while the recorder is being opened.
            if (alive && gen == startGeneration && SherpaWake.isRunning() &&
                !SherpaWake.matches(this, currentWord(), currentEngine())) {
                mainHandler.post { if (alive && gen == startGeneration) startWake() }
            }
        }
    }

    private fun startWakeBlocking(gen: Int, word: String) {
        if (!alive || gen != startGeneration || !waitWakeAckPreload(gen)) return
        VoiceEngine.stopWake()
        waitWakeReleased(200L)
        if (!alive || gen != startGeneration || inputInUse()) return
        val ok = runCatching { SherpaWake.start(this, word) { onSherpaHit(gen) } }
            .onFailure { Log.w(TAG, "启动本地唤醒失败", it) }.getOrDefault(false)
        if (!alive || gen != startGeneration) {
            if (ok) SherpaWake.stop()
            return
        }
        if (ok) reportDetector() else {
            setUi(WakePhase.AUTH_FAILED, "请检查中文唤醒词和麦克风权限，稍后会自动重试")
            scheduleWakeRetry(16_000L)
        }
    }
    private fun onSherpaHit(gen: Int) {
        if (!alive || gen != startGeneration) return
        runCatching { SherpaWake.stop() }
        mainHandler.post {
            if (!alive || gen != startGeneration || inputInUse()) return@post
            onHit(gen)
        }
    }

    /** 先确认唤醒应答已经 prepare 好再开唤醒引擎，避免刚开机/刚播完其它片段时落在 prepare 等待窗口 */
    private fun waitWakeAckPreload(gen: Int): Boolean {
        if (!Speaker.isPreloadReady(KEY_WAKE)) {
            if (!Speaker.has(this, KEY_WAKE)) {
                Log.w(TAG, "唤醒应答音频缺失，跳过预加载检查")
            } else {
                Speaker.preload(applicationContext, KEY_WAKE)
                val deadline = SystemClock.elapsedRealtime() + 1500L
                while (alive && gen == startGeneration &&
                    !Speaker.isPreloadReady(KEY_WAKE) &&
                    SystemClock.elapsedRealtime() < deadline
                ) {
                    runCatching { Thread.sleep(10L) }
                }
            }
        }
        Log.i(TAG, "唤醒应答预加载就绪=${Speaker.isPreloadReady(KEY_WAKE)}")
        return alive && gen == startGeneration
    }

    private fun waitWakeReleased(maxMs: Long) {
        val deadline = android.os.SystemClock.elapsedRealtime() + maxMs
        while (VoiceEngine.isWakeWatching() && android.os.SystemClock.elapsedRealtime() < deadline) {
            runCatching { Thread.sleep(20L) }
        }
    }

    private fun stopEngines() {
        mainHandler.removeCallbacks(checkDetector)
        mainHandler.removeCallbacks(wakeRetryTask)
        synchronized(wakeLock) {
            startGeneration++
            startPending = false
            bargeInActive = false
            bargeInRunning = false
            clearCapture()
        }
        SherpaWake.stop()
        VoiceEngine.stopWake()
    }

    // ---------------- 播报中唤醒插话（AEC） ----------------

    /**
     * 回复实际起播时启用 AEC 插话监听。
     * 播报音频本身就是立体声回采参考（ch0），Speex/云知声 AEC 消掉自己的声音后，
     * 检测到新的人声时沿用同一个录音器，关闭直接插话时仍可用唤醒词。
     */
    private fun startBargeInInternal() {
        if (!alive) return
        val word = currentWord()
        val gen: Int
        synchronized(wakeLock) {
            if (!alive || bargeInActive) return
            bargeInActive = true
            startGeneration++
            startPending = false
            gen = startGeneration
            if (VoiceBridge.directInterrupt(this)) {
                SherpaWake.interrupt = SpeechInterrupt(gen) { onBargeInHit(gen, true) }
            }
        }
        Log.i(TAG, "播报开始，插话监听 direct=" + (SherpaWake.interrupt != null))
        wakeExecutor.execute {
            runCatching { startBargeInBlocking(gen, word) }
                .onFailure { Log.w(TAG, "启动播报中插话监听失败", it) }
        }
    }

    private fun startBargeInBlocking(gen: Int, word: String) {
        if (!alive || gen != startGeneration || !bargeInActive) return
        val engine = currentEngine()
        // 同一时刻只能留一路录音：清掉可能残留的开源兜底与旧 Vosk 线程
        SherpaWake.stop()
        VoiceEngine.stopWake()
        waitWakeReleased(200L)
        if (!alive || gen != startGeneration || !bargeInActive) return
        Log.i(TAG, "播报中启动唤醒插话监听（AEC=$engine）")
        val ok = SherpaWake.start(this, word) { onBargeInHit(gen, false) }
        if (gen != startGeneration || !bargeInActive) return
        if (!ok) {
            Log.w(TAG, "播报中唤醒插话不可用，仍可通过右上角/点击外部打断")
            return
        }
        bargeInRunning = true
        Log.i(TAG, "播报中唤醒插话监听就绪（AEC=$engine word=$word）")
    }

    private fun onBargeInHit(gen: Int, direct: Boolean) {
        // A late result must never cut off the next reply or start a fresh wake session.
        mainHandler.post {
            synchronized(wakeLock) {
                if (!alive || !bargeInActive || startGeneration != gen || handedOff != 0) return@post
                if (direct) {
                    val capture = SherpaWake.interrupt ?: return@post
                    if (capture.id != gen || capture.stream == null) return@post
                    handedOff = gen
                    Log.i(TAG, "检测到近端人声，复用收音 " + capture.stats)
                }
            }
            if (!SpeakService.interruptForBargeIn(if (direct) gen else 0)) {
                stopBargeInInternal()
                return@post
            }
            if (direct) mainHandler.postDelayed({
                // The listening service may fail to start or may be cancelled before claim.
                val abandoned = synchronized(wakeLock) { handedOff == gen && !claimed }
                if (abandoned) {
                    stopBargeInInternal()
                    if (Dialog.isActive()) Dialog.finish()
                }
            }, 2500L)
        }
    }

    private fun claimInterrupt(id: Int): SpeechStream? = synchronized(wakeLock) {
        if (id == 0 || id != handedOff || claimed) return@synchronized null
        SherpaWake.interrupt?.stream?.also { claimed = true }
    }

    private fun stopBargeInInternal() {
        val was: Boolean
        synchronized(wakeLock) {
            was = bargeInActive || bargeInRunning
            bargeInActive = false
            bargeInRunning = false
            clearCapture()
            if (was) startGeneration++
        }
        if (!was) return
        wakeExecutor.execute {
            runCatching { SherpaWake.stop() }
            runCatching { VoiceEngine.stopWake() }
            Log.i(TAG, "播报结束/取消，停止唤醒插话监听")
            // 非连续对话路径（桌面文字、手动点麦克风）没有 ListenService.onDestroy 兜底，
            // 停掉插话监听后必须把常驻唤醒重新挂上，否则下一次喊唤醒词会没反应。
            if (alive && !Dialog.isActive()) startWake()
        }
    }

    private fun onHit(gen: Int) {
        val t0 = SystemClock.elapsedRealtime()
        val wakeUiSent = AtomicBoolean(false)
        val playbackStarted = AtomicBoolean(false)
        fun sendWakeUiOnce(source: String) {
            if (alive && gen == startGeneration && wakeUiSent.compareAndSet(false, true)) {
                Log.i(TAG, "唤醒面板触发来源=$source +${SystemClock.elapsedRealtime() - t0}ms")
                VoiceBridge.sendWake(this@WakeService)
            }
        }
        Log.i(TAG, "唤醒命中，先排播唤醒应答 +${SystemClock.elapsedRealtime() - t0}ms thread=${Thread.currentThread().name}")
        // 0) 音乐暂停不等面板对齐的 200ms：命中后立刻发一条不带 UI 的预暂停广播，
        //    桌面收到后马上按停在播的媒体；面板展开仍由下面的起播回调和语音流统一驱动。
        // 先发额外压低档位，再发唤醒预压低：桌面会等 Equalizer 落轨后和系统 duck 一起压，
// 听感上只有一次降档，不会等应答播完开麦时再补一次猛降。
        VoiceOutputDuck.enable(this@WakeService, VoiceBridge.duckPercent(this@WakeService))
        VoiceBridge.sendWakePre(this@WakeService)
        // 1) 先把应答声排到独立音频线程直接起播：不经过主线程，也不等任何广播/界面工作。
        //    面板广播挂在播放器起播回调上，让展开动画起点与应答起播尽量重合。
        //    注意：语音应答播放期间不要停唤醒引擎/开新录音——实测在这台车机上，
        //    边起播边做输入通道切换会把扬声器输出拖慢 1 秒以上，应答声被吞掉大半。
        runCatching {
            Speaker.speak(
                this@WakeService,
                KEY_WAKE,
                onStart = {
                    playbackStarted.set(true)
                    Log.i(TAG, "应答实际起播回调 +${SystemClock.elapsedRealtime() - t0}ms")
                    // 车机功放/音频通路从 mp.start() 到真正出声还有约 200ms（实测 MuteAmp
                    // 解锁稳定在 240~260ms，面板动画本身约 30~50ms 就可见）。这里把面板
                    // 触发延后到声音即将出来的一刻，让"面板开始展开"和"听到应答"同步，
                    // 而不是面板先打开、声音后到。
                    Handler(Looper.getMainLooper()).postDelayed(
                        { sendWakeUiOnce("播放器起播对齐${WAKE_VISUAL_ALIGN_MS}ms") },
                        WAKE_VISUAL_ALIGN_MS
                    )
                },
                onDone = {
                    // 播报缺失/失败时也要展开面板，正常播放路径已由 onStart 抢先发送。
                    sendWakeUiOnce("播报结束或失败兜底")
                    Log.i(TAG, "应答播放结束 +${SystemClock.elapsedRealtime() - t0}ms")
                    if (alive && gen == startGeneration) {
                        runCatching { wakeExecutor.execute { openMicAfterWake(t0, gen) } }
                            .onFailure { Log.w(TAG, "排入开麦任务失败", it) }
                    }
                }
            )
        }.onFailure {
            Log.w(TAG, "排入唤醒应答失败", it)
            sendWakeUiOnce("播报请求异常")
        }
        // 只在起播回调始终没到时兜底；否则这个定时器会抢在“起播 + 对齐延迟”之前展开。
        Handler(Looper.getMainLooper()).postDelayed(
            {
                if (!playbackStarted.get()) sendWakeUiOnce("起播超时兜底")
            },
            WAKE_PANEL_FALLBACK_MS
        )
        Log.i(TAG, "已投递应答起播 +${SystemClock.elapsedRealtime() - t0}ms")
        // 2) 插件状态和会话照常立即更新，不等待应答播放结束
        PluginReport.wakeHit(this)
        // 会话结束后重新挂回 KWS：KWS 命中时会自己退出循环，不重挂就再也叫不醒
        Dialog.start(this) {
            if (alive) {
                Log.i(TAG, "会话结束，重新挂唤醒词监听")
                startWake()
            }
        }
        Log.i(TAG, "唤醒通知已发出 +${SystemClock.elapsedRealtime() - t0}ms")
    }

    /** 应答播完后再停旧引擎、开麦克风，避免输入通道切换打断正在播的应答声 */
    private fun openMicAfterWake(t0: Long, gen: Int) {
        if (!alive || gen != startGeneration || !Dialog.isActive()) {
            Log.i(TAG, "会话已取消，不再开麦")
            return
        }
        runCatching { SherpaWake.stop() }
        runCatching { VoiceEngine.stopWake() }
        Log.i(TAG, "释放唤醒引擎完成 +${SystemClock.elapsedRealtime() - t0}ms")
        // 应答已经播完，只留一点尾巴避开残余回声；开麦本身还有十几毫秒耗时
        val remainingMute = WAKE_TAIL_MUTE_MS
        if (!alive || gen != startGeneration || !Dialog.isActive()) return
        Log.i(TAG, "开麦 +${SystemClock.elapsedRealtime() - t0}ms remainingMute=${remainingMute}ms")
        runCatching {
            startForegroundService(
                Intent(VoiceBridge.ACTION_LISTEN)
                    .setPackage(packageName)
                    .putExtra(EXTRA_WAKE_GENERATION, gen)
                    .putExtra(VoiceBridge.EXTRA_MUTE_MS, remainingMute)
            )
        }.onFailure { Log.w(TAG, "拉起收音服务失败", it) }
    }

    private fun wakeDurationMs(): Long {
        val cached = cachedWakeMs
        if (cached > 0L) return cached
        val computed = Speaker.durationMs(this, KEY_WAKE)
        if (computed > 0L) cachedWakeMs = computed
        return computed
    }

    private fun buildNotification(): Notification {
        val text = when {
            ui.phase == WakePhase.AUTH_FAILED ->
                ui.detail.ifBlank { "唤醒引擎未就绪，点桌面顶栏语音图标查看" }
            ui.phase == WakePhase.STARTING -> "正在准备唤醒引擎…"
            else -> "说「${currentWord()}」开始"
        }
        return Notification.Builder(this, chId)
            .setContentTitle("语音助手")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun startForegroundNotice() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(chId) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(chId, "唤醒词监听", NotificationManager.IMPORTANCE_LOW)
                        .apply { setShowBadge(false) }
                )
            }
            val n = buildNotification()
            if (!foregroundPosted) {
                startForeground(2, n)
                foregroundPosted = true
            } else {
                nm.notify(2, n)
            }
        }
    }

    private fun updateForegroundNotice() {
        if (!foregroundPosted || Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(2, buildNotification())
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(checkDetector)
        // 先落 alive=false，会话收尾里那句"重挂唤醒"才不会在灭屏时又被执行
        alive = false
        ui = WakeUi(WakePhase.STOPPED, "")
        mainHandler.removeCallbacks(wakeRetryTask)
        if (instance === this) {
            instance = null
            // 进程仍可能保留设置页，正常停止也必须撤下桌面的麦克风。
            PluginReport.report(this, "未启动", "语音服务已停止", force = true)
        }
        runCatching { unregisterReceiver(stopRx) }
        stopEngines()
        SherpaWake.release()
        wakeExecutor.shutdownNow()
        if (Dialog.isActive()) Dialog.finish()
        Log.i(TAG, "onDestroy")
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WakeService"
        const val ACTION_RETRY = "com.shanoye.voice.RETRY_WAKE"
        private const val EXTRA_WAKE_GENERATION = "wake_generation"

        internal fun acceptsWakeRequest(intent: Intent): Boolean {
            if (!intent.hasExtra(EXTRA_WAKE_GENERATION)) return true
            val service = instance ?: return false
            return service.alive && Dialog.isActive() &&
                service.startGeneration == intent.getIntExtra(EXTRA_WAKE_GENERATION, -1)
        }

        /** assets/tts 下的唤醒应答片段（"嗯，我在呢"） */
        private const val KEY_WAKE = "wake"

        /** 唤醒词在语音 APK 偏好里的键 */
        private const val KEY_WORD_PREF = "wake_word"

        /** 回声消除方案在语音 APK 偏好里的键 */
        private const val KEY_AEC_PREF = "aec_engine"


        /**
         * 读取音频时长失败时的兜底：旧版应答约 950ms + 200ms 开播延迟，留余量。
         * 正常情况下由 [Speaker.durationMs] 按实际素材动态计算。
         */
        private const val WAKE_MUTE_MS = 1600L

        /** 应答播完后开麦时跳过的极短尾巴，避开功放收尾和车内余响 */
        private const val WAKE_TAIL_MUTE_MS = 120L

        /** 播放器起播后到扬声器实际出声的实测延迟（FYT 功放解锁 + 输出通路），用于对齐面板展开 */
        private const val WAKE_VISUAL_ALIGN_MS = 200L

        /** 播放器迟迟不回调时仍快速展开面板 */
        private const val WAKE_PANEL_FALLBACK_MS = 450L

        /** 唤醒应答 WAV 时长只读一次，避免每次命中都同步读全量资源 */
        @Volatile
        private var cachedWakeMs = 0L

        @Volatile
        private var instance: WakeService? = null

        /** 常驻唤醒服务当前是否还活着：语音设置页据此判断改词后要不要立刻重载 */
        fun isAlive(): Boolean = instance != null
        internal fun token(): IBinder? = instance?.serviceToken

        fun currentUi(): WakeUi = instance?.ui ?: WakeUi(WakePhase.STOPPED, "")

        /** 正式收音开始前让出麦克风，避免唤醒回声和识别录音两路并发 */
        internal fun takeInterrupt(id: Int): SpeechStream? = instance?.claimInterrupt(id)

        internal fun releaseInterrupt(stream: SpeechStream) {
            val service = instance
            if (service != null && SherpaWake.interrupt?.stream === stream) service.stopBargeInInternal()
            else stream.close()
        }

        fun beforeListen() {
            instance?.stopEngines()
        }

        /** 回复开始播报后调用：在播报期间用 AEC 唤醒引擎监听唤醒词，命中即可打断 */
        fun beginBargeIn() {
            instance?.startBargeInInternal()
        }

        /** 播报结束/取消时调用：释放插话监听占用的麦克风 */
        fun endBargeIn() {
            instance?.stopBargeInInternal()
        }

        /** 一次收音/会话结束后，唤醒服务还活着就重新挂回监听 */
        fun resumeAfterListen() {
            val svc = instance ?: return
            svc.mainHandler.post {
                if (instance !== svc || !svc.alive || svc.inputInUse()) return@post
                if (svc.getSystemService(android.os.PowerManager::class.java)?.isInteractive == false) return@post
                Log.i(TAG, "收音已释放，恢复唤醒监听")
                svc.startWake()
            }
        }
    }
}
