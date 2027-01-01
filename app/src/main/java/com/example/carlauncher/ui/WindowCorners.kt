package com.example.carlauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * 自由窗口的"视觉圆角"。
 *
 * 为什么要这么补：应用以自由窗口形式铺在主屏上时，四角是方的 —— 窗口形状由系统决定，
 * 应用改不了。原厂桌面之所以有圆角，是因为它用 ActivityView 把应用画面装进一个普通
 * View 里，再 clipToOutline 裁圆角。那个组件是 @SystemApi，第三方签名用不了。
 *
 * 折中办法：在窗口四个角各盖一块很小的悬浮窗，只画"圆角以外那一小块"，颜色取桌面
 * 背景色，看上去就是圆角。这些悬浮窗全部 FLAG_NOT_TOUCHABLE，不接收也不拦截触摸，
 * 点击照常落到下面的应用窗口里。窗口位置固定，遮罩铺一次就静止，不会错位。
 */
object WindowCorners {

    private const val TAG = "WindowCorners"

    /** 圆角半径（dp）。容器格子原本是 18，窗口上要略大一点才看得出来 */
    const val RADIUS_DP = 24

    private class CornerView(ctx: Context, private val corner: Int, color: Int) : View(ctx) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

        private val path = Path()
        private val arc = RectF()

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            path.rewind()
            val r = w.toFloat()
            if (r <= 0f) return
            arc.set(0f, 0f, 2 * r, 2 * r)
            when (corner) {
                0 -> {
                    path.moveTo(0f, 0f); path.lineTo(r, 0f)
                    path.arcTo(arc, 270f, 90f, false)
                }
                1 -> {
                    path.moveTo(r, 0f); path.lineTo(r, r)
                    path.arcTo(arc, 0f, 90f, false)
                }
                2 -> {
                    path.moveTo(0f, 0f); path.lineTo(0f, r)
                    path.arcTo(arc, 180f, 90f, false)
                }
                else -> {
                    path.moveTo(r, r); path.lineTo(0f, r)
                    path.arcTo(arc, 90f, 90f, false)
                }
            }
            path.close()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawPath(path, paint)
        }
    }

    private val views = mutableListOf<View>()
    private var wm: WindowManager? = null

    /**
     * 在窗口的屏幕坐标 [left, top, right, bottom] 四角铺上遮罩。
     * [color] 要取窗口所在位置的桌面背景色，不透明。
     */
    fun show(ctx: Context, left: Int, top: Int, right: Int, bottom: Int, color: Int) {
        hide()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val w = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val r = (RADIUS_DP * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(8)
        val spots = arrayOf(
            left to top,
            right - r to top,
            left to bottom - r,
            right - r to bottom - r
        )
        spots.forEachIndexed { i, pair ->
            val (x, y) = pair
            val v = CornerView(ctx, i, color)
            val lp = WindowManager.LayoutParams(
                r, r,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                this.x = x
                this.y = y
            }
            runCatching {
                w.addView(v, lp)
                views.add(v)
            }.onFailure { Log.w(TAG, "角遮罩加不上: ${it.message}") }
        }
        wm = w
    }

    fun hide() {
        val w = wm ?: return
        views.forEach { runCatching { w.removeView(it) } }
        views.clear()
        wm = null
    }
}
