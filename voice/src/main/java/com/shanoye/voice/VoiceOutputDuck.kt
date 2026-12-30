package com.shanoye.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * 语音会话期间的“额外压低”控制端（与系统 audio focus duck 同时生效，整轮保持）。
 *
 * 系统 audio focus duck 会把其它播放器压到约 20%，滑条再往下压的这部分由桌面执行：
 * 语音端只负责把档位通过 [VoiceBridge.ACTION_EXTRA_DUCK] 发给桌面，桌面从音频服务
 * 里找到正在播放音乐的 AudioTrack session，只给这些 session 挂均衡器衰减。
 *
 * 唤醒命中时立即下发，与系统 duck 一起压到位；之后唤醒应答、识别、AI 处理、回复播报
 * 以及连续对话续麦都保持同一档位，直到桌面在整轮会话结束时统一恢复。
 */
object VoiceOutputDuck {

    private const val TAG = "VoiceDuckOut"

    /** 极端情况下桌面恢复广播丢失时的兜底：不能让桌面侧的效果器永久挂着 */
    private const val MAX_ACTIVE_MS = 90_000L

    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())
    private var activePercent: Int? = null
    private var appCtx: Context? = null
    private val autoClear = Runnable { clear("超时兜底") }

    private fun armTimeout() {
        main.removeCallbacks(autoClear)
        main.postDelayed(autoClear, MAX_ACTIVE_MS)
    }

    /** 开始收音识别时调用：把额外压低档位发给桌面，由桌面只压音乐 session */
    fun enable(ctx: Context, percent: Int) {
        val app = ctx.applicationContext
        val p = VoiceBridge.normalizeDuckPercent(percent)
        synchronized(lock) {
            activePercent = p
            appCtx = app
        }
        armTimeout()
        VoiceBridge.sendExtraDuck(app, p)
        Log.i(TAG, "请求媒体专属额外压低 ${VoiceBridge.extraDuckDb(p)}dB（滑条 $p%）")
    }

    /** 识别结束/取消/服务收尾时调用；幂等 */
    fun clear(reason: String) {
        main.removeCallbacks(autoClear)
        val app: Context?
        val had: Int?
        synchronized(lock) {
            app = appCtx
            had = activePercent
            activePercent = null
        }
        if (had != null && app != null) {
            VoiceBridge.sendExtraDuck(app, 0)
            Log.i(TAG, "[$reason] 关闭媒体专属额外压低（滑条 $had%）")
        }
    }
}