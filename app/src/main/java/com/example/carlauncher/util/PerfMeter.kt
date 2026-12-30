package com.example.carlauncher.util

import android.os.SystemClock
import android.view.Choreographer

/**
 * 一个极轻的现场仪表：主线程帧率 + 单次触摸投递耗时。
 *
 * 加它不是为了让界面好看，是为了把"卡"拆开看：
 *   - 底栏数字稳在 55~60，但地图拖动还是跟不上 → 卡在应用绘制或 GPU 合成；
 *   - 底栏数字掉到 20~30 → 主线程被打满，问题在 CPU 侧；
 *   - 触摸那一项几百毫秒 → 还在走 shell 注入，没吃到直投。
 *
 * 只有三种组合分开，才知道下一步改哪儿。以前全靠"感觉卡"，
 * 每轮都在猜，成本太高。
 */
object PerfMeter {

    @Volatile
    var fps: Int = 0
        private set

    /** 最近一次触摸投递耗时（毫秒）。直投应在个位数，shell 注入是三位数 */
    @Volatile
    var touchMs: Long = -1
        private set

    private var frameCount = 0
    private var windowStart = 0L
    private var running = false
    private var cb: Choreographer.FrameCallback? = null

    fun start() {
        if (running) return
        running = true
        windowStart = SystemClock.uptimeMillis()
        frameCount = 0
        val choreographer = Choreographer.getInstance()
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                frameCount++
                val now = SystemClock.uptimeMillis()
                val dt = now - windowStart
                if (dt >= 1000L) {
                    fps = (frameCount * 1000L / dt).toInt()
                    frameCount = 0
                    windowStart = now
                }
                if (running) choreographer.postFrameCallback(this)
            }
        }
        cb = callback
        choreographer.postFrameCallback(callback)
    }

    fun stop() {
        running = false
        cb = null
        fps = 0
    }

    fun recordTouch(ms: Long) {
        // 平滑一下，单次抖动不影响读数
        touchMs = if (touchMs < 0) ms else (touchMs * 3 + ms) / 4
    }
}
