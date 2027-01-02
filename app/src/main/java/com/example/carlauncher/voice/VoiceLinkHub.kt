package com.example.carlauncher.voice

import android.content.BroadcastReceiver
import com.example.carlauncher.MainActivity
import com.example.carlauncher.Page
import com.example.carlauncher.nav.NavPick
import com.example.carlauncher.nav.NavCountdown
import com.example.carlauncher.scene.SceneVoice
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.example.carlauncher.net.CloudServiceException
import com.example.carlauncher.net.AppEndpoints
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 语音广播的进程级接收器。
 *
 * 为什么挂在进程而不是 MainActivity：桌面是 singleTask，守护拉起、配置变化、
 * 容器切换都可能让 Activity 重建；接收器若跟着 Activity 注册，旧实例 onDestroy
 * 不一定回调，泄漏的接收器会和新实例一起收广播，导致压低/恢复、Toast 重复触发。
 * 这里在 Application 里注册一次，随进程存活，Activity 只通过 [attach] 把自己
 * 交上来负责 UI（Toast、页面回调），没有 Activity 时压低/恢复音乐照常工作。
 *
 * 一轮语音会话的音乐压低从唤醒预压低/开麦开始，一直保持到：
 *  - 收音取消/静音结束，没有后续回复；
 *  - 回复播报真正结束（SpeakService 回传 SPEAK_DONE）且不再连续对话；
 *  - 用户显式取消（灵动岛关闭/看门狗兜底）。
 * 单独收到 STATE_END 不会在处理中或播报中提前恢复音乐。
 */
object VoiceLinkHub {

    private const val TAG = "VoiceLink"

    /** 与 SpeakService 35 秒兜底对齐，避免完成广播丢失时音乐永远压着 */
    private const val SPEECH_FAILSAFE_MS = 36_000L

    /** 只收到 WAKE_PRE 没等到 WAKE（语音端异常）时的兜底恢复时间 */
    private const val WAKE_PRE_FALLBACK_MS = 3_000L

    /** 当前前台 Activity，只做弱引用，不阻止它回收 */
    @Volatile
    private var activityRef = WeakReference<android.app.Activity>(null)

    @Volatile
    private var registered = false

    private lateinit var appCtx: Context

    private val main = Handler(Looper.getMainLooper())
    private val aiExecutor = Executors.newFixedThreadPool(2) { task ->
        Thread(task, "voice-ai-nlu").apply { isDaemon = true }
    }
    private val ttsExecutor = Executors.newFixedThreadPool(2) { task ->
        Thread(task, "voice-tts").apply { isDaemon = true }
    }
    private val aiRequestId = AtomicLong(0)
    private val speechRequestId = AtomicLong(0)
    private val disconnect = Executors.newSingleThreadExecutor { r -> Thread(r, "voice-disconnect").apply { isDaemon = true } }
    private class Pending {
        @Volatile private var cancelled = false
        @Volatile private var connection: java.net.HttpURLConnection? = null
        lateinit var timeout: Runnable
        fun track(conn: java.net.HttpURLConnection): Boolean {
            connection = conn
            return !cancelled
        }
        fun isCancelled() = cancelled
        fun abort() {
            cancelled = true
            connection?.let { conn -> disconnect.execute { runCatching { conn.disconnect() } } }
        }
    }
    private var pending: Pending? = null
    private fun clearPending() {
        val old = pending ?: return
        pending = null
        main.removeCallbacks(old.timeout)
        old.abort()
    }
    private fun waitForCloud(id: Long, ms: Long, fallback: () -> Unit): Pending {
        clearPending()
        val job = Pending()
        pending = job
        job.timeout = Runnable {
            if (pending === job) {
                clearPending()
                if (isTurnCurrent(id)) fallback()
            }
        }
        main.postDelayed(job.timeout, ms)
        return job
    }
    private fun acceptCloud(job: Pending): Boolean {
        if (pending !== job) return false
        main.removeCallbacks(job.timeout)
        pending = null
        return true
    }

    // 以下状态只在主线程读写
    private var turnSeq = 0L
    private var turnPhase = "idle"
    private var turnEpoch = -1L
    private var turnText = ""
    private val expireHistory = object : Runnable {
        override fun run() {
            val oldest = VoiceContext.history(appCtx).firstOrNull() ?: return
            val delay = oldest.time + Conversation.TTL - SystemClock.elapsedRealtime()
            main.postDelayed(this, delay.coerceAtLeast(1L))
        }
    }
    private var turnReply = ""
    private var awaitingSpeech = false
    private var inDialogSession = false
    internal fun holdsPlayback() = inDialogSession || awaitingSpeech || when (turnPhase) {
        "wake_pre", "listening", "processing", "preparing", "speaking" -> true
        else -> false
    }
    private var turnHadBegin = false
    /** 本轮是“没事儿了/算了”这类收尾语：播完后灵动岛立即收起，不展示 done 停留 */
    private var turnEndSession = false
    /** 本轮回复是否来自云端 AI，用于在灵动岛角落显示“云端解析” */
    private var turnCloud = false
    private var speechFailsafe: Runnable? = null
    private var wakePreFailsafe: Runnable? = null

    private fun isTurnCurrent(speechId: Long): Boolean =
        speechId == turnSeq && speechId == speechRequestId.get()

    /**
     * 本轮是否有可见面板承接反馈：灵动岛必须是新鲜心跳在线；
     * 备用面板必须已激活且有悬浮窗权限（或服务已实际运行）。
     * 不能只看“安装了且启用灵动岛”，否则岛没起来时会误以为有面板而漏掉 Toast。
     */
    private fun hasVisibleVoicePanel(host: Context): Boolean {
        if (com.example.carlauncher.plugin.IslandBridge.isIslandAlive()) return true
        return VoiceFallbackUi.isActive() && (
            com.example.carlauncher.service.MicVoiceOverlayService.running ||
                com.example.carlauncher.service.MicVoiceOverlayService.canShow(host)
            )
    }

    private fun clearSpeechFailsafe() {
        speechFailsafe?.let { main.removeCallbacks(it) }
        speechFailsafe = null
    }

    // 动态长回复最多两段。后段和首段并行合成，等播放器报 STARTED 再投递。
    private class AnswerTail(val id: Long, val job: Pending = Pending()) {
        var ready = false
        var audio: ByteArray? = null
    }
    private var answerTail: AnswerTail? = null

