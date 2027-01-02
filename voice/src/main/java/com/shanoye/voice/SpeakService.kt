package com.shanoye.voice

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 播报服务。
 *
 * 桌面执行完指令后发 `ACTION_SPEAK` + 短语 key（或动态 MP3）过来，这里播一遍。
 * 为什么单独起个服务而不是在 ListenService 里顺手播：ListenService 是前台服务、
 * 常驻通知写的是"正在听…"，为了说一句话拉起它会闪一条错的常驻通知；而且它只活
 * 在收音那一小段里，播报往往发生在它 self-stop 之后。
 *
 * 播完（或失败/取消/超时）会向桌面回传 [VoiceBridge.ACTION_SPEAK_DONE]，桌面据此
 * 把灵动岛从"正在说"切到"已完成"并恢复被压低的车机音乐。
 *
 * 实际起播时拉起 AEC 插话监听（[WakeService.beginBargeIn]）：
 * 支持直接开口或说唤醒词打断。正常播完、取消、超时均会释放监听。
 */
class SpeakService : Service() {

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var activeSpeechId = 0L

    @Volatile
    private var activeStartId = 0

    /** 每轮播报的令牌：取消/打断/新播报后，旧的 onDone/timeout 回调一律失效 */
    @Volatile
    private var runToken = 0L

    private var timeoutRunnable: Runnable? = null
    private var finishRunnable: Runnable? = null
    private var tail: NavSpeechTail? = null
    private var continueTail: Runnable? = null

    private fun clearTail() {
        continueTail?.let { main.removeCallbacks(it) }
        continueTail = null
        tail = null
    }

