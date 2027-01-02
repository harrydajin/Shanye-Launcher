package com.example.carwallpaper

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLES30
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 单个场景壁纸的独立预览页：实时渲染该场景，并按与系统壁纸完全一致的
 * 昼夜调色流程（GPU 窗口直绘 + 着色器曝光/色温/饱和度）输出预览，
 * 点击「使用」才真正切换壁纸。
 */
class WallpaperDetailActivity : Activity() {
    private var previewView: ScenePreviewView? = null
    private var mtPreviewView: MtFujiPreviewView? = null
    private var lakePreview: LakePreviewView? = null
    private var videoPreviewView: VideoPreviewView? = null
    private var scenePath: String = ""
    private var sceneTitle: String = ""
    private var baseKey: String = ""
    private var previewPath: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        hideSystemBars()

        scenePath = intent.getStringExtra(EXTRA_PATH).orEmpty()
        sceneTitle = intent.getStringExtra(EXTRA_TITLE) ?: scenePath
        val landscape = LakeScene.isLandscape(scenePath)
        val support = LakeSupport.inspect(this)
        if (support.useLakePreview(scenePath == LakeScene.PATH)) {
            LakeCompatibilityActivity.open(this)
            finish()
            return
        }
        val file = if (landscape) null else SceneStore.resolveFile(this, scenePath)
        if (!landscape && file == null) {
            toast("场景文件不可用")
            finish()
            return
        }

        if (file != null && !VideoWallpaper.isVideoPath(file.absolutePath) && !SceneExtension.supportsScenes(this)) {
            android.app.AlertDialog.Builder(this)
                .setTitle("当前设备无法预览这张壁纸")
                .setMessage("此类壁纸需要 OpenGL ES 3.0 或更高版本。文件已保留，当前壁纸不会改变。")
                .setPositiveButton("返回", null)
                .setOnDismissListener { finish() }
                .show()
            return
        }
        if (!landscape) WallpaperAudioSpectrum.requestPermissionIfNeeded(this)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        baseKey = if (landscape) scenePath else file!!.absolutePath
        val now = System.currentTimeMillis()
        // 详情页始终预览当前点击的这张壁纸本身，不替换成方案里其他时段的壁纸
        val resolvedPreview = baseKey
        previewPath = resolvedPreview
        val previewFile = if (landscape) null else file
        if (previewPath == LakeScene.PATH) {
            val lake = LakePreviewView(this)
            lakePreview = lake
            root.addView(lake, FrameLayout.LayoutParams(-1, -1))
        } else if (landscape) {
            val sv = MtFujiPreviewView(this)
            mtPreviewView = sv
            root.addView(sv, FrameLayout.LayoutParams(-1, -1))
        } else if (VideoWallpaper.isVideoPath(previewFile!!.absolutePath)) {
            val vv = VideoPreviewView(this, previewFile, baseKey)
            videoPreviewView = vv
            root.addView(vv, FrameLayout.LayoutParams(-1, -1))
        } else {
            val lib = SceneLayer(applicationContext)
            val sv = ScenePreviewView(this, lib, previewFile, baseKey)
            previewView = sv
            root.addView(sv, FrameLayout.LayoutParams(-1, -1))
        }

