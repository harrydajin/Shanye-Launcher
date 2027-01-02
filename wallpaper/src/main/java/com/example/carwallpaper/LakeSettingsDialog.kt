package com.example.carwallpaper

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/** 选择的是栖湖画质；硬件限制、自动降档和实际正在播放的模式单独显示。 */
internal fun Activity.showLakeSettings(
    cap: LakeMode = LakeSupport.screen(this),
    staticDesktop: Boolean = false,
    onChange: () -> Unit = {}
) {
    val activity = this
    val dm = resources.displayMetrics
    fun dp(n: Int) = (n * dm.density + .5f).toInt()
    fun box(fill: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }
    val accent = 0xff99d5ff.toInt()
    val muted = 0xffaec1d2.toInt()
    fun label(value: String, sp: Int, color: Int = Color.WHITE) = TextView(activity).apply {
        text = value
        textSize = sp.toFloat()
        setTextColor(color)
        includeFontPadding = false
    }
    val dialog = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(20), dp(24), dp(20))
    }
    val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    header.addView(label("栖湖渲染模式", 21).apply { setTypeface(null, Typeface.BOLD) },
        LinearLayout.LayoutParams(0, -2, 1f))
    val done = label("完成", 16, 0xff102638.toInt()).apply {
        background = box(accent, 24)
        gravity = Gravity.CENTER
    }
    header.addView(done, dp(94), dp(44))
    panel.addView(header)
    val info = label("", 14, muted).apply { setPadding(0, dp(10), 0, dp(10)) }
    panel.addView(info)
    val initial = LakeSupport.choice(this)
    var chosen = initial
    val choices = LakeChoice.values()
    val buttons = mutableListOf<LinearLayout>()
    val titles = mutableListOf<TextView>()
    fun refresh() {
        for ((i, mode) in choices.withIndex()) {
            val selected = chosen == mode
            buttons[i].isSelected = selected
            buttons[i].background = if (selected) box(0xff183d58.toInt(), 14, accent)
                else box(0xff1a2836.toInt(), 14)
            titles[i].setTextColor(if (selected) accent else Color.WHITE)
            titles[i].text = mode.label + if (selected) "   ✓" else ""
        }
        done.text = if (chosen != initial) "应用" else "完成"
    }
    for (pair in choices.toList().chunked(2)) {
        val row = LinearLayout(this).apply { isBaselineAligned = false }
        for ((col, mode) in pair.withIndex()) {
            val allowed = mode.allowed(cap)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(15), dp(12), dp(12), dp(12))
                alpha = if (allowed) 1f else .52f
            }
            val title = label(mode.label, 17)
            card.addView(title)
            val subtitle = when {
                !allowed && cap == LakeMode.STATIC -> "系统无法启用动态壁纸"
                !allowed -> "需要可用的 OpenGL ES 3.0"
                mode == LakeChoice.AUTO -> "根据设备能力与持续帧率调整"
                mode == LakeChoice.FULL -> "原始图层，保留全部动效"
                mode == LakeChoice.COMPAT -> "降低图层分辨率，保留主要动效"
                else -> "按时段换图，停止持续渲染"
            }
            card.addView(label(subtitle, 13, muted).apply { setPadding(0, dp(6), 0, 0) })
            if (allowed) card.setOnClickListener { chosen = mode; refresh() }
            card.isEnabled = allowed
            buttons.add(card)
            titles.add(title)
            row.addView(card, LinearLayout.LayoutParams(0, -1, 1f).apply {
                setMargins(if (col == 0) 0 else dp(5), dp(9), if (col == 0) dp(5) else 0, 0)
            })
        }
        panel.addView(row)
    }
    refresh()
    val status = label("", 14, accent).apply { setPadding(0, dp(16), 0, dp(4)) }
    val detail = label("", 13, muted)
    panel.addView(status)
    panel.addView(detail)
    val gl = LakeSupport.gl(this)
    val support = LakeSupport.inspect(this)
    val update = object : Runnable {
        override fun run() {
            if (!dialog.isShowing) return
            val enabled = staticDesktop || support.isPlaying(activity)
            val gpu = LakeGraphics.gpu.ifBlank { "暂未读取" }
            val actual = when {
                staticDesktop -> LakeMode.STATIC
                !enabled -> null
                LakeSupport.driverFallback -> LakeSupport.runningMode
                else -> LakeSupport.runningMode?.takeIf { it == LakeSupport.preferred(activity, cap) }
            }
            val contextGl = LakeGraphics.desktopVersion
            val version = LakeSupport.version(gl)
            info.text = "GPU  $gpu\nOpenGL ES  $version" +
                if (!staticDesktop && actual != null && contextGl.isNotEmpty() && contextGl != version)
                    "    ·    当前上下文 $contextGl" else ""
            val p = WallpaperPerfMonitor.snapshot()
            val mode = actual?.label ?: when {
                !enabled -> "未启用"
                cap != LakeMode.FULL || p.engine.startsWith("lake") || p.engine.isBlank() -> "等待桌面显示"
                else -> "正在播放其他壁纸"
            }
            val measured = actual == LakeMode.FULL && p.engine == "lake" ||
                actual == LakeMode.COMPAT && p.engine == "lake_compat"
            val rate = when {
                !measured -> ""
                p.fps <= 0f -> if (p.active) "    ·    采样中" else "    ·    暂无帧率记录"
                else -> "    ·    " + (if (p.active) "当前 " else "上次 ") +
                    String.format(Locale.ROOT, "%.1f FPS", p.fps)
            }
            status.text = if (support.desktopPlayback && !staticDesktop) "山野桌面直放    $mode$rate"
                else "实际运行    $mode$rate"
            detail.text = when {
                cap == LakeMode.STATIC -> support.reason.ifBlank { "当前仅可使用山野桌面的静态日夜背景。" }
                staticDesktop && support.desktopPlayback ->
                    "当前使用静态背景。请回到壁纸首页打开「启用动态壁纸」，再按此画质播放。"
                actual != null && LakeSupport.driverFallback -> "图形驱动无法完成渲染，已自动回退。"
                actual == LakeMode.COMPAT && LakeSupport.limitedBySpeed -> "持续低于 15 FPS，自动切到兼容动态。"
                !initial.allowed(cap) -> "已保留「${initial.label}」偏好，当前设备将自动适配。"
                actual == LakeMode.STATIC -> "仅在时段或画面尺寸变化时刷新，无连续帧率。"
                !measured -> "仅影响栖湖，其他壁纸与幻灯片设置保持不变。"
                else -> "统计桌面实际渲染帧率。桌面不可见时保留最近一次结果。"
            }
            status.postDelayed(this, 850)
        }
    }
    done.setOnClickListener {
        dialog.dismiss()
        if (initial != chosen) {
            LakeSupport.select(activity, chosen)
            Toast.makeText(activity, "栖湖已设为${chosen.label}", Toast.LENGTH_SHORT).show()
            onChange()
        }
    }
    dialog.setOnDismissListener { status.removeCallbacks(update) }
    dialog.setContentView(ScrollView(this).apply { addView(panel) })
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        decorView.background = box(0xff101c28.toInt(), 22)
        setDimAmount(.62f)
        setLayout(minOf(dm.widthPixels - dp(24), dp(664)), -2)
    }
    dialog.show()
    LakeGraphics.queryIfNeeded()
    update.run()
}
