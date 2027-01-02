package com.shanoye.voice

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * 一次唤醒后的连续对话。
 *
 * 以前是「唤醒 → 听一句 → 说完就散」，想再说一句话得重新喊一遍唤醒词。这里加一层
 * 会话状态：一次唤醒最多连说 [MAX_TURNS] 句，每句回答播完自动把麦克风接回来，
 * 中途不出声就收尾。
 *
 * 状态为什么放在语音进程而不是让桌面驱动：收音本来就是语音端自己的事；让桌面
 * 每轮回一次 `startService` 在它退到后台时会被系统拦（`Background start not
 * allowed`），之前播报就踩过这个坑，不再重复。
 *
 * 时序（和桌面的配合）：
 *  唤醒命中 → 播「我在」→ 开麦 → 回传文字 → 桌面执行并播回答
 *      → 回答播完（或 1.5 秒没等到回话）→ 再开麦 …… 直到没声 / 到轮次上限
 */
object Dialog {

    private const val TAG = "Dialog"

    /** 一次唤醒最多连说几句（含第一句） */
    private const val MAX_TURNS = 3

    /** 回传文字后等桌面开口的最长时间；覆盖桌面 AI 14s、动态 TTS 7s 和本地回读余量，避免过早续麦 */
    private const val REPLY_WAIT_MS = 28000L

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var active = false

    @Volatile
    private var turns = 0

    @Volatile
    private var waitingReply = false

    /** 兼容旧字段：现在听懂了也会继续多轮（最多 MAX_TURNS），不再回答完就收尾 */
    @Volatile
    private var doneAfterReply = false

    /** 本轮会话是否已经为"开口了但没识别出"提示过一次“没听清” */
    @Volatile
    private var blankPrompted = false

    enum class BlankAction {
        /** 不在连续对话里，交给调用方按普通收音处理 */
        NONE,
        /** 第一次没听清：让桌面播一次提示，播完（或兜底超时）再续麦 */
        PROMPT,
        /** 已经提示过或再次没内容：直接结束，不再重复播报 */
        END
    }

    private var onSessionEnd: (() -> Unit)? = null

    private var appCtx: Context? = null

    private val replyFallback = Runnable {
        if (waitingReply) {
            waitingReply = false
            Log.i(TAG, "等桌面回话超时，收尾")
            finish()
        }
    }

    fun isActive(): Boolean = active

    /**
     * 是不是"接着上一句"的续麦。
     *
     * 续麦和首次听用的是两套耐心：首次可以等用户慢慢开口，续麦时用户
     * 不说话基本就是不想说了 —— 收音那边据此把「等开口」压到 3 秒，
     * 避免浮层一直挂着。
     */
    fun isContinuation(): Boolean = active && turns > 0

    /** 会话开始。重复命中唤醒词不再另起一轮 */
    fun start(ctx: Context, onEnd: (() -> Unit)?) {
        if (active) return
        appCtx = ctx.applicationContext
        active = true
        navPick = false
        turns = 0
        waitingReply = false
        doneAfterReply = false
        blankPrompted = false
        onSessionEnd = onEnd
        Log.i(TAG, "会话开始")
    }

    /**
     * 一句识别结果到手。
     *
     * 一次唤醒支持最多 [MAX_TURNS] 轮，正常听懂后回答播完会自动续麦，
     * 用户不说话（静音超时）或再次空白才收尾。
     *
     * @return true 表示会话已接管收尾（继续对话或已经发过 END），调用方不用再发；
     *         false 表示当前不在会话里，按老逻辑发 END 收工。
     */
    fun onText(ctx: Context, text: String): Boolean {
        if (!active) return false
        appCtx = ctx.applicationContext
        if (text.isBlank()) {
            onBlank(ctx)
            return true
        }
        turns++
        // 即使桌面暂时没有回复或旧桌面把它当成选点失败，也不得续麦。
        doneAfterReply = com.example.carshared.SpokenControls.endsDialog(text)
        Log.i(TAG, "第 $turns 句（${text.length} 字，收尾=$doneAfterReply）")
        waitingReply = true
        main.removeCallbacks(replyFallback)
        main.postDelayed(replyFallback, if (doneAfterReply) 1800L else REPLY_WAIT_MS)
        return true
    }

