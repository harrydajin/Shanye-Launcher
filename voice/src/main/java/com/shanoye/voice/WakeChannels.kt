package com.shanoye.voice

import kotlin.math.abs
import kotlin.math.log10

/** Physical input order is device specific. Every downstream stereo consumer expects [reference, mic]. */
internal enum class WakeInput(val text: String) {
    RIGHT("右声道"), LEFT("左声道"), MONO("单声道");

    fun normalize(stereo: ByteArray) {
        if (this != LEFT) return
        var i = 0
        while (i + 3 < stereo.size) {
            val b0 = stereo[i]
            val b1 = stereo[i + 1]
            stereo[i] = stereo[i + 2]
            stereo[i + 1] = stereo[i + 3]
            stereo[i + 2] = b0
            stereo[i + 3] = b1
            i += 4
        }
    }
}

/** Statistics only. No speech is retained, sent to a detector, or written to disk during calibration. */
internal class WakeChannels {
    enum class Result(val input: WakeInput?, val message: String) {
        LEFT(WakeInput.LEFT, "人声主要来自左侧，已选左声道。"),
        RIGHT(WakeInput.RIGHT, "人声主要来自右侧，已选右声道。"),
        MONO(null, "系统没有返回双声道数据。可尝试单声道和系统回声消除。"),
        SILENT(null, "没有检测到足够的声音，请靠近麦克风说话后重试。"),
        SAME(null, "左右声道内容几乎相同，无法分离播放声。建议用单声道。"),
        UNCLEAR(null, "未能区分麦克风和播放声，请暂停音乐，在安静时重试。")
    }

    private var frames = 0
    private var active = 0
    private var leftOnly = 0
    private var rightOnly = 0
    private var copies = 0
    private var peakLeft = 0
    private var peakRight = 0
    private var lastWindow = -1L
    @Volatile private var seen = -1L

    // Windows of 37.5 or 40 ms. Remove DC before comparing power. A loud channel alone
    // is not enough evidence if the other one is a scaled or phase-inverted copy.
    @Synchronized fun accept(bytes: ByteArray, now: Long, calibrating: Boolean) {
        val count = bytes.size / 4
        if (count == 0) return
        if (lastWindow < 0 || now - lastWindow >= 800L) {
            peakLeft = 0
            peakRight = 0
            lastWindow = now
        }
        var l = 0L
        var r = 0L
        var ll = 0L
        var rr = 0L
        var lr = 0L
        for (i in 0 until count) {
            val j = i * 4
            val a = bytes[j].toInt() and 255 or (bytes[j + 1].toInt() shl 8)
            val b = bytes[j + 2].toInt() and 255 or (bytes[j + 3].toInt() shl 8)
            peakLeft = maxOf(peakLeft, abs(a))
            peakRight = maxOf(peakRight, abs(b))
            if (calibrating) {
                l += a
                r += b
                ll += a * a
                rr += b * b
                lr += a * b
            }
        }
        seen = now
        if (!calibrating) return
        frames++
        if (frames <= 5) return // discard the recorder's switch-on transient
        val size = count.toDouble()
        val p = (ll - l.toDouble() * l / size) / size
        val q = (rr - r.toDouble() * r / size) / size
        if (maxOf(p, q) < 64.0 * 64) return
        val cross = (lr - l.toDouble() * r / size) / size
        active++
        when {
            p > 1 && q > 1 && cross * cross > 0.985 * p * q -> copies++
            p >= 16 * q -> leftOnly++
            q >= 16 * p -> rightOnly++
        }
    }

    @Synchronized fun result(): Result = when {
        frames < 10 -> Result.MONO
        active < 9 -> Result.SILENT
        copies * 4 >= active * 3 -> Result.SAME
        leftOnly >= 9 && leftOnly * 5 >= active * 4 && rightOnly <= 1 -> Result.LEFT
        rightOnly >= 9 && rightOnly * 5 >= active * 4 && leftOnly <= 1 -> Result.RIGHT
        else -> Result.UNCLEAR
    }

    private fun peak(value: Int) = if (value == 0) "无声" else
        (20 * log10(value / 32768.0)).toInt().toString() + " dBFS"

    @Synchronized fun levels(now: Long): String {
        if (seen < 0 || now - seen > 1800) return "等待双声道输入"
        return "左 ${peak(peakLeft)}　右 ${peak(peakRight)}"
    }
}
