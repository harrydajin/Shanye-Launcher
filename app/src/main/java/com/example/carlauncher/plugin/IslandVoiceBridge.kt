package com.example.carlauncher.plugin

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.example.carlauncher.service.MicVoiceOverlayService
import com.example.carlauncher.voice.VoiceFallbackUi
import org.json.JSONObject

/**
 * 语音助手 → 灵动岛 的实时状态桥。
 *
 * 状态链：waking（听到唤醒词，播放应答，尚未开麦）→ listening（真正开麦）→
 * processing（识别完执行中）→ preparing（回复已定，正在合成语音）→
 * speaking（播放器真正起播）→ done（播完或无播报回复）。
 * 灵动岛按真实阶段展示，避免“面板已经在听/在说、麦克风/扬声器还没开始”的错位。
 */
object IslandVoiceBridge {
    private const val TAG = "IslandVoiceBridge"
    private const val ACTION = "com.example.carlauncher.ISLAND_VOICE"
    private const val PLUGIN_PKG = "com.shanoye.island"
    private const val PARTIAL_MIN_INTERVAL_MS = 120L

    private var seq = 0L
    private var phase = "idle"
    private var partial = ""
    private var text = ""
    private var reply = ""
    private var level = 0f
    private var session = false
    private var display = ""
    private var progress = ""
    private var micReady = false
    /** 本轮回复来自云端 AI（answer/clarify/云端动作执行），灵动岛角落据此显示“云端解析” */
    private var cloud = false
    /** 本轮实际使用的语音识别服务，如 cloud_xfyun / local_vosk */
    private var asrService = ""
    private var lastLevelAt = 0L
    private var lastLevelSent = -1f
    private var lastLevelPhase = ""
    private var lastPartialAt = 0L
    private var partialScheduled = false
    private var lastSendAt = 0L
    private var lastEnsurePhase = ""
    private var appCtx: Context? = null

    // 各阶段超时预算与服务端/客户端对齐：
    // 唤醒应答最长约 1s，留 6s；收音 15s；AI 最长 14s + 排队，留 24s；
    // 动态 TTS 服务端 10s + 下载，留 24s；播报与 SpeakService 35s 兜底对齐到 36s。
    private const val WAKE_WATCHDOG_MS = 6_000L
    private const val WATCHDOG_MS = 15_000L
    private const val PROCESS_WATCHDOG_MS = 24_000L
    private const val PREPARE_WATCHDOG_MS = 24_000L
    private const val SPEAK_WATCHDOG_MS = 36_000L
    /** 灵动岛已安装但未成功上线时，等待这么久就切回桌面自带面板 */
    private const val FALLBACK_DELAY_MS = 1_800L
    /** 刚开机时系统与插件进程启动都慢，给灵动岛更长的首次上线宽限，避免备用面板抢跑 */
    private const val BOOT_FALLBACK_DELAY_MS = 3_500L
    private const val BOOT_GRACE_UPTIME_MS = 120_000L
    /** 与灵动岛/备用面板的 done 停留时长保持一致，到点由桥主动清回 idle，避免心跳补发旧回复 */
    private const val DONE_DWELL_BASE_MS = 4_500L
    private const val DONE_DWELL_PER_CHAR_MS = 80L
    private const val DONE_DWELL_MAX_MS = 12_000L
    private const val OVERLAY_PERMISSION_HINT_INTERVAL_MS = 30_000L

    private fun fallbackDelayMs(): Long =
        if (SystemClock.uptimeMillis() < BOOT_GRACE_UPTIME_MS) BOOT_FALLBACK_DELAY_MS else FALLBACK_DELAY_MS

    private fun doneDwellMs(replyLen: Int): Long =
        (DONE_DWELL_BASE_MS + replyLen.coerceAtLeast(0) * DONE_DWELL_PER_CHAR_MS)
            .coerceAtMost(DONE_DWELL_MAX_MS)

    private var fallbackActive = false
    private var fallbackCheckAfter = 0L
    private var fallbackActivatedAt = 0L
    private var lastOverlayHintAt = 0L
    private var doneExpire: Runnable? = null