    /** 用户取消（点灵动岛关闭 / 外部收起）时，立刻停掉当前播报并结束会话 */
    private val stopRx = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, i: Intent?) {
            if (i?.action == "com.shanoye.voice.NAV_TAIL") {
                val part = tail ?: return
                if (part.accept(i.getLongExtra(VoiceBridge.EXTRA_SPEECH_ID, 0L),
                        i.getByteArrayExtra(VoiceBridge.EXTRA_AUDIO))) {
                    continueTail?.run()
                }
                return
            }
            if (i?.action == "com.shanoye.voice.HOLD_NAV" && finishRunnable != null &&
                i.getLongExtra(VoiceBridge.EXTRA_SPEECH_ID, 0L) == activeSpeechId) {
                Dialog.holdForSelection()
                abortCurrent("触屏选点", keepDialog = true)
                return
            }
            if (i?.action != VoiceBridge.ACTION_STOP) return
            if (finishRunnable == null) return
            Log.i(TAG, "收到取消广播，停止播报")
            abortCurrent("用户取消")
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val f = IntentFilter(VoiceBridge.ACTION_STOP).apply {
            addAction("com.shanoye.voice.HOLD_NAV")
            addAction("com.shanoye.voice.NAV_TAIL")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(stopRx, f, VoiceBridge.PERM_IPC, null, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(stopRx, f, VoiceBridge.PERM_IPC, null)
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(stopRx) }
        if (finishRunnable != null) {
            runToken++
            timeoutRunnable?.let { main.removeCallbacks(it) }
            runCatching { Speaker.stop() }
            WakeService.endBargeIn()
        }
        timeoutRunnable = null
        finishRunnable = null
        clearTail()
        activeSpeechId = 0L
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val key = intent?.getStringExtra(VoiceBridge.EXTRA_PHRASE).orEmpty()
        val audio = intent?.getByteArrayExtra(VoiceBridge.EXTRA_AUDIO)
        if (intent?.action != VoiceBridge.ACTION_SPEAK ||
            (key.isBlank() && (audio == null || audio.isEmpty()))
        ) {
            stopSelf()
            return START_NOT_STICKY
        }
        // 同一服务实例连续收到两句播报：撤掉上一句的收尾定时器，旧令牌失效
        timeoutRunnable?.let { main.removeCallbacks(it) }
        timeoutRunnable = null
        finishRunnable = null
        clearTail()

        if (activeSpeechId != 0L) WakeService.endBargeIn()
        val token = ++runToken
        val speechId = intent.getLongExtra(VoiceBridge.EXTRA_SPEECH_ID, 0L)
        activeSpeechId = speechId
        activeStartId = startId

        // 查询时的短应答独立于正式回复。保留 Dialog 原有的等待，不提前续麦或结束会话。
        if (key == "pick_ack" && speechId == 0L) {
            val endAck = Runnable {
                if (token != runToken) return@Runnable
                finishRunnable = null
                activeStartId = 0
                stopSelf(startId)
            }
            finishRunnable = endAck
            Speaker.speak(this, key, onDone = { main.post(endAck) })
            return START_NOT_STICKY
        }

        // 会话里先吱一声"开始回话"，把"等不到回答就续麦"的兜底撤掉
        Dialog.onReplyStarted(intent.getBooleanExtra("nav_pick", false))
        val terminal = intent.getBooleanExtra(VoiceBridge.EXTRA_END_SESSION, false) || Dialog.ending()
        if (terminal) {
            Dialog.markDoneAfterReply()
            Log.i(TAG, "本轮回复后结束对话 id=$speechId")
        }

        val done = AtomicBoolean(false)
        val finish = Runnable {
            if (token != runToken || !done.compareAndSet(false, true)) return@Runnable
            timeoutRunnable?.let { main.removeCallbacks(it) }
            timeoutRunnable = null
            finishRunnable = null
            clearTail()
            activeSpeechId = 0L
            WakeService.endBargeIn()
            // 先回传播报完成，桌面把灵动岛切到 done 并按需恢复音乐；
            // 再交给 Dialog 决定收尾还是续麦（续麦会立刻发 STATE_BEGIN）。
            VoiceBridge.sendSpeakDone(this, speechId)
            Dialog.onReplyDone(this)
            stopSelf(startId)
        }
        val timeout = Runnable {
            if (token != runToken || !done.compareAndSet(false, true)) return@Runnable
            Log.w(TAG, "播报超时兜底 id=$speechId")
            timeoutRunnable = null
            finishRunnable = null
            clearTail()
            activeSpeechId = 0L
            WakeService.endBargeIn()
            // 音频可能卡在准备/焦点上，先掐掉避免一直占着焦点，再按失败收尾
            Speaker.stop()
            VoiceBridge.sendSpeakDone(this, speechId)
            Dialog.onReplyDone(this)
            stopSelf(startId)
        }
        finishRunnable = finish
        timeoutRunnable = timeout

        val fallback = when {
            // 地名片段缺失时，新版统一退回“已为您规划路线”，不再退回裸导航“打开导航”
            key == "nav" || key == "nav_route" || key == "nav_home" -> key
            key.startsWith("nav_") -> "nav_route"
            key.isNotBlank() -> key
            else -> "ok"
        }
        val started = AtomicBoolean(false)
        val onStart = {
            if (token == runToken && !done.get() && started.compareAndSet(false, true)) {
                VoiceBridge.sendSpeakStarted(this, speechId)
                main.post {
                    // 路线提交和“好的”等收尾播报期间，不再把地图播报当作用户插话。
                    if (!terminal && speechId != 0L && token == runToken && !done.get() && finishRunnable != null)
                        WakeService.beginBargeIn()
                }
            }
        }
        // 一轮只有一次 STARTED / DONE。前半句播放期间接收动态地名或长回复的后半段，末尾才允许续麦。
        val part = NavSpeechTail.create(if (intent.getBooleanExtra("answer_tail", false)) "answer_tail" else key, speechId)
        tail = part
        val onClipDone = Runnable {
            if (token != runToken || done.get()) return@Runnable
            if (part == null || !started.get()) {
                finish.run()
                return@Runnable
            }
            val playTail = Runnable play@{
                if (token != runToken || done.get() || tail !== part) return@play
                clearTail()
                val suffix = part.audio
                Log.i(TAG, "分段续播 sid=$speechId dynamic=" + (suffix != null))
                if (suffix == null) {
                    Speaker.speak(this, part.fallback, "status_on_screen", onDone = { main.post(finish) })
                } else {
                    Speaker.speakAudio(this, suffix, part.fallback, onDone = { main.post(finish) })
                }
            }
            if (part.received) playTail.run() else {
                continueTail = playTail
                main.postDelayed(playTail, part.waitMs)
            }
        }
        if (audio != null && audio.isNotEmpty()) {
            // 动态合成 MP3：由 Speaker 复用同一套音频焦点/压低逻辑；失败自动回退 fallback
            Speaker.speakAudio(
                this, audio, fallback,
                onStart = onStart,
                onDone = { main.post(onClipDone) }
            )
            Log.i(TAG, "动态播报 bytes=${audio.size} fallback=$fallback id=$speechId")
        } else {
            val backup = when {
                key.startsWith("pick_") -> "status_on_screen"
                key.startsWith("nav_") && key != "nav_route" && key != "nav_home" -> "nav_route"
                else -> null
            }
            Speaker.speak(this, key, backup, onStart = onStart, onDone = { main.post(onClipDone) })
            Log.i(TAG, "播报 $key id=$speechId")
        }
        // 兜底收尾：正常播放完成由 onDone 提前 stopSelf；最长动态回复也留够余量
        main.postDelayed(timeout, 35_000)
        return START_NOT_STICKY
    }

    /** 取消或服务异常时强制终止本轮播报，并让桌面/会话都收尾 */
    private fun abortCurrent(reason: String, keepDialog: Boolean = false) {
        runToken++
        timeoutRunnable?.let { main.removeCallbacks(it) }
        timeoutRunnable = null
        finishRunnable = null
        clearTail()
        val id = activeSpeechId
        activeSpeechId = 0L
        WakeService.endBargeIn()
        runCatching { Speaker.stop() }
        if (id != 0L) VoiceBridge.sendSpeakDone(this, id)
        runCatching { if (!keepDialog && Dialog.isActive()) Dialog.finish() }
        Log.i(TAG, "已中止播报（$reason）id=$id")
        stopSelf(activeStartId)
    }

    /**
     * 播报中被人声或唤醒词打断：立刻停播但不发 SPEAK_DONE、不结束会话，
     * 直接拉起 ListenService 听下一句；桌面收到新的 STATE_BEGIN 会把灵动岛切回 listening。
     * @return false 表示当前没有正在进行的播报（可由调用方按普通唤醒兜底）
     */
    private fun interruptForBargeInInternal(captureId: Int): Boolean {
        if (Dialog.ending() || finishRunnable == null || activeSpeechId == 0L) return false
        val id = activeSpeechId
        val startId = activeStartId
        runToken++
        timeoutRunnable?.let { main.removeCallbacks(it) }
        timeoutRunnable = null
        finishRunnable = null
        clearTail()
        activeSpeechId = 0L
        runCatching { Speaker.stop() }
        // Direct speech keeps IVW's stereo recorder until the ASR turn finishes.
        if (captureId == 0) WakeService.endBargeIn()
        Dialog.onBargeIn()
        Log.i(TAG, "播报已打断，转收音 id=$id direct=" + (captureId != 0))
        val interrupted = runCatching {
            startForegroundService(
                Intent(VoiceBridge.ACTION_LISTEN).setPackage(packageName)
                    .putExtra(VoiceBridge.EXTRA_INTERRUPT, captureId)
            )
            true
        }.onFailure {
            Log.w(TAG, "插话后拉起收音服务失败", it)
            VoiceBridge.sendSpeakDone(this, id)
            if (Dialog.isActive()) Dialog.finish()
        }.getOrDefault(false)
        stopSelf(startId)
        return interrupted
    }

    companion object {
        private const val TAG = "SpeakService"

        @Volatile
        private var instance: SpeakService? = null

        /** 由 WakeService 在主线程调用。captureId 为 0 时走唤醒词插话。 */
        internal fun interruptForBargeIn(captureId: Int): Boolean = instance?.interruptForBargeInInternal(captureId) ?: false
    }
}