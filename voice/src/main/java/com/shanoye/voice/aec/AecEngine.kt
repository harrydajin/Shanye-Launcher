package com.shanoye.voice.aec

import android.content.Context
import android.util.Log
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 语音链路的上游"净化"：把麦克风里那部分音乐减掉，交给唤醒引擎 / 识别。
 *
 * 分工：
 *   [RefTap]    拿"喇叭在放什么"（root 抓的混音）
 *   [AecFilter] 学喇叭→麦克风的传递函数并减掉
 *   [AecEngine] 把 20ms 的参考帧和 80ms 的录音帧对齐，按 16ms 块过滤波器，
 *               再按实测能量报 ERLE（回声抑制量），用来判断到底有没有效果。
 *
 * 没有参考流（没 root / tap 没起来）时整体旁路，绝不动原始音频。
 */
object AecEngine {

    private const val TAG = "Aec"
    private const val BLOCK = 256

    /** 互相关用的参考历史长度：4 秒（真实链路里播放头到喇叭出声可能差到 1 秒以上） */
    private const val FAR_HIST = 64000

    /**
     * 参考流开关，暂时关掉。
     *
     * 原因（实测，不是猜）：REMOTE_SUBMIX 抓混音会把媒体输出整个抢走 ——
     * `dumpsys audio` 里 STREAM_MUSIC 的 Devices 从 `headphone` 变成 `remote_submix`，
     * 麦克风电平同时从 -40 dBFS 掉到 -68.7 dBFS，等于抓参考的时候音乐被静音了。
     * 三条替代路也都堵着：AudioPlaybackCapture 要 MediaProjection（进程一重启就失效）、
     * 自建 AudioPolicy 要 Context 且要 MODIFY_AUDIO_ROUTING（普通应用没有）、
     * 系统 AEC effect 拿不到媒体参考波形。
     * 所以这里默认只把滤波器留在原地，等参考信号的方案定下来再打开。
     */
    /**
     * 效验台（AecLab）自放自收那条路，只用于算法自测。
     *
     * 真实使用时必须关掉：它会自己拉起效验台循环播测试音，这首歌会和用户正在听的
     * 音乐一起进麦克风，参考反而更乱。现在真实参考走 [RefSongSource]（桌面报曲目、
     * 这里解码），不需要它。要复测算法时再临时改成 true。
     */
    private const val ENABLE_REF_TAP = false

    /** 第二级高通系数：fc=250Hz @16k，exp(-2π*250/16000)。只用于互相关诊断，不进滤波器 */
    private val HP_A = 0.9065

    // ---- 现成库：SpeexDSP mdf ----
    /** mdf 的块长（样本数），320 = 20ms@16k */
    private const val FRAME = 320

    /** 滤波尾长（样本数），8000 = 500ms，覆盖喇叭→麦克风的整段延迟 */
    private const val FILTER_LEN = 8000

    /**
     * 近端与参考的短时相关系数门控阈值（未启用，见 processInner 里的说明）。
     */
    private const val DT_CORR = 0.65

    private var speexHandle = 0L
    private var errCount = 0

    /** 双讲放行统计 */
    private var dtFrames = 0
    private var dtLogAt = 0L
    private val nearS = ShortArray(FRAME)
    private val farS = ShortArray(FRAME)
    private val outS = ShortArray(FRAME)

    /** 是否已经具备工作条件 */
    @Volatile
    var ready = false
        private set

    /** 累计统计 */
    private var sumIn = 0.0
    private var sumOut = 0.0
    private var sumFar = 0.0
    private var farAll = 0.0
    private var farFrameCount = 0L
    private var guardFrames = 0
    private var nSamples = 0L
    private var bypassFrames = 0
    private var lastLog = 0L
    private var procCalls = 0L
    private var procSamples = 0L

    /** 延迟候选（毫秒），每 5 秒换一个去试 */
    private val DELAY_CANDIDATES_MS = IntArray(31) { it * 10 }
    private var delayIdx = 0
    private var bestErle = -99.0
    private var bestDelay = 0
    private var segSamples = 0L
    private var delaySince = 0L
    private var fftCheckedAt = 0L

    /** 自检开关：放这个文件就开（app 自己的外部目录，adb 可写） */
    private val SELF_FLAG = java.io.File("/sdcard/Android/data/com.shanoye.voice/files/selftest")
    private var selfCached = false
    private var selfCheckedAt = 0L

