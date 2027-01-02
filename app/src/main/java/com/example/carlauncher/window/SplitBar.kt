package com.example.carlauncher.window

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Small non-focusable control near the bottom of the divider. Leaves the native handle free. */
internal class SplitBar(private val app: Context, private val session: WindowSession) {
    private val wm = app.getSystemService(WindowManager::class.java)
    private fun dp(v: Int) = (v * app.resources.displayMetrics.density).roundToInt()
    private val panel = LinearLayout(app).apply {
        gravity = Gravity.CENTER
        setPadding(dp(3), dp(3), dp(3), dp(3))
        elevation = dp(5).toFloat()
        background = pill(0xf51a273b.toInt())
    }
    private fun pill(fill: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(23).toFloat()
    }
    private val scroll = HorizontalScrollView(app).apply {
        isHorizontalScrollBarEnabled = false
        addView(panel)
    }
    private val layout = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        y = dp(74)
        title = "山野分屏"
    }
    private var center = 0
    private var selected: SplitRatio? = null
    private var attached = false
    private val fold = Runnable { if (attached) render(false) }

    private fun button(label: String, description: String = label, active: Boolean = false, click: () -> Unit) {
        panel.addView(TextView(app).apply {
            text = label
            contentDescription = description
            gravity = Gravity.CENTER
            textSize = if (label == "•••") 17f else 14f
            setTextColor(if (active) 0xffa9d7ff.toInt() else Color.WHITE)
            if (active) background = pill(0xff2a4563.toInt())
            minWidth = dp(47)
            setSingleLine()
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { click() }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)))
    }

    fun show(pair: WindowPair) {
        val space = app.windowSpace()
        selected = pair.physical(pair.sizes.stop)
        val offset = pair.center - space.width / 2
        if (attached && center == offset) return
        center = offset
        render(false)
    }

    private fun render(open: Boolean) {
        panel.removeCallbacks(fold)
        panel.removeAllViews()
        layout.x = if (open) 0 else center
        if (open) {
            // Organizer-owned roots use the native divider and reject resize-docked-stack.
            if (!session.pair.left.organized) for (ratio in SplitRatio.entries) {
                if (session.request.canUse(app.windowSpace(), session.pair.gap, session.pair.physical(ratio)))
                    button(ratio.label, "比例 " + ratio.label, selected == ratio) {
                        WindowActions.adjust(app, session, ratio)
                    }
            }
            if (session.request.swap().canUse(app.windowSpace(), session.pair.gap, selected ?: SplitRatio.HALF))
                button("互换", "左右互换") { WindowActions.swap(app, session) }
            button("左全屏") { WindowActions.exit(app, session) }
            button("右全屏") { WindowActions.exit(app, session, true) }
            button("收起") { render(false) }
        } else button("•••", "分屏操作") { render(true) }
        runCatching {
            if (attached) wm.updateViewLayout(scroll, layout) else wm.addView(scroll, layout)
            scroll.scrollTo(0, 0)
            attached = true
            if (open) panel.postDelayed(fold, 6500L)
        }.onFailure { remove() }
    }

    fun remove() {
        panel.removeCallbacks(fold)
        if (attached) runCatching { wm.removeViewImmediate(scroll) }
        attached = false
    }
}
