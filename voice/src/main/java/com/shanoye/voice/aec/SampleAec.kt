package com.shanoye.voice.aec

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 逐样本归一化 LMS（NLMS），AEC 的线性部分。
 *
 * 为什么不用分块/频域：这台机器上 PBFDAF 在理想输入下也会发散（自检里 Wmax 3 秒涨到 1e9，
 * 同一算法 numpy 复刻能稳定 -30dB），时域分块版也一样（预测增益失控，残差比近端还响）。
 * 逐样本 NLMS 是教科书里最笨但也最不容易写错的那种，numpy 复刻一遍就能对着数：
 * 理想条件下 1024 抽头收敛到 w[0]=0.364（真值 0.37），残差干净。
 *
 * 代价是算力：1024 抽头 × 16000 样本/秒 ≈ 33M 乘加/秒，Kotlin 在车机上跑得动。
 * 结构上只有一个环形 buffer + 一个权重数组，没有 FFT、没有分块边界，出错面最小。
 */
class SampleAec(val taps: Int = 1024) {

    init {
        require(Integer.bitCount(taps) == 1) { "taps 必须是 2 的幂" }
    }

    /** 权重：w[j] 对应 x(t-j) */
    private val w = DoubleArray(taps)

    /** 参考信号环形缓冲：xr[hp] 是最新的 x(t)，x(t-j) = xr[(hp + j) & mask] */
    private val xr = DoubleArray(taps)
    private var hp = 0
    private val mask = taps - 1

    /** 步长：0.3 在 numpy 复刻里既快又稳（0.5 会抖，0.1 收敛太慢） */
    var mu = 0.3
        private set

    /** 双讲保护系数：人说话时把步长压下来，别把话音学成回声 */
    var dtdScale = 1.0
        private set

    @Volatile
    var wMax = 0.0
        private set

    @Volatile
    var echoDb = -120.0
        private set

    var blocks = 0L
        private set

    /** 调试用：前几个抽头的权重，确认收敛位置和幅度 */
    fun debugW(): String =
        "taps=$taps w0=${String.format("%.4f", w[0])} w1=${String.format("%.4f", w[1])} " +
            "w2=${String.format("%.4f", w[2])} w36=${String.format("%.4f", w[36 % taps])}"

    fun reset() {
        java.util.Arrays.fill(w, 0.0)
        java.util.Arrays.fill(xr, 0.0)
        hp = 0
        wMax = 0.0
        echoDb = -120.0
        blocks = 0
    }

    /**
     * 处理一块。[near] 麦克风、[far] 参考、[out] 残差（去掉回声后），长度都是 block。
     */
    fun processBlock(near: DoubleArray, far: DoubleArray, out: DoubleArray) {
        val n = near.size

        // 双讲判据：近端峰值明显高于参考窗口峰值，说明有人说话
        var nearPeak = 0.0
        for (i in 0 until n) {
            val a = abs(near[i])
            if (a > nearPeak) nearPeak = a
        }
        var farPeak = 0.0
        for (j in 0 until taps) {
            val a = abs(xr[j])
            if (a > farPeak) farPeak = a
        }
        for (i in 0 until n) {
            val a = abs(far[i])
            if (a > farPeak) farPeak = a
        }
        dtdScale = if (farPeak > 200.0 && nearPeak > farPeak * 0.5) 0.05 else 1.0

        var ySum = 0.0
        var mx = wMax

        for (i in 0 until n) {
            // 1) 入窗
            hp = (hp - 1) and mask
            val x = far[i]
            xr[hp] = x

            // 2) 预测 + 窗口能量
            var y = 0.0
            var pw = 1e-6
            var k = hp
            var j = 0
            while (j < taps) {
                val xv = xr[k]
                y += w[j] * xv
                pw += xv * xv
                k = (k + 1) and mask
                j++
            }

            // 3) 残差
            val e = near[i] - y
            out[i] = e
            ySum += y * y

            // 4) 更新：w += mu * e * x / ||x||²
            val g = mu * dtdScale * e / pw
            k = hp
            j = 0
            while (j < taps) {
                val nw = w[j] + g * xr[k]
                w[j] = nw
                val a = abs(nw)
                if (a > mx) mx = a
                k = (k + 1) and mask
                j++
            }
        }

        wMax = mx
        // 兜底限幅：正常收敛时 |w| 在 0.5 以下，超过就是出问题了
        if (mx > 0.9) {
            val k2 = 0.9 / mx
            for (j in 0 until taps) w[j] *= k2
            wMax = 0.9
        }

        val rms = sqrt(ySum / n)
        echoDb = if (rms < 1e-9) -120.0 else 20.0 * log10(rms / 32768.0)
        blocks++
    }
}
