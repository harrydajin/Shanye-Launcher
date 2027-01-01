package com.example.carlauncher

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.carlauncher.data.AppRepository
import com.example.carlauncher.data.AppPanes
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.data.RunningApps
import com.example.carlauncher.data.WeatherRepo
import androidx.lifecycle.repeatOnLifecycle
import com.example.carlauncher.theme.CarTheme
import com.example.carlauncher.theme.BackdropKind
import com.example.carlauncher.theme.bgBrush
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.ThemeMode
import com.example.carlauncher.theme.ThemePrefs
import com.example.carlauncher.theme.ThemeSignal
import com.example.carlauncher.theme.themeLayout
import com.example.carlauncher.theme.themeSpec
import com.example.carlauncher.music.MusicEngine
import com.example.carlauncher.net.AppEndpoints
import com.example.carlauncher.ui.AppDrawerScreen
import com.example.carlauncher.ui.AppPaneHost
import com.example.carlauncher.ui.HomeDashboard
import com.example.carlauncher.ui.PaneState
import com.example.carlauncher.ui.MusicScreen
import com.example.carlauncher.ui.SettingsScreen
import com.example.carlauncher.ui.RootEnhancementNoticeDialog
import com.example.carlauncher.ui.ServiceOnboardingDialog
import com.example.carlauncher.ui.FontSignal
import com.example.carlauncher.ui.DockSignal
import com.example.carlauncher.ui.VirtualSplitActivity
import com.example.carlauncher.ui.WidgetScreen
import com.example.carlauncher.ui.NavHomeScreen
import com.example.carlauncher.ui.anim.Motion
import com.example.carlauncher.ui.components.Dock
import com.example.carlauncher.ui.components.DockBar
import com.example.carlauncher.ui.components.DockTab
import com.example.carlauncher.ui.components.RunningChip
import com.example.carlauncher.ui.components.SkyBackdrop
import com.example.carlauncher.ui.components.StatusBar
import com.example.carlauncher.ui.components.WallpaperLayer
import com.example.carlauncher.util.NotifAccess
import com.example.carlauncher.service.MusicPanel
import com.example.carlauncher.util.RootSplit
import com.example.carlauncher.util.SplitScreen
import com.example.carlauncher.util.findActivity

// WIDGETS 是首页左侧那一页，专门放系统小部件（原厂桌面叫"负一屏"）
enum class Page { WIDGETS, HOME, MUSIC, APPS, SETTINGS }

class MainActivity : ComponentActivity() {

    /**
     * 当前页。提到 Activity 一级，好让 onNewIntent 也能直接把界面切过去 ——
     * 从分屏选择器点"车机桌面"时就是走这条路落到音乐页的。
     */
    companion object {
        const val EXTRA_PAGE = "page"
        const val PAGE_MUSIC = "music"
    }

    private val currentPage = mutableStateOf(Page.HOME)

    /** 首次安装的 Root 说明弹窗（一次性，见 RootEnhancementNoticeDialog） */
    internal val rootNoticeVisible = mutableStateOf(false)
    private val foreground = mutableStateOf(false)
    /** 首次启动的服务接入向导（一次性，见 ServiceOnboardingDialog） */
    internal val serviceOnboardingVisible = mutableStateOf(false)

    internal fun scheduleServiceOnboarding(delayMs: Long = 600L) {
        if (AppEndpoints.serviceOnboardingDone(this) || serviceOnboardingVisible.value) return
        window.decorView.postDelayed({
            if (!isFinishing && !isDestroyed && !serviceOnboardingVisible.value &&
                !rootNoticeVisible.value && AppEndpoints.shouldShowServiceOnboarding(this)
            ) {
                serviceOnboardingVisible.value = true
            }
        }, delayMs)
    }

    private fun scheduleRootNotice(delayMs: Long = 900L) {
        if (Prefs.rootNoticeShown(this)) {
            scheduleServiceOnboarding(delayMs)
            return
        }
        if (rootNoticeVisible.value) return
        window.decorView.postDelayed({
            if (!isFinishing && !isDestroyed && !Prefs.rootNoticeShown(this) && !rootNoticeVisible.value) {
                rootNoticeVisible.value = true
            }
        }, delayMs)
    }

    /** 主页上连按返回的次数 / 上一次按下的时刻（见 onCreate 里的返回键回调） */
    private var homeBackCount = 0
    private var homeBackAt = 0L

    /**
     * 桌面自己画的一句轻提示，空串 = 不显示。
     *
     * 不用系统 Toast：这台车机的 ROM 把 Toast 吞了（实测按了没有东西出现），
     * 而且 Toast 位置在屏幕最底下，正好压在 Dock 上。
     */
    internal val homeHint = mutableStateOf("")

    /** 容器是否放大铺满整屏（见 CarRootV2 里 paneZoomState 的说明） */
    internal val paneZoomState = mutableStateOf(false)

    /**
     * 按下车机原生「主页」键的计数。
     *
     * 桌面是系统主屏、launchMode=singleTask：按 HOME 时系统把这一份叫回前台，
     * 不会再建一个实例，只走 onNewIntent。这里把"按了 Home"记成一个自增信号，
     * 页面骨架收到就执行 goHome() —— 不管当时停在音乐页、应用页还是小部件页，
     * 都回首页，并把容器摆回格子。
     */
    internal val homeHits = mutableStateOf(0)

    internal fun showHomePage() {
        currentPage.value = Page.HOME
        homeHits.value++
    }

    internal var settledPage: Page? = null

    internal fun showLauncherPage(target: Page) {
        if (target == Page.HOME) showHomePage() else currentPage.value = target
    }

    internal fun isPageInFront(target: Page): Boolean =
        currentPage.value == target && settledPage == target && AppPanes.desktopVisible && hasWindowFocus()

    /** CLOSE_SYSTEM_DIALOGS 接收器（见 registerHomeKey） */
    private var homeKeyRx: android.content.BroadcastReceiver? = null
    private var timeRx: android.content.BroadcastReceiver? = null

    /** 冷启动自动恢复容器应用的尝试次数（开机时第一次经常赶不上，兜第二次） */
    private var restoreAttempts = 0

    /**
     * 容器应用正在主屏全屏时，把它搬回容器屏。
     *
     * 搬的是同一个 task：桌面退到后台、或者用户按 HOME 回来，容器里看到的
     * 还是刚才那一屏（导航还在导航、搜索页还在搜索页），既没有第二个实例，
     * 也不会停在最后一帧。
     */
    internal fun paneBackNow() {
        // onResume 和 onNewIntent 可能连着来（按下 HOME 时两条都走），
        // 已经在搬了就别再起一个线程重复搬。
        if (com.example.carlauncher.util.VirtualPane.paneBusy) return
        val pkg = com.example.carlauncher.util.VirtualPane.zoomedPkg
            ?: Prefs.containerApp(this)
            ?: com.example.carlauncher.nav.NavEngine.current(this)
                ?.let { com.example.carlauncher.nav.NavEngine.pkgOf(this, it) }
            ?: AppRepository.findNavigator(this)
            ?: return
        val vid = com.example.carlauncher.data.AppPanes.screenOf(true)?.displayId ?: -1
        if (vid < 0) return
        val t0 = System.currentTimeMillis()
        Thread {
            com.example.carlauncher.util.VirtualPane.paneBusy = true
            try {
                // 让桌面先完成 resume 的那一帧，随后立刻搬：桌面被挡住的应用
                // 不需要等它自己刷新，搬的是同一份窗口。
                android.os.SystemClock.sleep(150)
                val ok = com.example.carlauncher.util.VirtualPane.backToPane(pkg, vid)
                android.util.Log.i(
                    "MainActivity",
                    "回容器耗时 ${System.currentTimeMillis() - t0}ms ok=$ok"
                )
                // 压住容器的落点自愈（它在 1.2s 后检查一次），别让它在这时候插手
                android.os.SystemClock.sleep(1000)
            } finally {
                com.example.carlauncher.util.VirtualPane.paneBusy = false
                com.example.carlauncher.util.VirtualPane.zoomed = false
                com.example.carlauncher.util.VirtualPane.zoomedPkg = null
            }
        }.apply { isDaemon = true; name = "pane-back" }.start()
    }

    override fun onResume() {
        super.onResume()
        foreground.value = true
        // 记一笔"桌面在前台"。进程如果在这个状态下被杀（拔 U 盘时 vold 会对
        // 开着卷上文件的进程发 SIGTERM），下次起来时 CarApp 会据此把界面拉回来
        com.example.carlauncher.util.Heartbeat.markUi(this, true)
        // 用户刚从系统默认桌面设置返回时，把系统里的选择同步成偏好，之后开机不再抢回
        runCatching { com.example.carlauncher.util.HomeController.syncUserChoiceFromSystem(this) }
        // 用户从 Magisk 手动授权后返回：自动复检一次，成功后继续首启向导
        if (com.example.carshared.RootAccess.consumeAwaitingManualGrantReturn()) {
            com.example.carlauncher.util.RootShell.verifyAfterManualGrant(this) { ok ->
                if (ok) scheduleServiceOnboarding(350L)
            }
        }
        // 回到桌面：Android 12+ 后台期间暂缓的语音唤醒监听在这里补启（已运行则幂等）
        com.example.carlauncher.voice.VoiceBridge.resumeWakeIfNeeded(this)
        // 从系统 HOME 键回到桌面：全屏容器必须缩回首页格子，
        // 否则回到桌面看到的还是一整屏应用，底栏都没了。
        // 桌面一旦回到前台，就不该有应用还占着全屏：Activity 自己的 paneZoomState
        // 和进程级的 zoomedPkg 任一为真都说明要回程（后者能扛住 Activity 重建）。
        if (paneZoomState.value || com.example.carlauncher.util.VirtualPane.zoomedPkg != null) {
            paneZoomState.value = false
            paneBackNow()
        }
        // 桌面自己就有 Dock，旧底部悬浮栏已随旧分屏链移除
        // 提前把常驻 root 进程拉起来：只有启用了容器模式且系统检测确实需要 Root 才需要它，
        // 标准模式/无需 Root 的标准容器路径不主动触发 su。
        if (Prefs.isContainerMode(this) &&
            !com.example.carlauncher.util.ContainerProbe.isStandard(this)
        ) {
            com.example.carlauncher.util.InputDaemon.warmUp(this)
        }
        // 标记桌面在前台：AppPanes.open 据此跳过多余的 Activity 启动
        AppPanes.desktopVisible = true
        // 回到桌面立即告诉灵动岛退出全屏应用的极细边状态
        com.example.carlauncher.plugin.IslandBridge.syncLauncherPage(this, currentPage.value == Page.SETTINGS)
        // 把当前 Activity 交给进程级语音接收器，负责 Toast 和页面回调
        com.example.carlauncher.voice.VoiceLinkHub.attach(this)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        com.example.carlauncher.scene.SceneAssistant.interacted()
    }

    override fun onPause() {
        foreground.value = false
        com.example.carlauncher.scene.SceneAssistant.interacted()
        super.onPause()
        com.example.carlauncher.util.Heartbeat.markUi(this, false)
        // 桌面退到后台说明地图已经起来了，"正在打开…"这行字该收了
        com.example.carlauncher.ui.NavBusy.clear()
        AppPanes.desktopVisible = false
        // 离开桌面（进入全屏应用）立即通知灵动岛开始全屏自动极细边计时
        com.example.carlauncher.plugin.IslandBridge.syncNow(this)
        com.example.carlauncher.voice.VoiceLinkHub.detach(this)
    }

    private fun pageOf(intent: Intent?): Page? = when (intent?.getStringExtra(EXTRA_PAGE)) {
        PAGE_MUSIC -> Page.MUSIC
        "nav" -> Page.HOME
        "widgets" -> Page.WIDGETS
        "apps" -> Page.APPS
        "settings" -> Page.SETTINGS
        else -> null
    }

    /** 这条 intent 是不是车机原生「主页」键发的那种（MAIN + 桌面分类） */
    private fun isHomeIntent(intent: Intent?): Boolean =
        intent != null &&
            intent.action == Intent.ACTION_MAIN &&
            intent.categories?.contains(Intent.CATEGORY_HOME) == true

