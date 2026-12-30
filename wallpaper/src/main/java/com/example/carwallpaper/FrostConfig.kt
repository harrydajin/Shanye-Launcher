package com.example.carwallpaper

import android.content.Context
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 给桌面磨砂卡片用的镜像帧配置。
 *
 * - [mirrorWidth]：镜像帧宽度（按壁纸屏幕比例换算高度），越高动态细节越清楚，但显存/传输开销越大。
 * - [blurRadius]：镜像帧的 2 遍可分离盒式模糊半径（镜像帧像素），由壁纸进程 GPU 完成。
 * - [mirrorFps]：镜像帧发布帧率（每秒几帧），影响卡片内动态元素（飞鸟/星星）的流畅度与开销。
 *
 * 分辨率与半径可以独立调；调整分辨率时会按「等效全屏模糊 σ」自动匹配半径，
 * 避免换分辨率后磨砂效果忽强忽弱。
 */
data class FrostConfig(
    val mirrorWidth: Int,
    val blurRadius: Int,
    val mirrorFps: Int,
) {
    /** 按屏幕比例换算镜像帧高度 */
    fun mirrorHeight(screenW: Int, screenH: Int): Int =
        (mirrorWidth.toLong() * screenH / screenW.coerceAtLeast(1))
            .toInt()
            .coerceAtLeast(1)

    /** 镜像帧发布间隔（毫秒），最低 33ms 以匹配壁纸最高约 30fps 的渲染节奏 */
    val intervalMs: Long
        get() = FrostConfigStore.intervalMsForFps(mirrorFps)

    /**
     * 当前分辨率 + 半径在 2 遍 3×3 盒式模糊下的等效全屏 σ（像素）。
     * 用来在界面上给用户一个直观的模糊强度，并在改分辨率时反算配套半径。
     */
    fun effectiveSigmaPx(screenW: Int): Float =
        FrostConfigStore.effectiveSigmaPx(mirrorWidth, blurRadius, screenW)
}

object FrostConfigStore {
    const val PREFS = "wallpaper_frost"
    private const val KEY_WIDTH = "mirror_width"
    private const val KEY_RADIUS = "blur_radius"
    private const val KEY_FPS = "mirror_fps"

    const val DEFAULT_WIDTH = 320
    const val DEFAULT_RADIUS = 1
    const val DEFAULT_FPS = 10
    const val MIN_WIDTH = 240
    const val MAX_WIDTH = 960
    const val WIDTH_STEP = 80
    const val MIN_RADIUS = 1
    const val MAX_RADIUS = 12
    const val MIN_FPS = 5
    const val MAX_FPS = 30
    const val PASSES = 2

    fun widthValues(): List<Int> =
        generateSequence(MIN_WIDTH) { it + WIDTH_STEP }
            .takeWhile { it <= MAX_WIDTH }
            .toList()

    fun get(ctx: Context): FrostConfig {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val width = sp.getInt(KEY_WIDTH, DEFAULT_WIDTH).coerceIn(MIN_WIDTH, MAX_WIDTH)
        val radius = sp.getInt(KEY_RADIUS, DEFAULT_RADIUS).coerceIn(MIN_RADIUS, MAX_RADIUS)
        val fps = sp.getInt(KEY_FPS, DEFAULT_FPS).coerceIn(MIN_FPS, MAX_FPS)
        return FrostConfig(width, radius, fps)
    }

    fun set(ctx: Context, width: Int, radius: Int, fps: Int) {
        val w = width.coerceIn(MIN_WIDTH, MAX_WIDTH)
        val r = radius.coerceIn(MIN_RADIUS, MAX_RADIUS)
        val f = fps.coerceIn(MIN_FPS, MAX_FPS)
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_WIDTH, w)
            .putInt(KEY_RADIUS, r)
            .putInt(KEY_FPS, f)
            .apply()
    }

    fun reset(ctx: Context) = set(ctx, DEFAULT_WIDTH, DEFAULT_RADIUS, DEFAULT_FPS)

    /** 帧率换算成镜像发布间隔（毫秒），四舍五入并限制在 33ms 以上 */
    fun intervalMsForFps(fps: Int): Long {
        val f = fps.coerceIn(MIN_FPS, MAX_FPS)
        return ((1000 + f / 2) / f).toLong().coerceAtLeast(33L)
    }

    /** 在给定镜像宽度下，与目标全屏模糊 σ 最接近的整数盒式半径（2 遍） */
    fun radiusForSigma(sigmaFullPx: Float, screenW: Int, mirrorWidth: Int): Int {
        val lowSigma = sigmaFullPx * mirrorWidth.coerceAtLeast(1) / screenW.coerceAtLeast(1)
        // 2 遍盒式模糊的方差：var = 2 * ((2r+1)^2 - 1) / 12 = ((2r+1)^2 - 1) / 6
        val twoRPlusOne = sqrt((6f * lowSigma * lowSigma + 1f).coerceAtLeast(1f))
        return ((twoRPlusOne - 1f) / 2f).roundToInt().coerceIn(MIN_RADIUS, MAX_RADIUS)
    }

    fun effectiveSigmaPx(mirrorWidth: Int, blurRadius: Int, screenW: Int): Float {
        val r = blurRadius.coerceAtLeast(1)
        val lowSigma = sqrt((((2 * r + 1) * (2 * r + 1) - 1) / 6f).coerceAtLeast(0f))
        return lowSigma * screenW.coerceAtLeast(1) / mirrorWidth.coerceAtLeast(1)
    }
}