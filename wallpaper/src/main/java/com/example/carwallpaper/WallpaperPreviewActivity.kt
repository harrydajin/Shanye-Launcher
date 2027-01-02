package com.example.carwallpaper

import com.shanye.scene.SceneArchive

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.TypedValue
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** 山野壁纸选择页：缩略图 + 名称列表，点击进入单独预览页，再点「使用」才切换壁纸。 */
class WallpaperPreviewActivity : Activity() {
    private data class Entry(
        val title: String,
        val path: String,
        val preview: Bitmap?,
        val badge: String? = null,
        val hasMusic: Boolean = false,
        val category: String = "",
    )

    private data class DragPayload(val path: String, val title: String)
    private data class SlideshowDragPayload(
        val lane: WallpaperSlideshow.Lane,
        val path: String,
        val title: String,
    )

    private lateinit var mainScroll: ScrollView
    private lateinit var activeZone: LinearLayout
    private lateinit var listBox: LinearLayout
    private lateinit var cloudListBox: LinearLayout
    private lateinit var cloudStatus: TextView
    private lateinit var localTab: TextView
    private lateinit var cloudTab: TextView
    private lateinit var categoryRow: LinearLayout
    private var selectedCategory: String? = null
    private lateinit var localSection: LinearLayout
    private lateinit var cloudSection: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var support: WallpaperSupport
    private lateinit var lakeButton: TextView
    private var stillActive = false
    private var entries: List<Entry> = emptyList()
    private var entriesLoaded = false
    private var cloudItems: List<CloudWallpaper> = emptyList()
    private var cloudPreviews: Map<String, Bitmap> = emptyMap()
    private var cloudLoading = false
    private var cloudError: String? = null
    private var cloudLoadGeneration = 0
    private var currentTab = 0
    private val downloading = HashSet<String>()
    private val downloadProgress = HashMap<String, Int>()
    private val downloadBars = HashMap<String, android.widget.ProgressBar>()
    private val pauseRequests = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val finishingTransfers = HashSet<String>()
    private val cloudBadgeViews = HashMap<String, TextView>()
    private var loadGeneration = 0
    private var loadedThemeMode: String? = null
    private var loadedFollowSystem: Boolean? = null
    private var pendingEnableSwitch = false
    private var serviceActive = false
    private var desktopPending = false
    private var desktopUnavailable = false
    private val wallpaperActive get() = support.isPlaying(this)
    private var suppressSwitchCallback = false
    private lateinit var enableSwitch: Switch
    private lateinit var followSwitch: Switch
    private var slideshowNowText: TextView? = null
    private var slideshowRenderedPath: String? = null
    private var wallpaperDragging = false
    private val uiHandler = Handler(Looper.getMainLooper())
    private var uiTicker: Runnable? = null


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The configuration page never creates a GL context. Only check the selected
        // scene when previewing or applying it, never replace this page with a preview.
        support = LakeSupport.inspect(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        hideSystemBars()

        mainScroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#070B10")) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(20), dp(28), dp(28))
        }
        mainScroll.addView(root)

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_wallpaper)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(12) })
        titleRow.addView(TextView(this).apply {
            text = "山野壁纸"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        titleRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        lakeButton = pillButton("", 0xff1b3446.toInt(), 0xffceeaff.toInt()) {
            LakeCompatibilityActivity.open(this, still = stillActive || support.desktopMode == LakeMode.STATIC)
        }
        titleRow.addView(lakeButton, LinearLayout.LayoutParams(dp(152), dp(42)).apply { rightMargin = dp(12) })
        titleRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_settings)
            contentDescription = "壁纸设置"
            setColorFilter(Color.parseColor("#CFE3F5"))
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = roundBg(Color.parseColor("#141D28"), dp(10).toFloat(), Color.parseColor("#1C2938"))
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setOnClickListener { showSettingsMenu() }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        root.addView(titleRow)
        root.addView(TextView(this).apply {
            text = "点击壁纸预览，长按拖入生效区或幻灯片列表。自带日夜的壁纸可全天使用，其他壁纸可按时段排列。"
            setTextColor(Color.parseColor("#9FB1C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(6), 0, dp(12))
        })

        statusView = TextView(this).apply {
            setTextColor(Color.parseColor("#CFE3F5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setBackground(roundBg(Color.parseColor("#141D28"), dp(10).toFloat()))
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        root.addView(statusView)
        serviceActive = support.access == LiveAccess.ACTIVE
        refreshStatus()

        val switches = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBg(Color.parseColor("#141D28"), dp(12).toFloat(), Color.parseColor("#1C2938"))
            setPadding(dp(14), dp(4), dp(10), dp(4))
        }
        val enableRow = buildSwitchRow(
            "启用动态壁纸",
            "关闭后使用桌面自己的壁纸",
            wallpaperActive
        ) { checked -> onEnableToggled(checked) }
        enableSwitch = enableRow.second
        switches.addView(enableRow.first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        switches.addView(View(this).apply { setBackgroundColor(Color.parseColor("#1C2938")) },
            LinearLayout.LayoutParams(dp(1), dp(46)).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            })
        val followRow = buildSwitchRow(
            "日夜调色（总开关）",
            "开启后按各壁纸的日夜设置变化；关闭后固定显示日间原画面，不做调色与切换",
            SceneClock.followSystem(this)
        ) { checked -> onFollowToggled(checked) }
        followSwitch = followRow.second
        switches.addView(followRow.first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(14)
        })
        root.addView(switches, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        activeZone = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(Color.parseColor("#0E1622"), dp(14).toFloat(), Color.parseColor("#223247"))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        attachDropTarget(activeZone, null, 14)
        root.addView(activeZone, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        renderActiveZone()

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, dp(12))
        }
        localTab = tabButton("本地壁纸") { switchTab(0) }
        cloudTab = tabButton("云端壁纸") { switchTab(1) }
        tabs.addView(localTab, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) })
        tabs.addView(cloudTab, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(6) })
        tabs.addView(tabButton("＋ 导入") { pickLocalMedia() }.apply { styleTab(this, false) },
            LinearLayout.LayoutParams(dp(104),dp(40)).apply { leftMargin = dp(12) })
        root.addView(tabs)

        // 分类筛选栏：本地和云端共用，点分类筛选列表，右侧可新建/管理分类
        categoryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(4), dp(12))
        }
        val categoryScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(categoryRow)
        }
        root.addView(categoryScroll, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        localSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        localSection.addView(listBox)
        root.addView(localSection)

        cloudSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val cloudHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        cloudStatus = TextView(this).apply {
            text = "点击「刷新」从云端壁纸库获取列表"
            setTextColor(Color.parseColor("#9FB1C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        cloudHeader.addView(cloudStatus, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        cloudHeader.addView(pillButton("刷新", Color.parseColor("#1B2837"), Color.parseColor("#CFE3F5")) {
            loadCloudCatalog(true)
        }, LinearLayout.LayoutParams(dp(86), dp(36)).apply { leftMargin = dp(10) })
        cloudSection.addView(cloudHeader)
        cloudListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cloudSection.addView(cloudListBox)
        root.addView(cloudSection)

        setContentView(mainScroll)
        switchTab(0)

        MtFujiScene.ensureSeeded(applicationContext)
        loadEntries()
        loadCloudCatalog(false)
        if (savedInstanceState == null && intent?.getStringExtra("extension_page") == "renderer") {
            showRendererChoice()
        }
    }

    private fun matchesCategory(category: String): Boolean {
        val sel = selectedCategory ?: return true
        val clean = category.trim()
        return if (sel == CATEGORY_UNCATEGORIZED) clean.isEmpty() else clean.equals(sel, ignoreCase = true)
    }

    private fun categoryEmptyHint(cloud: Boolean = false): String {
        val scopeLabel = if (cloud) "云端壁纸" else "本地壁纸"
        return when (selectedCategory) {
            null -> "${scopeLabel}暂无壁纸"
            CATEGORY_UNCATEGORIZED -> "${scopeLabel}中没有未分类的壁纸"
            else -> "「${selectedCategory}」分类下暂无${scopeLabel}"
        }
    }

    private fun currentCategories(): List<String> =
        if (currentTab == 0) entries.map { it.category.trim() }
        else cloudItems.map { it.category.trim() }

    private fun categoryChip(text: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (selected) Color.WHITE else Color.parseColor("#A9BCCF"))
            background = roundBg(
                Color.parseColor(if (selected) "#1F8A70" else "#141D28"),
                dp(10).toFloat(),
                if (selected) null else Color.parseColor("#1C2938")
            )
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { onClick() }
        }

    private fun renderCategoryBar() {
        if (!::categoryRow.isInitialized) return
        categoryRow.removeAllViews()
        val itemCategories = currentCategories()
        val counts = LinkedHashMap<String, Int>()
        for (c in itemCategories) {
            if (c.isNotEmpty()) counts[c] = (counts[c] ?: 0) + 1
        }
        val knownOrder = listOf("风景", "动漫", "室内", "游戏", "汽车", "抽象", "其他")
        val names = counts.keys.sortedWith(
            compareBy<String> { name -> knownOrder.indexOf(name).let { if (it < 0) knownOrder.size else it } }
                .thenBy { it }
        ).toMutableList()
        val sel = selectedCategory
        if (sel != null && sel != CATEGORY_UNCATEGORIZED && names.none { it.equals(sel, ignoreCase = true) }) {
            names.add(sel)
        }
        val loading = (currentTab == 0 && !entriesLoaded) || (currentTab == 1 && cloudItems.isEmpty() && cloudLoading)
        val allLabel = if (loading && itemCategories.isEmpty()) "全部" else "全部 ${itemCategories.size}"
        categoryRow.addView(
            categoryChip(allLabel, selectedCategory == null) {
                selectedCategory = null
                refreshCategoryUi()
            },
            LinearLayout.LayoutParams(-2, dp(34)).apply { rightMargin = dp(8) }
        )
        for (name in names) {
            val count = counts[name] ?: 0
            categoryRow.addView(
                categoryChip("$name $count", selectedCategory?.equals(name, ignoreCase = true) == true) {
                    selectedCategory = name
                    refreshCategoryUi()
                },
                LinearLayout.LayoutParams(-2, dp(34)).apply { rightMargin = dp(8) }
            )
        }
        val uncatCount = itemCategories.count { it.isEmpty() }
        if (uncatCount > 0 || selectedCategory == CATEGORY_UNCATEGORIZED) {
            categoryRow.addView(
                categoryChip("未分类 $uncatCount", selectedCategory == CATEGORY_UNCATEGORIZED) {
                    selectedCategory = CATEGORY_UNCATEGORIZED
                    refreshCategoryUi()
                },
                LinearLayout.LayoutParams(-2, dp(34)).apply { rightMargin = dp(8) }
            )
        }
    }

    private fun refreshCategoryUi() {
        if (currentTab == 0) renderList() else renderCloudList()
    }

    private fun categoryPill(category: String): TextView {
        val clean = category.trim()
        val hasCategory = clean.isNotEmpty()
        return TextView(this).apply {
            text = if (hasCategory) clean else "未分类"
            setTextColor(if (hasCategory) Color.parseColor("#D8EFFF") else Color.parseColor("#9FB1C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(150)
            background = roundBg(
                Color.parseColor(if (hasCategory) "#CC102436" else "#99070B10"),
                dp(8).toFloat(),
                if (hasCategory) Color.parseColor("#557CB8E8") else Color.parseColor("#33FFFFFF")
            )
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
    }

    private fun showSettingsMenu() {
        val showRenderer = SceneExtension.available(this)
        val frost = FrostConfigStore.get(this)
        val autoMulti = TransitionConfig.autoMultiStage(this)
        val musicVol = (WallpaperMusic.getMasterVolume(this) * 100f).roundToInt()
        val musicOn = WallpaperMusic.isMusicEnabled(this)
        AlertDialog.Builder(this)
            .setTitle("设置")
            .setItems(
                arrayOf(
                    "栖湖渲染模式（${LakeSupport.choice(this).label}）",
                    "磨砂输出与模糊（${frost.mirrorWidth}px · 半径 ${frost.blurRadius} · ${frost.mirrorFps}fps）",
                    "自动探测多段过渡（${if (autoMulti) "已开启" else "已关闭"}）",
                    "壁纸音乐（${if (musicOn) "已开启" else "已关闭"}）",
                    "壁纸音乐音量（${musicVol}%）",
                    "运行状态（帧率与卡顿统计）",
                    "导入 .mpkg / 图片 / 视频",
                    *if (showRenderer) arrayOf("场景渲染内核（" +
                        (if (SceneExtension.selected(this) && SceneExtension.available(this)) "本机扩展" else "山野自研") + "）")
                    else emptyArray()
                )
            ) { _, which ->
                when (which) {
                    0 -> showLakeSettings(staticDesktop = stillActive)
                    1 -> showFrostSettingsDialog()
                    2 -> showTransitionSettingsDialog()
                    3 -> {
                        val next = !musicOn
                        WallpaperMusic.setMusicEnabled(this, next)
                        toast(if (next) "已开启壁纸音乐" else "壁纸音乐已关闭，所有壁纸不再播放音乐")
                    }
                    4 -> showMusicVolumeDialog()
                    5 -> showPerfStatusDialog()
                    6 -> pickLocalMedia()
                    7 -> showRendererChoice()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showRendererChoice() {
        val available = SceneExtension.available(this)
        val options = if (available) arrayOf("山野自研（默认）", "Wallpaper Engine 本机扩展")
            else arrayOf("山野自研（未检测到兼容的扩展）")
        AlertDialog.Builder(this)
            .setTitle("场景渲染内核")
            .setSingleChoiceItems(options, if (available && SceneExtension.selected(this)) 1 else 0) { dialog, index ->
                SceneExtension.select(this, index == 1 && SceneExtension.available(this))
                dialog.dismiss()
                toast("已切换场景内核，图片、视频和内置昼夜风景不受影响")
            }
            .setNegativeButton("取消", null).show()
    }

    private fun showMusicVolumeDialog() {
        val current = (WallpaperMusic.getMasterVolume(this) * 100f).roundToInt().coerceIn(0, 100)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
        }
        val label = TextView(this).apply {
            text = "壁纸音乐音量：${current}%"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val bar = SeekBar(this).apply {
            max = 100
            progress = current
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                label.text = "壁纸音乐音量：${progress.coerceIn(0, 100)}%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        val note = TextView(this).apply {
            text = "调节壁纸自带音乐和视频音轨的音量，不影响车机导航播报与外部音乐的音量。"
            setTextColor(Color.parseColor("#9FB1C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4), 0, dp(2))
        }
        content.addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        content.addView(bar, LinearLayout.LayoutParams(-1, dp(40)))
        content.addView(note, LinearLayout.LayoutParams(-1, -2))
        AlertDialog.Builder(this)
            .setTitle("壁纸音乐音量")
            .setView(content)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                WallpaperMusic.setMasterVolume(this, bar.progress / 100f)
                toast("壁纸音乐音量已设为 ${bar.progress}%")
            }
            .show()
    }

    private fun showPerfStatusDialog() {
        val p = WallpaperPerfMonitor.snapshot()
        val engineLabel = when (p.engine) {
            "lake" -> "山野 · 栖湖（完整动态）"
            "lake_compat" -> "山野 · 栖湖（兼容动态）"
            "lake_static" -> "山野 · 栖湖（静态日夜）"
            "scene" -> "场景壁纸"
            "video" -> "视频壁纸"
            "mtfuji" -> "富士山昼夜壁纸"
            else -> "—"
        }
        val timeLabel = if (p.updatedAt > 0L) {
            java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                .format(java.util.Date(p.updatedAt))
        } else "—"
        val statusLabel = when {
            !p.active -> "未运行"
            p.fps <= 0f -> "采样中"
            p.overLimit -> "超出阈值（${p.reason}）"
            else -> "正常"
        }
        val body = if (p.engine == "lake_static") {
            "栖湖当前使用静态日夜，画面按时段更新，无需持续渲染。"
        } else if (!p.active && p.frames == 0L && p.fps <= 0f) {
            "当前没有正在运行的壁纸，暂无性能数据。"
        } else {
            buildString {
                append("引擎：${engineLabel}\n")
                append("状态：$statusLabel\n")
                if (p.width > 0 && p.height > 0) append("分辨率：${p.width}×${p.height}\n")
                if (p.renderer.isNotBlank()) append("渲染器：${p.renderer}\n")
                if (p.fps > 0f) {
                    append("平均帧率：%.1f FPS\n".format(p.fps))
                    append("平均帧耗时：%.1f ms\n".format(p.avgFrameMs))
                    append("最大帧耗时：${p.maxFrameMs} ms\n")
                    append("卡顿占比：%.0f%%\n".format(p.jankRatio * 100f))
                }
                if (p.pssMb > 0f) append("进程内存 PSS：%.1f MB\n".format(p.pssMb))
                if (p.javaHeapMb > 0f) append("Java 堆占用：%.1f MB\n".format(p.javaHeapMb))
                append("已统计帧数：${p.frames}\n")
                append("更新时间：$timeLabel")
                if (p.recentEvents.isNotEmpty()) {
                    append("\n\n最近超限记录：")
                    val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                    p.recentEvents.forEach { e ->
                        append("\n${fmt.format(java.util.Date(e.timeMs))} · %.1f FPS · 卡顿 %.0f%% · %s".format(
                            e.fps, e.jankRatio * 100f, e.reason
                        ))
                    }
                }
            }
        }
        AlertDialog.Builder(this)
            .setTitle("运行状态")
            .setMessage(body)
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun showTransitionSettingsDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
        }
        val row = buildSwitchRow(
            "自动探测多段过渡",
            "开启后，大幅日夜切换会探测是否存在独立的黄昏/中间相，有则分两段平滑快进；关闭后不做探测，始终整段交叉淡化到目标状态。",
            TransitionConfig.autoMultiStage(this)
        ) { checked ->
            TransitionConfig.setAutoMultiStage(this, checked)
            toast(if (checked) "已开启自动探测多段过渡" else "已关闭自动探测：整段交叉淡化")
        }
        content.addView(row.first, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        val note = TextView(this).apply {
            text = "关闭后，日/夜大幅切换会直接从当前画面整段淡化到目标画面；开启时仅探测到独立中间相才拆成两段。切换壁纸或强制切换日夜状态后生效。"
            setTextColor(Color.parseColor("#9FB1C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4), 0, dp(2))
        }
        content.addView(note, LinearLayout.LayoutParams(-1, -2))
        AlertDialog.Builder(this)
            .setTitle("时间过渡")
            .setView(content)
            .setPositiveButton("完成", null)
            .show()
    }

    private fun showFrostSettingsDialog() {
        val widths = FrostConfigStore.widthValues()
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels.coerceAtLeast(1)
        val screenH = dm.heightPixels.coerceAtLeast(1)
        val current = FrostConfigStore.get(this)
        var widthIdx = widths.indices.minByOrNull { abs(widths[it] - current.mirrorWidth) } ?: 0
        var width = widths[widthIdx]
        var radius = current.blurRadius.coerceIn(
            FrostConfigStore.MIN_RADIUS, FrostConfigStore.MAX_RADIUS
        )
        var fps = current.mirrorFps.coerceIn(FrostConfigStore.MIN_FPS, FrostConfigStore.MAX_FPS)
        var targetSigma = FrostConfigStore.effectiveSigmaPx(width, radius, screenW)
        var suppress = false

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(6), dp(22), dp(4))
        }

        val widthLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val widthHint = TextView(this).apply {
            setTextColor(Color.parseColor("#9FB1C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, 0)
        }
        val widthBar = SeekBar(this).apply {
            max = (widths.size - 1).coerceAtLeast(0)
            progress = widthIdx
        }
        content.addView(widthLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        content.addView(widthHint, LinearLayout.LayoutParams(-1, -2))
        content.addView(widthBar, LinearLayout.LayoutParams(-1, dp(40)))

        val radiusLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val radiusHint = TextView(this).apply {
            setTextColor(Color.parseColor("#9FB1C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, 0)
        }
        val radiusBar = SeekBar(this).apply {
            max = (FrostConfigStore.MAX_RADIUS - FrostConfigStore.MIN_RADIUS).coerceAtLeast(0)
            progress = radius - FrostConfigStore.MIN_RADIUS
        }
        content.addView(radiusLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        content.addView(radiusHint, LinearLayout.LayoutParams(-1, -2))
        content.addView(radiusBar, LinearLayout.LayoutParams(-1, dp(40)))

        val fpsLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val fpsHint = TextView(this).apply {
            setTextColor(Color.parseColor("#9FB1C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, 0)
        }
        val fpsBar = SeekBar(this).apply {
            max = (FrostConfigStore.MAX_FPS - FrostConfigStore.MIN_FPS).coerceAtLeast(0)
            progress = fps - FrostConfigStore.MIN_FPS
        }
        content.addView(fpsLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        content.addView(fpsHint, LinearLayout.LayoutParams(-1, -2))
        content.addView(fpsBar, LinearLayout.LayoutParams(-1, dp(40)))

        val note = TextView(this).apply {
            text = "提高镜像分辨率可以保留更多飞鸟/星星细节；调整分辨率时，模糊半径会按等效全屏强度自动匹配。帧率越高卡片内动态越流畅，开销也越大。保存后约 1 秒内生效。"
            setTextColor(Color.parseColor("#9FB1C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4), 0, dp(2))
        }
        content.addView(note, LinearLayout.LayoutParams(-1, -2))

        fun refreshLabels() {
            val frameH = (width.toLong() * screenH / screenW).toInt().coerceAtLeast(1)
            widthLabel.text = "输出分辨率：${width} × ${frameH}"
            widthHint.text = "镜像帧宽度 ${width}px（屏幕 ${screenW}×${screenH}）"
            radiusLabel.text = "模糊半径：${radius} px"
            val actualSigma = FrostConfigStore.effectiveSigmaPx(width, radius, screenW)
            radiusHint.text = "2 遍盒式模糊 · 等效全屏 σ≈${
                String.format(Locale.US, "%.1f", actualSigma)
            } px"
            fpsLabel.text = "刷新帧率：${fps} fps"
            val interval = FrostConfigStore.intervalMsForFps(fps)
            fpsHint.text = "镜像帧约每 ${interval}ms 更新一次（壁纸渲染上限约 24~30fps）"
        }
        refreshLabels()

        widthBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val newWidth = widths[progress.coerceIn(widths.indices)]
                if (newWidth == width) return
                widthIdx = progress
                width = newWidth
                // 保持等效全屏模糊强度不变，自动换算配套的镜像帧模糊半径
                radius = FrostConfigStore.radiusForSigma(targetSigma, screenW, width)
                suppress = true
                radiusBar.progress = radius - FrostConfigStore.MIN_RADIUS
                suppress = false
                refreshLabels()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        radiusBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || suppress) return
                val newRadius = FrostConfigStore.MIN_RADIUS + progress
                if (newRadius == radius) return
                radius = newRadius
                targetSigma = FrostConfigStore.effectiveSigmaPx(width, radius, screenW)
                refreshLabels()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        fpsBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val newFps = FrostConfigStore.MIN_FPS + progress
                if (newFps == fps) return
                fps = newFps
                refreshLabels()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle("磨砂输出与模糊")
            .setView(content)
            .setPositiveButton("保存", null)
            .setNeutralButton("恢复默认", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                FrostConfigStore.set(this, width, radius, fps)
                toast("已保存：${width}px · 半径 ${radius} · ${fps}fps")

                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                width = FrostConfigStore.DEFAULT_WIDTH
                radius = FrostConfigStore.DEFAULT_RADIUS
                fps = FrostConfigStore.DEFAULT_FPS
                widthIdx = widths.indexOf(width).coerceAtLeast(0)
                targetSigma = FrostConfigStore.effectiveSigmaPx(width, radius, screenW)
                suppress = true
                widthBar.progress = widthIdx
                radiusBar.progress = radius - FrostConfigStore.MIN_RADIUS
                fpsBar.progress = fps - FrostConfigStore.MIN_FPS
                suppress = false
                refreshLabels()
                FrostConfigStore.reset(this)
                toast("已恢复默认：${FrostConfigStore.DEFAULT_WIDTH}px · 半径 ${FrostConfigStore.DEFAULT_RADIUS} · ${FrostConfigStore.DEFAULT_FPS}fps")
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private val localPicker = LocalWallpaperPicker(this) { file ->
        importWallpaper(Uri.fromFile(file), file.name)
    }

    private fun pickLocalMedia() {
        for (action in listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT)) {
            val picker = Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            if (runCatching { startActivityForResult(picker, REQ_IMPORT) }.isSuccess) return
        }
        localPicker.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LocalWallpaperPicker.REQUEST && grantResults.isNotEmpty()) {
            localPicker.start(denied = grantResults[0] != android.content.pm.PackageManager.PERMISSION_GRANTED)
        }
    }

    override fun onDestroy() {
        localPicker.close()
        super.onDestroy()
    }

    private fun tabButton(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setOnClickListener { onClick() }
    }

    private fun styleTab(tab: TextView, selected: Boolean) {
        tab.setBackground(roundBg(
            Color.parseColor(if (selected) "#1F8A70" else "#141D28"),
            dp(10).toFloat(),
            if (selected) null else Color.parseColor("#1C2938")
        ))
        tab.setTextColor(if (selected) Color.WHITE else Color.parseColor("#A9BCCF"))
    }

    private fun switchTab(tab: Int) {
        currentTab = tab
        localSection.visibility = if (tab == 0) View.VISIBLE else View.GONE
        cloudSection.visibility = if (tab == 1) View.VISIBLE else View.GONE
        styleTab(localTab, tab == 0)
        styleTab(cloudTab, tab == 1)
        renderCategoryBar()
        if (tab == 1 && cloudItems.isEmpty() && !cloudLoading) loadCloudCatalog(false)
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        localPicker.resumed()
        startUiTicker()
        support = LakeSupport.inspect(this)
        serviceActive = support.access == LiveAccess.ACTIVE
        enableSwitch.isEnabled = !desktopPending && (serviceActive || (support.access != LiveAccess.BLOCKED &&
            support.previewMode != LakeMode.STATIC))
        stillActive = false
        updateLakeButton()
        if (support.desktopPlayback && !desktopPending) requestDesktop(null)
        if (support.desktopMode == LakeMode.STATIC) refreshStillBackground()
        if (pendingEnableSwitch && serviceActive) {
            pendingEnableSwitch = false
            SceneStore.setEnabled(this, true)
            DesktopBridge.enableLive(this)
        }
        if (!pendingEnableSwitch) refreshSwitches()
        refreshStatus()
        renderActiveZone()
        if (entriesLoaded) {
            // 从预览页返回或桌面主题切换后，刷新缩略图（日夜切换方案的当前时段预览）和状态
            loadEntries()
        }
    }

    override fun onPause() {
        stopUiTicker()
        super.onPause()
    }

    private fun startUiTicker() {
        if (uiTicker != null) return
        val r = object : Runnable {
            override fun run() {
                if (!desktopPending && support.desktopPlayback && enableSwitch.isChecked != wallpaperActive) {
                    refreshSwitches()
                    updateLakeButton()
                    renderList()
                    renderActiveZone()
                }
                refreshStatus()
                refreshSlideshowNowText()
                refreshSlideshowVisualIfNeeded()
                uiHandler.postDelayed(this, 1000L)
            }
        }
        uiTicker = r
        uiHandler.postDelayed(r, 1000L)
    }

    private fun stopUiTicker() {
        uiTicker?.let { uiHandler.removeCallbacks(it) }
        uiTicker = null
    }

    private fun requestLive() {
        pendingEnableSwitch = LakeSupport.confirm(this, REQ_LIVE)
        if (!pendingEnableSwitch) {
            refreshSwitches()
            toast("无法打开系统动态壁纸设置。请在系统壁纸中选择山野壁纸，或使用栖湖静态背景")
        }
    }

    private fun refreshStillBackground() {
        DesktopBridge.lakeBackground(this, null) { on ->
            if (isFinishing || isDestroyed) return@lakeBackground
            stillActive = on == true && !wallpaperActive
            updateLakeButton()
            refreshStatus()
        }
    }

    private fun updateLakeButton() {
        lakeButton.visibility = if (support.canApplyScenes && !stillActive) View.GONE else View.VISIBLE
        lakeButton.text = when {
            stillActive -> "管理栖湖背景"
            support.desktopMode == LakeMode.STATIC -> "栖湖静态背景"
            else -> "栖湖兼容预览"
        }
    }

    /** 进入面板只查询，只有点击启用、使用或拖入生效区才改变桌面。 */
    private fun requestDesktop(enabled: Boolean?) {
        if (desktopPending) return
        val previousActive = wallpaperActive
        desktopPending = true
        enableSwitch.isEnabled = false
        DesktopBridge.desktopPlayback(this, enabled) { actual ->
            desktopPending = false
            if (isDestroyed || isFinishing || !support.desktopPlayback) return@desktopPlayback
            desktopUnavailable = actual == null
            if (actual == true) stillActive = false else if (actual == false) refreshStillBackground()
            enableSwitch.isEnabled = true
            updateLakeButton()
            refreshSwitches()
            refreshStatus()
            if (enabled != null || previousActive != wallpaperActive) {
                renderActiveZone()
                if (entriesLoaded) renderList()
                renderCloudList()
            }
            if (enabled != null) toast(when {
                actual == null -> "未收到山野桌面确认，请检查桌面版本后重试"
                actual != enabled -> if (actual) "关闭失败，桌面直放仍已开启" else "未能启用桌面直放"
                actual -> "已启用山野桌面直放"
                else -> "已关闭桌面直放"
            })
        }
    }

    private fun buildSwitchRow(
        title: String,
        subtitle: String,
        initialChecked: Boolean,
        onChange: (Boolean) -> Unit
    ): Pair<LinearLayout, Switch> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            setTextColor(Color.parseColor("#8FA3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(this).apply {
            isChecked = initialChecked
            buttonTintList = null
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.WHITE, Color.parseColor("#B8C7D9"))
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.parseColor("#1F8A70"), Color.parseColor("#3A4A5E"))
            )
            setOnCheckedChangeListener { _, checked ->
                if (!suppressSwitchCallback) onChange(checked)
            }
        }
        row.addView(sw, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
        return row to sw
    }

    private fun refreshSwitches() {
        suppressSwitchCallback = true
        enableSwitch.isChecked = wallpaperActive
        followSwitch.isChecked = SceneClock.followSystem(this)
        suppressSwitchCallback = false
    }

    private fun onEnableToggled(checked: Boolean) {
        if (support.desktopPlayback) return requestDesktop(checked)
        if (!checked) {
            pendingEnableSwitch = false
            SceneStore.setEnabled(this, false)
            DesktopBridge.disableLive(this)
            renderList()
            renderCloudList()
            refreshStatus()
            renderActiveZone()
            toast("已关闭山野壁纸，使用桌面自己的壁纸")
            return
        }
        serviceActive = LakeSupport.active(this)
        if (serviceActive) {
            SceneStore.setEnabled(this, true)
            DesktopBridge.enableLive(this)
            renderList()
            renderCloudList()
            refreshStatus()
            renderActiveZone()
            toast("已启用山野壁纸")
        } else {
            requestLive()
        }
    }

    private fun onFollowToggled(checked: Boolean) {
        SceneClock.setFollowSystem(this, checked)
        refreshStatus()
        renderActiveZone()
        loadEntries()
        toast(if (checked) "已开启日夜总开关：按各壁纸的日夜设置变化" else "已关闭日夜总开关：固定显示日间原画面，不调色也不切换")
    }

    // ---------------- 生效区与拖拽 ----------------

    private data class SlotSpec(
        val key: String,
        val role: String,
        val title: String,
        val subtitle: String,
        val path: String?,
        val configured: Boolean,
        val clearable: Boolean,
        val accent: Boolean = false,
    )

    private fun renderActiveZone() {
        if (!::activeZone.isInitialized) return
        activeZone.removeAllViews()
        slideshowNowText = null
        slideshowRenderedPath = null
        val slideCfg = runCatching { WallpaperSlideshow.config(this) }
            .getOrDefault(WallpaperSlideshow.Config())
        val baseKey = runCatching { SceneStore.currentKey(this) }.getOrNull()
        if (!slideCfg.enabled && baseKey.isNullOrBlank()) {
            activeZone.addView(TextView(this).apply {
                text = "生效区 · 暂无可用壁纸"
                setTextColor(Color.parseColor("#8FA3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            })
            return
        }
        val plan = baseKey?.let {
            runCatching { DayNight.planFor(this, it) }
                .getOrDefault(DayNight.Plan(DayNight.Mode.LIGHTING))
        } ?: DayNight.Plan(DayNight.Mode.LIGHTING)
        val baseCanon = baseKey?.let { DayNight.canonical(this, it) } ?: ""
        val masterOn = SceneClock.followSystem(this)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = if (slideCfg.enabled) "幻灯片播放" else "生效区"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        header.addView(TextView(this).apply {
            text = if (slideCfg.enabled) "拖入对应列表，按顺序或随机自动轮播"
            else "长按下方壁纸拖到这里松手生效"
            setTextColor(Color.parseColor("#8FA3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(10) })
        if (!slideCfg.enabled) {
            val badgeText = runCatching { DayNight.modeBadge(this@WallpaperPreviewActivity, baseCanon) }
                .getOrDefault("光照调色")
                .let { if (VideoWallpaper.isVideoPath(baseCanon)) "视频 · $it" else it }
            header.addView(TextView(this).apply {
                text = badgeText
                setTextColor(Color.parseColor("#CFE3F5"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = roundBg(Color.parseColor("#162433"), dp(8).toFloat())
                setPadding(dp(9), dp(4), dp(9), dp(4))
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        val modeBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBg(Color.parseColor("#0B121B"), dp(8).toFloat(), Color.parseColor("#233246"))
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        modeBox.addView(smallPill("单张", !slideCfg.enabled) { setSlideshowEnabled(false) },
            LinearLayout.LayoutParams(-2, dp(27)))
        modeBox.addView(smallPill("幻灯片", slideCfg.enabled) { setSlideshowEnabled(true) },
            LinearLayout.LayoutParams(-2, dp(27)).apply { leftMargin = dp(2) })
        header.addView(modeBox, LinearLayout.LayoutParams(-2, -2))
        activeZone.addView(header, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        if (slideCfg.enabled) {
            renderSlideshowBody(slideCfg)
            return
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        activeZone.addView(row, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        if (plan.mode == DayNight.Mode.NATIVE) {
            val title = DayNight.titleFor(this, baseCanon)
            val card = buildSlotCard(
                SlotSpec(
                    key = "overall",
                    role = "自带日夜",
                    title = title,
                    subtitle = if (masterOn) "跟随原生日夜变化，不再叠加光照调色"
                    else "日夜已关闭 · 固定显示日间画面",
                    path = baseCanon,
                    configured = true,
                    clearable = false,
                    accent = masterOn,
                )
            )
            row.addView(card, LinearLayout.LayoutParams(-1, dp(92)))
            return
        }

        val nightPath = if (plan.mode == DayNight.Mode.SCHEDULE) {
            DayNight.configuredSlot(this, plan, DayNight.Slot.NIGHT)
        } else null
        val duskPath = if (plan.mode == DayNight.Mode.SCHEDULE) {
            DayNight.configuredSlot(this, plan, DayNight.Slot.DUSK)
        } else null
        val specs = ArrayList<SlotSpec>()
        specs.add(
            SlotSpec(
                key = DayNight.Slot.DAY.key,
                role = "日间壁纸",
                title = DayNight.titleFor(this, baseCanon),
                subtitle = when {
                    !wallpaperActive -> "已保存设置 · 当前未启用"
                    !masterOn -> "当前生效 · 日夜已关闭，固定显示该壁纸"
                    nightPath != null -> "日间时段生效 · 已启用日夜双壁纸过渡"
                    else -> "当前生效 · 夜间默认光照调色"
                },
                path = baseCanon,
                configured = true,
                clearable = false,
                accent = masterOn && nightPath == null,
            )
        )
        if (plan.mode == DayNight.Mode.SCHEDULE) {
            if (duskPath != null) {
                specs.add(
                    SlotSpec(
                        key = DayNight.Slot.DUSK.key,
                        role = "黄昏壁纸",
                        title = DayNight.titleFor(this, duskPath),
                        subtitle = if (masterOn) "黄昏时段自动切换" else "已配置 · 总开关关闭时不切换",
                        path = duskPath,
                        configured = true,
                        clearable = true,
                    )
                )
            } else {
                specs.add(
                    SlotSpec(
                        key = DayNight.Slot.DUSK.key,
                        role = "黄昏壁纸（可选）",
                        title = "未放置",
                        subtitle = if (masterOn) "拖入壁纸可在黄昏时段切换" else "总开关开启后可用",
                        path = null,
                        configured = false,
                        clearable = false,
                    )
                )
            }
        }
        if (nightPath != null) {
            specs.add(
                SlotSpec(
                    key = DayNight.Slot.NIGHT.key,
                    role = "夜间壁纸",
                    title = DayNight.titleFor(this, nightPath),
                    subtitle = if (masterOn) "与日间壁纸自动交叉过渡" else "已配置 · 总开关关闭时不切换",
                    path = nightPath,
                    configured = true,
                    clearable = true,
                )
            )
        } else {
            specs.add(
                SlotSpec(
                    key = DayNight.Slot.NIGHT.key,
                    role = "夜间壁纸",
                    title = "未放置",
                    subtitle = if (masterOn) "未放置时默认光照调色；拖入壁纸启用日夜过渡"
                    else "总开关开启后可设置夜间壁纸",
                    path = null,
                    configured = false,
                    clearable = false,
                )
            )
        }
        for ((idx, spec) in specs.withIndex()) {
            val card = buildSlotCard(spec)
            row.addView(card, LinearLayout.LayoutParams(0, dp(92), 1f).apply {
                if (idx < specs.size - 1) rightMargin = dp(12)
            })
        }
    }

    // ---------------- 幻灯片播放 ----------------

    private fun smallPill(text: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(if (selected) Color.WHITE else Color.parseColor("#9FB1C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = roundBg(
                if (selected) Color.parseColor("#1F8A70") else Color.TRANSPARENT,
                dp(7).toFloat()
            )
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { onClick() }
        }

    private fun formatInterval(sec: Int): String = when {
        sec >= 3600 && sec % 3600 == 0 -> "${sec / 3600}小时"
        sec >= 60 && sec % 60 == 0 -> "${sec / 60}分钟"
        sec > 60 -> "${sec / 60}分${sec % 60}秒"
        else -> "${sec}秒"
    }

    private fun slideshowNowLabel(): String {
        val cfg = WallpaperSlideshow.config(this)
        if (!cfg.enabled) return ""
        if (!support.canApplyScenes) return "已保留播放列表，当前设备仅支持栖湖背景"
        if (!wallpaperActive) return "播放列表已保存，打开「启用动态壁纸」后播放"
        val res = WallpaperSlideshow.resolve(this, System.currentTimeMillis())
            ?: return "播放列表为空或暂不可用 · 长按下方壁纸拖入对应列表"
        val follow = SceneClock.followSystem(this)
        val slotText = when {
            !follow -> "日间（日夜已关闭）"
            res.slot == DayNight.Slot.NIGHT -> "夜间"
            res.slot == DayNight.Slot.DUSK -> "黄昏"
            else -> "日间"
        }
        val laneText = if (res.choice.lane == WallpaperSlideshow.Lane.SHARED) " · 日夜通用" else ""
        val fallback = if (follow && res.fallbackToDay &&
            (res.slot == DayNight.Slot.NIGHT || res.slot == DayNight.Slot.DUSK) &&
            res.choice.lane != WallpaperSlideshow.Lane.SHARED
        ) " · 沿用日间列表" else ""
        return "正在播放：${res.choice.title}$laneText ｜ $slotText$fallback · 第 ${res.choice.index + 1}/${res.choice.total} 张"
    }

    private fun refreshSlideshowNowText() {
        val tv = slideshowNowText ?: return
        tv.text = slideshowNowLabel()
    }

    /** 幻灯片自动切到下一张时，同步刷新列表里的「播放中」角标与卡片「使用中」标记 */
    private fun refreshSlideshowVisualIfNeeded() {
        if (wallpaperDragging) return
        val cfg = runCatching { WallpaperSlideshow.config(this) }.getOrNull() ?: return
        if (!cfg.enabled) return
        val cur = runCatching {
            WallpaperSlideshow.resolve(this, System.currentTimeMillis())?.choice?.path
        }.getOrNull()?.let { DayNight.canonical(this, it) }
        if (cur != slideshowRenderedPath) {
            renderActiveZone()
            renderList()
        }
    }

    private fun setSlideshowEnabled(enabled: Boolean) {
        val cfg = WallpaperSlideshow.config(this)
        if (cfg.enabled == enabled) return
        WallpaperSlideshow.setEnabled(this, enabled)
        if (enabled) {
            val res = WallpaperSlideshow.resolve(this, System.currentTimeMillis())
            if (res == null) {
                toast("已开启幻灯片列表，长按下方壁纸拖入对应列表")
            } else {
                toast("已保存幻灯片设置，${res.order.label} · 每${formatInterval(res.intervalSec)}切换")
            }
        } else {
            toast("已切回单张/日夜生效区")
        }
        slideshowChanged()
    }

    private fun setSlideshowOrder(order: WallpaperSlideshow.Order) {
        val cfg = WallpaperSlideshow.config(this)
        if (cfg.order == order) return
        WallpaperSlideshow.setOrder(this, order)
        toast("播放顺序：${order.label}")
        slideshowChanged()
    }

    private fun showIntervalDialog() {
        val cfg = WallpaperSlideshow.config(this)
        val choices = WallpaperSlideshow.INTERVAL_CHOICES
        val labels = choices.map { formatInterval(it) }.toTypedArray()
        val current = choices.indexOf(cfg.intervalSec)
        AlertDialog.Builder(this)
            .setTitle("幻灯片切换间隔（当前 ${formatInterval(cfg.intervalSec)}）")
            .setSingleChoiceItems(labels, current) { dialog, which ->
                val sec = choices[which]
                WallpaperSlideshow.setInterval(this, sec)
                toast("切换间隔：${formatInterval(sec)}")
                slideshowChanged()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun slideshowChanged() {
        refreshSwitches()
        refreshStatus()
        renderActiveZone()
        renderList()
    }

    private fun stepSlideshow(previous: Boolean) {
        when (WallpaperSlideshow.step(this, previous)) {
            WallpaperSlideshow.StepResult.CHANGED -> slideshowChanged()
            WallpaperSlideshow.StepResult.SINGLE -> toast("当前时段只有一张可用壁纸")
            WallpaperSlideshow.StepResult.EMPTY -> toast("请先向播放列表添加可用壁纸")
            WallpaperSlideshow.StepResult.DISABLED -> toast("请先开启幻灯片播放")
        }
    }

    private fun renderSlideshowBody(cfg: WallpaperSlideshow.Config) {
        val res = runCatching { WallpaperSlideshow.resolve(this, System.currentTimeMillis()) }.getOrNull()
        val activePath = res?.choice?.path?.let { DayNight.canonical(this, it) }
        val activeLane = res?.choice?.lane
        slideshowRenderedPath = activePath

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        activeZone.addView(toolbar, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(9)
        })
        val nowTv = TextView(this).apply {
            text = slideshowNowLabel()
            setTextColor(Color.parseColor("#CFE3F5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        slideshowNowText = nowTv
        val screen = resources.configuration
        val narrow = screen.screenWidthDp < 850 * screen.fontScale
        if (narrow) {
            activeZone.addView(nowTv, activeZone.childCount - 1,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        } else {
            toolbar.addView(nowTv, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val controls = if (screen.screenWidthDp < 520 * screen.fontScale) {
            LinearLayout(this).also {
                activeZone.addView(it, activeZone.childCount - 1,
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
        } else toolbar
        for (previous in listOf(true, false)) {
            val button = smallPill(if (previous) "上一张" else "下一张", false) {
                stepSlideshow(previous)
            }.apply {
                setTextColor(Color.parseColor("#E4F4FF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                background = roundBg(Color.parseColor("#193449"), dp(9).toFloat(), Color.parseColor("#365D7B"))
                minWidth = dp(72)
            }
            controls.addView(button, LinearLayout.LayoutParams(-2, dp(40)).apply {
                if (!previous || !narrow) leftMargin = dp(8)
            })
        }
        if (narrow) toolbar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val orderBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBg(Color.parseColor("#0B121B"), dp(8).toFloat(), Color.parseColor("#233246"))
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        for (order in WallpaperSlideshow.Order.entries) {
            orderBox.addView(
                smallPill(order.label, cfg.order == order) { setSlideshowOrder(order) },
                LinearLayout.LayoutParams(-2, dp(26)).apply {
                    if (order != WallpaperSlideshow.Order.entries.first()) leftMargin = dp(2)
                }
            )
        }
        toolbar.addView(orderBox, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })

        toolbar.addView(TextView(this).apply {
            text = "间隔 ${formatInterval(cfg.intervalSec)} ▾"
            setTextColor(Color.parseColor("#CFE3F5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            background = roundBg(Color.parseColor("#162433"), dp(8).toFloat(), Color.parseColor("#233246"))
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { showIntervalDialog() }
        }, LinearLayout.LayoutParams(-2, dp(30)).apply { leftMargin = dp(8) })

        for (lane in listOf(
            WallpaperSlideshow.Lane.SHARED,
            WallpaperSlideshow.Lane.DAY,
            WallpaperSlideshow.Lane.DUSK,
            WallpaperSlideshow.Lane.NIGHT
        )) {
            activeZone.addView(
                buildSlideshowLane(lane, cfg.lanes(lane), activePath, activeLane),
                LinearLayout.LayoutParams(-1, dp(60)).apply { topMargin = dp(7) }
            )
        }
    }

    private fun buildSlideshowLane(
        lane: WallpaperSlideshow.Lane,
        raw: List<String>,
        activePath: String?,
        activeLane: WallpaperSlideshow.Lane?,
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBg(Color.parseColor("#0B121B"), dp(10).toFloat(), Color.parseColor("#1E3042"))
            setPadding(dp(9), dp(5), dp(6), dp(5))
        }
        val normalBoxBg = box.background
        attachDropTarget(box, "slide:${lane.key}", 10, lane)

        val valid = raw.map { DayNight.canonical(this, it) }
            .filter {
                it.isNotBlank() && DayNight.isAvailable(this, it) &&
                    ((lane == WallpaperSlideshow.Lane.SHARED) == DayNight.supportsNative(this, it))
            }
            .distinct()

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        textCol.addView(TextView(this).apply {
            text = lane.label
            setTextColor(Color.parseColor(if (valid.isEmpty()) "#D0DFEF" else "#79D2BC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        val subText = when {
            valid.isEmpty() -> lane.hint
            lane == WallpaperSlideshow.Lane.SHARED -> "${valid.size} 张 · 自带日夜"
            lane == WallpaperSlideshow.Lane.DAY -> "${valid.size} 张 · 日间轮播"
            lane == WallpaperSlideshow.Lane.DUSK -> "${valid.size} 张 · 黄昏轮播"
            else -> "${valid.size} 张 · 夜间轮播"
        }
        textCol.addView(TextView(this).apply {
            text = subText
            setTextColor(Color.parseColor("#8FA3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(1), 0, 0)
        })
        box.addView(textCol, LinearLayout.LayoutParams(dp(105), LinearLayout.LayoutParams.MATCH_PARENT).apply {
            rightMargin = dp(4)
        })

        val hs = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chips = ArrayList<View>(valid.size)
        val emptyHint = when (lane) {
            WallpaperSlideshow.Lane.SHARED -> "拖入自带日夜壁纸，全天通用"
            WallpaperSlideshow.Lane.DAY -> "拖入普通壁纸，日间轮播"
            WallpaperSlideshow.Lane.DUSK -> "拖入普通壁纸；留空则黄昏沿用日间列表"
            WallpaperSlideshow.Lane.NIGHT -> "拖入普通壁纸；留空则夜间沿用日间列表"
        }
        if (valid.isEmpty()) {
            strip.addView(TextView(this).apply {
                text = emptyHint
                setTextColor(Color.parseColor("#6F879D"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), 0, dp(4), 0)
            }, LinearLayout.LayoutParams(-2, LinearLayout.LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.CENTER_VERTICAL
            })
        } else {
            for ((idx, path) in valid.withIndex()) {
                val title = DayNight.titleFor(this, path)
                val isNow = wallpaperActive && support.canApplyScenes && activePath == path && activeLane == lane
                val chip = buildSlideshowChip(lane, path, title, idx, isNow)
                chip.setOnLongClickListener {
                    beginSlideshowChipDrag(chip, lane, path, title)
                }
                chips.add(chip)
                strip.addView(
                    chip,
                    LinearLayout.LayoutParams(dp(110), dp(48)).apply { rightMargin = dp(5) }
                )
            }
        }
        hs.addView(strip, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val stripWrap = FrameLayout(this)
        stripWrap.addView(hs, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        val markerWidth = dp(3)
        val marker = View(this).apply {
            background = roundBg(Color.parseColor("#79D2BC"), dp(2).toFloat())
            visibility = View.GONE
        }
        stripWrap.addView(marker, FrameLayout.LayoutParams(
            markerWidth, dp(38), Gravity.START or Gravity.CENTER_VERTICAL
        ))

        fun insertionIndex(contentX: Float): Int {
            for (i in chips.indices) {
                val c = chips[i]
                if (contentX < c.left + c.width / 2f) return i
            }
            return chips.size
        }
        fun boundaryX(index: Int): Float {
            if (chips.isEmpty()) return 0f
            return if (index < chips.size) chips[index].left.toFloat() - dp(2)
            else chips.last().right.toFloat() + dp(1)
        }
        fun updateMarker(localX: Float) {
            if (chips.isEmpty() || !hs.isAttachedToWindow) return
            val index = insertionIndex(localX + hs.scrollX)
            val rawX = boundaryX(index) - hs.scrollX
            val maxX = (hs.width - markerWidth).coerceAtLeast(0).toFloat()
            marker.translationX = rawX.coerceIn(0f, maxX)
            marker.visibility = View.VISIBLE
        }
        fun hideMarker() {
            marker.visibility = View.GONE
        }

        var lastDragX = -1f
        var edgeRunnable: Runnable? = null
        fun stopEdgeScroll() {
            edgeRunnable?.let { hs.removeCallbacks(it) }
            edgeRunnable = null
        }
        fun stepEdgeScroll() {
            edgeRunnable = null
            if (lastDragX < 0f || !hs.isAttachedToWindow) return
            val edge = dp(46).toFloat()
            var delta = 0
            when {
                lastDragX < edge && hs.canScrollHorizontally(-1) -> delta = -dp(14)
                lastDragX > hs.width - edge && hs.canScrollHorizontally(1) -> delta = dp(14)
            }
            if (delta != 0) {
                hs.scrollBy(delta, 0)
                updateMarker(lastDragX)
                val r = object : Runnable {
                    override fun run() { stepEdgeScroll() }
                }
                edgeRunnable = r
                hs.postDelayed(r, 55)
            }
        }
        fun startEdgeScroll() {
            if (edgeRunnable != null) return
            val r = object : Runnable {
                override fun run() { stepEdgeScroll() }
            }
            edgeRunnable = r
            hs.postDelayed(r, 55)
        }

        fun highlightLane() {
            box.background = roundBg(
                Color.parseColor("#173B34"),
                dp(10).toFloat(),
                Color.parseColor("#47C7A8")
            )
        }
        fun restoreLane() {
            box.background = normalBoxBg
        }

        hs.setOnDragListener { _, event ->
            val payload = event.localState as? SlideshowDragPayload
            val accepted = payload != null && slideshowLaneAccepts(payload, lane)
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> accepted
                DragEvent.ACTION_DRAG_ENTERED -> {
                    if (!accepted) false
                    else {
                        lastDragX = event.x
                        highlightLane()
                        updateMarker(event.x)
                        true
                    }
                }
                DragEvent.ACTION_DRAG_LOCATION -> {
                    if (!accepted) false
                    else {
                        lastDragX = event.x
                        updateMarker(event.x)
                        startEdgeScroll()
                        true
                    }
                }
                DragEvent.ACTION_DRAG_EXITED -> {
                    if (!accepted) false
                    else {
                        lastDragX = -1f
                        stopEdgeScroll()
                        restoreLane()
                        hideMarker()
                        true
                    }
                }
                DragEvent.ACTION_DROP -> {
                    stopEdgeScroll()
                    lastDragX = -1f
                    restoreLane()
                    hideMarker()
                    chips.forEach { it.alpha = 1f }
                    if (!accepted) {
                        false
                    } else {
                        val index = insertionIndex(event.x + hs.scrollX)
                        handleSlideshowChipDrop(payload!!, lane, index)
                        true
                    }
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    stopEdgeScroll()
                    lastDragX = -1f
                    restoreLane()
                    hideMarker()
                    chips.forEach { it.alpha = 1f }
                    accepted
                }
                else -> false
            }
        }

        box.addView(stripWrap, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        return box
    }

    private fun beginSlideshowChipDrag(
        source: View,
        lane: WallpaperSlideshow.Lane,
        path: String,
        title: String,
    ): Boolean {
        val clip = ClipData("调整播放顺序", arrayOf(DRAG_MIME), ClipData.Item(title))
        val ok = runCatching {
            source.startDragAndDrop(
                clip,
                View.DragShadowBuilder(source),
                SlideshowDragPayload(lane, path, title),
                0
            )
        }.getOrDefault(false)
        if (ok) {
            source.alpha = 0.35f
            toast("拖动可调整顺序，拖到日间/黄昏/夜间列表可移动分组")
        } else {
            toast("无法开始拖动，请重试")
        }
        return ok
    }

    private fun slideshowLaneAccepts(
        payload: SlideshowDragPayload,
        target: WallpaperSlideshow.Lane,
    ): Boolean = when (target) {
        WallpaperSlideshow.Lane.SHARED -> payload.lane == WallpaperSlideshow.Lane.SHARED
        WallpaperSlideshow.Lane.DAY,
        WallpaperSlideshow.Lane.DUSK,
        WallpaperSlideshow.Lane.NIGHT -> payload.lane == WallpaperSlideshow.Lane.DAY ||
            payload.lane == WallpaperSlideshow.Lane.DUSK ||
            payload.lane == WallpaperSlideshow.Lane.NIGHT
    }

    /** 处理列表内重排或跨列表转移；insertIndex 为 null 时放到目标列表末尾。 */
    private fun handleSlideshowChipDrop(
        payload: SlideshowDragPayload,
        target: WallpaperSlideshow.Lane,
        insertIndex: Int?,
    ): Boolean {
        if (!slideshowLaneAccepts(payload, target)) return false
        val index = insertIndex ?: Int.MAX_VALUE
        if (payload.lane == target) {
            val moved = WallpaperSlideshow.moveTo(this, target, payload.path, index)
            if (moved) {
                toast("已调整「${target.label}」顺序")
                mainScroll.post { slideshowChanged() }
            }
        } else {
            val moved = WallpaperSlideshow.moveBetween(this, payload.lane, target, payload.path, index)
            if (moved) {
                toast("已移动到「${target.label}」")
                mainScroll.post { slideshowChanged() }
            } else {
                toast("无法移动到「${target.label}」：目标列表已满或壁纸类型不匹配")
            }
        }
        return true
    }

    private fun buildSlideshowChip(
        lane: WallpaperSlideshow.Lane,
        path: String,
        title: String,
        index: Int,
        isNow: Boolean,
    ): View {
        val chip = FrameLayout(this).apply {
            background = roundBg(
                Color.parseColor("#0D1722"),
                dp(9).toFloat(),
                Color.parseColor(if (isNow) "#2E8F7A" else "#223247")
            )
            clipToOutline = true
            setOnClickListener { openDetail(path, title) }
        }
        chip.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(activeThumb(path) ?: fallbackThumb(title))
        }, FrameLayout.LayoutParams(-1, -1))
        chip.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#B8070B10"))
            setPadding(dp(4), 0, dp(4), 0)
        }, FrameLayout.LayoutParams(-1, dp(17), Gravity.BOTTOM))
        chip.addView(TextView(this).apply {
            text = if (isNow) "播放中" else "#${index + 1}"
            setTextColor(if (isNow) Color.WHITE else Color.parseColor("#D7E7F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            background = roundBg(
                Color.parseColor(if (isNow) "#CC1F8A70" else "#B3070B10"),
                dp(5).toFloat()
            )
            setPadding(dp(5), dp(1), dp(5), dp(1))
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(4)
            leftMargin = dp(4)
        })
        chip.addView(TextView(this).apply {
            text = "×"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = roundBg(Color.parseColor("#B3070B10"), dp(9).toFloat())
            setOnClickListener { removeFromSlideshow(lane, path) }
        }, FrameLayout.LayoutParams(dp(19), dp(19), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(3)
            rightMargin = dp(3)
        })
        if (entryHasMusic(path)) {
            chip.addView(musicPill(compact = true), FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(4)
                bottomMargin = dp(21)
            })
        }
        return chip
    }

    private fun removeFromSlideshow(lane: WallpaperSlideshow.Lane, path: String) {
        WallpaperSlideshow.remove(this, lane, path)
        toast("已从「${lane.label}」移除")
        slideshowChanged()
    }

    private fun buildSlotCard(spec: SlotSpec): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundBg(
                Color.parseColor(if (spec.configured) "#111923" else "#0C131D"),
                dp(12).toFloat(),
                Color.parseColor(
                    when {
                        spec.accent -> "#2E8F7A"
                        spec.configured -> "#243649"
                        else -> "#233246"
                    }
                )
            )
        }
        val thumb = FrameLayout(this).apply {
            background = roundBg(Color.parseColor("#0B121B"), dp(8).toFloat())
            clipToOutline = true
        }
        val thumbBmp = if (spec.configured && spec.path != null) activeThumb(spec.path) else null
        if (thumbBmp != null) {
            thumb.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(thumbBmp)
            }, FrameLayout.LayoutParams(-1, -1))
        } else if (spec.configured) {
            thumb.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(fallbackThumb(spec.title))
            }, FrameLayout.LayoutParams(-1, -1))
        } else {
            thumb.addView(TextView(this).apply {
                text = "＋"
                setTextColor(Color.parseColor("#55708A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(-1, -1))
        }
        if (spec.configured && spec.path != null && entryHasMusic(spec.path)) {
            thumb.addView(musicPill(compact = true), FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(4)
                bottomMargin = dp(4)
            })
        }
        card.addView(thumb, LinearLayout.LayoutParams(dp(112), dp(68)).apply { rightMargin = dp(10) })

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = spec.role
            setTextColor(Color.parseColor(if (spec.configured) "#79D2BC" else "#7F93A8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (spec.clearable) {
            topRow.addView(TextView(this).apply {
                text = "清除"
                setTextColor(Color.parseColor("#E08A8A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(dp(8), dp(2), dp(2), dp(2))
                setOnClickListener { clearSlot(spec.key) }
            })
        }
        col.addView(topRow, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(TextView(this).apply {
            text = spec.title
            setTextColor(Color.parseColor(if (spec.configured) "#FFFFFF" else "#A8BACD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(1), 0, dp(1))
        }, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(TextView(this).apply {
            text = spec.subtitle
            setTextColor(Color.parseColor("#8FA3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        if (spec.configured && spec.path != null) {
            card.setOnClickListener { openDetail(spec.path, spec.title) }
        }
        attachDropTarget(card, spec.key, 12)
        return card
    }

    private fun activeThumb(path: String): Bitmap? {
        entries.firstOrNull { it.path == path }?.preview?.let { return it }
        if (MtFujiScene.isMtFuji(path)) {
            entries.firstOrNull { MtFujiScene.isMtFuji(it.path) }?.preview?.let { return it }
        }
        if (path.startsWith("/")) {
            val f = File(path)
            if (SceneStore.isCloudFile(f)) {
                val id = f.name.removePrefix("cloud_").substringBeforeLast('.')
                cloudPreviews[id]?.let { return it }
            }
        }
        return null
    }

    private fun attachDropTarget(
        v: View,
        slotKey: String?,
        radiusDp: Int,
        slideLane: WallpaperSlideshow.Lane? = null,
    ) {
        val normalBg = v.background
        v.setOnDragListener { view, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    if (event.clipDescription?.hasMimeType(DRAG_MIME) != true) {
                        false
                    } else {
                        val slide = event.localState as? SlideshowDragPayload
                        if (slide == null) true
                        else slideLane != null && slideshowLaneAccepts(slide, slideLane)
                    }
                }
                DragEvent.ACTION_DRAG_ENTERED -> {
                    view.background = roundBg(
                        Color.parseColor("#173B34"),
                        dp(radiusDp).toFloat(),
                        Color.parseColor("#47C7A8")
                    )
                    true
                }
                DragEvent.ACTION_DRAG_LOCATION -> true
                DragEvent.ACTION_DRAG_EXITED -> {
                    view.background = normalBg
                    true
                }
                DragEvent.ACTION_DROP -> {
                    view.background = normalBg
                    wallpaperDragging = false
                    val slidePayload = event.localState as? SlideshowDragPayload
                    if (slidePayload != null) {
                        if (slideLane == null || !slideshowLaneAccepts(slidePayload, slideLane)) {
                            false
                        } else {
                            handleSlideshowChipDrop(slidePayload, slideLane, null)
                            true
                        }
                    } else {
                        val payload = event.localState as? DragPayload
                        if (payload == null) {
                            false
                        } else {
                            val targetSlot = slotKey ?: defaultDropSlot()
                            handleWallpaperDrop(payload.path, payload.title, targetSlot)
                            true
                        }
                    }
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    view.background = normalBg
                    wallpaperDragging = false
                    true
                }
                else -> false
            }
        }
    }

    private fun defaultDropSlot(): String {
        if (runCatching { WallpaperSlideshow.config(this).enabled }.getOrDefault(false)) {
            return "slide:${WallpaperSlideshow.Lane.DAY.key}"
        }
        val base = runCatching { SceneStore.currentKey(this) }.getOrNull()
        val plan = base?.let { runCatching { DayNight.planFor(this, it) }.getOrNull() }
        return if (plan?.mode == DayNight.Mode.NATIVE) "overall" else DayNight.Slot.DAY.key
    }

    private fun beginWallpaperDrag(source: View, path: String, title: String): Boolean {
        val clip = ClipData("山野壁纸", arrayOf(DRAG_MIME), ClipData.Item(title))
        val ok = runCatching {
            source.startDragAndDrop(clip, WallpaperDragShadow(title), DragPayload(path, title), 0)
        }.getOrDefault(false)
        wallpaperDragging = ok
        if (ok) {
            mainScroll.post { mainScroll.smoothScrollTo(0, 0) }
            val slideshowOn = runCatching { WallpaperSlideshow.config(this).enabled }.getOrDefault(false)
            toast(if (slideshowOn) "拖到对应播放列表松手即可加入" else "拖到「生效区」松手即可生效")
        } else {
            toast("无法开始拖动，请重试")
        }
        return ok
    }

    private fun selectBaseWallpaper(path: String, title: String) {
        when {
            LakeScene.isLandscape(path) -> SceneStore.selectSpecial(this, path, title)
            path.startsWith("/") -> SceneStore.selectFile(this, File(path), title)
            else -> SceneStore.selectAsset(this, SceneStore.normalizedAssetRel(path), title)
        }
    }

    private fun enableAfterUse() {
        if (!support.canApplyScenes) return
        if (support.desktopPlayback) {
            if (!wallpaperActive) requestDesktop(true)
            return
        }
        if (LakeSupport.active(this)) {
            SceneStore.setEnabled(this, true)
            DesktopBridge.enableLive(this)
        } else {
            requestLive()
        }
    }

    private fun handleWallpaperDrop(path: String, title: String, slotKey: String) {
        val canonical = DayNight.canonical(this, path)
        if (canonical.isBlank() || !DayNight.isAvailable(this, canonical)) {
            toast("壁纸不可用，请重新下载后再试")
            return
        }
        if (slotKey.startsWith("slide:")) {
            handleSlideshowDrop(canonical, title, slotKey.removePrefix("slide:"))
            return
        }
        if (!support.canApplyScenes) {
            if (canonical == LakeScene.PATH) LakeCompatibilityActivity.open(this)
            else toast("${support.reason}，当前壁纸未改变")
            return
        }
        if (DayNight.supportsNative(this, canonical)) {
            DayNight.removePlan(this, canonical)
            selectBaseWallpaper(canonical, title)
            enableAfterUse()
            toast("已选择「$title」（自带日夜）")
            afterWallpaperChange()
            return
        }
        val baseKey = runCatching { SceneStore.currentKey(this) }.getOrNull()
        val baseCanon = baseKey?.let { DayNight.canonical(this, it) } ?: ""
        val basePlan = if (baseCanon.isNotBlank()) DayNight.planFor(this, baseCanon) else null

        when (slotKey) {
            DayNight.Slot.NIGHT.key -> {
                if (baseCanon.isBlank()) {
                    toast("请先把一张壁纸拖入日间区域")
                    return
                }
                if (DayNight.supportsNative(this, baseCanon)) {
                    handleWallpaperDrop(path, title, DayNight.Slot.DAY.key)
                    return
                }
                if (canonical == baseCanon) {
                    toast("日间和夜间不能使用同一张壁纸")
                    return
                }
                val slots = LinkedHashMap<String, String>()
                if (basePlan?.mode == DayNight.Mode.SCHEDULE) {
                    for ((k, v) in basePlan.slots) {
                        if (k == DayNight.Slot.NIGHT.key) continue
                        val c = DayNight.canonical(this, v)
                        if (c.isNotEmpty() && c != canonical && DayNight.isAvailable(this, c)) slots[k] = c
                    }
                }
                slots[DayNight.Slot.DAY.key] = baseCanon
                slots[DayNight.Slot.NIGHT.key] = canonical
                DayNight.setPlan(this, baseCanon, DayNight.Plan(DayNight.Mode.SCHEDULE, slots))
                enableAfterUse()
                toast("已设置日夜过渡：日间「${DayNight.titleFor(this, baseCanon)}」→ 夜间「$title」")
            }
            DayNight.Slot.DUSK.key -> {
                if (baseCanon.isBlank()) return
                val plan = basePlan ?: return
                if (plan.mode != DayNight.Mode.SCHEDULE) {
                    toast("请先将日间和夜间壁纸都放入生效区，再添加黄昏壁纸")
                    return
                }
                val nightRaw = plan.slotRaw(DayNight.Slot.NIGHT)
                val nightCanon = if (nightRaw.isNotBlank()) DayNight.canonical(this, nightRaw) else ""
                if (canonical == baseCanon || (nightCanon.isNotBlank() && canonical == nightCanon)) {
                    toast("黄昏壁纸不能与日间或夜间使用同一张壁纸")
                    return
                }
                val slots = LinkedHashMap<String, String>()
                slots[DayNight.Slot.DAY.key] = baseCanon
                if (nightCanon.isNotBlank()) slots[DayNight.Slot.NIGHT.key] = nightCanon
                slots[DayNight.Slot.DUSK.key] = canonical
                DayNight.setPlan(this, baseCanon, DayNight.Plan(DayNight.Mode.SCHEDULE, slots))
                enableAfterUse()
                toast("已设置黄昏壁纸：「$title」")
            }
            else -> {
                // 日间 / 整体区域：替换日间壁纸；优先沿用新壁纸自己保存的日夜方案，
                // 没有的话再继承当前生效区的夜间/黄昏壁纸
                val keepSlots = LinkedHashMap<String, String>()
                val ownPlan = DayNight.planFor(this, canonical)
                val sourcePlan = when {
                    ownPlan.mode == DayNight.Mode.SCHEDULE -> ownPlan
                    basePlan?.mode == DayNight.Mode.SCHEDULE -> basePlan
                    else -> null
                }
                if (sourcePlan != null) {
                    for (slot in listOf(DayNight.Slot.NIGHT, DayNight.Slot.DUSK)) {
                        val raw = sourcePlan.slotRaw(slot)
                        if (raw.isBlank()) continue
                        val c = DayNight.canonical(this, raw)
                        if (c.isNotEmpty() && c != canonical && DayNight.isAvailable(this, c)) {
                            keepSlots[slot.key] = c
                        }
                    }
                }
                if (keepSlots.isNotEmpty() &&
                    keepSlots[DayNight.Slot.DUSK.key] != null &&
                    keepSlots[DayNight.Slot.NIGHT.key] != null &&
                    keepSlots[DayNight.Slot.DUSK.key] == keepSlots[DayNight.Slot.NIGHT.key]
                ) {
                    keepSlots.remove(DayNight.Slot.DUSK.key)
                }
                selectBaseWallpaper(canonical, title)
                if (keepSlots.isNotEmpty()) {
                    keepSlots[DayNight.Slot.DAY.key] = canonical
                    DayNight.setPlan(this, canonical, DayNight.Plan(DayNight.Mode.SCHEDULE, keepSlots))
                    val nightPath = keepSlots[DayNight.Slot.NIGHT.key]
                    if (nightPath != null) {
                        toast("已设为日间壁纸「$title」，保留夜间壁纸「${DayNight.titleFor(this, nightPath)}」")
                    } else {
                        toast("已设为日间壁纸「$title」")
                    }
                } else {
                    DayNight.setPlan(this, canonical, DayNight.Plan(DayNight.Mode.LIGHTING))
                    toast("已选择「$title」（夜间默认光照调色，可再拖入夜间壁纸）")
                }
                enableAfterUse()
            }
        }
        afterWallpaperChange()
    }

    private fun handleSlideshowDrop(canonical: String, title: String, laneKey: String?) {
        val requested = WallpaperSlideshow.Lane.fromKey(laneKey) ?: WallpaperSlideshow.Lane.DAY
        val native = DayNight.supportsNative(this, canonical)
        if (requested == WallpaperSlideshow.Lane.SHARED && !native) {
            toast("这张壁纸不支持原生日夜，请拖到「日间列表」「黄昏列表」或「夜间列表」")
            return
        }
        val target = if (native) WallpaperSlideshow.Lane.SHARED else requested
        when (WallpaperSlideshow.add(this, target, canonical)) {
            WallpaperSlideshow.AddResult.ADDED -> {
                if (support.canApplyScenes && !SceneStore.hasExplicitSelection(this)) selectBaseWallpaper(canonical, title)
                // 整理列表不代表用户同意在桌面上开始播放。
                if (!support.desktopPlayback) enableAfterUse()
                val autoShift = native && requested != WallpaperSlideshow.Lane.SHARED
                toast(
                    if (autoShift) "自带日夜壁纸已自动加入「日夜通用」：「$title」"
                    else "已加入「${target.label}」：「$title」"
                )
                slideshowChanged()
            }
            WallpaperSlideshow.AddResult.DUPLICATE ->
                toast("「$title」已在「${target.label}」中")
            WallpaperSlideshow.AddResult.FULL ->
                toast("「${target.label}」已满（最多 24 张），请先移除一些壁纸")
            WallpaperSlideshow.AddResult.WRONG_LANE ->
                toast("不能加入「${target.label}」，请换一个播放列表")
            WallpaperSlideshow.AddResult.UNAVAILABLE ->
                toast("壁纸不可用，请重新下载后再试")
        }
    }

    private fun clearSlot(slotKey: String) {
        val baseKey = runCatching { SceneStore.currentKey(this) }.getOrNull() ?: return
        val baseCanon = DayNight.canonical(this, baseKey)
        val plan = DayNight.planFor(this, baseCanon)
        if (plan.mode != DayNight.Mode.SCHEDULE) return
        when (slotKey) {
            DayNight.Slot.NIGHT.key -> {
                DayNight.setPlan(this, baseCanon, DayNight.Plan(DayNight.Mode.LIGHTING))
                toast("已清除夜间壁纸，夜间改为光照调色")
            }
            DayNight.Slot.DUSK.key -> {
                val slots = LinkedHashMap<String, String>()
                val nightRaw = plan.slotRaw(DayNight.Slot.NIGHT)
                if (nightRaw.isNotBlank()) {
                    val nightCanon = DayNight.canonical(this, nightRaw)
                    if (DayNight.isAvailable(this, nightCanon)) {
                        slots[DayNight.Slot.DAY.key] = baseCanon
                        slots[DayNight.Slot.NIGHT.key] = nightCanon
                    }
                }
                if (slots.isEmpty()) {
                    DayNight.setPlan(this, baseCanon, DayNight.Plan(DayNight.Mode.LIGHTING))
                } else {
                    DayNight.setPlan(this, baseCanon, DayNight.Plan(DayNight.Mode.SCHEDULE, slots))
                }
                toast("已清除黄昏壁纸")
            }
            else -> return
        }
        refreshStatus()
        renderActiveZone()
        loadEntries()
        renderCloudList()
    }

    private fun afterWallpaperChange() {
        refreshSwitches()
        refreshStatus()
        renderActiveZone()
        loadEntries()
        renderCloudList()
    }

    private inner class WallpaperDragShadow(private val label: String) : View.DragShadowBuilder() {
        private val w = dp(200)
        private val h = dp(52)
        private val radius = dp(14).toFloat()
        private val textSize = dp(14).toFloat()

        override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
            outShadowSize.set(w, h)
            outShadowTouchPoint.set(w / 2, h / 2)
        }

        override fun onDrawShadow(canvas: Canvas) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = Color.parseColor("#E61F8A70")
            canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), radius, radius, p)
            p.color = Color.WHITE
            p.textSize = textSize
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            p.textAlign = Paint.Align.CENTER
            val fm = p.fontMetrics
            val text = if (label.length > 10) label.substring(0, 10) + "…" else label
            canvas.drawText(text, w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, p)
        }
    }

    private fun refreshStatus() {
        if (support.desktopPlayback) {
            val status = when {
                desktopPending -> "正在确认山野桌面直放状态…"
                desktopUnavailable -> "无法确认桌面直放状态，请检查山野桌面是否已更新至 0.7.62 或以上"
                !wallpaperActive -> "系统没有动态壁纸选择器，打开「启用动态壁纸」即可由山野桌面直接播放" +
                    if (support.canApplyScenes) "。仅在山野桌面显示。" else "栖湖兼容模式。"
                else -> null
            }
            if (status != null) {
                statusView.text = status
                return
            }
        }
        if (!support.canApplyScenes) {
            val mode = when {
                stillActive -> "正在使用栖湖静态日夜"
                support.desktopMode == LakeMode.STATIC -> "可选栖湖静态背景"
                wallpaperActive && support.desktopPlayback -> "山野桌面直放 · 栖湖兼容模式"
                wallpaperActive -> "正在使用栖湖兼容模式"
                else -> "可选栖湖兼容模式"
            }
            val reason = if (support.access == LiveAccess.MISSING)
                "未找到系统动态壁纸选择器，请更新山野桌面至 0.7.62 或以上以使用桌面直放" else support.reason
            statusView.text = "$reason · $mode。仍可导入和管理壁纸，幻灯片配置会保留。"
            return
        }
        if (!wallpaperActive) {
            statusView.text = when {
                !serviceActive && SceneStore.selectedRel(this).isNullOrBlank() && !WallpaperSlideshow.config(this).enabled ->
                    "默认壁纸「${LakeScene.TITLE}」已内置，打开「启用壁纸」并在系统中确认即可使用"
                !serviceActive -> "打开「启用壁纸」并在系统中确认，即可使用山野壁纸"
                else -> "山野壁纸已关闭，当前使用桌面自己的壁纸"
            }
            return
        }
        val now = System.currentTimeMillis()
        val playing = if (support.desktopPlayback) "山野桌面直放" else "当前壁纸"
        val baseKey = SceneStore.currentKey(this)
        val cur = SceneStore.currentTitle(this, baseKey)
        val plan = DayNight.planFor(this, baseKey)
        val follow = SceneClock.followSystem(this)
        val cal = java.util.Calendar.getInstance()
        val hhmm = "%02d:%02d".format(
            cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE)
        )
        val slideCfg = runCatching { WallpaperSlideshow.config(this) }
            .getOrDefault(WallpaperSlideshow.Config())
        if (slideCfg.enabled) {
            val slide = runCatching { WallpaperSlideshow.resolve(this, now) }.getOrNull()
            if (slide == null) {
                statusView.text = "$playing：幻灯片播放（播放列表为空或暂不可用，回退到生效区） ｜ $hhmm"
                return
            }
            val slotLabel = when {
                !follow -> "日间列表（日夜已关闭）"
                slide.slot == DayNight.Slot.NIGHT -> "夜间列表"
                slide.slot == DayNight.Slot.DUSK -> "黄昏列表"
                else -> "日间列表"
            }
            val laneLabel = if (slide.choice.lane == WallpaperSlideshow.Lane.SHARED) "日夜通用" else slotLabel
            val fallback = if (follow && slide.fallbackToDay &&
                (slide.slot == DayNight.Slot.NIGHT || slide.slot == DayNight.Slot.DUSK) &&
                slide.choice.lane != WallpaperSlideshow.Lane.SHARED
            ) {
                if (slide.slot == DayNight.Slot.DUSK) "（黄昏列表为空，沿用日间）"
                else "（夜间列表为空，沿用日间）"
            } else ""
            statusView.text = "$playing：幻灯片播放 · ${slide.choice.title} ｜ $laneLabel$fallback · " +
                "${slide.order.label} · 第 ${slide.choice.index + 1}/${slide.choice.total} 张 ｜ $hhmm"
            return
        }
        if (!follow) {
            statusView.text = "$playing：$cur ｜ 日夜已关闭（固定显示日间原画面，不调色也不切换） ｜ $hhmm"
            return
        }
        val st = runCatching { SceneClock.state(this, now) }.getOrNull()
        val src = when (SceneClock.themeMode(this)) {
            SceneClock.THEME_LIGHT -> "跟随系统（日间）"
            SceneClock.THEME_DARK -> "跟随系统（夜间）"
            else -> "跟随系统（${SceneClock.phaseLabel(st?.solarElevation ?: 30f)}）"
        }
        if (plan.mode == DayNight.Mode.SCHEDULE) {
            val slot = DayNight.resolveSlot(this, plan, now)
            val activePath = DayNight.activePathFor(this, baseKey, plan, now)
            val activeTitle = DayNight.titleFor(this, activePath)
            statusView.text = "$playing：$cur ｜ 日夜切换（${slot.shortLabel}：$activeTitle） ｜ $src ｜ $hhmm"
            return
        }
        val modeLabel = if (plan.mode == DayNight.Mode.NATIVE) "自带日夜过渡" else "光照调色"
        statusView.text = "$playing：$cur ｜ $modeLabel ｜ $src ｜ 太阳高度 ${
            "%.1f".format(st?.solarElevation ?: 0f)
        }°（${SceneClock.phaseLabel(st?.solarElevation ?: 0f)}） ｜ $hhmm"
    }

    private fun loadEntries() {
        val gen = ++loadGeneration
        loadedThemeMode = SceneClock.themeMode(this)
        loadedFollowSystem = SceneClock.followSystem(this)
        Thread {
            val app = applicationContext
            val loaded = ArrayList<Entry>()
            SceneStore.retireOldSamples(app)
            runCatching {
                val phase = LakeScene.current(app, System.currentTimeMillis()).dominant
                loaded.add(Entry(
                    LakeScene.TITLE, LakeScene.PATH, LakeScene.decode(app, phase, 4),
                    "内置 · " + DayNight.modeBadge(app, LakeScene.PATH),
                    category = SceneStore.categoryForPath(app, LakeScene.PATH)
                ))
            }.onFailure { android.util.Log.w("CarWallpaper", "Lake thumbnail", it) }
            if (MtFujiScene.isInstalled(app)) {
                runCatching {
                    loaded.add(
                        Entry(
                            MtFujiScene.TITLE,
                            MtFujiScene.PATH,
                            loadMtFujiPreview(),
                            DayNight.modeBadge(app, MtFujiScene.PATH),
                            category = SceneStore.categoryForPath(app, MtFujiScene.PATH)
                        )
                    )
                }
            }
            runCatching {
                StudioScenes.prepare(app)
                for (f in SceneStore.importedFiles(app) + StudioScenes.list(app)) {
                    val path = f.absolutePath
                    if (loaded.none { it.path == path }) {
                        val plan = DayNight.planFor(app, path)
                        // 列表与生效区里的每张卡片都必须展示这张壁纸自己的画面，
                        // 不能借用当前生效的其他时段壁纸，否则日间壁纸会被夜间壁纸“同化”。
                        val preview = loadPreview(
                            path,
                            applyGrade = plan.mode == DayNight.Mode.LIGHTING
                        )
                        val badge = DayNight.modeBadge(app, path).let {
                            when {
                                VideoWallpaper.isVideoPath(path) -> "视频 · $it"
                                else -> it
                            }
                        }
                        loaded.add(
                            Entry(
                                SceneStore.localTitle(app, f),
                                path,
                                preview,
                                badge,
                                WallpaperMusic.detectHasMusic(path),
                                SceneStore.categoryForPath(app, path)
                            )
                        )
                    }
                }
            }
            runOnUiThread {
                if (gen != loadGeneration) return@runOnUiThread
                entries = loaded
                entriesLoaded = true
                refreshStatus()
                renderActiveZone()
                renderList()
            }
        }.start()
    }

    private fun loadPreview(path: String, applyGrade: Boolean = true): Bitmap? {
        if (VideoWallpaper.isVideoPath(path)) {
            val thumb = VideoWallpaper.loadThumbnail(path) ?: return null
            val scaled = scalePreview(thumb)
            return if (applyGrade) gradeCurrent(scaled) else scaled
        }
        val bmp = if (SceneArchive.isPackage(path)) {
            runCatching { PhotoRenderer.decodePreview(SceneArchive.preview(File(path)) ?: return null,720) }.getOrNull()
        } else PhotoRenderer.decode(path, 720)
        if (bmp == null) return null
        val scaled = scalePreview(bmp)
        return if (applyGrade) gradeCurrent(scaled) else scaled
    }

    /** Mt. Fuji 内置场景缩略图：直接展示当前时段对应的原图（原图已自带昼夜色调） */
    private fun loadMtFujiPreview(): Bitmap? {
        val phase = MtFujiScene.phaseFor(applicationContext, System.currentTimeMillis())
        return MtFujiScene.decodeBitmap(applicationContext, phase.asset, 2)
    }

    /** 列表缩略图也套上当前时段的昼夜调色，和实际壁纸的观感保持一致 */
    private fun gradeCurrent(src: Bitmap): Bitmap {
        if (!SceneClock.followSystem(applicationContext)) return src
        val el = runCatching {
            SceneClock.state(applicationContext, System.currentTimeMillis()).solarElevation
        }.getOrDefault(45f)
        val g = MountainWallpaperService.gradeForElevation(el)
        if (g[0] > 0.999f && g[1] > 0.999f && g[2] > 0.999f && g[3] > 0.999f && g[4] > 0.999f) {
            return src
        }
        val cm = ColorMatrix()
        cm.setSaturation(g[4])
        cm.postConcat(
            ColorMatrix(
                floatArrayOf(
                    g[0] * g[1], 0f, 0f, 0f, 0f,
                    0f, g[0] * g[2], 0f, 0f, 0f,
                    0f, 0f, g[0] * g[3], 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.colorFilter = ColorMatrixColorFilter(cm)
        c.drawBitmap(src, 0f, 0f, p)
        if (out !== src) src.recycle()
        return out
    }

    private fun scalePreview(src: Bitmap): Bitmap {
        val maxW = 640
        if (src.width <= maxW) return src
        val h = (src.height.toFloat() * maxW / src.width).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, maxW, h, true)
        if (scaled !== src) src.recycle()
        return scaled
    }

    private fun renderList() {
        renderCategoryBar()
        listBox.removeAllViews()
        if (entries.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = if (entriesLoaded) "点「＋ 导入」选择 .mpkg、图片或视频" else "正在读取场景…"
                setTextColor(Color.parseColor("#8FA3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(4), dp(12), 0, dp(12))
            })
            return
        }
        val visible = entries.filter { matchesCategory(it.category) }
        if (visible.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = categoryEmptyHint()
                setTextColor(Color.parseColor("#8FA3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(4), dp(12), 0, dp(12))
            })
            return
        }
        val cols = 3
        val gap = dp(18)
        var i = 0
        while (i < visible.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                if (i < visible.size) {
                    val card = buildCard(visible[i])
                    row.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (c < cols - 1) rightMargin = gap
                    })
                    i++
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(1), 1f).apply {
                        if (c < cols - 1) rightMargin = gap
                    })
                }
            }
            listBox.addView(row, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = gap
            })
        }
    }

    private fun entryHasMusic(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        entries.firstOrNull { it.path == path }?.let { return it.hasMusic }
        val canon = runCatching { DayNight.canonical(this, path) }.getOrNull() ?: return false
        return entries.firstOrNull { e ->
            runCatching { DayNight.canonical(this, e.path) == canon }.getOrDefault(false)
        }?.hasMusic == true
    }

    private fun musicPill(compact: Boolean): TextView = TextView(this).apply {
        text = if (compact) "♪" else "♪ 音乐"
        setTextColor(Color.parseColor("#9FF2DA"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 10f else 11f)
        gravity = Gravity.CENTER
        includeFontPadding = false
        background = roundBg(
            Color.parseColor("#CC0B211C"),
            dp(if (compact) 7 else 8).toFloat(),
            Color.parseColor("#6636B99E")
        )
        setPadding(dp(if (compact) 4 else 8), dp(if (compact) 1 else 4), dp(if (compact) 4 else 8), dp(if (compact) 1 else 4))
    }

    private fun buildCard(e: Entry): View {
        val selected = wallpaperActive && isSelected(e.path)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(
                Color.parseColor("#111923"),
                dp(12).toFloat(),
                if (selected) Color.parseColor("#2E8F7A") else Color.parseColor("#1C2938")
            )
            clipToOutline = true
            setOnClickListener { openDetail(e.path, e.title) }
        }

        val previewBox = FrameLayout(this)
        previewBox.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#0B121B"))
            setImageBitmap(e.preview ?: fallbackThumb(e.title))
        }, FrameLayout.LayoutParams(-1, dp(198)))
        if (!e.badge.isNullOrBlank()) {
            previewBox.addView(TextView(this).apply {
                text = e.badge
                setTextColor(Color.parseColor("#D7E7F7"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setBackground(roundBg(Color.parseColor("#99070B10"), dp(8).toFloat()))
                setPadding(dp(9), dp(4), dp(9), dp(4))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                topMargin = dp(10)
                leftMargin = dp(10)
            })
        }
        if (selected) {
            previewBox.addView(TextView(this).apply {
                text = "使用中"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setBackground(roundBg(Color.parseColor("#1F8A70"), dp(8).toFloat()))
                setPadding(dp(9), dp(4), dp(9), dp(4))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(10)
                rightMargin = dp(10)
            })
        }
        if (e.hasMusic) {
            previewBox.addView(musicPill(compact = false), FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = dp(10)
                bottomMargin = dp(10)
            })
        }
        previewBox.addView(categoryPill(e.category), FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(10)
            bottomMargin = dp(10)
        })
        card.addView(previewBox, LinearLayout.LayoutParams(-1, dp(198)))

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
        }
        titleRow.addView(TextView(this).apply {
            text = e.title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val localFile = e.path.takeIf { it.startsWith("/") }?.let { File(it) }
        val deletable = e.path == MtFujiScene.PATH ||
            (localFile != null && (SceneStore.isCloudFile(localFile) || SceneStore.isImportedFile(localFile)))
        if (deletable) {
            titleRow.addView(TextView(this).apply {
                text = "删除"
                setTextColor(Color.parseColor("#E08A8A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener { confirmDelete(e.path, e.title) }
            })
        }
        titleRow.addView(TextView(this).apply {
            text = "预览 ›"
            setTextColor(Color.parseColor("#8FA3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(4), dp(4), 0, dp(4))
        })
        card.addView(titleRow, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.setOnLongClickListener {
            beginWallpaperDrag(card, e.path, e.title)
            true
        }
        return card
    }

    private fun isSelected(path: String): Boolean {
        if (SceneStore.isEnabled(this) && WallpaperSlideshow.config(this).enabled) {
            val active = runCatching {
                DayNight.resolveActive(this, System.currentTimeMillis())?.path
            }.getOrNull()
            if (active != null) {
                return DayNight.canonical(this, active) == DayNight.canonical(this, path)
            }
        }
        return DayNight.canonical(this, path) == SceneStore.currentKey(this)
    }

    private fun openDetail(path: String, title: String) {
        try {
            if (support.useLakePreview(path == LakeScene.PATH)) {
                LakeCompatibilityActivity.open(this)
                return
            }
            startActivity(
                Intent(this, WallpaperDetailActivity::class.java)
                    .putExtra(WallpaperDetailActivity.EXTRA_PATH, path)
                    .putExtra(WallpaperDetailActivity.EXTRA_TITLE, title)
            )
        } catch (t: Throwable) {
            toast("打开预览失败：${t.message}")
        }
    }

    // ---------------- 云端壁纸库 ----------------

    private fun cloudInstalled(item: CloudWallpaper): Boolean =
        if (item.kind == "mtfuji") {
            MtFujiScene.isInstalled(this)
        } else {
            val f = SceneStore.cloudFile(this, item.id, item.fileExt)
            f.exists() && f.length() > 1024 && (item.size <= 0L || f.length() == item.size)
        }

    /** 本地已有旧版文件，但云端包大小已变化（例如补回音频后的新版本） */
    private fun cloudOutdated(item: CloudWallpaper): Boolean {
        if (item.kind == "mtfuji") return false
        val f = SceneStore.cloudFile(this, item.id, item.fileExt)
        return f.exists() && f.length() > 1024 && item.size > 0L && f.length() != item.size
    }

    private fun cloudLocalPath(item: CloudWallpaper): String =
        if (item.kind == "mtfuji") MtFujiScene.PATH
        else SceneStore.cloudFile(this, item.id, item.fileExt).absolutePath

    private fun loadCloudCatalog(force: Boolean) {
        if (cloudLoading) {
            if (force) toast("正在刷新云端壁纸清单…")
            return
        }
        val blocked = CloudRepo.accessBlockedMessage(applicationContext)
        if (blocked != null) {
            cloudLoading = false
            cloudItems = emptyList()
            cloudPreviews = emptyMap()
            cloudError = blocked
            cloudStatus.text = blocked
            renderCloudList()
            return
        }
        cloudLoading = true
        cloudError = null
        val gen = ++cloudLoadGeneration
        if (cloudItems.isEmpty()) {
            cloudStatus.text = "正在连接云端壁纸库…"
            renderCloudList()
        } else {
            cloudStatus.text = "正在刷新云端壁纸清单…"
        }
        Thread {
            val result = runCatching { CloudRepo.fetchCatalog(applicationContext) }
            val list = result.getOrNull()
            val failure = result.exceptionOrNull()
            if (failure != null) {
                android.util.Log.w("CarWallpaper", "云端壁纸清单获取失败", failure)
            }
            val previews = HashMap<String, Bitmap>()
            var metaChanged = false
            if (list != null) {
                val app = applicationContext
                for (item in list) {
                    runCatching { CloudRepo.loadPreview(app, item, force) }
                        .getOrNull()?.let { previews[item.id] = it }
                    if (SceneStore.cloudCategoryById(app, item.id) != item.category) {
                        SceneStore.saveCloudCategory(app, item.id, item.category)
                        metaChanged = true
                    }
                    if (item.kind != "mtfuji") {
                        val local = SceneStore.cloudFile(app, item.id, item.fileExt)
                        if (local.exists() && local.length() > 1024) {
                            SceneStore.saveCloudMeta(
                                app, item.id, item.title, item.dayNightNative, item.dayNightPhases,
                                item.category
                            )
                            metaChanged = true
                        }
                    }
                }
            }
            runOnUiThread {
                if (gen != cloudLoadGeneration) return@runOnUiThread
                cloudLoading = false
                if (list != null) {
                    cloudItems = list
                    cloudPreviews = previews
                    cloudError = null
                } else {
                    cloudError = when {
                        failure?.message?.contains("需要登录账号") == true -> failure.message.orEmpty()
                        failure?.message?.contains("未配置内容资源服务") == true ->
                            failure.message.orEmpty()
                        else ->
                            "连不上云端壁纸库（${failure?.message?.ifBlank { failure.javaClass.simpleName } ?: "网络错误"}），点「刷新」重试"
                    }
                }
                updateCloudStatus()
                renderCloudList()
                if (metaChanged) {
                    loadEntries()
                    renderActiveZone()
                }
            }
        }.start()
    }

    private fun updateCloudStatus() {
        val err = cloudError
        cloudStatus.text = when {
            err != null && cloudItems.isEmpty() -> err
            err != null -> "刷新失败，显示上次清单 · 共 ${cloudItems.size} 款"
            cloudLoading -> "正在刷新云端壁纸清单…"
            cloudItems.isEmpty() -> "云端还没有壁纸。可回本地导入图片、视频或 .mpkg"
            else -> {
                val downloaded = cloudItems.count { item -> cloudInstalled(item) }
                "云端共 ${cloudItems.size} 款 · 已下载 $downloaded 款 · 点「下载」保存到本机"
            }
        }
    }

    private fun renderCloudList() {
        renderCategoryBar()
        cloudBadgeViews.clear()
        downloadBars.clear()
        cloudListBox.removeAllViews()
        if (cloudItems.isEmpty()) {
            // 阻断/加载失败统一由顶部 cloudStatus 显示一次，列表区不再重复同一句提示
            if (!cloudLoading) {
                cloudListBox.addView(pillButton("＋ 导入本地图片、视频或 .mpkg", Color.parseColor("#213851"), Color.WHITE) {
                    switchTab(0)
                    pickLocalMedia()
                })
                if (cloudError != null) return
            }
            cloudListBox.addView(TextView(this).apply {
                text = if (cloudLoading) "正在读取云端壁纸…" else "云端还没有壁纸。可回本地导入图片、视频或 .mpkg"
                setTextColor(Color.parseColor("#8FA3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(4), dp(12), 0, dp(12))
            })
            return
        }
        val visible = cloudItems.filter { matchesCategory(it.category) }
        if (visible.isEmpty()) {
            cloudListBox.addView(TextView(this).apply {
                text = categoryEmptyHint(cloud = true)
                setTextColor(Color.parseColor("#8FA3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(4), dp(12), 0, dp(12))
            })
            return
        }
        val cols = 3
        val gap = dp(18)
        var i = 0
        while (i < visible.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                if (i < visible.size) {
                    val card = buildCloudCard(visible[i])
                    row.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (c < cols - 1) rightMargin = gap
                    })
                    i++
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(1), 1f).apply {
                        if (c < cols - 1) rightMargin = gap
                    })
                }
            }
            cloudListBox.addView(row, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = gap
            })
        }
    }

    private fun buildCloudCard(item: CloudWallpaper): View {
        val installed = cloudInstalled(item)
        val outdated = cloudOutdated(item)
        val localPath = cloudLocalPath(item)
        val isDownloading = downloading.contains(item.id)
        val remaining = if (!isDownloading && !installed) CloudRepo.partial(this, item.sha256).length() else 0L
        val paused = remaining in 1 until item.size
        val saved = if (paused) (remaining * 100 / item.size).toInt() else 0
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(
                Color.parseColor("#111923"),
                dp(12).toFloat(),
                if (installed) Color.parseColor("#2E8F7A") else Color.parseColor("#1C2938")
            )
            clipToOutline = true
            setOnClickListener {
                when {
                    installed -> openDetail(localPath, item.title)
                    outdated && !isDownloading -> toast("本地版本较旧，点「更新」获取带音乐的新版本")
                    !isDownloading -> toast("先点「下载」，下载完成后即可预览「${item.title}」")
                }
            }
        }

        val previewBox = FrameLayout(this)
        previewBox.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#0B121B"))
            setImageBitmap(cloudPreviews[item.id] ?: fallbackThumb(item.title))
        }, FrameLayout.LayoutParams(-1, dp(198)))
        if (item.dayNightNative || item.isVideo) {
            val labels = ArrayList<String>()
            if (item.isVideo) labels.add("视频")
            if (item.dayNightNative) labels.add("自带日夜")
            previewBox.addView(TextView(this).apply {
                text = labels.joinToString(" · ")
                setTextColor(Color.parseColor("#D7E7F7"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setBackground(roundBg(Color.parseColor("#99070B10"), dp(8).toFloat()))
                setPadding(dp(9), dp(4), dp(9), dp(4))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                topMargin = dp(10)
                leftMargin = dp(10)
            })
        }
        if (item.hasMusic) {
            previewBox.addView(musicPill(compact = false), FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = dp(10)
                bottomMargin = dp(10)
            })
        }
        previewBox.addView(categoryPill(item.category), FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(10)
            bottomMargin = dp(10)
        })

        val badgeText = when {
            isDownloading -> "${downloadProgress[item.id] ?: 0}%"
            paused -> "已暂停 · $saved%"
            installed -> "已下载"
            outdated -> "可更新"
            else -> formatSize(item.size)
        }
        val badge = TextView(this).apply {
            text = badgeText
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setBackground(roundBg(
                Color.parseColor(
                    when {
                        isDownloading || installed -> "#1F8A70"
                        outdated -> "#8A6A1F"
                        else -> "#99070B10"
                    }
                ),
                dp(8).toFloat()
            ))
            setPadding(dp(9), dp(4), dp(9), dp(4))
        }
        cloudBadgeViews[item.id] = badge
        previewBox.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(10)
            rightMargin = dp(10)
        })
        if (paused || isDownloading) {
            val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = downloadProgress[item.id] ?: saved
            }
            downloadBars[item.id] = bar
            previewBox.addView(bar, FrameLayout.LayoutParams(-1, dp(8), Gravity.BOTTOM))
        }
        card.addView(previewBox, LinearLayout.LayoutParams(-1, dp(198)))

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(9), dp(10), dp(4))
        }
        titleRow.addView(TextView(this).apply {
            text = item.title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        if (isDownloading) {
            titleRow.addView(TextView(this).apply {
                text = if (item.id in finishingTransfers) "处理中…" else if (item.id in pauseRequests) "暂停中…" else "暂停"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                setOnClickListener {
                    if (item.id !in finishingTransfers) {
                        pauseRequests.add(item.id)
                        text = "暂停中…"
                    }
                }
            })
        } else if (installed) {
            titleRow.addView(TextView(this).apply {
                text = "删除"
                setTextColor(Color.parseColor("#E08A8A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener { confirmDelete(localPath, item.title) }
            })
            titleRow.addView(TextView(this).apply {
                text = "预览 ›"
                setTextColor(Color.parseColor("#8FA3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                setOnClickListener { openDetail(localPath, item.title) }
            })
        } else if (paused) {
            titleRow.addView(TextView(this).apply {
                text = "取消"
                setTextColor(Color.parseColor("#E9A6A6"))
                setPadding(dp(10), dp(8), dp(10), dp(8))
                setOnClickListener {
                    android.app.AlertDialog.Builder(this@WallpaperPreviewActivity)
                        .setMessage("清除已下载的部分？已安装的壁纸不受影响。")
                        .setNegativeButton("保留进度", null)
                        .setPositiveButton("取消下载") { _, _ ->
                            if (item.sha256 !in activeDigests) CloudRepo.partial(context, item.sha256).delete()
                            renderCloudList()
                        }.show()
                }
            })
            titleRow.addView(TextView(this).apply {
                text = "继续"
                setTextColor(Color.WHITE)
                background = roundBg(Color.parseColor("#3459AE"), dp(9).toFloat())
                setPadding(dp(16), dp(8), dp(16), dp(8))
                setOnClickListener { startCloudDownload(item) }
            })
        } else if (outdated) {
            titleRow.addView(TextView(this).apply {
                text = "更新"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = roundBg(Color.parseColor("#B58426"), dp(9).toFloat())
                setPadding(dp(16), dp(6), dp(16), dp(6))
                setOnClickListener { startCloudDownload(item) }
            })
        } else {
            titleRow.addView(TextView(this).apply {
                text = "下载"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = roundBg(Color.parseColor("#1F8A70"), dp(9).toFloat())
                setPadding(dp(16), dp(6), dp(16), dp(6))
                setOnClickListener { startCloudDownload(item) }
            })
        }
        card.addView(titleRow, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        card.addView(TextView(this).apply {
            text = item.description.ifBlank { item.id }
            setTextColor(Color.parseColor("#7F93A8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(14), 0, dp(14), dp(10))
        }, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.setOnLongClickListener {
            when {
                installed -> beginWallpaperDrag(card, localPath, item.title)
                isDownloading -> toast("正在下载「${item.title}」，完成后即可拖入生效区")
                outdated -> toast("本地版本较旧，先点「更新」获取最新版本")
                else -> toast("先点「下载」，下载完成后即可把「${item.title}」拖入生效区")
            }
            true
        }
        return card
    }

    private fun startCloudDownload(item: CloudWallpaper) {
        if (downloading.contains(item.id)) return
        if (!activeDigests.add(item.sha256)) { toast("此壁纸正在处理，请稍后刷新"); return }
        pauseRequests.remove(item.id)
        val wasUpdate = cloudOutdated(item)
        downloading.add(item.id)
        downloadProgress[item.id] = (CloudRepo.partial(this,item.sha256).length() * 100 / item.size).toInt().coerceIn(0,100)
        renderCloudList()
        Thread {
            val isMtFuji = item.kind == "mtfuji"
            val target = if (isMtFuji) {
                File(applicationContext.filesDir, "wallpapers/cloud_${item.id}.zip")
            } else {
                SceneStore.cloudFile(applicationContext, item.id, item.fileExt)
            }
            val part = File(target.parentFile, target.name + ".part")
            var ok = false
            var err = ""
            try {
                ok = CloudRepo.download(applicationContext, item.url, part, item.size, item.sha256, check = {
                    if (item.id in pauseRequests || isDestroyed) throw java.util.concurrent.CancellationException()
                }) { tick ->
                    runOnUiThread {
                        downloadProgress[item.id] = tick.percent
                        downloadBars[item.id]?.progress = tick.percent
                        cloudBadgeViews[item.id]?.text = tick.label()
                    }
                }
                if (ok) {
                    runOnUiThread {
                        finishingTransfers.add(item.id)
                        if (!isDestroyed) renderCloudList()
                    }
                    if (part.length() < 1024) throw IllegalStateException("文件不完整")
                    if (item.fileExt.equals("mpkg",true)) MpkgHeader.validateContent(part)
                    if (isMtFuji) {
                        if (!MtFujiScene.installFromZip(applicationContext, part)) {
                            throw IllegalStateException("壁纸包内容不完整")
                        }
                        SceneStore.saveCloudCategory(applicationContext, "mtfuji", item.category)
                        part.delete()
                    } else {
                        if (item.fileExt.equals("mpkg",true) || VideoWallpaper.hasVideoExtension(target.name)) {
                            VideoCompatibility.prepare(part,target,item.fileExt.equals("mpkg",true)) { p ->
                                runOnUiThread {
                                    if (!isDestroyed) cloudBadgeViews[item.id]?.text = "适配 $p%"
                                }
                            }
                        }
                        check(part.renameTo(target)) { "保存壁纸失败" }
                        SceneStore.saveCloudMeta(
                            applicationContext,
                            item.id,
                            item.title,
                            item.dayNightNative,
                            item.dayNightPhases,
                            item.category
                        )
                    }
                }
            } catch (t: Throwable) {
                ok = false
                err = t.message ?: "下载失败"
                part.delete()
            }
            activeDigests.remove(item.sha256)
            runOnUiThread {
                downloading.remove(item.id)
                downloadProgress.remove(item.id)
                finishingTransfers.remove(item.id)
                val paused = pauseRequests.remove(item.id)
                if (isDestroyed) return@runOnUiThread
                if (ok) {
                    toast(
                        if (wasUpdate) "已更新「${item.title}」，重新应用后生效"
                        else "已下载「${item.title}」"
                    )
                    loadEntries()
                    updateCloudStatus()
                    renderCloudList()
                } else {
                    toast(if (paused) "下载已暂停" else "下载失败：${err.ifBlank { "请检查网络后重试" }}")
                    renderCloudList()
                }
            }
        }.start()
    }

    private fun confirmDelete(path: String, title: String) {
        if (SceneStore.isEnabled(this) && DayNight.isUsedByActivePlan(this, path)) {
            toast("正在使用中（或位于日夜/幻灯片播放列表），先关闭启用壁纸或调整设置再删除")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("删除本地壁纸")
            .setMessage("将从本机删除「$title」，云端仓库不受影响。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                val ok = if (path == MtFujiScene.PATH) {
                    MtFujiScene.deleteInstalled(this)
                } else {
                    SceneStore.deleteLocal(this, File(path))
                }
                if (ok) {
                    WallpaperSlideshow.removeReferences(this, path)
                    toast("已删除「$title」")
                    loadEntries()
                    updateCloudStatus()
                    renderCloudList()
                    refreshStatus()
                    renderActiveZone()
                } else {
                    toast("删除失败，请稍后重试")
                }
            }
            .show()
    }

    private fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> ""
        bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024f / 1024f)
        else -> "${(bytes + 1023) / 1024} KB"
    }

    private fun fallbackThumb(title: String): Bitmap {
        val w = 640
        val h = 360
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(Color.parseColor("#0B1B2B"), Color.parseColor("#1D4A55"), Color.parseColor("#0E2A28")),
            null, Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = Color.WHITE
        p.textSize = 44f
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        c.drawText(title, w / 2f, h / 2f + 16f, p)
        return bmp
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_LIVE) {
            val active = LakeSupport.active(this)
            serviceActive = active
            if (active) {
                SceneStore.setEnabled(this, true)
                DesktopBridge.enableLive(this)
            }
            if (pendingEnableSwitch) {
                pendingEnableSwitch = false
                if (!active) toast("尚未确认启用，已保留原背景")
            }
            refreshSwitches()
            refreshStatus()
            renderActiveZone()
            return
        }
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK) return
        val uri = data?.data ?: data?.clipData?.let { if (it.itemCount > 0) it.getItemAt(0).uri else null }
            ?: return toast("没有收到所选文件，请重新选择")
        importWallpaper(uri, null)
    }

    private fun importWallpaper(uri: Uri, localName: String?) {
        statusView.text = "正在导入壁纸…"
        Thread {
            val name = localName ?: queryDisplayName(uri) ?: uri.lastPathSegment?.takeIf {
                SceneArchive.isPackage(it) || MediaFormat.isStandardMedia(it)
            }?.substringAfterLast('/')
            val result = runCatching {
                SceneStore.importFromUri(applicationContext, uri, name) { p ->
                    if (p % 10 == 0) runOnUiThread {
                        if (!isDestroyed && !isFinishing) statusView.text = "正在适配高分辨率视频 $p%"
                    }
                }
            }
            val label = result.getOrNull()?.takeIf { SceneArchive.isPackage(it.name) }?.let { file ->
                runCatching { SceneArchive(file).use { it.projectString("title") } }.getOrNull()
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                refreshStatus()
                result.onSuccess { file ->
                    val title = label ?: (name ?: "本地壁纸").substringBeforeLast('.')
                    toast("已导入「$title」")
                    openDetail(file.absolutePath, title)
                    loadEntries()
                }.onFailure { toast("导入失败：${it.message}") }
            }
        }.start()
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun pillButton(text: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = roundBg(bg, dp(12).toFloat())
            setOnClickListener { onClick() }
        }

    private fun roundBg(color: Int, radius: Float, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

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

    companion object {
        private val activeDigests = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        private const val REQ_IMPORT = 4101
        private const val REQ_LIVE = 4102
        private const val DRAG_MIME = "application/x-shanmo-wallpaper"
        private const val CATEGORY_UNCATEGORIZED = "__uncategorized__"
    }
}
