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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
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
import androidx.compose.runtime.produceState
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
internal fun WisNavBar(
    skin: IslandPalette,
    tab: IslandTab,
    tabs: List<IslandTab>,
    onTab: (IslandTab) -> Unit
) {
    val navSpring = remember { spring<Dp>(dampingRatio = 0.66f, stiffness = 380f) }
    Row(
        Modifier.height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        tabs.forEachIndexed { i, t ->
            if (i > 0) Spacer(Modifier.width(8.dp))
            val active = t == tab
            val itemW by animateDpAsState(if (active) 96.dp else 44.dp, navSpring, label = "navItemW")
            Row(
                Modifier.height(40.dp).width(itemW).clip(RoundedCornerShape(50))
                    .background(if (active) skin.pill else Color.Transparent)
                    .clickNoRipple { onTab(t) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = tabIcon(t),
                    contentDescription = t.label,
                    tint = if (active) skin.pillFg else skin.text.copy(alpha = 0.55f),
                    modifier = Modifier.size(18.dp)
                )
                AnimatedVisibility(
                    visible = active,
                    enter = fadeIn(tween(140)) + expandHorizontally(tween(180)),
                    exit = fadeOut(tween(80)) + shrinkHorizontally(tween(110))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = t.label,
                            color = skin.pillFg,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

// ======================================================================== 概览页（对齐 PC HomePage 三列布局）

@Composable
internal fun OverviewPage(
    vehicleReadings: List<VehicleReading>,
    onOpenVehicle: () -> Unit,
    ctx: Context,
    skin: IslandPalette,
    media: IslandMedia,
    mediaActive: Boolean,
    weather: IslandWeather,
    clock: String,
    dateText: String,
    pinned: Boolean,
    lyricsOn: Boolean,
    pluginEventsOn: Boolean,
    onEditApps: () -> Unit,
    customApps: List<String>,
    perf: IslandPerf,
    petMood: Int = 0,
    petPulse: () -> Float = { 0f },
    surpriseSignal: Long,
    onOpenWeather: () -> Unit,
    onTogglePinned: () -> Unit,
    onToggleLyrics: () -> Unit,
    onTogglePluginEvents: () -> Unit,
    onOpenSettings: () -> Unit,
    onDragState: (Boolean) -> Unit,
    onTouch: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // 左右使用等宽区域，避免小野随曲名长度或快捷按钮的开关偏向一侧。
            val wing = (maxWidth * .35f).coerceAtMost(210.dp)
            val compact = maxWidth < 480.dp || maxHeight < 112.dp
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                OverviewMediaCard(
                    ctx = ctx, skin = skin, media = media, mediaActive = mediaActive,
                    modifier = Modifier.width(wing).fillMaxHeight(),
                    onDragState = onDragState, onTouch = onTouch
                )
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    PetFace(skin = skin, stateMood = petMood, surpriseSignal = surpriseSignal,
                        pulse = petPulse, onTap = onTouch)
                }
                Box(Modifier.width(wing), contentAlignment = Alignment.Center) {
                    ActionGrid(
                        skin = skin, pinned = pinned, lyricsOn = lyricsOn, pluginEventsOn = pluginEventsOn,
                        onTogglePinned = onTogglePinned, onToggleLyrics = onToggleLyrics,
                        onTogglePluginEvents = onTogglePluginEvents, onOpenSettings = onOpenSettings,
                        compact = compact,
                        modifier = Modifier.widthIn(max = 164.dp)
                    )
                }
            }
        }
        if (vehicleReadings.isNotEmpty()) {
            VehicleStrip(skin, vehicleReadings, onOpenVehicle)
        }
        LaunchStrip(
            ctx = ctx, skin = skin, clock = clock, dateText = dateText, weather = weather,
            customApps = customApps, perf = perf, onEditApps = onEditApps, onWeather = onOpenWeather,
            onDragState = onDragState, onTouch = onTouch
        )
    }
}

@Composable
internal fun OverviewMediaCard(
    ctx: Context,
    skin: IslandPalette,
    media: IslandMedia,
    mediaActive: Boolean,
    modifier: Modifier = Modifier,
    onDragState: (Boolean) -> Unit,
    onTouch: () -> Unit
) {
    val title = if (mediaActive) media.title.ifBlank { "未在播放" } else "未在播放"
    val byline = if (mediaActive) media.artist.ifBlank { media.appName } else "打开音乐"
    BoxWithConstraints(modifier) {
        val narrow = maxWidth < 146.dp
        val short = maxHeight < 126.dp
        val keySize = ((maxWidth - 46.dp) / 2f).coerceIn(24.dp, 44.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Row(Modifier.fillMaxWidth().height(if (short) 44.dp else 58.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickNoRipple { onTouch(); HostBridge.cmd(ctx, HostBridge.CMD_OPEN_MUSIC) },
                verticalAlignment = Alignment.CenterVertically) {
                if (!narrow) {
                    val cover = if (short) 40.dp else 48.dp
                    Box(Modifier.size(cover)) {
                        Cover(media.art, cover, 12.dp, skin)
                        val source by produceState(media.appIcon, media.pkg, media.appIcon) {
                            value = media.appIcon ?: media.pkg.takeIf { it.isNotBlank() }?.let { pkg ->
                                withContext(Dispatchers.IO) { loadAppIconBitmap(ctx, pkg) }
                            }
                        }
                        source?.let {
                            SourceAppBadge(icon = it, size = 17.dp, corner = 6.dp,
                                modifier = Modifier.align(Alignment.BottomEnd))
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, color = skin.text, fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (byline.isNotBlank() && !short) {
                        Spacer(Modifier.height(2.dp))
                        Text(byline, color = skin.text2, fontSize = 11.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (!short && mediaActive && media.durationKnown) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (!narrow) Text(media.elapsedText(), color = skin.text2, fontSize = 10.sp, maxLines = 1)
                    SeekableProgress(ctx, media, skin, barHeight = 4.dp, onDragState = onDragState,
                        onTouch = onTouch, modifier = Modifier.weight(1f))
                    if (!narrow) Text(media.totalText(), color = skin.text2, fontSize = 10.sp, maxLines = 1)
                }
            } else if (!short) Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                CtrlButton(Icons.Rounded.SkipPrevious, "上一首", skin, keySize, filled = false) {
                    onTouch()
                    HostBridge.cmd(ctx, HostBridge.CMD_PREV)
                }
                Box(Modifier.size(46.dp).clip(CircleShape).background(skin.readableAccent)
                    .clickNoRipple { onTouch(); HostBridge.cmd(ctx, HostBridge.CMD_TOGGLE) },
                    contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (media.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (media.isPlaying) "暂停" else "播放",
                        tint = skin.controlInk, modifier = Modifier.size(22.dp)
                    )
                }
                CtrlButton(Icons.Rounded.SkipNext, "下一首", skin, keySize, filled = false) {
                    onTouch()
                    HostBridge.cmd(ctx, HostBridge.CMD_NEXT)
                }
            }
        }
    }
}

@Composable
internal fun SeekableProgress(
    ctx: Context,
    media: IslandMedia,
    skin: IslandPalette,
    barHeight: Dp,
    onDragState: (Boolean) -> Unit = {},
    onTouch: () -> Unit,
    modifier: Modifier = Modifier
) {
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    var pendingFrac by remember { mutableStateOf<Float?>(null) }
    val seekable = media.durationKnown
    LaunchedEffect(media.title) {
        pendingFrac = null
        dragFrac = null
    }
    // 拖动松手后保留目标位置最多 1.2 秒，等桌面回推新位置；期间本地时间线继续走过也不会被误清
    LaunchedEffect(pendingFrac) {
        val p = pendingFrac ?: return@LaunchedEffect
        delay(1200L)
        if (pendingFrac == p) pendingFrac = null
    }
    val shown = (dragFrac ?: pendingFrac ?: media.progress).coerceIn(0f, 1f)
    Box(
        modifier
            .height(24.dp)
            .pointerInput(seekable) {
                if (!seekable) return@pointerInput
                detectTapGestures { off ->
                    if (size.width > 0) {
                        val f = (off.x / size.width).coerceIn(0f, 1f)
                        pendingFrac = f
                        onTouch()
                        HostBridge.seek(ctx, f)
                    }
                }
            }
            .pointerInput(seekable) {
                if (!seekable) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { off ->
                        if (size.width > 0) dragFrac = (off.x / size.width).coerceIn(0f, 1f)
                        onDragState(true)
                        onTouch()
                    },
                    onHorizontalDrag = { change, _ ->
                        if (size.width > 0) {
                            dragFrac = (change.position.x / size.width).coerceIn(0f, 1f)
                        }
                        change.consume()
                    },
                    onDragEnd = {
                        dragFrac?.let {
                            pendingFrac = it
                            HostBridge.seek(ctx, it)
                        }
                        dragFrac = null
                        onDragState(false)
                    },
                    onDragCancel = {
                        dragFrac = null
                        onDragState(false)
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Canvas(Modifier.fillMaxWidth().height(24.dp)) {
            val cy = size.height / 2f
            val h = barHeight.toPx()
            val r = h / 2f
            drawRoundRect(
                color = skin.track,
                topLeft = Offset(0f, cy - r),
                size = Size(size.width, h),
                cornerRadius = CornerRadius(r, r)
            )
            val fw = size.width * shown
            if (fw > 0f) {
                drawRoundRect(
                    color = if (media.isPlaying || dragFrac != null) skin.readableAccent else skin.text.copy(alpha = 0.85f),
                    topLeft = Offset(0f, cy - r),
                    size = Size(fw.coerceAtLeast(h), h),
                    cornerRadius = CornerRadius(r, r)
                )
            }
            // 已知时长才显示可拖动圆钮；无时间线时进度只读、不伪造
            if (dragFrac != null && seekable) {
                drawCircle(
                    color = skin.text,
                    radius = 6.dp.toPx(),
                    center = Offset(fw.coerceIn(0f, size.width), cy)
                )
            }
        }
    }
}

@Composable
internal fun ActionGrid(
    skin: IslandPalette,
    pinned: Boolean,
    lyricsOn: Boolean,
    pluginEventsOn: Boolean,
    onTogglePinned: () -> Unit,
    onToggleLyrics: () -> Unit,
    onTogglePluginEvents: () -> Unit,
    onOpenSettings: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionTile(Icons.Rounded.PushPin, "常驻", "保持展开", pinned, skin, compact, Modifier.weight(1f), onTogglePinned)
            ActionTile(Icons.Rounded.Subtitles, "歌词", "显示歌词", lyricsOn, skin, compact, Modifier.weight(1f), onToggleLyrics)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionTile(Icons.Rounded.Notifications, "提示", "动态提示", pluginEventsOn, skin, compact, Modifier.weight(1f), onTogglePluginEvents)
            ActionTile(Icons.Rounded.Settings, "设置", "灵动岛设置", null, skin, compact, Modifier.weight(1f), onOpenSettings)
        }
    }
}

@Composable
private fun ActionTile(
    icon: ImageVector,
    label: String,
    description: String,
    active: Boolean?,
    skin: IslandPalette,
    compact: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val ink = if (active == true) skin.readableAccent else skin.text2
    Row(
        modifier.height(if (compact) 46.dp else 48.dp).clip(RoundedCornerShape(15.dp))
            .background(if (active == true) skin.readableAccent.copy(alpha = .16f) else skin.text.copy(alpha = .065f))
            .semantics {
                contentDescription = description
                if (active != null) stateDescription = if (active) "已开启" else "已关闭"
            }
            .clickNoRipple { onClick() },
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(18.dp))
        if (!compact) {
            Spacer(Modifier.width(5.dp))
            Text(label, color = ink, fontSize = 11.5.sp,
                fontWeight = if (active == true) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun LaunchStrip(
    ctx: Context,
    skin: IslandPalette,
    clock: String,
    dateText: String,
    weather: IslandWeather,
    customApps: List<String>,
    perf: IslandPerf,
    onEditApps: () -> Unit,
    onWeather: () -> Unit,
    onDragState: (Boolean) -> Unit,
    onTouch: () -> Unit
) {
    val scroll = rememberScrollState()
    val dragging = scroll.isScrollInProgress
    LaunchedEffect(dragging) { onDragState(dragging) }
    DisposableEffect(Unit) { onDispose { onDragState(false) } }
    Box(Modifier.fillMaxWidth().height(1.dp).background(skin.text.copy(alpha = .1f)))
    BoxWithConstraints(Modifier.fillMaxWidth().height(57.dp).padding(bottom = 5.dp)) {
        val compact = maxWidth < 420.dp
        val timeLimit = if (compact) maxWidth * .58f else maxWidth * .48f
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            // 编辑按钮固定在可见范围内，长列表仅滚动应用图标。
            Row(Modifier.height(46.dp).clip(RoundedCornerShape(14.dp))
                .clickNoRipple { onEditApps() }.padding(horizontal = if (customApps.isEmpty()) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(27.dp).clip(CircleShape).background(skin.text.copy(alpha = .095f)),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Add, "编辑常用应用", tint = skin.text2, modifier = Modifier.size(18.dp))
                }
                if (customApps.isEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(if (compact) "添加" else "添加常用应用", color = skin.text2,
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
            Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically) {
                customApps.forEach { pkg ->
                    key(pkg) {
                        CustomStripIcon(ctx, pkg) {
                            onTouch()
                            HostBridge.openApp(ctx, pkg)
                        }
                    }
                }
            }
            Column(Modifier.widthIn(max = timeLimit).fillMaxHeight().clip(RoundedCornerShape(12.dp))
                .then(if (weather.hasData) Modifier.clickNoRipple { onTouch(); onWeather() } else Modifier)
                .padding(horizontal = 5.dp),
                horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(clock, color = skin.text, fontSize = 14.sp, maxLines = 1, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.width(1.dp).height(13.dp).background(skin.text.copy(alpha = .22f)))
                    Spacer(Modifier.width(10.dp))
                    val detail = if (weather.hasData) listOfNotNull(
                        weather.text.takeIf { it.isNotBlank() }, weather.tempC?.let { "$it°" }
                    ).joinToString(" ").ifBlank { dateText } else dateText
                    Text(detail, color = skin.text2, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (perf.hasAny) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PerfChip("CPU", perf.cpu, skin)
                        DotSep(skin)
                        PerfChip("RAM", perf.mem, skin)
                        DotSep(skin)
                        PerfChip("GPU", perf.gpu, skin)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DotSep(skin: IslandPalette) {
    Box(
        Modifier.padding(horizontal = 5.dp).size(2.5.dp).clip(CircleShape)
            .background(skin.text3.copy(alpha = 0.55f))
    )
}

@Composable
internal fun PerfChip(label: String, pct: Int, skin: IslandPalette) {
    val color = when {
        pct < 0 -> skin.text3.copy(alpha = 0.65f)
        pct >= 88 -> Color(0xFFE25C5C)
        pct >= 70 -> Color(0xFFE0A030)
        else -> skin.text3
    }
    Text(
        text = if (pct < 0) "$label —" else "$label $pct%",
        color = color,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        softWrap = false
    )
}

internal fun loadAppIconBitmap(ctx: Context, pkg: String): Bitmap? = runCatching {
    val pm = ctx.packageManager
    val dr = pm.getApplicationIcon(pkg)
    val size = 96
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = GCanvas(bmp)
    dr.setBounds(0, 0, size, size)
    dr.draw(canvas)
    bmp
}.getOrNull()

@Composable
internal fun CustomStripIcon(ctx: Context, pkg: String, onClick: () -> Unit) {
    val app by produceState<Pair<String, ImageBitmap?>?>(null, ctx, pkg) {
        value = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
            label to loadAppIconBitmap(ctx, pkg)?.asImageBitmap()
        }
    }
    val label = app?.first.orEmpty()
    val icon = app?.second
    Box(
        Modifier.size(46.dp).then(if (app != null) Modifier.clickNoRipple { onClick() } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(9.dp))
            )
        } else {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (app == null) Color.Transparent else Color(0xFF475569)),
                contentAlignment = Alignment.Center
            ) {
                Text(label.take(1), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
