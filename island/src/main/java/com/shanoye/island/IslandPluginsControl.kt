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

@Composable
internal fun PluginsPage(
    ctx: Context,
    skin: IslandPalette,
    plugins: List<IslandPluginPack>,
    mutedPlugins: Set<String>,
    onToggleMute: (String) -> Unit,
    onTouch: () -> Unit
) {
    val packs = plugins.sortedBy { it.name }
    if (packs.isEmpty()) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Rounded.Extension, null, tint = skin.text3, modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(8.dp))
            Text("暂无已启用插件", color = skin.text2, fontSize = 14.sp)
            Spacer(Modifier.height(3.dp))
            Text("可在设置页里管理插件服务", color = skin.text3, fontSize = 12.sp)
        }
        return
    }
    Column(
        // 底部留白放进滚动内容里：列表中部卡片可自然滚到面板底缘，
        // 滑到底时最后一张卡片与灵动岛底边保持间隔
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        packs.forEach { p ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(skin.card)
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickNoRipple { onTouch(); HostBridge.cmd(ctx, HostBridge.CMD_PLUGIN_OPEN, p.pkg) }
                        .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val ic = if (p.pkg == VOICE_PKG) Icons.Rounded.Mic else Icons.Rounded.Extension
                    Box(
                        Modifier.size(28.dp).clip(CircleShape)
                            .background(skin.accent.copy(alpha = if (skin.dark) 0.22f else 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(ic, null, tint = skin.readableAccent, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = p.name.ifBlank { p.pkg },
                        color = skin.text,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val muted = p.pkg in mutedPlugins
                    Box(
                        Modifier.height(LocalTouchDp.current)
                            .clickNoRipple { onTouch(); onToggleMute(p.pkg) },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.clip(RoundedCornerShape(50))
                                .background(if (muted) skin.accent.copy(alpha = 0.20f) else skin.pill)
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        ) {
                            Text(
                                if (muted) "已静音" else "静音",
                                color = if (muted) skin.readableAccent else skin.text2,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("打开", color = skin.readableAccent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                p.cards.forEach { c ->
                    val hasData = c.value.isNotBlank() || c.subtitle.isNotBlank() || c.progress != null || c.badge.isNotBlank()
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clickNoRipple { onTouch(); HostBridge.cmd(ctx, HostBridge.CMD_PLUGIN_CLICK, c.key) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IslandVehicleSummary.metricFor(c.key)?.let { metric ->
                                        VehicleGlyph(metric, skin, 16)
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Text(c.title, color = skin.text2, fontSize = 12.sp)
                                    if (c.badge.isNotBlank()) {
                                        Spacer(Modifier.width(5.dp))
                                        Box(
                                            Modifier.clip(RoundedCornerShape(50))
                                                .background(skin.accent.copy(alpha = if (skin.dark) 0.26f else 0.15f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                c.badge.take(8),
                                                color = skin.readableAccent,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(1.dp))
                                val valueText = if (!hasData) {
                                    if (c.stale) "数据已过期" else "等待插件数据"
                                } else {
                                    listOf(c.value + c.unit, c.subtitle).filter { it.isNotBlank() }.joinToString(" · ")
                                }
                                Text(
                                    text = valueText,
                                    color = if (hasData) skin.text else skin.text3,
                                    fontSize = 13.sp,
                                    fontWeight = if (hasData) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (c.progress != null) {
                                    Spacer(Modifier.height(4.dp))
                                    ProgressLine(
                                        c.progress,
                                        skin,
                                        3.dp,
                                        fillColor = c.color?.let { Color(it.toInt()) } ?: skin.accent
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (hasData) "实时" else "未连接",
                                color = if (hasData) skin.readableAccent else skin.text3,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (c.buttons.isNotEmpty()) {
                            Spacer(Modifier.height(5.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                c.buttons.forEach { b ->
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50))
                                            .background(skin.pill)
                                            .clickNoRipple {
                                                onTouch()
                                                HostBridge.cmdPluginAction(ctx, c.key, b.id)
                                            }
                                            .padding(horizontal = 14.dp, vertical = 9.dp)
                                    ) {
                                        Text(
                                            text = b.label,
                                            color = skin.pillFg,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ======================================================================== 控制页（音量 / 亮度 / WLAN / 蓝牙）

@Composable
internal fun ControlPage(
    ctx: Context,
    skin: IslandPalette,
    system: IslandSystem,
    onDragState: (Boolean) -> Unit = {},
    onTouch: () -> Unit
) {
    var vol by remember { mutableFloatStateOf(if (system.volume >= 0f) system.volume else 0.5f) }
    var bright by remember { mutableFloatStateOf(if (system.brightness >= 0f) system.brightness else 0.5f) }
    var lastVolSent by remember { mutableLongStateOf(0L) }
    var lastBrightSent by remember { mutableLongStateOf(0L) }
    var wifiPending by remember { mutableStateOf<Boolean?>(null) }
    var btPending by remember { mutableStateOf<Boolean?>(null) }
    val wifiActive = wifiPending ?: system.wifiOn
    val btActive = btPending ?: system.btOn
    LaunchedEffect(system.volume) {
        if (system.volume >= 0f && abs(system.volume - vol) > 0.04f) vol = system.volume
    }
    LaunchedEffect(system.brightness) {
        if (system.brightness >= 0f && abs(system.brightness - bright) > 0.04f) bright = system.brightness
    }
    LaunchedEffect(system.wifiOn) {
        if (wifiPending != null && wifiPending == system.wifiOn) wifiPending = null
    }
    LaunchedEffect(system.btOn) {
        if (btPending != null && btPending == system.btOn) btPending = null
    }
    // 指令没有生效时 2.5 秒后回落到真实状态，避免开关一直显示错误状态
    LaunchedEffect(wifiPending) {
        val p = wifiPending ?: return@LaunchedEffect
        delay(2500)
        if (wifiPending == p) wifiPending = null
    }
    LaunchedEffect(btPending) {
        val p = btPending ?: return@LaunchedEffect
        delay(2500)
        if (btPending == p) btPending = null
    }

    val wifiSubtitle = when {
        system.wifiConnected -> {
            val name = system.wifiName.trim().ifEmpty { "名称未知" }
            "已连接\n$name"
        }
        wifiActive -> "已开启 · 未连接"
        else -> "已关闭"
    }
    val btSubtitle = when {
        system.btConnected -> {
            val name = system.btName.trim().ifEmpty { "名称未知" }
            "已连接\n$name"
        }
        btActive -> "已开启 · 未连接"
        else -> "已关闭"
    }
    Row(
        Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ControlSliderCard(
                icon = Icons.Rounded.VolumeUp,
                label = "媒体音量",
                value = vol,
                skin = skin,
                onStart = onTouch,
                onDragState = onDragState,
                onChange = { v ->
                    vol = v
                    val now = System.currentTimeMillis()
                    if (now - lastVolSent > 90L) {
                        lastVolSent = now
                        HostBridge.systemValue(ctx, "volume", v)
                    }
                },
                onCommit = { v ->
                    vol = v
                    HostBridge.systemValue(ctx, "volume", v)
                }
            )
            ControlSliderCard(
                icon = Icons.Rounded.Brightness6,
                label = "屏幕亮度",
                value = bright,
                skin = skin,
                onStart = onTouch,
                onDragState = onDragState,
                onChange = { v ->
                    bright = v
                    val now = System.currentTimeMillis()
                    if (now - lastBrightSent > 110L) {
                        lastBrightSent = now
                        HostBridge.systemValue(ctx, "brightness", v)
                    }
                },
                onCommit = { v ->
                    bright = v
                    HostBridge.systemValue(ctx, "brightness", v)
                }
            )
        }
        Column(Modifier.width(220.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ControlSwitchCard(
                icon = Icons.Rounded.Wifi,
                title = "WLAN",
                subtitle = wifiSubtitle,
                active = wifiActive,
                skin = skin
            ) {
                onTouch()
                val next = !wifiActive
                wifiPending = next
                HostBridge.systemSwitch(ctx, "wifi", next)
            }
            ControlSwitchCard(
                icon = Icons.Rounded.Bluetooth,
                title = "蓝牙",
                subtitle = btSubtitle,
                active = btActive,
                skin = skin
            ) {
                onTouch()
                val next = !btActive
                btPending = next
                HostBridge.systemSwitch(ctx, "bt", next)
            }
        }
    }
}

@Composable
internal fun ControlSliderCard(
    icon: ImageVector,
    label: String,
    value: Float,
    skin: IslandPalette,
    onStart: () -> Unit = {},
    onDragState: (Boolean) -> Unit = {},
    onChange: (Float) -> Unit,
    onCommit: (Float) -> Unit
) {
    var local by remember { mutableFloatStateOf(value.coerceIn(0f, 1f)) }
    var dragging by remember { mutableStateOf(false) }
    val thumbScale by animateFloatAsState(if (dragging) 1.22f else 1f, spring(dampingRatio = 0.55f, stiffness = 560f), label = "thumbScale")
    LaunchedEffect(value, dragging) {
        if (!dragging) local = value.coerceIn(0f, 1f)
    }
    Column(
        Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(16.dp))
            .background(skin.card).padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = skin.readableAccent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
            Text(label, color = skin.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("${(local * 100).roundToInt()}%", color = skin.text2, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier.fillMaxWidth().height(36.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        dragging = true
                        onDragState(true)
                        onStart()
                        fun valueAt(x: Float): Float = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        var v = valueAt(down.position.x)
                        local = v
                        onChange(v)
                        while (true) {
                            val event = awaitPointerEvent()
                            val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) {
                                ch.consume()
                                break
                            }
                            ch.consume()
                            v = valueAt(ch.position.x)
                            local = v
                            onChange(v)
                        }
                        dragging = false
                        onDragState(false)
                        onCommit(local)
                    }
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val trackH = 8.dp.toPx()
                val cy = size.height / 2f
                val r = trackH / 2f
                drawRoundRect(
                    color = skin.track,
                    topLeft = Offset(0f, cy - r),
                    size = Size(size.width, trackH),
                    cornerRadius = CornerRadius(r, r)
                )
                val fillW = size.width * local.coerceIn(0f, 1f)
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(skin.readableAccent.copy(alpha = 0.8f), skin.readableAccent),
                        startX = 0f,
                        endX = size.width.coerceAtLeast(1f)
                    ),
                    topLeft = Offset(0f, cy - r),
                    size = Size(fillW.coerceAtLeast(if (local > 0f) trackH else 0f), trackH),
                    cornerRadius = CornerRadius(r, r)
                )
                val thumbR = 10.dp.toPx() * thumbScale
                val tx = (size.width * local.coerceIn(0f, 1f)).coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR))
                if (dragging) {
                    drawCircle(color = skin.readableAccent.copy(alpha = 0.24f), radius = thumbR * 1.65f, center = Offset(tx, cy))
                }
                drawCircle(color = Color.Black.copy(alpha = 0.18f), radius = thumbR + 1.5.dp.toPx(), center = Offset(tx, cy + 1.dp.toPx()))
                drawCircle(color = skin.text, radius = thumbR, center = Offset(tx, cy))
                drawCircle(color = skin.accent, radius = thumbR * 0.42f, center = Offset(tx, cy))
            }
        }
    }
}

@Composable
internal fun ControlSwitchCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    skin: IslandPalette,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(16.dp))
            .background(if (active) skin.readableAccent.copy(alpha = if (skin.dark) 0.20f else 0.12f) else skin.card)
            .clickNoRipple { onClick() }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape)
                .background(if (active) skin.readableAccent else skin.track),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = if (active) skin.controlInk else skin.text2, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = skin.text,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                color = if (active) skin.readableAccent else skin.text3,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            Modifier.width(38.dp).height(23.dp).clip(RoundedCornerShape(50))
                .background(if (active) skin.readableAccent else skin.track),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.align(if (active) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 3.dp)
                    .size(17.dp).clip(CircleShape).background(if (active) skin.controlInk else skin.text2)
            )
        }
    }
}

// ======================================================================== 通用小组件

@Composable
internal fun CtrlButton(
    icon: ImageVector,
    desc: String,
    skin: IslandPalette,
    size: Dp,
    filled: Boolean,
    bg: Color = Color.Transparent,
    onClick: () -> Unit
) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(if (filled) skin.accent else bg)
            .clickNoRipple { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = if (filled) skin.onAccent else skin.text,
            modifier = Modifier.size(size * 0.55f)
        )
    }
}