        // 顶部：返回 + 场景名称
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(14), dp(24), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xB3000000.toInt(), 0x00000000)
            )
        }
        top.addView(TextView(this).apply {
            text = "‹ 返回"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(0, dp(6), dp(18), dp(6))
            setOnClickListener { finish() }
        })
        top.addView(TextView(this).apply {
            text = sceneTitle
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        lakePreview?.let { top.addView(it.controls()) }
        previewView?.let { preview ->
            val options = TextView(this).apply {
                text = "场景效果"
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(18),0,dp(18),0)
                background = GradientDrawable().apply {
                    setColor(0xb3132436.toInt())
                    setStroke(dp(1),0x509fd6ff)
                    cornerRadius = dp(14).toFloat()
                }
                visibility = View.GONE
            }
            top.addView(options,LinearLayout.LayoutParams(-2,dp(46)))
            preview.onControls = { tuner ->
                options.visibility = if (tuner?.available == true) View.VISIBLE else View.GONE
                options.setOnClickListener { tuner?.show(this) }
            }
        }
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // 底部：场景名提示 + 「使用」按钮
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), dp(18), dp(28), dp(22))
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xB3000000.toInt(), 0x00000000)
            )
        }
        val planNow = DayNight.planFor(this, baseKey)
        val masterOn = SceneClock.followSystem(this)
        val infoText = when {
            !support.canApplyScenes -> "${support.reason}，此壁纸仅供预览"
            !masterOn -> "日夜已关闭 · 固定显示日间原画面"
            lakePreview != null -> "时段仅供预览，使用后跟随桌面"
            planNow.mode == DayNight.Mode.SCHEDULE -> {
                val slot = DayNight.resolveSlot(this, planNow, now)
                val activePath = DayNight.activePathFor(this, baseKey, planNow, now)
                val activeTitle = DayNight.titleFor(this, activePath)
                "当前预览：日间主壁纸 · 此刻生效：${slot.shortLabel} · $activeTitle"
            }
            else -> "预览场景：$sceneTitle"
        }
        bottom.addView(TextView(this).apply {
            text = if (support.desktopPlayback && support.canApplyScenes) "山野桌面直放 · $infoText" else infoText
            setTextColor(Color.parseColor("#CFE3F5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 2
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val dayNightLabel = if (!masterOn) "日夜：已关闭" else when (planNow.mode) {
            DayNight.Mode.NATIVE -> "日夜：自带"
            DayNight.Mode.LIGHTING -> "日夜：光照调色"
            DayNight.Mode.SCHEDULE -> "日夜：切换壁纸"
        }
        val dayNightBtn = TextView(this).apply {
            text = dayNightLabel
            setTextColor(Color.parseColor("#CFE3F5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#99152130"))
                setStroke(dp(1), Color.parseColor("#3A5068"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setOnClickListener { showDayNightDialog() }
        }
        bottom.addView(dayNightBtn, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12) })
        val useBtn = TextView(this).apply {
            text = "使用"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1F8A70"))
                cornerRadius = dp(14).toFloat()
            }
            setPadding(dp(38), dp(12), dp(38), dp(12))
            setOnClickListener { useCurrentScene(this) }
        }
        if (support.canApplyScenes) bottom.addView(useBtn)
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        setContentView(root)
    }

    private fun useCurrentScene(button: TextView) {
        if (scenePath.isBlank()) return
        val support = LakeSupport.inspect(this)
        if (!support.canApplyScenes) return toast("${support.reason}，当前背景未改变")
        val wasSlideshow = WallpaperSlideshow.config(this).enabled
        try {
            if (LakeScene.isLandscape(scenePath)) {
                SceneStore.selectSpecial(this, scenePath, sceneTitle)
            } else if (scenePath.startsWith("/")) {
                SceneStore.selectFile(this, File(scenePath), sceneTitle)
            } else {
                SceneStore.selectAsset(this, SceneStore.normalizedAssetRel(scenePath), sceneTitle)
            }
            if (wasSlideshow) WallpaperSlideshow.setEnabled(this, false)
        } catch (t: Throwable) {
            toast("切换失败：${t.message}")
            return
        }
        val selected = if (wasSlideshow) "已选择「$sceneTitle」，并退出幻灯片播放" else "已选择「$sceneTitle」"
        if (support.desktopPlayback) {
            button.isEnabled = false
            button.text = "应用中…"
            DesktopBridge.desktopPlayback(this, true) { actual ->
                if (isDestroyed || isFinishing) return@desktopPlayback
                if (actual == true) {
                    toast(selected)
                    finish()
                } else {
                    button.isEnabled = true
                    button.text = "重试"
                    toast(if (actual == null) "设置已保存，未收到山野桌面确认" else "设置已保存，桌面直放未启用")
                }
            }
            return
        }
        toast(selected)
        // 系统动态壁纸组件已是山野壁纸（比如外观里清过背景、桌面侧只是关了开关），
        // 直接通知桌面重新启用动态壁纸模式；否则带去系统确认页启用。
        if (LakeSupport.active(this)) {
            SceneStore.setEnabled(this, true)
            DesktopBridge.enableLive(this)
        } else {
            pendingLiveConfirm = LakeSupport.confirm(this, REQ_LIVE)
            if (!pendingLiveConfirm) toast("无法打开系统动态壁纸设置，桌面背景未改变")
            return
        }
        finish()
    }

    private var pendingLiveConfirm = false

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_LIVE) {
            pendingLiveConfirm = false
            if (LakeSupport.active(this)) {
                SceneStore.setEnabled(this, true)
                DesktopBridge.enableLive(this)
            } else toast("尚未启用，已保留原背景")
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        previewView?.setRendering(true)
        mtPreviewView?.setRendering(true)
        lakePreview?.setRendering(true)
        videoPreviewView?.setRendering(true)
        if (pendingLiveConfirm && LakeSupport.active(this)) {
            pendingLiveConfirm = false
            SceneStore.setEnabled(this, true)
            DesktopBridge.enableLive(this)
            finish()
        }
    }

    override fun onPause() {
        previewView?.setRendering(false)
        mtPreviewView?.setRendering(false)
        lakePreview?.setRendering(false)
        videoPreviewView?.setRendering(false)
        super.onPause()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun textView(text: String, sizeSp: Float, color: String, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor(color))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        }

    private fun optionBackground(selected: Boolean) = GradientDrawable().apply {
        setColor(Color.parseColor(if (selected) "#243A52" else "#141E2B"))
        setStroke(dp(1), Color.parseColor(if (selected) "#5A9BE6" else "#2A3A4C"))
        cornerRadius = dp(12).toFloat()
    }

    private fun showDayNightDialog() {
        val plan = DayNight.planFor(this, baseKey)
        if (DayNight.supportsNative(this, baseKey)) {
            AlertDialog.Builder(this)
                .setTitle("「$sceneTitle」自带日夜过渡")
                .setMessage(
                    "这套壁纸本身带有日间 / 黄昏 / 夜间多层画面，会跟随系统和太阳高度角自动过渡，无需额外设置。\n\n" +
                        "顶部「日夜调色（总开关）」开启时按系统日夜与太阳高度角切换；关闭后固定显示日间原画面，不做日夜变化。"
                )
                .setPositiveButton("知道了", null)
                .show()
            return
        }

        var mode = if (plan.mode == DayNight.Mode.SCHEDULE) {
            DayNight.Mode.SCHEDULE
        } else {
            DayNight.Mode.LIGHTING
        }
        val slots = HashMap<String, String>()
        for (slot in DayNight.Slot.entries) {
            val raw = plan.slotRaw(slot)
            val key = if (raw.isNotEmpty()) DayNight.canonical(this, raw) else ""
            slots[slot.key] = if (key.isNotEmpty() && DayNight.isAvailable(this, key)) key else ""
        }

        val rootBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
        }
        rootBox.addView(textView(
            "这套壁纸本身不带日夜过渡，请选择它随系统时间变化的方式：",
            13f, "#9BB4CC"
        ).apply { setPadding(0, 0, 0, dp(10)) })

        val lightIndicator = textView("●", 18f, "#5A9BE6")
        val scheduleIndicator = textView("○", 18f, "#5A9BE6")
        val lightRow = buildOptionRow(
            lightIndicator,
            "光照模拟",
            "按太阳高度角自动调整亮度、色温和饱和度，适合风景、自然类壁纸。"
        )
        val scheduleRow = buildOptionRow(
            scheduleIndicator,
            "指定日间 / 夜间壁纸",
            "自己挑选日间和夜间分别显示的壁纸，到点自动切换并淡入淡出；可另设黄昏壁纸。"
        )
        rootBox.addView(lightRow)
        rootBox.addView(scheduleRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val scheduleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        scheduleBox.addView(textView(
            "为各时段选择壁纸（不设置则沿用「$sceneTitle」）：",
            12f, "#9BB4CC"
        ).apply { setPadding(0, 0, 0, dp(6)) })

        val slotValueViews = HashMap<String, TextView>()
        fun slotDisplay(slot: DayNight.Slot): String {
            val v = slots[slot.key].orEmpty()
            if (v.isEmpty()) return if (slot.optional) "不设置（跳过）" else "沿用主壁纸"
            return DayNight.titleFor(this, v)
        }
        fun refreshSlots() {
            for ((key, tv) in slotValueViews) {
                val slot = DayNight.Slot.entries.firstOrNull { it.key == key } ?: continue
                tv.text = slotDisplay(slot)
            }
        }
        fun pickSlot(slot: DayNight.Slot) {
            val choices = ArrayList<Pair<String, String>>()
            choices.add(
                (if (slot.optional) "不设置（直接日↔夜切换）" else "沿用主壁纸（$sceneTitle）") to ""
            )
            val baseCanonical = DayNight.canonical(this, baseKey)
            for ((title, path) in DayNight.availableChoices(this)) {
                if (DayNight.canonical(this, path) == baseCanonical) continue
                choices.add(title to path)
            }
            val current = DayNight.canonical(this, slots[slot.key] ?: "")
            val labels = choices.map { (title, path) ->
                val checked = path.isNotEmpty() && DayNight.canonical(this, path) == current
                (if (checked) "✓ " else "") + title
            }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("选择${slot.label}")
                .setItems(labels) { _, which ->
                    slots[slot.key] = choices[which].second
                    refreshSlots()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        for (slot in DayNight.Slot.entries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#141E2B"))
                    setStroke(dp(1), Color.parseColor("#2A3A4C"))
                    cornerRadius = dp(10).toFloat()
                }
                isClickable = true
                setOnClickListener { pickSlot(slot) }
            }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(textView(slot.label, 14f, "#EAF4FF", true))
            left.addView(textView(
                if (slot.optional) "可选，不设置则直接日↔夜切换" else "不设置则沿用主壁纸",
                11f, "#8198AE"
            ).apply { setPadding(0, dp(2), 0, 0) })
            row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val valueView = textView(slotDisplay(slot), 13f, "#BFE0FF").apply {
                gravity = Gravity.END
                maxWidth = dp(360)
            }
            slotValueViews[slot.key] = valueView
            row.addView(valueView, LinearLayout.LayoutParams(-2, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(10)
            })
            scheduleBox.addView(row, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
        }
        scheduleBox.addView(textView(
            "开启「日夜调色（总开关）」时按系统日夜切换；关闭后固定显示日间主壁纸，不切换也不调色。",
            11f, "#8198AE"
        ).apply { setPadding(0, dp(8), 0, 0) })
        rootBox.addView(scheduleBox, LinearLayout.LayoutParams(-1, -2))

        fun refreshMode() {
            lightIndicator.text = if (mode == DayNight.Mode.LIGHTING) "●" else "○"
            scheduleIndicator.text = if (mode == DayNight.Mode.SCHEDULE) "●" else "○"
            lightIndicator.setTextColor(Color.parseColor(if (mode == DayNight.Mode.LIGHTING) "#5A9BE6" else "#5A738C"))
            scheduleIndicator.setTextColor(Color.parseColor(if (mode == DayNight.Mode.SCHEDULE) "#5A9BE6" else "#5A738C"))
            lightRow.background = optionBackground(mode == DayNight.Mode.LIGHTING)
            scheduleRow.background = optionBackground(mode == DayNight.Mode.SCHEDULE)
            scheduleBox.visibility = if (mode == DayNight.Mode.SCHEDULE) View.VISIBLE else View.GONE
        }
        lightRow.setOnClickListener {
            mode = DayNight.Mode.LIGHTING
            refreshMode()
        }
        scheduleRow.setOnClickListener {
            mode = DayNight.Mode.SCHEDULE
            refreshMode()
        }
        refreshMode()

        val scroll = ScrollView(this).apply { addView(rootBox) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("「$sceneTitle」日夜变化")
            .setView(scroll)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (mode == DayNight.Mode.SCHEDULE) {
                    if (slots.values.none { it.isNotBlank() }) {
                        toast("请至少为一个时段选择壁纸，或改用「光照模拟」")
                        return@setOnClickListener
                    }
                    DayNight.setPlan(this, baseKey, DayNight.Plan(DayNight.Mode.SCHEDULE, slots.toMap()))
                    toast("已保存日夜切换设置，到点会自动切换壁纸")
                } else {
                    DayNight.setPlan(this, baseKey, DayNight.Plan(DayNight.Mode.LIGHTING))
                    toast("已改为光照模拟：按太阳高度角自动调色")
                }
                dialog.dismiss()
                recreate()
            }
        }
        dialog.show()
    }

    private fun buildOptionRow(
        indicator: TextView,
        title: String,
        desc: String,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
        }
        row.addView(indicator, LinearLayout.LayoutParams(dp(28), LinearLayout.LayoutParams.WRAP_CONTENT))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(textView(title, 15f, "#EAF4FF", true))
        col.addView(textView(desc, 12f, "#9BB4CC").apply { setPadding(0, dp(3), 0, 0) })
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun hideSystemBars() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    /** 用独立 EGL 线程把场景渲染到 SurfaceView 上（含与系统壁纸一致的昼夜调色） */
    private class ScenePreviewView(
        context: Context,
        private val lib: SceneLayer,
        private val file: File,
        private val baseKey: String,
    ) : SurfaceView(context), SurfaceHolder.Callback {
        private var thread: PreviewThread? = null
        var onControls: ((SceneTuner?) -> Unit)? = null

        init {
            holder.addCallback(this)
            holder.setFormat(PixelFormat.OPAQUE)
        }

        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN ||
                event.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
                lib.touch(true,event.x,event.y,event.pressure)
            } else if (event.actionMasked == android.view.MotionEvent.ACTION_UP ||
                event.actionMasked == android.view.MotionEvent.ACTION_CANCEL) lib.touch(false,event.x,event.y,0f)
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP) performClick()
            return true
        }

        override fun performClick(): Boolean = super.performClick()

        fun setRendering(on: Boolean) {
            thread?.setVisible(on)
        }

        override fun surfaceCreated(holder: SurfaceHolder) = Unit

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            if (width <= 0 || height <= 0) return
            val existing = thread
            if (existing != null && existing.isAlive) {
                existing.resize(width, height)
                return
            }
            val t = PreviewThread(context.applicationContext, lib, holder, width, height, file, baseKey) { source, tuner ->
                post { if (thread === source) onControls?.invoke(tuner) }
            }
            thread = t
            t.start()
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            val t = thread
            thread = null
            onControls?.invoke(null)
            t?.shutdown()
        }

        private class PreviewThread(
            private val appCtx: Context,
            private val lib: SceneLayer,
            private val holder: SurfaceHolder,
            private var width: Int,
            private var height: Int,
            private val file: File,
            private val baseKey: String,
            private val onControls: (PreviewThread,SceneTuner?) -> Unit,
        ) : Thread("ScenePreview") {
            private val frameClock = SceneFrameClock(appCtx)
            @Volatile private var running = true
            @Volatile private var visible = true
            @Volatile private var pendingW = width
            @Volatile private var pendingH = height

            private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
            private var context: EGLContext = EGL14.EGL_NO_CONTEXT
            private var compContext: EGLContext = EGL14.EGL_NO_CONTEXT
            private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE

            private var textureId = 0
            private var program = 0
            private var quadVbo = 0
            private var aPos = 0
            private var aUv = 0
            private var uTex = 0
            private var uTint = 0
            private var uBright = 0
            private var uSat = 0

            @Volatile private var grade = floatArrayOf(1f, 1f, 1f, 1f, 1f)
            private var previewCarNight = false
            private var previewCarTime = false
            private var previewAudioReactive = false
            private var previewCarNightApplied = Float.NaN
            private var previewCarTimeApplied = Float.NaN
            private val spectrumFrame = FloatArray(64)
            private val spectrumOwner = "preview@" + System.identityHashCode(this)

            fun setVisible(v: Boolean) { visible = v }
            fun resize(w: Int, h: Int) { pendingW = w; pendingH = h }
            fun shutdown() {
                running = false
                interrupt()
                runCatching { join(1200) }
            }

            override fun run() {
                try {
                    if (!initEgl()) return
                    lib.load(file)
                    lib.resize(width, height)
                    val caps = SceneCapabilities.capabilities(file)
                    previewCarNight = caps.supportsCarNight
                    previewCarTime = caps.supportsCarTimeOfDay
                    previewAudioReactive = caps.audioReactive
                    WallpaperAudioSpectrum.setOwnerActive(spectrumOwner, appCtx, previewAudioReactive)
                    if (previewCarNight || previewCarTime) {
                        applyPreviewBridge()
                    }
                    Log.i(TAG, "preview scene loaded: ${file.absolutePath}")
                    grade = computeGrade()

                    var presented: SceneTuner? = null
                    var frames = 0L
                    var lastGradeCheck = 0L
                    while (running) {
                        if (!holder.surface.isValid) break
                        if (!visible) {
                            Thread.sleep(60)
                            continue
                        }
                        val frameStart = android.os.SystemClock.elapsedRealtime()
                        val pw = pendingW
                        val ph = pendingH
                        if (pw > 0 && ph > 0 && (pw != width || ph != height)) {
                            width = pw
                            height = ph
                            resetCompositeTexture()
                            EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                            lib.resize(width, height)
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastGradeCheck >= 1000L) {
                            lastGradeCheck = now
                            grade = computeGrade()
                            if (previewCarNight || previewCarTime) {
                                EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                                applyPreviewBridge()
                            }
                        }

                        // Match the live wallpaper. Keep neutral frames on the window
                        // back buffer and only composite when day/night grading is active.
                        EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                        GLES20.glViewport(0, 0, width, height)
                        if (previewAudioReactive) {
                            WallpaperAudioSpectrum.fill(spectrumFrame)
                            lib.audio(spectrumFrame)
                        }
                        lib.draw()
                        if (presented !== lib.tuner) {
                            presented = lib.tuner
                            onControls(this,presented)
                        }

                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                        if (grade.any { kotlin.math.abs(it-1f) > .002f }) {
                            // The drawable stays current on this thread. Copy its color buffer
                            // before clearing it, without a CPU readback or a texture upload.
                            EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)
                            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                            GLES30.glBindSampler(0, 0)
                            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                            if (textureId == 0) createCompositeTexture(width, height)
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
                            GLES20.glCopyTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height)
                            GLES20.glViewport(0, 0, width, height)
                            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
                            GLES20.glDisable(GLES20.GL_BLEND)
                            GLES20.glColorMask(true, true, true, true)
                            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
                            GLES20.glDisable(GLES20.GL_CULL_FACE)
                            GLES20.glClearColor(0f, 0f, 0f, 1f)
                            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                            GLES20.glUseProgram(program)
                            GLES20.glUniform1i(uTex, 0)
                            val g = grade
                            GLES20.glUniform1f(uBright, g[0])
                            GLES20.glUniform3f(uTint, g[1], g[2], g[3])
                            GLES20.glUniform1f(uSat, g[4])
                            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
                            GLES20.glEnableVertexAttribArray(aPos)
                            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, 0)
                            GLES20.glEnableVertexAttribArray(aUv)
                            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, 8)
                            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                            GLES20.glDisableVertexAttribArray(aPos)
                            GLES20.glDisableVertexAttribArray(aUv)
                            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
                        }
                        if (lib.pacedScene) frameClock.beforeSwap(display,windowSurface)
                        EGL14.eglSwapBuffers(display, windowSurface)
                        frames++
                        if (frames == 1L) {
                            Log.i(TAG, "preview frame 1 ok grade=${grade.joinToString { "%.2f".format(it) }}")
                        }
                        val cost = android.os.SystemClock.elapsedRealtime() - frameStart
                        if (lib.pacedScene) frameClock.awaitNext()
                        else if (cost < 33L) Thread.sleep(33L - cost)
                    }
                } catch (t: Throwable) {
                    if (running) {
                        Log.e(TAG, "preview render failed", t)
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(appCtx, "此场景暂不支持，请更换壁纸", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                } finally {
                    WallpaperAudioSpectrum.clearOwner(spectrumOwner)
                    if (display != EGL14.EGL_NO_DISPLAY) {
                        EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                    }
                    runCatching { lib.release() }
                    if (display != EGL14.EGL_NO_DISPLAY) {
                        EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)
                        if (compContext != EGL14.EGL_NO_CONTEXT) releaseGl()
                        EGL14.eglMakeCurrent(
                            display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
                        )
                        if (windowSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, windowSurface)
                        if (compContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, compContext)
                        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                        EGL14.eglTerminate(display)
                    }
                }
            }

            private fun computeGrade(): FloatArray {
                return try {
                    DayNight.gradeFor(appCtx, baseKey, System.currentTimeMillis())
                } catch (_: Throwable) {
                    floatArrayOf(1f, 1f, 1f, 1f, 1f)
                }
            }

            private fun targetPreviewNight(): Float = try {
                DayNight.nativeNightFor(appCtx, baseKey, System.currentTimeMillis())
            } catch (_: Throwable) {
                0f
            }

            private fun targetPreviewTime(): Float = try {
                DayNight.nativeTimeFor(appCtx, baseKey, System.currentTimeMillis())
            } catch (_: Throwable) {
                0.5f
            }

            private fun applyPreviewBridge() {
                if (!previewCarNight && !previewCarTime) return
                val nightV = if (previewCarNight) targetPreviewNight().coerceIn(0f, 1f) else 0f
                val timeV = if (previewCarTime) {
                    val raw = targetPreviewTime()
                    ((raw % 1f) + 1f) % 1f
                } else 0.5f
                val nightChanged = previewCarNight &&
                    (previewCarNightApplied.isNaN() || kotlin.math.abs(previewCarNightApplied - nightV) >= 0.0005f)
                val timeChanged = previewCarTime &&
                    (previewCarTimeApplied.isNaN() || kotlin.math.abs(previewCarTimeApplied - timeV) >= 0.00005f)
                if (!nightChanged && !timeChanged) return
                val parts = ArrayList<String>(2)
                if (previewCarNight) {
                    parts.add(String.format(java.util.Locale.US, "\"car_night\":{\"value\":%.4f}", nightV))
                }
                if (previewCarTime) {
                    parts.add(String.format(java.util.Locale.US, "\"car_time_of_day\":{\"value\":%.5f}", timeV))
                }
                val json = "{" + parts.joinToString(",") + "}"
                runCatching {
                    lib.properties(json)
                    if (previewCarNight) previewCarNightApplied = nightV
                    if (previewCarTime) previewCarTimeApplied = timeV
                }.onFailure { Log.w(TAG, "preview applySceneProperties failed: $json", it) }
            }

            private fun initEgl(): Boolean {
                display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                if (display == EGL14.EGL_NO_DISPLAY) return false
                val ver = IntArray(2)
                if (!EGL14.eglInitialize(display, ver, 0, ver, 1)) return false
                val cfgAttr = intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, 0x40, // ES3
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 0,
                    EGL14.EGL_DEPTH_SIZE, 16,
                    EGL14.EGL_NONE
                )
                val configs = arrayOfNulls<EGLConfig>(1)
                val num = IntArray(1)
                if (!EGL14.eglChooseConfig(display, cfgAttr, 0, configs, 0, 1, num, 0) || num[0] <= 0) {
                    Log.e(TAG, "preview eglChooseConfig failed")
                    return false
                }
                context = EGL14.eglCreateContext(
                    display, configs[0], EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0
                )
                windowSurface = EGL14.eglCreateWindowSurface(
                    display, configs[0], holder.surface, intArrayOf(EGL14.EGL_NONE), 0
                )
                if (context == EGL14.EGL_NO_CONTEXT || windowSurface == EGL14.EGL_NO_SURFACE ||
                    !EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                ) {
                    Log.e(TAG, "preview EGL setup failed err=${EGL14.eglGetError()}")
                    return false
                }
                compContext = EGL14.eglCreateContext(
                    display, configs[0], context,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0
                )
                if (compContext == EGL14.EGL_NO_CONTEXT) {
                    Log.e(TAG, "preview comp EGL context failed err=${EGL14.eglGetError()}")
                    return false
                }
                if (!EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext) ||
                    !initGlResources()
                ) return false
                // 回到场景上下文，后续 initScene 等调用都在原上下文执行
                EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                return true
            }

            private fun resetCompositeTexture() {
                if (textureId == 0) return
                EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)
                GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
                textureId = 0
            }

            private fun createCompositeTexture(w: Int, h: Int) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                textureId = ids[0]
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
                )
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            }

            private fun initGlResources(): Boolean {
                val vs = "#version 100\n" +
                    "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv;\n" +
                    "void main(){ gl_Position=vec4(aPos,0.0,1.0); vUv=aUv; }"
                val fs = "#version 100\n" +
                    "precision mediump float; varying vec2 vUv; uniform sampler2D uTex;\n" +
                    "uniform vec3 uTint; uniform float uBright; uniform float uSat;\n" +
                    "void main(){ vec3 c=texture2D(uTex,vUv).rgb; float l=dot(c, vec3(0.299,0.587,0.114));\n" +
                    "c=mix(vec3(l), c, uSat); c=c*uTint*uBright; gl_FragColor=vec4(c,1.0); }"
                val vsh = compileShader(GLES20.GL_VERTEX_SHADER, vs)
                val fsh = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
                if (vsh == 0 || fsh == 0) return false
                program = GLES20.glCreateProgram()
                GLES20.glAttachShader(program, vsh)
                GLES20.glAttachShader(program, fsh)
                GLES20.glLinkProgram(program)
                val link = IntArray(1)
                GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, link, 0)
                GLES20.glDeleteShader(vsh)
                GLES20.glDeleteShader(fsh)
                if (link[0] == 0) {
                    Log.e(TAG, "preview program link failed: ${GLES20.glGetProgramInfoLog(program)}")
                    return false
                }
                uTex = GLES20.glGetUniformLocation(program, "uTex")
                uTint = GLES20.glGetUniformLocation(program, "uTint")
                uBright = GLES20.glGetUniformLocation(program, "uBright")
                uSat = GLES20.glGetUniformLocation(program, "uSat")
                aPos = GLES20.glGetAttribLocation(program, "aPos")
                aUv = GLES20.glGetAttribLocation(program, "aUv")
                val inter = floatArrayOf(
                    -1f, -1f, 0f, 0f,
                    1f, -1f, 1f, 0f,
                    -1f, 1f, 0f, 1f,
                    1f, 1f, 1f, 1f,
                )
                val quad = ByteBuffer.allocateDirect(inter.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                quad.put(inter).position(0)
                val vbo = IntArray(1)
                GLES20.glGenBuffers(1, vbo, 0)
                quadVbo = vbo[0]
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, inter.size * 4, quad, GLES20.GL_STATIC_DRAW)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
                return true
            }

            private fun compileShader(type: Int, src: String): Int {
                val s = GLES20.glCreateShader(type)
                GLES20.glShaderSource(s, src)
                GLES20.glCompileShader(s)
                val ok = IntArray(1)
                GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
                if (ok[0] == 0) {
                    Log.e(TAG, "preview shader compile failed: ${GLES20.glGetShaderInfoLog(s)}")
                    GLES20.glDeleteShader(s)
                    return 0
                }
                return s
            }

            private fun releaseGl() {
                if (program != 0) { GLES20.glDeleteProgram(program); program = 0 }
                if (textureId != 0) { GLES20.glDeleteTextures(1, intArrayOf(textureId), 0); textureId = 0 }
                if (quadVbo != 0) { GLES20.glDeleteBuffers(1, intArrayOf(quadVbo), 0); quadVbo = 0 }
            }
        }
    }

    companion object {
        const val EXTRA_PATH = "scene_path"
        const val EXTRA_TITLE = "scene_title"
        private const val TAG = "CarWallpaper"
        private const val REQ_LIVE = 4201
    }
}