    private val main = Handler(Looper.getMainLooper())
    private val fallbackCheck = Runnable {
        val ctx = appCtx ?: return@Runnable
        if (phase == "idle" || fallbackActive) return@Runnable
        if (IslandBridge.hasHeartbeatSince(fallbackCheckAfter)) return@Runnable
        activateFallback(ctx, "灵动岛未上线")
    }

    private fun cancelDoneExpire() {
        doneExpire?.let { main.removeCallbacks(it) }
        doneExpire = null
    }

    /** 没有悬浮窗权限时备用面板无法显示：在唤醒首帧提示一次，避免用户完全不知道有兜底面板 */
    private fun hintMissingOverlayPermission(app: Context) {
        val now = SystemClock.uptimeMillis()
        if (now - lastOverlayHintAt < OVERLAY_PERMISSION_HINT_INTERVAL_MS) return
        lastOverlayHintAt = now
        Log.w(TAG, "没有悬浮窗权限，桌面语音备用面板不可见")
        runCatching {
            Toast.makeText(app, "语音备用面板需要悬浮窗权限，请在桌面设置中开启", Toast.LENGTH_LONG).show()
        }
    }

    private val partialFlush = Runnable {
        val ctx = appCtx ?: return@Runnable
        synchronized(this@IslandVoiceBridge) {
            partialScheduled = false
            if (phase == "listening") {
                lastPartialAt = SystemClock.uptimeMillis()
                send(ctx)
            }
        }
    }

    private fun activateFallback(ctx: Context, reason: String) {
        val app = ctx.applicationContext
        if (!fallbackActive) {
            fallbackActive = true
            fallbackActivatedAt = SystemClock.uptimeMillis()
            Log.i(TAG, "启用桌面语音备用面板（$reason）")
        }
        main.removeCallbacks(fallbackCheck)
        VoiceFallbackUi.update(phase, partial, text, reply, level, cloud, asrService)
        if (MicVoiceOverlayService.canShow(app) || MicVoiceOverlayService.running) {
            MicVoiceOverlayService.start(app)
        } else {
            hintMissingOverlayPermission(app)
        }
    }

    private fun deactivateFallback(ctx: Context, reason: String) {
        main.removeCallbacks(fallbackCheck)
        if (fallbackActive) {
            fallbackActive = false
            Log.i(TAG, "隐藏桌面语音备用面板（$reason）")
        }
        VoiceFallbackUi.dismiss()
        MicVoiceOverlayService.stop(ctx.applicationContext)
    }

    private val watchdog: Runnable = Runnable { checkWatchdog() }

    private fun checkWatchdog() {
        val ctx = appCtx ?: return
        val phaseNow = phase
        val limit = watchdogLimit(phaseNow)
        if (limit <= 0L) return
        val remaining = limit - 500L - (SystemClock.uptimeMillis() - lastSendAt)
        if (remaining > 0L) {
            // 极端情况下提前触发了：补排到真正超时点，不能直接 return 把看门狗丢掉
            main.postDelayed(watchdog, remaining)
            return
        }
        Log.w(TAG, "语音状态 $limit ms 无更新，自动收尾 phase=$phaseNow")
        // 统一走 VoiceLinkHub.cancel：同时失效在途 AI/TTS、停收音/停播报、恢复音乐、清空灵动岛
        runCatching { com.example.carlauncher.voice.VoiceLinkHub.cancel(ctx, "灵动岛看门狗收尾") }
            .onFailure {
                Log.w(TAG, "看门狗收尾失败", it)
                idle(ctx)
            }
    }

    private fun watchdogLimit(phaseNow: String): Long = when (phaseNow) {
        "waking" -> WAKE_WATCHDOG_MS
        "listening" -> WATCHDOG_MS
        "processing" -> PROCESS_WATCHDOG_MS
        "preparing" -> PREPARE_WATCHDOG_MS
        "speaking" -> SPEAK_WATCHDOG_MS
        else -> 0L
    }