    /**
     * 一句识别结果为空（用户开过口但没识别出来）。
     *
     * 整个会话只提示一次“没听清”，且等这次提示播完再续麦，避免提示音被自己
     * 麦克风录进去；第二次仍为空直接安静收尾，不再重复播报。
     */
    fun onBlank(ctx: Context): BlankAction {
        if (!active) return BlankAction.NONE
        appCtx = ctx.applicationContext
        turns++
        if (blankPrompted) {
            Log.i(TAG, "第 $turns 句仍没有内容，直接收尾不再重复提示")
            finish()
            return BlankAction.END
        }
        blankPrompted = true
        Log.i(TAG, "第 $turns 句没有内容，提示一次后继续听")
        waitingReply = true
        main.removeCallbacks(replyFallback)
        main.postDelayed(replyFallback, REPLY_WAIT_MS)
        return BlankAction.PROMPT
    }

    /** 一直没开口（静音超时）：不播"没听清"，直接安静收尾 */
    fun onSilence(ctx: Context): Boolean {
        if (!active) return false
        appCtx = ctx.applicationContext
        Log.i(TAG, "等待开口超时，安静收尾")
        finish()
        return true
    }

    /** 桌面开始播回答了，取消「等不到回话」的兜底 */
    private var navPick = false
    fun choosingPlace(): Boolean = active && navPick
    fun ending(): Boolean = active && doneAfterReply

    fun resumeSelection(ctx: Context, onEnd: () -> Unit) {
        if (active) return
        start(ctx, onEnd)
        navPick = true
        openMic()
    }

    fun holdForSelection() {
        if (!choosingPlace()) return
        waitingReply = true
        main.removeCallbacks(replyFallback)
        main.postDelayed(replyFallback, REPLY_WAIT_MS)
    }

    fun onReplyStarted(navigation: Boolean = false) {
        navPick = active && navigation
        if (!waitingReply) return
        waitingReply = false
        main.removeCallbacks(replyFallback)
    }

    /**
     * 本轮回复是收尾语（“没事儿了”“算了”“再见”等）：播完后直接结束会话，
     * 不再续麦回到“请说话…”。由 SpeakService 按桌面带的 EXTRA_END_SESSION 调用。
     */
    fun markDoneAfterReply() {
        if (!active) return
        doneAfterReply = true
        Log.i(TAG, "标记本轮回复后结束对话")
    }

    /** 桌面这句回答播完了：听懂了就收尾，没听懂才续麦 */
    fun onReplyDone(ctx: Context) {
        if (!active) return
        appCtx = ctx.applicationContext
        if (doneAfterReply || turns >= (if (navPick) 8 else MAX_TURNS)) {
            finish()
            return
        }
        openMic()
    }

    /**
     * 播报中被人声或唤醒词打断：保留会话，立刻准备听下一句。
     * 被中断的那句回答不再算完整的一轮，退回已用轮次，避免连续插话很快耗尽 MAX_TURNS。
     */
    fun onBargeIn() {
        if (!active) return
        doneAfterReply = false
        waitingReply = false
        blankPrompted = false
        main.removeCallbacks(replyFallback)
        if (turns > 0) turns--
        Log.i(TAG, "播报被插话打断，保留会话准备收音（剩余轮次 ${MAX_TURNS - turns}）")
    }

    /** 收尾：发 END 让桌面收浮层、恢复音乐，并让唤醒服务重新挂上 KWS */
    fun finish() {
        if (!active) return
        active = false
        waitingReply = false
        doneAfterReply = false
        blankPrompted = false
        main.removeCallbacks(replyFallback)
        Log.i(TAG, "会话结束")
        appCtx?.let {
            VoiceBridge.sendState(it, VoiceBridge.STATE_END)
            PluginReport.standby(it, VoiceBridge.wakeWord(it))
        }
        val end = onSessionEnd
        onSessionEnd = null
        end?.invoke()
    }

    /** 语音被停（灭屏等）时静默丢弃，不发 END，也不回调重新挂麦 */
    fun abandon() {
        active = false
        waitingReply = false
        doneAfterReply = false
        blankPrompted = false
        main.removeCallbacks(replyFallback)
        onSessionEnd = null
    }

    private fun openMic() {
        val ctx = appCtx ?: return
        // 已经有一轮收音在跑（比如回答播完时上一轮还没收尾），不要再叠一层
        if (VoiceEngine.isListening()) {
            Log.i(TAG, "麦克风已在收音，跳过续麦")
            return
        }
        runCatching {
            ctx.startForegroundService(
                Intent(VoiceBridge.ACTION_LISTEN).setPackage(ctx.packageName)
            )
        }.onFailure {
            Log.w(TAG, "续麦失败", it)
            finish()
        }
    }
}