    private fun selfTest(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - selfCheckedAt > 3000) {
            selfCheckedAt = now
            selfCached = runCatching { SELF_FLAG.exists() }.getOrDefault(false)
        }
        return selfCached
    }

    /** 终极自检：不碰参考流，自己在内部造 far，验证滤波器本身 */
    private val SELF_FLAG2 = java.io.File("/sdcard/Android/data/com.shanoye.voice/files/selftest2")
    private var self2Cached = false
    private var self2CheckedAt = 0L
    private var synthPhase = 0

    private fun selfTest2(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - self2CheckedAt > 3000) {
            self2CheckedAt = now
            self2Cached = runCatching { SELF_FLAG2.exists() }.getOrDefault(false)
        }
        return self2Cached
    }

    private fun synthFar(n: Int): ShortArray {
        val out = ShortArray(n)
        for (i in 0 until n) {
            val t = (synthPhase + i).toDouble() / 16000.0
            var v = 3000 * kotlin.math.sin(2 * Math.PI * 440 * t)
            v += 1500 * kotlin.math.sin(2 * Math.PI * 137 * t)
            v += 4000 * (((synthPhase + i) * 1103515245 + 12345) and 0x7FFF) / 32768.0 - 2000
            out[i] = v.toInt().coerceIn(-32768, 32767).toShort()
        }
        synthPhase += n
        return out
    }

    /** 最近一次报告的 ERLE（dB），给上层做判断 */
    @Volatile
    var lastErle = 0.0
        private set

    fun attach(ctx: Context) {
        if (ready) return
        // 引擎本身照常启用：参考优先来自桌面正在放的那首歌（RefSongSource），
        // 这条路不需要效验台。ENABLE_REF_TAP 只决定要不要顺带把"自放自收"的
        // 效验台也拉起来（复测算法时才开），不开不影响歌曲参考。
        if (ENABLE_REF_TAP) RefTap.start(ctx)
        appCtx = ctx.applicationContext
        ready = true
        lastLog = android.os.SystemClock.elapsedRealtime()
        Log.i(TAG, "AEC 已就绪，参考来自桌面曲目${if (ENABLE_REF_TAP) "（效验台同时开）" else ""}")
    }

    /**
     * 处理一帧（16bit LE PCM，16000Hz 单声道）。返回同样长度的新数组。
     * 参考流不可用时原样返回，调用方无需分支。
     */
    fun process(frame: ByteArray): ByteArray {
        if (!ready) return frame
        val samples = frame.size / 2
        if (samples < BLOCK) return frame
        procCalls++
        procSamples += samples
        val now = android.os.SystemClock.elapsedRealtime()

        // 延迟不再写死：由下面每 6 秒一次的互相关直接估出来（autoDelayFrames），
        // 因为"播放头到喇叭出声"这段差多少，取决于 AudioTrack 缓冲深度，测一次就固定了，
        // 但不同机器/不同通路差别很大（实测同一台机器上能差到 1 秒以上）。

        // 内部合成自检：完全绕开参考流，far 自己造，near = 0.37 倍
        if (selfTest2()) {
            val far2 = synthFar(samples)
            val near2 = ShortArray(samples) { (far2[it] * 0.37).toInt().toShort() }
            runFilter(near2, far2, samples, now)
            return frame
        }

        // 关键：参考必须按"顺序游标"取，保证是一路连续信号。
        // 之前用 latestDelayed 每次取"最后 N 帧"，处理节奏与 20ms 帧率一有偏差就漏帧，
        // 拼出来的参考与真实音频相关只有 0.17，Speex 自然学不到东西。
        // 参考来源优先级：
        // 1) 桌面正在放歌 → 用桌面报来的曲目自己解码出的 PCM（真实音乐，零权限路线）
        // 2) 效验台 AecLab 的 FIFO —— 只留给自放自收的自测
        val far = RefSongSource.take(samples) ?: RefTap.takeSequential(samples)
        if (far == null) {
            // 参考流还没到位：旁路，但照样按周期报告，方便看是不是一直卡在这里
            bypassFrames++
            if (now - lastLog >= 3000) {
                Log.i(TAG, "AEC 参考为空，整段旁路（参考${if (RefTap.isAlive()) "在线" else "断开"}，" +
                    "旁路 $bypassFrames 帧，丢帧 ${RefTap.dropped}）")
                sumIn = 0.0; sumOut = 0.0; nSamples = 0; bypassFrames = 0
                lastLog = now
            }
            return frame
        }

        val near = ShortArray(samples)
        for (i in 0 until samples) {
            near[i] = (((frame[i * 2 + 1].toInt() shl 8) or (frame[i * 2].toInt() and 0xFF))).toShort()
        }
        // 自检：把"麦克风"换成参考的 0.37 倍（模拟一条干净的传播路径），
        // 这样能单独验证滤波器本身能不能收敛，不与真实声学混在一起看
        if (selfTest()) {
            for (i in 0 until samples) near[i] = (far[i] * 0.37).toInt().toShort()
        }
        // 诊断：每 6 秒算一次 near 与 far 历史的最大归一化互相关。
        // 峰值低 = 麦克风里根本没有这段音乐的成分（相关无意义，怎么调都压不掉）；
        // 峰值高 = 只是延迟没对上，把 lag 写死进延迟候选就能收敛。
        // corrAt 初值 0 时 now 是开机毫秒数（很大），会被当成"已经过了 6 秒"，
        // 第一帧就跑去算，历史里只有一帧数据、其余全是 0 —— 必须先落一次基准时间。
        if (corrAt == 0L) corrAt = now
        if (!selfTest() && !selfTest2() && now - corrAt >= 6000) {
            corrAt = now
            pushFarHistory(far)
            pushNearHistory(near)
            logCorrelation()
        } else if (!selfTest() && !selfTest2()) {
            pushFarHistory(far)
            pushNearHistory(near)
        }
        // 说明：试过用"近端 vs 参考"的短时相关做双讲门控，行不通——
        // 近端比参考晚 60~80ms，20ms 窗口内根本对不齐，纯音乐时相关也只有 0.1~0.2，
        // 会把 AEC 全程放行（等于关掉）。双讲判据交给 Speex 自己的 DTD，
        // 参数层面用 libspeexaec 里降低的 ECHO_SUPPRESS 来保证判错时不把人声压死。
        return runFilter(near, far, samples, now) ?: frame
    }

    // ---------------- 互相关诊断 ----------------

    private val farHist = ShortArray(FAR_HIST)
    private var farHistPos = 0
    private val nearHist = ShortArray(FAR_HIST)
    private var nearHistPos = 0
    private var corrAt = 0L

    private fun pushFarHistory(far: ShortArray) {
        farHistPos = pushRing(farHist, farHistPos, far)
    }

    private fun pushNearHistory(near: ShortArray) {
        nearHistPos = pushRing(nearHist, nearHistPos, near)
    }

    private fun pushRing(ring: ShortArray, pos: Int, src: ShortArray): Int {
        var p = pos
        var n = src.size
        var off = 0
        if (n > FAR_HIST) { off = n - FAR_HIST; n = FAR_HIST }
        val space = FAR_HIST - p
        if (n <= space) {
            System.arraycopy(src, off, ring, p, n)
            p += n
            if (p == FAR_HIST) p = 0
        } else {
            System.arraycopy(src, off, ring, p, space)
            System.arraycopy(src, off + space, ring, 0, n - space)
            p = n - space
        }
        return p
    }

    private fun flatOf(ring: ShortArray, pos: Int): ShortArray {
        val flat = ShortArray(FAR_HIST)
        for (i in 0 until FAR_HIST) flat[i] = ring[(pos + i) % FAR_HIST]
        return flat
    }

    private var autoDelayFrames = 0
    private var autoDelayMs = 0
    private var appCtx: android.content.Context? = null
    private var dumpedSamples = false

    private fun logCorrelation() {
        // 互相关必须和滤波器吃同一份信号：原始参考里 40~300Hz 占九成能量，
        // 而麦克风对这段几乎没有响应（差 40~50dB），拿原始信号算相关只有 0.1，
        // 延迟就永远定不出来。先按同样的 250Hz 高通再算。
        val flat = hpf(flatOf(farHist, farHistPos))
        val nearFlat = hpf(flatOf(nearHist, nearHistPos))
        // 在近端历史里挑一小段能量最强的（避开音乐静音段，否则相关系数没有意义）
        val win = 1280
        var bestStart = 0
        var bestPow = 0.0
        var st = 0
        while (st + win <= FAR_HIST) {
            var p = 0.0
            var i = 0
            while (i < win) {
                val v = nearFlat[st + i].toDouble()
                p += v * v
                i++
            }
            if (p > bestPow) { bestPow = p; bestStart = st }
            st += 320
        }
        if (bestPow < 1e-6) return
        val seg = ShortArray(win)
        System.arraycopy(nearFlat, bestStart, seg, 0, win)
        val nearPow = bestPow
        var bestLag = 0
        var best = 0.0
        var lag = 0
        while (lag + win <= FAR_HIST) {
            var dot = 0.0
            var farPow = 0.0
            var i = 0
            while (i < win) {
                val f = flat[lag + i].toDouble()
                dot += f * seg[i]
                farPow += f * f
                i++
            }
            if (farPow > 1e-6) {
                val c = dot / sqrt(nearPow * farPow)
                if (abs(c) > abs(best)) {
                    best = c
                    bestLag = lag
                }
            }
            lag += 20
        }
        // 两段在同一时间轴上：near 段起点 bestStart、far 段起点 bestLag。
        // d>0 说明回声比参考晚 d 个样本，把参考按 d 再往后挪才对齐。
        val dSamples = bestStart - bestLag
        val dMs = dSamples * 1000 / 16000
        if (best > 0.5) {
            val cand = ((dSamples + 160) / 320).coerceIn(0, 50)
            // 突变保护：真实声学延迟不会自己跳（除非换输出通道），
            // 之前峰值 0.25 就采用、允许一次跳到 1000ms，音乐里重复段落一糊
            // 就会定出 480ms 这种假延迟，AEC 整段失效、压制从 20dB 掉到 7dB。
            if (autoDelayFrames == 0 || abs(cand - autoDelayFrames) <= 10) {
                autoDelayFrames = cand
                autoDelayMs = autoDelayFrames * 20
                Log.i(TAG, "互相关：峰值 ${fmt(best)}，回声比参考晚 ${dMs}ms → 采用延迟 ${autoDelayMs}ms")
            } else {
                Log.i(TAG, "互相关：峰值 ${fmt(best)}，候选延迟 ${cand * 20}ms 与当前 " +
                    "${autoDelayMs}ms 差太大，保持当前值")
            }
        } else {
            Log.i(TAG, "互相关：峰值 ${fmt(best)}，太弱不足以定延迟（当前 ${autoDelayMs}ms）")
        }
        // 一次性把两份历史落到私有目录：在线看到的相关只有 0.1~0.2，离线用文件算却有 0.7~0.8，
        // 必须确认"进算法的 far/near"和"存盘的那两份"是不是同一回事
        if (!dumpedSamples) {
            dumpedSamples = true
            runCatching {
                val dir = appCtx?.filesDir
                if (dir != null) {
                    java.io.File(dir, "ingame_far.pcm").writeBytes(toBytes(flat))
                    java.io.File(dir, "ingame_near.pcm").writeBytes(toBytes(nearFlat))
                    Log.i(TAG, "已 dump 在线 far/near（各 ${flat.size} 样本）")
                }
            }.onFailure { Log.w(TAG, "dump 失败：${it.message}") }
        }
    }

    /** 与 runFilter 内部同一条两级高通，只用于互相关前的预处理 */
    private fun hpf(a: ShortArray): ShortArray {
        val out = ShortArray(a.size)
        var x1 = 0.0
        var y1 = 0.0
        var x1b = 0.0
        var y1b = 0.0
        for (i in a.indices) {
            val v = a[i].toDouble()
            val s1 = v - x1 + 0.995 * y1
            x1 = v; y1 = s1
            val s2 = s1 - x1b + HP_A * y1b
            x1b = s1; y1b = s2
            out[i] = s2.toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private fun toBytes(a: ShortArray): ByteArray {        val b = ByteArray(a.size * 2)
        for (i in a.indices) {
            b[i * 2] = (a[i].toInt() and 0xFF).toByte()
            b[i * 2 + 1] = ((a[i].toInt() shr 8) and 0xFF).toByte()
        }
        return b
    }

    private fun pow(a: ShortArray): Double {
        var s = 0.0
        for (v in a) s += v.toDouble() * v
        return s
    }

    /** 滤波 + 统计，自检和正式两条路共用 */
    private fun runFilter(near: ShortArray, far: ShortArray, samples: Int, now: Long): ByteArray? {
        if (samples < FRAME) return null
        if (speexHandle == 0L) {
            speexHandle = SpeexAec.nativeCreate(FRAME, FILTER_LEN, 16000)
            if (speexHandle == 0L) {
                Log.e(TAG, "SpeexDSP 初始化失败，本段旁路")
                return null
            }
            Log.i(TAG, "滤波器：SpeexDSP mdf，块 ${FRAME} 样本，尾长 ${FILTER_LEN * 1000 / 16000}ms（现成库，非自研）")
        }
        val out = ShortArray(samples)
        var pos = 0
        while (pos + FRAME <= samples) {
            System.arraycopy(near, pos, nearS, 0, FRAME)
            System.arraycopy(far, pos, farS, 0, FRAME)
            val r = try {
                SpeexAec.nativeProcess(speexHandle, nearS, farS, outS)
            } catch (e: Throwable) {
                if (errCount++ < 3) Log.e(TAG, "Speex 处理异常：${e.message}", e)
                -1
            }
            if (r == 0) {
                System.arraycopy(outS, 0, out, pos, FRAME)
            } else {
                System.arraycopy(near, pos, out, pos, FRAME)
            }
            pos += FRAME
        }
        while (pos < samples) {
            out[pos] = near[pos]
            pos++
        }

        // 统计：只统计有回声音量的帧（安静时比没意义，还会把 ERLE 拉成负数）
        var inS = 0.0
        var outS = 0.0
        for (i in 0 until samples) {
            inS += near[i].toDouble() * near[i]
            outS += out[i].toDouble() * out[i]
        }
        var farS = 0.0
        for (i in 0 until samples) {
            farS += far[i].toDouble() * far[i]
        }
        // 发散保护：残差比近端还响，说明这一段在帮倒忙，退回近端原样。
        // 宁可这一帧没消回声，也不能把爆音喂给唤醒引擎。
        if (outS > inS * 2.0) {
            for (i in 0 until samples) out[i] = near[i]
            outS = inS
            guardFrames++
        }
        val inRms = sqrt(inS / samples)
        if (inRms > 60) {
            sumIn += inS
            sumOut += outS
            sumFar += farS / samples
            nSamples += samples
        }
        farAll += farS / samples
        farFrameCount++
        if (now - lastLog >= 3000) {
            report(now)
        }

        val bytes = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val v = out[i].toInt()
            bytes[i * 2] = (v and 0xFF).toByte()
            bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun report(now: Long) {
        // 写端在每帧头里带了"这一帧的播出墙钟"，这里直接算出参考滞后多少毫秒。
        // 比互相关靠谱：FIFO 积压、播放缓冲、读线程落后全都算在里面。
        val lag = RefTap.lagMs()
        if (lag in 0..1200) {
            autoDelayFrames = ((lag + 10) / 20).toInt().coerceIn(0, 50)
            autoDelayMs = autoDelayFrames * 20
        }
        val farDb = if (farFrameCount > 0) {
            10 * log10((farAll / farFrameCount).coerceAtLeast(1e-9) / (32768.0 * 32768.0))
        } else {
            -99.0
        }
        if (nSamples > 0) {
            val inDb = 10 * log10((sumIn / nSamples).coerceAtLeast(1e-9) / (32768.0 * 32768.0))
            val outDb = 10 * log10((sumOut / nSamples).coerceAtLeast(1e-9) / (32768.0 * 32768.0))
            lastErle = inDb - outDb
            segSamples += nSamples
            Log.i(
                TAG, "AEC(Speex) in ${fmt(inDb)} dBFS → out ${fmt(outDb)} dBFS，" +
                    "压掉 ${fmt(lastErle)} dB（参考 ${fmt(farDb)} dBFS" +
                    "，延迟 ${autoDelayMs}ms，滞后 ${if (lag >= 0) "${lag}ms" else "?"}" +
                    "，护栏 $guardFrames 帧，参考跳帧 ${RefTap.seqDrops}" +
                    "，" + (if (RefTap.isAlive()) "在线" else "断开") +
                    "，旁路 $bypassFrames 帧）"
            )
        } else {
            Log.i(
                TAG, "AEC 静默期（近端低于门限），参考 ${fmt(farDb)} dBFS" +
                    "，${if (RefTap.isAlive()) "在线" else "断开"}，旁路 $bypassFrames 帧"
            )
        }
        sumIn = 0.0
        sumOut = 0.0
        sumFar = 0.0
        farAll = 0.0
        farFrameCount = 0
        nSamples = 0
        bypassFrames = 0
        guardFrames = 0
        lastLog = now
        if (procCalls > 0) {
            Log.i(TAG, "本段处理 $procCalls 次，平均每次 ${procSamples / procCalls} 样本（${procSamples * 1000 / procCalls / 16}ms）；参考缓冲 ${RefTap.debugState()}")
        }
        procCalls = 0
        procSamples = 0
    }

    private fun fmt(v: Double) = String.format("%.1f", v)
}