    @Synchronized
    private fun send(ctx: Context) {
        appCtx = ctx.applicationContext
        if (partialScheduled) {
            main.removeCallbacks(partialFlush)
            partialScheduled = false
        }
        if (phase == "listening") lastPartialAt = SystemClock.uptimeMillis()
        if (phase != "idle") {
            val app = ctx.applicationContext
            val force = phase != lastEnsurePhase
            if (force) lastEnsurePhase = phase
            var islandConfirmedNow = false
            if (fallbackActive) {
                if (!VoiceFallbackUi.isActive()) {
                    // 备用面板已按 done 停留时长自行收起，旧标记不能把下一轮语音继续绑到备用面板上
                    fallbackActive = false
                    main.removeCallbacks(fallbackCheck)
                } else if (IslandBridge.hasHeartbeatSince(fallbackActivatedAt)) {
                    // 备用面板亮起之后收到了灵动岛的新心跳：立刻切回灵动岛，不再等下一轮 HELLO
                    deactivateFallback(ctx, "灵动岛心跳已恢复")
                    islandConfirmedNow = true
                }
            }
            if (fallbackActive) {
                // 备用面板已经亮着：继续喂状态；若灵动岛稍后上线，HELLO / 下一次状态推送会切回灵动岛
                activateFallback(ctx, "沿用备用面板")
            } else if (force && !IslandBridge.isIslandUsable(app)) {
                // 没有灵动岛，或灵动岛被停用/卸载：直接用桌面自带面板
                val reason = if (IslandBridge.isIslandInstalled(app)) "灵动岛已停用" else "未安装灵动岛"
                activateFallback(ctx, reason)
            } else if (islandConfirmedNow) {
                // 刚由灵动岛心跳确认在线，不用再重复拉起或安排备用面板判定
                main.removeCallbacks(fallbackCheck)
            } else {
                // 进入新阶段时强制确认一次灵动岛进程：即使刚被强停、桌面侧心跳还没过期，也要尝试拉起
                val ensureAt = IslandBridge.ensureStarted(app, "语音状态 $phase", force)
                if (ensureAt > 0L) {
                    // 已经尝试拉起：宽限期内等灵动岛回一次新心跳，没有就切自己的面板（刚开机宽限更长）
                    fallbackCheckAfter = ensureAt
                    main.removeCallbacks(fallbackCheck)
                    main.postDelayed(fallbackCheck, fallbackDelayMs())
                }
            }
        } else {
            lastEnsurePhase = "idle"
            if (fallbackActive || VoiceFallbackUi.isActive()) {
                deactivateFallback(ctx, "语音会话结束")
            } else {
                main.removeCallbacks(fallbackCheck)
            }
        }
        lastSendAt = SystemClock.uptimeMillis()
        main.removeCallbacks(watchdog)
        val limit = watchdogLimit(phase)
        if (limit > 0L) main.postDelayed(watchdog, limit)
        emitVoice(ctx)
    }

    /** 只把当前语音状态发出去；不碰看门狗与 lastSendAt，供心跳补发使用 */
    private fun emitVoice(ctx: Context) {
        val payload = JSONObject().apply {
            put("seq", seq)
            put("phase", phase)
            if (phase in setOf("processing", "preparing", "speaking", "done")) put("display", display)
            if (phase == "processing") put("progress", progress)
            put("partial", partial)
            put("text", text)
            put("reply", reply)
            put("level", level.toDouble())
            put("session", session)
            put("micReady", micReady)
            put("cloud", cloud)
            put("asrService", asrService)
        }
        runCatching {
            val i = Intent(ACTION).setPackage(PLUGIN_PKG)
            if (!IslandBridge.decorateOutgoing(i, IslandMessageKind.VOICE, payload)) return
            i.putExtra("voice", payload.toString())
            ctx.applicationContext.sendBroadcast(i)
        }.onFailure { Log.w(TAG, "语音状态发送失败", it) }
    }

    private fun clearToIdle() {
        cancelDoneExpire()
        phase = "idle"
        partial = ""
        text = ""
        reply = ""
        level = 0f
        session = false
        cloud = false
        asrService = ""
        seq += 1L
        lastLevelPhase = phase
    }

