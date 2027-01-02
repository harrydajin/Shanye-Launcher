package com.shanoye.voice

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Space
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.carshared.RootAccess
import com.shanoye.voice.net.RelayIat
import com.shanoye.voice.net.VoiceCloudStatus

/**
 * 语音助手设置与待命页。
 *
 * 真正的收音识别在 ListenService / WakeService 后台做，本页负责：
 *   1. 首启申请 RECORD_AUDIO（target32+ 危险权限）与放歌降噪用的文件权限；
 *   2. 显示模型就绪 / 下载状态；
 *   3. 配置唤醒词（语音 App 自己持有，桌面不再覆盖）；
 *   4. 配置语音与音乐联动、识别额外压低量、唤醒回声消除方案；
 *   5. 管理车机预装的系统语音（首次启动扫描到 com.syu.voice 时才出现该页）。
 *
 * 页面结构与桌面的灵动岛设置保持一致：左侧分类列表，右侧实际内容。
 */
class VoiceActivity : Activity() {

    private val reqMic = 101

    // 与灵动岛同一套主题配色：日夜 / 跟随桌面 / 胭脂 / 晴空 / 车机强光
    private var palette = VoiceTheme.defaultPalette()
    private var bgColor = palette.bgTop
    private var bgBottomColor = palette.bgBottom
    private var railColor = palette.rail
    private var cardColor = palette.card
    private var surface2 = palette.surface
    private var inputColor = palette.input
    private var strokeColor = palette.stroke
    private var dividerColor = palette.divider
    private var textPrimary = palette.text
    private var textSecondary = palette.text2
    private var textTertiary = palette.text3
    private var accent = palette.accent
    private var accent2 = palette.accentAlt
    private var onAccent = palette.onAccent
    private var accentSoft = palette.accentSoft
    private var accentLine = palette.accentLine
    private var rippleColor = palette.ripple
    private var warning = palette.warning
    private var warningBg = palette.warningBg
    private var warningStroke = palette.warningStroke
    private var trackColor = palette.track
    private var neutralBadge = palette.neutralBadge
    private var switchOffThumb = palette.switchOffThumb
    private var switchOffTrack = palette.switchOffTrack
    private var themeMode = VoiceTheme.MODE_DESKTOP
    private var themeSyncing = false

    private val wakeCandidates = listOf(VoiceBridge.WAKE_WORD, "小野小野", "你好山野", "山野山野")

    // 左侧分类页
    private val pageStatus = 0
    private val pageTheme = 1
    private val pageWake = 2
    private val pageSystemVoice = 3
    private val pageMusic = 4
    private val pageAec = 5
    private val pageEngine = 6
    private val pageDiagnostics = 7
    private data class Page(val id: Int, val label: String)

    private val pages = ArrayList<Page>()
    private val pageViews = HashMap<Int, View>()
    private val railItems = HashMap<Int, TextView>()
    private var currentPage = pageStatus
    private var systemVoiceAvailable = false

    private lateinit var pageScroll: ScrollView
    private lateinit var pageContainer: LinearLayout

