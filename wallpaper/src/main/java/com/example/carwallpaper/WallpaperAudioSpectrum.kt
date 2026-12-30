package com.example.carwallpaper

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.Build
import android.util.Log
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow

/**
 * 壁纸音频频谱源。
 *
 * 从系统混音获取 FFT，整理成 64 段对数频带。山野渲染器通过 SceneLayer.audio
 * 接收频谱，取低频能量驱动画面亮度和粒子。
 *
 * 只有当前壁纸确实包含 g_AudioSpectrum 着色器时才启动 Visualizer，普通壁纸零开销。
 * Visualizer 需要 RECORD_AUDIO 运行时权限（只用于读取音频能量，不保存任何声音）；
 * 权限未授予时不会崩溃，界面侧申请到权限后下一次渲染会自动重试。
 */
object WallpaperAudioSpectrum {
    private const val TAG = "CarWallpaperSpectrum"
    private const val BANDS = 64
    private const val CAPTURE_SIZE = 1024
    private const val MIN_FREQ = 35f
    private const val MAX_FREQ = 16000f
    private const val PERMISSION_REQUEST_CODE = 0xA0D1
    private const val RETRY_INTERVAL_MS = 3000L
    private const val DEBUG_LOG = false

    private val lock = Any()
    private val owners = HashSet<String>()
    private var appCtx: Context? = null
    private var visualizer: Visualizer? = null
    private var lastAttemptAt = 0L
    private var lastWarnAt = 0L
    private var lastDebugAt = 0L
    private var callbackCount = 0L
    private var peakEnv = 0f
    private val rawBands = FloatArray(BANDS)
    private val smoothBands = FloatArray(BANDS)
    private val outBands = FloatArray(BANDS)
    private val bandRanges = Array(BANDS) { IntArray(2) }