    /** done 停留与灵动岛/备用面板同步结束：清回 idle，避免之后心跳或重连补发旧回复 */
    @Synchronized
    private fun expireDone(ctx: Context) {
        if (phase != "done") return
        doneExpire = null
        Log.i(TAG, "done 停留结束，语音状态清回 idle")
        clearToIdle()
        send(ctx)
    }

    /**
     * 收到灵动岛 HELLO 时调用：取消待执行的备用面板判定，若备用面板已经亮着就立即收掉，
     * 并把当前语音状态补发给灵动岛。HELLO 是灵动岛进程活着的直接证据，哪怕它只是常规
     * 3.5 秒心跳，也说明备用面板不该继续显示。
     */
    @Synchronized
    internal fun panelLost(ctx: Context) {
        if (phase == "idle" || phase == "done" || fallbackActive) return
        main.removeCallbacks(fallbackCheck)
        activateFallback(ctx, "灵动岛窗口已断开")
    }

    fun replayIfActive(ctx: Context) {
        if (phase == "idle") return
        // 备用面板的 done 已经自行收起（停留到期或用户点空白关闭），桥还停在 done：
        // 必须先清回 idle，不能把过期回复补发给刚上线的灵动岛。
        if (phase == "done" && fallbackActive && !VoiceFallbackUi.isActive()) {
            fallbackActive = false
            main.removeCallbacks(fallbackCheck)
            clearToIdle()
            MicVoiceOverlayService.stop(ctx.applicationContext)
            emitVoice(ctx)
            return
        }
        // 任何一次心跳都证明灵动岛在线，撤销可能还挂在队列里的「未上线」判定
        main.removeCallbacks(fallbackCheck)
        if (fallbackActive || VoiceFallbackUi.isActive()) {
            fallbackActive = false
            VoiceFallbackUi.dismiss()
            MicVoiceOverlayService.stop(ctx.applicationContext)
            Log.i(TAG, "灵动岛已上线，隐藏桌面语音备用面板")
        }
        // 只补发状态，不调用 send()：3.5 秒一次的心跳不能刷新语音活跃时间/看门狗，
        // 否则某阶段卡住不发新状态时，6 秒唤醒看门狗会被心跳无限续命、永不收尾。
        emitVoice(ctx)
    }

    /** 听到唤醒词：面板先展开显示“正在回应”，真正开麦后由 [listening] 切到收音态 */
    @Synchronized
    fun waking(ctx: Context) {
        cancelDoneExpire()
        if (phase == "idle" || phase == "done") seq += 1L
        phase = "waking"
        partial = ""
        text = ""
        reply = ""
        level = 0f
        session = false
        cloud = false
        asrService = ""
        lastLevelAt = 0L
        lastLevelSent = -1f
        lastLevelPhase = phase
        send(ctx)
    }

    /** 麦克风真正开始收音：开始新一轮（waking/listening/processing 不重复占用 seq） */
    @Synchronized
    fun listening(
        ctx: Context,
        partialText: String = "",
        sessionMode: Boolean = false,
        asr: String = ""
    ) {
        cancelDoneExpire()
        val newTurn = phase != "waking" && phase != "listening" && phase != "processing"
        if (newTurn) {
            seq += 1L
            text = ""
            reply = ""
            level = 0f
            cloud = false
            asrService = ""
        }
        phase = "listening"
        micReady = partialText.isNotBlank()
        partial = partialText
        session = sessionMode
        if (asr.isNotBlank()) asrService = asr
        lastLevelAt = 0L
        lastLevelSent = -1f
        lastLevelPhase = phase
        send(ctx)
    }

    /** 本轮实际使用的识别服务更新（云端失败回退本地时切换标签） */
    @Synchronized
    fun asrService(ctx: Context, value: String) {
        if (value.isBlank() || phase == "idle") return
        if (asrService == value) return
        asrService = value
        send(ctx)
    }