    private fun cancelTail() {
        answerTail?.job?.abort()
        answerTail = null
    }

    private fun sendTailIfReady() {
        val part = answerTail ?: return
        if (!part.ready || !isTurnCurrent(part.id) || !awaitingSpeech || turnPhase != "speaking") return
        answerTail = null
        VoiceBridge.sendNavTail(appCtx, part.id, part.audio)
    }

    private fun clearPendingRequests() {
        cancelTail()
        clearPending()
        wakePreFailsafe?.let { main.removeCallbacks(it) }
        wakePreFailsafe = null
    }

    /** 开启新一轮语音（新 seq / 作废旧 AI 与播报回调） */
    private fun beginTurn(reason: String, continuingCountdown: Boolean = false) {
        if (NavPick.counting && !continuingCountdown) NavPick.pause("new_turn")
        clearSpeechFailsafe()
        clearPendingRequests()
        aiRequestId.incrementAndGet()
        VoiceIntent.invalidateMedia()
        turnSeq = speechRequestId.incrementAndGet()
        turnPhase = "listening"
        turnText = ""
        turnReply = ""
        awaitingSpeech = false
        inDialogSession = false
        turnHadBegin = false
        turnEndSession = false
        turnCloud = false
        Log.i(TAG, "开始新一轮语音会话（$reason）sid=$turnSeq")
    }