    /**
     * 车机原生「主页」键的第二条来路：系统广播。
     *
     * 桌面是系统主屏时，按 HOME 系统认为"已经在家了"，既不起新实例也不投 intent
     * （ActivityRecord 里的 intent 实测一个字节都没变），onNewIntent 走不到；
     * 输入层也拿不到 —— 这台 ROM 的 InputManager 只有收触摸的 monitorGestureInput。
     * 剩下的唯一信号是系统在走 HOME 之前发的那条 CLOSE_SYSTEM_DIALOGS 广播。
     *
     * 只认 homekey / home / 无 reason 三种：recentapps、assist 这些是别的手势，
     * 不能把人从音乐页莫名其妙顶回首页。
     */
    private fun registerHomeKey() {
        if (homeKeyRx != null) return
        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
                val reason = i?.getStringExtra("reason")
                android.util.Log.i("MainActivity", "closeSystemDialogs reason=$reason")
                // 这台车机固件按主页键发的是 reason=homekey。只认明确的主页键，
                // 不收"无 reason"的那种：assist、切用户等场景也发空 reason 的广播，
                // 收进来会变成"什么都没按就跳回首页"。
                if (reason == "homekey" || reason == "home") {
                    showHomePage()
                }
            }
        }
        homeKeyRx = rx
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(this, rx,
                android.content.IntentFilter(android.content.Intent.ACTION_CLOSE_SYSTEM_DIALOGS),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
    }

    /**
     * 墙钟一变就立刻重算昼夜。
     *
     * 开机时系统时间通常要等 NTP 同步才准，那一刻前算出来的日出日落是错的。
     * 系统改时间会发 ACTION_TIME_CHANGED，收到就通知主题重算，不用等轮询。
     * TIME_TICK 每分钟一条，顺便把"跨过日落那一刻"的重算也钉准。
     */
    private fun registerTimeWatch() {
        if (timeRx != null) return
        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
                com.example.carlauncher.theme.ThemeSignal.notifyChanged()
            }
        }
        runCatching {
            registerReceiver(
                rx,
                android.content.IntentFilter().apply {
                    addAction(android.content.Intent.ACTION_TIME_CHANGED)
                    addAction(android.content.Intent.ACTION_TIMEZONE_CHANGED)
                    addAction(android.content.Intent.ACTION_DATE_CHANGED)
                    addAction(android.content.Intent.ACTION_TIME_TICK)
                }
            )
        }
        timeRx = rx
    }

    override fun onDestroy() {
        homeKeyRx?.let { runCatching { unregisterReceiver(it) } }
        homeKeyRx = null
        timeRx?.let { runCatching { unregisterReceiver(it) } }
        timeRx = null
        super.onDestroy()
    }

    /**
     * 常驻前台时再收到带参数的启动请求（例如 -e ff），onCreate 不会再走一遍，
     * 参数只在这里能拿到。不接的话就是"第一次有效、后面全部静默失败"。
     */
    override fun onNewIntent(intent: Intent) {
        // 按 HOME 键从全屏应用回到桌面：桌面是 singleTask，走的是这条，
        // 不是 onResume。不在这里搬回容器的话，回到桌面看到的还是一屏应用。
        if (paneZoomState.value || com.example.carlauncher.util.VirtualPane.zoomedPkg != null) {
            paneZoomState.value = false
            paneBackNow()
        }
        super.onNewIntent(intent)
        setIntent(intent)
        pageOf(intent)?.let { currentPage.value = it }
        // 车机原生「主页」键：不管现在停在哪一页，一律回首页。
        // 带 page/ff/wall 这类参数的启动（调试、自动化截图、从应用回来）
        // 不算按 Home，照旧按参数走，别把它们的语义顶掉。
        if (pageOf(intent) == null && isHomeIntent(intent)) {
            showHomePage()
        }
        // 语音导航落在容器屏上：把桌面拉到前台并回首页，
        // 让用户看到"导航已经开始"，而不是还停在音乐页或者别的 app 里。
        // 只回首页，不把容器应用缩回去 —— NavEngine 那边已经确认它就在容器屏。
        if (intent.getBooleanExtra("nav_page", false)) {
            showHomePage()
        }
        if (MusicPanel.isOn(this) && MusicPanel.canDraw(this)) MusicPanel.start(this)
    }

    /**
     * 主题的"自动"要按当地日出日落走，就得有一个坐标。
     * 装完问一次定位权限，拿到就把最近一次已知位置存下来 ——
     * 桌面不需要持续定位，开机取一个点就够一整天的日出日落。
     */
    /**
     * 首启运行时权限：一次性申请电话状态、蓝牙、通知、媒体读取和定位，
     * 之后不再自动重复弹窗；被拒绝的项可在设置→设备适配里继续处理。
     */
    private val corePermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val locGranted = result[android.Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                result[android.Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
                hasLocationPermission()
            if (locGranted) {
                captureThemeLocation()
                WeatherRepo.refreshAsync(this, force = true)
            }
            com.example.carlauncher.data.UsbStorage.refreshAsync(this, force = true)
            continuePermissionSetup()
        }

    private fun continuePermissionSetup() {
        if (isDestroyed || isFinishing) return
        if (NotifAccess.isGranted(this) || Prefs.isNotifPrompted(this)) {
            scheduleRootNotice(450L)
            return
        }
        Prefs.setNotifPrompted(this)
        android.app.AlertDialog.Builder(this)
            .setTitle("显示导航进度和正在播放")
            .setMessage("通知使用权允许山野桌面读取系统通知，用于导航、音乐和场景联动。可跳过，以后在「设置 → 系统」开启。")
            .setNegativeButton("以后再说") { _, _ -> scheduleRootNotice(450L) }
            .setOnCancelListener { scheduleRootNotice(450L) }
            .setPositiveButton("去设置") { _, _ ->
                returningFromNotificationSettings = true
                NotifAccess.openSettings(this)
            }.show()
    }

    private var returningFromNotificationSettings = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        if (returningFromNotificationSettings) {
            returningFromNotificationSettings = false
            scheduleRootNotice(450L)
        }
        if (settledPage == Page.HOME) com.example.carlauncher.scene.SceneAssistant.onHome(this)
        // 下拉面板收起、系统弹窗关掉之后，状态栏有时会留在屏幕上，回来就再压一次
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            // 不能用 BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE：那样 SystemUI 会在屏幕最上面
            // 铺一条自己的手势热区，把下滑"抢先吃掉"，桌面这边永远收不到，只能由它按
            // "第一次顶栏、第二次面板"走。改成 DEFAULT 后顶边交还给桌面，再由
            // expandStatusPanel() 按屏幕左右决定拉哪个。
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 车机没有系统状态栏和导航栏，强制沉浸式全屏，否则底部三键会压住 Dock
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            // 不能用 BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE：那样 SystemUI 会在屏幕最上面
            // 铺一条自己的手势热区，把下滑"抢先吃掉"，桌面这边永远收不到，只能由它按
            // "第一次顶栏、第二次面板"走。改成 DEFAULT 后顶边交还给桌面，再由
            // expandStatusPanel() 按屏幕左右决定拉哪个。
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        }
        // 系统动态壁纸模式：主窗口需要透明 + FLAG_SHOW_WALLPAPER，才能透出
        // Wallpaper Engine 等系统 WallpaperService 渲染的画面。首帧前先按偏好设好。
        com.example.carlauncher.data.SystemLiveWallpaper.applyWindow(this)
        pageOf(intent)?.let { currentPage.value = it }
        registerHomeKey()
        registerTimeWatch()
        // 返回键：只负责"从别的页回主页"，在主页上不退出、不切页。
        //
        // 以前完全没拦返回，按一下走的是 Activity 默认退出流程。桌面是唯一
        // Activity，退出后系统立刻又把它拉起来，onCreate 整个重跑一遍：两个
        // 虚拟屏和里面的高德被拆掉重建 —— 屏幕上看到的就是"连点返回、页面一直在
        // 切"，高德画面跟着花掉。返回键就在屏幕边上，车机上极容易误触，
        // 所以主页上直接吃掉这个键。
        //
        // 吃掉之后又冒出一个新问题：按了没反应，人会以为没按到，接着连按。
        // 所以主页上连按到第三次给一句话，明确告诉他"你已经在主页了"。
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentPage.value != Page.HOME) {
                    homeBackCount = 0
                    currentPage.value = Page.HOME
                    return
                }
                val now = android.os.SystemClock.uptimeMillis()
                // 2.5 秒内算"连按"；中间停一下就从零数
                if (now - homeBackAt > 2500L) homeBackCount = 0
                homeBackAt = now
                homeBackCount++
                if (homeBackCount >= 3) {
                    homeBackCount = 0
                    homeHint.value = "已经在主页了"
                }
            }
        })
        // 语音接收器已在 CarApp 进程级注册，这里只在 onResume 把 Activity 交上去
        // 独占播放仲裁：正常情况下挂在通知监听服务上，这里再兜一次，
        // 防止通知监听还没连上时用户就点了音乐。
        runCatching { com.example.carlauncher.music.AudioArbiter.start(this) }
        // 导航播报时压低音乐：开机就挂上，音乐一开始放它自己会去判导航在不在说话
        com.example.carlauncher.music.NavGuard.install(this)
        // 启动不再尝试用 root 静默授权存储/电话权限或强制设为默认桌面。
        // 运行时权限走首启统一申请；默认桌面由用户在设置里自行选择；存储读取
        // 在权限回调后刷新即可。
        com.example.carlauncher.data.UsbStorage.refreshAsync(this)
        // 全桌面字号：设置里改完立刻生效，只影响 sp，不动 dp 尺寸
        FontSignal.set(Prefs.fontScaleLevel(this))
        setContent {
            // 设置里切壁纸来源（静态图 / 系统动态壁纸）时同步窗口透明与 FLAG_SHOW_WALLPAPER
            val wallVersion = com.example.carlauncher.data.Wallpaper.version.value
            androidx.compose.runtime.LaunchedEffect(wallVersion) {
                com.example.carlauncher.data.SystemLiveWallpaper.applyWindow(this@MainActivity)
            }
            val fontScale by FontSignal.scale
            val base = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(base.density, base.fontScale * fontScale)
            ) {
                CarTheme {
                    // 经典桌面使用 MiSans。未声明字体的主题沿用系统字体。
                    // 包在最外层一次，比在每个 Text 上写 family 靠谱 —— 界面里几百个
                    // Text 分散在十几个文件，漏一个就"半套字体"。
                    val themedFont = com.example.carlauncher.theme.LocalTheme.current.font
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.material3.LocalTextStyle provides
                            androidx.compose.material3.LocalTextStyle.current.let { base ->
                                if (themedFont != null) base.copy(fontFamily = themedFont) else base
                            }
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            CarRootV2(pageState = currentPage)
                            // 自己画的轻提示：压在桌面最上层，2 秒后自己淡出
                            HomeHintLayer(homeHint)
                            if (foreground.value && currentPage.value == Page.HOME &&
                                !rootNoticeVisible.value && !serviceOnboardingVisible.value) {
                                com.example.carlauncher.ui.NextMapHint(this@MainActivity,
                                    Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
                            }
                            com.example.carlauncher.ui.UpdateHint(
                                foreground.value && currentPage.value == Page.HOME &&
                                    !rootNoticeVisible.value && !serviceOnboardingVisible.value &&
                                    AppEndpoints.serviceOnboardingDone(this@MainActivity),
                                Modifier.align(androidx.compose.ui.Alignment.BottomCenter)
                            )
                        }
                    }
                }
            }
        }

        // 高德车机版的导航状态广播（方控/仪表盘用的那套），比通知可靠；
        // 未安装高德时不注册监听或启动状态维护任务。
        if (com.example.carlauncher.nav.NavApp.AMAP_AUTO.isInstalled(this)) {
            com.example.carlauncher.nav.AmapStatus.start(this)
        }

        // 默认导航为百度地图汽车版时，通过 Root + UID 1000 桥接进程采集后台导航的
        // 红绿灯/路况；没有 Root 或服务不可用只提示“无法获取”。常驻监听默认导航变化，
        // 所以不管当前默认是哪家都启动，切到百度时无需重启桌面。
        com.example.carlauncher.nav.BaiduTrafficSource.start(this)

        // 导航状态存活校验。
        // onNotificationRemoved 不保证一定回调（高德结束导航时经常是把那条常驻
        // 通知原地改成别的文案），只靠回调会让卡片永远停在"导航中"。这里每 10 秒
        // 直接问一次系统还有没有导航类通知，没有就收尾。
        Thread {
            while (!isFinishing) {
                try {
                    Thread.sleep(10_000)
                } catch (e: InterruptedException) {
                    return@Thread
                }
                runCatching {
                    val nav = com.example.carlauncher.nav.NavStateRepo.state.value
                    // 高德广播那条线自带 6 秒超时（AmapStatus 内部管），这里只负责
                    // 通知那条线。否则刚被广播置成"导航中"，又会被这里当成"没有通知"清掉。
                    val fromAmap = nav.rawText == "10001"
                    // 百度桥接事件自带导航开关和 remain 超时清理，不依赖通知是否存在。
                    val fromBaidu = nav.rawText == com.example.carlauncher.nav.BaiduTrafficSource.NAV_RAW
                    if (nav.active && !fromAmap && !fromBaidu && !com.example.carlauncher.nav.NavNotifBridge.hasNavNotification()) {
                        android.util.Log.i("NavListener", "存活校验：系统已无导航通知 -> 回到占位态")
                        com.example.carlauncher.nav.NavStateRepo.clear()
                    }
                }
            }
        }.apply { isDaemon = true }.start()
        // 下面这一整段以前是同步跑的：三次悬浮窗权限检查（appops IPC）+ 三个
        // Service 拉起 + 一次权限弹窗。全压在第一帧之前，冷启动白等一百多毫秒。
        // 改成等首帧真正画出来之后再补，用户看到的是"桌面先出来，底栏随后到位"。
        window.decorView.post {
            if (MusicPanel.isOn(this) && MusicPanel.canDraw(this)) MusicPanel.start(this)

            // Explain runtime permissions before requesting them. The notification settings
            // prompt follows the result, so it cannot race the system permission sheet.
            if (!Prefs.corePermissionsPrompted(this)) {
                Prefs.setCorePermissionsPrompted(this)
                val missing = com.example.carlauncher.util.DeviceProfile.missingCorePermissions(this)
                if (missing.isNotEmpty()) {
                    android.app.AlertDialog.Builder(this)
                        .setTitle("按需开启桌面功能")
                        .setMessage(com.example.carlauncher.util.DeviceProfile.permissionSummary(this) +
                            "\n\n电话和蓝牙用于显示连接状态、触发场景。媒体权限用于本地音乐，位置用于天气和昼夜主题，通知用于后台状态。跳过后可在「关于桌面 → 设备适配」补开。")
                        .setPositiveButton("逐项授权") { _, _ -> corePermissionsLauncher.launch(missing.toTypedArray()) }
                        .setNegativeButton("跳过") { _, _ -> continuePermissionSetup() }
                        .setOnCancelListener { continuePermissionSetup() }
                        .show()
                } else {
                    if (hasLocationPermission()) captureThemeLocation()
                    continuePermissionSetup()
                }
            } else {
                if (hasLocationPermission()) captureThemeLocation()
                continuePermissionSetup()
            }

            // 冷启动把上次放在主格里的应用恢复回来。
            // 推迟 800ms：虚拟屏、常驻进程那套要先就位，太早会把应用落到主屏上。
            window.decorView.postDelayed({ restoreLastPaneOnce() }, 800)

            // 盯住开机那半分钟：自启应用弹到前台就按回后台
            guardBootForeground()
        }
    }

    /**
     * 开机守护：系统起来那半分钟，自启的应用会自己 startActivity 弹到前台，
     * 把桌面整个顶掉（用户看到的是"一开机就是 QQ 音乐/高德全屏"）。
     *
     * 这里只做一件事：盯着当前前台是谁，发现不是桌面、也不是用户刚点开的，
     * 就按一下 HOME 把它放回后台。**不 force-stop**，不杀进程 —— 歌照放、
     * 导航照跑，只是不占着屏幕。
     *
     * 三个刹车：用户 5 秒内点过应用就不管；同一个包最多按两次（防死缠）；
     * 整个窗口只跑 75 秒，之后无论什么状态都收手，把前台完全交还给用户。
     */
    private fun guardBootForeground() {
        // 默认关闭：只有用户显式开启“开机静默自启”且本应用已经是系统默认桌面时才运行
        if (!Prefs.bootGuardEnabled(this)) return
        if (!com.example.carlauncher.util.DeviceProfile.isDefaultHome(this)) return
        // 一个进程只允许一个守护。Activity 重建会再调一次 onCreate，
        // 多出来的线程计时基准更晚，会把用户刚点开的应用又按回去。
        if (!com.example.carlauncher.util.UserLaunch.claimBootGuard()) return
        val re = Regex("""mResumedActivity.*?([A-Za-z0-9_.]+)/""")
        val skip = setOf(
            packageName,
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.permissioncontroller"
        )
        Thread {
            // 先让系统把上次的任务恢复完，别一上来就跟人抢
            try {
                Thread.sleep(8_000)
            } catch (e: InterruptedException) {
                return@Thread
            }
            val guardStart = System.currentTimeMillis()
            val pressed = HashMap<String, Int>()
            val end = guardStart + 75_000
            while (System.currentTimeMillis() < end && !isFinishing) {
                try {
                    // 3 秒一次：原先 1.5 秒，冷启动那 75 秒里光这条 dumpsys 就要跑
                    // 五十趟，全落在最忙的时候。压自启不需要这么密，慢一倍够用。
                    Thread.sleep(3_000)
                } catch (e: InterruptedException) {
                    return@Thread
                }
                // 用户只要自己从桌面点开过任何一个应用，就说明人已经接管这机器了，
                // 守护立刻退场。判定用"这个进程有没有出现过用户启动"，不用时间差 ——
                // 之前用 5 秒窗口，用户打开 QQ 音乐看几秒就被按回主页了。
                if (com.example.carlauncher.util.UserLaunch.last() > 0L) {
                    android.util.Log.i("BootGuard", "用户已自行启动应用，守护退场")
                    return@Thread
                }
                val out = runCatching {
                    com.example.carlauncher.util.RootShell.execFast(
                        "dumpsys activity activities | grep -m1 mResumedActivity", 900
                    )
                }.getOrNull() ?: continue
                if (com.example.carlauncher.util.UserLaunch.last() > 0L) return@Thread
                val pkg = re.find(out)?.groupValues?.get(1) ?: continue
                if (pkg in skip || pkg.startsWith("com.android.launcher")) continue
                // 同一个包最多压 4 次。只按 HOME 有时压不住 —— 应用自己在
                // onPause 之后又 startActivity 回来（高德实测就这样），
                // 所以两种手法都用上，压完马上复查。
                if ((pressed[pkg] ?: 0) >= 4) continue
                pressed[pkg] = (pressed[pkg] ?: 0) + 1
                android.util.Log.i("BootGuard", "自启应用抢前台：$pkg，按回后台")
                runCatching {
                    com.example.carlauncher.util.RootShell.exec(
                        "am start -a android.intent.action.MAIN -c android.intent.category.HOME", 6
                    )
                }
                runCatching {
                    com.example.carlauncher.util.RootShell.exec("input keyevent 3", 4)
                }
                try {
                    Thread.sleep(1_200)
                } catch (e: InterruptedException) {
                    return@Thread
                }
            }
            android.util.Log.i("BootGuard", "开机守护收手，拦过：$pressed")
        }.apply { isDaemon = true; name = "boot-foreground-guard" }.start()
    }

    /**
     * 桌面起来后，把上一次放在容器主格里的应用放回去。
     *
     * 只在"这个进程第一次进桌面"时做一次（[AppPanes.restoreTried]）：换主题、
     * 改分辨率导致 Activity 重建时会再走一遍 onCreate，那时容器可能正跑着，
     * 不能去动它。
     *
     * 容器现在空着不代表用户想要空着 —— 冷启动时 [AppPanes.primary] 是内存态，
     * 一定是空的；用户主动关掉的容器，在本进程里也还是空的，但那种情况他
     * 刚才亲手关的，这里再拉起来就变成"关不掉"。两者的区别只有一条：
     * 前者是本次进程还没恢复过。所以用 restoreTried 而不是判断"空不空"。
     */
    private fun restoreLastPaneOnce() {
        if (!Prefs.isContainerMode(this)) return
        if (restoreAttempts >= 2) return
        if (restoreAttempts == 0) {
            if (AppPanes.restoreTried) return
            AppPanes.restoreTried = true
        }
        if (AppPanes.hasAnything()) return
        if (!Prefs.paneAutoRestore(this)) return
        // 首页版式里没有容器格时，容器应用没有地方可以画。以前这里仍会把包名
        // 记进 AppPanes.primary，接着用户点这个应用时又误以为它"在容器里"，
        // 去搬一块根本不存在的虚拟屏，结果应用既不出现也不报错。
        if (!com.example.carlauncher.ui.home.PageLayouts.homeHasPane(this)) {
            android.util.Log.i("MainActivity", "当前首页版式没有容器格，跳过容器应用自动恢复")
            // 版式里已经没容器了，但上次容器里的应用可能还带着容器尺寸的 task
            // （或者还被 root 守护按在旧虚拟屏上）：顺手还原成全屏，避免之后点它
            // 不能全屏显示。
            Prefs.paneLastApp(this)?.let { old ->
                Thread {
                    runCatching {
                        com.example.carlauncher.util.VirtualPane.releaseContainerGuard(old)
                    }
                }.apply { isDaemon = true; name = "leave-stale-pane" }.start()
            }
            return
        }
        // 优先级：用户显式绑定的 > 上次实际跑过的
        val last = Prefs.containerApp(this) ?: Prefs.paneLastApp(this)
        val installed = !last.isNullOrBlank() &&
            runCatching { packageManager.getPackageInfo(last, 0) }.isSuccess
        if (!installed) return
        android.util.Log.i("MainActivity", "自动恢复容器应用: $last (#${restoreAttempts + 1})")
        restoreAttempts++
        AppPanes.open(this, last!!)
        // 开机后第一次放回，撞上"系统还没起完 / 锚点栈还没建好 / 高德还在冷启动"
        // 是常事。以前只试一次，失败就一直空着，得手动再点一遍。
        // 兜第二次：12 秒后再放一次（容器里已经有东西就直接跳过）。
        if (restoreAttempts < 2) {
            window.decorView.postDelayed({
                if (!AppPanes.hasAnything()) restoreLastPaneOnce()
            }, 12000)
        }
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)

    }

    /** 取一个最近已知位置存进 ThemePrefs，让日出日落算得出来 */
    private fun captureThemeLocation() {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        runCatching {
            val lm = getSystemService(android.location.LocationManager::class.java) ?: return
            val probes = listOf(
                android.location.LocationManager.GPS_PROVIDER,
                android.location.LocationManager.NETWORK_PROVIDER,
                android.location.LocationManager.PASSIVE_PROVIDER
            )
            val best = probes
                .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.time }
                ?: return
            if (best.latitude == 0.0 && best.longitude == 0.0) return
            ThemePrefs.setLocation(this, best.latitude, best.longitude)
            ThemeSignal.notifyChanged()
        }
    }
}


