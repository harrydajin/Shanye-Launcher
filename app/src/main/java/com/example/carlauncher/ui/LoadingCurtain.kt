package com.example.carlauncher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * 应用冷启动时盖住整个屏幕的一块"帘子"。
 *
 * 为什么需要它：这台 ROM 上 `am start --display N` 会被 ATMS 静默改投主屏
 * （实测回显成功、task 却落在 displayId=0、满屏 1280x720），应用只能先在
 * 主屏全屏起来，再由 keepOn 搬进虚拟屏。于是用户看到的是"先全屏闪一下，
 * 然后缩进容器"。
 *
 * 这条路改不动（是系统行为），但可以不让它被看见：启动前铺一块不透明悬浮窗
 * 盖住全屏，等应用真的落到容器屏上再撤掉。用户看到的是"容器在加载"，
 * 而不是"先全屏再切"。
 *
 * 三个有意为之的取舍：
 *  - 不抢焦点、不接收触摸（FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE）：遮罩
 *    只是为了挡视线，不能把用户按 HOME、下拉状态栏这些操作吃掉；
 *  - 有 8 秒兜底自动撤：万一启动链路卡住（ROM 抽风、应用崩了），不能让人
 *    对着黑屏干等；
 *  - 只在主线程动窗口，[show] / [hide] 从任何线程调都行。
 */
object LoadingCurtain {

    private const val TAG = "LoadingCurtain"

    /** 兜底：无论如何 8 秒后撤掉 */
    private const val SAFETY_MS = 8000L

    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var wm: WindowManager? = null

    private val safety = Runnable { hide() }

    fun show(ctx: Context, label: String) {
        // 已经在主线程就直接铺：以前一律 post，结果调用方（启动流程）一旦
        // 主线程上有别的阻塞活，帘子要排在后面才执行，等于没铺
        if (Looper.myLooper() == Looper.getMainLooper()) doShow(ctx, label)
        else main.post { doShow(ctx, label) }
    }

    private fun doShow(ctx: Context, label: String) {
        hideNow()
        val w = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val v = CurtainView(ctx, label)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
        }
        runCatching {
            w.addView(v, lp)
            view = v
            wm = w
            showing = true
            Log.i(TAG, "帘子已铺: $label")
        }.onFailure { Log.w(TAG, "帘子加不上: ${it.message}") }
        main.removeCallbacks(safety)
        main.postDelayed(safety, SAFETY_MS)
    }

    fun hide() {
        if (Looper.myLooper() == Looper.getMainLooper()) hideNow()
        else main.post { hideNow() }
    }

    private fun hideNow() {
        main.removeCallbacks(safety)
        val w = wm
        val v = view
        view = null
        wm = null
        if (showing) Log.i(TAG, "帘子撤掉")
        showing = false
        if (w != null && v != null) runCatching { w.removeView(v) }
    }

    /** 现在是不是盖着（启动流程里用来避免重复铺） */
    @Volatile
    var showing: Boolean = false
        private set

    private class CurtainView(ctx: Context, private val label: String) : View(ctx) {

        private val bgPaint = Paint().apply { color = 0xFF0E1014.toInt() }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            color = 0xFF59E0C0.toInt()
        }
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f * resources.displayMetrics.density
            color = 0x22FFFFFF
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE8ECF2.toInt()
            textSize = 22f * resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.CENTER
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF8B93A1.toInt()
            textSize = 14f * resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.CENTER
        }

        private val rect = RectF()
        private var angle = 0f
        private var anim: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            anim = ValueAnimator.ofFloat(0f, 360f).apply {
                duration = 1100
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener {
                    angle = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            anim = null
            showing = false
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

            val d = 46f * resources.displayMetrics.density
            val cx = width / 2f
            val cy = height / 2f - d * 0.54f
            rect.set(cx - d / 2, cy - d / 2, cx + d / 2, cy + d / 2)
            canvas.drawArc(rect, 0f, 360f, false, trackPaint)
            canvas.drawArc(rect, angle, 110f, false, ringPaint)

            canvas.drawText(label, cx, cy + d * 0.55f + textPaint.textSize, textPaint)
            canvas.drawText(
                "正在加载…",
                cx,
                cy + d * 0.55f + textPaint.textSize + subPaint.textSize * 1.6f,
                subPaint
            )
        }
    }
}
