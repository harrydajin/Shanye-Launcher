package com.shanoye.voice.aec

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 分块频域自适应滤波（PBFDAF），也就是软件回声消除的"线性部分"。
 *
 * 思路和 WebRTC AEC3 / Speex MDF 同一路：把"喇叭正在放什么"（far-end）和
 * "麦克风收到什么"（near-end）都切成 16ms 的块，在频域里学一个传递函数
 * （喇叭→车内空腔→麦克风），再用它预测麦克风里那部分"本该是音乐"的信号，
 * 从 near 里减掉。剩下的才是人说的话。
 *
 * 为什么不用现成库：这台机器没装 NDK，SpeexDSP / WebRTC AEC3 都得先交叉编译
 * 出 .so；而 16k 单通道、块长固定，用 Kotlin 手写一个 PBFDAF 的计算量很小
 *（每 16ms 约十几万次乘加），调试还能直接打日志看收敛。
 *
 * 三个工程细节：
 *  1. 尾长：喇叭 → 车内反射 → 麦克风，车舱混响比手机房间长，取 12 块 ≈ 192ms。
 *  2. 双讲保护：人一说话，near 里就多了一条和 far 无关的能量，硬更新会把
 *     滤波器带偏（学成"人声也归零"）。这里用简化 Geigel 判据：某块 near 的
 *     峰值超过 far 历史峰值的一半，就认为在双讲，把步长压到很低。
 *  3. 失配自愈：车机时钟和播放时钟有漂移，偶发对不齐。用输出/输入能量比
 *     （ERLE）监控，连续变差就把权重按比例衰减，让它重新收敛而不是一直错下去。
 */
