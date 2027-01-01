package com.example.carwallpaper

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * 壁纸运行时性能监控：统计渲染帧间隔，持续低于目标帧率或卡顿占比超限时
 * 输出日志、一次性提示并通知渲染线程临时降低磨砂特效；同时通过 ContentProvider
 * 暴露最近一次窗口数据与最近超限记录，便于壁纸管理页或调试命令查看。
 */
object WallpaperPerfMonitor {
    private const val TAG = "CarWallpaperPerf"

    /** 单次统计窗口时长 */
    private const val WINDOW_NS = 3_000_000_000L
    /** 切换壁纸/恢复可见后的预热时间，避免加载抖动误报 */
    private const val WARMUP_NS = 2_500_000_000L
    /** 相邻两次提示的最小间隔 */
    private const val WARN_COOLDOWN_NS = 180_000_000_000L
    /** 超过该间隔视为暂停/切后台，不计入帧间隔；放宽到 2 秒，避免极慢壁纸（<2 FPS）被误判为暂停 */
    private const val MAX_INTERVAL_NS = 2_000_000_000L
    /** 低于该平均帧率判定为性能超限 */
    private const val MIN_FPS = 15f
    /** 单帧超过该时长视为卡顿帧 */
    private const val JANK_FRAME_NS = 100_000_000L
    /** 卡顿帧占比超限阈值 */
    private const val JANK_RATIO_LIMIT = 0.40f
    /** 至少采样这么多帧才评估（极低帧率下也能在 3 秒窗口附近触发） */
    private const val MIN_EVAL_FRAMES = 5
    private const val MAX_RECENT_EVENTS = 5

    data class LimitEvent(
        val timeMs: Long,
        val fps: Float,
        val avgFrameMs: Float,
        val maxFrameMs: Long,
        val jankRatio: Float,
        val reason: String,
    )

    data class Snapshot(
        val active: Boolean,
        val engine: String,
        val width: Int,
        val height: Int,
        val fps: Float,
        val avgFrameMs: Float,
        val maxFrameMs: Long,
        val jankRatio: Float,
        val frames: Long,
        val overLimit: Boolean,
        val reason: String,
        val updatedAt: Long,
        val renderer: String,
        val pssMb: Float,
        val javaHeapMb: Float,
        val recentEvents: List<LimitEvent>,
    )

    private val lock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private var appCtx: Context? = null
    private var activityManager: ActivityManager? = null
    private var renderer = ""
    private var engine = ""
    private var width = 0
    private var height = 0
    private var active = false

    private var lastFrameNs = 0L
    private var warmupUntilNs = 0L
    private var windowDurationNs = 0L
    private var windowFrames = 0
    private var windowJank = 0
    private var windowMaxNs = 0L
    private var totalFrames = 0L

    private var fps = 0f
    private var avgFrameMs = 0f
    private var maxFrameMs = 0L
    private var jankRatio = 0f
    private var overLimit = false
    private var reason = ""
    private var updatedAt = 0L
    private var lastWarnNs = 0L
    private var wasOverLimit = false
    private var pendingOverLimitSignal = false
    private var pssMb = 0f
    private var javaHeapMb = 0f
    private val recentEvents = ArrayList<LimitEvent>()

    fun setContext(ctx: Context) {
        synchronized(lock) {
            if (appCtx == null) {
                appCtx = ctx.applicationContext
                activityManager = appCtx?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            }
        }
    }

    fun setRenderer(name: String) {
        synchronized(lock) { renderer = name }
    }

    /**
     * 渲染线程每帧调用后检查：从上次检查以来是否发生过性能超限，
     * 若发生则返回 true（只消费一次），用于触发临时性能降级。
     */
    fun consumeOverLimitSignal(): Boolean = synchronized(lock) {
        val v = pendingOverLimitSignal
        pendingOverLimitSignal = false
        v
    }

    /** 切换壁纸引擎/重新进入可见状态时调用，清空窗口并开始预热。 */
    fun onEngineLoaded(engineName: String) {
        val now = System.nanoTime()
        synchronized(lock) {
            engine = engineName
            active = true
            lastFrameNs = 0L
            warmupUntilNs = now + WARMUP_NS
            resetWindowLocked()
            totalFrames = 0L
            fps = 0f
            avgFrameMs = 0f
            maxFrameMs = 0L
            jankRatio = 0f
            overLimit = false
            reason = ""
            wasOverLimit = false
            pendingOverLimitSignal = false
            updatedAt = System.currentTimeMillis()
        }
    }

    /** 壁纸不可见/停用时暂停统计；保留最近一次结果供查看。 */
    fun pause() {
        synchronized(lock) {
            active = false
            lastFrameNs = 0L
            resetWindowLocked()
        }
    }

    private fun resetWindowLocked() {
        windowDurationNs = 0L
        windowFrames = 0
        windowJank = 0
        windowMaxNs = 0L
    }

