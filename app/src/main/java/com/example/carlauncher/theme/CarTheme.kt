package com.example.carlauncher.theme

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.example.carlauncher.ui.anim.Motion
import com.example.carlauncher.ui.anim.UiTransition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import kotlin.math.abs

enum class ThemeMode { AUTO, LIGHT, DARK }

/** 日夜切换过渡快照的目标尺寸：保持比例并限制在 1280 边长 / 720p 像素预算内。 */
internal object ThemeSnapshotSizing {
    const val MAX_SIDE = 1280
    const val MAX_PIXELS = 1280L * 720L

    fun fit(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        var outW = width
        var outH = height
        val maxSide = maxOf(outW, outH)
        if (maxSide > MAX_SIDE) {
            val scale = MAX_SIDE.toDouble() / maxSide
            outW = (outW * scale).toInt().coerceAtLeast(1)
            outH = (outH * scale).toInt().coerceAtLeast(1)
        }
        val pixels = outW.toLong() * outH.toLong()
        if (pixels > MAX_PIXELS) {
            val scale = kotlin.math.sqrt(MAX_PIXELS.toDouble() / pixels.toDouble())
            outW = (outW * scale).toInt().coerceAtLeast(1)
            outH = (outH * scale).toInt().coerceAtLeast(1)
        }
        return outW to outH
    }
}

/**
 * 全局信号：用户手动切换主题模式后，通知 CarTheme 立即重算，
 * 不用等下一个 60 秒轮询。
 */
object ThemeSignal {
    var tick by mutableStateOf(0)
        private set

    fun notifyChanged() {
        tick++
    }
}

object ThemePrefs {
    private const val SP = "car_theme"
    private const val K_MODE = "mode"
    private const val K_LAT = "lat"
    private const val K_LON = "lon"
    private const val K_THEME = "theme"
    private const val K_COLOR = "color"

    /**
     * 没定位时的默认坐标（晋城）。
     *
     * 以前没坐标就退到"6:00 亮 / 18:00 黑"的固定表，冬天 17:20 就天黑了，
     * 桌面却要拖到 18:00 才变暗，中间那两个小时一直停在不上不下的灰调上。
     * 用真实经纬度算日出日落，冬夏各差一个多小时都能跟上。
     */
    const val DEFAULT_LAT = 35.49
    const val DEFAULT_LON = 112.85

    fun getMode(ctx: Context): ThemeMode {
        val v = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getString(K_MODE, "AUTO")
        return runCatching { ThemeMode.valueOf(v!!) }.getOrDefault(ThemeMode.AUTO)
    }

    fun setMode(ctx: Context, mode: ThemeMode) {
        com.example.carlauncher.data.ConfigSnapshots.capture(ctx, "theme_mode")
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putString(K_MODE, mode.name).commit()
        com.example.carlauncher.data.SystemLiveWallpaper.pushOwnThemeMode(ctx, mode.name, isNightNow(ctx))
    }

