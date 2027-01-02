package com.shanoye.voice

/** Short peak hold lets a user see input changes without retaining or logging speech. */
internal class WakeInputLevel(stereo: Boolean = false) {
    private val channel = if (stereo) "双声道" else "单声道"
    @Volatile private var lastFrame = -1L
    @Volatile private var peak = 0
    @Volatile private var power = 0.0
    @Volatile private var overloadUntil = -1L
    private var windowStart = -1L

    fun accept(samples: FloatArray, now: Long) {
        if (samples.isEmpty()) return
        var high = 0f
        var sum = 0.0
        var saturated = 0
        for (v in samples) {
            val amplitude = kotlin.math.abs(v)
            high = maxOf(high, amplitude)
            sum += v * v
            if (amplitude >= 0.995f) saturated++
        }
        val framePower = sum / samples.size
        power = if (lastFrame < 0 || now - lastFrame > 350) framePower else power * .8 + framePower * .2
        if (saturated * 100 >= samples.size) overloadUntil = now + 1000
        val current = (high * 32768).toInt().coerceIn(0, 32768)
        if (windowStart < 0 || now - windowStart >= 900L) {
            windowStart = now
            peak = current
        } else if (current > peak) peak = current
        lastFrame = now
    }

    fun status(now: Long, running: Boolean): String {
        if (!running) return "暂未监听"
        if (lastFrame < 0 || now - lastFrame > 1800L) return "$channel · 等待音频输入"
        val value = peak
        if (value == 0) return "$channel · 未检测到声音"
        val db = (20 * kotlin.math.log10(value / 32768.0)).toInt()
        val rms = (10 * kotlin.math.log10(power.coerceAtLeast(1e-10))).toInt()
        val warning = if (now < overloadUntil) "\n输入接近过载，请降低音量再试" else ""
        return "$channel · 平均 $rms / 峰值 $db dBFS$warning"
    }
}