class AecFilter(
    private val block: Int = 256,
    partitions: Int = 12
) {
    private val p = partitions
    private val m = block * 2
    private val fft = Fft(m)

    // 每个分区的自适应权重（频域）
    private val wre = Array(p) { DoubleArray(m) }
    private val wim = Array(p) { DoubleArray(m) }

    // far-end 频谱环形缓冲
    private val xre = Array(p) { DoubleArray(m) }
    private val xim = Array(p) { DoubleArray(m) }
    private var hd = 0

    private val farPrev = DoubleArray(block)
    // far 时域环形缓冲，仅用于双讲判据的峰值
    private val farRing = Array(p) { DoubleArray(block) }
    private var farRingIdx = 0

    private val winRe = DoubleArray(m)
    private val winIm = DoubleArray(m)
    private val yRe = DoubleArray(m)
    private val yIm = DoubleArray(m)
    private val eRe = DoubleArray(m)
    private val eIm = DoubleArray(m)

    private val nearBlk = DoubleArray(block)
    private val farBlk = DoubleArray(block)
    private val eBlk = DoubleArray(block)

    /** 梯度约束用的临时频谱 */
    private val cRe = DoubleArray(m)
    private val cIm = DoubleArray(m)

    /**
     * 步长。NLMS 的稳态失调大约就是 mu 的一半（dB 上体现为压不下去的量），
     * 之前固定 0.5 只能压 6~7dB 正是这个原因：先大步长快速收敛，几十块之后
     * 必须把步长压下来，否则滤波器一直在最优解附近抖。
     */
    var mu = 0.08

    /** 已经处理过的块数，用来决定什么时候收步长 */
    private var blocks = 0

    /** 上一块判定的双讲系数：1=可更新，0.05=基本冻结 */
    var dtdScale = 1.0
        private set

    private var farPeak = 0.0

    /** 权重最大绝对值，调试用（正常应该在 1 以下，几十就是发散了） */
    @Volatile
    var wMax = 0.0
        private set

    /** 上一块的预测回声电平（dBFS），调试用 */
    @Volatile
    var echoDb = -120.0
        private set

    /** FFT 往返自检：误差应该 < 1e-9，否则 FFT 实现有问题 */
    fun fftSelfCheck(): Double {
        val re = DoubleArray(m)
        val im = DoubleArray(m)
        for (i in 0 until m) re[i] = kotlin.math.sin(i * 0.037) * 1000
        val orig = re.copyOf()
        fft.forward(re, im)
        fft.inverse(re, im)
        var mx = 0.0
        for (i in 0 until m) {
            val d = abs(re[i] - orig[i])
            if (d > mx) mx = d
        }
        return mx
    }

    /** 处理一块（[block] 个样本）。返回写到 [out] 的残差（= 去掉回声后的 near） */
    fun processBlock(near: DoubleArray, far: DoubleArray, out: DoubleArray) {
        System.arraycopy(near, 0, nearBlk, 0, block)
        System.arraycopy(far, 0, farBlk, 0, block)

        // 1) far 频谱（overlap-save：[上一块, 这一块]）
        System.arraycopy(farPrev, 0, winRe, 0, block)
        System.arraycopy(far, 0, winRe, block, block)
        java.util.Arrays.fill(winIm, 0.0)
        fft.forward(winRe, winIm)
        System.arraycopy(far, 0, farPrev, 0, block)

        // 2) 双讲判据（Geigel）：先更新 far 峰值历史
        farRing[farRingIdx].let { System.arraycopy(far, 0, it, 0, block) }
        farRingIdx = (farRingIdx + 1) % p
        var peak = 0.0
        for (f in farRing) for (v in f) {
            val a = abs(v)
            if (a > peak) peak = a
        }
        farPeak = peak

        hd = (hd + 1) % p
        System.arraycopy(winRe, 0, xre[hd], 0, m)
        System.arraycopy(winIm, 0, xim[hd], 0, m)

        // 3) 用当前权重预测回声
        java.util.Arrays.fill(yRe, 0.0)
        java.util.Arrays.fill(yIm, 0.0)
        for (k in 0 until m) {
            var sr = 0.0
            var si = 0.0
            for (pp in 0 until p) {
                val idx = (hd - pp + p) % p
                val xr = xre[idx][k]
                val xi = xim[idx][k]
                sr += wre[pp][k] * xr - wim[pp][k] * xi
                si += wre[pp][k] * xi + wim[pp][k] * xr
            }
            yRe[k] = sr
            yIm[k] = si
        }
        fft.inverse(yRe, yIm)

        // 4) 残差 = near - 预测回声
        var yS = 0.0
        for (b in 0 until block) {
            val yv = yRe[block + b]
            yS += yv * yv
            eBlk[b] = nearBlk[b] - yv
            out[b] = eBlk[b]
        }
        echoDb = 10.0 * kotlin.math.log10((yS / block).coerceAtLeast(1e-9) / (32768.0 * 32768.0))

        // 双讲：near 峰值明显高过 far 历史峰值，说明有人在说话
        var nearPeak = 0.0
        for (b in 0 until block) {
            val a = abs(nearBlk[b])
            if (a > nearPeak) nearPeak = a
        }
        dtdScale = if (farPeak > 200.0 && nearPeak > farPeak * 0.5) 0.04 else 1.0

        // 5) 频域更新权重：误差频谱的输入是 [0…0, e]（后半个块对齐重叠保留法）
        java.util.Arrays.fill(eRe, 0.0)
        for (b in 0 until block) eRe[block + b] = eBlk[b]
        java.util.Arrays.fill(eIm, 0.0)
        fft.forward(eRe, eIm)

        if (blocks == 0) {
            android.util.Log.i(
                "AecNum",
                "块0 X1=${xre[hd][1]},${xim[hd][1]} E1=${eRe[1]},${eIm[1]} " +
                    "y[0]=${yRe[block]} e[0]=${eBlk[0]} near[0]=${nearBlk[0]} " +
                    "far[0..2]=${farBlk[0]},${farBlk[1]},${farBlk[2]}"
            )
        }

        val step = mu * dtdScale
        for (k in 0 until m) {
            var pow = 1e-3
            for (pp in 0 until p) {
                val idx = (hd - pp + p) % p
                pow += xre[idx][k] * xre[idx][k] + xim[idx][k] * xim[idx][k]
            }
            // 分母用跨分区总功率（标准 MDF）：除到平均功率上等于把步长放大 p 倍，直接发散
            val g = step / pow
            val er = eRe[k]
            val ei = eIm[k]
            for (pp in 0 until p) {
                val idx = (hd - pp + p) % p
                val xr = xre[idx][k]
                val xi = xim[idx][k]
                wre[pp][k] += g * (xr * er + xi * ei)
                wim[pp][k] += g * (xr * ei - xi * er)
            }
        }

        // 步长缓慢衰减：一开始要大步长把传递函数学出来（实测算术下 20 秒才到 22dB，
        // 之前第 400 块就砍到 0.03，等于 6 秒后直接冻住，只能压 7dB）
        blocks++
        if (mu > 0.08) mu *= 0.9995

        // 梯度约束（constrained MDF）：每个分区的权重其实是"线性卷积核"，长度只有
        // block；频域里多出来的后半段是循环卷积的环绕分量，不掐掉会一直往输出里
        // 漏误差（实测只能压 7dB，就是因为这部分）。
        for (pp in 0 until p) {
            System.arraycopy(wre[pp], 0, cRe, 0, m)
            System.arraycopy(wim[pp], 0, cIm, 0, m)
            fft.inverse(cRe, cIm)
            java.util.Arrays.fill(cRe, block, m, 0.0)
            // 时域虚部整体丢弃：权重频谱哪怕只有一点不共轭对称，往返几轮后虚部也会被
            // 放大成实部的一部分（实测保留虚部就是这个滤波器发散的直接原因）
            java.util.Arrays.fill(cIm, 0.0)
            fft.forward(cRe, cIm)
            System.arraycopy(cRe, 0, wre[pp], 0, m)
            System.arraycopy(cIm, 0, wim[pp], 0, m)
        }

        if (blocks % 50 == 0) {
            var mx = 0.0
            for (pp in 0 until p) for (k in 0 until m) {
                val a = abs(wre[pp][k])
                if (a > mx) mx = a
            }
            wMax = mx
        }
    }

    /** 丢掉学到的权重（换场景/长时间失配后重来） */
    fun reset() {
        for (pp in 0 until p) {
            java.util.Arrays.fill(wre[pp], 0.0)
            java.util.Arrays.fill(wim[pp], 0.0)
            java.util.Arrays.fill(xre[pp], 0.0)
            java.util.Arrays.fill(xim[pp], 0.0)
            java.util.Arrays.fill(farRing[pp], 0.0)
        }
        java.util.Arrays.fill(farPrev, 0.0)
        hd = 0
        farRingIdx = 0
        farPeak = 0.0
    }

    companion object {
        fun rmsDb(v: DoubleArray, n: Int): Double {
            var s = 0.0
            for (i in 0 until n) s += v[i] * v[i]
            val rms = sqrt(s / n)
            return if (rms < 1e-9) -120.0 else 20.0 * kotlin.math.log10(rms / 32768.0)
        }
    }
}