    /** 老版未显式选桌面时也用过 sky。只补写缺失的偏好，不触发切换、清底栏或重启。 */
    internal fun initializeDesktop(ctx: Context, existingInstall: Boolean) {
        val prefs = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)
        if (prefs.contains(K_THEME)) return
        val editor = prefs.edit().putString(K_THEME, initialDesktopId(existingInstall))
        // 以前未选主题时第一个内置色板也充当了默认配色。
        if (existingInstall && !prefs.contains(K_COLOR)) {
            AppThemes.firstOrNull()?.takeIf { it.role == ThemeRole.COLOR }?.let {
                editor.putString(K_COLOR, it.id)
            }
        }
        editor.apply()
    }

    internal fun initialDesktopId(existingInstall: Boolean): String =
        if (existingInstall) ThemeSky.id else ThemeByd.id

    fun getTheme(ctx: Context): String =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getString(K_THEME, null) ?: ThemeByd.id

    fun setTheme(ctx: Context, id: String) {
        val changed = getTheme(ctx) != id
        if (changed) com.example.carlauncher.data.ConfigSnapshots.capture(ctx, "theme_ui")
        // 换 UI 主题会重启整个桌面进程（见下方 restartDesktop），这里必须同步落盘：
        // apply() 是异步的，进程先被重启的话新进程可能还读到旧主题。
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putString(K_THEME, id).commit()
        // 底栏装法是主题的一部分（山野：应用在左、三页居中；比亚迪：返回/主页在左、
        // 应用格居中、应用列表在右）。换了主题还留着上一套，就会"主题换了、底栏没变"。
        // 这里只清掉装法让它按新主题重新生成，用户之后再拖的仍然算自定义。
        if (changed) {
            com.example.carlauncher.data.Prefs.setDockLayoutRaw(ctx, "")
            com.example.carlauncher.ui.home.FreeLayouts.version.value++
            restartDesktop(ctx)
        }
    }

    @Volatile
    private var restartScheduled = false

    /**
     * 换 UI 主题后重启桌面进程。
     *
     * 换主题会改变首页版式（比如山野的左侧容器变成比亚迪的大时钟横排），
     * 容器虚拟屏的状态、绑定在旧版式上的高德 task 和 `AppPanes` 会留在进程里。
     * 当前只重建 Activity 的话这些进程级状态还在（见 [AppPanes.Screen] 的说明），
     * 高德下一次点开会继续被系统投回那块已经不在版式里的旧虚拟屏，表现为
     * "点了没反应/卡住"。直接换一个新进程，虚拟屏、AppPanes 和输入注入会话
     * 会一起清干净。
     *
     * 不能在这里马上 kill：调用方（设置页）后面还要落壁纸、配色、Toast 和
     * ThemeSignal。先让当前主线程的消息队列跑完，再由 :guard 进程把新桌面拉起来。
     */
    private fun restartDesktop(ctx: Context) {
        if (restartScheduled) return
        restartScheduled = true
        val app = ctx.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        main.postDelayed({
            com.example.carlauncher.service.LauncherGuardService.requestRestart(app)
            main.postDelayed({
                android.os.Process.killProcess(android.os.Process.myPid())
            }, 180L)
        }, 380L)
    }

    /** 早期把颜色 id 存在 theme 里，这种配置沿用旧版桌面。已失效的主题包回到经典桌面。 */
    fun uiTheme(ctx: Context): String = resolveDesktopId(getTheme(ctx), AppThemes)

    internal fun resolveDesktopId(id: String, themes: List<AppTheme>): String =
        when (themes.firstOrNull { it.id == id }?.role) {
            ThemeRole.UI -> id
            ThemeRole.COLOR -> ThemeSky.id
            null -> ThemeByd.id
        }

    /** 颜色主题：只换色板，不动版式 */
    fun colorTheme(ctx: Context): String {
        val c = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getString(K_COLOR, "")
        if (!c.isNullOrBlank() && (c == WallpaperSeed.FOLLOW_ID || ColorThemeIds.contains(c))) return c
        val legacy = getTheme(ctx)
        return if (ColorThemeIds.contains(legacy)) legacy else "jade"
    }

    fun setColorTheme(ctx: Context, id: String) {
        com.example.carlauncher.data.ConfigSnapshots.capture(ctx, "theme_color")
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putString(K_COLOR, id).commit()
    }

    /** 经纬度可先写死一个城市，接入定位后更新 */
    fun getLat(ctx: Context): Double? =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)
            .let { if (it.contains(K_LAT)) it.getFloat(K_LAT, 0f).toDouble() else null }

    fun getLon(ctx: Context): Double? =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)
            .let { if (it.contains(K_LON)) it.getFloat(K_LON, 0f).toDouble() else null }

    fun setLocation(ctx: Context, lat: Double, lon: Double) {
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
            .putFloat(K_LAT, lat.toFloat())
            .putFloat(K_LON, lon.toFloat())
            .apply()
    }
}

/** 目标 darkness：LIGHT=0，DARK=1，AUTO=按日出日落连续计算 */
fun computeTargetDarkness(ctx: Context, now: LocalDateTime = LocalDateTime.now()): Float {
    return when (ThemePrefs.getMode(ctx)) {
        ThemeMode.LIGHT -> 0f
        ThemeMode.DARK -> 1f
        ThemeMode.AUTO -> {
            val lat = ThemePrefs.getLat(ctx) ?: ThemePrefs.DEFAULT_LAT
            val lon = ThemePrefs.getLon(ctx) ?: ThemePrefs.DEFAULT_LON
            val (sr, ss) = SunTime.sunriseSunset(now.toLocalDate(), lat, lon)
            SunTime.calcDarkness(now.toLocalTime(), sr, ss)
        }
    }
}