    private fun sampleMemoryLocked() {
        activityManager?.let { am ->
            runCatching {
                val infos = am.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))
                val info = infos?.firstOrNull()
                if (info != null && info.totalPss > 0) pssMb = info.totalPss / 1024f
            }
        }
        runCatching {
            val rt = Runtime.getRuntime()
            javaHeapMb = (rt.totalMemory() - rt.freeMemory()) / 1048576f
        }
    }

    /** 每渲染一帧调用一次（渲染线程）。 */
    fun onFrame(engineName: String, w: Int, h: Int): Float? {
        val now = System.nanoTime()
        var completed: Float? = null
        var toastMsg: String? = null
        synchronized(lock) {
            if (engine != engineName || !active) {
                if (engine != engineName) {
                    fps = 0f
                    avgFrameMs = 0f
                    maxFrameMs = 0L
                    jankRatio = 0f
                    updatedAt = 0L
                    overLimit = false
                    reason = ""
                }
                engine = engineName
                active = true
                width = w
                height = h
                lastFrameNs = now
                warmupUntilNs = now + WARMUP_NS
                resetWindowLocked()
                totalFrames = 0L
                pendingOverLimitSignal = false
                return null
            }
            width = w
            height = h
            val prev = lastFrameNs
            lastFrameNs = now
            if (prev == 0L) return null
            val delta = now - prev
            if (delta <= 0L || delta > MAX_INTERVAL_NS) {
                // 暂停/切后台/断帧跳过，不误判
                resetWindowLocked()
                return null
            }
            if (now < warmupUntilNs) {
                resetWindowLocked()
                return null
            }
            totalFrames++
            windowFrames++
            windowDurationNs += delta
            if (delta > JANK_FRAME_NS) windowJank++
            if (delta > windowMaxNs) windowMaxNs = delta

            if (windowDurationNs >= WINDOW_NS && windowFrames >= MIN_EVAL_FRAMES) {
                val windowMs = windowDurationNs / 1_000_000.0
                val avgMs = windowMs / windowFrames
                val newFps = (1000.0 / avgMs).toFloat()
                val newJank = windowJank.toFloat() / windowFrames
                val maxMs = windowMaxNs / 1_000_000L
                val lowFps = newFps < MIN_FPS
                val highJank = newJank > JANK_RATIO_LIMIT
                val bad = lowFps || highJank
                val why = when {
                    lowFps && highJank -> "帧率偏低且卡顿偏多"
                    lowFps -> "平均帧率偏低"
                    highJank -> "卡顿帧占比偏高"
                    else -> ""
                }
                fps = newFps
                completed = newFps
                avgFrameMs = avgMs.toFloat()
                maxFrameMs = maxMs
                jankRatio = newJank
                overLimit = bad
                reason = why
                updatedAt = System.currentTimeMillis()
                sampleMemoryLocked()
                if (bad && !wasOverLimit) {
                    pendingOverLimitSignal = true
                    val ev = LimitEvent(
                        timeMs = updatedAt,
                        fps = newFps,
                        avgFrameMs = avgMs.toFloat(),
                        maxFrameMs = maxMs,
                        jankRatio = newJank,
                        reason = why,
                    )
                    recentEvents.add(0, ev)
                    while (recentEvents.size > MAX_RECENT_EVENTS) recentEvents.removeAt(recentEvents.size - 1)
                    Log.w(
                        TAG,
                        "性能超限: $engineName ${w}x$h fps=%.1f avg=%.1fms max=%dms jank=%.0f%% ($why)".format(
                            newFps, avgMs, maxMs, newJank * 100f
                        )
                    )
                    if (engineName != "lake_compat" && now - lastWarnNs >= WARN_COOLDOWN_NS) {
                        lastWarnNs = now
                        toastMsg = "当前壁纸渲染偏慢（约 ${newFps.roundToInt()} FPS），已临时降低磨砂特效"
                    }
                } else if (!bad && wasOverLimit) {
                    Log.i(
                        TAG,
                        "性能恢复: $engineName ${w}x$h fps=%.1f avg=%.1fms jank=%.0f%%".format(
                            newFps, avgMs, newJank * 100f
                        )
                    )
                }
                wasOverLimit = bad
                resetWindowLocked()
            }
        }
        toastMsg?.let { msg ->
            val ctx = synchronized(lock) { appCtx }
            if (ctx != null) {
                mainHandler.post {
                    runCatching { Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
                }
            }
        }
        return completed
    }

    fun snapshot(): Snapshot = synchronized(lock) {
        Snapshot(
            active = active,
            engine = engine,
            width = width,
            height = height,
            fps = fps,
            avgFrameMs = avgFrameMs,
            maxFrameMs = maxFrameMs,
            jankRatio = jankRatio,
            frames = totalFrames,
            overLimit = overLimit,
            reason = reason,
            updatedAt = updatedAt,
            renderer = renderer,
            pssMb = pssMb,
            javaHeapMb = javaHeapMb,
            recentEvents = recentEvents.toList(),
        )
    }
}
