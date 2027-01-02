package com.example.carwallpaper

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** 从配置面板主动进入的栖湖兼容预览。返回后继续管理原有场景和幻灯片。 */
internal class LakeCompatibilityActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var action: TextView
    private lateinit var hint: TextView
    private lateinit var cover: ImageView
    private var enabled = false
    private var pending = false
    private var dynamic = false
    private var direct = false
    private var directPending = false
    @Volatile private var preview: Thread? = null
    @Volatile private var showing = false
    @Volatile private var phase: LakeScene.Light? = null
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val support = LakeSupport.inspect(this)
        dynamic = !intent.getBooleanExtra("still", false) && support.desktopMode != LakeMode.STATIC
        direct = dynamic && support.desktopPlayback
        pending = state?.getBoolean("pending") == true
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val root = FrameLayout(this).apply { setBackgroundColor(0xff102237.toInt()) }
        root.addView(SurfaceView(this).also { it.holder.addCallback(this) })
        // The status bar can resize the Surface during startup, causing SurfaceFlinger to
        // drop the first EGL buffer. Keep the preview visible until a full frame is ready.
        cover = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(cover, FrameLayout.LayoutParams(-1, -1))
        fun label(value: String, size: Float) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(Color.WHITE)
        }
        fun pill(v: TextView, primary: Boolean) {
            v.gravity = Gravity.CENTER
            v.background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(if (primary) 0xffe6f3ff.toInt() else 0xa0101f30.toInt())
            }
            if (primary) v.setTextColor(0xff10273b.toInt())
        }
        root.addView(label("‹  返回", 16f).apply {
            pill(this, false)
            setOnClickListener { finish() }
        }, FrameLayout.LayoutParams(dp(94), dp(46), Gravity.TOP or Gravity.START).apply {
            setMargins(dp(22), dp(18), 0, 0)
        })
        root.addView(label("渲染模式", 15f).apply {
            pill(this, false)
            setOnClickListener {
                showLakeSettings(staticDesktop = !dynamic && enabled) { recreate() }
            }
        }, FrameLayout.LayoutParams(dp(98), dp(46), Gravity.TOP or Gravity.START).apply {
            setMargins(dp(126), dp(18), 0, 0)
        })
        root.addView(lakeControls(this, dynamic) { phase = it },
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(18), dp(22), 0)
            })
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), dp(54), dp(28), dp(26))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0, 0xc0091729.toInt(), 0xee091729.toInt()))
        }
        val title = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        title.addView(label(LakeScene.TITLE, 25f))
        hint = label("", 14f).apply {
            setTextColor(0xffd0e4f8.toInt())
            setPadding(0, dp(6), dp(12), 0)
        }
        title.addView(hint)
        bar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        action = label("", 17f).apply {
            pill(this, true)
            setOnClickListener { toggle() }
        }
        bar.addView(action, LinearLayout.LayoutParams(dp(140), dp(52)))
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        describe(if (dynamic) LakeMode.COMPAT else LakeMode.STATIC)
    }

    private fun describe(mode: LakeMode) {
        hint.text = when {
            !dynamic && LakeSupport.inspect(this).desktopPlayback ->
                "正在预览静态背景。返回后打开「启用动态壁纸」，即可在山野桌面播放。"
            !dynamic -> "静态背景随山野桌面切换日夜。返回即可管理壁纸。"
            LakeSupport.choice(this) == LakeChoice.STATIC -> "静态日夜 · 画面随时段切换，不持续播放动画。"
            mode == LakeMode.STATIC || (LakeSupport.driverFallback && LakeSupport.runningMode == LakeMode.STATIC) ->
                "图形驱动不支持动效，已切换为静态日夜画面。"
            direct -> "山野桌面直放 · 兼容动态，保留日夜、水面与飞鸟。"
            else -> "兼容动态 · 保留日夜、水面与飞鸟。返回即可管理壁纸。"
        }
    }

    private fun update(on: Boolean) {
        enabled = on
        action.isEnabled = true
        action.text = when {
            dynamic -> if (on) "关闭壁纸" else "启用壁纸"
            on -> "恢复原背景"
            else -> "用作桌面背景"
        }
    }

    private fun still(on: Boolean?) {
        action.isEnabled = false
        DesktopBridge.lakeBackground(this, on) { actual ->
            if (isFinishing || isDestroyed) return@lakeBackground
            update(actual == true)
            if (actual == null) {
                hint.text = "使用静态背景需要山野桌面 0.7.58 或更新版本，请先安装或升级。"
                if (on != null) message("未能连接新版山野桌面，背景未变更")
            } else {
                describe(LakeMode.STATIC)
                if (on != null) message(if (actual) "已应用栖湖静态背景" else "已恢复原背景")
            }
        }
    }

    private fun requestDesktop(on: Boolean?) {
        if (directPending) return
        directPending = true
        action.isEnabled = false
        action.text = "正在确认…"
        DesktopBridge.desktopPlayback(this, on) { actual ->
            directPending = false
            if (isFinishing || isDestroyed) return@desktopPlayback
            update(actual ?: DesktopBridge.directEnabled(this))
            when {
                actual == null -> message("未收到山野桌面确认，请检查桌面版本并重试")
                on != null && actual != on -> message(if (actual) "关闭失败，桌面直放仍已开启" else "未能启用桌面直放")
                on != null -> message(if (actual) "已启用山野桌面直放" else "已关闭桌面直放")
                else -> Unit
            }
        }
    }

    private fun toggle() {
        if (!dynamic) return still(!enabled)
        if (direct) return requestDesktop(!enabled)
        if (enabled) {
            SceneStore.setEnabled(this, false)
            DesktopBridge.disableLive(this)
            update(false)
        } else if (LakeSupport.active(this)) {
            applyLive()
        } else if (!pending) {
            pending = LakeSupport.confirm(this, CONFIRM)
            if (!pending) message("无法打开系统动态壁纸设置，已保留原背景")
        }
    }

    private fun applyLive() {
        SceneStore.setEnabled(this, true)
        DesktopBridge.enableLive(this)
        update(true)
    }

    private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("pending", pending)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CONFIRM && pending) {
            pending = false
            if (LakeSupport.active(this)) applyLive() else message("尚未启用，原背景已保留")
        }
    }

    override fun onResume() {
        super.onResume()
        showing = true
        when {
            direct -> requestDesktop(null)
            dynamic -> update(LakeSupport.active(this) && SceneStore.isEnabled(this))
            else -> still(null)
        }
    }

    override fun onPause() {
        showing = false
        super.onPause()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val window = LakeWindow(applicationContext, holder, alive = { preview === Thread.currentThread() }, visible = { showing },
            staticOnly = LakeSupport.choice(this) == LakeChoice.STATIC,
            phase = { phase }, onMode = { mode ->
                val owner = Thread.currentThread()
                runOnUiThread {
                    if (preview !== owner || isDestroyed || isFinishing) return@runOnUiThread
                    describe(mode)
                    cover.animate().alpha(0f).setDuration(160L).withEndAction {
                        if (preview === owner) cover.setImageDrawable(null)
                    }.start()
                }
            })
        preview = Thread({
            try {
                if (dynamic) {
                    val owner = Thread.currentThread()
                    val bitmap = runCatching {
                        val light = phase ?: LakeScene.current(applicationContext, System.currentTimeMillis())
                        LakeScene.decode(applicationContext, light.dominant, 2)
                    }.getOrNull()
                    if (bitmap != null) runOnUiThread {
                        if (preview === owner && !isDestroyed && !isFinishing) {
                            cover.alpha = 1f
                            cover.setImageBitmap(bitmap)
                        }
                    }
                }
                window.render(dynamic)
            } catch (_: InterruptedException) {
                // Surface 被关闭。
            } catch (e: RuntimeException) {
                android.util.Log.w("CarWallpaper", "Lake preview closed", e)
            }
        }, "LakePreview")
        preview?.start()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val worker = preview
        preview = null
        cover.animate().cancel()
        cover.setImageDrawable(null)
        worker?.interrupt()
        worker?.join(1000)
    }

    companion object {
        private const val CONFIRM = 201
        fun open(activity: Activity, still: Boolean = false) {
            activity.startActivity(Intent(activity, LakeCompatibilityActivity::class.java).putExtra("still", still))
        }
    }
}
