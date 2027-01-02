package com.shanoye.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast

/**
 * 后台监听服务。
 *
 * 桌面点麦克风 → startForegroundService(ACTION_LISTEN) 拉起本服务 → 挂麦克风前台
 * 通知（Android 10+ 后台录音必须前台服务）→ 听一句 →
 * 把识别出的原始文字用 [VoiceBridge.sendText] 发回桌面 → 停服务。
 *
 * 本服务不理解、不执行任何动作，只转写。一句听完即退，下次点麦克风再拉起。
 */
class ListenService : Service() {

    companion object {
        internal val handoff = ListenHandoff { WakeService.resumeAfterListen() }
        /** 当前正在使用的识别服务（供设置页状态实时展示）；未在识别时为空串 */
        @Volatile
        private var activeAsrService = ""

        fun activeAsrService(): String = activeAsrService

        @Volatile
        private var lastAsrIssueToastAt = 0L

        private val notifyIssueKinds = setOf(
            "invalid_key", "quota_exhausted", "account_quota_exceeded",
            "config_error", "rate_limited", "login_required"
        )

        /** 云端识别因凭据/额度/登录问题失败时给一次明确提示，再回退本地识别。 */
        private fun notifyCloudAsrIssue(context: Context, kind: String, message: String) {
            if (kind !in notifyIssueKinds || message.isBlank()) return
            val now = System.currentTimeMillis()
            if (now - lastAsrIssueToastAt in 0 until 30_000L) return
            lastAsrIssueToastAt = now
            val text = message.trim().trimEnd('。', '；', ';') + "，已改用本地识别"
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
            }
        }
    }

    private val chId = "voice_listen"

    private val main = Handler(Looper.getMainLooper())
    private val turns = ListenTurns()
    private var input: SpeechStream? = null
    private var openMs = 9000L
    private fun releaseInput() {
        val stream = input ?: return
        input = null
        if (stream.interrupt) WakeService.releaseInterrupt(stream) else stream.close()
    }

    // 与 onStartCommand 和 onDestroy 同在主线程，取消与完成不能交错。
    private fun cancelListening() {
        turns.cancel()
        releaseInput()
        VoiceOutputDuck.clear("取消收音")
        VoiceEngine.cancel()
        com.shanoye.voice.net.RelayIat.cancel()
        if (Dialog.isActive()) Dialog.finish()
        else VoiceBridge.sendState(this, VoiceBridge.STATE_END)
        stopSelf()
    }

    private val stopRx = object : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: Context?, i: Intent?) {
            if (i?.action == VoiceBridge.ACTION_STOP) cancelListening()
            if (i?.action == "com.shanoye.voice.HOLD_NAV" && Dialog.choosingPlace()) {
                Dialog.holdForSelection()
                turns.cancel()
                releaseInput()
                VoiceOutputDuck.clear("触屏选点")
                VoiceEngine.cancel()
                com.shanoye.voice.net.RelayIat.cancel()
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        handoff.acquire()
        val f = android.content.IntentFilter(VoiceBridge.ACTION_STOP).apply { addAction("com.shanoye.voice.HOLD_NAV") }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(stopRx, f, VoiceBridge.PERM_IPC, null, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(stopRx, f, VoiceBridge.PERM_IPC, null)
        }
    }

    override fun onDestroy() {
        turns.cancel()
        releaseInput()
        activeAsrService = ""
        runCatching { unregisterReceiver(stopRx) }
        // 额外压低跟随整轮语音会话，由桌面在会话真正结束时统一恢复；
        // 这里收音结束不能撤回，否则回复播报/续麦前音乐会先回升再被压一次。
        // 没进连续对话就结束了：把卡片收回"待命"，别停在"识别中"
        if (!Dialog.isActive()) {
            PluginReport.standby(this, VoiceBridge.wakeWord(this))
        }
        Log.i("ListenService", "onDestroy")
        // 可能还有录音、识别、建连线程在清理。最后一个退出时再归还麦克风。
        handoff.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotice()
        when (intent?.action) {
            VoiceBridge.ACTION_LISTEN -> {
                if (!WakeService.acceptsWakeRequest(intent)) {
                    if (!turns.hasActive) stopSelf(startId)
                    return START_NOT_STICKY
                }
                val id = turns.begin() ?: return START_NOT_STICKY
                val muteMs = intent.getLongExtra(VoiceBridge.EXTRA_MUTE_MS, 0L)
                val source = intent.getIntExtra(VoiceBridge.EXTRA_INTERRUPT, 0)
                val shared = WakeService.takeInterrupt(source)
                if (source != 0 && shared == null) {
                    Log.w("ListenService", "忽略过期的插话收音请求")
                    turns.cancel()
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                input = shared
                if (shared != null) Log.i("ListenService", "插话收音已接管，保留开头")
                // stopEngines()/openRecord 可能阻塞主线程（AudioRecord.stop 等），放到后台线程，
                // 避免主线程被占住时连 MediaPlayer 的起播回调都延迟
                handoff.launch("voice-listen-start") {
                    runCatching {
                        // 正式开麦前先让常驻唤醒监听松开麦克风，避免同一进程两路录音并发
                        if (!turns.current(id)) return@runCatching
                        if (shared == null) WakeService.beforeListen()
                        if (turns.current(id)) doListen(id, muteMs)
                    }.onFailure {
                        Log.w("ListenService", "启动收音失败", it)
                        if (turns.current(id)) onSpeechResult(id, "")
                    }
                }
            }
            // 用户点了浮层外面：立刻停手，不产生识别文字
            VoiceBridge.ACTION_STOP -> cancelListening()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun doListen(id: Long, muteMs: Long) {
        // 取消后录音线程可能仍在释放设备，短暂等待，避免 busy 时没有回调。
        var attempts = 0
        while (VoiceEngine.isListening() || com.shanoye.voice.net.RelayIat.isBusy()) {
            if (!turns.current(id)) return
            if (++attempts > 30) break
            Thread.sleep(30)
        }
        if (!turns.current(id)) return
        if (VoiceEngine.isListening() || com.shanoye.voice.net.RelayIat.isBusy()) {
            onSpeechResult(id, "")
            return
        }
        // 优先走讯飞听写（识别质量远好于本地小模型）；没配凭据、没网或连不上时退回本地识别。
        val cloudAvailable = com.shanoye.voice.net.RelayIat.available(this)
        main.post {
            if (!turns.current(id)) return@post
            runCatching { startEngine(id, cloudAvailable, muteMs) }.onFailure {
                Log.w("ListenService", "引擎启动失败", it)
                onSpeechResult(id, "")
            }
        }
    }

    private fun startEngine(id: Long, cloudAvailable: Boolean, muteMs: Long) {
        // 本地路径马上确定；云端要等 WebSocket 真正建立后再标注，
        // 否则离线/连不上时会先闪一下“讯飞云端”再切回本地识别。
        currentAsrService = if (cloudAvailable) "" else VoiceEngine.preferredLocalService(this)
        activeAsrService = currentAsrService
        // 开始收音：通知桌面暂停正在播的音乐，避免灌进麦克风。
        // 连续对话里带上 session 标记，桌面据此让浮层别在两句之间收掉。
        // 同时把本轮实际使用的识别服务带给桌面，浮层/状态卡会标注出来。
        if (!turns.current(id)) return
        VoiceBridge.sendState(
            this,
            VoiceBridge.STATE_BEGIN,
            session = Dialog.isActive(),
            asrService = currentAsrService
        )
        Log.i(
            "ListenService",
            if (currentAsrService.isEmpty()) "本轮优先云端识别，等待连接" else
                "本轮识别服务：${VoiceBridge.asrServiceLabel(currentAsrService)}"
        )
        // 开麦识别期间按语音 APP 里的档位额外压低音乐（只压其它音源，不影响播报）
        VoiceOutputDuck.enable(this, VoiceBridge.duckPercent(this))
        PluginReport.listening(this, currentAsrService)

        openMs = ListenPolicy.openMs(Dialog.choosingPlace(), Dialog.isContinuation())
        val stream = input ?: SpeechStream(interrupt = false).also {
            input = it
            VoiceEngine.startCapture(it, cloudAvailable, muteMs)
        }
        if (cloudAvailable) {
            com.shanoye.voice.net.RelayIat.start(
                this,
                onPartial = partialResult@{ partial ->
                    if (!turns.current(id)) return@partialResult
                    // 边说边把中间结果推给浮层，用户能看到自己说的话
                    VoiceBridge.sendPartial(this, partial, currentAsrService)
                    // 插件卡上也同步"正在听：xxx"（内部按 700ms 节流）
                    PluginReport.partial(this, partial, currentAsrService)
                },
                onLevel = { lv -> if (turns.current(id)) VoiceBridge.sendLevel(this, lv) },
                openTimeoutMs = openMs,
                input = stream,
                onReady = {
                    main.post { if (turns.current(id)) switchAsrService(VoiceBridge.ASR_CLOUD_XFYUN) }
                }
            ) { text, error, noSpeech ->
                if (error == null) {
                    onSpeechResult(id, text, noSpeech)
                } else {
                    val kind = com.shanoye.voice.net.RelayIat.lastErrorKind
                    val message = com.shanoye.voice.net.RelayIat.lastErrorMessage.ifBlank { error }
                    Log.w("ListenService", "讯飞听写失败（kind=$kind msg=$message），回退本地识别")
                    main.post {
                        if (!turns.current(id)) return@post
                        if (kind == "microphone") {
                            Toast.makeText(this, "未收到麦克风音频，请检查录音权限或设备占用", Toast.LENGTH_SHORT).show()
                            onSpeechResult(id, "", noSpeech = true)
                        } else {
                            notifyCloudAsrIssue(this, kind, message)
                            localListen(id)
                        }
                    }
                }
            }
            return
        }
        localListen(id)
    }

    /** 本地识别路径：优先 Sherpa 流式 Zipformer，缺失或加载失败时由 VoiceEngine 回退 Vosk */
    private fun localListen(id: Long) {
        if (!turns.current(id)) return
        // 云端识别失败回退、或 Sherpa 加载失败切到 Vosk 时，及时更新界面标签
        switchAsrService(VoiceEngine.preferredLocalService(this))
        val stream = input ?: return
        stream.rewind()
        VoiceEngine.listenOnce(
            this,
            input = stream,
            openTimeoutMs = openMs,
            // 真实电平回传，桌面浮层的声纹跟着音量起伏
            onLevel = { lv -> if (turns.current(id)) VoiceBridge.sendLevel(this, lv) },
            // 本地识别也边说边回传中间结果，未登录/断网时灵动岛仍能实时显示说的话
            onPartial = partialResult@{ partial ->
                if (!turns.current(id)) return@partialResult
                VoiceBridge.sendPartial(this, partial, currentAsrService)
                PluginReport.partial(this, partial, currentAsrService)
            },
            onEngine = { service ->
                main.post { if (turns.current(id)) switchAsrService(service) }
            }
        ) { text, silent -> onSpeechResult(id, text, silent) }
    }

    /** 切换本轮识别服务标识并同步桌面；相同则忽略 */
    private fun switchAsrService(service: String) {
        if (service.isBlank() || service == currentAsrService) return
        currentAsrService = service
        activeAsrService = service
        VoiceBridge.sendAsrService(this, service)
        PluginReport.listening(this, service)
    }

    /** 两条路径共用收尾：回传文字、决定续麦还是结束 */
    private fun onSpeechResult(id: Long, text: String, noSpeech: Boolean = false) {
        main.post {
            if (turns.finish(id)) {
                releaseInput()
                deliverResult(text, noSpeech)
            }
        }
    }

    private fun deliverResult(text: String, noSpeech: Boolean) {
        // 唤醒后一直没开口：安静收尾，不播“没听清”，更不要连续提示。
        // 首句保留一次没听清提示。选点或续麦不因背景音反复提示；只要拿到文字就必须继续处理，
        // 否则车机麦克风信号偏低时会出现“面板已经显示识别结果，却没有任何反馈”。
        if (text.isBlank() && Dialog.isActive() &&
            ListenPolicy.quietExit(noSpeech, Dialog.isContinuation(), Dialog.choosingPlace())) {
            Log.i("ListenService", "等待开口超时，安静结束本轮会话")
            Dialog.onSilence(this)
            stopSelf()
            return
        }
        // 连续对话里收到空结果：整个会话最多提示一次，第二次直接收尾
        if (text.isBlank() && Dialog.isActive()) {
            when (Dialog.onBlank(this)) {
                Dialog.BlankAction.PROMPT -> {
                    PluginReport.heard(this, text, currentAsrService)
                    VoiceBridge.sendText(this, text, currentAsrService)
                    // 续麦交给提示播完后的 onReplyDone（或 1.5s 兜底），避免麦克风录到提示音
                }
                Dialog.BlankAction.END, Dialog.BlankAction.NONE -> Unit
            }
            stopSelf()
            return
        }
        PluginReport.heard(this, text, currentAsrService)
        VoiceBridge.sendText(this, text, currentAsrService)
        if (!Dialog.onText(this, text)) {
            VoiceBridge.sendState(this, VoiceBridge.STATE_END)
            PluginReport.standby(this, VoiceBridge.wakeWord(this))
        }
        stopSelf()
    }

    /** 本轮实际使用的识别服务（用于界面标注与收尾回传） */
    @Volatile
    private var currentAsrService = ""

    private fun startForegroundNotice() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(chId) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(chId, "语音助手", NotificationManager.IMPORTANCE_LOW)
                        .apply { setShowBadge(false) }
                )
            }
            val n: Notification = android.app.Notification.Builder(this, chId)
                .setContentTitle("语音助手")
                .setContentText("正在听…")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build()
            startForeground(1, n)
        }
    }
}
