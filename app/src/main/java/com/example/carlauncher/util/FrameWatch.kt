package com.example.carlauncher.util

import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer

/**
 * 长帧抓栈。
 *
 * 车机上偶发 500~900ms 的长帧，gfxinfo 只能告诉我们"有这一帧"，说不清是
 * 谁把主线程按住了。这里用最省的办法把答案抓出来：
 *
 *  - 主线程挂一个每帧回调，帧一过就把时间戳刷一次；
 *  - 另起一条守护线程每 60ms 看一眼这个时间戳，超过阈值没被刷新，
 *    就说明主线程这一段正卡着，立刻把它当前的调用栈打到 logcat。
 *
 * 抓的是"卡住那一刻"的栈，不是恢复之后的栈，所以能直接看到是 su、
 * 图片解码、布局还是 GC。开销是一帧一次 long 赋值 + 每秒十几次比较，
 * 可以常态开着；日志按 COOLDOWN 去重，不会把 logcat 刷满。
 */
object FrameWatch {

    private const val TAG = "FrameWatch"

    /** 超过这么多毫秒没出帧就算一次长帧（16ms 一帧，250ms 已经是掉 15 帧） */
    private const val GAP_MS = 250L

    /** 同一个长帧只报一次，报完歇两秒，避免连续报同一段栈 */
    private const val COOLDOWN_MS = 2_000L

    @Volatile private var lastFrame = 0L
    @Volatile private var lastReport = 0L
    @Volatile private var started = false

    /** 主线程当前在做什么的粗描述，由业务侧在关键阻塞段前后打点（可选） */
    @Volatile var stage: String = ""

    fun start() {
        if (started) return
        started = true
        lastFrame = SystemClock.uptimeMillis()

        val mainLooper = Looper.getMainLooper()
        val choreographer = Choreographer.getInstance()
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                lastFrame = SystemClock.uptimeMillis()
                choreographer.postFrameCallback(this)
            }
        }
        choreographer.postFrameCallback(cb)

        Thread({
            while (true) {
                try {
                    Thread.sleep(60L)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                val now = SystemClock.uptimeMillis()
                val gap = now - lastFrame
                if (gap >= GAP_MS && now - lastReport >= COOLDOWN_MS) {
                    lastReport = now
                    val where = stage
                    Log.w(
                        TAG,
                        "主线程 ${gap}ms 没出帧" + if (where.isNotEmpty()) "（阶段：$where）" else ""
                    )
                    mainLooper.thread.stackTrace.take(45).forEach { Log.w(TAG, "    at $it") }
                }
            }
        }, "frame-watch").apply { isDaemon = true }.start()

        Log.i(TAG, "长帧监控已启动，阈值 ${GAP_MS}ms")
    }
}
