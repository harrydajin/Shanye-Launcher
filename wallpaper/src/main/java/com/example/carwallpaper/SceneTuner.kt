package com.example.carwallpaper

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.shanye.scene.SceneControl
import com.shanye.scene.SceneRenderer
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/** Each EGL instance owns its draft. Only explicitly saved changes reach another instance. */
internal class SceneTuner(context: Context, file: File, private val renderer: SceneRenderer) {
    private val inputs = SceneInputs(context.applicationContext)
    private val controls = renderer.controls
    private val prefs = context.applicationContext.getSharedPreferences("scene_options", Context.MODE_PRIVATE)
    private val key = file.absolutePath + "#" + file.length() + "#" + file.lastModified()
    private var seen = -1
    @Volatile private var draft: Map<String,Int>? = null
    private var applied: Map<String,Int>? = null
    val available get() = controls.isNotEmpty()

    private fun read(): Map<String,Int> {
        val json = runCatching { JSONObject(prefs.getString(key,null) ?: "{}") }.getOrNull()
        val values = mutableMapOf<String,Int>()
        for (item in controls) {
            val value = json?.opt(item.key) as? Number ?: continue
            values[item.key] = value.toInt().coerceIn(item.min,item.max)
        }
        return values
    }

    fun close() = inputs.close()
    fun update() {
        applyOptions()
        inputs.update(renderer)
    }

    private fun applyOptions() {
        if (!available) return
        val current = draft
        if (current != null) {
            if (current !== applied) renderer.applyControls(current)
            applied = current
            return
        }
        val version = revision.get()
        if (seen == version && applied == null) return
        renderer.applyControls(read())
        applied = null
        seen = version
    }

    @Suppress("DEPRECATION")
    fun show(activity: Activity) {
        if (!available || activity.isFinishing || activity.isDestroyed) return
        val metrics = activity.resources.displayMetrics
        fun dp(n: Int) = (n*metrics.density).roundToInt()
        val accent = 0xff9fd6ff.toInt()
        val ink = 0xfff4f7ff.toInt()
        fun shape(color: Int,radius: Int) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }
        fun label(title: String,size: Float = 15f,color: Int = ink) = TextView(activity).apply {
            text = title
            setTextColor(color)
            textSize = size
            gravity = Gravity.CENTER_VERTICAL
        }
        fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val sheet = Dialog(activity)
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(0xf5111c2b.toInt(),20)
            setPadding(dp(18),dp(10),dp(18),dp(14))
        }
        val title = row()
        title.addView(label("场景效果",19f),LinearLayout.LayoutParams(0,dp(48),1f))
        val reset = label("恢复默认",14f,accent)
        title.addView(reset,-2,dp(48))
        panel.addView(title,-1,-2)
        val items = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply { addView(items,-1,-2) }
        panel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val values = read().toMutableMap()
        fun preview(entry: SceneControl, value: Int) {
            if (value == entry.initial) values.remove(entry.key) else values[entry.key] = value
            draft = values.toMap()
        }
        fun populate() {
            items.removeAllViews()
            for (entry in controls) {
                val value = values[entry.key] ?: entry.initial
                if (entry.kind == SceneControl.Kind.SWITCH) {
                    val toggle = Switch(activity).apply {
                        text = entry.label
                        setTextColor(ink)
                        textSize = 15f
                        maxLines = 2
                        isChecked = value == 1
                        switchPadding = dp(12)
                        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),
                            intArrayOf(accent,0xffb2becb.toInt()))
                        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),
                            intArrayOf(0xff3979a9.toInt(),0xff465567.toInt()))
                        setOnCheckedChangeListener { _, on -> preview(entry,if (on) 1 else 0) }
                    }
                    items.addView(toggle,-1,dp(50))
                } else {
                    val line = row()
                    line.addView(label(entry.label),LinearLayout.LayoutParams(0,-2,1f))
                    fun display(n: Int) = entry.options.getOrNull(n)
                        ?: if (entry.kind == SceneControl.Kind.PERCENT) "$n%" else n.toString()
                    val number = label(display(value),15f,accent)
                    line.addView(number)
                    items.addView(line,-1,dp(34))
                    val slider = SeekBar(activity).apply {
                        contentDescription = entry.label
                        max = entry.max-entry.min
                        progress = value-entry.min
                        if (entry.options.isNotEmpty()) tickMark = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.OVAL
                            setSize(dp(5),dp(5))
                            setColor(0xffbdd9ef.toInt())
                        }
                        thumbTintList = ColorStateList.valueOf(accent)
                        progressTintList = ColorStateList.valueOf(accent)
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(bar: SeekBar, n: Int, user: Boolean) {
                                if (!user) return
                                number.text = display(n+entry.min)
                                preview(entry,n+entry.min)
                            }
                            override fun onStartTrackingTouch(bar: SeekBar) {}
                            override fun onStopTrackingTouch(bar: SeekBar) {}
                        })
                    }
                    items.addView(slider,-1,dp(44))
                }
                items.addView(View(activity).apply { setBackgroundColor(0x1affffff) },-1,1)
            }
        }
        populate()
        reset.setOnClickListener { values.clear(); draft = emptyMap(); populate() }
        val actions = row().apply { setPadding(0,dp(12),0,0) }
        val cancel = label("取消").apply {
            gravity = Gravity.CENTER
            setOnClickListener { sheet.dismiss() }
        }
        val save = label("保存",16f,0xff0b2237.toInt()).apply {
            gravity = Gravity.CENTER
            background = shape(accent,13)
            setOnClickListener {
                val edit = prefs.edit()
                if (values.isEmpty()) edit.remove(key) else edit.putString(key,JSONObject().apply { for ((k,v) in values) put(k,v) }.toString())
                edit.apply()
                revision.incrementAndGet()
                sheet.dismiss()
            }
        }
        actions.addView(cancel,LinearLayout.LayoutParams(0,dp(46),1f))
        actions.addView(save,LinearLayout.LayoutParams(0,dp(46),1.3f))
        panel.addView(actions,-1,-2)
        sheet.setContentView(panel)
        sheet.setOnDismissListener { draft = null }
        sheet.setCanceledOnTouchOutside(true)
        sheet.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setGravity(Gravity.END or Gravity.CENTER_VERTICAL)
            setDimAmount(.07f)
            decorView.systemUiVisibility = activity.window.decorView.systemUiVisibility
            attributes = attributes.apply { x = dp(14) }
        }
        sheet.show()
        val width = minOf(dp(336), (metrics.widthPixels*.60f).toInt().coerceAtLeast(dp(240)),metrics.widthPixels-dp(28))
        val cap = minOf(metrics.heightPixels-dp(30),dp(590))
        val wanted = dp(134 + controls.sumOf { if (it.kind == SceneControl.Kind.SWITCH) 51L else 79L }.toInt())
        sheet.window?.setLayout(width.coerceAtLeast(1),minOf(cap,wanted).coerceAtLeast(1))
    }

    private companion object { val revision = AtomicInteger() }
}
