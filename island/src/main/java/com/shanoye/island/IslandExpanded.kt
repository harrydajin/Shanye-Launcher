package com.shanoye.island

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

// ======================================================================== 展开态

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ExpandedIsland(
    vehicleReadings: List<VehicleReading>,
    ctx: Context,
    skin: IslandPalette,
    media: IslandMedia,
    mediaActive: Boolean,
    weather: IslandWeather,
    nav: IslandNav,
    plugins: List<IslandPluginPack>,
    perf: IslandPerf,
    system: IslandSystem,
    clock: String,
    dateText: String,
    lyricsOn: Boolean,
    lyricsTranslation: Boolean,
    pinned: Boolean,
    expandLocked: Boolean = false,
    onToggleExpandLock: () -> Unit = {},
    pluginEventsOn: Boolean,
    onEditApps: () -> Unit,
    customApps: List<String>,
    mutedPlugins: Set<String>,
    tabs: List<IslandTab>,
    navPick: IslandNavPick? = null,
    recentActivities: List<IslandActivity>,
    petMood: Int = 0,
    petPulse: () -> Float = { 0f },
    phase: State<Float>,
    surpriseSignal: Long,
    onOpenWeather: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenNav: () -> Unit,
    onTogglePinned: () -> Unit,
    onToggleLyrics: () -> Unit,
    onTogglePluginEvents: () -> Unit,
    onTogglePluginMute: (String) -> Unit,
    onOpenSettings: () -> Unit,
    tab: IslandTab,
    onTab: (IslandTab) -> Unit,
    onCollapse: () -> Unit,
    onNavPickDismiss: () -> Unit = {},
    onTouch: () -> Unit
) {
    val blankPress = remember { MutableInteractionSource() }
    var childDragging by remember { mutableStateOf(false) }
    val swipeOffset = remember { Animatable(0f) }
    val dragScope = rememberCoroutineScope()
    val settleSpec = remember { spring<Float>(dampingRatio = 0.74f, stiffness = 520f) }
    Column(
        Modifier.fillMaxSize()
            .graphicsLayer {
                translationX = swipeOffset.value
                alpha = 1f - (abs(swipeOffset.value) / 260f).coerceIn(0f, 0.22f)
            }
            .pointerInput(tab, childDragging) {
                // 子控件（进度条/音量亮度滑轨）拖动时父级不抢手势，避免拖到一半切页或收起
                if (childDragging) return@pointerInput
                val threshold = 52.dp.toPx()
                val maxOffset = 46.dp.toPx()
                var dx = 0f
                var dy = 0f
                detectDragGestures(
                    onDragStart = {
                        dx = 0f; dy = 0f
                        dragScope.launch { swipeOffset.stop() }
                    },
                    onDrag = { change, drag ->
                        change.consume()
                        dx += drag.x
                        dy += drag.y
                        if (abs(dx) > abs(dy) && abs(dx) > 6.dp.toPx()) {
                            dragScope.launch {
                                swipeOffset.snapTo((dx * 0.28f).coerceIn(-maxOffset, maxOffset))
                            }
                        }
                    },
                    onDragEnd = {
                        dragScope.launch { swipeOffset.animateTo(0f, settleSpec) }
                        if (abs(dy) > abs(dx) && dy < -threshold) {
                            onCollapse()
                        } else if (abs(dx) > abs(dy) && abs(dx) > threshold) {
                            val idx = tabs.indexOf(tab).coerceAtLeast(0)
                            val next = (idx + if (dx < 0f) 1 else -1)
                                .coerceIn(0, tabs.size - 1)
                            if (next != idx) onTab(tabs[next])
                        }
                    },
                    onDragCancel = {
                        dragScope.launch { swipeOffset.animateTo(0f, settleSpec) }
                    }
                )
            }
            .combinedClickable(
                interactionSource = blankPress,
                indication = null,
                onClick = { onTouch() },
                onDoubleClick = { onTogglePinned() },
                onLongClick = { onCollapse() }
            )
    ) {
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(44.dp)) {
            val expandedTrafficNow = System.currentTimeMillis()
            val expandedTraffic = TrafficUiLogic.primaryText(nav, expandedTrafficNow)
            val hasTraffic = TrafficUiLogic.isActive(nav, expandedTrafficNow)
            if ((nav.active && (nav.turnRoad.isNotBlank() || nav.road.isNotBlank() || nav.remaining.isNotBlank())) ||
                (!nav.active && (hasTraffic || CruisePolicy.summary(nav, expandedTrafficNow).isNotBlank()))
            ) {
                val navLabel = when {
                    nav.turnRoad.isNotBlank() -> NavMidLogic.navTurnText(nav)
                    nav.active && nav.road.isNotBlank() -> "沿 ${nav.road}"
                    nav.active -> "导航中"
                    nav.cruising -> CruisePolicy.summary(nav, expandedTrafficNow)
                    else -> expandedTraffic
                }
                val navIconDesc = if (nav.active) turnActionLabel(nav.turnIcon).ifBlank { "打开导航" } else "打开导航"
                Row(
                    Modifier.align(Alignment.CenterStart).padding(start = 14.dp)
                        .clip(RoundedCornerShape(50)).background(skin.card)
                        .clickNoRipple { onTouch(); onOpenNav() }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                        .width(156.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (nav.active) {
                        TurnArrowGlyph(
                            code = nav.turnIcon,
                            tint = skin.readableAccent,
                            modifier = Modifier.size(15.dp)
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Navigation, navIconDesc,
                            tint = skin.readableAccent, modifier = Modifier.size(14.dp)
                        )
                    }
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = navLabel,
                        color = skin.text,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                WisNavBar(skin = skin, tab = tab, tabs = tabs, onTab = onTab)
            }
            if (recentActivities.isNotEmpty()) {
                Box(
                    Modifier.align(Alignment.CenterEnd).padding(end = 100.dp).height(40.dp)
                        .clip(RoundedCornerShape(50)).background(skin.card)
                        .clickNoRipple { onTouch(); onOpenHistory() }
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Notifications, "最近动态",
                            tint = skin.text2, modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = recentActivities.size.coerceAtMost(99).toString(),
                            color = skin.text2,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            // 临时锁定：只影响本次展开，收起或重新展开自动解除；与设置里的全局“保持展开”互不影响
            Box(
                Modifier.align(Alignment.CenterEnd).padding(end = 52.dp).size(44.dp)
                    .clip(CircleShape)
                    .background(if (expandLocked) skin.accent.copy(alpha = 0.22f) else Color.Transparent)
                    .clickNoRipple { onTouch(); onToggleExpandLock() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (expandLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                    contentDescription = if (expandLocked) "取消临时锁定" else "本次不自动收起",
                    tint = if (expandLocked) skin.readableAccent else skin.text2,
                    modifier = Modifier.size(18.dp)
                )
            }
            Box(
                Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(44.dp)
                    .clip(CircleShape).clickNoRipple { onTouch(); onCollapse() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "收起",
                    tint = skin.text2,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        // 正文高度用 weight 吃掉面板剩余空间：导航候选增多时面板先增高，
        // 达到屏幕可用高度后列表内部滚动，字号保持 14sp 不缩放
        Box(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 20.dp)
        ) {
            if (navPick != null) {
                NavPickPanel(
                    ctx = ctx,
                    skin = skin,
                    pick = navPick,
                    onCancel = onNavPickDismiss,
                    onTouch = onTouch
                )
            } else AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    // 淡出-淡入串联：旧页 80ms 内退净，新页延迟 50ms 轻量淡入并带极小平移，避免叠影和重离屏层
                    val forward = tabs.indexOf(targetState) >= tabs.indexOf(initialState)
                    val dir = if (forward) 1 else -1
                    (fadeIn(tween(160, delayMillis = 50, easing = FastOutSlowInEasing)) +
                        slideInHorizontally(tween(180, delayMillis = 50, easing = FastOutSlowInEasing)) { it / 40 * dir }) togetherWith
                        fadeOut(tween(80, easing = FastOutSlowInEasing))
                },
                modifier = Modifier.fillMaxSize(),
                label = "islandTab"
            ) { t ->
                when (t) {
                    IslandTab.OVERVIEW -> OverviewPage(
                        vehicleReadings = vehicleReadings,
                        onOpenVehicle = {
                            onTouch()
                            onCollapse()
                            HostBridge.openApp(ctx, "com.shanoye.obdbridge")
                        },
                        ctx = ctx,
                        skin = skin,
                        media = media,
                        mediaActive = mediaActive,
                        weather = weather,
                        clock = clock,
                        dateText = dateText,
                        pinned = pinned,
                        lyricsOn = lyricsOn,
                        pluginEventsOn = pluginEventsOn,
                        onEditApps = onEditApps,
                        customApps = customApps,
                        perf = perf,
                        petMood = petMood,
                        petPulse = petPulse,
                        surpriseSignal = surpriseSignal,
                        onOpenWeather = onOpenWeather,
                        onTogglePinned = onTogglePinned,
                        onToggleLyrics = onToggleLyrics,
                        onTogglePluginEvents = onTogglePluginEvents,
                        onOpenSettings = onOpenSettings,
                        onDragState = { childDragging = it },
                        onTouch = onTouch
                    )
                    IslandTab.MEDIA -> MediaPage(
                        ctx = ctx,
                        skin = skin,
                        media = media,
                        mediaActive = mediaActive,
                        lyricsOn = lyricsOn,
                        lyricsTranslation = lyricsTranslation,
                        phase = phase,
                        onDragState = { childDragging = it },
                        onTouch = onTouch
                    )
                    IslandTab.PLUGINS -> PluginsPage(
                        ctx = ctx,
                        skin = skin,
                        plugins = plugins,
                        mutedPlugins = mutedPlugins,
                        onToggleMute = onTogglePluginMute,
                        onTouch = onTouch
                    )
                    IslandTab.CONTROL -> ControlPage(
                        ctx = ctx,
                        skin = skin,
                        system = system,
                        onDragState = { childDragging = it },
                        onTouch = onTouch
                    )
                }
            }
        }
    }
}