    /** 主界面/详情页打开时调用；缺权限时申请一次，授权后渲染线程自动重试。 */
    fun requestPermissionIfNeeded(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            return true
        }
        runCatching {
            activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), PERMISSION_REQUEST_CODE)
        }
        return false
    }

    /** 注册一个正在渲染指定场景的持有者（壁纸服务 / 详情预览各用一个 owner 标识）。 */
    fun setOwnerActive(owner: String, context: Context, audioReactive: Boolean) {
        synchronized(lock) {
            appCtx = context.applicationContext
            if (!audioReactive) {
                owners.remove(owner)
                stopIfIdleLocked()
                return
            }
            owners.add(owner)
            ensureStartedLocked()
        }
    }

    fun clearOwner(owner: String) {
        synchronized(lock) {
            owners.remove(owner)
            stopIfIdleLocked()
        }
    }

    /** 把最近一帧 64 段频谱拷给调用方；无数据时全 0。 */
    fun fill(dst: FloatArray) {
        synchronized(lock) {
            if (visualizer == null && owners.isNotEmpty()) {
                ensureStartedLocked()
            }
            val n = min(dst.size, BANDS)
            System.arraycopy(outBands, 0, dst, 0, n)
            for (i in n until dst.size) dst[i] = 0f
        }
    }

    private fun ensureStartedLocked() {
        if (owners.isEmpty() || visualizer != null) return
        val ctx = appCtx ?: return
        val now = System.currentTimeMillis()
        if (now - lastAttemptAt < RETRY_INTERVAL_MS) return
        lastAttemptAt = now

        if (Build.VERSION.SDK_INT >= 23 &&
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            if (now - lastWarnAt > 30_000L) {
                lastWarnAt = now
                Log.w(TAG, "RECORD_AUDIO not granted, spectrum feedback disabled until allowed")
            }
            return
        }

        var vz: Visualizer? = null
        try {
            val maxSize = Visualizer.getCaptureSizeRange().last()
            val captureSize = min(CAPTURE_SIZE, maxSize)
            vz = Visualizer(0)
            vz.captureSize = captureSize
            val maxRate = Visualizer.getMaxCaptureRate().coerceAtLeast(10_000)
            val listener = object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(
                    visualizer: Visualizer?, waveform: ByteArray?, samplingRate: Int
                ) = Unit

                override fun onFftDataCapture(
                    visualizer: Visualizer?, fft: ByteArray?, samplingRate: Int
                ) {
                    if (fft != null && fft.isNotEmpty()) {
                        updateSpectrum(fft, samplingRate, captureSize)
                    }
                }
            }
            val ok = vz.setDataCaptureListener(listener, maxRate / 2, false, true)
            if (ok != Visualizer.SUCCESS) {
                Log.w(TAG, "Visualizer setDataCaptureListener returned $ok")
            }
            vz.enabled = true
            visualizer = vz
            Log.i(TAG, "Visualizer attached: session=0 capture=$captureSize rate=${maxRate / 2} result=$ok")
        } catch (t: Throwable) {
            Log.e(TAG, "Visualizer attach failed: $t")
            runCatching { vz?.release() }
            visualizer = null
        }
    }

    private fun stopIfIdleLocked() {
        if (owners.isNotEmpty()) return
        val vz = visualizer
        visualizer = null
        runCatching {
            vz?.enabled = false
            vz?.release()
        }
        rawBands.fill(0f)
        smoothBands.fill(0f)
        outBands.fill(0f)
        peakEnv = 0f
    }

    private fun rebuildRangesIfNeeded(sampleRate: Int, captureSize: Int) {
        // Visualizer 回调里的 samplingRate 单位是毫赫兹（44100 Hz -> 44100000）
        val rawSr = if (sampleRate > 0) sampleRate else 48_000_000
        val sr = if (rawSr > 1_000_000) rawSr / 1000 else rawSr
        val bins = captureSize / 2
        val ratio = MAX_FREQ / MIN_FREQ
        var same = true
        for (b in 0 until BANDS) {
            val f0 = MIN_FREQ * ratio.toDouble().pow(b / BANDS.toDouble())
            val f1 = MIN_FREQ * ratio.toDouble().pow((b + 1) / BANDS.toDouble())
            var k0 = (f0 * captureSize / sr).toInt()
            var k1 = (f1 * captureSize / sr).toInt()
            if (k1 <= k0) k1 = k0 + 1
            k0 = k0.coerceIn(1, bins - 1)
            k1 = k1.coerceIn(k0 + 1, bins)
            if (bandRanges[b][0] != k0 || bandRanges[b][1] != k1) {
                bandRanges[b][0] = k0
                bandRanges[b][1] = k1
                same = false
            }
        }
        if (!same) Log.i(TAG, "bands mapped for sr=$sr capture=$captureSize bins=$bins")
    }

    private fun updateSpectrum(fft: ByteArray, sampleRate: Int, captureSize: Int) {
        val bins = min(captureSize / 2, fft.size / 2)
        if (bins <= 1) return
        synchronized(lock) {
            if (visualizer == null) return
            rebuildRangesIfNeeded(sampleRate, captureSize)

            var rawMax = 0f
            for (b in 0 until BANDS) {
                val k0 = bandRanges[b][0].coerceIn(1, bins - 1)
                val k1 = bandRanges[b][1].coerceIn(k0 + 1, bins)
                var magMax = 0f
                for (k in k0 until k1) {
                    val re = fft[2 * k].toFloat()
                    val im = fft[2 * k + 1].toFloat()
                    val mag = hypot(re, im) / 127f
                    if (mag > magMax) magMax = mag
                }
                rawBands[b] = min(1f, magMax)
                if (magMax > rawMax) rawMax = magMax
            }

            // 慢衰减自动增益，让不同音量的音乐都能看清频谱条
            peakEnv = maxOf(rawMax, peakEnv * 0.965f)
            val gain = if (peakEnv > 0.015f) (0.92f / peakEnv).coerceIn(1f, 6f) else 1f
            for (b in 0 until BANDS) {
                val v = rawBands[b]
                val target = if (v <= 0.004f) 0f else min(1f, v.pow(0.95f) * gain)
                val cur = smoothBands[b]
                smoothBands[b] = if (target > cur) cur + (target - cur) * 0.60f
                else cur + (target - cur) * 0.14f
                outBands[b] = smoothBands[b]
            }

            callbackCount++
            val now = System.currentTimeMillis()
            if (DEBUG_LOG && now - lastDebugAt > 3000L) {
                lastDebugAt = now
                Log.i(
                    TAG,
                    "fft #$callbackCount sr=$sampleRate rawMax=%.3f peak=%.3f gain=%.2f out=[%.2f %.2f %.2f ... %.2f]".format(
                        rawMax, peakEnv, gain, outBands[0], outBands[1], outBands[2], outBands[63]
                    )
                )
            }
        }
    }
}