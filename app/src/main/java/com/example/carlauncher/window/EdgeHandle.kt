package com.example.carlauncher.window

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.roundToInt

/** Home has no touch windows. Fullscreen apps get two invisible edge targets. Only a
 * verified pair gets the central grip, which consumes one horizontal stroke per stop. */
internal object EdgeHandle {
    private const val KEY = "edge_swipe"
    private val views = mutableListOf<View>()
    private data class Placement(val owner: Context, val space: WindowSpace, val center: Int?)
    private var current: Placement? = null

    fun enabled(ctx: Context) = ctx.getSharedPreferences(WindowActions.PREFS, 0).getBoolean(KEY, false)

    fun set(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(WindowActions.PREFS, 0).edit().putBoolean(KEY, enabled).apply()
        sync(ctx.applicationContext)
    }

    private fun remove() {
        current = null
        for (view in views) runCatching {
            view.context.getSystemService(WindowManager::class.java).removeViewImmediate(view)
        }
        views.clear()
    }

    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    fun sync(app: Context) {
        val session = WindowActions.opened.value
        val service = SystemSplitService.current?.takeIf { session == null }
        if (WindowActions.onDesktop || (service == null && (!enabled(app) || !Settings.canDrawOverlays(app)))) {
            remove()
            return
        }
        val owner = service ?: app
        val wm = owner.getSystemService(WindowManager::class.java)
        val space = app.windowSpace()
        val center = service?.dividerCenter ?: session?.pair?.center
        if (space.primary(SplitRatio.HALF, 0) == null || (service?.inSplit == true && center == null)) {
            remove()
            return
        }
        val placement = Placement(owner, space, center)
        if (current == placement && views.all { it.isAttachedToWindow }) return
        remove()
        val density = space.density
        fun dp(n: Int) = (density * n).roundToInt()
        val edgeWidth = (space.width * .023f).roundToInt().coerceIn(dp(22), dp(30))
        fun attach(edge: DockSide?) {
            val gesture = EdgeSwipe(reverse = edge == DockSide.LEFT, either = edge == null)
            val grip = FrameLayout(owner).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                if (edge == null) addView(View(owner).apply {
                    background = GradientDrawable().apply {
                        setColor(0xf5ffffff.toInt())
                        setStroke(dp(2), 0xb32b4056.toInt())
                        cornerRadius = dp(6).toFloat()
                    }
                    elevation = dp(3).toFloat()
                }, FrameLayout.LayoutParams(dp(10), dp(96), Gravity.CENTER))
                if (edge != null && Build.VERSION.SDK_INT >= 29) {
                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                        v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
                    }
                }
                setOnTouchListener { _, event ->
                    val x = event.rawX / density
                    val y = event.rawY / density
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> if (!WindowActions.busy.value) gesture.down(x, y) else gesture.cancel()
                        MotionEvent.ACTION_MOVE -> gesture.move(x, y)
                        MotionEvent.ACTION_UP -> if (gesture.up(x, y) && current === placement &&
                            !WindowActions.onDesktop && !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                            val release = (event.rawX / space.width).coerceIn(0f, 1f)
                            if (edge == null) {
                                if (service != null) service.step(gesture.direction, release)
                                else WindowActions.step(app, gesture.direction, release)
                            } else {
                                val origin = IntArray(2)
                                views.firstOrNull()?.getLocationOnScreen(origin)
                                val navLeft = origin[0] > dp(30)
                                if (service != null) service.enter(edge, navLeft, entryRatio(release))
                                else WindowActions.enter(app, edge, navLeft, entryRatio(release))
                            }
                        }
                        MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> gesture.cancel()
                    }
                    true
                }
            }
            val width = if (edge == null) dp(44) else edgeWidth
            val height = if (edge == null) minOf(dp(174), space.height / 2) else (space.height * .76f).roundToInt()
            val layout = WindowManager.LayoutParams(width, height,
                if (service != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    (if (edge == null) WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN else 0),
                PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.CENTER_VERTICAL or (if (edge == DockSide.RIGHT) Gravity.RIGHT else Gravity.LEFT)
                if (center != null) x = center - width / 2
                title = if (edge == null) "山野分屏滑条" else "山野边缘手势"
            }
            if (center != null) {
                // Some ROMs add the side navigation inset even with FLAG_LAYOUT_IN_SCREEN.
                // Measure the actual screen coordinate instead of applying the inset twice.
                grip.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int,
                                                oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
                        v.removeOnLayoutChangeListener(this)
                        v.post {
                            if (current !== placement || !v.isAttachedToWindow) return@post
                            val pos = IntArray(2)
                            v.getLocationOnScreen(pos)
                            val dx = center - pos[0] - v.width / 2
                            if (kotlin.math.abs(dx) in 2..space.width / 6) {
                                layout.x += dx
                                runCatching { wm.updateViewLayout(v, layout) }
                            }
                        }
                    }
                })
            }
            wm.addView(grip, layout)
            views += grip
        }
        runCatching {
            current = placement
            if (center != null) attach(null) else DockSide.entries.forEach { attach(it) }
        }.onFailure {
            remove()
            app.getSharedPreferences(WindowActions.PREFS, 0).edit().putBoolean(KEY, false).apply()
            Toast.makeText(app, "无法添加边缘手势，请检查悬浮窗权限", Toast.LENGTH_LONG).show()
        }
    }
}