    private fun maybeRestoreDuck(reason: String) {
        if (VoiceSessionPolicy.shouldRestoreDuck(inDialogSession, awaitingSpeech, turnPhase)) {
            VoiceMediaDuck.restore(appCtx, reason)
        } else {
            Log.i(TAG, "暂不恢复音乐（$reason）phase=$turnPhase awaiting=$awaitingSpeech inDialog=$inDialogSession")
        }
    }

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, i: Intent?) {
            when (i?.action) {
                // 唤醒刚命中：立刻压低车机音乐音量；后续 WAKE/BEGIN 会补一次焦点请求并保持到整轮结束
                VoiceBridge.ACTION_WAKE_PRE -> {
                    NavPick.pause()
                    clearSpeechFailsafe()
                    clearPendingRequests()
                    aiRequestId.incrementAndGet()
                    VoiceIntent.invalidateMedia()
                    turnSeq = speechRequestId.incrementAndGet()
                    turnPhase = "wake_pre"
                    turnText = ""
                    turnReply = ""
                    awaitingSpeech = false
                    inDialogSession = false
                    turnHadBegin = false
                    turnEndSession = false
                    turnCloud = false
                    Log.i(TAG, "唤醒预压低媒体音量 sid=$turnSeq")
                    VoiceMediaDuck.duck(appCtx, "唤醒预压低")
                    val fallback = Runnable {
                        if (turnPhase == "wake_pre") {
                            Log.w(TAG, "只收到唤醒预压低、未等到后续 WAKE，自动恢复音乐")
                            turnPhase = "idle"
                            VoiceMediaDuck.restore(appCtx, "唤醒预压低超时兜底")
                        }
                    }
                    wakePreFailsafe = fallback
                    main.postDelayed(fallback, WAKE_PRE_FALLBACK_MS)
                }
                // 唤醒词命中：统一交给灵动岛自动展开显示
                VoiceBridge.ACTION_WAKE -> {
                    beginTurn("唤醒命中")
                    Log.i(TAG, "收到唤醒词命中")
                    // 兜底：万一语音端 BEGIN 没发出来，18 秒后自己也收（busyStart 带超时回收）
                    VoiceUi.busyStart()
                    // 此时只是听到唤醒词，唤醒应答还在播；真正开麦由 STATE_BEGIN 切到 listening
                    com.example.carlauncher.plugin.IslandVoiceBridge.waking(appCtx)
                    // 提示音此时已开始起播，尽早压低正在播的音乐音量，别等提示音播完才压。
                    // STATE_BEGIN 仍会再检查一次，兜住预压低广播没赶上的情况。
                    VoiceMediaDuck.duck(appCtx, "唤醒命中")
                }
                // 实时电平：只喂灵动岛/备用面板的声纹，旧 VoiceUi 不再保存电平
                VoiceBridge.ACTION_LEVEL -> {
                    val lv = i.getFloatExtra(VoiceBridge.EXTRA_LEVEL, 0f)
                    NavPick.micLevel(lv)
                    com.example.carlauncher.plugin.IslandVoiceBridge.level(appCtx, lv)
                }
                // 流式中间结果：只更新文字，绝不触发指令
                VoiceBridge.ACTION_PARTIAL -> {
                    val t = i.getStringExtra(VoiceBridge.EXTRA_TEXT).orEmpty()
                    val svc = i.getStringExtra(VoiceBridge.EXTRA_ASR_SERVICE).orEmpty()
                    if (t.isNotBlank()) {
                        NavPick.micAudio()
                        if (NavCountdown.ignoreNoise(NavPick.routeSeconds, t)) return
                        NavPick.pause("partial")
                    }
                    com.example.carlauncher.plugin.IslandVoiceBridge.partial(appCtx, t, svc)
                }
                // 本轮实际使用的识别服务（云端失败回退本地时也会更新）
                VoiceBridge.ACTION_ASR_SERVICE -> {
                    val svc = i.getStringExtra(VoiceBridge.EXTRA_ASR_SERVICE).orEmpty()
                    com.example.carlauncher.plugin.IslandVoiceBridge.asrService(appCtx, svc)
                }
                // 识别文字回传：听懂和执行都在桌面
                VoiceBridge.ACTION_TEXT -> handleText(
                    i.getStringExtra(VoiceBridge.EXTRA_TEXT).orEmpty(),
                    i.getStringExtra(VoiceBridge.EXTRA_ASR_SERVICE).orEmpty()
                )
                // 语音要用系统混音当 AEC 参考，但它自己拿不到 root，请桌面代拉起
                AecHost.ACTION_SPAWN -> {
                    val force = i.getBooleanExtra("force", false)
                    Log.i(TAG, "语音请求拉起 AEC 参考流${if (force) "（强制重启）" else ""}")
                    AecHost.ensure(appCtx, force)
                }
                // 收音起止：收音期间的压低保住整轮会话，真正结束时再恢复
                VoiceBridge.ACTION_STATE -> {
                    when (i.getStringExtra(VoiceBridge.EXTRA_STATE)) {
                        VoiceBridge.STATE_BEGIN -> handleStateBegin(
                            i.getBooleanExtra(VoiceBridge.EXTRA_SESSION, false),
                            i.getStringExtra(VoiceBridge.EXTRA_ASR_SERVICE).orEmpty()
                        )
                        VoiceBridge.STATE_END -> handleStateEnd()
                    }
                }
                // 播报实际起播：此时才把灵动岛切到“正在说”，与播放器 start() 对齐
                VoiceBridge.ACTION_SPEAK_STARTED -> {
                    val id = i.getLongExtra(VoiceBridge.EXTRA_SPEECH_ID, 0L)
                    handleSpeechStarted(id)
                }
                // 语音识别阶段额外压低：只针对正在播放音乐的 AudioTrack session
                VoiceBridge.ACTION_EXTRA_DUCK -> {
                    val p = i.getIntExtra(VoiceBridge.EXTRA_DUCK_PERCENT, 0)
                    VoiceMediaDuck.setExtraDuck(appCtx, p, "语音滑条")
                }
                // 语音 App 设置页切换「语音会话时暂停壁纸音乐」：缓存到桌面，供压低/恢复流程使用
                VoiceBridge.ACTION_WALLPAPER_LINK -> {
                    val on = i.getBooleanExtra(VoiceBridge.EXTRA_ENABLED, true)
                    com.example.carlauncher.data.Prefs.setVoiceWallpaperLink(appCtx, on)
                    Log.i(TAG, "壁纸音乐联动开关: $on")
                }
                // 播报真正结束：桌面收口灵动岛 done，并按是否连续会话决定恢复音乐
                VoiceBridge.ACTION_SPEAK_DONE -> {
                    val id = i.getLongExtra(VoiceBridge.EXTRA_SPEECH_ID, 0L)
                    Log.i(TAG, "收到播报完成回调 sid=$id")
                    onSpeechFinished(id, "播报完成回调")
                }
            }
        }
    }

    private fun handleStateBegin(session: Boolean, asrService: String = "") {
        clearPendingRequests()
        if (turnPhase != "listening") {
            beginTurn("开始收音", NavPick.keepCountOnBegin(session, turnPhase == "done", turnSeq))
        } else {
            // 唤醒路径的 WAKE 与 BEGIN 属于同一轮，只更新 session 标记
            clearSpeechFailsafe()
            awaitingSpeech = false
            turnText = ""
            turnReply = ""
        }
        turnPhase = "listening"
        turnHadBegin = true
        inDialogSession = session
        NavPick.micOpening()
        Log.i(TAG, "收音开始，复核音乐压低状态 session=$session sid=$turnSeq 识别服务=${VoiceBridge.asrServiceLabel(asrService)}")
        VoiceUi.busyStart()
        com.example.carlauncher.plugin.IslandVoiceBridge.listening(appCtx, "", session, asrService)
        VoiceMediaDuck.duck(appCtx, "收音开始")
    }

    private var navStartedId = -1L

    private fun handleSpeechStarted(speechId: Long) {
        if (!isTurnCurrent(speechId) || !awaitingSpeech) {
            Log.i(TAG, "忽略过期播报起播 sid=$speechId")
            return
        }
        if (turnPhase == "speaking") return
        if (turnPhase != "preparing" && turnPhase != "processing") {
            Log.i(TAG, "忽略非播报阶段的起播回调 phase=$turnPhase sid=$speechId")
            return
        }
        if (NavPick.visible) {
            navStartedId = speechId
            NavPick.onSpeaking(speechId)
        }
        turnPhase = "speaking"
        sendTailIfReady()
        Log.i(TAG, "播放器已起播，灵动岛切到正在说 sid=$speechId")
        com.example.carlauncher.plugin.IslandVoiceBridge.speaking(appCtx, turnText, turnReply, turnCloud)
    }

    private fun handleStateEnd() {
        NavPick.micClosed()
        // 手动麦克风/按下即结束的收音：TEXT 后会紧跟 END，此时 AI/TTS 可能还在路上，先不恢复
        inDialogSession = false
        Log.i(TAG, "收音结束，按会话阶段判断是否恢复音乐 phase=$turnPhase awaiting=$awaitingSpeech sid=$turnSeq")
        VoiceUi.busyEnd()
        com.example.carlauncher.plugin.IslandVoiceBridge.end(appCtx)
        maybeRestoreDuck("语音会话结束")
    }

    private fun handleText(text: String, asrService: String = "") {
        NavPick.micClosed()
        if (NavCountdown.ignoreNoise(NavPick.routeSeconds, text)) return
        NavPick.pause("result")
        clearSpeechFailsafe()
        clearPendingRequests()
        // 新一轮识别使旧的云端结果和未播完的语音合成失效，避免迟到的回包执行上一句命令。
        aiRequestId.incrementAndGet()
        VoiceIntent.invalidateMedia()
        turnSeq = speechRequestId.incrementAndGet()
        turnPhase = "processing"
        turnText = text
        turnEpoch = AppEndpoints.authEpoch
        turnReply = ""
        awaitingSpeech = false
        turnEndSession = false
        turnCloud = false
        if (!turnHadBegin) inDialogSession = false
        Log.i(TAG, "收到识别文字（${text.length} 字）sid=$turnSeq 识别服务=${VoiceBridge.asrServiceLabel(asrService)}")
        // 有些路径不带 BEGIN 只回 TEXT，这里也续一次期，并保证处理/播报阶段仍处于压低状态
        VoiceUi.busyStart()
        VoiceMediaDuck.duck(appCtx, "识别完成")

        val act = activityRef.get()
        val host: Context = act ?: appCtx
        if (text.isBlank()) {
            deliverBlankPrompt(host)
            return
        }
        com.example.carlauncher.plugin.IslandVoiceBridge.processing(appCtx, text, asrService)
        val speechId = turnSeq
        val run = Runnable {
            if (!isTurnCurrent(speechId)) return@Runnable
            // 先退出未完成的选点和倒计时。不能让选点把收尾语当成无效序号再开麦。
            if (com.example.carshared.SpokenControls.endsDialog(text)) {
                SceneVoice.reset()
                NavPick.dismiss()
                deliverReply(host, text, VoiceIntent.Reply("好的", "ok", endSession = true), speechId)
                return@Runnable
            }
            SceneVoice.cloudQuery(text)?.let { query ->
                SceneVoice.reset()
                requestScene(host, text, query, speechId)
                return@Runnable
            }
            com.example.carlauncher.scene.SceneAssistant.interacted()
            SceneVoice.handle(text, turnEpoch)?.let { answer ->
                sceneReply(host, text, answer, speechId)
                return@Runnable
            }
            FollowUp.control(text)?.let {
                NavPick.distanceTopic.clear()
                if (it in setOf(FollowUp.Control.RESET, FollowUp.Control.FORGET_ALL)) NavPick.dismiss()
                deliverReply(host, text, VoiceContext.control(appCtx, it), speechId)
                return@Runnable
            }
            val history = VoiceContext.history(appCtx)
            if (NavPick.routeDialogue(text)) return@Runnable
            val distance = VoiceContext.distanceQuery(text, history)
            if (distance != null) {
                requestDistance(host, text, speechId, distance)
                return@Runnable
            }
            val reply = resolveTurn(host, text, history)
            if (!isTurnCurrent(speechId)) return@Runnable
            if (reply.text.isBlank()) {
                if (canUseVoiceCloud()) {
                    Log.i(TAG, "本地规则未命中，转云端AI sid=$speechId")
                    requestAi(host, text, speechId, history)
                } else {
                    val hint = "当前为本地模式，可以说“暂停音乐”“打开设置”或“调低音量”"
                    deliverReply(host, text, VoiceIntent.Reply(hint, "unsupported"), speechId)
                }
            } else {
                Log.i(TAG, "本地规则命中 key=${reply.launcherPage?.name ?: reply.say} sid=$speechId")
                deliverReply(host, text, reply, speechId)
            }
        }
        if (act != null) act.runOnUiThread(run) else main.post(run)
    }

    private fun canUseVoiceCloud(): Boolean =
        com.example.carlauncher.net.CloudAccess.blockedMessage(appCtx) == null &&
            AppEndpoints.voiceBase(appCtx).isNotBlank()

    private fun resolveTurn(host: Context, text: String, history: List<Conversation.Turn>): VoiceIntent.Reply {
        fun ask(): VoiceIntent.Reply {
            val question = "你想去哪个地点？请说一下地名。"
            return VoiceIntent.Reply(question, "unsupported", speakText = question)
        }
        if (FollowUp.referentialTrip(text)) {
            if (NavPick.visible) {
                val i = FollowUp.ordinal(text)
                val focus = history.lastOrNull()?.takeIf { FollowUp.distanceQuestion(it.user) }?.places?.singleOrNull()
                val item = when {
                    i != null -> NavPick.items.getOrNull(i)
                    "最后一" in text -> NavPick.items.lastOrNull()
                    NavPick.focusedItem != null -> NavPick.focusedItem
                    focus != null -> NavPick.items.singleOrNull { it.name == focus }
                    else -> NavPick.items.singleOrNull()
                } ?: return ask()
                NavPick.selectByVoice(item)
                return VoiceIntent.Reply("选点", navPending = true)
            }
            val last = history.lastOrNull() ?: return ask()
            val index = FollowUp.ordinal(text)
            val option = when {
                index != null -> last.places.getOrNull(index)
                "最后一" in text -> last.places.lastOrNull()
                else -> last.places.singleOrNull()
            }
            if (option != null) {
                NavPick.begin(appCtx, option)
                return VoiceIntent.Reply("选点", navPending = true)
            }
            if (last.places.isNotEmpty()) return ask()
            return VoiceIntent.Reply("")
        }
        // Natural follow-up questions must precede the broad local “去 / 打开 / 播放” rules.
        if (FollowUp.isQuestionForCloud(text) || (NavPick.visible && FollowUp.question(text)))
            return VoiceIntent.Reply("")
        val last = history.lastOrNull()?.takeIf { SystemClock.elapsedRealtime() - it.time in 0L..30_000L }
        val follow = if (NavPick.visible) null else VoiceShortcuts.followUp(text, last?.user,
            com.example.carlauncher.data.MediaRepo.state.value.isPlaying,
            com.example.carlauncher.nav.NavStateRepo.state.value.active)
        return VoiceIntent.handle(host, follow ?: text)
    }

    private fun requestDistance(host: Context, text: String, id: Long, query: VoiceContext.DistanceQuery) {
        val revision = NavPick.distanceTopic.revision
        fun stale(): Boolean {
            if (revision == NavPick.distanceTopic.revision) return false
            onSpeechFinished(id, "已切换地点")
            return true
        }
        val epoch = turnEpoch
        val seq = aiRequestId.incrementAndGet()
        val job = waitForCloud(id, 10_000L) {
            if (stale()) return@waitForCloud
            deliverReply(host, text, VoiceIntent.Reply("地点查询超时，请稍后重试", "query_fail"), id)
        }
        com.example.carlauncher.plugin.IslandVoiceBridge.processing(appCtx, text, status = "正在核对地点距离…")
        aiExecutor.execute {
            val answer = runCatching {
                VoiceContext.compare(appCtx, query) {
                    seq == aiRequestId.get() && AppEndpoints.authEpoch == epoch && !job.isCancelled()
                }
            }.getOrNull()
            main.post {
                if (!acceptCloud(job) || !isTurnCurrent(id) || seq != aiRequestId.get()) return@post
                if (epoch != AppEndpoints.authEpoch) {
                    cancel(appCtx, "账号已变更")
                    return@post
                }
                if (stale()) return@post
                val said = answer?.first ?: "暂时无法核对距离，请稍后重试"
                deliverReply(host, text, VoiceIntent.Reply(said,
                    if (answer?.second.isNullOrEmpty()) "query_fail" else "status_on_screen", speakText = said),
                    id, places = answer?.second.orEmpty())
            }
        }
    }

    /** 连续对话里听到空白提示：没有 AI 回复，但同样要按“正在播报”走完再恢复 */
    private fun deliverBlankPrompt(host: Context) {
        val speechId = turnSeq
        turnText = ""
        turnReply = "没听清，再说一遍"
        turnPhase = "preparing"
        awaitingSpeech = true
        turnCloud = false
        com.example.carlauncher.plugin.IslandVoiceBridge.preparing(appCtx, "", turnReply, isCloud = false)
        if (!hasVisibleVoicePanel(host)) {
            Toast.makeText(host, turnReply, Toast.LENGTH_SHORT).show()
        }
        scheduleSpeechFailsafe(speechId)
        // 没有 Activity 也要出声：语音端自己播，不依赖界面
        val ok = VoiceBridge.speak(appCtx, "no_speech", speechId)
        if (!ok) onSpeechFinished(speechId, "空白提示发送失败")
    }

    /** 本地规则未命中时才走云端；网络等待和模型推理都离开主线程。 */
    private fun sceneReply(host: Context, text: String, answer: String, id: Long) {
        deliverReply(host, text, VoiceIntent.Reply(answer, "status_on_screen", speakText = answer, scene = true), id)
    }

    /** Explicit opt-in for this utterance only. No history, telemetry, favorite locations or executable AI actions. */
    private fun requestScene(host: Context, text: String, query: String, id: Long) {
        if (NavPick.visible || query.length !in 3..90 || com.example.carlauncher.scene.SceneGrammar.ignitionRequest(query) || !canUseVoiceCloud()) {
            val message = when {
                NavPick.visible -> "请先完成或取消选点。"
                com.example.carlauncher.scene.SceneGrammar.ignitionRequest(query) -> "没有可靠的点火或挡位信号，请改用上车或亮屏条件。"
                !canUseVoiceCloud() -> "云端不可用，可以直接说“每天早上上车播放音乐”。"
                else -> "请在同一句话里简短描述规则。"
            }
            sceneReply(host, text, message, id)
            return
        }
        val prompt = "只做文字改写，不操作设备。用一句中文表达条件和动作，保留所有时间、条件、否定和延时。示例：工作日下午五点以后上车提醒我回家、手机蓝牙断开等十秒再暂停音乐、导航时隐藏歌词导航结束后恢复。只答改写结果，不能保留原意就答无法改写。原句：" + query
        val body = Conversation.payload(prompt, emptyList(), emptyMap(), null)
        val epoch = turnEpoch
        val requestId = aiRequestId.incrementAndGet()
        val job = waitForCloud(id, 14_000L) { sceneReply(host, text, "改写超时，未做改动。", id) }
        aiExecutor.execute {
            val phrase = runCatching { AiVoiceClient.understand(appCtx, prompt, body, epoch, job::track) }
                .getOrNull()?.takeIf { it.status == "answer" && it.actions.isEmpty() }?.reply
            main.post {
                if (!acceptCloud(job) || requestId != aiRequestId.get() || !isTurnCurrent(id)) return@post
                if (epoch != AppEndpoints.authEpoch || NavPick.visible) {
                    cancel(appCtx, "场景上下文已变更")
                    return@post
                }
                sceneReply(host, text, SceneVoice.cloudDraft(phrase, epoch), id)
            }
        }
    }

    private fun requestAi(host: Context, text: String, speechId: Long, history: List<Conversation.Turn>) {
        val blocked = com.example.carlauncher.net.CloudAccess.blockedMessage(appCtx)
        if (blocked != null) {
            deliverReply(
                host, text,
                VoiceIntent.Reply(blocked, "service_unavailable", speakText = blocked),
                speechId,
                cloud = false
            )
            return
        }
        val epoch = turnEpoch
        val body = VoiceContext.body(appCtx, text, history)
        val requestId = aiRequestId.incrementAndGet()
        val job = waitForCloud(speechId, 14_000L) {
            deliverReply(host, text, VoiceIntent.Reply("网络响应超时，请重试", "service_unavailable"), speechId)
        }
        main.postDelayed({
            if (pending === job && isTurnCurrent(speechId))
                com.example.carlauncher.plugin.IslandVoiceBridge.processing(appCtx, text, status = "正在查询，请稍候…")
        }, 1100L)
        aiExecutor.execute {
            val outcome = runCatching { AiVoiceClient.understand(appCtx, text, body, epoch, job::track) }
            val result = outcome.getOrNull()
            val error = outcome.exceptionOrNull()
            val failure = error?.message
            Log.i(TAG, "云端AI返回 ${if (result == null) "失败/超时 kind=${(error as? CloudServiceException)?.kind.orEmpty()}" else "status=${result.status} actions=${result.actions.size}"}")
            main.post {
                if (!acceptCloud(job) || requestId != aiRequestId.get() || !isTurnCurrent(speechId)) return@post
                if (epoch != AppEndpoints.authEpoch) {
                    cancel(appCtx, "账号已变更")
                    return@post
                }
                if (result != null && result.actions.any { !FollowUp.permitted(text, it.type, it.target, history) }) {
                    val question = "请明确说一下现在要做的操作。"
                    deliverReply(host, text, VoiceIntent.Reply(question, "unsupported", speakText = question), speechId)
                    return@post
                }
                val reply = result?.let { runCatching { VoiceIntent.handleAi(host, it) }.getOrNull() }
                if (!isTurnCurrent(speechId)) return@post
                if (reply != null) {
                    val places = if (result.status == "answer")
                        FollowUp.mentionedPlaces(text, result.reply, result.places, history.lastOrNull()?.places.orEmpty())
                    else emptyList()
                    deliverReply(host, text, reply, speechId, cloud = true, places = places)
                } else {
                    val message = when {
                        // AI 请求失败时，AiVoiceClient 已把服务端结构化错误（Key 失效/额度用完等）转成中文原因
                        result == null && !failure.isNullOrBlank() -> failure
                        result == null -> "抱歉，语音服务暂时不可用，请检查网络"
                        else -> "抱歉，这条指令暂时无法执行，请换种说法"
                    }
                    val fallback = if (result == null) "service_unavailable" else "unsupported"
                    deliverReply(
                        host, text,
                        VoiceIntent.Reply(message, fallback, speakText = message),
                        speechId,
                        // 云端调用失败/无法理解时的本地兜底提示，不是云端解析出的回复
                        cloud = false
                    )
                }
            }
        }
    }

    /** 仅在语音指令进入查询时回应，不创建新轮次，也不改变候选结果的播报序号。 */
    fun acknowledgeNavSearch(ctx: Context) {
        if (turnPhase == "processing" && VoiceBridge.supportsNavClips(ctx)) {
            VoiceBridge.speak(ctx, "pick_ack")
        }
    }

    /** 触屏与语音选点共用播报序号，迟到的合成、结束回调都不能覆盖新选择。 */
    fun navPrompt(ctx: Context, text: String, finish: Boolean = false, clip: String? = null): Long {
        clearSpeechFailsafe()
        clearPendingRequests()
        aiRequestId.incrementAndGet()
        if (turnPhase == "speaking" || (inDialogSession && turnPhase == "listening")) {
            runCatching {
                ctx.sendBroadcast(Intent("com.shanoye.voice.HOLD_NAV").setPackage(VoiceBridge.VOICE_PKG)
                    .putExtra(VoiceBridge.EXTRA_SPEECH_ID, turnSeq))
            }
        }
        turnSeq = speechRequestId.incrementAndGet()
        turnPhase = "processing"
        awaitingSpeech = false
        val id = turnSeq
        val local = clip?.takeIf { VoiceBridge.supportsNavClips(ctx) }
        val reply = if (local != null) VoiceIntent.Reply(text, local, endSession = finish)
            else VoiceIntent.Reply(text, "status_on_screen", speakText = text, endSession = finish)
        Log.i(TAG, "选点反馈 clip=$local sid=$id")
        deliverReply(ctx, turnText, if (finish) reply.copy(display = com.shanoye.uikit.VoiceDisplay.RECEIPT)
            else reply, id, navCue = true)
        return id
    }

    /** 首页和应用列表都必须让桌面真正回到前台。 */
    private fun bringLauncherPage(target: Page, speechId: Long, complete: (Boolean) -> Unit) {
        NavPick.dismiss() // 清掉未确认的候选和倒计时，不结束高德正在执行的导航。
        val started = SystemClock.elapsedRealtime()
        val launcher = activityRef.get() as? MainActivity
        try {
            if (launcher != null && launcher.hasWindowFocus()) {
                launcher.showLauncherPage(target)
            } else {
                val intent = Intent(appCtx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (target == Page.APPS) intent.putExtra(MainActivity.EXTRA_PAGE, "apps")
                else intent.setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                appCtx.startActivity(intent)
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "启动桌面失败 sid=$speechId", e)
            complete(false)
            return
        }
        // startActivity 没抛异常也可能被系统拦下。等当前 Activity 恢复焦点，旧轮次不补播。
        fun check() {
            if (!isTurnCurrent(speechId)) return
            val visible = (activityRef.get() as? MainActivity)?.isPageInFront(target) == true
            val elapsed = SystemClock.elapsedRealtime() - started
            if (visible || elapsed >= 1600L) {
                Log.i(TAG, "桌面确认 page=$target visible=$visible elapsed=${elapsed}ms sid=$speechId")
                complete(visible)
            } else {
                main.postDelayed({ check() }, 40L)
            }
        }
        check()
    }

    private fun deliverReply(
        host: Context,
        text: String,
        reply: VoiceIntent.Reply,
        speechId: Long,
        cloud: Boolean = false,
        navCue: Boolean = false,
        places: List<String> = emptyList()
    ) {
        if (!isTurnCurrent(speechId)) return
        if (reply.navPending) return
        reply.previousSlide?.let { previous ->
            aiExecutor.execute {
                if (speechId != speechRequestId.get()) return@execute
                val result = com.example.carlauncher.data.SystemLiveWallpaper.stepSlideshow(appCtx, previous)
                main.post {
                    if (!isTurnCurrent(speechId)) return@post
                    if (result.changed) com.example.carlauncher.scene.SceneTips.manualSlide(previous)
                    Log.i(TAG, "本地切换壁纸 previous=$previous changed=${result.changed} sid=$speechId")
                    val receipt = VoiceIntent.Reply(result.message, if (result.changed) "ok" else "unsupported",
                        speakText = if (result.changed) null else result.message,
                        display = com.shanoye.uikit.VoiceDisplay.BRIEF)
                    deliverReply(host, text, receipt, speechId)
                }
            }
            return
        }
        reply.launcherPage?.let { target ->
            val apps = target == Page.APPS
            com.example.carlauncher.plugin.IslandVoiceBridge.processing(appCtx, text,
                status = if (apps) "正在打开应用列表" else "正在返回桌面", compact = true)
            bringLauncherPage(target, speechId) { visible ->
                val note = if (apps) {
                    if (visible) "已打开应用列表" else "未能打开应用列表"
                } else if (visible) "已回到首页" else "未能切回桌面"
                val result = when {
                    reply.batch != null -> reply.copy(launcherPage = null, batch = reply.batch.withNote(note))
                    visible -> VoiceIntent.Reply(note, if (apps) "apps" else "home", display = com.shanoye.uikit.VoiceDisplay.BRIEF)
                    else -> VoiceIntent.Reply(note, "reply_fail", speakText = note)
                }
                deliverReply(host, text, result, speechId, cloud)
            }
            return
        }
        reply.batch?.let { batch ->
            com.example.carlauncher.plugin.IslandVoiceBridge.processing(appCtx, text, status = reply.text, compact = true)
            batch.verify(appCtx, { isTurnCurrent(speechId) }) { summary ->
                deliverReply(host, text, VoiceIntent.Reply(summary, "status_on_screen", speakText = summary,
                    display = if (summary.length <= 17) com.shanoye.uikit.VoiceDisplay.BRIEF else com.shanoye.uikit.VoiceDisplay.PANEL), speechId, cloud)
            }
            return
        }
        reply.pending?.let { pending ->
            val start = SystemClock.elapsedRealtime()
            com.example.carlauncher.plugin.IslandVoiceBridge.processing(appCtx, text,
                status = pending.status, compact = true)
            fun poll() {
                if (!isTurnCurrent(speechId)) return
                val ok = pending.check()
                val elapsed = SystemClock.elapsedRealtime() - start
                if (ok == null && elapsed < pending.waitMs) {
                    main.postDelayed({ poll() }, 80L)
                    return
                }
                Log.i(TAG, "动作确认 key=${reply.say} ok=$ok elapsed=${elapsed}ms sid=$speechId")
                val result = if (ok == true) reply.copy(pending = null)
                    else VoiceIntent.Reply(pending.unconfirmed, if (ok == false) "reply_fail" else "status_on_screen",
                        speakText = pending.unconfirmed, display = com.shanoye.uikit.VoiceDisplay.BRIEF)
                deliverReply(host, text, result, speechId, cloud)
            }
            poll()
            return
        }
        val check = reply.mediaCheck
        val pendingLabel = when {
            check != null -> if (check.play) "正在播放音乐" else "正在暂停音乐"
            reply.volumeCheck != null -> "正在调节音量"
            else -> null
        }
        if (pendingLabel != null) com.example.carlauncher.plugin.IslandVoiceBridge.processing(appCtx, text, status = pendingLabel, compact = true)
        if (NavPick.visible && !navCue) NavPick.temporaryReply(speechId, pendingLabel ?: reply.text)
        if (check != null) {
            val started = android.os.SystemClock.elapsedRealtime()
            fun confirm() {
                if (!isTurnCurrent(speechId)) return
                val current = VoiceIntent.currentMedia(check)
                val actual = check.observe(appCtx)
                val confirmed = current && actual == check.play
                if (current && !confirmed &&
                    android.os.SystemClock.elapsedRealtime() - started < check.waitMs) {
                    main.postDelayed({ confirm() }, 110L)
                    return
                }
                Log.i(TAG, "媒体结果 play=${check.play} confirmed=$confirmed elapsed=${SystemClock.elapsedRealtime() - started}ms")
                val result = if (confirmed) reply.copy(mediaCheck = null) else {
                    val msg = when {
                        !current -> "播放指令已变更"
                        check.pkg.isBlank() && !check.play -> "当前没有可确认的播放会话"
                        check.pkg.isBlank() -> "未找到可用的音乐播放器"
                        actual == null -> "已发送指令，暂时无法确认播放状态"
                        check.play -> "播放器暂时没有开始播放"
                        else -> "未能暂停当前音乐"
                    }
                    val clip = if (current && actual == null) "status_on_screen" else "reply_fail"
                    VoiceIntent.Reply(msg, clip, speakText = msg)
                }
                deliverReply(host, text, result, speechId, cloud)
            }
            confirm()
            return
        }
        reply.volumeCheck?.let { expected ->
            val start = SystemClock.elapsedRealtime()
            fun readBack() {
                if (!isTurnCurrent(speechId)) return
                val actual = VoiceVolume.read(appCtx, expected)
                if (actual == null && SystemClock.elapsedRealtime() - start < 950L) {
                    main.postDelayed({ readBack() }, 85L)
                    return
                }
                val result = actual ?: VoiceIntent.Reply("已发送音量指令，未确认变化", "query_fail")
                deliverReply(host, text, result, speechId, cloud)
            }
            readBack()
            return
        }
        if (!navCue && !reply.scene) {
            VoiceContext.remember(appCtx, turnEpoch, text, reply, cloud, places)
            main.removeCallbacks(expireHistory)
            expireHistory.run()
        }
        val canStillShowPanel = hasVisibleVoicePanel(host)
        turnText = text
        turnReply = reply.text
        turnEndSession = reply.endSession
        turnCloud = cloud
        if (!canStillShowPanel) {
            Toast.makeText(host, "${reply.text}（听到：$text）", Toast.LENGTH_LONG).show()
        }
        val speakText = reply.speakText?.trim().orEmpty()
        val fallbackKey = reply.say?.takeIf { it.isNotBlank() }
        val hasSpeech = speakText.isNotEmpty() || fallbackKey != null
        if (!hasSpeech) {
            // 纯文本回复不用开口：立即结束，避免白等 Dialog 的 3 秒兜底
            turnPhase = "done"
            awaitingSpeech = false
            inDialogSession = false
            Log.i(TAG, "回复无需播报，直接完成 sid=$speechId")
            if (reply.endSession) {
                Log.i(TAG, "结束对话回复无需播报，灵动岛立即收起 sid=$speechId")
                com.example.carlauncher.plugin.IslandVoiceBridge.idle(host)
            } else {
                com.example.carlauncher.plugin.IslandVoiceBridge.done(host, text, reply.text, cloud, reply.display)
            }
            VoiceMediaDuck.restore(appCtx, "无播报回复结束")
            return
        }
        // 回复已确定，但动态 TTS 还没合成完/播放器还没起播：先显示准备状态，
        // 等 SpeakService 回传 ACTION_SPEAK_STARTED 再切 speaking。
        turnPhase = "preparing"
        awaitingSpeech = true
        com.example.carlauncher.plugin.IslandVoiceBridge.preparing(host, text, reply.text, cloud, reply.display)
        scheduleSpeechFailsafe(speechId)
        if (speakText.isNotEmpty() && canUseVoiceCloud()) {
            speakDynamic(host.applicationContext, speakText, fallbackKey ?: "ok", speechId, reply.endSession, reply.longAnswer)
        } else {
            val key = fallbackKey ?: "status_on_screen"
            val ok = VoiceBridge.speak(host.applicationContext, key, speechId, reply.endSession)
            if (!ok) {
                Log.w(TAG, "预录播报发送失败 key=$key")
                onSpeechFinished(speechId, "预录播报发送失败")
            }
        }
    }

    /**
     * 只给 AI 的 answer / clarify 合成动态语音。网络和解码都离开主线程；失败时回退
     * 语音 APK 里原来的通用提示音，保证固定短反馈和离线路径完全不受影响。
     */
    private fun speakDynamic(
        app: Context,
        speakText: String,
        fallbackKey: String,
        speechId: Long,
        endSession: Boolean = false,
        longAnswer: Boolean = false
    ) {
        val parts = if (longAnswer && VoiceBridge.supportsAnswerTail(app)) VoiceResponse.split(speakText) else null
        val job = waitForCloud(speechId, 7_000L) {
            cancelTail()
            if (awaitingSpeech && !VoiceBridge.speak(app, fallbackKey, speechId, endSession))
                onSpeechFinished(speechId, "语音合成超时")
        }
        ttsExecutor.execute {
            val t0 = SystemClock.elapsedRealtime()
            val outcome = runCatching { AiVoiceClient.synthesizeSpeech(app, parts?.first ?: speakText, job::track) }
            val audio = outcome.getOrNull()
            val error = outcome.exceptionOrNull()
            main.post {
                if (!acceptCloud(job) || !isTurnCurrent(speechId) || !awaitingSpeech) {
                    Log.i(TAG, "丢弃过期语音合成结果 sid=$speechId")
                    return@post
                }
                if (audio != null && audio.isNotEmpty()) {
                    val elapsed = SystemClock.elapsedRealtime() - t0
                    Log.i(TAG, "动态回复音频就绪: bytes=${audio.size} 耗时=${elapsed}ms")
                    if (!VoiceBridge.speakAudio(app, audio, fallbackKey, speechId, endSession, parts != null)) {
                        cancelTail()
                        Log.w(TAG, "动态播报发送失败，回退预录提示音: $fallbackKey")
                        if (!VoiceBridge.speak(app, fallbackKey, speechId, endSession)) {
                            onSpeechFinished(speechId, "动态播报发送失败")
                        }
                    }
                } else {
                    cancelTail()
                    val cloudError = error as? CloudServiceException
                    Log.w(TAG, "动态回复合成失败，回退预录提示音: $fallbackKey kind=${cloudError?.kind.orEmpty()}")
                    if (cloudError != null && cloudError.isKeyIssue) {
                        // 动态合成失败时只有预录提示音，声音上听不出原因；用 Toast 明确告知
                        CloudIssueNotifier.notify(
                            app,
                            cloudError.service.ifBlank { "tts" },
                            cloudError.message ?: "语音合成服务异常",
                            "，已改用预录提示音"
                        )
                    }
                    if (!VoiceBridge.speak(app, fallbackKey, speechId, endSession)) {
                        onSpeechFinished(speechId, "回退播报发送失败")
                    }
                }
            }
        }
        if (parts != null) {
            val part = AnswerTail(speechId)
            answerTail = part
            ttsExecutor.execute {
                if (part.job.isCancelled()) return@execute
                val bytes = runCatching { AiVoiceClient.synthesizeSpeech(app, parts.second, part.job::track) }.getOrNull()
                main.post {
                    if (answerTail !== part || !isTurnCurrent(speechId)) return@post
                    part.audio = bytes
                    part.ready = true
                    sendTailIfReady()
                }
            }
        }
    }

    private fun scheduleSpeechFailsafe(speechId: Long) {
        clearSpeechFailsafe()
        val r = Runnable {
            if (isTurnCurrent(speechId) && awaitingSpeech) {
                Log.w(TAG, "播报完成回调超时，强制收尾 sid=$speechId")
                onSpeechFinished(speechId, "播报收尾超时兜底")
            }
        }
        speechFailsafe = r
        main.postDelayed(r, SPEECH_FAILSAFE_MS)
    }

    private fun onSpeechFinished(speechId: Long, reason: String) {
        if (speechId == 0L || speechId != turnSeq) {
            Log.i(TAG, "忽略过期播报完成 sid=$speechId current=$turnSeq")
            return
        }
        if (!awaitingSpeech && turnPhase == "done") return
        cancelTail()
        clearSpeechFailsafe()
        awaitingSpeech = false
        turnPhase = "done"
        Log.i(TAG, "播报结束（$reason）sid=$speechId")
        NavPick.onSpoken(speechId, reason == "播报完成回调" && navStartedId == speechId)
        val wasEndSession = turnEndSession
        turnEndSession = false
        if (wasEndSession) {
            // 收尾语（“没事儿了/算了/谢谢/再见”等）：不再展示 done 停留倒计时，
            // 直接切 idle，灵动岛若本轮由语音自动展开，会立刻缩回胶囊（常驻固定除外）。
            Log.i(TAG, "结束对话，灵动岛立即收起 sid=$speechId")
            com.example.carlauncher.plugin.IslandVoiceBridge.idle(appCtx)
        } else {
            com.example.carlauncher.plugin.IslandVoiceBridge.done(appCtx, turnText, turnReply, turnCloud)
        }
        maybeRestoreDuck(reason)
    }

    /** 用户点桌面麦克风：先建立一轮语音会话并立即展开灵动岛，再拉起语音服务 */
    fun beginManual(ctx: Context) {
        beginTurn("手动麦克风")
        VoiceUi.busyStart()
        com.example.carlauncher.plugin.IslandVoiceBridge.listening(ctx)
        VoiceMediaDuck.duck(ctx, "手动麦克风")
        Log.i(TAG, "手动麦克风触发语音 sid=$turnSeq")
    }

    /**
     * 用户显式取消 / 看门狗收尾：作废在途 AI 与 TTS、停收音和播报、清灵动岛并恢复音乐。
     * 可重复调用。
     */
    fun cancel(ctx: Context, reason: String) {
        SceneVoice.reset()
        VoiceContext.clear()
        main.removeCallbacks(expireHistory)
        NavPick.dismiss()
        clearSpeechFailsafe()
        clearPendingRequests()
        aiRequestId.incrementAndGet()
        VoiceIntent.invalidateMedia()
        turnSeq = speechRequestId.incrementAndGet()
        turnPhase = "idle"
        turnText = ""
        turnReply = ""
        awaitingSpeech = false
        inDialogSession = false
        turnHadBegin = false
        turnEndSession = false
        turnCloud = false
        Log.i(TAG, "取消语音会话（$reason）")
        runCatching { VoiceBridge.stopSpeaking(ctx) }
        VoiceUi.busyEnd()
        com.example.carlauncher.plugin.IslandVoiceBridge.idle(ctx)
        VoiceMediaDuck.restore(ctx, reason)
    }

    /** Application.onCreate 调一次。重复调用安全，进程内只注册一次 */
    fun init(app: Context) {
        appCtx = app.applicationContext
        com.example.carlauncher.service.MicVoiceOverlayService.stop(appCtx)
        VoiceMediaDuck.init(appCtx)
        if (registered) return
        registered = true
        val filter = IntentFilter().apply {
            addAction(VoiceBridge.ACTION_TEXT)
            addAction(VoiceBridge.ACTION_STATE)
            addAction(VoiceBridge.ACTION_WAKE)
            addAction(VoiceBridge.ACTION_WAKE_PRE)
            addAction(VoiceBridge.ACTION_LEVEL)
            addAction(VoiceBridge.ACTION_PARTIAL)
            addAction(VoiceBridge.ACTION_ASR_SERVICE)
            addAction(VoiceBridge.ACTION_SPEAK_STARTED)
            addAction(VoiceBridge.ACTION_SPEAK_DONE)
            addAction(VoiceBridge.ACTION_EXTRA_DUCK)
            addAction(VoiceBridge.ACTION_WALLPAPER_LINK)
            addAction(AecHost.ACTION_SPAWN)
        }
        com.example.carlauncher.util.EcosystemIpc.registerReceiver(app.applicationContext, rx, filter)
        Log.i(TAG, "进程级语音接收器已注册")
        // 语音 App 的联动开关存在它自己那边；桌面进程启动时主动问一次，防止离线期间改过开关丢同步
        VoiceBridge.queryVoiceWallpaperLink(app.applicationContext)
    }

    /** Activity onResume 时把自己交上来，负责 Toast 和页面回调 */
    fun attach(act: android.app.Activity) {
        activityRef = WeakReference(act)
    }

    fun detach(act: android.app.Activity) {
        if (activityRef.get() === act) activityRef = WeakReference(null)
    }
}