/** AUTO 模式下当前算不算"夜里"（超过这个 darkness 才认，见下方说明） */
fun isNightNow(ctx: Context, now: LocalDateTime = LocalDateTime.now()): Boolean =
    computeTargetDarkness(ctx, now) >= 0.70f

/**
 * 当前桌面实际采用的日/夜状态。与 [currentTokens] 使用同一套判断，
 * 供同签名生态 APK（语音、灵动岛等）在「跟随桌面」时同步日夜。
 */
fun currentNight(ctx: Context, now: LocalDateTime = LocalDateTime.now()): Boolean {
    val live = com.example.carlauncher.data.Wallpaper.isSystemLive(ctx)
    return if (live) {
        if (com.example.carlauncher.data.SystemLiveWallpaper.isOwnActive(ctx))
            com.example.carlauncher.data.SystemLiveWallpaper.readOwnNight(ctx) ?: false
        else true
    } else computeTargetDarkness(ctx, now) >= 0.5f
}

/**
 * 非 Compose 侧取当前色板：自绘的悬浮底栏（overlay 里挂不了 ComposeView）用它，
 * 才能跟桌面里的卡片、状态栏落到同一套颜色上。
 */
fun currentTokens(ctx: Context, now: LocalDateTime = LocalDateTime.now()): Tokens {
    val theme = resolvedTheme(ctx)
    val dark = currentNight(ctx, now)
    return if (dark) theme.night else theme.day
}

/** 当前的"骨架 + 色板"组合结果 */
fun resolvedTheme(ctx: Context): AppTheme {
    val ui = themeById(ThemePrefs.uiTheme(ctx))
    val colorId = ThemePrefs.colorTheme(ctx)
    val color = if (colorId == WallpaperSeed.FOLLOW_ID && ui.colorPolicy != ColorPolicy.OWN) {
        WallpaperSeed.followTheme(ctx)
    } else {
        themeById(colorId)
    }
    return mergeTheme(ui, color)
}

/**
 * 全局主题：白天 / 夜间两套**定版**色板，在日落日出那一刻切换；切换时用
 * 一张旧画面快照压在新色板上淡出，视觉上是整套颜色平滑过渡。
 *
 * 为什么不按 darkness 连续插值色板：
 * 浅色底和近黑底之间的中点必然是中灰，文字色同时也在深色和白色之间插值，
 * 两个中灰叠在一起对比度不到 2:1 —— 实测就是"卡片是灰的、字也是灰的，
 * 一个都看不清"，而且这个中间态会持续整个黄昏窗口（旧兜底表里长达两小时）。
 * 只要颜色是连续插值的，这个坏区就一定存在，只能绕开：
 * 要么两端都保持足量对比（那就只能二选一），要么不给中间的灰可见的机会。
 * 现在稳定态始终是定版色板，过渡层只负责把旧的定版画面淡掉。
 *
 * 早先的过渡层是每帧重算 [Tokens] 并通过 CompositionLocal 下发，等于 1.5 秒里
 * 整棵可见 UI 每帧重组一次；现在换成窗口快照 + 图层 alpha，全程只在首尾
 * 各重组一次。
 */
