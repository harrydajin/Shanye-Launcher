package com.example.carwallpaper

import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/**
 * Mt. Fuji 原场景里除昼夜渐变外的动态元素（不含鸟鸣等音频）：
 * - 夜间 Blinking Stars：两片星空粒子，小点明暗闪烁；
 * - 飞鸟粒子：十六帧振翅序列帧，多层视差从左向右/从右向左掠过天空。
 *
 * 壁纸 GL 渲染线程与详情页 Canvas 预览共用同一份粒子参数，保证预览与上屏观感一致。
 */
object MtFujiEffects {
    data class Star(
        val x: Float,
        val y: Float,
        val sizePx: Float,
        val alpha: Float,
        val freqHz: Float,
        val phase: Float,
    )

    data class Bird(
        val x0: Float,
        val y0: Float,
        val speed: Float,
        val sizePx: Float,
        val alpha: Float,
        val flapFps: Float,
        val phase: Float,
        val bobAmp: Float,
        val bobFreq: Float,
    )

    const val STAR_COUNT = 210
    const val BIRD_FRAMES = 16
    const val BIRD_COLS = 8
    const val BIRD_ROWS = 2
    const val BIRD_TILE_W = 128f
    const val BIRD_TILE_H = 120f
    const val BIRD_SHEET_W = 1024f
    const val BIRD_SHEET_H = 241f
    const val BIRD_ASSET = "wallpapers/mtfuji/birds.png"

    /** 飞鸟横向循环周期（归一化屏宽），范围略大于屏幕以容纳进出场 */
    private const val BIRD_SPAN = 1.32f

    val stars: List<Star>
    val birds: List<Bird>

    init {
        val rnd = Random(20260316L)

        // ---- 夜间星星：集中在富士山脊线以上的夜空区域 ----
        val sl = ArrayList<Star>(STAR_COUNT)
        repeat(STAR_COUNT) {
            val x = rnd.nextFloat()
            val ridge = ridgeY(x)
            val maxY = (ridge - 0.02f).coerceAtLeast(0.06f)
            // 越靠近山顶星空越密，整体偏上方
            val u = rnd.nextFloat()
            val y = 0.012f + u * u * 0.55f + rnd.nextFloat() * 0.45f * maxY
            val yy = if (y > maxY) maxY - rnd.nextFloat() * maxY * 0.15f else y
            val size = 1.05f + rnd.nextFloat() * rnd.nextFloat() * 2.5f
            val alpha = 0.35f + rnd.nextFloat() * 0.65f
            val freq = 0.35f + rnd.nextFloat() * 2.05f
            val phase = rnd.nextFloat() * 2f * PI.toFloat()
            sl.add(Star(x, yy.coerceIn(0.01f, 0.66f), size, alpha, freq, phase))
        }
        stars = sl

        // ---- 飞鸟：远/中/近三层，每层一群松散鸟群，原版默认由右向左飞过 ----
        val bl = ArrayList<Bird>(22)
        addFlock(
            out = bl, rnd = rnd, count = 7, yBase = 0.20f, ySpread = 0.085f,
            xSpan = 0.46f, speedMin = 0.026f, speedMax = 0.040f,
            sizePx = 26f, alpha = 0.44f, flapMin = 10f, flapMax = 13f,
            bobAmp = 0.006f
        )
        addFlock(
            out = bl, rnd = rnd, count = 7, yBase = 0.34f, ySpread = 0.095f,
            xSpan = 0.42f, speedMin = 0.040f, speedMax = 0.060f,
            sizePx = 35f, alpha = 0.60f, flapMin = 12f, flapMax = 15f,
            bobAmp = 0.008f
        )
        addFlock(
            out = bl, rnd = rnd, count = 6, yBase = 0.47f, ySpread = 0.085f,
            xSpan = 0.38f, speedMin = 0.055f, speedMax = 0.080f,
            sizePx = 47f, alpha = 0.74f, flapMin = 13f, flapMax = 17f,
            bobAmp = 0.010f
        )
        birds = bl
    }

    /** 富士山剪影近似山脊线（归一化屏高，向下为正），用于避开山体布置星点 */
    private fun ridgeY(x: Float): Float = when {
        x < 0.47f -> 0.345f + (0.47f - x) * 0.70f
        else -> 0.345f + (x - 0.47f) * 0.65f
    }

    private fun addFlock(
        out: ArrayList<Bird>,
        rnd: Random,
        count: Int,
        yBase: Float,
        ySpread: Float,
        xSpan: Float,
        speedMin: Float,
        speedMax: Float,
        sizePx: Float,
        alpha: Float,
        flapMin: Float,
        flapMax: Float,
        bobAmp: Float,
    ) {
        val groupX0 = rnd.nextFloat() * 1.32f
        val baseSpeed = speedMin + rnd.nextFloat() * (speedMax - speedMin)
        repeat(count) { i ->
            val x0 = (groupX0 + (rnd.nextFloat() - 0.5f) * xSpan + 1.32f) % 1.32f
            val y0 = (yBase + (rnd.nextFloat() - 0.5f) * 2f * ySpread).coerceIn(0.10f, 0.58f)
            val speed = (baseSpeed * (0.88f + rnd.nextFloat() * 0.24f)).coerceIn(speedMin, speedMax * 1.1f)
            val size = sizePx * (0.82f + rnd.nextFloat() * 0.36f)
            val a = alpha * (0.84f + rnd.nextFloat() * 0.24f)
            val flap = flapMin + rnd.nextFloat() * (flapMax - flapMin)
            val phase = rnd.nextFloat()
            val bob = bobAmp * (0.6f + rnd.nextFloat() * 0.8f)
            val bobFreq = 0.18f + rnd.nextFloat() * 0.22f
            out.add(Bird(x0, y0, speed, size, a, flap, phase, bob, bobFreq))
        }
    }

    /** 当前时间对应的动画秒数，保持壁纸与预览大致同步 */
    fun timeSec(nowMs: Long): Float = (nowMs % 3_600_000L).toFloat() / 1000f

    /** 星星瞬时亮度系数：0.2 基准 + 最高 1.0 的平滑闪烁 */
    fun starAlpha(s: Star, tSec: Float): Float {
        val w = sin(2f * PI.toFloat() * s.freqHz * tSec + s.phase)
        val osc = 0.5f + 0.5f * w
        val twinkle = 0.18f + 0.82f * osc * osc * (3f - 2f * osc)
        return s.alpha * twinkle
    }

    fun birdX(b: Bird, tSec: Float): Float {
        val u = ((b.x0 + b.speed * tSec) % BIRD_SPAN + BIRD_SPAN) % BIRD_SPAN
        return 1.14f - u
    }

    fun birdY(b: Bird, tSec: Float): Float {
        return b.y0 + sin(2f * PI.toFloat() * b.bobFreq * tSec + b.phase * 6.283f) * b.bobAmp
    }

    fun birdFrame(b: Bird, tSec: Float): Int {
        val f = tSec * b.flapFps + b.phase * BIRD_FRAMES
        val m = f % BIRD_FRAMES
        return (if (m < 0f) m + BIRD_FRAMES else m).toInt().coerceIn(0, BIRD_FRAMES - 1)
    }
}