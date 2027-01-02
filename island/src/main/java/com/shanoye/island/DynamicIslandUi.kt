package com.shanoye.island

import com.shanoye.uikit.DrivingSamples
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas as GCanvas
import android.graphics.Paint as APaint
import android.graphics.Typeface
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

@Composable
internal fun Modifier.clickNoRipple(
    source: MutableInteractionSource? = null,
    onClick: () -> Unit
): Modifier {
    val fallback = remember { MutableInteractionSource() }
    val src = source ?: fallback
    val pressed by src.collectIsPressedAsState()
    // 叶子控件统一按压缩放反馈；显式传入 source 的整颗胶囊由外层挤压弹簧处理，避免双重缩放
    val scale by animateFloatAsState(
        targetValue = if (source == null && pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 620f),
        label = "clickScale"
    )
    val base = clickable(interactionSource = src, indication = null, onClick = onClick)
    return if (source == null) {
        base.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    } else base
}

/**
 * 灵动岛本体（挂在 DynamicIslandService 的悬浮窗里）。
 * 所有业务数据都来自桌面通过广播桥推来的 IslandState / IslandActivity。
 */
@Composable
fun DynamicIslandContent(
    ctx: Context,
    state: IslandState,
    backdrop: State<IslandBackdrop?>,
    events: Flow<IslandActivity>,
    bubbles: Flow<IslandBubbleMessage> = kotlinx.coroutines.flow.emptyFlow(),
    voice: IslandVoice = IslandVoice(),
    navPick: IslandNavPick? = null,
    expandSignal: State<Int>,
    swipeExpandSignal: State<Int>,
    edgeSignal: State<Int>,
    collapseSignal: State<IslandCollapse>,
    screenOn: Boolean = true,
    proxyPressed: State<Boolean>,
    onExpandedChange: (Boolean) -> Unit,
    onEdgeStateChange: (Boolean) -> Unit = {},
    onNavPickDismiss: () -> Unit = {},
    onCollapsedRect: (Int, Int, Int, Int) -> Unit
) {
    // 整体缩放：文本、图标、内边距和胶囊尺寸随同倍率放大；小屏按可用宽高自动限幅，
    // 避免 9 寸/小分辨率屏上展开面板超出屏幕或盖住顶栏两侧的时间与状态图标。
    val base = LocalDensity.current
    var prefScale by remember(ctx) { mutableStateOf(Prefs.scale(ctx)) }
    DisposableEffect(ctx) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            prefScale = Prefs.scale(ctx)
        }
        Prefs.addChangeListener(ctx, listener)
        onDispose { Prefs.removeChangeListener(ctx, listener) }
    }
    val dm = ctx.resources.displayMetrics
    val maxScale = remember(dm.widthPixels, dm.heightPixels, base.density) {
        // 以 1280×720（density=1 基准 640×360dp 的 9 寸屏）为锚点线性限幅：
        // 宽屏可放到 155%，小屏/高密度屏自动回缩，展开面板与胶囊始终留在安全区内。
        val safeW = dm.widthPixels / base.density
        val safeH = dm.heightPixels / base.density
        val wLimit = (safeW - 160f) / 666f
        val hLimit = (safeH - 110f) / 316f
        minOf(1.55f, wLimit, hLimit).coerceAtLeast(0.85f)
    }
    val effScale = prefScale.coerceAtMost(maxScale).coerceAtLeast(0.85f)
    // 缩放越小，内部热区 dp 相应放大，确保小屏 85% 档位下真实可点面积仍不小于 ~44dp
    // 行驶中把主要触控区再放大一档，减少低头找按钮和误触
    val touchDp = (if (state.car.driving) 50f else 46f) .div(effScale).coerceIn(
        if (state.car.driving) 44f else 38f,
        if (state.car.driving) 56f else 54f
    ).dp
    CompositionLocalProvider(
        LocalDensity provides Density(base.density * effScale, base.fontScale),
        LocalTouchDp provides touchDp
    ) {
        DynamicIslandContentBody(
            ctx = ctx,
            state = state,
            backdrop = backdrop,
            events = events,
            bubbles = bubbles,
            voice = voice,
            navPick = navPick,
            expandSignal = expandSignal,
            swipeExpandSignal = swipeExpandSignal,
            edgeSignal = edgeSignal,
            collapseSignal = collapseSignal,
            screenOn = screenOn,
            proxyPressed = proxyPressed,
            onExpandedChange = onExpandedChange,
            onEdgeStateChange = onEdgeStateChange,
            onNavPickDismiss = onNavPickDismiss,
            onCollapsedRect = onCollapsedRect
        )
    }
}

