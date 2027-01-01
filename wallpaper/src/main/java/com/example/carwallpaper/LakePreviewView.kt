package com.example.carwallpaper

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.util.Log
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

internal class LakePreviewView(ctx: Context) : GLSurfaceView(ctx), GLSurfaceView.Renderer {
    @Volatile private var phase: LakeScene.Light? = null
    private var renderer: LakeRenderer? = null
    private var w = 1
    private var h = 1
    private var active = false
    private val mode = LakeSupport.preferred(ctx, LakeMode.FULL)
    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            requestRender()
            postDelayed(this, when (mode) {
                LakeMode.STATIC -> 500L
                LakeMode.COMPAT -> 42L
                LakeMode.FULL -> 33L
            })
        }
    }

    init {
        setEGLContextClientVersion(2)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setRendering(on: Boolean) {
        if (active == on) return
        active = on
        if (on) {
            onResume()
            post(tick)
        } else {
            removeCallbacks(tick)
            onPause()
        }
    }

    override fun onSurfaceCreated(gl: GL10, config: EGLConfig) {
        // GLSurfaceView 在暂停后销毁 EGL 上下文，关联的纹理和缓冲区一并释放。
        LakeGraphics.capture(false)
        renderer = runCatching { LakeRenderer(context.applicationContext, compact = mode == LakeMode.COMPAT).apply {
            if (mode != LakeMode.STATIC) init()
        } }
            .onFailure { Log.e("CarWallpaper", "Lake preview init", it) }.getOrNull()
    }

    override fun onSurfaceChanged(gl: GL10, width: Int, height: Int) {
        w = width
        h = height
    }

    override fun onDrawFrame(gl: GL10) {
        renderer?.let {
            if (mode == LakeMode.STATIC) {
                val light = phase ?: LakeScene.current(context, System.currentTimeMillis())
                it.drawStill(light.dominant, w, h)
                return
            }
            it.update(System.currentTimeMillis(), phase)
            it.draw(w, h)
        }
    }

    /** 只改变此预览实例，不写入任何日夜或幻灯片设置。 */
    fun controls(): LinearLayout = lakeControls(context, true) { phase = it; requestRender() }
}

internal fun lakeControls(context: Context, dynamic: Boolean, preview: (LakeScene.Light?) -> Unit): LinearLayout {
    val resources = context.resources
    fun dp(v: Int) = (v * resources.displayMetrics.density + .5f).toInt()
    val rail = LinearLayout(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(0x99101f30.toInt())
            setStroke(dp(1), 0x44ffffff)
        }
        setPadding(dp(3), dp(3), dp(3), dp(3))
    }
    val options = if (dynamic) listOf("自动" to null, "日间" to LakeScene.Light.DAY,
        "黄昏" to LakeScene.Light.DUSK, "夜间" to LakeScene.Light.NIGHT)
    else listOf("日间" to LakeScene.Light.DAY, "夜间" to LakeScene.Light.NIGHT)
    fun select(index: Int) {
        preview(options[index].second)
        for (i in options.indices) {
            val item = rail.getChildAt(i) as TextView
            item.isSelected = i == index
            item.setTextColor(if (item.isSelected) 0xff11283b.toInt() else Color.WHITE)
            item.background = if (item.isSelected) GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(0xf0ecf5ff.toInt())
            } else null
        }
    }
    for ((i, option) in options.withIndex()) {
        rail.addView(TextView(context).apply {
            text = option.first
            textSize = 14f
            gravity = Gravity.CENTER
            contentDescription = "预览" + option.first
            setOnClickListener { select(i) }
        }, LinearLayout.LayoutParams(dp(60), dp(40)))
    }
    val night = !dynamic && (SceneClock.systemNightState(context)
        ?: (LakeScene.current(context, System.currentTimeMillis()).dominant == 2))
    select(if (night) 1 else 0)
    return rail
}
