package com.example.carwallpaper

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.PathInterpolator
import com.example.carshared.DayNightTransition

/**
 * Mt. Fuji 场景的独立预览视图：三层背景图按当前时段交叉淡化，
 * 并同步播放夜间闪烁星星与飞鸟，过渡时长统一读取共享昼夜配置。
 */
class MtFujiPreviewView(context: Context) : View(context) {
    private val bitmaps: Array<Bitmap?> = Array(MtFujiScene.Phase.values().size) { i ->
        MtFujiScene.decodeBitmap(context.applicationContext, MtFujiScene.Phase.values()[i].asset)
    }
    private val birdSheet: Bitmap? =
        MtFujiScene.decodeBitmap(context.applicationContext, MtFujiEffects.BIRD_ASSET)
    private var fromIdx = 0
    private var toIdx = 0
    private var mix = 0f
    private var animator: ValueAnimator? = null
    private var rendering = false
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            if (!rendering) return
            refreshTarget()
            handler.postDelayed(this, 600L)
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!rendering) return
            invalidate()
            handler.postDelayed(this, FRAME_MS)
        }
    }
    private val drawPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(255, 246, 222)
    }
    private val birdPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
        colorFilter = PorterDuffColorFilter(Color.rgb(8, 12, 20), PorterDuff.Mode.SRC_IN)
    }
    private val dst = Rect()
    private val srcBird = Rect()
    private val dstBird = RectF()
    private val ease = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    init {
        setBackgroundColor(Color.BLACK)
        val p = MtFujiScene.phaseFor(context.applicationContext, System.currentTimeMillis()).ordinal
        fromIdx = p
        toIdx = p
        mix = 0f
        contentDescription = MtFujiScene.TITLE
    }

    fun setRendering(on: Boolean) {
        if (rendering == on) return
        rendering = on
        handler.removeCallbacks(poll)
        handler.removeCallbacks(tick)
        if (on) {
            refreshTarget()
            handler.postDelayed(poll, 600L)
            handler.post(tick)
        } else {
            animator?.cancel()
        }
    }

    private fun refreshTarget() {
        val target = MtFujiScene.phaseFor(context.applicationContext, System.currentTimeMillis()).ordinal
        if (target != toIdx) startTransition(target)
    }

    private fun startTransition(target: Int) {
        animator?.cancel()
        animator = null
        fromIdx = toIdx
        toIdx = target
        mix = 0f
        if (fromIdx == toIdx) {
            invalidate()
            return
        }
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DayNightTransition.DURATION_MS
            interpolator = ease
            addUpdateListener {
                mix = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    fromIdx = toIdx
                    mix = 0f
                    invalidate()
                }
            })
        }
        animator = anim
        anim.start()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val base = bitmaps[fromIdx] ?: return
        drawCover(canvas, base, 255)
        if (mix > 0f) {
            val next = bitmaps[toIdx] ?: return
            drawCover(canvas, next, (mix.coerceIn(0f, 1f) * 255f + 0.5f).toInt())
        }
        val now = System.currentTimeMillis()
        val tSec = MtFujiEffects.timeSec(now)
        drawBirds(canvas, tSec)
        drawStars(canvas, tSec, nightWeight())
    }

    private fun nightWeight(): Float {
        val from = if (fromIdx == MtFujiScene.Phase.NIGHT.ordinal) 1f else 0f
        val to = if (toIdx == MtFujiScene.Phase.NIGHT.ordinal) 1f else 0f
        return from + (to - from) * mix.coerceIn(0f, 1f)
    }

    private fun drawBirds(canvas: Canvas, tSec: Float) {
        val sheet = birdSheet ?: return
        val scale = height / 720f
        val tileW = MtFujiEffects.BIRD_TILE_W.toInt()
        val tileH = MtFujiEffects.BIRD_TILE_H.toInt()
        for (b in MtFujiEffects.birds) {
            val bx = MtFujiEffects.birdX(b, tSec)
            val by = MtFujiEffects.birdY(b, tSec)
            val frame = MtFujiEffects.birdFrame(b, tSec)
            val col = frame % MtFujiEffects.BIRD_COLS
            val row = frame / MtFujiEffects.BIRD_COLS
            srcBird.set(col * tileW, row * tileH, col * tileW + tileW, row * tileH + tileH)
            val hpx = b.sizePx * scale
            val wpx = hpx * (MtFujiEffects.BIRD_TILE_W / MtFujiEffects.BIRD_TILE_H)
            val cx = bx * width
            val cy = by * height
            dstBird.set(cx - wpx / 2f, cy - hpx / 2f, cx + wpx / 2f, cy + hpx / 2f)
            birdPaint.alpha = (b.alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
            canvas.drawBitmap(sheet, srcBird, dstBird, birdPaint)
        }
    }

    private fun drawStars(canvas: Canvas, tSec: Float, night: Float) {
        if (night <= 0.01f) return
        val scale = height / 720f
        for (s in MtFujiEffects.stars) {
            val a = (MtFujiEffects.starAlpha(s, tSec) * night).coerceIn(0f, 1f)
            if (a < 0.03f) continue
            val cx = s.x * width
            val cy = s.y * height
            val r = (s.sizePx * 0.40f * scale).coerceAtLeast(0.5f)
            starPaint.alpha = (a * 26f + 0.5f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 1.9f, starPaint)
            starPaint.alpha = (a * 190f + 0.5f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r, starPaint)
        }
    }

    private fun drawCover(canvas: Canvas, bmp: Bitmap, alpha: Int) {
        if (alpha <= 0) return
        val vw = width.toFloat()
        val vh = height.toFloat()
        val scale = maxOf(vw / bmp.width, vh / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        dst.set(
            left.toInt(),
            top.toInt(),
            (left + dw).toInt(),
            (top + dh).toInt()
        )
        drawPaint.alpha = alpha
        canvas.drawBitmap(bmp, null, dst, drawPaint)
    }

    override fun onDetachedFromWindow() {
        rendering = false
        handler.removeCallbacks(poll)
        handler.removeCallbacks(tick)
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val FRAME_MS = 33L
    }
}