@Composable
internal fun DynamicIslandContentBody(
    ctx: Context,
    state: IslandState,
    backdrop: State<IslandBackdrop?>,
    events: Flow<IslandActivity>,
    bubbles: Flow<IslandBubbleMessage>,
    voice: IslandVoice,
    navPick: IslandNavPick? = null,
    expandSignal: State<Int>,
    swipeExpandSignal: State<Int>,
    edgeSignal: State<Int>,
    collapseSignal: State<IslandCollapse>,
    screenOn: Boolean = true,
    proxyPressed: State<Boolean>,
    onExpandedChange: (Boolean) -> Unit,
    onEdgeStateChange: (Boolean) -> Unit = {},
    onNavPickDismiss: () -> Unit = {},
    onCollapsedRect: (Int, Int, Int, Int) -> Unit
) {
    val media = state.media
    val weather = state.weather
    var cruiseOn by remember { mutableStateOf(Prefs.cruise(ctx)) }
    val rawNav = state.nav
    var dataTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(screenOn, rawNav.lanesUntil, rawNav.countUntil, cruiseOn) {
        if (!screenOn || !cruiseOn) return@LaunchedEffect
        for (end in listOf(rawNav.lanesUntil, rawNav.countUntil).sorted()) {
            val wait = end - System.currentTimeMillis()
            if (wait > 0L) { delay(wait); dataTick++ }
        }
    }
    val nav = remember(rawNav, cruiseOn, dataTick, screenOn) {
        CruisePolicy.forDisplay(rawNav, cruiseOn, System.currentTimeMillis())
    }
    val plugins = state.plugins
    val system = state.system
    val driving = state.car.driving
    var pinnedSlotOn by remember { mutableStateOf(Prefs.pinnedSlot(ctx)) }
    var pinnedRotIdx by remember { mutableIntStateOf(0) }
    var glassMode by remember { mutableStateOf(Prefs.glassMode(ctx)) }
    var expandedBgOpacity by remember { mutableFloatStateOf(Prefs.expandedBgOpacity(ctx)) }
    var themeMode by remember { mutableStateOf(Prefs.themeMode(ctx)) }
    var ambientMode by remember { mutableStateOf(Prefs.ambientMode(ctx)) }
    var quietNav by remember { mutableStateOf(Prefs.quietNav(ctx)) }
    var autoEdge by remember { mutableStateOf(Prefs.autoEdge(ctx)) }
    val lowRam = remember(ctx) { ctx.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true }
    val powerSave = ambientMode == Prefs.AMBIENT_POWER || lowRam
    val skin = remember(state.night, glassMode, themeMode, state.themeAccent, state.themeOnAccent) {
        paletteFor(
            themeMode,
            state.night,
            state.themeAccent,
            glassMode != Prefs.GLASS_GLASS,
            state.themeOnAccent
        )
    }
    val density = LocalDensity.current

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // 时钟只需精确到分钟：对齐到下一个整分钟再重组，息屏期间彻底暂停，避免常驻整树高频重组
    LaunchedEffect(screenOn) {
        if (!screenOn) return@LaunchedEffect
        nowMs = System.currentTimeMillis()
        while (isActive) {
            val waitMs = 60_000L - (System.currentTimeMillis() % 60_000L) + 80L
            delay(waitMs)
            nowMs = System.currentTimeMillis()
        }
    }

    // 红绿灯倒计时本地外推：主机每秒下发快照与时间戳，这里只在秒数/新鲜度变化时触发重组，
    // 平时 150ms 轻量检查；息屏或没有活跃路况数据时协程自然结束，不产生常驻开销。
    var trafficTick by remember { mutableIntStateOf(0) }
    val trafficNow = remember(
        trafficTick, nav.measurementAt, screenOn, nav.trafficColor, nav.trafficSeconds, nav.trafficUpdatedAt,
        nav.trafficCongestion, nav.trafficRoadUpdatedAt, nav.remainTrafficLights, nav.trafficWaitRound
    ) { System.currentTimeMillis() }
    // 主机断更时也准时撤下读数。只在到期点唤醒，不额外常驻轮询。
    LaunchedEffect(screenOn, nav.measurementAt) {
        if (!screenOn) return@LaunchedEffect
        val at = nav.measurementAt
        if (!DrivingSamples.fresh(at, System.currentTimeMillis(), DrivingSamples.ROAD_MS)) return@LaunchedEffect
        for (limit in listOf(DrivingSamples.SPEED_MS, DrivingSamples.ROAD_MS)) {
            val wait = at + limit - System.currentTimeMillis()
            if (wait > 0L) {
                delay(wait)
                trafficTick++
            }
        }
    }
    val car = state.car
    val until = car.speedUntilMs.takeIf { it > 0L } ?: car.validUntilMs
    var speedExpired by remember(screenOn, until) {
        mutableStateOf(until > 0L && SystemClock.elapsedRealtime() >= until)
    }
    LaunchedEffect(screenOn, until, car.speedKph != null) {
        if (screenOn && until > 0L && car.speedKph != null && !speedExpired) {
            delay((until - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            speedExpired = true
        }
    }
    val liveCarSpeed = if (speedExpired) null else car.freshSpeed(SystemClock.elapsedRealtime())
    // 隐藏中间态资格：仅高德在后台且仍有导航/巡航数据时成立（平时无法主动进入）；
    // 导航应用全屏显示时不出现中间态
    val cruisePanel = cruiseOn && CruisePolicy.hasInfo(nav, trafficNow, liveCarSpeed)
    val navMidEligible = !state.fullscreen && !state.launcherSettings &&
        (cruisePanel || (nav.active && NavMidLogic.eligible(nav, trafficNow)))
    LaunchedEffect(
        nav.trafficColor, nav.trafficSeconds, nav.trafficUpdatedAt,
        nav.trafficCongestion, nav.trafficRoadUpdatedAt, screenOn
    ) {
        if (!screenOn) return@LaunchedEffect
        var lastKey = ""
        while (isActive) {
            val now = System.currentTimeMillis()
            val key = TrafficUiLogic.tickKey(nav, now)
            if (key != lastKey) {
                lastKey = key
                trafficTick++
            }
            if (!TrafficUiLogic.isActive(nav, now)) break
            delay(150)
        }
    }

    // 插件自己的偏好：点快捷操作立即生效，同时每秒跟设置页保持一致（不依赖时钟重组）
    var lyricsPref by remember { mutableStateOf(Prefs.lyrics(ctx)) }
    val quietSurface = state.launcherSettings || navPick != null || WindowInsets.ime.getBottom(density) > 0
    val lyricsOn = !quietSurface && !VoicePriority.busy(voice.phase) && !NavCollapseLogic.nearTurn(nav) &&
        nav.showLyrics(lyricsPref, Prefs.lyricsEditedAt.longValue)
    var lyricsTransOn by remember { mutableStateOf(Prefs.lyricsTranslation(ctx)) }
    var pluginEventsOn by remember { mutableStateOf(Prefs.pluginEvents(ctx)) }
    var mutedPlugins by remember { mutableStateOf(Prefs.mutedPlugins(ctx)) }
    var pinned by remember { mutableStateOf(Prefs.pinned(ctx)) }
    var showPerformance by remember { mutableStateOf(Prefs.showPerformance(ctx)) }
    var customApps by remember { mutableStateOf(Prefs.customQuickApps(ctx)) }
    var petSide by remember { mutableStateOf(Prefs.petSide(ctx)) }
    var autoEdgeDelay by remember { mutableIntStateOf(Prefs.autoEdgeDelaySec(ctx)) }
    var edgeFlow by remember { mutableStateOf(Prefs.edgeFlow(ctx)) }
    var edgeHeightDp by remember { mutableIntStateOf(Prefs.edgeHeightDp(ctx)) }
    var edgeTapAction by remember { mutableStateOf(Prefs.edgeTapAction(ctx)) }
    var navCollapsed by remember { mutableStateOf(Prefs.navCollapsed(ctx)) }
    var navDetail by remember { mutableStateOf(Prefs.navDetail(ctx)) }
    var activitySec by remember { mutableIntStateOf(Prefs.activitySec(ctx)) }
    var collapseSec by remember { mutableFloatStateOf(Prefs.collapseSec(ctx)) }
    var collapsePolicy by remember { mutableStateOf(Prefs.collapsePolicy(ctx)) }
    var tabs by remember { mutableStateOf(tabListFromPrefs(ctx)) }
    var tab by remember {
        mutableStateOf(
            tabFromKey(Prefs.lastTabKey(ctx)).let { t ->
                if (t in tabs) t else tabs.first()
            }
        )
    }
    var burnInOn by remember { mutableStateOf(Prefs.burnIn(ctx)) }
    var prefsVersion by remember { mutableIntStateOf(0) }
    DisposableEffect(ctx) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> prefsVersion++ }
        Prefs.addChangeListener(ctx, listener)
        onDispose { Prefs.removeChangeListener(ctx, listener) }
    }
    LaunchedEffect(prefsVersion) {
        val slotOn = Prefs.pinnedSlot(ctx)
        if (slotOn != pinnedSlotOn) pinnedSlotOn = slotOn
        val l = Prefs.lyrics(ctx)
        if (l != lyricsPref) lyricsPref = l
        val lt = Prefs.lyricsTranslation(ctx)
        if (lt != lyricsTransOn) lyricsTransOn = lt
        val p = Prefs.pluginEvents(ctx)
        if (p != pluginEventsOn) pluginEventsOn = p
        val mp = Prefs.mutedPlugins(ctx)
        if (mp != mutedPlugins) mutedPlugins = mp
        val pin = Prefs.pinned(ctx)
        if (pin != pinned) pinned = pin
        val gm = Prefs.glassMode(ctx)
        if (gm != glassMode) glassMode = gm
        val eo = Prefs.expandedBgOpacity(ctx)
        if (eo != expandedBgOpacity) expandedBgOpacity = eo
        val tm = Prefs.themeMode(ctx)
        if (tm != themeMode) themeMode = tm
        val am = Prefs.ambientMode(ctx)
        if (am != ambientMode) ambientMode = am
        val ef = Prefs.edgeFlow(ctx)
        if (ef != edgeFlow) edgeFlow = ef
        val eh = Prefs.edgeHeightDp(ctx)
        if (eh != edgeHeightDp) edgeHeightDp = eh
        val et = Prefs.edgeTapAction(ctx)
        if (et != edgeTapAction) edgeTapAction = et
        cruiseOn = Prefs.cruise(ctx)
        val qn = Prefs.quietNav(ctx)
        if (qn != quietNav) quietNav = qn
        val ne = Prefs.autoEdge(ctx)
        if (ne != autoEdge) autoEdge = ne
        showPerformance = Prefs.showPerformance(ctx)
        val ca = Prefs.customQuickApps(ctx)
        if (ca != customApps) customApps = ca
        val ps = Prefs.petSide(ctx)
        if (ps != petSide) petSide = ps
        val nd = Prefs.autoEdgeDelaySec(ctx)
        if (nd != autoEdgeDelay) autoEdgeDelay = nd
        val nc = Prefs.navCollapsed(ctx)
        if (nc != navCollapsed) navCollapsed = nc
        val ndtl = Prefs.navDetail(ctx)
        if (ndtl != navDetail) navDetail = ndtl
        val asec = Prefs.activitySec(ctx)
        if (asec != activitySec) activitySec = asec
        val csec = Prefs.collapseSec(ctx)
        if (csec != collapseSec) collapseSec = csec
        val cp = Prefs.collapsePolicy(ctx)
        if (cp != collapsePolicy) collapsePolicy = cp
        val bi = Prefs.burnIn(ctx)
        if (bi != burnInOn) burnInOn = bi
        val tl = tabListFromPrefs(ctx)
        if (tl != tabs) {
            tabs = tl
            if (tab !in tl) tab = tl.first()
        }
    }

    val cal = remember(nowMs) { Calendar.getInstance().apply { timeInMillis = nowMs } }
    val clock = remember(nowMs) {
        "%02d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    }
    val dateText = remember(nowMs) {
        val w = "日一二三四五六"[cal.get(Calendar.DAY_OF_WEEK) - 1]
        "${cal.get(Calendar.MONTH) + 1}月${cal.get(Calendar.DAY_OF_MONTH)}日 周$w"
    }

    var activity by remember { mutableStateOf<IslandActivity?>(null) }
    val pendingActivities = remember { mutableStateListOf<IslandActivity>() }
    var expanded by remember { mutableStateOf(false) }
    // 导航速览隐藏中间态：具备“高德后台 + 导航/巡航”资格后，先在收起态停留几秒，
    // 再自动进入中间态；手动收起同样回胶囊停顿几秒后重新进入，展开或资格消失时取消计时。
    var midDismissed by remember { mutableStateOf(true) }
    var cruiseHidden by remember(cruisePanel) { mutableStateOf(false) }
    val sidePick = navPick?.side == true
    val midActive = !sidePick && navMidEligible && !midDismissed && !expanded
    val midActiveNow by rememberUpdatedState(midActive)
    // 展开面板独立挂载：收起时最多保留 100ms 做淡出，随后强制卸载。
    // 以前的退出动画一旦因帧时钟异常挂住，旧面板会一直留在最上层且点 X 无响应。
    var panelMounted by remember { mutableStateOf(false) }
    var redrawTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(expanded) {
        if (expanded) {
            panelMounted = true
        } else if (panelMounted) {
            delay(100)
            panelMounted = false
        }
    }
    // 本次展开的临时锁定：点右上角小锁后本次不自动收起，收起或重新展开自动复位
    var expandLocked by remember { mutableStateOf(false) }
    var touchSeq by remember { mutableIntStateOf(0) }
    // 极细边只能在常规收起态下进入：收起态上滑进入，或进入全屏应用停留数秒自动进入
    var edgeActive by remember { mutableStateOf(false) }
    // 进入设置等场景时就清掉速览，避免返回桌面时先闪现一帧再开始等待。
    LaunchedEffect(navMidEligible) {
        midDismissed = true
        if (navMidEligible && !expanded) edgeActive = false
    }
    // 收起态停留延迟：资格有效、未展开、未进入极细边且当前不在中间态时开始计时，
    // 到点后自动进入中间态；用户点“收起”、展开或资格消失都会重置/取消这段计时。
    LaunchedEffect(navMidEligible, midActive, midDismissed, expanded, edgeActive, cruisePanel, cruiseHidden) {
        if (!navMidEligible || expanded || midActive || edgeActive) return@LaunchedEffect
        if (cruiseHidden && cruisePanel) return@LaunchedEffect
        delay(if (cruisePanel) 350L else NavMidLogic.MID_AUTO_DELAY_MS)
        if (navMidEligible && !expanded && !edgeActive) {
            midDismissed = false
        }
    }
    // 用户手动点极细边回到常规胶囊后，本次全屏停留期间先不再自动缩回细边
    var edgeManualExit by remember { mutableStateOf(false) }
    // 收起/切入极细边后的短时触摸保护：挡住残留的按下/抬起，避免刚收起又被同一次触摸弹开
    var touchGuardUntil by remember { mutableLongStateOf(0L) }
    fun guardTouch(ms: Long = 220L) {
        touchGuardUntil = maxOf(touchGuardUntil, SystemClock.uptimeMillis() + ms)
    }
    fun expandFromSignal() {
        edgeActive = false
        expanded = true
        touchSeq++
    }
    // 收起态主窗口不可触摸，由贴在胶囊上的透明代理窗口接住点击后递增这个信号：
    // 常规胶囊点击展开；极细边点击先回到常规收起胶囊，不直接展开
    LaunchedEffect(expandSignal.value) {
        if (SystemClock.uptimeMillis() < touchGuardUntil) return@LaunchedEffect
        if (expandSignal.value > 0 && !expanded) {
            if (edgeActive) {
                if (edgeTapAction == Prefs.EDGE_TAP_EXPAND) {
                    expandFromSignal()
                } else {
                    edgeActive = false
                    edgeManualExit = true
                    touchSeq++
                }
            } else {
                expandFromSignal()
            }
        }
    }
    // 从顶部细边/胶囊向下滑：直接展开面板
    LaunchedEffect(swipeExpandSignal.value) {
        if (SystemClock.uptimeMillis() < touchGuardUntil) return@LaunchedEffect
        if (swipeExpandSignal.value > 0 && !expanded) {
            expandFromSignal()
        }
    }
    // 常规收起胶囊上向上滑动：先进入极细边（极细边状态下再上滑无效果）
    LaunchedEffect(edgeSignal.value) {
        if (SystemClock.uptimeMillis() < touchGuardUntil) return@LaunchedEffect
        if (edgeSignal.value > 0 && !expanded) {
            edgeActive = true
            guardTouch(140L)
            touchSeq++
        }
    }
    // 展开 → 收起、常规胶囊 → 极细边的切换瞬间设置防止残留触摸的保护期
    var wasExpandedForGuard by remember { mutableStateOf(false) }
    LaunchedEffect(expanded, edgeActive) {
        if (wasExpandedForGuard && !expanded) guardTouch(220L)
        wasExpandedForGuard = expanded
    }
    // 全屏应用：常规收起态停留数秒后自动进入极细边；展开后再收起会重新从常规胶囊开始。
    // 导航速览中间态显示期间不触发自动极细边，否则会把导航信息压回细线。
    LaunchedEffect(expanded, edgeActive, state.fullscreen, autoEdge, autoEdgeDelay, edgeManualExit, touchSeq, midActive) {
        if (!expanded && !midActive && !edgeActive && state.fullscreen && autoEdge && !edgeManualExit) {
            delay(autoEdgeDelay * 1000L)
            if (!expanded && !midActiveNow && !edgeActive && state.fullscreen && autoEdge && !edgeManualExit) {
                edgeActive = true
            }
        }
    }
    // 离开全屏应用（回到桌面）自动退出极细边；手动点细边回胶囊的抑制也随下次全屏重新生效
    LaunchedEffect(state.fullscreen) {
        if (!state.fullscreen) {
            if (edgeActive && !expanded) edgeActive = false
            edgeManualExit = false
        }
    }
    LaunchedEffect(expanded) {
        if (expanded) edgeManualExit = false else expandLocked = false
    }
    var lastNavSig by remember { mutableStateOf("") }
    var lastNavActive by remember { mutableStateOf(false) }
    var navNearFired by remember { mutableStateOf(false) }
    val recentActivities = remember { mutableStateListOf<IslandActivity>() }
    var historyOpen by remember { mutableStateOf(false) }

    fun isHudKey(key: String): Boolean = key.startsWith("hud:")

    fun recordRecent(a: IslandActivity) {
        if (a.title.isBlank() && a.subtitle.isBlank()) return
        if (isHudKey(a.key)) return
        // 同一来源的相同内容只保留最新一条，最多留 12 条
        recentActivities.removeAll {
            it.key == a.key && it.title == a.title && it.subtitle == a.subtitle
        }
        recentActivities.add(0, a.copy(createdAt = System.currentTimeMillis()))
        while (recentActivities.size > 12) recentActivities.removeAt(recentActivities.lastIndex)
    }

    fun tunedActivity(a: IslandActivity): IslandActivity = when {
        // 导航固定 3.6 秒、HUD 固定 1.6 秒、语音自带时长，仅普通插件动态跟随设置
        a.isVoice || a.key == "nav" || isHudKey(a.key) -> a
        a.durationMs != 3600L && a.durationMs != 3200L -> a
        else -> a.copy(durationMs = activitySec * 1000L)
    }

    fun enqueueActivity(raw: IslandActivity) {
        val a = tunedActivity(raw)
        pendingActivities.removeAll { it.key == a.key }
        pendingActivities.add(a.copy(createdAt = System.currentTimeMillis()))
        while (pendingActivities.size > 4) {
            val idx = ActivityArbiter.evictionIndex(
                pendingActivities.map { ActivityArbiter.Entry(it.key, activityPriority(it), it.createdAt) }
            )
            pendingActivities.removeAt(idx.coerceIn(0, pendingActivities.lastIndex))
        }
    }

    val nearTurn = NavCollapseLogic.nearTurn(nav)
    val protectedPriority by rememberUpdatedState(
        maxOf(if (quietSurface) 80 else 0, VoicePriority.threshold(nearTurn, voice.phase))
    )
    fun allowed(a: IslandActivity): Boolean = activityPriority(a) >= protectedPriority
    fun popNextActivity() {
        val now = System.currentTimeMillis()
        pendingActivities.removeAll { now - it.createdAt > (if (isHudKey(it.key)) 1600L else 12_000L) }
        val next = pendingActivities.filter(::allowed).maxWithOrNull(
            compareBy<IslandActivity> { activityPriority(it) }.thenBy { -it.createdAt }
        )
        if (next != null) pendingActivities.removeAll { it.key == next.key }
        activity = next?.copy(createdAt = now)
    }

    fun postActivity(raw: IslandActivity, force: Boolean = false) {
        val a = tunedActivity(raw)
        val cur = activity
        val now = System.currentTimeMillis()
        // 临近路口或语音交互期间，普通提示只能排队，不能把导航/语音临时活动顶掉。
        if (!allowed(a)) {
            enqueueActivity(a)
            return
        }
        if (cur != null && now - cur.createdAt < cur.durationMs) {
            if (cur.key == a.key) {
                // 同一来源的新数据原地刷新，不重置 TTL，避免持续事件把胶囊永久占住
                activity = a.copy(createdAt = cur.createdAt)
                recordRecent(a)
                return
            }
            val np = activityPriority(a)
            val cp = activityPriority(cur)
            if (np < cp) {
                enqueueActivity(a)
                return
            }
            if (np == cp && !force && now - cur.createdAt < 1200L) {
                enqueueActivity(a)
                return
            }
            if (np > cp && !force && now - cur.createdAt < 700L) {
                enqueueActivity(a)
                return
            }
            if (np < cp) return
        }
        pendingActivities.removeAll { it.key == a.key }
        activity = a.copy(createdAt = now)
        recordRecent(a)
    }

    // 唤醒期间即使原本没有临时活动也能恢复队列。始终复核保护优先级。
    LaunchedEffect(protectedPriority, expanded, sidePick) {
        val current = activity
        if (current != null && !allowed(current)) {
            if (!isHudKey(current.key) && !current.isVoice) enqueueActivity(current)
            activity = null
        }
        if (!expanded && !sidePick && activity == null && pendingActivities.isNotEmpty()) popNextActivity()
    }

    // 临时活动到点自动收回到常态/媒体，并依次播放排队中的下一条
    val actForTimer = activity
    LaunchedEffect(actForTimer?.createdAt, actForTimer?.key, actForTimer?.durationMs) {
        val a = actForTimer ?: return@LaunchedEffect
        delay(a.durationMs + 80L)
        val cur = activity
        if (cur != null && cur.key == a.key && cur.createdAt == a.createdAt) {
            popNextActivity()
        }
    }

    // 系统瞬态 HUD：音量 / 亮度 / WLAN / 蓝牙变化时，在收起胶囊里短暂展示 1.6 秒
    val prevSystem = remember { androidx.compose.runtime.mutableStateOf<IslandSystem?>(null) }
    LaunchedEffect(
        system.volume, system.brightness,
        system.wifiOn, system.wifiConnected, system.wifiName,
        system.btOn, system.btConnected, system.btName
    ) {
        val prev = prevSystem.value
        prevSystem.value = system
        if (prev == null) return@LaunchedEffect
        if (expanded) return@LaunchedEffect
        fun hud(key: String, title: String, subtitle: String, progress: Float? = null) {
            postActivity(
                IslandActivity(
                    key = "hud:$key",
                    title = title,
                    subtitle = subtitle,
                    progress = progress,
                    durationMs = 1600L
                ),
                force = false
            )
        }
        if (prev.volume >= 0f && system.volume >= 0f && abs(system.volume - prev.volume) > 0.02f) {
            hud("vol", "音量", "${(system.volume * 100).roundToInt()}%", system.volume)
        }
        if (prev.brightness >= 0f && system.brightness >= 0f && abs(system.brightness - prev.brightness) > 0.02f) {
            hud("brightness", "亮度", "${(system.brightness * 100).roundToInt()}%", system.brightness)
        }
        if (prev.wifiOn != system.wifiOn || prev.wifiConnected != system.wifiConnected ||
            (system.wifiConnected && prev.wifiName != system.wifiName)
        ) {
            val sub = when {
                system.wifiConnected -> "已连接 ${system.wifiName.ifBlank { "WLAN" }}"
                system.wifiOn -> "已打开，未连接"
                else -> "已关闭"
            }
            hud("wifi", "WLAN", sub)
        }
        if (prev.btOn != system.btOn || prev.btConnected != system.btConnected ||
            (system.btConnected && prev.btName != system.btName)
        ) {
            val sub = when {
                system.btConnected -> "已连接 ${system.btName.ifBlank { "蓝牙设备" }}"
                system.btOn -> "已打开，未连接"
                else -> "已关闭"
            }
            hud("bt", "蓝牙", sub)
        }
    }

    // 桌面推来的插件实时事件 → 灵动岛实时活动（同源 2.5 秒内合并，不打断正在展示的活动）
    val pluginOnNow by rememberUpdatedState(pluginEventsOn)
    val mutedPluginsNow by rememberUpdatedState(mutedPlugins)
    val eventSeenAt = remember { mutableMapOf<String, Long>() }
    LaunchedEffect(events) {
        events.collect { ev ->
            if (ev.clear) {
                pendingActivities.removeAll { it.key == ev.key }
                if (activity?.key == ev.key) popNextActivity()
                return@collect
            }
            if (!pluginOnNow && !ev.isVoice) return@collect
            if (!ev.isVoice && ev.pkg.isNotBlank() && ev.pkg in mutedPluginsNow) return@collect
            if (ev.subtitle.isBlank() && ev.title.isBlank()) return@collect
            val now = System.currentTimeMillis()
            if (eventSeenAt.size > 32) {
                eventSeenAt.entries.removeAll { now - it.value > 60_000L }
            }
            if (!ev.isVoice) {
                val last = eventSeenAt[ev.key]
                if (last != null && now - last < 2500L) return@collect
                eventSeenAt[ev.key] = now
            }
            postActivity(
                IslandActivity(
                    key = ev.key,
                    title = ev.title,
                    subtitle = ev.subtitle,
                    progress = ev.progress,
                    colorArgb = ev.colorArgb,
                    pkg = ev.pkg,
                    cardKey = ev.cardKey,
                    isVoice = ev.isVoice,
                    durationMs = ev.durationMs
                ),
                force = ev.isVoice
            )
        }
    }

    // 灵动岛气泡提示：参考常见灵动岛/Toast 实现，队列串行展示，自动消失，也可点 × 提前关闭；
    // 气泡是独立悬浮卡片，不与胶囊/极细边相连；展开面板或息屏时隐藏并暂停计时，其他收起形态正常展示。
    val bubbleQueue = remember { IslandBubbleQueue() }
    var bubbleCurrent by remember { mutableStateOf<IslandBubbleMessage?>(null) }
    var bubbleDisplay by remember { mutableStateOf<IslandBubbleMessage?>(null) }
    var bubbleWaiting by remember { mutableIntStateOf(0) }
    var bubbleRemainingMs by remember { mutableLongStateOf(0L) }
    var bubbleGen by remember { mutableIntStateOf(0) }
    var bubbleBounds by remember { mutableStateOf<Rect?>(null) }

    fun applyBubbleHead(next: IslandBubbleMessage?) {
        bubbleCurrent = next
        bubbleWaiting = bubbleQueue.waitingCount()
        bubbleRemainingMs = next?.durationMs ?: 0L
        bubbleBounds = null
        bubbleGen++
        if (next != null) bubbleDisplay = next
        android.util.Log.i("IslandService", "气泡展示切换 id=${next?.id} waiting=$bubbleWaiting")
    }

    fun dismissCurrentBubble() {
        bubbleQueue.dismissCurrent()
        applyBubbleHead(bubbleQueue.current())
        touchSeq++
    }

    LaunchedEffect(bubbles) {
        bubbles.collect { msg ->
            val previous = bubbleQueue.current()
            bubbleQueue.discardExpired(System.currentTimeMillis())
            val becameHead = bubbleQueue.enqueue(msg) || previous !== bubbleQueue.current()
            bubbleWaiting = bubbleQueue.waitingCount()
            if (becameHead) applyBubbleHead(bubbleQueue.current())
        }
    }

    // 临近路口和语音交互期间延后普通通知，同时暂停倒计时和提示音。
    val deferBubble = (bubbleCurrent?.priority ?: 0) < 3 &&
        (protectedPriority > 0 || quietSurface)
    LaunchedEffect(bubbleCurrent?.id, bubbleGen, expanded, screenOn, deferBubble) {
        val b = bubbleCurrent ?: return@LaunchedEffect
        if (!screenOn) return@LaunchedEffect
        if (bubbleQueue.discardExpired(System.currentTimeMillis()) !== b) {
            applyBubbleHead(bubbleQueue.current())
            return@LaunchedEffect
        }
        if (deferBubble || expanded) return@LaunchedEffect
        val id = b.id
        val gen = bubbleGen
        val start = SystemClock.uptimeMillis()
        try {
            delay(bubbleRemainingMs.coerceAtLeast(0L))
            if (bubbleCurrent?.id == id && bubbleGen == gen) {
                bubbleQueue.dismissCurrent()
                applyBubbleHead(bubbleQueue.current())
            }
        } catch (ce: CancellationException) {
            if (bubbleCurrent?.id == id && bubbleGen == gen) {
                bubbleRemainingMs = (bubbleRemainingMs - (SystemClock.uptimeMillis() - start)).coerceAtLeast(0L)
            }
            throw ce
        }
    }

    val bubbleVisible = bubbleCurrent != null && !expanded && screenOn && !deferBubble &&
        bubbleCurrent?.let { System.currentTimeMillis() - it.createdAt <= maxOf(30_000L,it.durationMs * 2) } == true
    val bubbleRect = if (bubbleVisible) bubbleBounds else null

    // 气泡真正出现在屏幕上时播放提示音；隐藏在展开面板/息屏期间不响，恢复显示后再响
    LaunchedEffect(bubbleVisible, bubbleCurrent?.id, bubbleGen) {
        if (bubbleVisible && bubbleCurrent != null && Prefs.bubbleSound(ctx)) {
            BubbleSoundPlayer.play(ctx)
        }
    }

    // 导航转向变化 → 短暂弹出导航活动；只在转向/道路变化或接近路口时提醒一次，
    // 不再每掉 100 米就重弹一次，也不会盖住正在播放的临时事件。
    LaunchedEffect(nav.active, nav.turnRoad, nav.destination, nav.road, nav.turnDistanceM in 0..120) {
        if (!nav.active) {
            lastNavSig = ""
            lastNavActive = false
            navNearFired = false
            return@LaunchedEffect
        }
        val near = nav.turnRoad.isNotBlank() && nav.turnDistanceM in 0..120
        val sig = listOf(nav.turnRoad, nav.destination, nav.road).joinToString("|")
        if (nav.active == lastNavActive && sig == lastNavSig && (!near || navNearFired)) return@LaunchedEffect
        val baseChanged = sig != lastNavSig
        if (baseChanged) navNearFired = false
        lastNavActive = true
        lastNavSig = sig
        if (near) navNearFired = true
        if (quietNav) return@LaunchedEffect
        if (!baseChanged && near) {
            // 同一路口的接近提醒只弹一次；如果正好被别的活动占着也走队列
        }
        val what = when {
            nav.turnRoad.isNotBlank() -> "转入 ${nav.turnRoad}"
            nav.road.isNotBlank() -> "沿 ${nav.road} 行驶"
            else -> nav.remaining.ifBlank { "导航中" }
        }
        val dist = if (nav.turnDistanceM > 0 && nav.turnRoad.isNotBlank()) " · ${nav.turnDistanceM} 米" else ""
        postActivity(
            IslandActivity(
                key = "nav",
                title = "导航",
                subtitle = (what + dist).take(32),
                durationMs = 3600L
            ),
            force = false
        )
    }

    val act = activity?.takeIf { allowed(it) && System.currentTimeMillis() - it.createdAt < it.durationMs }
    val mediaActive = media.available && media.title.isNotBlank() &&
        (media.isPlaying || media.durationMs > 0L || media.artist.isNotBlank())
    val navActiveNow = NavCollapseLogic.navHasContent(nav, trafficNow)
    val navShown = nav.active && navActiveNow && when (navCollapsed) {
        // 仅转向提示：平时让位给媒体/待机，接近路口 600 米内才把导航抬到收起态
        Prefs.NAV_COLLAPSED_TURN -> NavCollapseLogic.nearTurn(nav)
        else -> true
    }
    val miniMediaVisible = NavCollapseLogic.showMiniMedia(navCollapsed, nav, media, trafficNow)
    val normalMode = when {
        act != null -> IslandMode.ACTIVITY
        navShown -> IslandMode.NAV
        mediaActive -> IslandMode.MEDIA
        else -> IslandMode.IDLE
    }
    // 极细边只在收起态、且由收起态上滑或全屏应用计时触发，展开态永远不会直接跳到极细边
    val mode = if (sidePick) IslandMode.PET else if (!expanded && !midActive && edgeActive) IslandMode.EDGE else normalMode

    // 语音助手状态：唤醒/说话/处理时自动展开成大面板，识别与回复都在灵动岛里显示；
    // 语音没装或没开插件时这些事件不会到达，界面保持原样。
    var voiceShown by remember { mutableStateOf(false) }
    var voiceAutoExpanded by remember { mutableStateOf(false) }
    var weatherOpen by remember { mutableStateOf(false) }
    // 收起、切页或被语音 / 选点打断时丢弃未保存的草稿。
    var editingApps by remember(expanded, tab, navPick?.seq) { mutableStateOf(false) }
    var appsDraft by remember(editingApps) { mutableStateOf(customApps) }
    var briefReply by remember { mutableStateOf("") }
    val brief = quickResult(voice)
    val inlineVoice = VoicePriority.embedded(nav.active, quietNav, nearTurn, voice)
    val continuingBrief = voice.phase == "listening" && voice.session && voice.partial.isBlank() && briefReply.isNotBlank()
    // 新版由桌面负责侧卡，旧版桌面仍支持顶部选点。
    LaunchedEffect(navPick?.seq) {
        if (sidePick) {
            expanded = false
            edgeActive = false
            voiceShown = false
            voiceAutoExpanded = false
            weatherOpen = false
            historyOpen = false
            return@LaunchedEffect
        }
        if (navPick != null) {
            // 导航候选优先于天气/历史页，避免候选被旧面板挡住
            weatherOpen = false
            historyOpen = false
            if (!expanded) {
                edgeActive = false
                expanded = true
                voiceAutoExpanded = true
                touchSeq++
            }
        }
    }
    LaunchedEffect(voice.seq, voice.phase, inlineVoice, nav.active, brief, continuingBrief, sidePick) {
        if (sidePick) {
            briefReply = ""
            return@LaunchedEffect
        }
        if (brief) briefReply = VoicePriority.line(voice)
        else if (!continuingBrief) briefReply = ""
        if (NavFeedback.isReceipt(voice) ||
            ((brief || continuingBrief) && !editingApps && !pinned && !expandLocked)) {
            if (voiceAutoExpanded) expanded = false
            voiceAutoExpanded = false
            edgeActive = false
            voiceShown = true
            return@LaunchedEffect
        }
        val quietNow = inlineVoice
        if (quietNow && voiceAutoExpanded && !pinned && !expandLocked && !editingApps) {
            expanded = false
            voiceAutoExpanded = false
        }
        when (voice.phase) {
            "waking", "listening", "processing", "preparing", "speaking" -> {
                if (quietNow) {
                    // 导航安静模式：不自动展开；但保留 voiceShown，用户手动点开胶囊仍能看到语音详情
                    voiceShown = true
                    voiceAutoExpanded = false
                } else {
                    edgeActive = false
                    expanded = true
                    voiceAutoExpanded = true
                    voiceShown = true
                    weatherOpen = false
                    touchSeq++
                }
            }
            "done" -> {
                if (quietNow) {
                    voiceShown = true
                    voiceAutoExpanded = false
                } else {
                    if (!voiceShown) {
                        edgeActive = false
                        expanded = true
                        voiceAutoExpanded = true
                        weatherOpen = false
                        touchSeq++
                    }
                    voiceShown = true
                }
            }
            "idle" -> {
                if (voiceShown) {
                    voiceShown = false
                    if (voiceAutoExpanded && !editingApps && !Prefs.pinned(ctx)) {
                        edgeActive = false
                        expanded = false
                        touchSeq++
                    }
                    voiceAutoExpanded = false
                }
            }
        }
    }
    // 指令回复展示时长随回复长度增加；触摸面板会刷新倒计时，避免长回复没看完就收起
    val doneDwellMs = (4500L + voice.reply.length.coerceAtMost(120) * 80L).coerceAtMost(12000L)
    LaunchedEffect(voice.seq, voice.phase, touchSeq) {
        if (voice.phase == "done") {
            delay(doneDwellMs)
            voiceShown = false
            if (voiceAutoExpanded && !editingApps && !Prefs.pinned(ctx)) {
                expanded = false
            }
            voiceAutoExpanded = false
        }
    }

    // 自动收起：展开后按配置秒数无操作缩回胶囊；“保持展开”、右上角临时锁定、语音进行中
    // 以及按页面策略声明常驻的页面不自动收。面板内任意按压/拖动/滑动都会刷新最后操作时间，
    // 手指按住期间不计时，避免操作中被收起。
    val lastActionAt = remember { java.util.concurrent.atomic.AtomicLong(SystemClock.uptimeMillis()) }
    val panelPointerDown = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val voiceBusyNow = voiceShown && (
        voice.phase == "waking" || voice.phase == "listening" || voice.phase == "processing" ||
            voice.phase == "preparing" || voice.phase == "speaking" || voice.phase == "done"
        )
    val effectiveCollapseSec = if (driving) minOf(collapseSec, 8f) else collapseSec
    LaunchedEffect(
        expanded, touchSeq, tab, pinned, voiceShown, voice.phase, voice.seq, effectiveCollapseSec,
        collapsePolicy, expandLocked, navPick?.seq, editingApps
    ) {
        if (!expanded || editingApps) return@LaunchedEffect
        if (AutoCollapseLogic.shouldKeepOpen(
                pinned = pinned,
                tempLocked = expandLocked,
                policy = collapsePolicy,
                tabKey = tab.key,
                navPickOpen = navPick != null,
                voiceBusy = voiceBusyNow
            )
        ) return@LaunchedEffect
        val limitMs = (effectiveCollapseSec * 1000f).roundToInt().toLong()
        lastActionAt.set(SystemClock.uptimeMillis())
        while (true) {
            delay(200L)
            val now = SystemClock.uptimeMillis()
            if (panelPointerDown.get()) {
                lastActionAt.set(now)
            } else if (now - lastActionAt.get() >= limitMs) {
                edgeActive = false
                expanded = false
                break
            }
        }
    }

    // 按 PC 规则计算收起态尺寸（小野占位 38dp，左右位置可配置）
    // v3 插件常驻位：汇总所有插件的常驻数据，多插件每 4.5 秒轮播；待机与媒体收起态显示，
// 临时活动与导航态让位给主内容，可在设置里整体关闭
    val pinnedSlots = remember(plugins, pinnedSlotOn, showPerformance) {
        if (!pinnedSlotOn) emptyList() else {
            val hidden = if (showPerformance) emptySet() else setOf("uptime", "memory", "cpu", "gpu")
            plugins.flatMap { pk -> pk.pinnedList.ifEmpty { listOfNotNull(pk.pinned) } }
                .filter { showPerformance || it.cardKey.substringAfterLast('/') !in hidden }
                .sortedBy { if (it.cardKey.endsWith("/traffic")) 0 else 1 }
        }
    }
    LaunchedEffect(pinnedSlots.size) {
        if (pinnedRotIdx >= pinnedSlots.size) pinnedRotIdx = 0
        if (pinnedSlots.size > 1) {
            while (true) {
                delay(4500)
                pinnedRotIdx = (pinnedRotIdx + 1) % pinnedSlots.size
            }
        }
    }
    val pinnedSlot = pinnedSlots.getOrNull(pinnedRotIdx % maxOf(1, pinnedSlots.size))
    val pinnedPluginText = remember(pinnedSlot) {
        pinnedSlot?.let { pn -> listOf(pn.title, pn.value).filter { it.isNotBlank() }.joinToString(" ") }
    }
    val openPinned: () -> Unit = {
        val pn = pinnedSlot
        if (pn != null) {
            if (pn.cardKey.isNotBlank()) HostBridge.cmd(ctx, HostBridge.CMD_PLUGIN_OPEN, pn.cardKey)
            else if (pn.pkg.isNotBlank()) HostBridge.openApp(ctx, pn.pkg)
        }
    }
    // 常驻位按“标题/数值各自上限”预留稳定宽度：轮播换卡或数值跳动时不改变胶囊总宽
    val pinnedShapeKey = remember(pinnedSlots) {
        pinnedSlots.map {
            Triple(it.badge.take(4), it.title.isNotBlank() && IslandVehicleSummary.metricFor(it.cardKey) == null,
                it.value.isNotBlank())
        }
    }
    val pinnedChipW = remember(pinnedShapeKey, density) {
        var worst = 0f
        val badgePaint = APaint().apply {
            isAntiAlias = true
            textSize = with(density) { 10.sp.toPx() }
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        for (p in pinnedSlots) {
            if (p.title.isBlank() && p.value.isBlank()) continue
            // 车况用 16dp 仪表图标替代通用图标和标题，按实际结构预留稳定宽度。
            val vehicle = IslandVehicleSummary.metricFor(p.cardKey) != null
            var wPx = with(density) { (if (vehicle) 32.dp else 28.dp).toPx() }
            if (p.badge.isNotBlank()) {
                wPx += with(density) { 3.dp.toPx() } + badgePaint.measureText(p.badge.take(4))
            }
            if (!vehicle && p.title.isNotBlank()) wPx += with(density) { (4.dp + 44.dp).toPx() }
            if (p.value.isNotBlank()) wPx += with(density) { (4.dp + 58.dp).toPx() }
            if (wPx > worst) worst = wPx
        }
        with(density) { worst.toDp() }
    }
    val pinnedReserveActive = pinnedChipW > 0.dp
    val pinnedExtraW = if (pinnedReserveActive) 7.dp + pinnedChipW else 0.dp
    val idleBaseW = if (weather.hasData && weather.tempC != null) 246.dp else 184.dp
    val idleW = idleBaseW + if (pinnedReserveActive) 8.dp + pinnedChipW else 0.dp
    // 仅可见的进度条和逐行歌词需要本地插值。导航小封面、控制页等直接采用宿主状态。
    val clockPeriod = PanelPolicy.clockMs(screenOn, media.isPlaying, expanded,
        progress = !voiceShown && navPick == null && !weatherOpen && !historyOpen &&
            (tab == IslandTab.MEDIA || tab == IslandTab.OVERVIEW),
        lyrics = ((midActive && cruisePanel) || (!midActive && mode == IslandMode.MEDIA)) &&
            lyricsOn && media.lyricWindow.isNotEmpty())
    var localClockMs by remember(clockPeriod) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(clockPeriod) {
        if (clockPeriod == 0L) return@LaunchedEffect
        while (isActive) {
            delay(clockPeriod)
            localClockMs = SystemClock.elapsedRealtime()
        }
    }
    val shownMedia = remember(media, clockPeriod, localClockMs) {
        if (clockPeriod > 0L) media.withLocalPosition(localClockMs) else media
    }
    val widestLyricText = media.widestLyric.ifBlank { media.lyric }
    val lyricsActive = lyricsOn && widestLyricText.isNotBlank()
    val plainMediaText = listOf(media.title, media.artist).filter { it.isNotBlank() }.joinToString("  ·  ")
    // 宽度按收起胶囊实际显示的当前歌词测量（与本地时间线一致），长句保持完整不省略
    val activeCompactLyric = remember(shownMedia, lyricsActive, lyricsOn) {
        if (!lyricsOn) "" else {
            val win = shownMedia.lyricWindow
            val idx = MediaClock.activeLyricIndex(win, shownMedia.positionMs)
            val local = if (idx >= 0) win.getOrNull(idx)?.text.orEmpty() else ""
            local.ifBlank { shownMedia.lyric }.ifBlank { widestLyricText }
        }
    }
    val mediaTextForWidth = if (lyricsActive) activeCompactLyric else plainMediaText
    val mediaCandidateW = remember(mediaTextForWidth, lyricsActive, pinnedExtraW, density) {
        val paint = APaint().apply {
            isAntiAlias = true
            textSize = with(density) { 13.5.sp.toPx() }
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val textPx = paint.measureText(mediaTextForWidth)
        // 固定件合计约 172dp（小野34+封面26+来源角标+律动条26+播放42+间距/内边距），再留 26dp 呼吸区
        val basePx = with(density) { (198.dp + pinnedExtraW).toPx() }
        val minPx = with(density) { (380.dp + pinnedExtraW).toPx() }
        val maxPx = with(density) { 680.dp.toPx() }
        with(density) { (basePx + textPx).coerceIn(minPx, maxPx).toDp() }
    }
    // 换歌/开关歌词/常驻位变化立即变宽；同一首歌逐句歌词切换先稳定 260ms，
    // 且与当前宽度差不足 20dp 时不变，避免快节奏歌词让胶囊边缘连续伸缩
    val mediaTrackKey = listOf(media.pkg, media.title, media.artist).joinToString("|")
    var stableMediaW by remember { mutableStateOf(mediaCandidateW) }
    var widthTrackKey by remember { mutableStateOf(mediaTrackKey) }
    var widthLyricsFlag by remember { mutableStateOf(lyricsActive) }
    var widthPinnedExtra by remember { mutableStateOf(pinnedExtraW) }
    LaunchedEffect(mediaTrackKey, lyricsActive, pinnedExtraW, mediaCandidateW) {
        val immediate = mediaTrackKey != widthTrackKey || lyricsActive != widthLyricsFlag ||
            pinnedExtraW != widthPinnedExtra || !lyricsActive
        widthTrackKey = mediaTrackKey
        widthLyricsFlag = lyricsActive
        widthPinnedExtra = pinnedExtraW
        if (immediate) {
            stableMediaW = mediaCandidateW
            return@LaunchedEffect
        }
        if (!MediaWidthGate.shouldUpdate(stableMediaW.value, mediaCandidateW.value)) return@LaunchedEffect
        delay(MediaWidthGate.STABLE_MS)
        if (MediaWidthGate.shouldUpdate(stableMediaW.value, mediaCandidateW.value)) {
            stableMediaW = mediaCandidateW
        }
    }
    val mediaW = stableMediaW
    val actTitleText = act?.title.orEmpty()
    val actSubText = act?.subtitle.orEmpty()
    val actLayout = remember(actTitleText, actSubText, density) {
        if (actTitleText.isBlank() && actSubText.isBlank()) {
            260.dp to false
        } else {
            val tp = APaint().apply {
                isAntiAlias = true
                textSize = with(density) { 13.sp.toPx() }
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val sp = APaint().apply {
                isAntiAlias = true
                textSize = with(density) { 12.sp.toPx() }
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            }
            val wPx = 112f + tp.measureText(actTitleText) + sp.measureText(actSubText) + with(density) { 24.dp.toPx() }
            val minPx = with(density) { 260.dp.toPx() }
            val maxPx = with(density) { 620.dp.toPx() }
            val overflow = wPx > maxPx
            with(density) { wPx.coerceIn(minPx, maxPx).toDp() } to overflow
        }
    }
    val actW = actLayout.first
    val actLong = actLayout.second

    val navTrafficPrimary = TrafficUiLogic.primaryText(nav, trafficNow)
    val navTurn = NavMidLogic.navTurnText(nav)
    val navTurnText = when {
        navTurn.isNotBlank() -> navTurn
        nav.road.isNotBlank() -> "沿 ${nav.road} 行驶"
        nav.active -> nav.remaining.ifBlank { "导航中" }
        navTrafficPrimary.isNotBlank() -> navTrafficPrimary
        else -> "导航中"
    }
    val navDistText = if (nav.turnDistanceM > 0 && nav.turnRoad.isNotBlank()) fmtNavDist(nav.turnDistanceM) else ""
    val navSubText = TrafficUiLogic.compactSubText(nav, trafficNow)
    val navW = remember(navTurnText, navDistText, navSubText, miniMediaVisible, density) {
        val tp = APaint().apply {
            isAntiAlias = true
            textSize = with(density) { 13.sp.toPx() }
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val sp = APaint().apply {
            isAntiAlias = true
            textSize = with(density) { 11.5.sp.toPx() }
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val distW = if (navDistText.isBlank()) 0f else sp.measureText(navDistText) + with(density) { 8.dp.toPx() }
        val line1W = tp.measureText(navTurnText) + distW
        val miniW = if (miniMediaVisible) with(density) { 128.dp.toPx() } else 0f
        val wPx = 116f + maxOf(line1W, sp.measureText(navSubText)) + with(density) { 24.dp.toPx() } + miniW
        val minPx = with(density) { (if (miniMediaVisible) 360.dp else 270.dp).toPx() }
        val maxPx = with(density) { 640.dp.toPx() }
        with(density) { wPx.coerceIn(minPx, maxPx).toDp() }
    }

    val screenWpx = ctx.resources.displayMetrics.widthPixels
    val screenHpx = ctx.resources.displayMetrics.heightPixels
    val screenWdp = with(density) { screenWpx.toDp().value }
    val screenHdp = with(density) { screenHpx.toDp().value }
    val expandedPanelW = PanelLayout.expandedWidthDp(screenWdp).dp
    val midPanelW = if (cruisePanel) minOf(if (mediaActive) 600f else 360f, (screenWdp - 30f).coerceAtLeast(300f)).dp
        else PanelLayout.navMidWidthDp(
        screenWdp = screenWdp,
        laneCount = nav.lanes.size,
        primaryText = NavMidLogic.primaryText(nav, trafficNow),
        secondaryText = NavMidLogic.secondaryText(nav, trafficNow)
    ).dp
    val navDetailed = navDetail == Prefs.NAV_DETAIL_FULL &&
        NavMidLogic.detailInfo(nav, trafficNow, liveCarSpeed).hasAny
    val midPanelH = if (cruisePanel) 140.dp
        else PanelLayout.navMidHeightDp(screenHdp, detailed = navDetailed).dp
    val expandedMaxH = PanelLayout.maxExpandedHeightDp(screenHdp)
    val expandedBaseH = PanelLayout.baseExpandedHeightDp(screenHdp).dp
    val voicePanelShown = voiceShown && voice.phase != "idle" && navPick == null
    val navPickPanelShown = !sidePick && navPick != null && !voicePanelShown && !weatherOpen && !historyOpen
    val overviewActive = expanded && screenOn && tab == IslandTab.OVERVIEW &&
        !voicePanelShown && !navPickPanelShown && !weatherOpen && !historyOpen && !editingApps
    val vehicleReadings = if (overviewActive && expandedMaxH >= 284f && state.car.connected) {
        val until = state.car.validUntilMs
        var expired by remember(until) { mutableStateOf(until <= SystemClock.elapsedRealtime()) }
        LaunchedEffect(until) {
            if (!expired) {
                delay((until - SystemClock.elapsedRealtime()).coerceIn(0L, 12000L))
                expired = true
            }
        }
        if (expired) emptyList() else remember(state.car) { IslandVehicleSummary.readings(state.car) }
    } else emptyList()
    val expandedPanelH = if (navPickPanelShown) {
        PanelLayout.navPickHeightDp(navPick?.items?.size ?: 0, expandedBaseH.value, expandedMaxH).dp
    } else if (tab == IslandTab.OVERVIEW && !voicePanelShown && !weatherOpen && !historyOpen && !editingApps) {
        if (vehicleReadings.isNotEmpty()) expandedBaseH else PanelLayout.overviewHeightDp(screenHdp).dp
    } else expandedBaseH

    val shortVoice = if (nav.ending && !expanded && !midActive && !sidePick &&
        voice.phase !in listOf("waking","listening","processing")) {
        NavFeedback.ENDING
    } else if (!expanded && !midActive && !sidePick && voiceShown && !NavCollapseLogic.nearTurn(nav)) {
        when {
            brief -> VoicePriority.line(voice)
            continuingBrief -> if (voice.micReady) "$briefReply  ·  正在听" else briefReply
            inlineVoice -> VoicePriority.line(voice)
            else -> ""
        }
    } else ""
    val rawBodyW = when {
        shortVoice.isNotBlank() -> (140 + 17 * shortVoice.length.coerceIn(6, 26)).dp
        expanded -> expandedPanelW
        midActive -> midPanelW
        mode == IslandMode.MEDIA -> mediaW
        mode == IslandMode.ACTIVITY -> actW
        mode == IslandMode.NAV -> navW
        mode == IslandMode.EDGE -> 108.dp
        mode == IslandMode.PET -> if (sidePick) 175.dp else 150.dp
        else -> idleW
    }
    // 收起态不能盖住左上角时间与右侧状态图标：按物理密度换算两侧安全区后限宽
    val physDensity = ctx.resources.displayMetrics.density
    val collapsedMaxW = with(density) {
        (ctx.resources.displayMetrics.widthPixels - 420f * physDensity)
            .coerceAtLeast(480f * physDensity).toDp()
    }
    val targetBodyW = when {
        expanded || midActive -> rawBodyW
        else -> minOf(rawBodyW, collapsedMaxW)
    }
    val targetBodyH = when {
        shortVoice.isNotBlank() -> 44.dp
        expanded -> expandedPanelH
        midActive -> midPanelH
        mode == IslandMode.IDLE -> if (pinnedPluginText != null) 42.dp else 36.dp
        mode == IslandMode.MEDIA -> 38.dp
        mode == IslandMode.PET -> 34.dp
        mode == IslandMode.EDGE -> edgeHeightDp.dp
        mode == IslandMode.NAV -> if (miniMediaVisible) 50.dp else 42.dp
        mode == IslandMode.ACTIVITY -> if (actLong) 72.dp else 42.dp
        else -> 42.dp
    }

    // 面板是否处于可交互的展开形态（全屏大面板或导航速览中间态）同步给宿主服务：
    // 服务据此把透明代理窗口贴到面板上并转发面板内触摸，中间态外点也能触发收起。
    val panelOpen by rememberUpdatedState(expanded || midActive)
    LaunchedEffect(Unit) {
        snapshotFlow { panelOpen }.collect { onExpandedChange(it) }
    }
    // 主窗口全程整屏不动且不可触摸；透明代理窗口按状态贴合到实际可交互区域，
    // 避免展开面板外、胶囊外或极细边细条外挡住下层应用。
    LaunchedEffect(expanded, midActive, mode, targetBodyW, targetBodyH, density, screenWpx, screenHpx, pinned, bubbleVisible, bubbleRect) {
        onEdgeStateChange(!expanded && !midActive && mode == IslandMode.EDGE)
        val dm = ctx.resources.displayMetrics
        val screenW = dm.widthPixels.toFloat()
        val screenH = dm.heightPixels.toFloat()
        val bodyPxW = with(density) { targetBodyW.toPx() }
        val bodyPxH = with(density) { targetBodyH.toPx() }
        if (expanded || midActive) {
            // 展开面板 / 导航速览中间态的代理区域贴合实际面板大小，中间态也支持面板内按钮与正文点击
            val left = ((screenW - bodyPxW) / 2f).coerceAtLeast(0f).roundToInt()
            val right = ((screenW + bodyPxW) / 2f).coerceAtMost(screenW).roundToInt()
            val bottom = bodyPxH.coerceAtMost(screenH).roundToInt()
            onCollapsedRect(left, 0, right, bottom)
        } else if (mode == IslandMode.EDGE) {
            // 极细边只让细条自身及左右少量热区接收触摸；气泡可见时把代理区域向下扩展到气泡包围盒
            val edgePillPx = with(density) { 128.dp.toPx() }
            val padPx = with(density) { 16.dp.toPx() }
            var left = ((screenW - edgePillPx) / 2f - padPx).coerceAtLeast(0f).roundToInt()
            var right = ((screenW + edgePillPx) / 2f + padPx).coerceAtMost(screenW).roundToInt()
            var stripH = with(density) { 30.dp.toPx() }.coerceAtMost(screenH).roundToInt()
            val bb = bubbleRect
            if (bubbleVisible && bb != null) {
                val extra = padPx.toInt()
                left = minOf(left, bb.left.roundToInt() - extra).coerceAtLeast(0)
                right = maxOf(right, bb.right.roundToInt() + extra).coerceAtMost(screenW.toInt())
                stripH = maxOf(stripH, bb.bottom.roundToInt() + extra).coerceAtMost(screenH.roundToInt())
            }
            onCollapsedRect(left, 0, right, stripH)
        } else {
            val filletPx = with(density) { FILLET_DP.dp.toPx() }
            val padPx = with(density) { 6.dp.toPx() }
            var left = ((screenW - bodyPxW) / 2f - filletPx - padPx).coerceAtLeast(0f).roundToInt()
            var right = ((screenW + bodyPxW) / 2f + filletPx + padPx).coerceAtMost(screenW).roundToInt()
            var bottom = (bodyPxH + with(density) { 12.dp.toPx() }).coerceAtMost(screenH).roundToInt()
            // 气泡展示时把代理区域向下扩展到气泡包围盒，关闭按钮才能接住触摸
            val bb = bubbleRect
            if (bubbleVisible && bb != null) {
                val extra = padPx.toInt()
                left = minOf(left, bb.left.roundToInt() - extra).coerceAtLeast(0)
                right = maxOf(right, bb.right.roundToInt() + extra).coerceAtMost(screenW.toInt())
                bottom = maxOf(bottom, bb.bottom.roundToInt() + extra).coerceAtMost(screenH.roundToInt())
            }
            onCollapsedRect(left, 0, right, bottom)
        }
    }

    // 展开时带一点回弹；收起统一用平滑缓动，避免缩回胶囊/极细边时来回弹动
    val shapeSpring = remember { spring<Dp>(dampingRatio = 0.74f, stiffness = 360f) }
    val collapseTween = remember { tween<Dp>(durationMillis = 260, easing = FastOutSlowInEasing) }
    val shapeSpec = if (expanded || midActive) shapeSpring else collapseTween
    val wAnim by animateDpAsState(targetBodyW, shapeSpec, label = "islandBodyW")
    val hAnim by animateDpAsState(targetBodyH, shapeSpec, label = "islandBodyH")
    val cornerAnim by animateDpAsState(
        when {
            expanded -> 30.dp
            midActive -> 26.dp
            else -> 18.dp
        },
        shapeSpec,
        label = "islandCorner"
    )
    // 半透明玻璃挡位：展开时随面板放大渐入一层深色垫底，收起时同步淡出，
    // 避免大面板像透明蒙版一样把桌面的大时钟和壁纸亮部直接透出来。
    val glassBackingAnim by animateFloatAsState(
        targetValue = if (expanded || midActive) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "islandGlassBacking"
    )
    // 极细边单独淡入淡出，让常规胶囊缩成细线时是连续形变而不是瞬间切换
    val edgeAnim by animateFloatAsState(
        targetValue = if (!expanded && !midActive && mode == IslandMode.EDGE) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "islandEdge"
    )

    // 防烧屏微位移：收起态每 3 分钟沿 1px 小方框缓慢错位一次，展开时归位；触摸代理窗口保持不动
    var burnStep by remember { mutableIntStateOf(0) }
    LaunchedEffect(screenOn, burnInOn) {
        if (!screenOn || !burnInOn) {
            burnStep = 0
            return@LaunchedEffect
        }
        while (isActive) {
            delay(IslandGeometry.BURN_IN_PERIOD_MS)
            burnStep = (burnStep + 1) % 4
        }
    }
    val burnTarget = if (screenOn && burnInOn && !expanded && !midActive) {
        IslandGeometry.burnInOffsetDp(burnStep)
    } else {
        0f to 0f
    }
    val burnDx by animateDpAsState(burnTarget.first.dp, tween(1800, easing = FastOutSlowInEasing), label = "burnDx")
    val burnDy by animateDpAsState(burnTarget.second.dp, tween(1800, easing = FastOutSlowInEasing), label = "burnDy")

    // 按压挤压回弹（PC 端按压时形状变扁、松开弹回）：展开态用 Compose 命中，收起态
    // 触摸由透明代理窗口接住，通过 proxyPressed 把按下状态同步进来。
    val pressSource = remember { MutableInteractionSource() }
    val pressed by pressSource.collectIsPressedAsState()
    val proxyDown by proxyPressed
    val springPress = remember { spring<Float>(dampingRatio = 0.52f, stiffness = 420f) }
    val pressScaleX by animateFloatAsState(if ((pressed || proxyDown) && !expanded && !midActive) 1.025f else 1f, springPress, label = "pressX")
    val pressScaleY by animateFloatAsState(if ((pressed || proxyDown) && !expanded && !midActive) 0.88f else 1f, springPress, label = "pressY")

    // 环境动画时钟（秒）：播放音乐/展开/极细边流光时驱动液态呼吸、底部水波、游走高光与律动条
    val phase = remember { mutableFloatStateOf(0f) }
    // 行驶态收敛：收起态停掉流光与媒体呼吸动画；展开态仅在语音聆听/处理时保留律动
    val edgeFlowOn = edgeFlow != Prefs.EDGE_FLOW_OFF && !powerSave && !driving
    val ambientOn = screenOn && (
        (expanded && (!driving || voice.phase == "waking" || voice.phase == "listening" || voice.phase == "processing" || voice.phase == "preparing" || voice.phase == "speaking")) ||
            (!expanded && !midActive && !driving && ((mode == IslandMode.MEDIA && media.isPlaying) ||
                (mode == IslandMode.EDGE && edgeFlowOn)))
        )
    val ambientDelay = when {
        powerSave -> 80L
        // 静止展开页 15Hz，播放/语音/跟手拖动时升到 60Hz，收起媒体 30Hz，极细边按档位 25/12.5Hz
        // 展开页：语音聆听/处理与媒体页播放律动用 30-60Hz；其余页面即使后台在放歌也只保持 15Hz 液态呼吸，
        // 避免非媒体页每帧重画玻璃表面拖慢展开/切页动画
        expanded -> when {
            driving && VoicePriority.busy(voice.phase) -> 50L
            voice.phase == "waking" || voice.phase == "listening" || voice.phase == "processing" || voice.phase == "preparing" || voice.phase == "speaking" -> 16L
            driving -> 100L
            tab == IslandTab.MEDIA && shownMedia.isPlaying -> 33L
            else -> 66L
        }
        !expanded && !midActive && mode == IslandMode.MEDIA && shownMedia.isPlaying -> 50L
        !expanded && !midActive && mode == IslandMode.EDGE && edgeFlow == Prefs.EDGE_FLOW_POWER -> 80L
        !expanded && !midActive && mode == IslandMode.EDGE -> 40L
        else -> 66L
    }
    LaunchedEffect(ambientOn, ambientDelay) {
        if (!ambientOn) return@LaunchedEffect
        var lastNs = System.nanoTime()
        while (isActive) {
            delay(ambientDelay)
            val nowNs = System.nanoTime()
            val dt = ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0f, 0.25f)
            lastNs = nowNs
            // 用真实帧间隔推进相位（1 单位/秒），降频或掉帧时流光/呼吸速度保持一致
            phase.floatValue = (phase.floatValue + dt) % 1000f
        }
    }

    // 小野状态：语音/活动/导航/媒体统一驱动，收起态徽标与展开态大头像共用同一表情
    val petMood = if (voice.phase == "done") voiceMoodForReply(voice) else XiaoYe.voiceMood(voice.phase) ?: when {
        act != null -> XiaoYe.LISTENING
        mode == IslandMode.NAV && navActiveNow -> XiaoYe.IDLE
        mediaActive && shownMedia.isPlaying -> XiaoYe.MUSIC
        else -> XiaoYe.IDLE
    }
    // 在 graphicsLayer/draw 阶段再读取 phase，避免 30Hz 动画触发整棵胶囊内容重组
    val petPulse: () -> Float = {
        when {
            // 小野与语音闭环：聆听时随真实收音电平呼吸，处理时轻幅律动，完成时开心弹一下
            voice.phase == "listening" && !voice.micReady -> 0f
            voice.phase == "listening" -> 0.012f + voice.level.coerceIn(0f, 1f) * 0.055f + sin(phase.value * 5.4f) * 0.008f
            voice.phase == "processing" || voice.phase == "preparing" -> 0.018f + sin(phase.value * 6.2f) * 0.016f
            voice.phase == "waking" -> 0.016f + sin(phase.value * 5.4f) * 0.012f
            voice.phase == "speaking" -> 0.020f + abs(sin(phase.value * 5.2f)) * 0.022f
            voice.phase == "done" -> 0.018f + abs(sin(phase.value * 7.8f)) * 0.028f
            petMood == XiaoYe.MUSIC && shownMedia.isPlaying -> sin(phase.value * 3.4f) * 0.025f
            else -> 0f
        }
    }

    val bumpTouch: () -> Unit = { touchSeq++ }
    val selectTab: (IslandTab) -> Unit = { t ->
        tab = t
        Prefs.setLastTabKey(ctx, t.key)
        touchSeq++
    }
    val expand: () -> Unit = {
        // 记住上次停留的标签页；首次仍是概览
        edgeActive = false
        expanded = true
        touchSeq++
    }
    val onActivityClick: (IslandActivity) -> Unit = { a ->
        touchSeq++
        if (a.key == "nav") {
            HostBridge.cmd(ctx, HostBridge.CMD_OPEN_NAV)
        } else if (a.cardKey != null) {
            HostBridge.cmd(ctx, HostBridge.CMD_PLUGIN_CLICK, a.cardKey)
        } else {
            edgeActive = false
            expanded = true
        }
    }
    val openSettings: () -> Unit = {
        edgeActive = false
        expanded = false
        voiceShown = false
        weatherOpen = false
        touchSeq++
        runCatching {
            ctx.startActivity(
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
    // 收起动作：语音正在听/处理/播报时一并取消会话；小面板恢复胶囊并交还触摸
    val closePanel: (Boolean) -> Unit = { cancelVoice ->
        val voiceRunning = voice.phase == "waking" || voice.phase == "listening" ||
            voice.phase == "processing" || voice.phase == "preparing" || voice.phase == "speaking"
        val resumeDraft = voiceShown && editingApps
        if (voiceShown) {
            voiceShown = false
            voiceAutoExpanded = false
            if (cancelVoice && voiceRunning) HostBridge.cmdVoiceCancel(ctx)
        }
        weatherOpen = false
        historyOpen = false
        edgeActive = false
        expanded = resumeDraft
        touchSeq++
        guardTouch(220L)
    }
    val collapseIsland: () -> Unit = { closePanel(true) }
    // 从导航速览中间态收起：直接回胶囊，收起态停留几秒后由延迟计时自动再进入中间态；
    // 展开或离开后台导航（高德回前台/导航结束全屏门控生效）会取消计时。
    val collapseMid: () -> Unit = {
        if (cruisePanel) cruiseHidden = true
        midDismissed = true
        edgeActive = false
        touchSeq++
        guardTouch(220L)
    }
    // 面板外点击由桌面悬浮窗的透明代理触发；开启保持展开时不收起
    LaunchedEffect(collapseSignal.value) {
        val event = collapseSignal.value
        if (event.seq > 0) {
            // 无论当前逻辑状态如何都强制重绘一帧：宿主认为已收起但旧面板残留在窗口上时，
            // 一次外点就能把错误画面刷回正常胶囊；逻辑仍展开时则照常收起。
            redrawTick++
            if (expanded) closePanel(!event.fromVoice) else if (midActiveNow) collapseMid()
        }
    }

    // 保持展开时点岛外不收：只在未开启“保持展开”时收起
    val pinnedNow by rememberUpdatedState(pinned)
    Box(
        Modifier
            .drawWithContent {
                // 读一次 redrawTick，让宿主强制重绘信号真正触发绘制阶段失效
                if (redrawTick == Int.MIN_VALUE) return@drawWithContent
                drawContent()
            }
            .fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        // 空白/岛外点击层必须放在内容下方：避免根部手势抢走面板内按钮的点击。
        if (expanded) {
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(pinned, expanded) {
                        detectTapGestures(
                            onTap = {
                                if (pinnedNow) touchSeq++ else collapseIsland()
                            },
                            onLongPress = { collapseIsland() }
                        )
                    }
            )
        }
        // 把缩放/按压/防烧屏位移限制在胶囊包围盒大小的图层内，避免整屏 1280×720
        // 半透明图层随 20Hz 动画反复重组；观感、位移与触摸代理区域保持不变。
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .width(wAnim + 56.dp)
                .height(hAnim + 34.dp)
                .graphicsLayer {
                    scaleX = pressScaleX
                    scaleY = pressScaleY
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    translationX = burnDx.toPx()
                    translationY = burnDy.toPx()
                }
        ) {
            LiquidSurface(
                modifier = Modifier.fillMaxSize(),
                bodyW = wAnim,
                bodyH = hAnim,
                cornerR = cornerAnim,
                expanded = expanded || midActive,
                edgeAmount = edgeAnim,
                edgeHeight = edgeHeightDp.dp,
                playing = !expanded && !midActive && mode == IslandMode.MEDIA && media.isPlaying,
                skin = skin,
                phase = phase,
                powerSave = powerSave,
                edgeFlow = edgeFlow,
                backdrop = if (glassMode == Prefs.GLASS_FROST) backdrop else null,
                mediaTint = if (mediaActive) media.coverColor?.let { Color(it.toInt()) } else null,
                glassBacking = if (glassMode == Prefs.GLASS_GLASS) glassBackingAnim else 0f,
                expandedBgOpacity = expandedBgOpacity,
                expandMix = glassBackingAnim
            )
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .width(wAnim)
                    .height(hAnim)
                    .pointerInput(expanded) {
                        if (!expanded) return@pointerInput
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val down = ev.changes.any { it.pressed }
                                val hadDown = ev.changes.any { it.previousPressed }
                                if (down || hadDown) {
                                    lastActionAt.set(SystemClock.uptimeMillis())
                                }
                                panelPointerDown.set(down)
                            }
                        }
                    }
                    .clip(
                        RoundedCornerShape(
                            topStart = 0.dp,
                            topEnd = 0.dp,
                            bottomStart = cornerAnim,
                            bottomEnd = cornerAnim
                        )
                    )
            ) {
                if (expanded) {
                    Box(
                        Modifier.matchParentSize().clickNoRipple(pressSource) { touchSeq++ }
                    )
                }
                AnimatedVisibility(
                    visible = !expanded && !midActive,
                    modifier = Modifier.fillMaxSize(),
                    // 与面板形变同步淡入，尽早出现胶囊内容，避免形变中途出现空白面板帧
                    enter = fadeIn(tween(150, delayMillis = 30, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(70, easing = FastOutSlowInEasing))
                ) {
                    if (shortVoice.isNotBlank()) {
                    PetCompact(label = shortVoice, skin = skin, petMood = petMood, petPulse = petPulse,
                        pressSource = pressSource, onExpand = expand)
                } else AnimatedContent(
                        targetState = mode,
                        transitionSpec = {
                            val fromEdge = initialState == IslandMode.EDGE
                            val inDelay = if (fromEdge) 60 else 0
                            (fadeIn(tween(170, delayMillis = inDelay, easing = FastOutSlowInEasing)) +
                                scaleIn(
                                    initialScale = 0.94f,
                                    animationSpec = tween(180, delayMillis = inDelay, easing = FastOutSlowInEasing)
                                )) togetherWith
                                (fadeOut(tween(100, easing = FastOutSlowInEasing)) +
                                    scaleOut(targetScale = 0.96f, animationSpec = tween(110, easing = FastOutSlowInEasing)))
                        },
                        modifier = Modifier.fillMaxSize(),
                        label = "islandMode"
                    ) { m ->
                        when (m) {
                            IslandMode.IDLE -> IdleCompact(
                                skin = skin,
                                clock = clock,
                                dateText = dateText,
                                weather = weather,
                                pinned = pinnedSlot,
                                onOpenPinned = openPinned,
                                petMood = petMood,
                                petPulse = petPulse,
                                petRight = petSide == Prefs.PET_RIGHT,
                                pressSource = pressSource,
                                onExpand = { if (!sidePick) expand() }
                            )
                            IslandMode.MEDIA -> MediaCompact(
                                ctx = ctx,
                                skin = skin,
                                media = shownMedia,
                                lyricsOn = lyricsOn,
                                phase = phase,
                                petMood = petMood,
                                petPulse = petPulse,
                                petRight = petSide == Prefs.PET_RIGHT,
                                pinned = pinnedSlot,
                                pinnedSlotW = if (pinnedReserveActive) pinnedChipW else Dp.Unspecified,
                                onOpenPinned = openPinned,
                                pressSource = pressSource,
                                onExpand = expand,
                                onTouch = bumpTouch,
                                driving = driving
                            )
                            IslandMode.ACTIVITY -> ActivityCompact(
                                skin = skin,
                                act = act,
                                longText = actLong,
                                petMood = petMood,
                                petPulse = petPulse,
                                petRight = petSide == Prefs.PET_RIGHT,
                                pressSource = pressSource,
                                onExpand = onActivityClick,
                                onTouch = bumpTouch
                            )
                            IslandMode.NAV -> NavCompact(
                                skin = skin,
                                nav = nav,
                                trafficNowMs = trafficNow,
                                miniMedia = if (miniMediaVisible) shownMedia else null,
                                petMood = petMood,
                                petPulse = petPulse,
                                petRight = petSide == Prefs.PET_RIGHT,
                                pressSource = pressSource,
                                onClick = {
                                    bumpTouch()
                                    HostBridge.cmd(ctx, HostBridge.CMD_OPEN_NAV)
                                },
                                onMiniMediaClick = {
                                    bumpTouch()
                                    edgeActive = false
                                    expanded = true
                                    tab = IslandTab.MEDIA
                                    Prefs.setLastTabKey(ctx, IslandTab.MEDIA.key)
                                },
                                onMiniPlay = {
                                    bumpTouch()
                                    HostBridge.cmd(ctx, HostBridge.CMD_TOGGLE)
                                }
                            )
                            IslandMode.PET -> PetCompact(
                                label = if (sidePick) navPick?.keyword.orEmpty() else "小野",
                                skin = skin,
                                petMood = petMood,
                                petPulse = petPulse,
                                petRight = petSide == Prefs.PET_RIGHT,
                                pressSource = pressSource,
                                onExpand = { if (!sidePick) expand() }
                            )
                            IslandMode.EDGE -> Box(Modifier.fillMaxSize())
                        }
                    }
                }
                AnimatedVisibility(
                    visible = midActive && !expanded,
                    modifier = Modifier.fillMaxSize(),
                    enter = fadeIn(tween(180, delayMillis = 40, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(80, easing = FastOutSlowInEasing))
                ) {
                    NavMidPanel(
                        skin = skin,
                        nav = nav,
                        trafficNowMs = trafficNow,
                        petMood = petMood,
                        petPulse = petPulse,
                        petRight = petSide == Prefs.PET_RIGHT,
                        onExpand = expand,
                        onCollapse = collapseMid,
                        onTouch = bumpTouch,
                        modifier = Modifier.fillMaxSize(),
                        carSpeedKph = liveCarSpeed,
                        voiceLine = if (nav.active && !sidePick) VoicePriority.line(voice) else "",
                        listening = voice.phase == "listening" && voice.micReady,
                        level = voice.level,
                        cruiseMedia = shownMedia.takeIf { cruisePanel && mediaActive },
                        cruiseLyrics = lyricsOn,
                        detailed = navDetail == Prefs.NAV_DETAIL_FULL
                    )
                }
                // 展开页尺寸跟随自适应面板（导航候选多时自动增高，普通页保持 640×304 观感）。
                // 挂载由 panelMounted 兜底强制卸载，不再依赖退出动画自行收尾，避免动画帧异常时旧面板卡在最上层。
                if (expanded || panelMounted) {
                    val panelAlpha by animateFloatAsState(
                        targetValue = if (expanded) 1f else 0f,
                        animationSpec = tween(if (expanded) 160 else 90, easing = FastOutSlowInEasing),
                        label = "islandPanelAlpha"
                    )
                    Box(
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxSize()
                            .graphicsLayer { alpha = panelAlpha }
                    ) {
                        if (voiceShown && voice.phase != "idle" && navPick == null) {
                            VoicePanel(
                                skin = skin,
                                voice = voice,
                                phase = phase,
                                onCancel = collapseIsland,
                                onTouch = bumpTouch
                            )
                        } else if (editingApps && navPick == null) {
                            OverviewAppsPanel(
                                ctx = ctx,
                                skin = skin,
                                selected = customApps,
                                draft = appsDraft,
                                onDraft = { appsDraft = it },
                                onCancel = { editingApps = false; touchSeq++ },
                                onSave = { apps ->
                                    Prefs.setCustomQuickApps(ctx, apps)
                                    customApps = apps
                                    editingApps = false
                                    touchSeq++
                                }
                            )
                        } else if (weatherOpen) {
                            WeatherPanel(
                                skin = skin,
                                weather = weather,
                                onClose = { weatherOpen = false; touchSeq++ },
                                onTouch = bumpTouch
                            )
                        } else if (historyOpen) {
                            ActivityHistoryPanel(
                                skin = skin,
                                items = recentActivities,
                                onClose = { historyOpen = false; touchSeq++ },
                                onTouch = bumpTouch
                            )
                        } else {
                            ExpandedIsland(
                                vehicleReadings = vehicleReadings,
                                ctx = ctx,
                                skin = skin,
                                media = shownMedia,
                                mediaActive = mediaActive,
                                weather = weather,
                                nav = nav,
                                plugins = plugins,
                                perf = if (showPerformance) state.perf else IslandPerf(),
                                system = system,
                                clock = clock,
                                dateText = dateText,
                                lyricsOn = lyricsOn,
                                lyricsTranslation = lyricsTransOn,
                                pinned = pinned,
                                pluginEventsOn = pluginEventsOn,
                                onEditApps = { editingApps = true; touchSeq++ },
                                customApps = customApps,
                                mutedPlugins = mutedPlugins,
                                tabs = tabs,
                                navPick = navPick,
                                recentActivities = recentActivities,
                                petMood = petMood,
                                petPulse = petPulse,
                                phase = phase,
                                surpriseSignal = maxOf(act?.createdAt ?: 0L, if (voice.phase == "waking" || voice.phase == "listening") voice.seq else 0L),
                                onOpenWeather = { weatherOpen = true; historyOpen = false; touchSeq++ },
                                onOpenHistory = { historyOpen = true; weatherOpen = false; touchSeq++ },
                                onOpenNav = {
                                    touchSeq++
                                    HostBridge.cmd(ctx, HostBridge.CMD_OPEN_NAV)
                                },
                                onTogglePinned = {
                                    val v = !pinned
                                    pinned = v
                                    Prefs.setPinned(ctx, v)
                                    touchSeq++
                                },
                                expandLocked = expandLocked,
                                onToggleExpandLock = {
                                    expandLocked = !expandLocked
                                    touchSeq++
                                },
                                onToggleLyrics = {
                                    val v = !lyricsOn
                                    lyricsPref = v
                                    Prefs.setLyrics(ctx, v)
                                    touchSeq++
                                },
                                onTogglePluginEvents = {
                                    val v = !pluginEventsOn
                                    pluginEventsOn = v
                                    Prefs.setPluginEvents(ctx, v)
                                    touchSeq++
                                },
                                onTogglePluginMute = { pkg ->
                                    val next = if (pkg in mutedPlugins) mutedPlugins - pkg else mutedPlugins + pkg
                                    mutedPlugins = next
                                    Prefs.setMutedPlugins(ctx, next)
                                    touchSeq++
                                },
                                onOpenSettings = openSettings,
                                tab = tab,
                                onTab = selectTab,
                                onCollapse = collapseIsland,
                                onNavPickDismiss = onNavPickDismiss,
                                onTouch = bumpTouch
                            )
                        }
                    }
                }
            }
        }
        val displayedBubble = bubbleDisplay
        // 气泡与胶囊/极细边保持距离，尤其极细边高度很小，仍把气泡固定在顶栏下方的悬浮位置
        val bubbleTopOffset = if (!expanded && mode == IslandMode.EDGE) 40.dp else hAnim + 10.dp
        AnimatedVisibility(
            visible = bubbleVisible && displayedBubble != null,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = bubbleTopOffset),
            enter = fadeIn(tween(if (driving) 80 else 140, easing = FastOutSlowInEasing)) +
                scaleIn(
                    initialScale = if (driving) 0.98f else 0.86f,
                    transformOrigin = TransformOrigin(0.5f, 0f),
                    animationSpec = tween(if (driving) 90 else 180, easing = FastOutSlowInEasing)
                ) +
                slideInVertically(tween(if (driving) 90 else 180, easing = FastOutSlowInEasing)) { -it / 4 },
            exit = fadeOut(tween(if (driving) 70 else 110, easing = FastOutSlowInEasing)) +
                scaleOut(
                    targetScale = 0.94f,
                    transformOrigin = TransformOrigin(0.5f, 0f),
                    animationSpec = tween(if (driving) 70 else 120, easing = FastOutSlowInEasing)
                )
        ) {
            if (displayedBubble != null) {
                IslandBubbleView(
                    skin = skin,
                    bubble = displayedBubble,
                    waiting = bubbleWaiting,
                    onDismiss = { dismissCurrentBubble() },
                    modifier = Modifier.onGloballyPositioned { coords ->
                        bubbleBounds = coords.boundsInRoot()
                    }
                )
            }
        }
    }
}