@Composable
fun CarTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var night by remember { mutableStateOf(isNightNow(ctx)) }
    var uiId by remember { mutableStateOf(ThemePrefs.uiTheme(ctx)) }
    var colorId by remember { mutableStateOf(ThemePrefs.colorTheme(ctx)) }
    // 系统动态壁纸：自研山野壁纸读自己的昼夜 Provider（日出日落真实太阳高度角），
    // 其余动态壁纸明暗不可预知，统一走夜间色板避免深色字看不见。
    val wallVer = com.example.carlauncher.data.Wallpaper.version.value
    var liveWall by remember(wallVer) {
        mutableStateOf(com.example.carlauncher.data.Wallpaper.isSystemLive(ctx))
    }
    var liveNight by remember(wallVer) {
        mutableStateOf(
            if (com.example.carlauncher.data.SystemLiveWallpaper.isOwnActive(ctx))
                com.example.carlauncher.data.SystemLiveWallpaper.readOwnNight(ctx) ?: true
            else true
        )
    }

    // 启动时把桌面当前主题档位同步给壁纸（应用刚装好/壁纸偏好被清时补齐），
    // 同时把日/夜状态写进系统 uiMode：百度地图这类「跟随系统」的应用才会跟着换
    LaunchedEffect(Unit) {
        com.example.carlauncher.data.SystemLiveWallpaper.pushOwnThemeMode(
            ctx, ThemePrefs.getMode(ctx).name, isNightNow(ctx)
        )
        SystemDayNight.sync(ctx.applicationContext, isNightNow(ctx))
    }

    LaunchedEffect(ThemeSignal.tick) {
        // 开机那几十秒系统时间可能还没同步（NTP 一到，墙钟整块跳变）。
        // 那时候按旧时间算出来的 darkness 是错的 —— 深夜开机却先给一张白天板，
        // 要等下一次轮询才变黑。前 60 秒每秒重算一次，时间一跳立刻跟上。
        var fastTicks = 60
        var pushedMode: String? = null
        var pushedNight: Boolean? = null
        while (true) {
            // 双阈值滞回：入夜等天真的黑下来（0.70），天亮等真的亮起来（0.30）。
            // 之前在 0.5 那个点上换板，那时壁纸的夜间图才淡入一半，板子先变黑、
            // 背景后变黑，看着就是"先暗一下再慢慢亮回来"。
            val d = computeTargetDarkness(ctx)
            val nextNight = if (night) d > 0.30f else d > 0.70f
            night = nextNight
            // 桌面换板的同时把系统日夜一起改掉：我们就是车机上的"系统"，
            // 百度地图等应用开着「日夜跟随系统」时才会跟着这里一起变
            SystemDayNight.sync(ctx.applicationContext, nextNight)
            val nextLiveWall = com.example.carlauncher.data.Wallpaper.isSystemLive(ctx)
            liveWall = nextLiveWall
            uiId = ThemePrefs.uiTheme(ctx)
            colorId = ThemePrefs.colorTheme(ctx)
            val modeName = ThemePrefs.getMode(ctx).name
            if (pushedMode != modeName || pushedNight != nextNight) {
                pushedMode = modeName
                pushedNight = nextNight
                com.example.carlauncher.data.SystemLiveWallpaper.pushOwnThemeMode(ctx, modeName, nextNight)
            }
            liveNight = if (
                nextLiveWall && com.example.carlauncher.data.SystemLiveWallpaper.isOwnActive(ctx)
            ) com.example.carlauncher.data.SystemLiveWallpaper.readOwnNight(ctx) ?: true else true
            if (fastTicks > 0) fastTicks--
            delay(if (fastTicks > 0) 1_000 else 5_000)
        }
    }

    val followRev = WallpaperSeed.revision.value
    val theme = remember(uiId, colorId, followRev, wallVer, liveWall, ThemeSignal.tick) {
        val ui = themeById(uiId)
        val color = if (colorId == WallpaperSeed.FOLLOW_ID && ui.colorPolicy != ColorPolicy.OWN) {
            WallpaperSeed.followTheme(ctx)
        } else {
            themeById(colorId)
        }
        mergeTheme(ui, color)
    }

    // 自研动态壁纸是实时画面：周期重采样主色；只有明显变色才更新，避免小动画让主题一直跳
    LaunchedEffect(colorId, liveWall, uiId, wallVer) {
        if (colorId == WallpaperSeed.FOLLOW_ID && liveWall &&
            com.example.carlauncher.data.SystemLiveWallpaper.isOwnActive(ctx)
        ) {
            while (true) {
                delay(15_000)
                withContext(Dispatchers.IO) {
                    runCatching { WallpaperSeed.refreshFollow(ctx, force = true) }
                }
            }
        }
    }
    // 换板不再每帧重算整套 tokens 触发全树重组：
    //
    // 旧做法是 1500ms 里让 fade 每帧变化，tokens 跟着变，凡是读了
    // LocalTokens/LocalNightFade 的卡片、文字、图标全部跟着重组 —— 实测一次
    // 换板 56 帧里 45 帧 jank，中位帧耗时 53ms。
    //
    // 现在改成"旧画面快照压在新画面上淡出"：
    //   1. 抓一张当前窗口的截图（PixelCopy，一次）；
    //   2. 色板立即切到目标态，整棵树只重组一次；
    //   3. 截图用 graphicsLayer 的 alpha 在 1500ms 里淡出（只改图层透明度，
    //      不重组、不重绘、不重新布局）。
    // 视觉上仍是整套颜色平滑过渡，和山野壁纸自己的昼夜淡入同拍。
    val targetNight = if (liveWall) liveNight else night
    var shownNight by remember { mutableStateOf(targetNight) }
    val view = LocalView.current

    // 换板过渡由单个常驻控制器负责：连续快速点右上角日夜按钮时，
    // 不再取消并丢弃上一张快照（那会先露出底下已经翻面的色板，造成一闪白/一闪黑），
    // 而是接着现有快照反向淡回或继续淡出，整个过渡全程有旧画面盖着。
    val transition = remember(view) {
        ThemeSnapshotTransition(view, Motion.DAY_NIGHT_MS).also { it.reset(targetNight) }
    }
    SideEffect {
        transition.onApplyMain = { shownNight = it }
    }
    DisposableEffect(view) {
        onDispose { transition.release() }
    }
    LaunchedEffect(targetNight) {
        transition.setTarget(targetNight)
    }

    val tokens = if (shownNight) theme.night else theme.day

    // 宫格的留白与缝跟着主题走（比亚迪 26/14/26/22、山野 16/12/12/12）。
    // 六个调用点都读这一份，省得逐个传参传漏。
    SideEffect {
        com.example.carlauncher.ui.home.Grid.sync(theme.layout)
    }

    CompositionLocalProvider(
        LocalTokens provides tokens,
        // "明暗二选一"的颜色（图标底托、顶/底栏文字色、应用名底纱…）走同一份
        // 显示态。视觉上的连续过渡由上面的旧画面快照负责。
        LocalNightFade provides if (shownNight) 1f else 0f,
        LocalTheme provides theme
    ) {
        Box(Modifier.fillMaxSize()) {
            content()
        }
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

/**
 * 换板旧画面快照过渡的单实例控制器。
 *
 * 为什么用独立全屏 Dialog 窗口而不是 Compose graphicsLayer / decorView 叠 View：
 *  - Compose graphicsLayer：每帧触发整棵 Compose 树重绘，实测稳定 19~22ms/帧；
 *  - decorView 叠 View：alpha 变化会让 RenderThread 重放整个桌面窗口，720p 在
 *    Mali-G52 上同样 20ms+/帧；
 *  - 独立 Dialog 窗口：只有一张位图自己的硬件加速 Surface，alpha 动画只重画这一层。
 *
 * 连续快速切换时不能简单 cancel 掉旧动画再 dismiss 旧 Dialog：底下主窗口早已翻成
 * 上一次的目标色板，旧快照一撤就会直接露出它（白/黑闪一下），随后新快照又整屏盖上来。
 * 这里改成保留同一张快照：
 *  - 想回到快照所代表的主题：alpha 往 1 反向淡回，到 1 后切主窗口并等主窗口画完再撤；
 *  - 想继续去主窗口当前主题：alpha 往 0 继续淡出，到 0 撤掉；
 *  - 快照已经等于主窗口主题（刚提交完）又要反向切换：直接复用这张快照当旧画面淡出。
 * 所以无论点得多快，画面始终至少有一层与当前可见内容一致的旧/新帧盖着，不会硬切。
 */
private class ThemeSnapshotTransition(
    private val view: View,
    private val durationMs: Int
) {
    var onApplyMain: (Boolean) -> Unit = {}

    private val activity: Activity? = view.context.findHostActivity()
    private var dialog: Dialog? = null
    private var overlay: ImageView? = null
    private var snapshot: Bitmap? = null
    private var snapNight = false
    private var mainNight = false
    private var targetNight = false
    private var alpha = 0f
    private var overlayReady = false
    private var animator: ValueAnimator? = null
    private var animatingTo = Float.NaN
    private var captureGen = 0
    private var capturing = false
    private var showGen = 0
    private var dismissGen = 0
    private var gateHeld = false
    private var released = false

    fun reset(initialNight: Boolean) {
        mainNight = initialNight
        targetNight = initialNight
        snapNight = initialNight
    }

    fun setTarget(target: Boolean) {
        if (released) return
        targetNight = target
        val dlg = dialog
        if (dlg == null) {
            if (capturing || target == mainNight) return
            startCapture()
            return
        }
        if (!overlayReady) return
        if (snapNight == mainNight) {
            // 快照和主窗口现在是同一套主题（刚反向淡回到 1、还在等主窗口画完，或刚显示等首帧）。
            // 若又要切去另一套，直接复用这张快照当旧画面，盖着把主窗口翻过去再淡出。
            if (target == mainNight) return
            dismissGen++
            mainNight = target
            onApplyMain(mainNight)
            animateTo(0f)
            return
        }
        if (target == mainNight) animateTo(0f) else animateTo(1f)
    }

    private fun holdGate() {
        if (!gateHeld) {
            gateHeld = true
            UiTransition.begin()
        }
    }

    private fun releaseGate() {
        if (gateHeld) {
            gateHeld = false
            UiTransition.end()
        }
    }

    private fun startCapture() {
        val act = activity
        val decor = act?.window?.decorView
        if (act == null || decor == null || decor.width <= 0 || decor.height <= 0) {
            applyDirect()
            return
        }
        // 快照只用于一次短暂的淡入淡出：限制到 1280×720 像素预算内，高分屏也不分配整屏大位图
        val (snapW, snapH) = ThemeSnapshotSizing.fit(decor.width, decor.height)
        val bitmap = runCatching {
            Bitmap.createBitmap(snapW, snapH, Bitmap.Config.ARGB_8888)
        }.getOrNull()
        if (bitmap == null) {
            applyDirect()
            return
        }
        holdGate()
        capturing = true
        val gen = ++captureGen
        try {
            PixelCopy.request(
                act.window,
                Rect(0, 0, decor.width, decor.height),
                bitmap,
                { result ->
                    if (gen != captureGen || released) {
                        runCatching { bitmap.recycle() }
                        return@request
                    }
                    capturing = false
                    if (result != PixelCopy.SUCCESS) {
                        runCatching { bitmap.recycle() }
                        releaseGate()
                        applyDirect()
                        return@request
                    }
                    if (targetNight == mainNight) {
                        runCatching { bitmap.recycle() }
                        releaseGate()
                        return@request
                    }
                    showOverlay(bitmap, mainNight)
                },
                Handler(Looper.getMainLooper())
            )
        } catch (t: Throwable) {
            if (gen == captureGen) {
                capturing = false
                runCatching { bitmap.recycle() }
                releaseGate()
                applyDirect()
            }
        }
    }

    private fun applyDirect() {
        if (released) return
        if (targetNight != mainNight) {
            mainNight = targetNight
            onApplyMain(mainNight)
        }
    }

    private fun showOverlay(bitmap: Bitmap, snapshotNight: Boolean) {
        val act = activity
        if (act == null || act.isFinishing) {
            runCatching { bitmap.recycle() }
            releaseGate()
            applyDirect()
            return
        }
        val iv = ImageView(act).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_XY
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setBackgroundColor(Color.TRANSPARENT)
            alpha = 1f
        }
        val dlg = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setContentView(
            iv,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val win = dlg.window
        if (win == null) {
            runCatching { bitmap.recycle() }
            releaseGate()
            applyDirect()
            return
        }
        win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        win.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        )
        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        win.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT
        )
        dlg.setCancelable(false)
        dlg.setCanceledOnTouchOutside(false)
        try {
            dlg.show()
        } catch (t: Throwable) {
            runCatching { bitmap.recycle() }
            releaseGate()
            applyDirect()
            return
        }
        dialog = dlg
        overlay = iv
        snapshot = bitmap
        snapNight = snapshotNight
        alpha = 1f
        overlayReady = false
        val gen = ++showGen
        // 等快照窗口真正挂上去画出两帧再动底下主窗口，避免首帧压在旧界面之前短暂露新色。
        afterFrames(2, { dialog === dlg && gen == showGen }) {
            overlayReady = true
            if (targetNight == snapNight) {
                // 等首帧期间用户又点回原主题：主窗口没动过，快照和它一模一样，直接撤掉即可。
                dismissOverlay()
            } else {
                mainNight = targetNight
                onApplyMain(mainNight)
                animateTo(0f)
            }
        }
    }

    private fun afterFrames(frames: Int, valid: () -> Boolean, action: () -> Unit) {
        if (released || !valid()) return
        if (frames <= 0) {
            action()
            return
        }
        val next = Runnable {
            if (!released && valid()) afterFrames(frames - 1, valid, action)
        }
        if (view.isAttachedToWindow) view.postOnAnimation(next)
        else view.postDelayed(next, 16L)
    }

    private fun animateTo(to: Float) {
        if (released) return
        val iv = overlay ?: return
        val targetAlpha = to.coerceIn(0f, 1f)
        if (animator != null && animatingTo == targetAlpha) return
        val old = animator
        animator = null
        animatingTo = Float.NaN
        if (old != null) old.cancel()
        val from = alpha
        if (abs(targetAlpha - from) < 0.001f) {
            alpha = targetAlpha
            iv.alpha = targetAlpha
            onAnimationFinished(targetAlpha)
            return
        }
        val remaining = abs(targetAlpha - from)
        val dur = (durationMs * remaining).toLong().coerceAtLeast(90L)
        val anim = ValueAnimator.ofFloat(from, targetAlpha)
        anim.duration = dur
        anim.interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)
        animatingTo = targetAlpha
        anim.addUpdateListener {
            val v = it.animatedValue as Float
            alpha = v
            overlay?.alpha = v
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            private var canceled = false
            override fun onAnimationCancel(animation: Animator) {
                canceled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (canceled || animator !== anim) return
                animator = null
                animatingTo = Float.NaN
                alpha = targetAlpha
                overlay?.alpha = targetAlpha
                onAnimationFinished(targetAlpha)
            }
        })
        animator = anim
        anim.start()
    }

    private fun onAnimationFinished(to: Float) {
        if (released) return
        if (to <= 0.001f) {
            if (targetNight != mainNight) {
                // 正常不会走到：目标在淡出结束前变了，animateTo 会反向且取消本回调。
                // 兜底从当前可见态重新走一次完整过渡，不硬切。
                dismissOverlay()
                return
            }
            dismissOverlay()
            return
        }
        // 已完全淡回快照：此时整屏就是快照，切主窗口并等它画完再撤，不可见期间不会露底。
        if (mainNight != snapNight) {
            mainNight = snapNight
            onApplyMain(mainNight)
        }
        val gen = ++dismissGen
        // 等主窗口把新色板真正画完两帧再撤掉整屏快照；快照此刻不透明且与目标一致，不可见期间不会露底。
        afterFrames(2, { gen == dismissGen && dialog != null }) {
            if (targetNight == mainNight) dismissOverlay()
        }
    }

    private fun dismissOverlay() {
        val oldAnim = animator
        animator = null
        animatingTo = Float.NaN
        if (oldAnim != null) oldAnim.cancel()
        showGen++
        dismissGen++
        val dlg = dialog
        dialog = null
        overlay = null
        overlayReady = false
        runCatching { if (dlg?.isShowing == true) dlg?.dismiss() }
        val oldBmp = snapshot
        snapshot = null
        if (oldBmp != null) {
            if (view.isAttachedToWindow) {
                view.post { runCatching { oldBmp.recycle() } }
            } else {
                runCatching { oldBmp.recycle() }
            }
        }
        releaseGate()
        if (!released && targetNight != mainNight) startCapture()
    }

    fun release() {
        if (released) return
        released = true
        captureGen++
        showGen++
        dismissGen++
        val oldAnim = animator
        animator = null
        animatingTo = Float.NaN
        if (oldAnim != null) oldAnim.cancel()
        val dlg = dialog
        dialog = null
        overlay = null
        overlayReady = false
        runCatching { if (dlg?.isShowing == true) dlg?.dismiss() }
        val oldBmp = snapshot
        snapshot = null
        if (oldBmp != null) runCatching { oldBmp.recycle() }
        releaseGate()
    }
}