    // 状态页
    private lateinit var statusTitle: TextView
    private lateinit var statusDesc: TextView
    private lateinit var actionBtn: TextView
    private lateinit var cloudNotice: TextView
    private lateinit var statusPill: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusPillText: TextView
    private lateinit var netSchemeValue: TextView
    private lateinit var cloudServicesBox: LinearLayout
    private lateinit var cloudUsageText: TextView
    private var lastCloudRenderSig = ""
    private lateinit var wakeSchemeValue: TextView
    private lateinit var asrSchemeValue: TextView
    private lateinit var aecSchemeValue: TextView
    private lateinit var ttsSchemeValue: TextView
    private lateinit var rootStateText: TextView
    private lateinit var rootDescText: TextView
    private lateinit var rootGrantBtn: TextView
    private var rootBusy = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private val statusTicker = object : Runnable {
        override fun run() {
            if (currentPage == pageStatus || currentPage == pageEngine || currentPage == pageDiagnostics) refresh()
            if (currentPage == pageWake) detectorStatus?.text = when {
                !WakeService.isAlive() -> "未启动"
                !SherpaWake.isRunning() -> "暂未监听"
                else -> WakeProvider.status()
            }
            if (currentPage == pageWake) refreshInputStatus()
            uiHandler.postDelayed(this, if (currentPage == pageWake) 400L else 1200L)
        }
    }
    private val themeTicker = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) {
                syncThemeAsync()
                uiHandler.postDelayed(this, 5000L)
            }
        }
    }

    // 唤醒词页
    private lateinit var wakeInput: EditText
    private lateinit var wakeCurrentLabel: TextView
    private lateinit var wakeTip: TextView
    private val candidateChips = HashMap<String, TextView>()

    // 状态/语音方案页
    private var engineMainValue: TextView? = null
    private var engineLocalValue: TextView? = null

    // 音乐页
    private lateinit var duckSeek: SeekBar
    private lateinit var duckValue: TextView
    private lateinit var duckHint: TextView

    // 回声消除页
    private lateinit var aecHint: TextView
    private lateinit var aecSpeexRow: LinearLayout
    private var aecUnisoundRow: LinearLayout? = null
    private lateinit var aecSpeexBadge: TextView
    private var aecUnisoundBadge: TextView? = null

    // 系统语音页
    private lateinit var sysStateText: TextView
    private lateinit var sysStateDesc: TextView
    private lateinit var sysRootNotice: TextView
    private lateinit var sysApkRow: LinearLayout
    private lateinit var sysApkDesc: TextView
    private lateinit var sysApkSwitch: Switch
    private lateinit var sysWakeCtrlRow: LinearLayout
    private lateinit var sysWakeCtrlDesc: TextView
    private lateinit var sysWakeCtrlSwitch: Switch
    private lateinit var sysGrantRootBtn: TextView
    private lateinit var sysRefreshBtn: TextView
    private lateinit var sysOpenSetupBtn: TextView
    private var sysBusy = false
    private var sysApplying = false
    private var sysSeq = 0

    private data class SwitchRowUi(
        val row: LinearLayout,
        val desc: TextView,
        val switch: Switch
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VoiceNative.detect(this)
        applyPalette(VoiceTheme.palette(this))
        themeMode = VoiceTheme.themeMode(this)
        if (savedInstanceState != null) {
            currentPage = savedInstanceState.getInt(KEY_CURRENT_PAGE, pageStatus)
        } else if (intent?.getStringExtra("extension_page") == "models") {
            currentPage = pageEngine
        } else if (intent?.getStringExtra("extension_page") == "aec") {
            currentPage = pageAec
        } else if (intent?.getStringExtra("extension_page") == "wake") {
            currentPage = pageWake
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = bgColor
        window.navigationBarColor = bgBottomColor

        systemVoiceAvailable = SystemVoiceController.scanOnStartup(this)
        pages.clear()
        pages.add(Page(pageStatus, "语音首页"))
        pages.add(Page(pageTheme, "主题"))
        pages.add(Page(pageWake, "唤醒词"))
        if (systemVoiceAvailable) pages.add(Page(pageSystemVoice, "系统语音"))
        pages.add(Page(pageMusic, "语音与音乐"))
        pages.add(Page(pageAec, "回声消除"))
        pages.add(Page(pageEngine, "语音方案"))
        pages.add(Page(pageDiagnostics, "运行诊断"))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pageBackground()
            setPadding(dp(24), dp(10), dp(24), dp(10))
        }
        root.addView(buildHeader())
        root.addView(Space(this).apply { minimumHeight = dp(8) })

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val compact = resources.configuration.screenWidthDp < 760
        val railWidth = dp(if (compact) 132 else 168)
        body.addView(buildRail(), LinearLayout.LayoutParams(railWidth, ViewGroup.LayoutParams.MATCH_PARENT))
        body.addView(Space(this), LinearLayout.LayoutParams(dp(16), 1))
        pageScroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        pageContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(4), dp(16))
        }
        pageScroll.addView(pageContainer, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        body.addView(pageScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        root.addView(body, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)

        pageViews[pageStatus] = buildStatusPage()
        pageViews[pageDiagnostics] = buildDiagnosticsPage()
        pageViews[pageTheme] = buildThemePage()
        pageViews[pageWake] = buildWakePage()
        if (systemVoiceAvailable) pageViews[pageSystemVoice] = buildSystemVoicePage()
        pageViews[pageMusic] = buildMusicPage()
        pageViews[pageAec] = buildAecPage()
        pageViews[pageEngine] = buildEnginePage()

        val word = VoiceBridge.wakeWord(this)
        wakeInput.setText(word)
        wakeInput.setSelection(word.length)
        refresh()
        refreshWakeUi()
        updateRootUi()
        showPage(if (pageViews.containsKey(currentPage)) currentPage else pageStatus)

        // 打开设置只补报清单，服务状态仍由 WakeService 确认。
        PluginReport.register(this)
        PluginReport.standby(this, word)
        // 文件权限可选，用户主动选择放歌降噪时再申请。
        if (savedInstanceState == null && !hasMic()) requestPerms()
    }

    /** 从后台回来重新探测：权限可能刚授予、模型可能刚下完；下载中不打断进度显示 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra("extension_page") == "models") showPage(pageEngine)
        if (intent.getStringExtra("extension_page") == "aec") showPage(pageAec)
        if (intent.getStringExtra("extension_page") == "wake") showPage(pageWake)
    }

    override fun onResume() {
        super.onResume()
        val wasAvailable = VoiceNative.unisound
        VoiceNative.detect(this)
        if (wasAvailable != VoiceNative.unisound) {
            recreate()
            return
        }
        // 用户从 Magisk 手动授权后返回：自动复检一次，不用再重新点按钮
        val fromMagisk = RootAccess.consumeAwaitingManualGrantReturn()
        if (!ModelDownloader.downloading) {
            refresh()
            refreshWakeUi()
        }
        updateRootUi()
        if (systemVoiceAvailable && currentPage == pageSystemVoice && !sysBusy) {
            refreshSystemVoiceAsync(forceRootCheck = false)
        }
        if (fromMagisk && !rootBusy && !sysBusy) {
            verifyRootAfterManualGrant()
        }
        uiHandler.removeCallbacks(statusTicker)
        uiHandler.post(statusTicker)
        uiHandler.removeCallbacks(themeTicker)
        uiHandler.post(themeTicker)
        syncThemeAsync()
    }

    override fun onPause() {
        stopInputCheck()
        uiHandler.removeCallbacks(statusTicker)
        uiHandler.removeCallbacks(themeTicker)
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 桌面通过系统 uiMode 同步日夜；读不到桌面配置时也靠这里跟随系统切换。
        syncThemeAsync()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_CURRENT_PAGE, currentPage)
    }

    private fun syncThemeAsync() {
        if (themeSyncing || isFinishing || isDestroyed) return
        themeSyncing = true
        val app = applicationContext
        Thread({
            VoiceTheme.refreshHostTheme(app)
            val next = VoiceTheme.palette(app)
            runOnUiThread {
                themeSyncing = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (next != palette) {
                    applyPalette(next)
                    recreate()
                }
            }
        }, "voice-theme-sync").apply {
            isDaemon = true
            start()
        }
    }

    private fun applyPalette(p: VoiceTheme.VoicePalette) {
        palette = p
        bgColor = p.bgTop
        bgBottomColor = p.bgBottom
        railColor = p.rail
        cardColor = p.card
        surface2 = p.surface
        inputColor = p.input
        strokeColor = p.stroke
        dividerColor = p.divider
        textPrimary = p.text
        textSecondary = p.text2
        textTertiary = p.text3
        accent = p.accent
        accent2 = p.accentAlt
        onAccent = p.onAccent
        accentSoft = p.accentSoft
        accentLine = p.accentLine
        rippleColor = p.ripple
        warning = p.warning
        warningBg = p.warningBg
        warningStroke = p.warningStroke
        trackColor = p.track
        neutralBadge = p.neutralBadge
        switchOffThumb = p.switchOffThumb
        switchOffTrack = p.switchOffTrack
    }

    private fun pageBackground(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(palette.bgTop, palette.bgBottom)
    )

    private fun selectTheme(mode: String) {
        if (mode == themeMode) return
        VoiceTheme.setThemeMode(this, mode)
        themeMode = mode
        if (!isFinishing) recreate()
    }

    // ---------------------------------------------------------------- 界面搭建

    private fun buildHeader(): View {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleBox.addView(TextView(this).apply {
            text = "山野语音"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            paint.isFakeBoldText = true
        })
        titleBox.addView(TextView(this).apply {
            text = "唤醒与语音控制"
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(2), 0, 0)
        })
        header.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(surface2, 20, strokeColor)
            setPadding(dp(12), dp(6), dp(14), dp(6))
        }
        statusDot = View(this).apply {
            background = oval(accent)
        }
        statusPill.addView(statusDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })
        statusPillText = TextView(this).apply {
            text = "待命就绪"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            paint.isFakeBoldText = true
        }
        statusPill.addView(statusPillText)
        header.addView(statusPill)
        return header
    }

    private fun buildRail(): View {
        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(railColor, 18, strokeColor)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        pages.forEachIndexed { idx, page ->
            val item = TextView(this).apply {
                text = page.label
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(dp(14), 0, dp(10), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener { showPage(page.id) }
            }
            railItems[page.id] = item
            rail.addView(item, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
            ).apply {
                if (idx > 0) topMargin = dp(4)
            })
        }
        return ScrollView(this).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = false
            addView(rail, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
    }

    private fun showPage(id: Int) {
        val view = pageViews[id] ?: return
        if (id != pageWake) stopInputCheck()
        currentPage = id
        if (view.parent != null) (view.parent as? ViewGroup)?.removeView(view)
        pageContainer.removeAllViews()
        pageContainer.addView(view, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        pageScroll.post { pageScroll.scrollTo(0, 0) }
        railItems.forEach { (pageId, item) ->
            val on = pageId == id
            item.setTextColor(if (on) accent else textSecondary)
            item.paint.isFakeBoldText = on
            item.background = if (on) {
                ripple(rounded(accentSoft, 12, accentLine), rippleColor)
            } else {
                null
            }
        }
        if (id == pageSystemVoice && systemVoiceAvailable) {
            refreshSystemVoiceAsync(forceRootCheck = false)
        }
    }

    private fun pageColumn(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }

    private fun buildStatusPage(): View {
        val col = pageColumn()
        val card = card()
        card.addView(sectionLabel("当前状态"))
        statusTitle = TextView(this).apply {
            text = "待命就绪"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            paint.isFakeBoldText = true
            setPadding(0, dp(5), 0, 0)
        }
        card.addView(statusTitle)
        statusDesc = TextView(this).apply {
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(statusDesc)
        actionBtn = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(onAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            paint.isFakeBoldText = true
            background = ripple(primaryButtonBg(), rippleColor)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { onAction() }
        }
        card.addView(actionBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(14) })
        col.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val quick = card()
        quick.addView(sectionLabel("快捷设置"))
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("唤醒词" to pageWake, "音乐联动" to pageMusic, "语音方案" to pageEngine)
            .forEachIndexed { index, (label, target) ->
                buttons.addView(smallButton(label, false) { showPage(target) },
                    LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (index > 0) marginStart = dp(10) })
            }
        quick.addView(buttons, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        col.addView(quick, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        val examples = card()
        examples.addView(sectionLabel("可以这样说"))
        examples.addView(bodyText("导航到晋城市人民医院").apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            paint.isFakeBoldText = true
        })
        examples.addView(bodyText("看到候选后说「第二个」，核对地点后说「确认」。也可以直接点选地图旁的卡片。"))
        examples.addView(divider())
        examples.addView(bodyText("「暂停音乐」    「下一首」    「调高音量」").apply { setTextColor(textPrimary) })
        col.addView(examples, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        return col
    }

    private fun buildDiagnosticsPage(): View {
        val col = pageColumn()
        val schemeCard = card()
        schemeCard.addView(sectionLabel("当前运行方案"))
        val netRow = schemeRowValue("联网状态", "检测中…")
        netSchemeValue = netRow.second
        schemeCard.addView(netRow.first)
        schemeCard.addView(divider())
        val wakeRow = schemeRowValue("唤醒方案", "检测中…")
        wakeSchemeValue = wakeRow.second
        schemeCard.addView(wakeRow.first)
        schemeCard.addView(divider())
        val asrRow = schemeRowValue("识别方案", "检测中…")
        asrSchemeValue = asrRow.second
        schemeCard.addView(asrRow.first)
        schemeCard.addView(divider())
        val aecRow = schemeRowValue("回声消除", "检测中…")
        aecSchemeValue = aecRow.second
        schemeCard.addView(aecRow.first)
        schemeCard.addView(divider())
        val ttsRow = schemeRowValue("语音播报", "检测中…")
        ttsSchemeValue = ttsRow.second
        schemeCard.addView(ttsRow.first)
        col.addView(schemeCard)

        val cloudCard = card()
        cloudCard.addView(sectionLabel("云端服务与 API Key"))
        cloudServicesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lastCloudRenderSig = ""
        cloudCard.addView(cloudServicesBox)
        cloudUsageText = TextView(this).apply {
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(8), 0, 0)
            visibility = View.GONE
        }
        cloudCard.addView(cloudUsageText)
        col.addView(cloudCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        cloudNotice = TextView(this).apply {
            setTextColor(warning)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(warningBg, 12, warningStroke)
            visibility = View.GONE
        }
        col.addView(cloudNotice, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        val rootCard = card()
        val rootHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        rootHead.addView(sectionTitle("Root 权限"), LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        rootStateText = TextView(this).apply {
            text = "未获取"
            setTextColor(warning)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            paint.isFakeBoldText = true
        }
        rootHead.addView(rootStateText)
        rootCard.addView(rootHead)
        rootDescText = bodyText("用于管理车机预装的系统语音 APK 与免唤醒控制；其他语音功能不需要 Root。")
        rootCard.addView(rootDescText)
        rootGrantBtn = smallButton("获取 Root 权限", primary = true) {
            requestRootPermissionFromUi()
        }
        rootCard.addView(rootGrantBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(42)
        ).apply { topMargin = dp(12) })
        col.addView(rootCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        col.addView(smallButton("管理离线语音模型", false) { showPage(pageEngine) },
            LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(12) })

        val tipCard = card()
        tipCard.addView(sectionTitle("使用说明"))
        tipCard.addView(bodyText(
            "桌面会在亮屏时启动唤醒服务。若语音不可用，请先回到语音首页，按提示授权或恢复内置模型。"
        ))
        col.addView(tipCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        return col
    }

    private fun buildThemePage(): View {
        val col = pageColumn()
        val choices = VoiceTheme.choices(palette.accent)

        val themeCard = card()
        themeCard.addView(sectionTitle("主题配色"))
        themeCard.addView(TextView(this).apply {
            text = "高亮与选中色统一跟随桌面当前颜色主题；「跟随桌面」以及浅色 / 深色挡位都会同步该强调色"
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(6), 0, 0)
        })

        val columns = if (resources.configuration.screenWidthDp < 760) 2 else 3
        choices.chunked(columns).forEachIndexed { rowIdx, rowItems ->
            if (rowIdx > 0) {
                themeCard.addView(Space(this).apply { minimumHeight = dp(8) })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            rowItems.forEachIndexed { idx, item ->
                val selected = item.mode == themeMode
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = ripple(
                        rounded(
                            if (selected) accentSoft else surface2,
                            14,
                            if (selected) accent else strokeColor
                        ),
                        rippleColor
                    )
                    setPadding(dp(10), dp(9), dp(10), dp(8))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { selectTheme(item.mode) }
                }
                val titleRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                titleRow.addView(View(this).apply {
                    background = oval(item.dot)
                }, LinearLayout.LayoutParams(dp(9), dp(9)))
                titleRow.addView(TextView(this).apply {
                    text = item.title
                    setTextColor(if (selected) accent else textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    paint.isFakeBoldText = true
                    maxLines = 1
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6) })
                tile.addView(titleRow)
                tile.addView(TextView(this).apply {
                    text = item.desc
                    setTextColor(textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(0, dp(5), 0, 0)
                    maxLines = 2
                })
                row.addView(tile, LinearLayout.LayoutParams(
                    0, dp(84), 1f
                ).apply {
                    if (idx > 0) marginStart = dp(8)
                })
            }
            repeat(columns - rowItems.size) {
                row.addView(Space(this), LinearLayout.LayoutParams(
                    0, dp(84), 1f
                ).apply {
                    marginStart = dp(8)
                })
            }
            themeCard.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = if (rowIdx == 0) dp(12) else 0 })
        }

        themeCard.addView(TextView(this).apply {
            text = "当前生效：${VoiceTheme.modeLabel(themeMode)} · ${if (palette.dark) "夜间" else "日间"}"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            paint.isFakeBoldText = true
            setPadding(0, dp(12), 0, 0)
        })
        col.addView(themeCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val tipCard = card()
        tipCard.addView(sectionTitle("跟随规则"))
        tipCard.addView(bodyText(
            "跟随桌面会读取桌面当前颜色主题与日夜状态，桌面切换日夜或换色后自动同步。\n" +
                "浅色 / 深色挡位会同步桌面当前强调色；胭脂、晴空、车机强光使用各自独立配色。\n" +
                "如果暂时读不到桌面配置，跟随桌面会回落到系统日 / 夜模式。"
        ))
        col.addView(tipCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        return col
    }

    private var detectorStatus: TextView? = null
    private var inputStatus: TextView? = null
    private var inputMode: TextView? = null
    private var rawLevels: TextView? = null
    private var inputHint: TextView? = null
    private var testButton: TextView? = null
    private var monoEffect: SwitchRowUi? = null
    private val inputChoices = mutableMapOf<WakeInput, TextView>()
    private var checking: WakeChannels? = null
    private var checkUntil = 0L

    private fun musicPlaying(): Boolean = runCatching {
        getSystemService(android.media.AudioManager::class.java).isMusicActive
    }.getOrDefault(false)

    private fun changeInput(input: WakeInput) {
        val prefs = getSharedPreferences("voice_prefs", MODE_PRIVATE)
        prefs.edit().putBoolean("wake_mono_input", input == WakeInput.MONO)
            .putBoolean("wake_mic_left", input == WakeInput.LEFT).apply()
    }

    private fun updateInputChoices() {
        val picked = SherpaWake.input(this)
        inputChoices.forEach { (key, button) ->
            styleSmallButton(button, key == picked)
            button.isSelected = key == picked
            button.isEnabled = checking == null
            button.alpha = if (checking == null) 1f else .55f
        }
        monoEffect?.row?.visibility = if (picked == WakeInput.MONO && checking == null) View.VISIBLE else View.GONE
        testButton?.text = if (checking != null) "取消检测" else "检测声道"
    }

    private fun startInputCheck() {
        if (!hasMic()) { requestPerms(); return }
        if (musicPlaying()) {
            inputHint?.text = "请先暂停音乐，再点检测声道。"
            return
        }
        val check = SherpaWake.beginCheck()
        if (check == null) {
            inputHint?.text = "请先在语音首页启动待命，等播报结束后再试。"
            return
        }
        checking = check
        checkUntil = android.os.SystemClock.elapsedRealtime() + 4800L
        updateInputChoices()
        if (!VoiceBridge.reloadWake(this)) {
            stopInputCheck("无法启动检测，保留原设置。")
        } else refreshInputStatus()
    }

    private fun stopInputCheck(message: String = "检测已取消，保留原设置。", result: WakeChannels.Result? = null) {
        val test = checking ?: return
        checking = null
        // Save the result before lifting the temporary stereo override.
        result?.input?.let { changeInput(it) }
        SherpaWake.endCheck(test)
        updateInputChoices()
        inputHint?.text = when {
            result == null -> message
            result.input == null -> result.message + " 已保留原设置。"
            else -> result.message + " 请恢复音乐，试说唤醒词。"
        }
        if (WakeService.isAlive() && hasMic() &&
            getSystemService(android.os.PowerManager::class.java)?.isInteractive == true) VoiceBridge.reloadWake(this)
    }

    private fun refreshInputStatus() {
        val check = checking
        if (check != null) {
            val ms = checkUntil - android.os.SystemClock.elapsedRealtime()
            when {
                musicPlaying() -> stopInputCheck("播放声可能干扰检测，已保留原设置。")
                ms <= 0L -> stopInputCheck(result = check.result())
                else -> inputHint?.text = "请正常说「一二三四五」，剩余 ${(ms + 999) / 1000} 秒"
            }
        }
        inputMode?.text = SherpaWake.activeAec()
        inputStatus?.text = if (checking != null) "正在检查原始声道" else SherpaWake.inputStatus()
        val levels = SherpaWake.channelLevels()
        rawLevels?.text = levels
        (rawLevels?.parent as? View)?.visibility = if (levels != null) View.VISIBLE else View.GONE
    }

    private fun captureSettings(): View {
        val box = card()
        box.addView(sectionTitle("唤醒收音"))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        for (mode in listOf(WakeInput.MONO, WakeInput.LEFT, WakeInput.RIGHT)) {
            val label = if (mode == WakeInput.MONO) mode.text else mode.text + "收音"
            val button = smallButton(label, false) {
                if (checking != null) return@smallButton
                changeInput(mode)
                updateInputChoices()
                inputHint?.text = if (mode == WakeInput.MONO) "仅使用一个收音通道，优先尝试系统回声消除。"
                    else "已用${mode.text}收音。播放音乐时，另一侧应有播放信号。"
                if (hasMic()) VoiceBridge.reloadWake(this) else requestPerms()
            }
            inputChoices[mode] = button
            row.addView(button, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                if (mode != WakeInput.MONO) marginStart = dp(8)
            })
        }
        box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        monoEffect = buildSwitchRow("系统回声消除", "仅在单声道唤醒时生效。若车机不支持，会保留原始收音。",
            SherpaWake.systemAec(this)) { enabled ->
            getSharedPreferences("voice_prefs", MODE_PRIVATE).edit().putBoolean("wake_system_aec", enabled).apply()
            if (hasMic()) VoiceBridge.reloadWake(this)
        }.also { box.addView(it.row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }) }
        schemeRowValue("实际方案", "").also { inputMode = it.second; box.addView(it.first) }
        schemeRowValue("原始输入", "").also { rawLevels = it.second; box.addView(it.first) }
        schemeRowValue("送入唤醒", "").also { inputStatus = it.second; box.addView(it.first) }
        box.addView(divider())
        inputHint = bodyText("停车后暂停音乐，点「检测声道」并说「一二三四五」。仅在本机比较音量，不保存录音。").also { box.addView(it) }
        testButton = smallButton("检测声道", true) {
            if (checking != null) stopInputCheck() else startInputCheck()
        }.also { box.addView(it, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) }) }
        updateInputChoices()
        refreshInputStatus()
        return box
    }
    private fun buildWakePage(): View {
        val col = pageColumn()

        val wakeCard = card()
        val wakeHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        wakeHead.addView(TextView(this).apply {
            text = "唤醒词"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            paint.isFakeBoldText = true
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        wakeCurrentLabel = TextView(this).apply {
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        wakeHead.addView(wakeCurrentLabel)
        wakeCard.addView(wakeHead)
        wakeCard.addView(TextView(this).apply {
            text = "2～6 个字，普通话念得顺最好认；改完立即重载引擎，旧词失效"
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(6), 0, 0)
        })

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        wakeInput = EditText(this).apply {
            setTextColor(textPrimary)
            setHintTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            hint = "输入唤醒词，2～6 个字"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(10))
            background = rounded(inputColor, 12, strokeColor)
            setPadding(dp(14), 0, dp(14), 0)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    applyWakeWord(text.toString())
                    true
                } else false
            }
        }
        inputRow.addView(wakeInput, LinearLayout.LayoutParams(0, dp(46), 1f))
        val saveBtn = TextView(this).apply {
            text = "保存"
            gravity = Gravity.CENTER
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            paint.isFakeBoldText = true
            background = ripple(rounded(accentSoft, 12, accentLine), rippleColor)
            isClickable = true
            isFocusable = true
            setOnClickListener { applyWakeWord(wakeInput.text.toString()) }
        }
        inputRow.addView(saveBtn, LinearLayout.LayoutParams(dp(78), dp(46)).apply { marginStart = dp(8) })
        wakeCard.addView(inputRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        wakeCard.addView(Space(this).apply { minimumHeight = dp(10) })
        wakeCandidates.chunked(2).forEachIndexed { rowIdx, pair ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            pair.forEachIndexed { idx, word ->
                val chip = TextView(this).apply {
                    text = word
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { applyWakeWord(word) }
                }
                candidateChips[word] = chip
                row.addView(chip, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                    if (idx > 0) marginStart = dp(8)
                })
            }
            wakeCard.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (rowIdx > 0) topMargin = dp(8) })
        }
        wakeTip = TextView(this).apply {
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(10), 0, 0)
        }
        wakeCard.addView(wakeTip)
        col.addView(wakeCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val engineCard = card()
        engineCard.addView(sectionTitle("唤醒引擎"))
        val detector = WakeProvider.label(this)
        if (detector != null) {
            engineCard.addView(buildSwitchRow("$detector 唤醒",
                "将降噪后的音频交给本机服务识别唤醒词。授权需联网，准备中或失败时使用 Sherpa。",
                WakeProvider.enabled(this)) { use ->
                WakeProvider.select(this, use)
                if (hasMic()) VoiceBridge.reloadWake(this)
            }.row)
            val status = schemeRowValue("当前唤醒", WakeProvider.status())
            detectorStatus = status.second
            engineCard.addView(status.first)
        } else engineCard.addView(infoRow("离线唤醒", "Sherpa 关键词识别"))
        engineCard.addView(bodyText(
            "唤醒词保存在本机，修改后立即生效。离线唤醒与中文听写均已内置。"
        ))
        col.addView(captureSettings(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        col.addView(engineCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        return col
    }

    private fun buildSystemVoicePage(): View {
        val col = pageColumn()

        val stateCard = card()
        stateCard.addView(sectionTitle("系统语音（车机预装）"))
        sysStateText = TextView(this).apply {
            text = "等待检测"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            paint.isFakeBoldText = true
            setPadding(0, dp(6), 0, 0)
        }
        stateCard.addView(sysStateText)
        sysStateDesc = TextView(this).apply {
            text = "进入本页后读取系统语音状态"
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(6), 0, 0)
        }
        stateCard.addView(sysStateDesc)

        sysRootNotice = TextView(this).apply {
            setTextColor(warning)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = rounded(warningBg, 10, warningStroke)
            visibility = View.GONE
        }
        stateCard.addView(sysRootNotice, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        val apkRowUi = buildSwitchRow(
            title = "启用系统语音 APK",
            desc = "读取中…",
            checked = false
        ) { checked ->
            if (!sysApplying) applySystemVoicePackage(checked)
        }
        sysApkRow = apkRowUi.row
        sysApkDesc = apkRowUi.desc
        sysApkSwitch = apkRowUi.switch
        stateCard.addView(sysApkRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        val wakeCtrlRowUi = buildSwitchRow(
            title = "免唤醒控制命令",
            desc = "读取中…",
            checked = false
        ) { checked ->
            if (!sysApplying) applySystemVoiceWakeCtrl(checked)
        }
        sysWakeCtrlRow = wakeCtrlRowUi.row
        sysWakeCtrlDesc = wakeCtrlRowUi.desc
        sysWakeCtrlSwitch = wakeCtrlRowUi.switch
        stateCard.addView(sysWakeCtrlRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sysGrantRootBtn = smallButton("获取 Root 权限", primary = true) {
            requestRootPermissionFromUi()
        }
        actionRow.addView(sysGrantRootBtn, LinearLayout.LayoutParams(0, dp(42), 1f))
        sysRefreshBtn = smallButton("重新检测", primary = false) {
            refreshSystemVoiceAsync(forceRootCheck = true)
        }
        actionRow.addView(sysRefreshBtn, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
            marginStart = dp(8)
        })
        sysOpenSetupBtn = smallButton("打开系统语音设置", primary = false) {
            if (SystemVoiceController.openSystemVoiceSettings(this)) {
                // 页面自己会出现，不需要额外提示
            } else {
                Toast.makeText(this, "无法打开系统语音设置", Toast.LENGTH_SHORT).show()
            }
        }
        actionRow.addView(sysOpenSetupBtn, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
            marginStart = dp(8)
        })
        stateCard.addView(actionRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        col.addView(stateCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val cmdCard = card()
        cmdCard.addView(sectionTitle("免唤醒指令"))
        cmdCard.addView(bodyText(
            "系统语音已启用且“免唤醒控制命令”打开时，下面这些指令按当前前台场景直接生效，不需要说唤醒词。\n" +
                "关闭免唤醒后，这些内容仍可在说系统唤醒词（如“你好小芳”）后使用。"
        ))
        SystemVoiceController.WAKE_FREE_GROUPS.forEach { group ->
            cmdCard.addView(TextView(this).apply {
                text = group.title
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                paint.isFakeBoldText = true
                setPadding(0, dp(12), 0, 0)
            })
            cmdCard.addView(TextView(this).apply {
                text = group.scene
                setTextColor(textTertiary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(2), 0, dp(5))
            })
            cmdCard.addView(TextView(this).apply {
                text = group.commands.joinToString("  ·  ")
                setTextColor(textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setLineSpacing(dp(3).toFloat(), 1f)
                background = rounded(surface2, 10, strokeColor)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        cmdCard.addView(TextView(this).apply {
            text = "这些指令由系统语音执行；本应用负责管理开关并展示清单，不会改动系统语音 APK 本身。"
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(10), 0, 0)
        })
        col.addView(cmdCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        return col
    }

    private fun buildMusicPage(): View {
        val col = pageColumn()
        val musicCard = card()
        musicCard.addView(sectionTitle("语音与音乐"))

        val linkRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val linkText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        linkText.addView(TextView(this).apply {
            text = "语音会话时暂停壁纸音乐"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        })
        linkText.addView(TextView(this).apply {
            text = "唤醒、识别和播报期间自动暂停，结束后恢复；与壁纸音乐总开关独立"
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(4), dp(12), 0)
        })
        linkRow.addView(linkText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val linkSwitch = styledSwitch(VoiceBridge.wallpaperLinkEnabled(this)) { checked ->
            VoiceBridge.setWallpaperLinkEnabled(this@VoiceActivity, checked)
            Toast.makeText(
                this@VoiceActivity,
                if (checked) "语音会话期间将暂停壁纸音乐" else "已关闭壁纸音乐联动",
                Toast.LENGTH_SHORT
            ).show()
        }
        linkRow.addView(linkSwitch)
        musicCard.addView(linkRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        musicCard.addView(divider())

        val duckHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        duckHead.addView(TextView(this).apply {
            text = "语音识别时压低音乐"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        duckValue = TextView(this).apply {
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            paint.isFakeBoldText = true
        }
        duckHead.addView(duckValue)
        musicCard.addView(duckHead)

        val seekTint = ColorStateList.valueOf(accent)
        duckSeek = SeekBar(this).apply {
            max = VoiceBridge.DUCK_MAX_PERCENT - VoiceBridge.DUCK_MIN_PERCENT
            progressTintList = seekTint
            thumbTintList = seekTint
            progressBackgroundTintList = ColorStateList.valueOf(trackColor)
            splitTrack = false
            setPadding(0, dp(10), 0, dp(6))
        }
        musicCard.addView(duckSeek, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val duckScale = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        duckScale.addView(TextView(this).apply {
            text = "5%（轻）"
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        duckScale.addView(TextView(this).apply {
            text = "80%（最狠）"
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        musicCard.addView(duckScale)

        duckHint = TextView(this).apply {
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(6), 0, 0)
        }
        musicCard.addView(duckHint)

        val initDuck = VoiceBridge.duckPercent(this)
        duckSeek.progress = initDuck - VoiceBridge.DUCK_MIN_PERCENT
        duckValue.text = duckTextFor(initDuck)
        duckHint.text = duckHintFor(initDuck)
        duckSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val p = progress + VoiceBridge.DUCK_MIN_PERCENT
                duckValue.text = duckTextFor(p)
                duckHint.text = duckHintFor(p)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val p = VoiceBridge.normalizeDuckPercent(
                    (seekBar?.progress ?: 0) + VoiceBridge.DUCK_MIN_PERCENT
                )
                val saved = VoiceBridge.setDuckPercent(this@VoiceActivity, p)
                duckValue.text = duckTextFor(saved)
                duckHint.text = duckHintFor(saved)
                Toast.makeText(this@VoiceActivity, "识别时音乐再压低 $saved%", Toast.LENGTH_SHORT).show()
            }
        })
        col.addView(musicCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return col
    }

    private fun buildAecPage(): View {
        val col = pageColumn()
        val aecCard = card()
        aecCard.addView(sectionTitle("唤醒回声消除（AEC）"))
        aecCard.addView(TextView(this).apply {
            text = if (VoiceNative.unisound) "切换回声消除方案后，唤醒监听会立即重启"
                else "减少扬声器播放的声音对唤醒和识别的干扰"
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(6), 0, 0)
        })
        aecCard.addView(Space(this).apply { minimumHeight = dp(12) })

        val initialEngine = VoiceBridge.aecEngine(this)
        val speexRow = buildAecRow(
            title = "SpeexDSP",
            desc = "使用开源回声消除算法处理双声道麦克风的回采信号",
            selected = initialEngine != VoiceBridge.AEC_UNISOUND
        ) { selectAecEngine(VoiceBridge.AEC_SPEEX) }
        aecSpeexRow = speexRow.first
        aecSpeexBadge = speexRow.second
        aecCard.addView(aecSpeexRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        if (VoiceNative.unisound) {
            aecCard.addView(Space(this).apply { minimumHeight = dp(8) })
            val unisoundRow = buildAecRow(
                title = "云知声 AEC",
                desc = "已检测到本机扩展，适用于带回采的双声道麦克风",
                selected = initialEngine == VoiceBridge.AEC_UNISOUND
            ) { selectAecEngine(VoiceBridge.AEC_UNISOUND) }
            aecUnisoundRow = unisoundRow.first
            aecUnisoundBadge = unisoundRow.second
            aecCard.addView(unisoundRow.first, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        } else {
            aecSpeexRow.isClickable = false
            aecSpeexRow.isFocusable = false
        }

        aecHint = TextView(this).apply {
            text = aecEngineHint(initialEngine)
            if (text.isEmpty()) visibility = View.GONE
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(10), 0, 0)
        }
        aecCard.addView(aecHint)
        aecCard.addView(Space(this).apply { minimumHeight = dp(12) })
        aecCard.addView(buildSwitchRow(
            "直接说话打断播报",
            "支持双声道回声消除时，开口即可插话。环境嘈杂时可关闭，改用唤醒词打断。",
            VoiceBridge.directInterrupt(this)
        ) { VoiceBridge.setDirectInterrupt(this, it) }.row)
        col.addView(aecCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return col
    }

    private fun buildEnginePage(): View {
        val col = pageColumn()

        val currentCard = card()
        currentCard.addView(sectionTitle("当前语音方案"))
        val mainRow = infoRowValue("离线唤醒", "sherpa-onnx")
        engineMainValue = mainRow.second
        currentCard.addView(mainRow.first)
        val localRow = infoRowValue("本地识别", "Sherpa 流式 Zipformer")
        engineLocalValue = localRow.second
        currentCard.addView(localRow.first)
        currentCard.addView(infoRow("云端识别", "自建语音服务"))
        currentCard.addView(infoRow("回声消除", if (VoiceNative.unisound) "SpeexDSP / 云知声" else "SpeexDSP"))
        currentCard.addView(bodyText(
            "本机可直接使用离线唤醒。配置自建服务后才可启用在线听写、AI 和云端播报。"
        ))
        col.addView(currentCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val resources = card()
        resources.addView(sectionTitle("离线语音模型"))
        resources.addView(bodyText("优先使用 Sherpa。Vosk 仅在主模型无法加载时备用，不影响日常唤醒。"))
        modelSummary = bodyText(ModelDownloader.summary(this))
        resources.addView(modelSummary)
        fun action(label: String, primary: Boolean = false, click: () -> Unit) =
            smallButton(label, primary, click).also {
                resources.addView(it, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
            }
        voskButton = action("下载 Vosk 备用模型 · 41.9 MiB", true) {
            confirmModel("下载 Vosk 备用模型？", "将从 Vosk 官方或山野发布页下载约 41.9 MiB，安装时请预留 120 MiB。仅下载模型，不上传语音。") {
                ModelDownloader.downloadVosk(applicationContext, ::modelResult)
            }
        }
        checkModelsButton = action("检查模型更新") { checkModels() }
        modelBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).also {
            it.max = 100
            resources.addView(it, LinearLayout.LayoutParams(-1, dp(10)))
        }
        pauseModelButton = action("暂停下载", true) {
            val partial = ModelDownloader.resumable
            if (partial != null) ModelDownloader.download(applicationContext, partial, ::modelResult)
            else ModelDownloader.pause()
            refreshModels()
        }
        cancelModelButton = action("取消下载") {
            if (ModelDownloader.resumable != null) ModelDownloader.discard(this) else ModelDownloader.cancel()
            refreshModels()
        }
        restoreModelButton = action("恢复内置 Sherpa") { restoreModels(force = true) }
        importModelButton = action("从文件导入模型 ZIP") { pickLocalModel() }
        col.addView(resources, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        refreshModels()

        val sysCard = card()
        sysCard.addView(sectionTitle("同行者系统语音"))
        sysCard.addView(TextView(this).apply {
            text = if (systemVoiceAvailable) "本机已预装 com.syu.voice" else "本机未预装系统语音"
            setTextColor(if (systemVoiceAvailable) accent else textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(6), 0, dp(4))
        })
        sysCard.addView(bodyText(
            "不能作为内置方案加入本 APK：系统语音实际依赖独立的闭源 TXZCore（约 66 MB，单独进程）、" +
                "系统签名适配器、ResHolder 资源和厂商授权参数，无法随开源 APK 一起分发。\n\n" +
                "本应用只管理设备上已经预装的 com.syu.voice；未能内嵌它的语音识别或唤醒引擎。"
        ))
        col.addView(sysCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        return col
    }

    // ---------------------------------------------------------------- 通用控件

    private fun sectionLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(textTertiary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(textPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        paint.isFakeBoldText = true
    }

    private fun bodyText(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(textSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setLineSpacing(dp(3).toFloat(), 1f)
        setPadding(0, dp(6), 0, 0)
    }

    private fun infoRow(label: String, value: String): View = infoRowValue(label, value).first

    private fun schemeRowValue(label: String, value: String): Pair<View, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(14) })
        val valueView = TextView(this).apply {
            text = value
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.END
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        row.addView(valueView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row to valueView
    }

    private data class NetUi(val online: Boolean, val label: String)

    private fun currentNetworkState(): NetUi = runCatching {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return NetUi(false, "未联网")
        val network = cm.activeNetwork ?: return NetUi(false, "未联网")
        val cap = cm.getNetworkCapabilities(network) ?: return NetUi(false, "未联网")
        if (!cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return NetUi(false, "未联网")
        val kinds = ArrayList<String>()
        if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) kinds.add("Wi-Fi")
        if (cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) kinds.add("移动网络")
        if (cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) kinds.add("有线网络")
        if (cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) kinds.add("VPN")
        NetUi(true, if (kinds.isEmpty()) "已联网" else "已联网 · ${kinds.joinToString("/")}")
    }.getOrDefault(NetUi(false, "未联网"))

    private fun refreshSchemeUi(
        net: NetUi,
        modelReady: Boolean,
        sherpaReady: Boolean,
        ws: WakeService.WakeUi,
        loginBlocked: Boolean
    ) {
        netSchemeValue.text = net.label
        netSchemeValue.setTextColor(if (net.online) accent else warning)

        detectorStatus?.text = WakeProvider.status()
        wakeSchemeValue.text = when (ws.phase) {
            WakeService.WakePhase.READY -> WakeProvider.status()
            WakeService.WakePhase.AUTH_FAILED -> "离线唤醒启动失败"
            WakeService.WakePhase.STARTING -> "正在加载离线模型"
            WakeService.WakePhase.STOPPED -> "未启动"
        }

        val activeAsr = ListenService.activeAsrService()
        asrSchemeValue.text = when (activeAsr) {
            VoiceBridge.ASR_CLOUD_XFYUN -> "自建云端听写（正在识别）"
            VoiceBridge.ASR_LOCAL_SHERPA -> "Sherpa 流式 Zipformer（正在识别）"
            VoiceBridge.ASR_LOCAL_VOSK -> "Vosk 中文模型（正在识别）"
            else -> {
                val cloudAvailable = RelayIat.available(this)
                val localFallback = when {
                    sherpaReady -> "Sherpa 流式 Zipformer"
                    modelReady -> "Vosk 中文模型"
                    else -> ""
                }
                when {
                    cloudAvailable && localFallback.isNotEmpty() ->
                        "自建云端听写（本地 $localFallback 兜底）"
                    cloudAvailable -> "自建云端听写"
                    sherpaReady -> "Sherpa 流式 Zipformer（本地）"
                    modelReady -> "Vosk 中文模型（本地）"
                    else -> "内置模型尚未就绪"
                }
            }
        }

        aecSchemeValue.text = SherpaWake.activeAec()

        val cloudTts = net.online && !loginBlocked && VoiceServerConfig.serverBase(this).isNotBlank()
        ttsSchemeValue.text = if (cloudTts) "云端动态合成（预录兜底）" else "本地预录提示音"

    }

    private fun refreshCloudStatusUi(blocked: Boolean, online: Boolean) {
        if (blocked) {
            val sig = "blocked"
            if (sig == lastCloudRenderSig) return
            lastCloudRenderSig = sig
            cloudServicesBox.removeAllViews()
            cloudServicesBox.addView(bodyText("尚未启用云端语音，本地唤醒和指令仍可使用。"))
            cloudUsageText.visibility = View.GONE
            return
        }
        if (!online) {
            val sig = "offline"
            if (sig == lastCloudRenderSig) return
            lastCloudRenderSig = sig
            cloudServicesBox.removeAllViews()
            cloudServicesBox.addView(bodyText("未联网，暂时无法查询云端服务状态。"))
            cloudUsageText.visibility = View.GONE
            return
        }
        val force = lastCloudRenderSig == "blocked" || lastCloudRenderSig == "offline"
        if (VoiceCloudStatus.cached() == null && lastCloudRenderSig != "loading") {
            lastCloudRenderSig = "loading"
            cloudServicesBox.removeAllViews()
            cloudServicesBox.addView(bodyText("正在查询云端服务状态…"))
            cloudUsageText.visibility = View.GONE
        }
        VoiceCloudStatus.refresh(applicationContext, force = force) { snap ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) renderCloudStatus(snap)
            }
        }
    }

    private fun renderCloudStatus(snap: VoiceCloudStatus.Snapshot) {
        val sig = buildString {
            append(snap.loaded).append('|').append(snap.error).append('|').append(snap.usageLine)
            snap.services.forEach { append('|').append(it.key).append(':').append(it.state).append(':').append(it.message).append(':').append(it.hint) }
        }
        if (sig == lastCloudRenderSig && cloudServicesBox.childCount > 0) return
        lastCloudRenderSig = sig
        cloudServicesBox.removeAllViews()
        cloudUsageText.visibility = View.GONE
        if (!snap.loaded) {
            cloudServicesBox.addView(TextView(this).apply {
                text = snap.error.ifBlank { "暂时无法获取云端服务状态" }
                setTextColor(warning)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(8), 0, dp(4))
            })
            return
        }
        if (snap.services.isEmpty()) {
            cloudServicesBox.addView(bodyText("云端未返回服务状态，请检查服务端版本。"))
            return
        }
        snap.services.forEachIndexed { idx, svc ->
            if (idx > 0) cloudServicesBox.addView(divider())
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(9), 0, dp(4))
            }
            row.addView(TextView(this).apply {
                text = svc.provider
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            })
            row.addView(TextView(this).apply {
                text = svc.stateLabel
                setTextColor(when {
                    svc.isIssue -> warning
                    svc.state == "ok" -> accent
                    else -> textTertiary
                })
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                paint.isFakeBoldText = svc.isIssue || svc.state == "ok"
            })
            cloudServicesBox.addView(row)
            if (svc.state != "ok") {
                val detail = buildString {
                    append(svc.message.ifBlank { if (svc.state == "unknown") "尚未检测，首次使用后更新" else "状态异常" })
                    if (svc.isIssue && svc.hint.isNotBlank()) append("\n处理：").append(svc.hint)
                }
                cloudServicesBox.addView(TextView(this).apply {
                    text = detail
                    setTextColor(if (svc.isIssue) warning else textTertiary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(0, 0, 0, dp(6))
                })
            }
        }
        if (snap.usageLine.isNotBlank()) {
            cloudUsageText.text = "今日账号额度：${snap.usageLine}"
            cloudUsageText.visibility = View.VISIBLE
        }
    }

    private fun infoRowValue(label: String, value: String): Pair<View, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valueView = TextView(this).apply {
            text = value
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.END
        }
        row.addView(valueView)
        return row to valueView
    }

    private fun styledSwitch(initial: Boolean, onToggle: (Boolean) -> Unit): Switch = Switch(this).apply {
        showText = false
        isChecked = initial
        thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Color.WHITE, switchOffThumb)
        )
        trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accent2, switchOffTrack)
        )
        setOnCheckedChangeListener { _, checked -> onToggle(checked) }
    }

    private fun buildSwitchRow(
        title: String,
        desc: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ): SwitchRowUi {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ripple(rounded(surface2, 14, strokeColor), rippleColor)
            setPadding(dp(14), dp(10), dp(10), dp(10))
            isClickable = true
            isFocusable = true
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        texts.addView(TextView(this).apply {
            text = title
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        })
        val descView = TextView(this).apply {
            text = desc
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(3), dp(10), 0)
        }
        texts.addView(descView)
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = styledSwitch(checked, onToggle)
        row.addView(sw)
        row.setOnClickListener { if (sw.isEnabled) sw.toggle() }
        return SwitchRowUi(row, descView, sw)
    }

    private fun smallButton(text: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            paint.isFakeBoldText = true
            styleSmallButton(this, primary)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun styleSmallButton(btn: TextView, primary: Boolean) {
        if (primary) {
            btn.setTextColor(onAccent)
            btn.background = ripple(primaryButtonBg(), rippleColor)
        } else {
            btn.setTextColor(accent)
            btn.background = ripple(rounded(accentSoft, 12, accentLine), rippleColor)
        }
    }

    private fun buildAecRow(
        title: String,
        desc: String,
        selected: Boolean,
        onClick: () -> Unit
    ): Pair<LinearLayout, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        texts.addView(TextView(this).apply {
            text = title
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        })
        texts.addView(TextView(this).apply {
            text = desc
            setTextColor(textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), dp(10), 0)
        })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val badge = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        row.addView(badge)
        styleAecRow(row, badge, selected)
        return row to badge
    }

    // ---------------------------------------------------------------- 交互与刷新

    private fun refresh() {
        if (currentPage == pageEngine) refreshModels()
        val word = VoiceBridge.wakeWord(this)
        val modelReady = VoiceEngine.isModelReady(this)
        val sherpaReady = SherpaAsr.isModelReady(this)
        val blocked = VoiceServerConfig.loginBlockedMessage(this)
        if (blocked != null) {
            cloudNotice.visibility = View.VISIBLE
            cloudNotice.text = "$blocked\n离线唤醒、中文听写与本地指令无需登录。已配置的服务按服务器要求验证身份。"
        } else {
            cloudNotice.visibility = View.GONE
        }
        val ws = WakeService.currentUi()
        val netUi = currentNetworkState()
        refreshSchemeUi(
            net = netUi,
            modelReady = modelReady,
            sherpaReady = sherpaReady,
            ws = ws,
            loginBlocked = blocked != null
        )
        refreshCloudStatusUi(blocked != null, netUi.online)
        engineMainValue?.text = wakeSchemeValue.text
        engineLocalValue?.text = when {
            sherpaReady -> if (modelReady) "Sherpa 流式 Zipformer（Vosk 兜底）" else "Sherpa 流式 Zipformer"
            modelReady -> "Vosk 中文模型（Sherpa 待恢复）"
            else -> "未安装"
        }
        when {
            !hasMic() -> {
                statusTitle.text = "需要麦克风权限"
                statusDesc.text = "授予录音权限后才能离线收音与识别"
                setStatusPill("缺少权限", warning)
                showAction("授予麦克风权限")
            }
            ModelDownloader.preparing != null -> {
                statusTitle.text = ModelDownloader.preparing
                statusDesc.text = "首次使用会自动准备离线识别，无需联网。"
                setStatusPill("准备中", warning)
                actionBtn.visibility = View.GONE
            }
            !modelReady && !sherpaReady -> {
                statusTitle.text = "离线模型未就绪"
                statusDesc.text = ModelDownloader.lastError ?: "请点下方按钮从安装包恢复。"
                setStatusPill("需恢复", warning)
                showAction(if (ModelDownloader.bundled(this)) "恢复内置模型" else "管理离线模型")
            }
            else -> {
                when (ws.phase) {
                    WakeService.WakePhase.AUTH_FAILED -> {
                        statusTitle.text = "唤醒引擎暂不可用"
                        statusDesc.text = ws.detail.ifBlank { "请检查唤醒词和麦克风权限。" }
                        setStatusPill("初始化失败", warning)
                        showAction("重试唤醒")
                    }
                    WakeService.WakePhase.STARTING -> {
                        statusTitle.text = "唤醒引擎准备中"
                        statusDesc.text = "正在加载本地唤醒模型。"
                        setStatusPill("准备中", warning)
                        actionBtn.visibility = View.GONE
                    }
                    WakeService.WakePhase.STOPPED -> {
                        statusTitle.text = "语音服务未启动"
                        statusDesc.text = "亮屏后桌面会自动拉起常驻唤醒；也可以点下面按钮立即启动。"
                        setStatusPill("未启动", warning)
                        showAction("启动语音助手")
                    }
                    else -> {
                        statusTitle.text = "说「$word」唤醒我"
                        statusDesc.text = "亮屏时唤醒后，直接说出目的地，或告诉我想做什么。"
                        setStatusPill("待命就绪", accent)
                        if (!sherpaReady) {
                            showAction(if (ModelDownloader.bundled(this)) "恢复内置 Sherpa 模型" else "管理离线模型")
                        } else if (!hasStorage()) {
                            showAction("授予文件权限（放歌降噪用）")
                        } else {
                            actionBtn.visibility = View.GONE
                        }
                    }
                }
            }
        }
    }

    private fun showAction(label: String) {
        actionBtn.text = label
        actionBtn.visibility = View.VISIBLE
        actionBtn.isEnabled = true
        actionBtn.alpha = 1f
    }

    private fun refreshWakeUi() {
        val word = VoiceBridge.wakeWord(this)
        wakeCurrentLabel.text = "当前：$word"
        candidateChips.forEach { (candidate, chip) ->
            val active = candidate == word
            chip.background = ripple(
                rounded(
                    if (active) accentSoft else surface2,
                    12,
                    if (active) accentLine else strokeColor
                ),
                rippleColor
            )
            chip.setTextColor(if (active) accent else textSecondary)
            chip.paint.isFakeBoldText = active
        }
        wakeTip.text = if (word in wakeCandidates) {
            "点候选词立即切换；换词后引擎重载，旧词立刻失效。"
        } else {
            "当前使用自定义唤醒词；点候选词可快速切回常用词。"
        }
    }

    private fun applyWakeWord(raw: String) {
        val w = raw.trim()
        if (w.length < 2 || w.length > 6) {
            Toast.makeText(this, "唤醒词需要 2～6 个字", Toast.LENGTH_SHORT).show()
            return
        }
        val saved = VoiceBridge.setWakeWord(this, w)
        wakeInput.setText(saved)
        wakeInput.setSelection(saved.length)
        val applied = if (WakeService.isAlive()) VoiceBridge.reloadWake(this) else false
        refresh()
        refreshWakeUi()
        PluginReport.standby(this, saved)
        Toast.makeText(
            this,
            if (applied) "已切到「$saved」，旧词立即失效"
            else "已保存「$saved」，下次唤醒监听启动后生效",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun selectAecEngine(target: String) {
        val safeTarget = if (VoiceNative.unisound) target else VoiceBridge.AEC_SPEEX
        val current = VoiceBridge.aecEngine(this)
        if (current == safeTarget) return
        val actual = VoiceBridge.setAecEngine(this, safeTarget)
        styleAecRow(aecSpeexRow, aecSpeexBadge, actual != VoiceBridge.AEC_UNISOUND)
        aecUnisoundRow?.let { row ->
            aecUnisoundBadge?.let { badge -> styleAecRow(row, badge, actual == VoiceBridge.AEC_UNISOUND) }
        }
        val ok = VoiceBridge.reloadWake(this)
        aecHint.text = aecEngineHint(actual)
        val label = if (actual == VoiceBridge.AEC_UNISOUND) "云知声 AEC" else "SpeexDSP"
        Toast.makeText(
            this,
            if (ok) "已切换到 $label" else "已保存，下次亮屏后生效",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun setStatusPill(text: String, color: Int) {
        statusPillText.text = text
        statusPillText.setTextColor(color)
        statusDot.background = oval(color)
    }

    private fun styleAecRow(row: LinearLayout, badge: TextView, selected: Boolean) {
        row.background = ripple(
            rounded(
                if (selected) accentSoft else surface2,
                12,
                if (selected) accentLine else strokeColor
            ),
            rippleColor
        )
        badge.text = if (selected) "当前" else "切换"
        badge.setTextColor(if (selected) accent else textSecondary)
        badge.background = rounded(
            if (selected) accentSoft else neutralBadge,
            8
        )
    }

    // ---------------------------------------------------------------- 系统语音控制

    private fun beginSystemVoiceBusy(message: String): Int {
        sysBusy = true
        sysApplying = true
        val seq = ++sysSeq
        sysGrantRootBtn.isEnabled = false
        sysRefreshBtn.isEnabled = false
        sysOpenSetupBtn.isEnabled = false
        sysApkSwitch.isEnabled = false
        sysWakeCtrlSwitch.isEnabled = false
        sysApkRow.alpha = 0.55f
        sysWakeCtrlRow.alpha = 0.55f
        sysStateDesc.text = message
        sysApplying = false
        return seq
    }

    private fun refreshSystemVoiceAsync(forceRootCheck: Boolean) {
        if (!systemVoiceAvailable || sysBusy) return
        val seq = beginSystemVoiceBusy(
            if (forceRootCheck) "正在检测 Root 与系统语音状态…" else "读取车机系统语音状态…"
        )
        sysApplying = true
        sysStateText.text = "正在检测系统语音…"
        sysApplying = false
        val app = applicationContext
        Thread({
            val st = SystemVoiceController.readState(app, forceRootCheck)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (seq != sysSeq) return@runOnUiThread
                sysBusy = false
                applySystemVoiceState(st)
            }
        }, "system-voice-read").start()
    }

    private fun requestRootPermissionFromUi() {
        if (rootBusy || sysBusy) return
        rootBusy = true
        val app = applicationContext
        val seq = if (systemVoiceAvailable) {
            beginSystemVoiceBusy("正在申请 Root 权限…")
        } else {
            0
        }
        updateRootUi()
        Toast.makeText(this, "正在申请 Root 权限…", Toast.LENGTH_SHORT).show()
        Thread({
            val res = SystemVoiceController.requestRootPermission(app)
            val st = if (systemVoiceAvailable) SystemVoiceController.readState(app, false) else null
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                rootBusy = false
                if (st != null && seq == sysSeq) {
                    sysBusy = false
                    applySystemVoiceState(st)
                }
                updateRootUi()
                if (res.granted) {
                    Toast.makeText(this, "已获得 Root 权限", Toast.LENGTH_SHORT).show()
                } else {
                    // 本机车机的 Magisk 不会弹框，直接拒绝陌生 UID：
                    // 给出明确的手动授权路径，并支持一键打开 Magisk 超级用户页
                    RootAccess.showManualGrantGuide(
                        this,
                        appLabel = "语音助手",
                        detail = res.message
                    )
                }
            }
        }, "root-request").start()
    }

    /** 从 Magisk 返回后静默复检，不再次弹导引框，只给结果提示 */
    private fun verifyRootAfterManualGrant() {
        if (rootBusy || sysBusy) return
        rootBusy = true
        val app = applicationContext
        val seq = if (systemVoiceAvailable) {
            beginSystemVoiceBusy("正在检测 Root 授权…")
        } else {
            0
        }
        updateRootUi()
        Thread({
            val res = SystemVoiceController.requestRootPermission(app, 10L)
            val st = if (systemVoiceAvailable) SystemVoiceController.readState(app, false) else null
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                rootBusy = false
                if (st != null && seq == sysSeq) {
                    sysBusy = false
                    applySystemVoiceState(st)
                }
                updateRootUi()
                Toast.makeText(
                    this,
                    if (res.granted) "已获得 Root 权限" else "尚未在 Magisk 中授权本应用",
                    Toast.LENGTH_LONG
                ).show()
            }
        }, "root-verify").start()
    }

    private fun updateRootUi() {
        val granted = SystemVoiceController.cachedRootState(this)
        if (::rootStateText.isInitialized) {
            rootStateText.text = if (granted) "已授权" else "未获取"
            rootStateText.setTextColor(if (granted) accent else warning)
            rootDescText.text = if (granted) {
                "已获得 Root 权限：可以管理预装系统语音 APK 与免唤醒控制；其他语音功能不需要 Root。"
            } else {
                "用于管理车机预装的系统语音 APK 与免唤醒控制；其他语音功能不需要 Root。本机需在 Magisk → 超级用户中授权本应用（com.shanoye.voice），点下方按钮会给出引导。"
            }
            rootGrantBtn.text = when {
                rootBusy -> "正在申请 Root 权限…"
                granted -> "重新检测 Root 权限"
                else -> "获取 Root 权限"
            }
            rootGrantBtn.isEnabled = !rootBusy && !sysBusy
            rootGrantBtn.alpha = if (rootGrantBtn.isEnabled) 1f else 0.55f
            styleSmallButton(rootGrantBtn, primary = !rootBusy)
        }
        if (systemVoiceAvailable && ::sysGrantRootBtn.isInitialized) {
            sysGrantRootBtn.text = if (rootBusy) "正在申请…" else "获取 Root 权限"
            sysGrantRootBtn.isEnabled = !rootBusy && !sysBusy
            sysGrantRootBtn.alpha = if (sysGrantRootBtn.isEnabled) 1f else 0.55f
        }
    }

    private fun applySystemVoiceState(st: SystemVoiceController.State) {
        sysApplying = true
        try {
            sysStateText.text = when {
                !st.installed -> "未检测到系统语音"
                st.enabled -> "系统语音已启用"
                else -> "系统语音已停用"
            }
            sysStateDesc.text = when {
                !st.installed -> "此设备没有预装 com.syu.voice，控制项不可用"
                !st.hasRoot -> "已检测到 com.syu.voice；需要 Root 权限才能读取和修改它的开关"
                st.enabled && st.wakeCtrl == true -> "系统语音正在运行，免唤醒控制命令已开启"
                st.enabled && st.wakeCtrl == false -> "系统语音正在运行，免唤醒控制命令已关闭"
                st.enabled -> "系统语音正在运行"
                else -> "已停用，系统自带语音、唤醒词和免唤醒指令都不会响应"
            }
            if (st.error != null) {
                sysRootNotice.visibility = View.VISIBLE
                sysRootNotice.text = if (!st.hasRoot) {
                    "${st.error}\n点击「获取 Root 权限」；若没有弹出授权框，会引导打开 Magisk → 超级用户，点左上角「+」勾选本应用，返回后自动复检。"
                } else {
                    "${st.error}\n可点“重新检测”，或打开系统语音自带设置手动调整。"
                }
            } else {
                sysRootNotice.visibility = View.GONE
            }

            sysApkSwitch.isChecked = st.enabled
            sysApkSwitch.isEnabled = st.installed && st.hasRoot && !sysBusy
            sysApkRow.alpha = if (sysApkSwitch.isEnabled) 1f else 0.55f
            sysApkDesc.text = when {
                !st.installed -> "未检测到 com.syu.voice"
                !st.hasRoot -> "需要 Root 权限才能切换系统语音 APK"
                st.enabled -> "关闭后系统自带语音、唤醒词和免唤醒指令全部停止"
                else -> "开启后恢复车机自带的语音助手"
            }

            val wakeCtrlAvailable =
                st.installed && st.enabled && st.hasRoot && st.wakeCtrl != null && !sysBusy
            sysWakeCtrlSwitch.isChecked = st.wakeCtrl == true
            sysWakeCtrlSwitch.isEnabled = wakeCtrlAvailable
            sysWakeCtrlRow.alpha = if (wakeCtrlAvailable) 1f else 0.55f
            sysWakeCtrlDesc.text = when {
                !st.installed -> "未检测到系统语音 APK"
                !st.enabled -> "先启用系统语音 APK 后才能修改免唤醒控制"
                !st.hasRoot -> "需要 Root 权限"
                st.wakeCtrl == true -> "已开启：按当前界面直接说媒体、桌面和全景指令，无需唤醒词"
                st.wakeCtrl == false -> "已关闭：需要先说系统唤醒词（如“你好小芳”）才会执行指令"
                else -> "未读取到免唤醒开关"
            }

            val showGrantRoot = st.installed && !st.hasRoot
            val showOpenSetup = st.installed && st.hasRoot
            sysGrantRootBtn.visibility = if (showGrantRoot) View.VISIBLE else View.GONE
            sysOpenSetupBtn.visibility = if (showOpenSetup) View.VISIBLE else View.GONE
            sysRefreshBtn.visibility = if (st.installed) View.VISIBLE else View.GONE
            styleSmallButton(sysRefreshBtn, primary = st.hasRoot)

            sysGrantRootBtn.isEnabled = showGrantRoot && !sysBusy && !rootBusy
            sysGrantRootBtn.alpha = if (sysGrantRootBtn.isEnabled) 1f else 0.55f
            sysOpenSetupBtn.isEnabled = showOpenSetup && st.enabled && !sysBusy && !rootBusy
            sysOpenSetupBtn.alpha = if (sysOpenSetupBtn.isEnabled) 1f else 0.5f
            sysRefreshBtn.isEnabled = st.installed && !sysBusy && !rootBusy
            sysRefreshBtn.alpha = if (sysRefreshBtn.isEnabled) 1f else 0.5f
            updateRootUi()
        } finally {
            sysApplying = false
        }
    }

    private fun applySystemVoicePackage(enable: Boolean) {
        if (sysBusy) return
        val seq = beginSystemVoiceBusy(if (enable) "正在启用系统语音…" else "正在停用系统语音…")
        val app = applicationContext
        Thread({
            val res = SystemVoiceController.setPackageEnabled(app, enable)
            val st = SystemVoiceController.readState(app, false)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (seq != sysSeq) return@runOnUiThread
                sysBusy = false
                Toast.makeText(
                    this,
                    if (res.ok) (if (enable) "系统语音已启用" else "系统语音已停用")
                    else (res.message ?: "操作失败"),
                    Toast.LENGTH_SHORT
                ).show()
                applySystemVoiceState(st)
            }
        }, "system-voice-package").start()
    }

    private fun applySystemVoiceWakeCtrl(enable: Boolean) {
        if (sysBusy) return
        val seq = beginSystemVoiceBusy(if (enable) "正在开启免唤醒控制命令…" else "正在关闭免唤醒控制命令…")
        val app = applicationContext
        Thread({
            val res = SystemVoiceController.setWakeCtrl(app, enable)
            val st = SystemVoiceController.readState(app, false)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (seq != sysSeq) return@runOnUiThread
                sysBusy = false
                Toast.makeText(
                    this,
                    if (res.ok) (if (enable) "免唤醒控制命令已开启" else "免唤醒控制命令已关闭")
                    else (res.message ?: "操作失败"),
                    Toast.LENGTH_SHORT
                ).show()
                applySystemVoiceState(st)
            }
        }, "system-voice-wake-ctrl").start()
    }

    // ---------------------------------------------------------------- 权限与模型

    private fun duckTextFor(p: Int): String {
        val remain = (20f * (1f - p / 100f)).coerceAtLeast(0.5f)
        val remainStr = if (remain >= 10f) "%.0f%%".format(remain) else "%.1f%%".format(remain)
        return "再压低 $p%（约剩 $remainStr）"
    }

    private fun duckHintFor(p: Int): String {
        val db = VoiceBridge.extraDuckDb(p)
        return "系统先把音乐压到约 20%%，这里再压 %.1f dB 用于开麦识别；不影响提示音和回复播报，会话结束后恢复".format(db)
    }

    private fun aecEngineHint(engine: String): String =
        if (!VoiceNative.unisound) {
            if (com.example.carshared.LocalExtensions.installed(this, com.example.carshared.LocalExtensions.Module.VOICE))
                "当前使用 SpeexDSP。云知声扩展需要 ARM32 语音包及系统支持。"
            else ""
        } else if (engine == VoiceBridge.AEC_UNISOUND) {
            "已选择云知声扩展，用于双声道唤醒和插话。扩展不可用时回退到 SpeexDSP。"
        } else {
            "当前：SpeexDSP（开源默认）；云知声方案失败时也会自动回退到这里"
        }

    private fun hasMic(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * 放歌时 AEC 的参考要读 U 盘上的歌曲文件。
     *
     * 没有它只是“放歌时降噪变弱”，唤醒本身照常，所以不拿它当硬门槛，
     * 只在这页提示一次、允许补授。
     */
    private fun hasStorage(): Boolean {
        val p = if (android.os.Build.VERSION.SDK_INT >= 33)
            "android.permission.READ_MEDIA_AUDIO"
        else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    }

    private fun onAction() {
        when {
            !hasMic() -> requestPerms()
            !VoiceEngine.isModelReady(this) && !SherpaAsr.isModelReady(this) ->
                restoreModels()
            !SherpaAsr.isModelReady(this) && WakeService.currentUi().phase == WakeService.WakePhase.READY -> restoreModels()
            WakeService.currentUi().phase != WakeService.WakePhase.READY -> retryWakeService()
            !hasStorage() -> requestPerms()
        }
    }

    private fun retryWakeService() {
        runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, WakeService::class.java).setAction(WakeService.ACTION_RETRY)
            )
            Toast.makeText(this, "正在重新初始化唤醒引擎…", Toast.LENGTH_SHORT).show()
            uiHandler.postDelayed({ if (!isFinishing) refresh() }, 800L)
        }.onFailure {
            Toast.makeText(this, "启动语音服务失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
        }
    }

    /** 缺哪个补哪个：麦克风是硬门槛，文件权限只影响放歌时的降噪参考 */
    private fun requestPerms() {
        val list = ArrayList<String>()
        if (!hasMic()) list.add(Manifest.permission.RECORD_AUDIO)
        else if (!hasStorage()) {
            list.add(
                if (android.os.Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_AUDIO"
                else Manifest.permission.READ_EXTERNAL_STORAGE
            )
        }
        if (list.isEmpty()) return
        ActivityCompat.requestPermissions(this, list.toTypedArray(), reqMic)
    }

    private var modelSummary: TextView? = null

    private var voskButton: TextView? = null
    private var checkModelsButton: TextView? = null
    private var modelBar: android.widget.ProgressBar? = null
    private var pauseModelButton: TextView? = null
    private var cancelModelButton: TextView? = null
    private var restoreModelButton: TextView? = null
    private var importModelButton: TextView? = null

    private fun refreshModels() {
        modelSummary?.text = ModelDownloader.summary(this)
        val busy = ModelDownloader.downloading
        val online = ModelDownloader.transfer != null
        val paused = ModelDownloader.resumable != null
        voskButton?.visibility = if (!VoiceEngine.isModelReady(this) && !online && !paused) View.VISIBLE else View.GONE
        val controls = if (ModelDownloader.fetching || paused) View.VISIBLE else View.GONE
        modelBar?.visibility = controls
        modelBar?.progress = ModelDownloader.progress
        pauseModelButton?.visibility = controls
        pauseModelButton?.text = if (paused) "继续下载" else "暂停下载"
        cancelModelButton?.visibility = controls
        restoreModelButton?.visibility = if (ModelDownloader.bundled(this)) View.VISIBLE else View.GONE
        for (btn in listOfNotNull(voskButton, checkModelsButton, importModelButton, restoreModelButton)) {
            btn.isEnabled = !busy && !paused
            btn.alpha = if (busy || paused) 0.55f else 1f
        }
    }

    private fun confirmModel(title: String, message: String, accept: () -> Unit) {
        android.app.AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton("取消", null)
            .setPositiveButton("下载并安装") { _, _ -> accept(); refreshModels() }
            .show()
    }

    private fun checkModels() {
        ModelDownloader.checkUpdates(applicationContext) { releases, message ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshModels()
                if (releases.isEmpty()) { modelResult(message); return@runOnUiThread }
                val names = releases.map { it.key + " r" + it.revision + " · " +
                    String.format(java.util.Locale.ROOT, "%.1f MiB", it.size / 1048576.0) }.toTypedArray()
                android.app.AlertDialog.Builder(this).setTitle(message)
                    .setItems(names) { _, which ->
                        confirmModel("更新 " + names[which], "仅更新所选模型。下载或校验失败会保留当前版本。") {
                            ModelDownloader.download(applicationContext, releases[which], ::modelResult)
                        }
                    }.setNegativeButton("取消", null).show()
            }
        }
        refreshModels()
    }

    private fun modelResult(msg: String) {
        runOnUiThread {
            if (isDestroyed || isFinishing) return@runOnUiThread
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            refresh()
        }
    }

    private fun pickLocalModel() {
        for (action in listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT)) {
            val picker = Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            if (runCatching { startActivityForResult(picker, 8231) }.isSuccess) return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("这台车机没有文件选择器")
            .setMessage("可在语音方案页下载 Vosk，或安装相同版本的语音完整包以恢复 Sherpa。")
            .setNegativeButton("关闭", null)
            .setPositiveButton("恢复内置模型") { _, _ -> restoreModels(force = true) }
            .show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 8231 && resultCode == RESULT_OK) data?.data?.let {
            modelSummary?.text = "校验离线包并安装中…"
            ModelDownloader.importZip(applicationContext, it, ::modelResult)
        }
    }

    private fun restoreModels(force: Boolean = false) {
        if (!ModelDownloader.bundled(this)) {
            showPage(pageEngine)
            Toast.makeText(this, "请检查模型更新、导入模型 ZIP，或覆盖安装语音完整包", Toast.LENGTH_LONG).show()
            return
        }
        ModelDownloader.installBundled(applicationContext, force, ::modelResult)
        refresh()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == reqMic) {
            if (Manifest.permission.RECORD_AUDIO in permissions && !hasMic()) {
                Toast.makeText(this, "需要麦克风权限才能识别", Toast.LENGTH_SHORT).show()
            }
            refresh()
        }
    }

    // ---------------------------------------------------------------- 绘制与尺寸工具

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(cardColor, 18, strokeColor)
        setPadding(dp(18), dp(14), dp(18), dp(14))
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(dividerColor)
    }.also {
        it.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
        ).apply { topMargin = dp(14); bottomMargin = dp(14) }
    }

    private fun rounded(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(dp(1).coerceAtLeast(1), stroke)
        }

    private fun oval(fill: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
    }

    private fun primaryButtonBg(): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(accent, accent2)
        ).apply {
            cornerRadius = dp(14).toFloat()
        }

    private fun ripple(content: Drawable, rippleColor: Int): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)

    companion object {
        private const val KEY_CURRENT_PAGE = "voice_current_page"
    }
}