@Composable
private fun CarRoot(pageState: MutableState<Page>) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    val activity = remember(ctx) { ctx.findActivity() }
    var page by pageState

    val density = LocalDensity.current
    val pageShiftPx = with(density) { Motion.PAGE_SHIFT_DP.dp.roundToPx() }
    val bootShiftPx = with(density) { Motion.BOOT_SHIFT_DP.dp.roundToPx() }

    // ---- 冷启动渐显：全程只播一次，800ms ----
    // 打火到挂挡约 3–5 秒，UI 必须在此之前可读，所以不能超过 1 秒。
    var booted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { booted = true }
    val bootAnim = animateFloatAsState(
        targetValue = if (booted) 1f else 0f,
        animationSpec = tween(Motion.BOOT_MS, easing = Motion.EaseOut),
        label = "boot"
    )

    // 背景不参与冷启动动画，避免整屏黑闪；只有内容层渐显
    BoxWithConstraints(Modifier.fillMaxSize().background(t.bgBrush(LocalTheme.current.backdrop))) {
        // 实景底（天色 + 山峦）：卡片是半透明的，底必须是"真东西"才不显脏
        if (LocalTheme.current.backdrop.kind == BackdropKind.SKY &&
            LocalTheme.current.backdrop.wallDay == 0) {
            SkyBackdrop(Modifier.matchParentSize())
        }
        // 分屏后本应用只剩半屏，原来按全屏排布的固定宽度卡片会直接溢出
        val compact = maxWidth < 700.dp
        // 在不在分屏里：Activity 的 displayMetrics 在分屏时返回的是"窗口宽"，
        // 拿它跟窗口宽比永远相等，判定会恒为 false。必须走 Display.mode 的
        // physicalWidth —— 那是屏幕真实像素，不随窗口变化。
        val physicalW = remember {
            runCatching {
                ctx.getSystemService(android.hardware.display.DisplayManager::class.java)
                    ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
                    ?.mode?.physicalWidth?.toFloat() ?: 0f
            }.getOrDefault(0f)
        }
        val winW = constraints.maxWidth.toFloat()
        val inSplit = physicalW > 0f && winW < physicalW * 0.95f

        /**
         * 分屏选择器：点一下 Dock 的第四个键，进入虚拟屏双格容器页。
         */
        fun openSplitPicker() {
            // 从桌面触发时"原来的应用"就是桌面自己，置空让底层按"目标进左、音乐面板进右"处理
            RootSplit.pendingForeground = null
            // 分屏之后右半边就是音乐面板，再挂一个悬浮窗口会互相压住
            if (MusicPanel.isOn(ctx)) MusicPanel.stop(ctx)

            // 走虚拟屏容器：这是和氢桌面同一条路（它内部就是 VirtualDisplay + SurfaceView），
            // 触摸走 InputManager.createInputForwarder 直投，不再每个事件 fork 一次 input。
            // 这里**不点名**任何应用：容器页是两格固定布局，格子里绑什么是用户自己选的，
            // 上次绑过就沿用上次的，没绑过就空着等用户点。
            runCatching {
                ctx.startActivity(
                    Intent(ctx, VirtualSplitActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure {
                Toast.makeText(ctx, "打开分屏页失败：${it.message}", Toast.LENGTH_LONG).show()
            }
        }

        fun onDockSelect(tab: DockTab) {
            when (tab) {
                DockTab.NAV -> {
                    if (page == Page.HOME) {
                        // 已经在主页：点导航键直接拉起高德。高德开了悬浮窗后，
                        // 退到后台它自己会留在桌面上，桌面这边不需要做任何嵌入。
                        if (!AppRepository.launch(ctx, "com.autonavi.amapauto")) {
                            Toast.makeText(ctx, "没装高德车机版", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        page = Page.HOME
                    }
                }
                // 音乐是"动作"，不是"页面"：点它要进用户自己装的那个音乐 App。
                // 只有分屏嵌入时例外 —— 虚拟屏只占半块屏，再开个 App 会把
                // 左边的导航挤掉，那时右栏继续显示播放面板。
                DockTab.MUSIC -> {
                    if (inSplit) {
                        page = Page.MUSIC
                    } else if (!MusicEngine.openDefault(ctx)) {
                        Toast.makeText(ctx, "没找到音乐应用，先到应用里装一个", Toast.LENGTH_LONG).show()
                    }
                }
                DockTab.APPS -> page = Page.APPS
                DockTab.SETTINGS -> page = Page.SETTINGS
                DockTab.SPLIT -> openSplitPicker()
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // 在图层 lambda 里读动画状态：启动渐显只更新图层属性，
                    // 不再带动整个根布局 800ms 每帧重组。
                    val b = bootAnim.value
                    alpha = b
                    translationY = (1f - b) * bootShiftPx
                }
        ) {
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    // 进：淡入 + 从下方 8dp 上滑；出：淡出 + 继续上滑
                    // 同向位移是关键，反向会显得弹，同向像翻页
                    (
                        fadeIn(tween(Motion.TRANSTION_MS, easing = Motion.EaseOut)) +
                            slideInVertically(
                                animationSpec = tween(Motion.TRANSTION_MS, easing = Motion.EaseOut),
                                initialOffsetY = { pageShiftPx }
                            )
                        ).togetherWith(
                        fadeOut(tween(Motion.TRANSTION_MS / 2, easing = Motion.EaseOut)) +
                            slideOutVertically(
                                animationSpec = tween(Motion.TRANSTION_MS / 2, easing = Motion.EaseOut),
                                targetOffsetY = { -pageShiftPx }
                            )
                    )
                },
                label = "page"
            ) { target ->
                when (target) {
                    Page.HOME -> Column(Modifier.fillMaxSize()) {
                        // 分屏时系统会把自己的状态栏顶上来，自绘的那条会重叠
                        if (inSplit) Spacer(Modifier.height(26.dp))
                        else StatusBar(Modifier.padding(top = 8.dp))
                        NavHomeScreen(compact = compact, modifier = Modifier.weight(1f))
                        Spacer(Modifier.height(8.dp))
                        Dock(
                            selected = DockTab.NAV,
                            compact = compact,
                            onSelect = { onDockSelect(it) },
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                    }

                    Page.MUSIC -> Box(Modifier.fillMaxSize()) {
                        MusicScreen(
                            compact = compact,
                            inSplit = inSplit,
                            onBackHome = {
                                // 分屏里左上角那颗键兼作"退出分屏"：
                                // 有 root 就把两边任务都搬回主栈（干净，不留半屏残影），
                                // 没 root 只能结束自己，让系统拆掉 secondary。
                                page = Page.HOME
                                if (inSplit) {
                                    Thread {
                                        if (!RootSplit.exitSplit()) {
                                            activity?.runOnUiThread { activity?.let { SplitScreen.exit(it) } }
                                        }
                                    }.start()
                                }
                            },
                            modifier = Modifier.fillMaxSize().padding(bottom = if (compact) 86.dp else 76.dp)
                        )
                        Dock(
                            selected = DockTab.MUSIC,
                            compact = compact,
                            onSelect = { onDockSelect(it) },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                        )
                    }

                    Page.APPS -> Box(Modifier.fillMaxSize()) {
                        AppDrawerScreen(
                            compact = compact,
                            onBack = {
                                // 设置页里可能刚点了「编辑某页布局」：那就回那一页，
                                // 而不是一律回首页（否则编辑层会挂在看不见的页上）
                                val want = com.example.carlauncher.ui.home.PageNav.pending.value
                                com.example.carlauncher.ui.home.PageNav.pending.value = null
                                page = when (want) {
                                    com.example.carlauncher.ui.home.PageLayouts.MUSIC -> Page.MUSIC
                                    com.example.carlauncher.ui.home.PageLayouts.APPS -> Page.APPS
                                    else -> Page.HOME
                                }
                            },
                            modifier = Modifier.fillMaxSize().padding(bottom = if (compact) 86.dp else 76.dp)
                        )
                        Dock(
                            selected = DockTab.APPS,
                            compact = compact,
                            onSelect = { onDockSelect(it) },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                        )
                    }

                    Page.SETTINGS -> Box(Modifier.fillMaxSize()) {
                        SettingsScreen(
                            compact = compact,
                            onBack = {
                                // 设置页里可能刚点了「编辑某页布局」：那就回那一页，
                                // 而不是一律回首页（否则编辑层会挂在看不见的页上）
                                val want = com.example.carlauncher.ui.home.PageNav.pending.value
                                com.example.carlauncher.ui.home.PageNav.pending.value = null
                                page = when (want) {
                                    com.example.carlauncher.ui.home.PageLayouts.MUSIC -> Page.MUSIC
                                    com.example.carlauncher.ui.home.PageLayouts.APPS -> Page.APPS
                                    else -> Page.HOME
                                }
                            },
                            modifier = Modifier.fillMaxSize().padding(bottom = if (compact) 86.dp else 76.dp)
                        )
                        Dock(
                            selected = DockTab.SETTINGS,
                            compact = compact,
                            onSelect = { onDockSelect(it) },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                        )
                    }

                    // 这一版（老骨架）不带小部件页：那边是 pager 结构，这里没有。
                    Page.WIDGETS -> Unit
                }
            }
        }
    }
}


/**
 * 桌面骨架（v2）。
 *
 * 和上面那版的差别只有一条，但这条决定了整个交互形态：
 *
 * **状态栏和底栏属于桌面，不属于页面。**
 *
 * 老版把 StatusBar 和 Dock 画在每一页里，打开应用时另起一个 Activity 盖上来，
 * 于是"桌面自己的栏"就消失了，换成了容器页自绘的一行按钮 —— 用户看到的
 * 是"我的底栏没了"。
 *
 * 新版把它们提到最外层 Column：状态栏在最上、底栏在最下，中间那块工作区
 * 才是会被应用占用的区域。应用画面（虚拟屏）只嵌在工作区里，压不到两条栏
 * 上面。这就是比亚迪那套"应用永远在底栏上方"。
 *
 * 页面本身改成 HorizontalPager，左右滑动直接切；点底栏也会滚过去，
 * 两条路都能走。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CarRootV2Legacy(pageState: MutableState<Page>) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    var page by pageState

    val density = LocalDensity.current
    val bootShiftPx = with(density) { Motion.BOOT_SHIFT_DP.dp.roundToPx() }

    var booted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { booted = true }
    val bootAnim = animateFloatAsState(
        targetValue = if (booted) 1f else 0f,
        animationSpec = tween(Motion.BOOT_MS, easing = Motion.EaseOut),
        label = "boot"
    )

    // 页面顺序 = 左右滑动的顺序
    val pages = remember { listOf(Page.HOME, Page.MUSIC, Page.APPS, Page.SETTINGS) }
    val pagerState = rememberPagerState(
        initialPage = pages.indexOf(page).coerceAtLeast(0)
    ) { pages.size }

    // 手指滑动 → 更新页面状态。
    //
    // 这里必须有一个"程序正在滚"的闸门，否则两条 LaunchedEffect 会互相打架：
    // 点底栏 → page 变 → 动画开始滚 → 滚动途中 currentPage 先跳到目标页 →
    // page 再变一次 → 新动画插进来把旧动画顶掉。表现出来就是翻到一半卡住，
    // 半页旧内容 + 半页新内容并排停在屏幕上。
    var programmatic by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { idx ->
            if (!programmatic) {
                pages.getOrNull(idx)?.let { if (it != page) page = it }
            }
        }
    }
    // 点底栏 → 滚到对应页。targetPage 已经指向目标就不重复滚，
    // 避免"用户滑到一半、底栏状态恰好同步上"时被强行拉回。
    LaunchedEffect(page) {
        val idx = pages.indexOf(page)
        if (idx >= 0 && pagerState.targetPage != idx) {
            programmatic = true
            try {
                pagerState.animateScrollToPage(idx)
            } finally {
                programmatic = false
            }
        }
    }

    // 应用层：非空就盖住工作区
    val appPkg by AppPanes.primary
    val splitPkg by AppPanes.secondary
    val paneCount by AppPanes.paneCount

    BoxWithConstraints(Modifier.fillMaxSize().background(t.bgBrush(LocalTheme.current.backdrop))) {
        // 实景底（天色 + 山峦）：卡片是半透明的，底必须是"真东西"才不显脏
        if (LocalTheme.current.backdrop.kind == BackdropKind.SKY &&
            LocalTheme.current.backdrop.wallDay == 0) {
            SkyBackdrop(Modifier.matchParentSize())
        }
        val compact = maxWidth < 700.dp

        /**
         * 把容器收掉，改用全屏方式打开这个应用。
         *
         * [mark] 为 true 表示"确认它进不去容器"，记进黑名单，下次从桌面点
         * 它直接全屏，不再白试一遍；为 false 表示用户自己点的"全屏"按钮，
         * 不判死 —— 他可能只是想临时用大屏看。
         */
        fun openFullscreenInstead(pkg: String, mark: Boolean) {
            val label = appLabelOf(ctx, pkg)
            if (mark) Prefs.markSplitBad(ctx, pkg, true)

            // 进容器失败时，这个 task 往往已经被搬到格子尺寸上（1256x570）留在
            // 主屏了。不处理的话它不会自己长大，会变成一个悬在左上角的小窗，
            // 下面露白、Dock 也被顶掉。
            //
            // `am task resize` 在这台 ROM 上被禁（freeform 关着），改不回全屏；
            // 判死的情况直接 force-stop 把 task 整个销毁，下一次启动就是干净的
            // 全屏。用户自己点「全屏」时不这么干 —— 他可能只是想临时看大屏，
            // 强行杀掉会丢状态。
            // 清理残留（force-stop 或把 task 搬回全屏）要跑 shell，绝不能再压在
            // 主线程上：没 root 的机器上一条 am 能卡十几秒，界面直接冻住 ——
            // TS10 上"整个桌面卡死、只能重启"就是这么来的。
            val cleanup: () -> Unit = {
                runCatching {
                    if (mark) {
                        com.example.carlauncher.util.PaneShell.forceStop(ctx, pkg)
                    } else {
                        com.example.carlauncher.util.VirtualPane.restoreTask(ctx, pkg)
                    }
                }
            }

            // 右格不行就只并回单格，左格照常跑；左格不行才整个收掉
            if (AppPanes.secondary.value == pkg) {
                AppPanes.closeSplit()
            } else {
                AppPanes.close()
            }

            if (mark) {
                Toast.makeText(
                    ctx,
                    "「$label」不支持放进容器，已改为全屏打开",
                    Toast.LENGTH_LONG
                ).show()
            }

            Thread {
                cleanup()
                runCatching {
                    com.example.carlauncher.data.AppRepository.launchIntent(ctx, pkg)?.let {
                        ctx.startActivity(it)
                    }
                }
            }.apply { isDaemon = true; name = "full-instead" }.start()
        }

        fun handleUnsupported(pkg: String) = openFullscreenInstead(pkg, mark = true)

        fun openSplitWithMusic() {
            val right = Prefs.splitRight(ctx) ?: MusicEngine.current(ctx)?.pkg
            if (right.isNullOrBlank()) {
                Toast.makeText(ctx, "先到应用里选一个音乐应用", Toast.LENGTH_SHORT).show()
                return
            }
            Prefs.setSplitRight(ctx, right)
            AppPanes.openSplit(right)
        }

        fun onDockSelect(tab: DockTab) {
            // 底栏是"回桌面"的把手：应用层开着的时候，点哪一键都先把它收掉
            when (tab) {
                DockTab.NAV -> {
                    if (page == Page.HOME && !AppPanes.isOpen()) {
                        // 已经在主页又没开应用：点导航键直接拉起高德，
                        // 进的是桌面内部的容器，不是另起页面
                        if (!AppRepository.launch(ctx, "com.autonavi.amapauto")) {
                            Toast.makeText(ctx, "没装高德车机版", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        AppPanes.close()
                        page = Page.HOME
                    }
                }

                DockTab.MUSIC -> {
                    AppPanes.close()
                    page = Page.MUSIC
                }

                DockTab.APPS -> {
                    AppPanes.close()
                    page = Page.APPS
                }

                DockTab.SETTINGS -> {
                    AppPanes.close()
                    page = Page.SETTINGS
                }

                DockTab.SPLIT -> {
                    when {
                        !AppPanes.isOpen() -> {
                            // 没有应用在跑：先开一个（左格导航），再挂音乐
                            val left = Prefs.splitLeft(ctx) ?: "com.autonavi.amapauto"
                            AppPanes.open(ctx, left)
                            openSplitWithMusic()
                        }
                        paneCount == 2 -> AppPanes.closeSplit()
                        else -> openSplitWithMusic()
                    }
                }
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // 在图层 lambda 里读动画状态：启动渐显只更新图层属性，
                    // 不再带动整个根布局 800ms 每帧重组。
                    val b = bootAnim.value
                    alpha = b
                    translationY = (1f - b) * bootShiftPx
                }
        ) {
            Column(Modifier.fillMaxSize()) {
                // ---- 状态栏：桌面的，始终在 ----
                // 这里只给上下留白，左右交给 StatusBar 自己（它内部有 32dp），
                // 两边都设会叠成 52dp，时间位置比它该在的地方往里缩太多。
                StatusBar(
                    modifier = Modifier.padding(top = 10.dp)
                )

                // ---- 工作区：页面 + 应用层 ----
                // 三块是分开的：顶栏（只有时间和状态图标，没有底板）、中间的卡片区、
                // 底栏（唯一一条带背景的）。所以这里上下都要留出呼吸：
                // 以前上边只有页内 2dp、下边 6+4dp，卡片顶边几乎贴着时间，
                // 底边又贴着底栏那条玻璃条，三个层次看起来糊成一片。
                // 左右各留 12dp：容器格子的圆角如果贴着屏幕边缘是看不出来的，
                // 留一圈底色它才像一张浮起来的卡片。底栏和状态栏不受影响。
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)
                ) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        beyondBoundsPageCount = 1
                    ) { idx ->
                        // 注意：这里刻意**不**给整页套 graphicsLayer。
                        // 试过，翻页反而更慢（janky 70% → 74%）：整页进独立
                        // RenderNode 之后，每次翻页都要重新 record 一遍整页
                        // 的绘制指令，省下来的合成开销补不回来。真正该减的是
                        // 页内那些"常驻图层"，见 AppDrawerScreen 里图标的说明。
                        when (pages[idx]) {
                            Page.HOME -> NavHomeScreen(
                                compact = compact,
                                modifier = Modifier.fillMaxSize()
                            )
                            Page.MUSIC -> MusicScreen(
                                compact = compact,
                                inSplit = false,
                                onBackHome = { page = Page.HOME },
                                modifier = Modifier.fillMaxSize()
                            )
                            Page.APPS -> AppDrawerScreen(
                                compact = compact,
                                onBack = {
                                // 设置页里可能刚点了「编辑某页布局」：那就回那一页，
                                // 而不是一律回首页（否则编辑层会挂在看不见的页上）
                                val want = com.example.carlauncher.ui.home.PageNav.pending.value
                                com.example.carlauncher.ui.home.PageNav.pending.value = null
                                page = when (want) {
                                    com.example.carlauncher.ui.home.PageLayouts.MUSIC -> Page.MUSIC
                                    com.example.carlauncher.ui.home.PageLayouts.APPS -> Page.APPS
                                    else -> Page.HOME
                                }
                            },
                                modifier = Modifier.fillMaxSize()
                            )
                            Page.SETTINGS -> SettingsScreen(
                                compact = compact,
                                onBack = {
                                // 设置页里可能刚点了「编辑某页布局」：那就回那一页，
                                // 而不是一律回首页（否则编辑层会挂在看不见的页上）
                                val want = com.example.carlauncher.ui.home.PageNav.pending.value
                                com.example.carlauncher.ui.home.PageNav.pending.value = null
                                page = when (want) {
                                    com.example.carlauncher.ui.home.PageLayouts.MUSIC -> Page.MUSIC
                                    com.example.carlauncher.ui.home.PageLayouts.APPS -> Page.APPS
                                    else -> Page.HOME
                                }
                            },
                                modifier = Modifier.fillMaxSize()
                            )
                            Page.WIDGETS -> Unit
                        }
                    }

                    val mainPkg = appPkg
                    val leftWid = AppPanes.primaryWidget.value
                    val rightWid = AppPanes.secondaryWidget.value
                    if (mainPkg != null || leftWid >= 0) {
                        // 一个格子有两种内容源：应用（虚拟屏）或小部件（普通 View）。
                        // key 里把类型也带上，切源时 PaneState 重建 —— 不重建的话
                        // 虚拟屏还挂在旧节点上，widget 会画到一个已经不显示的 SurfaceView 里。
                        val leftKey = if (leftWid >= 0) "w:$leftWid" else "a:${mainPkg.orEmpty()}"
                        val leftPane = remember(leftKey) {
                            if (leftWid >= 0) {
                                PaneState(left = true, pkg = "", label = "小部件", widgetId = leftWid)
                            } else {
                                val p = mainPkg.orEmpty()
                                PaneState(left = true, pkg = p, label = appLabelOf(ctx, p))
                            }
                        }

                        val rightKey = when {
                            paneCount != 2 -> ""
                            rightWid >= 0 -> "w:$rightWid"
                            splitPkg != null -> "a:${splitPkg.orEmpty()}"
                            else -> ""
                        }
                        val rightPane = if (rightKey.isEmpty()) null else remember(rightKey) {
                            if (rightWid >= 0) {
                                PaneState(left = false, pkg = "", label = "小部件", widgetId = rightWid)
                            } else {
                                val p = splitPkg.orEmpty()
                                PaneState(left = false, pkg = p, label = appLabelOf(ctx, p))
                            }
                        }

                        var ratio by remember { mutableStateOf(Prefs.splitRatio(ctx)) }

                        AppPaneHost(
                            left = leftPane,
                            right = rightPane,
                            ratio = ratio,
                            // 拖动中只改内存里的值，重排是最便宜的一步；
                            // 写盘放到松手（onRatioCommit），一次拖动只落一次
                            onRatio = { ratio = it },
                            onRatioCommit = { Prefs.setSplitRatio(ctx, ratio) },
                            onCloseSplit = {
                                // 中缝拖到边缘 = 并回单格
                                AppPanes.closeSplit()
                            },
                            onOpenSplit = { openSplitWithMusic() },
                            onUnsupported = { handleUnsupported(it) },
                            onFullscreen = { openFullscreenInstead(it, mark = false) },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // ---- 底栏：桌面的，始终在，贴屏幕最底 ----
                Dock(
                    selected = when (page) {
                        Page.WIDGETS -> DockTab.NAV
                        Page.HOME -> DockTab.NAV
                        Page.MUSIC -> DockTab.MUSIC
                        Page.APPS -> DockTab.APPS
                        Page.SETTINGS -> DockTab.SETTINGS
                    },
                    compact = compact,
                    onSelect = { onDockSelect(it) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun appLabelOf(ctx: Context, pkg: String): String = runCatching {
    val pm = ctx.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)









/**
 * 桌面骨架（v3）：壁纸 + 悬浮双栏 + 运行栏。
 *
 * 和老版的三点不同：
 * 1. 整屏先铺壁纸，状态栏和菜单栏是**压在上面的半透明带**，不是两条实心色块；
 * 2. 菜单栏最左是一键回首页的小房子，中间是常驻页（首页/音乐/应用），
 *    最右是分屏（只有容器里挂着应用时才出现）和设置；
 * 3. 小房子右边到常驻页之间是**运行栏**，显示正在跑的应用，点一下切到它、
 *    点 × 直接关掉。
 *
 * 应用容器是桌面的一块区域（不是另一个 Activity）。它在首页时只占左边
 * 那一大块，做了"进应用"的动作之后整块放大到工作区全宽 —— 这就是
 * "全屏容器"。底栏和状态栏始终在这块区域外面，压不到应用画面。
 */
/**
 * 顶部下滑的落点：左半屏只亮系统顶栏（状态栏），右半屏直接展开快捷面板。
 *
 * 这台车机的 SystemUI 把 expand-notifications 和 expand-settings 都做成了同一块
 * 8 个开关的面板，所以左边不能走那个命令，得让状态栏自己现身：
 * show(statusBars) + 3.5 秒后收回，跟原厂"下拉一下顶栏、再拉才出面板"的第一下一致。
 * 右边走 root 发 `cmd statusbar expand-settings`（EXPAND_STATUS_BAR 是签名权限，
 * 普通应用调 StatusBarManager 会被拒）。
 */
private fun expandStatusPanel(ctx: Context, leftHalf: Boolean) {
    val act = ctx as? MainActivity
    if (leftHalf) {
        if (act == null) return
        val ctl = { WindowInsetsControllerCompat(act.window, act.window.decorView) }
        act.runOnUiThread { ctl().show(WindowInsetsCompat.Type.statusBars()) }
        act.window.decorView.postDelayed({
            act.runOnUiThread { ctl().hide(WindowInsetsCompat.Type.systemBars()) }
        }, 3500)
        return
    }
    Thread {
        runCatching {
            com.example.carlauncher.util.RootShell.exec("cmd statusbar expand-settings", 6)
        }
    }.apply { isDaemon = true; name = "top-swipe-panel" }.start()
}

/**
 * 桌面自己的轻提示：屏幕偏下一颗胶囊，出现 1.8 秒后淡出。
 *
 * 为什么不直接用系统 Toast：这台 ROM 上 Toast 根本不显示（实测按了没有任何
 * 东西出现），而且它的落点在屏幕最底下，正好被 Dock 压住。自己画一层还顺带
 * 能跟桌面主题走。
 */
@Composable
private fun HomeHintLayer(hint: MutableState<String>) {
    val msg = hint.value
    LaunchedEffect(msg) {
        if (msg.isEmpty()) return@LaunchedEffect
        delay(1800)
        if (hint.value == msg) hint.value = ""
    }
    AnimatedVisibility(
        visible = msg.isNotEmpty(),
        enter = fadeIn() + slideInVertically { it / 4 },
        exit = fadeOut() + slideOutVertically { it / 4 },
        modifier = Modifier.fillMaxSize()
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    // 屏幕正中：顶部会被导航卡的时间胶囊挡住，下方又是 Dock 和
                    // 地图的缩放按钮，中间那块地图本身被遮 1.8 秒不碍事
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xE6171B21))
                    .padding(horizontal = 20.dp, vertical = 11.dp)
            ) {
                Text(
                    text = msg,
                    color = Color(0xFFEDF1F6),
                    fontSize = 14.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun CarRootV2(pageState: MutableState<Page>) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    var page by pageState

    // 容器是不是"放大到全宽"的状态。进应用/点运行栏时为 true，回首页为 false
    var focused by remember { mutableStateOf(false) }

    // 容器能力状态：首启先显示「检测中」，后台跑无 Root 探针后再决定是否提示需要 Root
    var containerState by remember {
        mutableStateOf(com.example.carlauncher.util.ContainerProbe.uiState(ctx))
    }
    var containerEnabling by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val cur = com.example.carlauncher.util.ContainerProbe.uiState(ctx)
        if (cur == com.example.carlauncher.util.ContainerProbe.UiState.CHECKING) {
            Thread {
                runCatching { com.example.carlauncher.util.ContainerProbe.probe(ctx) }
                runCatching { com.example.carlauncher.nav.NavDeliveryProbe.detect(ctx) }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    containerState = com.example.carlauncher.util.ContainerProbe.uiState(ctx)
                }
            }.apply { isDaemon = true; name = "capability-probe" }.start()
        } else {
            // 导航卡片投递方式也做一轮无 Root 能力检测（主屏永远普通路径，只有跨容器屏才可能用 Root）
            runCatching { com.example.carlauncher.nav.NavDeliveryProbe.detect(ctx) }
        }
    }
    // 设置是桌面内部的覆盖层，切换时不会触发 Activity 的暂停/恢复。
    LaunchedEffect(page == Page.SETTINGS) {
        if (AppPanes.desktopVisible) {
            com.example.carlauncher.plugin.IslandBridge.syncLauncherPage(ctx, page == Page.SETTINGS)
        }
    }
    LaunchedEffect(page) {
        containerState = com.example.carlauncher.util.ContainerProbe.uiState(ctx)
    }

    /**
     * 容器是否铺满整屏（"全屏看容器里的应用"）。
     *
     * 以前是另起一个窗口打开同一个包 —— 结果系统把虚拟屏里那份 task 整个搬到
     * 主屏（实测 bounds 762×608 → 1280×720、visible=false），容器屏就空了，
     * 画面冻在最后一帧。现在改成把容器本身放大：同一个 task、同一个进程，
     * 只让虚拟屏跟着 resize，退出时缩回格子。
     *
     * 状态放在 Activity 上，系统 HOME 键把桌面叫回来时也能复位。
     */
    val paneZoomState = (ctx as? MainActivity)?.paneZoomState ?: remember { mutableStateOf(false) }

    // 顶栏 / 底栏的不透明度，0f = 全透，1f = 纯黑。设置里能调，回来重读一次
    var statusAlpha by remember { mutableStateOf(Prefs.statusBarAlpha(ctx) / 100f) }
    // 左半屏下滑把系统顶栏叫出来那 3.5 秒里，把自己画的顶栏藏掉：
    // 两条顶栏重叠会在左上角出现重影时间。
    var sysBarOn by remember { mutableStateOf(false) }
    var dockAlpha by remember { mutableStateOf(Prefs.dockBarAlpha(ctx) / 100f) }
    // 首页正不正面显示应用。点回首页时置 true —— 应用退到后台，运行栏还留着图标
    var paneHidden by remember { mutableStateOf(false) }
    /**
     * 容器里的应用是不是"首页常驻"的那个（导航那类，开启时只占左边容器那一块）。
     *
     * 常驻的不跟随切页退后台 —— 它就是容器绑定的东西，用户要它一直在原位；
     * 从应用面板/运行栏点进来的（全屏）是临时的，切到别的页面就该退到后台。
     */
    var pinnedApp by remember { mutableStateOf(false) }
    LaunchedEffect(page, com.example.carlauncher.ui.BarSignal.version.value) {
        // 设置页拖滑条会 bump 这个版本号，拖动过程中顶底栏就跟着变，
        // 不用等退回桌面才重读一次
        statusAlpha = Prefs.statusBarAlpha(ctx) / 100f
        dockAlpha = Prefs.dockBarAlpha(ctx) / 100f
    }

    // 系统顶栏 3.5 秒后自己收回，自己这条跟着回来
    LaunchedEffect(sysBarOn) {
        if (sysBarOn) {
            delay(3600)
            sysBarOn = false
        }
    }
    val density = LocalDensity.current
    val bootShiftPx = with(density) { Motion.BOOT_SHIFT_DP.dp.roundToPx() }
    val pageShift = with(density) { Motion.PAGE_SHIFT_DP.dp.roundToPx() }
    var booted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { booted = true }
    val bootAnim = animateFloatAsState(
        targetValue = if (booted) 1f else 0f,
        animationSpec = tween(Motion.BOOT_MS, easing = Motion.EaseOut),
        label = "boot"
    )

    val appPkg by AppPanes.primary
    val splitPkg by AppPanes.secondary
    val paneCount by AppPanes.paneCount
    val leftWidget by AppPanes.primaryWidget
    val rightWidget by AppPanes.secondaryWidget

    // 底栏是一条可编辑的格子表：应用、常驻页、工具混在一条里，顺序和落在哪一段
    // 都存在本地（DockLayout）。老用户第一次升级上来会自动拼成原来那套样子。
    var dockSlots by remember { mutableStateOf(com.example.carlauncher.data.DockLayout.load(ctx)) }
    // 底栏三段的左右次序：编辑态点段底的「⇄」可以两两对调，单独存一行
    var dockOrder by remember {
        mutableStateOf(com.example.carlauncher.data.DockLayout.loadOrder(ctx))
    }
    // 底栏正在给哪一段加东西：null = 面板没开。
    // 编辑态每段末尾都有自己的 "+"，点哪一段就加到那一段，
    var dockAddZone by remember { mutableStateOf<com.example.carlauncher.data.DockZone?>(null) }
    // 运行中的应用面板：顶栏时间右边那枚图层键打开。
    // 这是桌面的能力，不再挂在某套主题上，所以状态也放在这里、由主界面持有。
    var runningPanel by remember { mutableStateOf(false) }
    // 设置页改了 Dock / 恢复默认：重读一次，底栏立刻跟着变
    LaunchedEffect(DockSignal.version.value) {
        dockSlots = com.example.carlauncher.data.DockLayout.load(ctx)
        dockOrder = com.example.carlauncher.data.DockLayout.loadOrder(ctx)
    }

    // 布局里的应用 → 图标 + 名字，放后台解；主题换了图标也跟着换
    val dockApps by produceState<Map<String, RunningChip>>(
        initialValue = emptyMap(),
        dockSlots,
        themeSpec().id
    ) {
        value = withContext(Dispatchers.IO) {
            dockSlots.filter { it.kind == com.example.carlauncher.data.DockKind.APP }
                .mapNotNull { s ->
                    val info = AppRepository.iconOf(ctx, s.pkg) ?: return@mapNotNull null
                    s.pkg to RunningChip(s.pkg, info.label, info.icon)
                }.toMap()
        }
    }

    val weatherOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    LaunchedEffect(weatherOwner) {
        WeatherRepo.primeFromCache(ctx)
        weatherOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            WeatherRepo.monitor(ctx)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 700.dp
        // 容器格子/自由窗口要跟页面留白逐像素对齐，这里先把当前主题的版面、外观令牌取出来
        val laySpec = themeLayout()
        val chromeSpec = themeSpec().chrome
        val freeformApp by AppPanes.freeformApp
        val containerOpen = appPkg != null || leftWidget >= 0 || freeformApp != null
        // 只有虚拟屏那一路需要 Compose 画格子；自由窗口是系统窗口，自己画自己
        val showVirtual = (appPkg != null || leftWidget >= 0) && (page == Page.HOME || focused) && !paneHidden

        /**
         * 容器区域的像素范围。和布局数字对齐：状态栏 44+4、底栏 78+2、左右各 10，
         * 容器列宽 61.8%。[expand] = 全屏容器（应用面板点开 / 点运行栏时）。
         *
         * 这几个数以前是写死的，主题把留白/分栏改成别的值以后就对不上了：
         * 容器比页面留白宽，右边缘压到卡片上。现在全部从版面/外观令牌推。
         */
        fun areaBounds(expand: Boolean): android.graphics.Rect {
            val dm = ctx.resources.displayMetrics
            val sw = dm.widthPixels
            val sh = dm.heightPixels
            val d = dm.density
            // 容器放哪（左/右）、占多宽、上下让多少，现在都在主题的首页版式里；
            // 页面和这层窗口必须读同一份描述，否则卡片会被容器盖住。
            val spec = com.example.carlauncher.ui.home.HomeLayouts.of(
                com.example.carlauncher.theme.resolvedTheme(ctx)
            )
            // 中间那层 Box 自带 horizontal 10dp，容器坐标是屏幕坐标，要一起算进去
            val padH = ((10f + laySpec.pagePadH.value) * d).toInt()
            // 用户自己拖过首页版式的话，容器窗口必须跟着那个盒子走 ——
            // 窗口是系统层按像素摆的，它不知道 Compose 里的比例坐标。
            val freeBox = com.example.carlauncher.ui.home.HomeLayoutsRuntime.boxes.value
                ?.firstOrNull { it.isPane }
            if (freeBox != null) {
                val pageTop = (chromeSpec.topHeight.value * d) + 4f
                val pageBottom = sh - (chromeSpec.bottomHeight.value +
                    chromeSpec.bottomInsetBottom.value) * d
                val pageH = pageBottom - pageTop
                val left = 10f * d
                val pageW = sw - left * 2
                val l = left + freeBox.x * pageW
                val t = pageTop + freeBox.y * pageH
                val r = left + freeBox.right * pageW
                val b = pageTop + freeBox.bottom * pageH
                return android.graphics.Rect(l.toInt(), t.toInt(), r.toInt(), b.toInt())
            }
            val top = ((chromeSpec.topHeight.value + spec.pane.topInset.value) * d).toInt() + 4
            val bottom = sh - ((chromeSpec.bottomHeight.value + chromeSpec.bottomInsetBottom.value +
                    spec.pane.bottomInset.value) * d).toInt()
            return if (expand) {
                android.graphics.Rect(padH - 10, top, sw - (padH - 10), bottom)
            } else {
                val contentW = sw - padH * 2
                val gap = (spec.pane.gap.value * d).toInt()
                val split = if (compact) spec.pane.splitCompact else spec.pane.split
                val paneW = ((contentW - gap) * split / (split + 1f)).toInt()
                if (spec.pane.side == com.example.carlauncher.ui.home.PaneSide.RIGHT) {
                    android.graphics.Rect(padH + contentW - paneW, top, padH + contentW, bottom)
                } else {
                    android.graphics.Rect(padH, top, padH + paneW, bottom)
                }
            }
        }

        /** 自由窗口的"放大 / 还原" */
        fun resizeFreeform(expand: Boolean) {
            val tid = AppPanes.freeformTask
            if (tid <= 0) return
            val b = areaBounds(expand)
            Thread {
                runCatching {
                    com.example.carlauncher.util.FreeformLauncher.resize(tid, b.left, b.top, b.right, b.bottom)
                }
            }.apply { isDaemon = true; name = "resize-container" }.start()
        }

        /**
         * 退出页面版式编辑 —— 跟编辑层里的「完成」/点空白是同一条路：
         * 这一轮改过就落盘，然后收起编辑层。顶栏/底栏被点、按返回键、按主页键都走这里。
         */
        fun exitLayoutEdit() {
            val le = com.example.carlauncher.ui.home.LayoutEdit
            if (!le.active.value) return
            val ep = le.editingPage.value
            if (le.dirty) {
                com.example.carlauncher.ui.home.PageLayoutsRuntime.boxes(ep).value?.let {
                    com.example.carlauncher.ui.home.PageLayouts.save(ctx, ep, it)
                }
            }
            le.close()
            // 容器是系统窗口 / 虚拟屏，改完尺寸得让它按新盒子重新摆一次
            if (AppPanes.freeformApp.value != null && !paneHidden) resizeFreeform(false)
        }

        /**
         * 首页版式里已经没有容器格了：把容器状态、守护和残留 task 一并收干净。
         *
         * 否则容器里跑过的应用仍被 root 守护按在旧虚拟屏上，用户再点它想全屏时
         * 会被拽回那块看不到的屏，看起来就是"导航无法全屏显示"。
         */
        fun dropContainerWithoutPane() {
            val pkgs = listOfNotNull(
                AppPanes.primary.value,
                AppPanes.freeformApp.value,
                com.example.carlauncher.util.VirtualPane.zoomedPkg
            ).distinct()
            val hadState = AppPanes.hasAnything() || AppPanes.freeformApp.value != null ||
                paneZoomState.value || com.example.carlauncher.util.VirtualPane.zoomed ||
                com.example.carlauncher.util.VirtualPane.zoomedPkg != null
            if (!hadState && pkgs.isEmpty()) return
            paneZoomState.value = false
            paneHidden = false
            pinnedApp = false
            com.example.carlauncher.util.VirtualPane.zoomed = false
            com.example.carlauncher.util.VirtualPane.zoomedPkg = null
            AppPanes.clearFreeform()
            AppPanes.close()
            if (pkgs.isNotEmpty()) {
                Thread {
                    // 只撤销“拉回容器屏”的守护，不在这里把应用搬到前台；
                    // 等用户下一次点它时再由全屏启动流程把 task 搬回主屏并还原全屏。
                    pkgs.forEach { pkg ->
                        runCatching {
                            com.example.carlauncher.util.VirtualPane.releaseContainerGuard(pkg)
                        }
                    }
                }.apply { isDaemon = true; name = "leave-container" }.start()
            }
        }

        // 编辑中删掉容器格，要等编辑结束（完成或取消）后再清理：
        // 取消编辑会恢复格子，那时容器里的应用还在，不该被提前撤掉。
        val homeBoxesForPane = com.example.carlauncher.ui.home.HomeLayoutsRuntime.boxes.value
        val homeHasPaneBox = homeBoxesForPane == null || homeBoxesForPane.any { it.isPane }
        val layoutEditing = com.example.carlauncher.ui.home.LayoutEdit.active.value
        LaunchedEffect(homeHasPaneBox, layoutEditing) {
            if (!homeHasPaneBox && !layoutEditing) dropContainerWithoutPane()
        }

        /**
         * 回首页：容器里的应用全部退到后台，运行栏图标留着。
         *
         * 自由窗口那一路不能只"缩回格子"——窗口还在屏上，用户看得见。
         * 顺序必须是**先摆回格子尺寸、再发 HOME**：反过来的话，窗口已经
         * 隐藏了再 resize，系统会把窗口重新显示出来（实测如此）。
         */
        fun goHome() {
            // 正在编辑版式时按主页 = 先结束编辑（照常保存这一轮改动）
            exitLayoutEdit()
            page = Page.HOME
            focused = false
            // 容器里的应用正在主屏全屏：把它搬回容器屏。
            // 搬的是同一个 task，画面接着上一帧走，不是杀掉重开。
            val wasPaneFull = paneZoomState.value
            paneZoomState.value = false
            if (wasPaneFull) (ctx as? MainActivity)?.paneBackNow()
            val tid = AppPanes.freeformTask
            // 虚拟屏容器什么都不用做：它的画面就长在首页这一页里，
            // 翻回首页它自然就在。只有系统自由窗口需要"藏起来/摆回去"。
            val ff = AppPanes.freeformApp.value
            if (ff == null) return
            if (pinnedApp) {
                // 常驻的容器应用：回到首页就摆回原位继续显示，不重开
                paneHidden = false
                if (tid > 0) {
                    val b = areaBounds(false)
                    Thread {
                        runCatching {
                            com.example.carlauncher.util.FreeformLauncher
                                .bringToFront(ctx, ff, b.left, b.top, b.right, b.bottom)
                        }
                    }.apply { isDaemon = true; name = "home-restore" }.start()
                }
            } else {
                // 临时的：回首页就是退后台
                paneHidden = true
                if (tid > 0) {
                    Thread {
                        runCatching {
                            val b = areaBounds(false)
                            com.example.carlauncher.util.FreeformLauncher
                                .resize(tid, b.left, b.top, b.right, b.bottom)
                            com.example.carlauncher.util.FreeformLauncher.hideToBack()
                        }
                    }.apply { isDaemon = true; name = "home-hide" }.start()
                }
            }
        }

        /**
         * 车机原生「主页」键 → 回首页。
         *
         * Activity 每收到一次 HOME 就 +1，这里统一交给 goHome()：页面回首页、
         * 全屏容器缩回、容器摆回格子 —— 和底栏左边那个小房子是同一套动作，
         * 不会出现两处逻辑各走一半。
         */
        val homeHits = (ctx as? MainActivity)?.homeHits
        if (homeHits != null) {
            LaunchedEffect(homeHits.value) {
                if (homeHits.value > 0) goHome()
            }
        }

        // 编辑版式时按返回键 = 退出编辑（照常保存这一轮改动），不切页也不弹"已在主页"
        androidx.activity.compose.BackHandler(
            enabled = com.example.carlauncher.ui.home.LayoutEdit.active.value
        ) { exitLayoutEdit() }

        /**
         * 把一个应用放进容器。
         *
         * 现在这份只剩一条用途：首页容器那个绑定的应用（导航/用户指定）。
         * 其余所有入口走 [launchFull]，一律全屏。
         */
        fun openInContainer(pkg: String, expand: Boolean, pane: Boolean = false) {
            // expand 以前表示"塞进容器并放大到整屏"，那条路已经停用了：
            // 除首页容器外，应用都按系统默认全屏打开。
            if (expand) {
                RunningApps.note(pkg)
                focused = false
                page = Page.HOME
                AppRepository.launch(ctx, pkg)
                return
            }
            // 当前版式里没有容器格（比如比亚迪首屏），不管调用方是不是点名
            // "放进首页容器"，都只能退化成普通全屏打开；AppPanes 置了状态却
            // 没人画，用户看到的就是"点了应用没反应"。
            if (!com.example.carlauncher.ui.home.PageLayouts.homeHasPane(ctx)) {
                val stalePkgs = listOfNotNull(AppPanes.primary.value, AppPanes.freeformApp.value)
                    .distinct()
                AppPanes.clearFreeform()
                AppPanes.close()
                paneZoomState.value = false
                com.example.carlauncher.util.VirtualPane.zoomed = false
                com.example.carlauncher.util.VirtualPane.zoomedPkg = null
                focused = false
                page = Page.HOME
                if (stalePkgs.isEmpty()) {
                    AppRepository.launch(ctx, pkg)
                } else {
                    // 先把旧容器残留（root 守护 + 虚拟屏上的 task）撤干净，再全屏拉起；
                    // 否则新拉起的窗口会被旧守护立刻拽回看不见的容器屏。
                    Thread {
                        stalePkgs.forEach { stale ->
                            runCatching {
                                com.example.carlauncher.util.VirtualPane.leaveContainer(ctx, stale)
                            }
                        }
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            AppRepository.launch(ctx, pkg)
                        }
                    }.apply { isDaemon = true; name = "full-no-pane" }.start()
                }
                return
            }
            paneHidden = false
            // 不计全屏 = 就是首页容器绑定的那个（导航等），切页时它不退
            pinnedApp = !expand
            RunningApps.note(pkg)
            page = Page.HOME
            focused = expand
            val mode = Prefs.launchMode(ctx, pkg)
            // 虚拟屏只留给首页那个展示位（pane=true，导航/用户绑定在首页的应用）
            // 和用户显式点名"虚拟屏"的应用。其余一律全屏 —— "自动"不再等于"塞进虚拟屏"，
            // 车机上被系统改投、触摸要 root 注入那套问题太多。
            if (pane || mode == Prefs.MODE_VIRT) {
                // 先看检测结果：无 Root 能力检测通过就直接走标准容器，不碰 su；
                // 只有检测已确认当前系统无 Root 不支持容器时，才在用户点开容器时申请 Root。
                val standard = com.example.carlauncher.util.ContainerProbe.isStandard(ctx)
                if (!standard && !com.example.carlauncher.util.RootShell.isKnownRooted()) {
                    if (containerEnabling) return
                    containerEnabling = true
                    val checking = com.example.carlauncher.util.ContainerProbe.uiState(ctx) ==
                        com.example.carlauncher.util.ContainerProbe.UiState.CHECKING
                    Toast.makeText(
                        ctx,
                        if (checking) "正在检测容器能力…" else "检测到容器需要 Root，正在申请权限…",
                        Toast.LENGTH_LONG
                    ).show()
                    Thread {
                        val cap = runCatching {
                            com.example.carlauncher.util.ContainerProbe.probe(ctx)
                        }.getOrDefault("")
                        val standardNow = cap == "standard"
                        val ok = if (standardNow) true else runCatching {
                            com.example.carlauncher.util.RootShell.reset()
                            com.example.carlauncher.util.RootShell.grant()
                        }.getOrDefault(false)
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            containerEnabling = false
                            if (standardNow) {
                                Prefs.setContainerMode(ctx, true)
                                containerState = com.example.carlauncher.util.ContainerProbe.uiState(ctx)
                                openInContainer(pkg, expand = false, pane = true)
                            } else if (ok) {
                                com.example.carlauncher.util.ContainerProbe.markRootGranted(ctx)
                                Prefs.setContainerMode(ctx, true)
                                containerState = com.example.carlauncher.util.ContainerProbe.uiState(ctx)
                                runCatching { com.example.carlauncher.util.InputDaemon.warmUp(ctx) }
                                openInContainer(pkg, expand = false, pane = true)
                            } else {
                                com.example.carlauncher.util.ContainerProbe.markRootFailed(ctx)
                                containerState = com.example.carlauncher.util.ContainerProbe.uiState(ctx)
                                val label = appLabelOf(ctx, pkg)
                                AppPanes.clearFreeform()
                                AppPanes.close()
                                focused = false
                                Toast.makeText(
                                    ctx,
                                    "车机系统没有授予 root，「$label」用不了容器，已按全屏打开",
                                    Toast.LENGTH_LONG
                                ).show()
                                runCatching {
                                    AppRepository.launchIntent(ctx, pkg)?.let { ctx.startActivity(it) }
                                }
                            }
                        }
                    }.apply { isDaemon = true; name = "pane-root-grant" }.start()
                    return
                }
                if (!standard) {
                    Prefs.setContainerMode(ctx, true)
                    containerState = com.example.carlauncher.util.ContainerProbe.uiState(ctx)
                }
                AppPanes.clearFreeform()
                AppPanes.open(ctx, pkg)
                return
            }
            AppPanes.clearFreeform()
            AppPanes.close()
            focused = false
            AppRepository.launch(ctx, pkg)
        }

        /**
         * 确认某个应用进不了容器：记进黑名单、收掉容器、改用全屏打开。
         * [mark] 为 false 表示用户自己点的"全屏"，不判死。
         */
        fun openFullscreenInstead(pkg: String, mark: Boolean) {
            val label = appLabelOf(ctx, pkg)
            if (mark) Prefs.markSplitBad(ctx, pkg, true)
            // 清理残留（force-stop 或把 task 搬回全屏）要跑 shell，绝不能再压在
            // 主线程上：没 root 的机器上一条 am 能卡十几秒，界面直接冻住 ——
            // TS10 上"整个桌面卡死、只能重启"就是这么来的。
            val cleanup: () -> Unit = {
                runCatching {
                    if (mark) {
                        com.example.carlauncher.util.PaneShell.forceStop(ctx, pkg)
                    } else {
                        com.example.carlauncher.util.VirtualPane.restoreTask(ctx, pkg)
                    }
                }
            }
            if (AppPanes.secondary.value == pkg) AppPanes.closeSplit() else AppPanes.close()
            AppPanes.clearFreeform()
            focused = false
            if (mark) {
                Toast.makeText(ctx, "「$label」不支持放进容器，已改为全屏打开", Toast.LENGTH_LONG).show()
            }
            Thread {
                cleanup()
                runCatching {
                    com.example.carlauncher.util.UserLaunch.mark()
                    AppRepository.launchIntent(ctx, pkg)?.let { ctx.startActivity(it) }
                }
            }.apply { isDaemon = true; name = "full-instead" }.start()
        }

        /**
         * 应用面板 / 运行栏启动应用：一律默认全屏。
         *
         * 容器只剩首页那一个展示位，其余应用不再塞进虚拟屏或自由窗口 ——
         * 这套多窗口玩法在这台车机上问题太多（跨屏启动被改投、触摸要 root
         * 注入、输入法只认主屏）。分屏等功能之后再单独研究。
         */
        fun launchFull(pkg: String) {
            // 只有"首页那一格里现在真跑着这个应用"才走搬移那条路：把容器里
            // 那一份 task 整个搬到主屏，进程和导航进度都留着。
            //
            // 以前这里按"容器绑定的是谁"判断，于是只要用户在设置里把某个
            // 应用绑到首页容器，从应用页点它就又被塞回虚拟屏（网易云就是这么
            // 打开成虚拟屏的）。现在改成看实际状态：不在格子里的应用一律全屏。
            val panePkg = AppPanes.primary.value
            val paneDisplayId = AppPanes.screenOf(true)?.displayId ?: -1
            // "AppPanes 里记着这个包"不等于"它现在真的在容器里"：进程重启、
            // 版式里删掉容器格、换主题之后，状态可能已经过期。必须同时有活着的
            // 容器屏和当前首页的容器格，才允许走"把 task 从容器搬到主屏"这条路。
            val paneUsable = panePkg != null && panePkg == pkg && paneDisplayId > 0 &&
                com.example.carlauncher.ui.home.PageLayouts.homeHasPane(ctx)
            if (paneUsable) {
                // 没有 root 时别走"把容器里那份 task 搬到主屏"：搬不动，下面必然
                // 判定失败然后复位，用户看到的就是"打开全屏又自己跳回桌面"。
                // 这种机器上直接把容器收掉，按普通全屏重新拉开。
                if (!com.example.carlauncher.util.ContainerProbe.isStandard(ctx) &&
                    !com.example.carlauncher.util.RootShell.isKnownRooted()
                ) {
                    AppPanes.clearFreeform()
                    AppPanes.close()
                    focused = false
                    page = Page.HOME
                    runCatching {
                        AppRepository.launchIntent(ctx, pkg)?.let { ctx.startActivity(it) }
                    }
                    return
                }
                // 容器里**那一份** task 搬到主屏全屏：不是再起一个实例
                openInContainer(pkg, expand = false, pane = true)
                paneZoomState.value = true
                // 从这一刻到回程搬完，容器里"应用不在本屏"是正确状态（它在主屏全屏），
                // 容器的落点自愈不能把它当成跑丢了去重开。
                com.example.carlauncher.util.VirtualPane.zoomed = true
                com.example.carlauncher.util.VirtualPane.zoomedPkg = pkg
                val t0 = System.currentTimeMillis()
                Thread {
                    // 只是让出一次组合帧：应用是否已落到容器屏由 toMainScreen 自己重试判断，
                    // 不再固定干等 1.3 秒（实测查表 + 搬移本身就 1.5 秒上下）。
                    android.os.SystemClock.sleep(120)
                    val vid = AppPanes.screenOf(true)?.displayId ?: -1
                    val ok = com.example.carlauncher.util.VirtualPane.toMainScreen(pkg, vid)
                    android.util.Log.i(
                        "MainActivity",
                        "全屏切换耗时 ${System.currentTimeMillis() - t0}ms ok=$ok"
                    )
                    // 自愈：搬完之后桌面如果还是前台（应用没盖上来），或者搬移本身失败，
                    // 标记就必须撤掉。否则左侧那层"正在全屏运行"会一直挂着，后面再想
                    // 打全屏也没有任何反应 —— 只能重启桌面才恢复。实测踩过这个坑。
                    //
                    // 原来是固定睡 1.2 秒就看 desktopVisible —— 慢一点的机器上
                    // 应用还没盖上来就被判"没成立"，直接复位，于是"打开全屏又
                    // 跳回桌面"。改成轮询：最多等 6 秒，应用一上来就收工。
                    var waited = 0L
                    while (ok && AppPanes.desktopVisible && waited < 6000L) {
                        android.os.SystemClock.sleep(500L)
                        waited += 500L
                    }
                    if (!ok || AppPanes.desktopVisible) {
                        android.util.Log.i(
                            "MainActivity",
                            "全屏未成立 ok=$ok desktopVisible=${AppPanes.desktopVisible} " +
                                "wait=${waited}ms -> 复位"
                        )
                        // 去程失败不能把用户留在桌面上"点了没反应"：先把容器状态
                        // 彻底撤掉（尤其是 primary，否则下次点击还会进同一段失败逻辑），
                        // 再把已有 task 还原成普通全屏并拉到前台。
                        // restoreTask/startActivity 都会 fork root shell，继续放后台线程。
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            paneZoomState.value = false
                            com.example.carlauncher.util.VirtualPane.zoomed = false
                            com.example.carlauncher.util.VirtualPane.zoomedPkg = null
                            AppPanes.clearFreeform()
                            AppPanes.close()
                        }
                        Thread {
                            runCatching {
                                com.example.carlauncher.util.VirtualPane.restoreTask(ctx, pkg)
                            }
                            runCatching {
                                AppRepository.launchIntent(ctx, pkg)?.let { ctx.startActivity(it) }
                            }
                        }.apply { isDaemon = true; name = "pane-fallback" }.start()
                    }
                }.apply { isDaemon = true; name = "pane-full" }.start()
                return
            }
            // 容器状态过期：先清干净再按普通应用打开。否则后面每次点它都会
            // 重复同一段失败逻辑，而应用其实好好躺在最近任务里。
            if (panePkg == pkg) {
                AppPanes.clearFreeform()
                AppPanes.close()
                com.example.carlauncher.util.VirtualPane.zoomed = false
                com.example.carlauncher.util.VirtualPane.zoomedPkg = null
                paneZoomState.value = false
                RunningApps.note(pkg)
                focused = false
                page = Page.HOME
                // 撤销容器守护并把旧 task 还原成全屏后，再重新拉起；不然会被旧守护
                // 拖回已经没人显示的容器屏。
                Thread {
                    runCatching {
                        com.example.carlauncher.util.VirtualPane.leaveContainer(ctx, pkg)
                    }
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        AppRepository.launchFromTap(ctx, pkg)
                    }
                }.apply { isDaemon = true; name = "full-stale-pane" }.start()
                return
            }
            RunningApps.note(pkg)
            focused = false
            page = Page.HOME
            AppRepository.launchFromTap(ctx, pkg)
        }

        /** 兼容旧调用点 */
        fun launchIntoContainer(pkg: String) = launchFull(pkg)

        /** 启动用户指定的音乐应用本体 */
        fun openMusicApp(preferCurrentSource: Boolean = false) {
            // 语音命令优先按桌面当前显示的音源打开；设置页选源后则尊重刚保存的选择。
            val app = if (preferCurrentSource) {
                com.example.carlauncher.music.MusicEngine.currentSource(ctx)
            } else {
                com.example.carlauncher.music.MusicEngine.current(ctx)
            }
            if (app == null) {
                Toast.makeText(ctx, "没找到音乐应用，先到应用里装一个", Toast.LENGTH_LONG).show()
                return
            }
            if (!preferCurrentSource) Prefs.setMusicApp(ctx, app.pkg)
            runCatching { com.example.carlauncher.music.AudioArbiter.handOverTo(app.pkg) }
            launchFull(app.pkg)
        }



        fun openSplitWithMusic() {
            val right = Prefs.splitRight(ctx) ?: com.example.carlauncher.music.MusicEngine.current(ctx)?.pkg
            if (right.isNullOrBlank()) {
                Toast.makeText(ctx, "先到应用里选一个音乐应用", Toast.LENGTH_SHORT).show()
                return
            }
            Prefs.setSplitRight(ctx, right)
            AppPanes.openSplit(right)
        }

        fun navigationPackage(): String? =
            Prefs.containerApp(ctx)
                ?: com.example.carlauncher.nav.NavEngine.current(ctx)
                    ?.let { com.example.carlauncher.nav.NavEngine.pkgOf(ctx, it) }
                ?: AppRepository.findNavigator(ctx)

        fun startNavigation() {
            // 容器绑定的应用优先；没绑定才按导航引擎挑
            val pkg = navigationPackage()
            if (pkg == null) {
                Toast.makeText(ctx, "还没安装地图应用", Toast.LENGTH_SHORT).show()
                return
            }
            // 首页容器里展开成"只占左边那一块"，不铺满
            openInContainer(pkg, expand = false, pane = true)
        }

        /** 无 Root 退路：不依赖容器的标准全屏导航（普通 Intent，不探测/申请 Root） */
        fun launchNavigationFull() {
            val pkg = navigationPackage()
            if (pkg == null) {
                Toast.makeText(ctx, "还没安装地图应用", Toast.LENGTH_SHORT).show()
                return
            }
            focused = false
            RunningApps.note(pkg)
            page = Page.HOME
            runCatching { AppRepository.launchFromTap(ctx, pkg) }
        }

        /**
         * 点「授权并启用」：先复核无 Root 能力检测，只有检测确认必须 Root 才申请授权。
         * 检测发现当前 ROM 本身支持无 Root 容器时，不会弹 su，直接开启。
         */
        fun enableContainerFromHome() {
            if (containerEnabling) return
            containerEnabling = true
            Toast.makeText(
                ctx,
                "检测到当前系统需要 Root，正在申请，屏幕弹授权框就点『允许』",
                Toast.LENGTH_LONG
            ).show()
            Thread {
                val cap = runCatching {
                    com.example.carlauncher.util.ContainerProbe.probe(ctx)
                }.getOrDefault("")
                val standard = cap == "standard"
                val ok = if (standard) true else runCatching {
                    com.example.carlauncher.util.RootShell.reset()
                    com.example.carlauncher.util.RootShell.grant()
                }.getOrDefault(false)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    containerEnabling = false
                    when {
                        standard -> {
                            Prefs.setContainerMode(ctx, true)
                            containerState = com.example.carlauncher.util.ContainerProbe.uiState(ctx)
                            Toast.makeText(
                                ctx, "检测通过：当前系统无需 Root，已开启应用容器", Toast.LENGTH_LONG
                            ).show()
                        }
                        ok -> {
                            com.example.carlauncher.util.ContainerProbe.markRootGranted(ctx)
                            Prefs.setContainerMode(ctx, true)
                            containerState = com.example.carlauncher.util.ContainerProbe.uiState(ctx)
                            runCatching { com.example.carlauncher.util.InputDaemon.warmUp(ctx) }
                            Toast.makeText(ctx, "已开启应用容器", Toast.LENGTH_SHORT).show()
                        }
                        else -> {
                            com.example.carlauncher.util.ContainerProbe.markRootFailed(ctx)
                            containerState = com.example.carlauncher.util.ContainerProbe.uiState(ctx)
                            Toast.makeText(
                                ctx,
                                "没有获得 Root 权限，容器暂时用不了；仍可使用全屏导航和桌面其它功能",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }.apply { isDaemon = true; name = "enable-container" }.start()
        }

        fun onDockSelect(key: String) {
            // 底栏那个"首页"tab 也走这里（左侧小房子才是 onHome），
            // 回首页要按"恢复容器"的路径处理，不能当成切页把应用收掉。
            if (key == com.example.carlauncher.ui.components.DockKey.HOME) {
                goHome()
                return
            }
            focused = false
            // 切到别的页面 = 自由窗口先让位（否则它盖住音乐/应用页）。
            // 常驻的只是暂时收起来，回首页还摆回去，不重开。
            // 虚拟屏那一路不用管：画面在首页页面里，页面滑走它自己就出去了。
            if (freeformApp != null) {
                paneHidden = true
                val tid = AppPanes.freeformTask
                if (tid > 0) {
                    Thread {
                        runCatching { com.example.carlauncher.util.FreeformLauncher.hideToBack() }
                    }.apply { isDaemon = true; name = "dock-hide" }.start()
                }
            }
            page = when (key) {
                com.example.carlauncher.ui.components.DockKey.MUSIC -> Page.MUSIC
                com.example.carlauncher.ui.components.DockKey.APPS -> Page.APPS
                com.example.carlauncher.ui.components.DockKey.SETTINGS -> Page.SETTINGS
                else -> Page.HOME
            }
        }

        /**
         * 底栏上的"功能键"：返回 / 音量 / 关屏 / 日夜 / 后台应用。
         *
         * 这些格子和常驻页一样只是入口，动作在这里统一执行 —— 底栏本身不碰系统
         * 能力，主题换了、格子挪了都不影响。
         */
        fun runDockAction(kind: com.example.carlauncher.data.DockKind) {
            val shell: (String, String) -> Unit = { cmd, _ ->
                val exec = {
                    Thread {
                        com.example.carlauncher.util.RootShell.fire(cmd)
                    }.apply { isDaemon = true; name = "dock-action" }.start()
                }
                if (com.example.carlauncher.util.RootShell.isKnownRooted()) {
                    exec()
                } else {
                    com.example.carlauncher.util.RootShell.requestRootAsync(ctx, "底栏功能") { ok ->
                        if (ok) exec()
                    }
                }
            }
            when (kind) {
                com.example.carlauncher.data.DockKind.BACK -> {
                    // 桌面自己的窗口在前台时直接把返回交给 Activity 的 Back 回调，
                    // 不再起 root 进程跑 `input keyevent 4`（实测那一条要 ~450ms）。
                    // 只有自由窗口（容器应用）还浮在桌面上时，返回键才需要注入给那个窗口。
                    val freeformVisible =
                        com.example.carlauncher.data.AppPanes.freeformApp.value != null &&
                            !paneHidden && !paneZoomState.value
                    if (freeformVisible) {
                        shell("input keyevent 4", "注入不了返回键")
                    } else {
                        (ctx as? MainActivity)?.onBackPressedDispatcher?.onBackPressed()
                    }
                }
                com.example.carlauncher.data.DockKind.SCREEN -> shell("input keyevent 26", "关不了屏")
                com.example.carlauncher.data.DockKind.VOLUP, com.example.carlauncher.data.DockKind.VOLDN -> {
                    runCatching {
                        val am = ctx.getSystemService(android.content.Context.AUDIO_SERVICE)
                            as android.media.AudioManager
                        am.adjustStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC,
                            if (kind == com.example.carlauncher.data.DockKind.VOLUP)
                                android.media.AudioManager.ADJUST_RAISE
                            else android.media.AudioManager.ADJUST_LOWER,
                            android.media.AudioManager.FLAG_SHOW_UI
                        )
                    }
                }
                com.example.carlauncher.data.DockKind.NIGHT -> {
                    val dark = com.example.carlauncher.theme.isNightNow(ctx)
                    com.example.carlauncher.theme.ThemePrefs.setMode(
                        ctx,
                        if (dark) com.example.carlauncher.theme.ThemeMode.LIGHT
                        else com.example.carlauncher.theme.ThemeMode.DARK
                    )
                    com.example.carlauncher.theme.ThemeSignal.notifyChanged()
                }
                com.example.carlauncher.data.DockKind.RUNNING -> runningPanel = true
                else -> Unit
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                // 顶部下滑：只留左半屏那条"把系统顶栏拉出来"。
                // 右半屏原来会去展开系统快捷面板，这一套在这台 ROM 上已经不用了
                // （面板拉出来也没什么可点的），右半边直接不接管，让事件照常往下传。
                .pointerInput(Unit) {
                    val edgePx = 26.dp.toPx()
                    val triggerPx = 30.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (down.position.y > edgePx) return@awaitEachGesture
                        if (down.position.x >= size.width / 2f) return@awaitEachGesture
                        var dy = 0f
                        var dx = 0f
                        var claimed = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUpIgnoreConsumed()) break
                            val d = change.positionChange()
                            dy += d.y
                            dx += d.x
                            if (!claimed && dy > viewConfiguration.touchSlop &&
                                dy > kotlin.math.abs(dx)
                            ) {
                                claimed = true
                            }
                            // 判定成"向下拉顶栏"之后才吃事件，向下的点击、左右滑都不拦
                            if (claimed) change.consume()
                        }
                        if (claimed && dy > triggerPx) {
                            // 只是把系统顶栏亮出来，这时别再叠自己那条
                            sysBarOn = true
                            expandStatusPanel(ctx, true)
                        }
                    }
                }
        ) {
            // ---- 底：整屏壁纸 ----
            WallpaperLayer(Modifier.fillMaxSize())

            // 应用页/小部件页不再压底色：用户要的是壁纸原样透出来。
            // 以前这里铺一层 t.bg（实景底 0.30、其它 0.62）来保证文字可读，
            // 代价是整页被蒙了一层灰 —— 应用页最明显，看着像"多了个底板"。
            // 现在直接让壁纸过来；个别亮壁纸压不住字的时候再局部加描边，
            // 而不是整页盖一块。

            Column(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // 在图层 lambda 里读动画状态：启动渐显只更新图层属性，
                        // 不再带动整个根布局 800ms 每帧重组。
                        val b = bootAnim.value
                        alpha = b
                        translationY = (1f - b) * bootShiftPx
                    }
            ) {
                // ---- 顶：状态栏（半透明，压在壁纸上） ----
                StatusBar(
                    onWallpaper = true,
                    // 首页大时钟只替代附加日期和天气，顶栏左侧保留时间。
                    hideDateWeather = page == Page.HOME && !focused && !layoutEditing &&
                        homeBoxesForPane?.any { it.key == com.example.carlauncher.ui.home.FreeLayouts.CLOCK } == true,
                    barAlpha = statusAlpha,
                    // barAlpha 只影响背景条，文字照样画；系统顶栏在的时候整条一起隐掉
                    modifier = Modifier.padding(top = 4.dp).alpha(if (sysBarOn) 0f else 1f)
                        // 正在编辑版式时，点顶栏任意位置 = 退出编辑（不触发顶栏自己的点击）
                        .exitEditOnTap(
                            com.example.carlauncher.ui.home.LayoutEdit.active.value
                        ) { exitLayoutEdit() },
                    onUsbClick = {
                        // 插着盘就是"要听歌"：切到音乐页并把音源交给 U 盘。
                        // 没歌（空盘/全是视频）时只切页，别弹一句吓人的 toast。
                        page = Page.MUSIC
                        val c = ctx
                        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                            val list = com.example.carlauncher.data.UsbStorage.trackList(c)
                            if (list.isNotEmpty() &&
                                !com.example.carlauncher.music.UsbPlayer.state.value.active
                            ) {
                                com.example.carlauncher.data.MediaRepo.pauseOthers(c)
                                com.example.carlauncher.music.UsbPlayer.resume(c, list)
                            }
                        }
                    },
                    // 时间右边那枚"运行中的应用"入口，面板往上盖在壁纸层之上
                    onRunning = { runningPanel = true }
                )

                // ---- 中：页面 + 应用容器 ----
                // 二指缩放松手后的回弹动画要跑在组合外
                val pinchScope = rememberCoroutineScope()
                // 页面内容区的窗口坐标，用于把触摸点换算到窗口坐标后判断是否落在容器里
                val pageCoords = remember {
                    mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null)
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        // 进 / 出版式编辑时整体缩一下再回弹（LayoutEdit.pulse）。
                        // 用 graphicsLayer 的 lambda 读值，动画每帧只重画不重组。
                        .graphicsLayer {
                            // 平时是 1；两指张合时跟着手指缩，松手弹回。
                            // 进/出版式编辑那一下的脉冲（0.955 → 1）也乘在这里。
                            val p = com.example.carlauncher.ui.home.LayoutEdit.pulse.value *
                                com.example.carlauncher.ui.home.LayoutEdit.pinch.value
                            scaleX = p
                            scaleY = p
                        }
                        .onGloballyPositioned { pageCoords.value = it }
                        // 两指**捏/撑**：
                        //   小幅张合 → 页面本身就是缩放（松手弹回，什么也不发生）；
                        //   张合超过 PINCH_TRIGGER → 弹回原大小并进首页版式编辑。
                        //
                        // 用 Initial 阶段观察、**不消费**：pager 的滑页手势照常走，
                        // 我们只是"看见"两根手指在张合。单指点按、两指轻碰（间距几乎不变）
                        // 都不会误进编辑 —— 这也是之前"一碰就进编辑"的老毛病。
                        //
                        // 但容器（高德地图等）里的多指手势必须留给容器自己：手指落在
                        // 容器矩形内时整轮手势不参与页面缩放，也不消费事件，让 TextureView
                        // 收到完整的多指序列；只有容器外的张合才触发页面缩放/编辑。
                        .pointerInput(page) {
                            var baseDist = -1f
                            // 最后一次有效的两指距离：松手时拿它和基线比，
                            // 判断这一轮到底是"真张合"还是"手抖"
                            var lastDist = -1f
                            var pinching = false
                            // 双指一旦出现，这一轮剩下的所有事件都不再往下发。
                            //
                            // 只"观察"是不够的：卡片上的 clickable 是拿**第一根手指**
                            // 的 down/up 判点击的，第二根手指落下来它并不知情 —— 两指
                            // 一捏、先抬起的那根手指就成了"点了一下"，于是缩放手势
                            // 顺手把音乐打开了。所以在 Initial 阶段直接把事件消费掉，
                            // clickable 在 waitForUpOrCancellation 里看到 isConsumed
                            // 就取消，点击不会发生；pager 的双指滚动也一起停掉（本来
                            // 双指也不该翻页）。单指全程不消费，点按和滑页照旧。
                            var grabbing = false
                            // 本轮手势（从第一根手指按下到全部抬起）是否属于容器
                            var gestureActive = false
                            var containerGesture = false
                            fun inContainer(pos: androidx.compose.ui.geometry.Offset): Boolean {
                                val coords = pageCoords.value ?: return false
                                val win = runCatching { coords.localToWindow(pos) }.getOrNull()
                                    ?: return false
                                return com.example.carlauncher.ui.PaneTouchRegions.contains(win.x, win.y)
                            }
                            awaitPointerEventScope {
                                while (true) {
                                    val e = awaitPointerEvent(
                                        androidx.compose.ui.input.pointer.PointerEventPass.Initial
                                    )
                                    val down = e.changes.filter { it.pressed }
                                    if (!gestureActive && down.isNotEmpty()) {
                                        gestureActive = true
                                        containerGesture = down.any { inContainer(it.position) }
                                        if (containerGesture) {
                                            grabbing = false
                                            pinching = false
                                            baseDist = -1f
                                            lastDist = -1f
                                        }
                                    }
                                    if (containerGesture) {
                                        // 容器手势：不消费、不缩放、不触发版式编辑，
                                        // 事件继续交给 AndroidView/TextureView 里的应用。
                                        if (down.isEmpty()) {
                                            gestureActive = false
                                            containerGesture = false
                                        }
                                        continue
                                    }
                                    if (down.size >= 2) grabbing = true
                                    if (grabbing) e.changes.forEach { it.consume() }
                                    if (down.isEmpty()) grabbing = false
                                    if (down.size >= 2) {
                                        val a = down[0].position
                                        val b = down[1].position
                                        val d = kotlin.math.hypot(a.x - b.x, a.y - b.y)
                                        // 坐标没就绪的帧直接丢：有一指还在原点，或者
                                        // 两指几乎贴在一起（拇指和食指捏着同一处，距离
                                        // 太小做除法会把噪声放大成整屏的缩放）
                                        val ready = a != androidx.compose.ui.geometry.Offset.Zero &&
                                            b != androidx.compose.ui.geometry.Offset.Zero &&
                                            d > 24f
                                        if (ready) {
                                            lastDist = d
                                            if (baseDist <= 0f) {
                                                baseDist = d
                                            } else {
                                                val s = (d / baseDist).coerceIn(
                                                    com.example.carlauncher.ui.home.LayoutEdit.PINCH_MIN,
                                                    com.example.carlauncher.ui.home.LayoutEdit.PINCH_MAX
                                                )
                                                // 单帧跳变 0.3 以上不可能是手指张合出来的，
                                                // 是丢掉的那一帧在补坐标，忽略
                                                val prev = com.example.carlauncher.ui.home.LayoutEdit.pinch.value
                                                if (kotlin.math.abs(s - prev) <= 0.3f) {
                                                    com.example.carlauncher.ui.home.LayoutEdit.pinch.value = s
                                                }
                                                pinching = true
                                            }
                                        }
                                    } else if (pinching) {
                                        // 手指撤到一根以下：这一轮缩放结束。
                                        // 判定要在清空前算，否则永远比不了。
                                        val s = com.example.carlauncher.ui.home.LayoutEdit.pinch.value
                                        // 判定看绝对距离变化，不看比例：两指贴身时
                                        // 比例一点波动就超标，"一碰就进编辑"
                                        val far = baseDist > 0f && lastDist > 0f &&
                                            kotlin.math.abs(lastDist - baseDist) >=
                                            com.example.carlauncher.ui.home.LayoutEdit.PINCH_ABS
                                        pinching = false
                                        baseDist = -1f
                                        lastDist = -1f
                                        val scope = pinchScope
                                        scope.launch {
                                            val anim = androidx.compose.animation.core.Animatable(s)
                                            anim.animateTo(
                                                1f,
                                                androidx.compose.animation.core.tween(
                                                    200,
                                                    easing = androidx.compose.animation.core
                                                        .FastOutSlowInEasing
                                                )
                                            ) {
                                                com.example.carlauncher.ui.home.LayoutEdit
                                                    .pinch.value = value
                                            }
                                        }
                                        if (far && (page == Page.HOME || page == Page.MUSIC || page == Page.APPS) &&
                                            !com.example.carlauncher.ui.home.LayoutEdit.active.value
                                        ) {
                                            com.example.carlauncher.ui.home.LayoutEdit.request(
                                                when (page) {
                                                    Page.MUSIC -> com.example.carlauncher.ui.home.PageLayouts.MUSIC
                                                    Page.APPS -> com.example.carlauncher.ui.home.PageLayouts.APPS
                                                    else -> com.example.carlauncher.ui.home.PageLayouts.HOME
                                                }
                                            )
                                        }
                                    } else {
                                        baseDist = -1f
                                        lastDist = -1f
                                    }
                                    if (down.isEmpty()) {
                                        gestureActive = false
                                        containerGesture = false
                                    }
                                }
                            }
                        }
                ) {
                    // 三个常驻页左右滑动切换。设置页是盖在上面的独立层，不参与滑动。
                    // 小部件页已经从这一列里拿掉了：主页往右滑不该再多出一页。
                    //
                    // 翻页本身就是主题能力：山野是三页（首页/音乐/应用），比亚迪只有
                    // 首页 + 应用列表，而且不能横滑 —— 原厂那套没有"翻页"这回事，
                    // 应用列表是点底栏进去的。
                    val pagingOn = com.example.carlauncher.theme.LocalTheme.current.paging
                    // 三页还是三页（音乐页靠卡片点得进去），差别只在"能不能横滑翻"：
                    // 比亚迪那套没有翻页手势，全靠底栏和卡片跳转。
                    // 关闭横滑时把应用页挪到首页隔壁：这样预组合相邻页时，首页和应用页
                    // 互为邻居常驻内存，点底栏切页不用把整页重新组合/测量一遍。
                    val swipePages = remember {
                        if (pagingOn) listOf(Page.HOME, Page.MUSIC, Page.APPS)
                        else listOf(Page.HOME, Page.APPS, Page.MUSIC)
                    }
                    // 首帧之后再悄悄预热相邻页，避免把应用页的首次组合算进冷启动首帧
                    var preloadNeighbor by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        if (!pagingOn) {
                            delay(1200)
                            preloadNeighbor = true
                        }
                    }
                    // 首页在 pager 里的下标。下面所有"是不是首页"的判断都必须用它，
                    // 不能再写死 0 —— 加了左侧那一页之后首页不在第 0 位了。
                    val homeIdx = swipePages.indexOf(Page.HOME)
                    // 程序滚动的闸门：点底栏触发的动画期间忽略 pager 回报的位置，
                    // 否则 page 会被改成中间页，两段动画互相顶掉、翻到一半卡住。
                    var programmatic by remember { mutableStateOf(false) }
                    val pagerState = rememberPagerState(
                        initialPage = swipePages.indexOf(page).coerceAtLeast(0),
                        pageCount = { swipePages.size }
                    )
                    // 语音确认要等实际页面到位，避免仅改了目标页就播报成功。
                    LaunchedEffect(pagerState) {
                        snapshotFlow { pagerState.settledPage }.collect { index ->
                            (ctx as? MainActivity)?.let { host ->
                                host.settledPage = swipePages.getOrNull(index)
                                if (host.settledPage == Page.HOME) com.example.carlauncher.scene.SceneAssistant.onHome(host)
                            }
                        }
                    }
                    // 手动滑页 → 底栏高亮跟着走（设置页盖着时不动它）
                    LaunchedEffect(pagerState) {
                        snapshotFlow { pagerState.currentPage }.collect { i ->
                            val pg = swipePages[i.coerceIn(0, swipePages.size - 1)]
                            if (!programmatic && page != pg && page != Page.SETTINGS) page = pg
                        }
                    }
                    // 点底栏 / 程序里切页 → 滚到对应页。
                    // targetPage 已经是目标页就不重复滚，避免把用户滑到一半的页拉回去。
                    LaunchedEffect(page) {
                        if (page == Page.APPS) focused = false
                        val i = swipePages.indexOf(page)
                        if (i >= 0 && pagerState.targetPage != i) {
                            programmatic = true
                            try {
                                if (pagingOn) {
                                    pagerState.animateScrollToPage(i)
                                } else {
                                    // 比亚迪没有翻页手势，底栏/卡片跳页也不该横滑：
                                    // 直接把当前页收掉、显示目标页，等一帧也不做位移动画。
                                    pagerState.scrollToPage(i)
                                }
                            } finally {
                                programmatic = false
                            }
                        }
                    }

                    // 手势翻页时容器要让位。
                    //
                    // 容器是系统 freeform 窗口，画在桌面窗口之上，它不参与 pager 的
                    // 动画 —— 不收起来就会看到"窗口钉死在左边、页面从它底下滑过去"。
                    // 系统窗口没法逐帧跟手（一次 resize 就是几十毫秒），所以改成：
                    // 手一动就把窗口收走，滑回首页再原样摆回来。
                    LaunchedEffect(pagerState) {
                        snapshotFlow {
                            Triple(
                                pagerState.isScrollInProgress,
                                pagerState.currentPage,
                                pagerState.targetPage
                            )
                        }.collect { (scrolling, cur, target) ->
                            if (scrolling) {
                                // 只有自由窗口需要"收起来"；虚拟屏画面在页面里，跟着走就行
                                if (cur == homeIdx && target != homeIdx && !paneHidden && freeformApp != null) {
                                    paneHidden = true
                                    val tid = AppPanes.freeformTask
                                    if (tid > 0) {
                                        Thread {
                                            runCatching {
                                                com.example.carlauncher.util.FreeformLauncher.hideToBack()
                                            }
                                        }.apply { isDaemon = true; name = "swipe-hide" }.start()
                                    }
                                }
                            } else if (cur == homeIdx && paneHidden && pinnedApp) {
                                // 滑回首页停稳：把容器摆回原位（不重开）
                                goHome()
                            }
                        }
                    }

                    // 容器有两套实现，区别只在这个变量上：
                    //   hasVirtual  —— 虚拟屏，画面用 TextureView 画在 Compose 里，
                    //                  所以能跟着 pager 一起平移（真跟手）
                    //   hasFreeform —— 系统自由窗口，画在桌面之上，跟不了动画，
                    //                  只能用"收起/摆回"
                    // paneHidden 只对自由窗口有意义：虚拟屏的画面本来就在页面里，
                    // 页面滑走它自然跟着走，不需要（也不能）把它"藏"起来。
                    val hasVirtual = appPkg != null || leftWidget >= 0
                    val hasFreeform = freeformApp != null && !paneHidden
                    val hasContainer = (hasVirtual || hasFreeform) && page != Page.SETTINGS
                    // 从运行栏/应用面板点进来的应用是独立的全屏页：这一页没有别的内容
                    val onlyContainer = focused && hasContainer
                    // 这一格必须整棵树上只有一个实例（虚拟屏的输出面只能挂一个），
                    // 所以在这里 remember，首页内嵌和全屏页共用同一个 PaneState
                    val leftKey = if (leftWidget >= 0) "w:$leftWidget" else "a:${appPkg.orEmpty()}"
                    val leftPane = remember(leftKey) {
                        if (leftWidget >= 0) {
                            PaneState(left = true, pkg = "", label = "小部件", widgetId = leftWidget)
                        } else {
                            val p = appPkg.orEmpty()
                            PaneState(left = true, pkg = p, label = appLabelOf(ctx, p))
                        }
                    }
                    val rightKey = when {
                        paneCount != 2 -> ""
                        rightWidget >= 0 -> "w:$rightWidget"
                        splitPkg != null -> "a:${splitPkg.orEmpty()}"
                        else -> ""
                    }
                    val rightPane = remember(rightKey) {
                        if (rightKey.isEmpty()) null
                        else if (rightWidget >= 0) {
                            PaneState(left = false, pkg = "", label = "小部件", widgetId = rightWidget)
                        } else {
                            val p = splitPkg.orEmpty()
                            PaneState(left = false, pkg = p, label = appLabelOf(ctx, p))
                        }
                    }
                    var ratio by remember { mutableStateOf(Prefs.splitRatio(ctx)) }

                    // 让"回家 / 设置目的地"这类 Intent 落在容器那块虚拟屏上，
                    // 而不是在主屏另起一个高德 —— 否则点了右上角导航卡，左边的
                    // 地图毫无反应，看起来就是"导航卡控制不了容器"。
                    LaunchedEffect(hasVirtual, leftPane.displayId) {
                        com.example.carlauncher.nav.NavEngine.launchDisplay =
                            if (hasVirtual) leftPane.displayId else -1
                    }

                    if (page == Page.SETTINGS) {
                        SettingsScreen(
                            compact = compact,
                            onBack = {
                                // 设置页里可能刚点了「编辑某页布局」：那就回那一页，
                                // 而不是一律回首页（否则编辑层会挂在看不见的页上）
                                val want = com.example.carlauncher.ui.home.PageNav.pending.value
                                com.example.carlauncher.ui.home.PageNav.pending.value = null
                                page = when (want) {
                                    com.example.carlauncher.ui.home.PageLayouts.MUSIC -> Page.MUSIC
                                    com.example.carlauncher.ui.home.PageLayouts.APPS -> Page.APPS
                                    else -> Page.HOME
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (!onlyContainer) {
                        HorizontalPager(
                            state = pagerState,
                            // 容器放大时禁掉翻页：否则手一滑页面走了，容器还盖在整屏上
                            // 版式编辑时也禁掉：拖着卡片往边上走，很容易顺手把页翻走
                            userScrollEnabled = pagingOn && !paneZoomState.value &&
                                !com.example.carlauncher.ui.home.LayoutEdit.active.value,
                            // DiLink 没有横滑，把首页/应用页常驻为相邻页，切换不用重建页面；
                            // 山野仍按需组合，避免多页常驻增加内存和后台动画开销。
                            beyondBoundsPageCount = if (!pagingOn && preloadNeighbor) 1 else 0,
                            modifier = Modifier.fillMaxSize()
                        ) { idx ->
                            when (swipePages[idx]) {
                                Page.WIDGETS -> WidgetScreen(
                                    compact = compact,
                                    modifier = Modifier.fillMaxSize()
                                )

                                Page.HOME -> HomeDashboard(
                                    compact = compact,
                                    // 容器不在页面里画，而是由外层那个"跟手层"画 ——
                                    // 放进 pager 会在页面滑走时销毁 TextureView，画面直接黑掉
                                    containerOutside = hasVirtual && !focused,
                                    containerLabel = if ((hasVirtual && !focused) || (hasFreeform && !focused)) null else
                                        (freeformApp ?: appPkg)?.let { appLabelOf(ctx, it) },
                                    onBackToContainer = {
                                        (freeformApp ?: appPkg)?.let { launchIntoContainer(it) }
                                    },
                                    onStartNav = { startNavigation() },
                                    onOpenApps = { focused = false; page = Page.APPS },
                                    onOpenMusic = { openMusicApp(preferCurrentSource = true) },
                                    containerState = containerState,
                                    containerEnabling = containerEnabling,
                                    onEnableContainer = { enableContainerFromHome() },
                                    onOpenFullscreenNav = { launchNavigationFull() },
                                    modifier = Modifier.fillMaxSize()
                                )

                                Page.MUSIC -> MusicScreen(
                                    compact = compact,
                                    inSplit = false,
                                    onBackHome = { goHome() },
                                    onOpenApp = { openMusicApp() },
                                    modifier = Modifier.fillMaxSize()
                                )

                                Page.APPS -> AppDrawerScreen(
                                    compact = compact,
                                    onBack = {
                                // 设置页里可能刚点了「编辑某页布局」：那就回那一页，
                                // 而不是一律回首页（否则编辑层会挂在看不见的页上）
                                val want = com.example.carlauncher.ui.home.PageNav.pending.value
                                com.example.carlauncher.ui.home.PageNav.pending.value = null
                                page = when (want) {
                                    com.example.carlauncher.ui.home.PageLayouts.MUSIC -> Page.MUSIC
                                    com.example.carlauncher.ui.home.PageLayouts.APPS -> Page.APPS
                                    else -> Page.HOME
                                }
                            },
                                    onLaunch = { launchIntoContainer(it) },
                                    modifier = Modifier.fillMaxSize()
                                )

                                else -> Unit
                            }
                        }
                    }

                    // ---- 跟手层：容器画面跟着 pager 一起走 ----
                    //
                    // 虚拟屏的 TextureView 必须常驻（放进 pager 里，页面一滑走就被
                    // 销毁重建，画面直接黑掉）。所以它住在这层固定容器里，位置由
                    // pagerState 的进度逐帧算出来 —— 手滑到哪，画面就移到哪，
                    // 和页面内容是同一套位移，看起来就是一个东西。
                    // 设置页不是 pager 里的一页（它整块替换内容），pager 的进度
                    // 在那时没有意义：这层还按首页位置画着，就正好盖在设置页上。
                    // 所以只在"有 pager 的页面"上画。
                    if (hasVirtual && page != Page.SETTINGS && page != Page.WIDGETS &&
                        // 用户把容器那一格删掉了：就别再画它，不然"删了还在"
                        !(com.example.carlauncher.ui.home.HomeLayoutsRuntime.boxes.value
                            ?.none { it.isPane } == true)
                    ) {
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val d = androidx.compose.ui.platform.LocalDensity.current
                            val pageW = constraints.maxWidth.toFloat()
                            // 位置要相对首页算：首页在 index 1 时，停在首页应该是 0 偏移
                            //
                            // ⚠ 这一行一定不能提到组合期去算。
                            // 以前是 `val prog = pagerState.currentPage + offsetFraction - homeIdx`，
                            // 然后在 .offset {} 里用 —— 组合期读到 pager 状态，就等于
                            // 每滑一帧都把这一整块（含 AppPaneHost 全套：虚拟屏、分割条、
                            // 按钮、压暗幕）重组一遍，分配、测量、布局全来一次。
                            // 手指一动就掉帧，滑完才恢复，正是"滑动时总会卡一下"的来源。
                            // 现在把读取塞进 graphicsLayer 的 lambda：它只在绘制阶段执行，
                            // 状态变了只更新图层矩阵，不触发重组、也不重绘内容。
                            val lay = themeLayout()
                            // 容器朝哪边、占多宽、上下让多少，全从主题的首页版式读 ——
                            // 页面里那块留白和这里必须同一份数据，否则一定错位。
                            val spec = com.example.carlauncher.ui.home.HomeLayouts.of(
                                com.example.carlauncher.theme.resolvedTheme(ctx)
                            )
                            val split = if (compact) spec.pane.splitCompact else spec.pane.split
                            val availW = with(d) { pageW.toDp() - lay.pagePadH * 2 }
                            val contW =
                                if (onlyContainer) availW
                                else (availW - spec.pane.gap) * split / (split + 1f)
                            // 自由版式：容器那一格的位置和大小由盒子决定，
                            // 页面里 FreeCanvas 也在按同一份盒子画，两边必须一致。
                            val freeLayout = com.example.carlauncher.ui.home.HomeLayoutsRuntime.boxes.value
                            val freePane = freeLayout?.firstOrNull { it.isPane }
                            if (freePane != null && !onlyContainer) {
                                BoxWithConstraints(Modifier.fillMaxSize()) {
                                    val pw = constraints.maxWidth.toFloat()
                                    val ph = constraints.maxHeight.toFloat()
                                    Box(
                                        Modifier
                                            .offset {
                                                val prog = pagerState.currentPage +
                                                    pagerState.currentPageOffsetFraction - homeIdx
                                                // 两项要分开算：翻页位移是负的（页面往左滑，容器跟着往左走），
                                                // 而盒子位置是正的。原来写成 -(prog*pageW + x*pw)，
                                                // 把盒子那一段也带了负号 —— 容器整体左移了自己 x 的距离，
                                                // 左边顶出屏幕、右边多出一条缝，看着就是"位置不对、间距不对"。
                                                androidx.compose.ui.unit.IntOffset(
                                                    -(prog * pageW).toInt() + (freePane.x * pw).toInt(),
                                                    (freePane.y * ph).toInt()
                                                )
                                            }
                                            .size(
                                                width = with(d) { (freePane.w * pw).toDp() },
                                                height = with(d) { (freePane.h * ph).toDp() }
                                            )
                                    ) {
                                        AppPaneHost(
                                            left = leftPane,
                                            right = rightPane,
                                            ratio = ratio,
                                            onRatio = { ratio = it },
                                            onRatioCommit = { Prefs.setSplitRatio(ctx, ratio) },
                                            onCloseSplit = { AppPanes.closeSplit() },
                                            onOpenSplit = { openSplitWithMusic() },
                                            onUnsupported = { openFullscreenInstead(it, mark = true) },
                                            onFullscreen = { openFullscreenInstead(it, mark = false) },
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                            } else if (freeLayout == null) {
                            // 只有"根本没接自由版式"的旧主题才走这条按比例分栏的老路。
                            // 自由版式生效、但这一页里没有容器盒子（比亚迪首屏就是这样），
                            // 两个分支都不进 —— 容器不显示，进程照常在后台跑。
                            Box(
                                Modifier
                                    // 位移在布局阶段算，不在组合期算。
                                    //
                                    // 以前是 `val prog = ...currentPage + offsetFraction` 在组合期
                                    // 求值，再用 .offset —— 组合期读到 pager 状态，等于手指每动一帧
                                    // 就把这一整块（AppPaneHost 全套：虚拟屏、分割条、按钮、压暗幕）
                                    // 重组一遍，掉帧就发生在这里。
                                    // 也不能改用 graphicsLayer：实测因为这块里挂着 SurfaceView，
                                    // 建独立图层后画面进不了直通合成通道，janky 反而从 7.7% 涨到 36~49%。
                                    // offset 的 lambda 在布局阶段执行，读状态只触发重新摆放，
                                    // 不重组、不建层，方向是对的。
                                    .offset {
                                        val prog = pagerState.currentPage +
                                            pagerState.currentPageOffsetFraction - homeIdx
                                        androidx.compose.ui.unit.IntOffset(
                                            -(prog * pageW).toInt(), 0
                                        )
                                    }
                                    .align(
                                        if (spec.pane.side == com.example.carlauncher.ui.home.PaneSide.RIGHT) {
                                            Alignment.CenterEnd
                                        } else {
                                            Alignment.CenterStart
                                        }
                                    )
                                    .padding(
                                        start = if (spec.pane.side == com.example.carlauncher.ui.home.PaneSide.RIGHT) 0.dp else lay.pagePadH,
                                        end = if (spec.pane.side == com.example.carlauncher.ui.home.PaneSide.RIGHT) lay.pagePadH else 0.dp,
                                        top = spec.pane.topInset,
                                        bottom = spec.pane.bottomInset
                                    )
                                    .width(contW)
                                    .fillMaxHeight()
                            ) {
                                AppPaneHost(
                                    left = leftPane,
                                    right = rightPane,
                                    ratio = ratio,
                                    onRatio = { ratio = it },
                                    onRatioCommit = { Prefs.setSplitRatio(ctx, ratio) },
                                    onCloseSplit = { AppPanes.closeSplit() },
                                    onOpenSplit = { openSplitWithMusic() },
                                    onUnsupported = { openFullscreenInstead(it, mark = true) },
                                    onFullscreen = { openFullscreenInstead(it, mark = false) },
                                    modifier = Modifier.fillMaxSize()
                                )
                                // 应用已经搬到主屏全屏去了，容器里这块 TextureView 上
                                // 留着的是搬走前的最后一帧。盖一层提示，别让人以为卡住了。
                                if (paneZoomState.value) {
                                    val zoomCtx = androidx.compose.ui.platform.LocalContext.current
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .background(Color(0xF00E1014))
                                            // 兜底出口：万一全屏那一步没成（应用被杀、
                                            // 搬移失败），这层蒙皮就成了死块。点一下直接
                                            // 走"回容器"，状态和画面都会重新对齐。
                                            .clickable {
                                                paneZoomState.value = false
                                                (zoomCtx as? MainActivity)?.paneBackNow()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(
                                                "正在全屏运行，返回桌面即回到这里",
                                                color = Color(0xFFA9B0BC),
                                                fontSize = 14.sp,
                                                maxLines = 2
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                "点这里放回容器",
                                                color = Color(0xFF6F7784),
                                                fontSize = 12.sp,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                            }
                        }
                    }

                    Row(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        // 自由窗口是系统层窗口，桌面这边只留出它盖住的区域。
                        if (hasContainer && hasFreeform) {
                            Box(
                                Modifier
                                    .weight(if (onlyContainer) 1f else laySpec.homeSplit)
                                    .fillMaxHeight()
                            )
                        }

                    }

                    // ---- 首页版式编辑层 ----
                    // 必须压在这一层（容器之上、页面之上）：容器是外面那层画的，
                    // 编辑框画在页面里就会被容器画面盖住。只在首页、非全屏时出现。
                    if (com.example.carlauncher.ui.home.LayoutEdit.active.value &&
                        page != Page.SETTINGS && !onlyContainer
                    ) {
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val editingPage = com.example.carlauncher.ui.home.LayoutEdit.editingPage.value
                            com.example.carlauncher.ui.home.HomeLayoutOverlay(
                                page = editingPage,
                                pageW = constraints.maxWidth.toFloat(),
                                pageH = constraints.maxHeight.toFloat(),
                                onDone = { exitLayoutEdit() },
                                modifier = Modifier.fillMaxSize(),
                                // 音乐页的元素要靠音乐页那棵树的状态才画得出来，
                                // 缩略图由 MusicScreen 那边提供一个真渲染的入口
                                preview = when (editingPage) {
                                    com.example.carlauncher.ui.home.PageLayouts.APPS ->
                                        { key, m -> com.example.carlauncher.ui.AppElementPreview(key, m) }
                                    else -> {
                                        // 音乐页和首页用的是同一套卡片，缩略图也就同一套
                                        val style = com.example.carlauncher.ui.home.HomeStyleRuntime.style.value
                                        { key, m ->
                                            com.example.carlauncher.ui.HomeCardPreview(
                                                key = key,
                                                style = style,
                                                compact = compact,
                                                modifier = m
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                // ---- 底：常用应用栏 + 常驻页 + 设置 ----
                // 语音指令接进当前界面：这些动作都依赖页面状态，只有在这里注册才拿得到。
                // 放在 DockBar 之前是因为它们已经定义在上面了，传进去就是活的引用。
                DisposableEffect(Unit) {
                    val vi = com.example.carlauncher.voice.VoiceIntent
                    vi.onNav = { pkg ->
                        openInContainer(pkg, expand = false, pane = true)
                        true // 是否已显示由前台状态回读确认
                    }
                    vi.onNavTo = { dest ->
                        // 打开底图并查候选，选点和确认交给桌面侧卡。
                        com.example.carlauncher.nav.NavEngine.searchOrRoute(ctx, dest)
                    }
                    vi.onNavHome = {
                        startNavigation()
                        com.example.carlauncher.nav.NavEngine.goHome(ctx)
                    }
                    onDispose {
                        vi.onNav = null
                        vi.onNavTo = null
                        vi.onNavHome = null
                    }
                }
                // 正在编辑页面版式时，点底栏任意位置（含各按钮）= 退出编辑；
                // 拦截层只吃掉"点击"，底栏自己的长按排序/拖动照常透下去
                Box(
                    Modifier
                        .fillMaxWidth()
                        .exitEditOnTap(
                            com.example.carlauncher.ui.home.LayoutEdit.active.value
                        ) { exitLayoutEdit() }
                ) {
                com.example.carlauncher.ui.components.DockBar(
                    current = when (page) {
                        // 小部件页是"首页左边的附件"，底栏仍然高亮首页
                        Page.WIDGETS -> com.example.carlauncher.ui.components.DockKey.HOME
                        Page.HOME -> com.example.carlauncher.ui.components.DockKey.HOME
                        Page.MUSIC -> com.example.carlauncher.ui.components.DockKey.MUSIC
                        Page.APPS -> com.example.carlauncher.ui.components.DockKey.APPS
                        Page.SETTINGS -> com.example.carlauncher.ui.components.DockKey.SETTINGS
                    },
                    onSelect = { onDockSelect(it) },
                    slots = dockSlots,
                    apps = dockApps,
                    onOpenApp = { pkg -> launchIntoContainer(pkg) },
                    onLayout = { next ->
                        dockSlots = next
                        com.example.carlauncher.data.DockLayout.save(ctx, next)
                    },
                    onAddFor = { zone -> dockAddZone = zone },
                    zoneOrder = dockOrder,
                    onOrder = { next ->
                        dockOrder = next
                        com.example.carlauncher.data.DockLayout.saveOrder(ctx, next)
                    },
                    onAction = { kind -> runDockAction(kind) },
                    // 齿轮长按现在是底栏编辑；原厂长按进系统设置改挂双击
                    onSettingsDoubleTap = {
                        Toast.makeText(ctx, "正在打开车机系统设置", Toast.LENGTH_SHORT).show()
                        if (!com.example.carlauncher.util.CarSettings.open(ctx)) {
                            Toast.makeText(ctx, "没有找到系统设置页", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRemoved = { slot ->
                        val label = com.example.carlauncher.ui.components.DockFunctions
                            .of(slot.kind)?.label
                            ?: dockApps[slot.pkg]?.label ?: slot.pkg
                        Toast.makeText(ctx, "已移出「$label」（编辑时点 + 可加回来）", Toast.LENGTH_SHORT)
                            .show()
                    },
                    compact = compact,
                    barAlpha = dockAlpha,
                    modifier = Modifier.fillMaxWidth()
                )
                }
            }

            // 运行中的应用面板。挂在最外层：它要盖住页面和底栏，只在壁纸之上。
            // 点一格切过去（走和底栏常用应用同一条路，落进容器），长按/角上的叉结束它。
            com.example.carlauncher.ui.RunningAppsPanel(
                visible = runningPanel,
                onDismiss = { runningPanel = false },
                onOpen = { pkg ->
                    runningPanel = false
                    launchIntoContainer(pkg)
                },
                onKill = { pkg ->
                    com.example.carlauncher.data.RunningApps.close(ctx, pkg, appLabelOf(ctx, pkg))
                }
            )

        }
    }

    val rootNoticeVisible = (ctx as? MainActivity)?.rootNoticeVisible ?: remember { mutableStateOf(false) }
    if (rootNoticeVisible.value) {
        RootEnhancementNoticeDialog(
            onDismiss = {
                Prefs.markRootNoticeShown(ctx)
                rootNoticeVisible.value = false
                (ctx as? MainActivity)?.scheduleServiceOnboarding(350L)
            },
            onGrantRoot = {
                Prefs.markRootNoticeShown(ctx)
                rootNoticeVisible.value = false
                com.example.carlauncher.util.RootShell.requestRootAsync(
                    ctx,
                    "Root 增强功能",
                    onGuideDismissed = {
                        (ctx as? MainActivity)?.scheduleServiceOnboarding(350L)
                    }
                ) { ok ->
                    if (ok) {
                        (ctx as? MainActivity)?.scheduleServiceOnboarding(350L)
                    }
                }
            }
        )
    }

    val serviceOnboardingVisible = (ctx as? MainActivity)?.serviceOnboardingVisible
        ?: remember { mutableStateOf(false) }
    if (serviceOnboardingVisible.value && !rootNoticeVisible.value) {
        ServiceOnboardingDialog(
            onGuide = {
                AppEndpoints.markServiceOnboardingDone(ctx)
                serviceOnboardingVisible.value = false
                com.example.carlauncher.ui.FirstSetupNav.pending = true
                ctx.startActivity(Intent(ctx, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_PAGE, "settings")
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
            },
            onConfigure = {
                AppEndpoints.markServiceOnboardingDone(ctx)
                serviceOnboardingVisible.value = false
                com.example.carlauncher.ui.ServiceAccessNav.open()
                ctx.startActivity(
                    Intent(ctx, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_PAGE, "settings")
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            },
            onLocalOnly = {
                AppEndpoints.setServiceMode(ctx, com.example.carlauncher.net.ServiceMode.OFFLINE)
                AppEndpoints.markServiceOnboardingDone(ctx)
                serviceOnboardingVisible.value = false
                Toast.makeText(ctx, "已设为仅本地模式，可在「设置 → 云端服务」中修改", Toast.LENGTH_LONG).show()
            },
            onDismiss = {
                AppEndpoints.markServiceOnboardingDone(ctx)
                serviceOnboardingVisible.value = false
            }
        )
    }

    dockAddZone?.let { addZone ->
        com.example.carlauncher.ui.DockAddDialog(
            slots = dockSlots,
            maxSlots = com.example.carlauncher.data.DockLayout.MAX_SLOTS,
            onAdd = { pkg ->
                val next = com.example.carlauncher.data.DockLayout.addApp(
                    dockSlots, pkg, addZone
                )
                if (next == dockSlots) {
                    Toast.makeText(ctx, "已经放不下了，先在底栏上移掉一格", Toast.LENGTH_SHORT).show()
                } else {
                    dockSlots = next
                    com.example.carlauncher.data.DockLayout.save(ctx, next)
                }
            },
            onAddFunction = { kind ->
                val next = com.example.carlauncher.data.DockLayout.addFunction(
                    dockSlots, kind, addZone
                )
                if (next == dockSlots) {
                    Toast.makeText(ctx, "已经放不下了，先在底栏上移掉一格", Toast.LENGTH_SHORT).show()
                } else {
                    dockSlots = next
                    com.example.carlauncher.data.DockLayout.save(ctx, next)
                }
            },
            onDismiss = { dockAddZone = null }
        )
    }
}

/** 页面切换的位移量（px） */

/**
 * 页面版式编辑时，给顶栏 / 底栏套一层"点一下就退出编辑"的拦截：
 *
 * 只在 [editing] 为 true 时挂上。在 Initial 阶段先看见按下 → 抬起，中间没超过
 * touchSlop 才算一次点击，把它消费掉（底栏/顶栏自己的按钮就收不到这次点击了），
 * 然后回调 [onExit]。拖动、长按都不拦 —— 底栏自己的长按排序照常能用。
 */
private fun Modifier.exitEditOnTap(editing: Boolean, onExit: () -> Unit): Modifier =
    if (!editing) this else this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(
                requireUnconsumed = false,
                pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial
            )
            val slop = viewConfiguration.touchSlop
            var moved = false
            var up: androidx.compose.ui.input.pointer.PointerInputChange? = null
            while (true) {
                val event = awaitPointerEvent(
                    androidx.compose.ui.input.pointer.PointerEventPass.Initial
                )
                val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                if (ch.isConsumed) break
                if ((ch.position - down.position).getDistance() > slop) moved = true
                if (!ch.pressed) {
                    up = ch
                    break
                }
            }
            if (up != null && !moved) {
                up.consume()
                onExit()
            }
        }
    }