    /** 约 10Hz 的收音电平；100ms 内振幅变化很小就合并，降低跨进程广播频率 */
    @Synchronized
    fun level(ctx: Context, value: Float) {
        if (phase != "listening") return
        micReady = true
        val v = value.coerceIn(0f, 1f)
        val now = SystemClock.uptimeMillis()
        if (now - lastLevelAt < 100L && kotlin.math.abs(v - lastLevelSent) < 0.04f) return
        lastLevelAt = now
        lastLevelSent = v
        level = v
        send(ctx)
    }

    @Synchronized
    fun partial(ctx: Context, value: String, asr: String = "") {
        if (phase != "listening") {
            // 有些引擎 PARTIAL 先于 BEGIN 到达，这里顺手开一轮（waking 保留同一 seq）
            listening(ctx, value, asr = asr)
            return
        }
        if (asr.isNotBlank() && asrService != asr) asrService = asr
        if (value.isNotBlank()) micReady = true
        partial = value
        // 识别引擎可能每几十毫秒刷新一次中间文本：合并到 120ms 一次，并搭上电平广播顺风车，
        // 避免长时间说话时每个 PARTIAL 都跨进程发整包状态。
        val now = SystemClock.uptimeMillis()
        val elapsed = now - lastPartialAt
        if (elapsed >= PARTIAL_MIN_INTERVAL_MS) {
            lastPartialAt = now
            send(ctx)
        } else if (!partialScheduled) {
            partialScheduled = true
            main.postDelayed(partialFlush, PARTIAL_MIN_INTERVAL_MS - elapsed)
        }
    }

    /** 收到最终识别文字，正在执行指令 */
    @Synchronized
    fun processing(ctx: Context, value: String, asr: String = "", status: String = "", compact: Boolean = false) {
        progress = status
        display = if (compact) com.shanoye.uikit.VoiceDisplay.BRIEF else ""
        cancelDoneExpire()
        phase = "processing"
        text = value
        partial = ""
        reply = ""
        level = 0f
        cloud = false
        if (asr.isNotBlank()) asrService = asr
        lastLevelPhase = phase
        send(ctx)
    }

    /** 回复已确定，动态语音正在合成（尚未出声）：先展示回复正文与“准备播报” */
    @Synchronized
    fun preparing(ctx: Context, heard: String, replyText: String, isCloud: Boolean = false, layout: String = "") {
        if (layout.isNotBlank() || phase !in setOf("preparing","speaking")) display = layout
        cancelDoneExpire()
        phase = "preparing"
        text = heard
        reply = replyText
        partial = ""
        level = 0f
        cloud = isCloud
        lastLevelPhase = phase
        send(ctx)
    }

    /** 播放器真正开始起播：展示「正在说」和回复正文，等真实播完再切 done */
    @Synchronized
    fun speaking(ctx: Context, heard: String, replyText: String, isCloud: Boolean = false) {
        cancelDoneExpire()
        phase = "speaking"
        text = heard
        reply = replyText
        partial = ""
        level = 0f
        cloud = isCloud
        lastLevelPhase = phase
        send(ctx)
    }

    /** 播报真正结束/无播报回复：展示「听到的内容 + 回复」，停留时长结束后桥主动清回 idle */
    @Synchronized
    fun done(ctx: Context, heard: String, replyText: String, isCloud: Boolean = false, layout: String = "") {
        if (layout.isNotBlank() || phase !in setOf("preparing","speaking")) display = layout
        cancelDoneExpire()
        phase = "done"
        text = heard
        reply = replyText
        partial = ""
        level = 0f
        cloud = isCloud
        lastLevelPhase = phase
        send(ctx)
        val dwell = doneDwellMs(replyText.length)
        val expire = Runnable { expireDone(ctx) }
        doneExpire = expire
        main.postDelayed(expire, dwell)
    }

    /** 收音结束（END）：还没识别到结果就清掉，已有结果则保留 done 给灵动岛展示 */
    @Synchronized
    fun end(ctx: Context) {
        if (phase == "listening") {
            clearToIdle()
            send(ctx)
        }
    }

    @Synchronized
    fun idle(ctx: Context) {
        clearToIdle()
        send(ctx)
    }
}