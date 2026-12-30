package com.shanoye.voice.aec

import android.util.Log
import kotlin.math.max
import kotlin.math.min

/**
 * 时域分块 NLMS（Block LMS）。
 *
 * 为什么要有这个：频域 PBFDAF 在设备上反复发散（Wmax 3 秒涨 260 倍），而同一算法在 PC 上
 * 用 numpy 逐行复刻能稳定收敛到 17~22 dB。差异查了两天没定位，且找不到可信证据说明是算法
 * 结构问题。时域实现不用 FFT，不存在频域往返误差被迭代放大的可能，容错性好得多。
 *
 * 代价：算力。taps=2048 / block=256 时每块约 1M 次乘加，48~62 块/秒，约 50~65 MMAC/s。
 * 这个量级在车机上偏高但可接受（自检里实测能跟上实时）。
 */
class TimeAec(private val taps: Int = 2048, private val block: Int = 256) {

    companion object {
        private const val TAG = "AecTime"
        private const val MU = 0.03         // block NLMS 步长，先从稳的方向试
        private const val EPS = 1e-6
    }

    private val w = DoubleArray(taps)
    // 历史 + 新块连续摆放：xBuf[taps..taps+block) 是本块，前面是历史
    private val xBuf = DoubleArray(taps + block)
    private val y = DoubleArray(block)
    private val e = DoubleArray(block)
    private val g = DoubleArray(taps)
    private var primed = false

    private var muNow = MU
    private var echoDbV = -120.0
    private var wMaxV = 0.0
    private var blocks = 0L

    val echoDb: Double get() = echoDbV
    val wMax: Double get() = wMaxV
    val mu: Double get() = muNow
    val blockCount: Long get() = blocks

    fun reset() {
        java.util.Arrays.fill(w, 0.0)
        java.util.Arrays.fill(xBuf, 0.0)
        primed = false
        blocks = 0
        echoDbV = -120.0
        wMaxV = 0.0
        muNow = MU
    }

    fun processBlock(near: DoubleArray, far: DoubleArray, out: DoubleArray) {
        // 1) 历史前移，新块追加到尾部
        System.arraycopy(xBuf, block, xBuf, 0, taps)
        System.arraycopy(far, 0, xBuf, taps, block)
        if (!primed) {
            // 首块历史填 0：填成常数会让自相关矩阵近似秩 1，梯度方向长期不变，容易起步就发散
            java.util.Arrays.fill(xBuf, 0, taps, 0.0)
            primed = true
        }

        // 2) 预测 y[i] = Σ_j w[j] * x(taps + i - j)
        java.util.Arrays.fill(y, 0.0)
        for (j in 0 until taps) {
            val wj = w[j]
            if (wj == 0.0) continue
            val base = taps - j
            for (i in 0 until block) {
                y[i] += wj * xBuf[base + i]
            }
        }

        // 3) 误差
        for (i in 0 until block) {
            e[i] = near[i] - y[i]
            out[i] = e[i]
        }

        // 4) 回声电平（按全带宽 32768 折算）
        var yE = 0.0
        for (i in 0 until block) yE += y[i] * y[i]
        val yRms = kotlin.math.sqrt(yE / block)
        echoDbV = if (yRms < 1e-9) -120.0 else 20.0 * kotlin.math.log10(yRms / 32768.0)

        // 5) 双讲保护：近端峰值明显高于远端历史峰值时缩步长
        var nearPeak = 0.0
        for (i in 0 until block) nearPeak = max(nearPeak, kotlin.math.abs(near[i]))
        var farPeak = 0.0
        for (i in 0 until taps) farPeak = max(farPeak, kotlin.math.abs(xBuf[i]))
        val dtd = if (nearPeak > farPeak * 0.5) 0.05 else 1.0

        // 6) 梯度累加 g[j] = Σ_i e[i] * x(taps + i - j)
        java.util.Arrays.fill(g, 0.0)
        for (i in 0 until block) {
            val ei = e[i]
            if (ei == 0.0) continue
            val base = taps + i
            for (j in 0 until taps) {
                g[j] += ei * xBuf[base - j]
            }
        }

        // 7) 归一化：块 LMS 的梯度是 block 个样本累加出来的，分母必须是
        //    block × 块功率。之前误写成 powX*block/taps（多除了 taps=2048），
        //    有效步长被放大 2048 倍，实测 3 秒就把 Wmax 推到 1e87，输出冲到 -1 dBFS。
        var powX = 0.0
        for (i in 0 until taps) {
            val v = xBuf[i]
            powX += v * v
        }
        val denom = powX * block + EPS

        // 8) 权重更新
        val step = muNow * dtd / denom
        var mx = 0.0
        for (j in 0 until taps) {
            w[j] += step * g[j]
            val a = kotlin.math.abs(w[j])
            if (a > mx) mx = a
        }
        wMaxV = mx
        blocks++

        // 9) 兜底限幅：每块都查，宁可压不干净也不要输出满幅
        if (wMaxV > 0.5) {
            val k = 0.5 / wMaxV
            for (j in 0 until taps) w[j] *= k
            wMaxV = 0.5
        }
        // 10) 泄漏：极缓慢向 0 收，防止直流漂移
        if (blocks % 64L == 0L) {
            for (j in 0 until taps) w[j] *= 0.99995
        }
    }
}
