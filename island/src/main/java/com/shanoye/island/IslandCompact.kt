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

// ======================================================================== 收起态

@Composable
internal fun IdleCompact(
    skin: IslandPalette,
    clock: String,
    dateText: String,
    weather: IslandWeather,
    pinned: IslandPluginPinned? = null,
    onOpenPinned: () -> Unit = {},
    petMood: Int = 0,
    petPulse: () -> Float = { 0f },
    petRight: Boolean = false,
    pressSource: MutableInteractionSource,
    onExpand: () -> Unit
) {
    Row(
        Modifier.fillMaxSize().clickNoRipple(pressSource) { onExpand() }
            .padding(start = if (petRight) 14.dp else 12.dp, end = if (petRight) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!petRight) {
            PetBadge(skin, Modifier.size(34.dp, 22.dp), mood = petMood, pulse = petPulse)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = clock,
            color = skin.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.2.sp
        )
        if (pinned != null && (pinned.title.isNotBlank() || pinned.value.isNotBlank())) {
            Spacer(Modifier.width(8.dp))
            PinnedSlotChip(skin = skin, pinned = pinned, onClick = onOpenPinned)
        }
        Spacer(Modifier.weight(1f))
        if (weather.hasData && weather.tempC != null) {
            Image(
                painter = painterResource(weatherRes(weather.code)),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                colorFilter = ColorFilter.tint(skin.text2)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "${weather.tempC}°",
                color = skin.text2,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        } else {
            Text(
                text = dateText.substringAfter(" "),
                color = skin.text2,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            )
        }
        if (petRight) {
            Spacer(Modifier.width(8.dp))
            PetBadge(skin, Modifier.size(34.dp, 22.dp), mood = petMood, pulse = petPulse)
        }
    }
}

@Composable
internal fun PetCompact(
    label: String = "小野",
    skin: IslandPalette,
    petMood: Int = 0,
    petPulse: () -> Float = { 0f },
    petRight: Boolean = false,
    pressSource: MutableInteractionSource,
    onExpand: () -> Unit
) {
    Row(
        Modifier.fillMaxSize().clickNoRipple(pressSource) { onExpand() }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (!petRight) {
            PetBadge(skin, Modifier.size(54.dp, 28.dp), mood = petMood, pulse = petPulse)
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = label,
            maxLines = 1,
            color = skin.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        if (petRight) {
            Spacer(Modifier.width(10.dp))
            PetBadge(skin, Modifier.size(54.dp, 28.dp), mood = petMood, pulse = petPulse)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaCompact(
    ctx: Context,
    skin: IslandPalette,
    media: IslandMedia,
    lyricsOn: Boolean,
    phase: State<Float>,
    petMood: Int = 0,
    petPulse: () -> Float = { 0f },
    petRight: Boolean = false,
    pinned: IslandPluginPinned? = null,
    pinnedSlotW: Dp = Dp.Unspecified,
    onOpenPinned: () -> Unit = {},
    pressSource: MutableInteractionSource,
    onExpand: () -> Unit,
    onTouch: () -> Unit,
    driving: Boolean = false
) {
    val localLyric = if (lyricsOn && media.lyricWindow.isNotEmpty()) {
        val idx = MediaClock.activeLyricIndex(media.lyricWindow, media.positionMs)
        if (idx >= 0) media.lyricWindow[idx].text else ""
    } else if (lyricsOn) {
        media.lyric
    } else ""
    val sourceIcon = media.appIcon ?: remember(media.pkg) {
        media.pkg.takeIf { it.isNotBlank() }?.let { loadAppIconBitmap(ctx, it) }
    }
    val lyricLine = localLyric
    val showingLyric = lyricLine.isNotBlank()
    // 行驶中收起态只保留曲名/歌手之一，不做往返跑马灯，降低阅读与动画负担
    val plain = if (driving) media.title.ifBlank { media.artist }
    else listOf(media.title, media.artist).filter { it.isNotBlank() }.joinToString("  ·  ")
    val text = if (showingLyric) lyricLine else plain
    Row(
        Modifier.fillMaxSize().clickNoRipple(pressSource) { onTouch(); onExpand() }
            .padding(start = if (petRight) 10.dp else 6.dp, end = if (petRight) 6.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!petRight) {
            PetBadge(skin, Modifier.size(34.dp, 22.dp), mood = petMood, pulse = petPulse)
            Spacer(Modifier.width(6.dp))
        }
        Box {
            Cover(media.art, 26.dp, 7.dp, skin)
            sourceIcon?.let { ic ->
                SourceAppBadge(
                    icon = ic,
                    size = 15.dp,
                    corner = 4.5.dp,
                    modifier = Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        AnimatedContent(
            targetState = text,
            transitionSpec = {
                if (driving) {
                    tween<Float>(1, easing = FastOutSlowInEasing).let { fadeIn(it) } togetherWith
                        fadeOut(tween(1, easing = FastOutSlowInEasing))
                } else {
                    (slideInVertically(animationSpec = tween(320, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(260))) togetherWith
                        (slideOutVertically(animationSpec = tween(280, easing = FastOutSlowInEasing)) { -it } + fadeOut(tween(220)))
                }
            },
            modifier = Modifier.weight(1f),
            label = "compactLyric"
        ) { line ->
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = if (showingLyric) Alignment.Center else Alignment.CenterStart
            ) {
                if (showingLyric) {
                    Text(
                        text = line,
                        color = skin.text,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                } else {
                    Text(
                        text = line,
                        color = skin.text,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (driving) Modifier else Modifier.basicMarquee(iterations = 3, initialDelayMillis = 1200)
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        AudioBars(
            playing = media.isPlaying,
            phase = phase,
            color = skin.text.copy(alpha = 0.85f),
            modifier = Modifier.size(26.dp, 18.dp)
        )
        if (pinned != null && (pinned.title.isNotBlank() || pinned.value.isNotBlank())) {
            Spacer(Modifier.width(7.dp))
            PinnedSlotChip(
                skin = skin,
                pinned = pinned,
                reservedWidth = pinnedSlotW,
                onClick = { onTouch(); onOpenPinned() }
            )
        }
        Spacer(Modifier.width(6.dp))
        val compactTouch = LocalTouchDp.current.coerceAtMost(42.dp).coerceAtLeast(34.dp)
        Box(
            Modifier.width(compactTouch).fillMaxHeight().clickNoRipple {
                onTouch()
                HostBridge.cmd(ctx, HostBridge.CMD_TOGGLE)
            },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (media.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (media.isPlaying) "暂停" else "播放",
                tint = skin.text,
                modifier = Modifier.size(18.dp)
            )
        }
        if (petRight) {
            Spacer(Modifier.width(6.dp))
            PetBadge(skin, Modifier.size(34.dp, 22.dp), mood = petMood, pulse = petPulse)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ActivityCompact(
    skin: IslandPalette,
    act: IslandActivity?,
    longText: Boolean = false,
    petMood: Int = 0,
    petPulse: () -> Float = { 0f },
    petRight: Boolean = false,
    pressSource: MutableInteractionSource,
    onExpand: (IslandActivity) -> Unit,
    onTouch: () -> Unit
) {
    if (act == null) {
        Spacer(Modifier.fillMaxSize())
        return
    }
    val voice = act.isVoice || act.pkg == VOICE_PKG
    val chipColor = when {
        voice -> skin.readableAccent
        act.colorArgb != null -> Color(act.colorArgb)
        act.key == "nav" -> skin.accent
        else -> null
    }
    Row(
        Modifier.fillMaxSize().clickNoRipple(pressSource) { onTouch(); onExpand(act) }
            .padding(start = if (petRight) 14.dp else 6.dp, end = if (petRight) 6.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!petRight) {
            PetBadge(skin, Modifier.size(34.dp, 22.dp), mood = petMood, pulse = petPulse)
            Spacer(Modifier.width(6.dp))
        }
        Box(
            Modifier.size(26.dp).clip(CircleShape)
                .background(chipColor ?: Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = activityIcon(act),
                contentDescription = null,
                tint = when {
                    voice -> skin.controlInk
                    chipColor == null -> skin.text
                    act.colorArgb == null -> skin.onAccent
                    else -> Color.White
                },
                modifier = Modifier.size(if (chipColor != null) 14.dp else 16.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            if (longText) {
                Text(
                    text = act.title,
                    color = skin.text,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (act.subtitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = act.subtitle,
                        color = skin.text2,
                        fontSize = 11.5.sp,
                        lineHeight = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = act.title,
                        color = skin.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    if (act.subtitle.isNotBlank()) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = act.subtitle,
                            color = skin.text2,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).basicMarquee(iterations = 2, initialDelayMillis = 900)
                        )
                    }
                }
            }
            if (act.progress != null) {
                Spacer(Modifier.height(3.dp))
                ProgressLine(act.progress, skin, 3.dp, fillColor = skin.text)
            }
        }
        if (petRight) {
            Spacer(Modifier.width(6.dp))
            PetBadge(skin, Modifier.size(34.dp, 22.dp), mood = petMood, pulse = petPulse)
        }
    }
}

internal fun fmtNavDist(m: Int): String =
    if (m < 1000) "$m 米" else "%.1f 公里".format(m / 1000f)

@Composable
internal fun NavCompact(
    skin: IslandPalette,
    nav: IslandNav,
    trafficNowMs: Long = System.currentTimeMillis(),
    miniMedia: IslandMedia? = null,
    petMood: Int = 0,
    petPulse: () -> Float = { 0f },
    petRight: Boolean = false,
    pressSource: MutableInteractionSource,
    onClick: () -> Unit,
    onMiniMediaClick: () -> Unit = {},
    onMiniPlay: () -> Unit = {}
) {
    val trafficPrimary = TrafficUiLogic.primaryText(nav, trafficNowMs)
    val navTurn = NavMidLogic.navTurnText(nav)
    val turn = when {
        navTurn.isNotBlank() -> navTurn
        nav.road.isNotBlank() -> "沿 ${nav.road} 行驶"
        nav.active -> nav.remaining.ifBlank { "导航中" }
        trafficPrimary.isNotBlank() -> trafficPrimary
        else -> "导航中"
    }
    val dist = if (nav.turnDistanceM > 0 && nav.turnRoad.isNotBlank()) fmtNavDist(nav.turnDistanceM) else ""
    val sub = TrafficUiLogic.compactSubText(nav, trafficNowMs)
    val lightOn = TrafficUiLogic.lightFresh(nav, trafficNowMs)
    val lightArgb = TrafficUiLogic.colorArgb(nav.trafficColor)
    val roadOn = TrafficUiLogic.roadFresh(nav, trafficNowMs)
    val roadArgb = when (nav.trafficCongestion.trim().lowercase()) {
        "clear" -> 0xFF22C55EL
        "slow" -> 0xFFF59E0BL
        "congested", "severe" -> 0xFFEF4444L
        else -> 0L
    }
    val circleColor = when {
        lightOn && lightArgb != 0L -> Color(lightArgb)
        roadOn && roadArgb != 0L -> Color(roadArgb)
        else -> skin.accent
    }
    val lightSeconds = if (lightOn) TrafficUiLogic.secondsLeft(nav, trafficNowMs) else -1
    Row(
        Modifier.fillMaxSize().clickNoRipple(pressSource) { onClick() }
            .padding(start = if (petRight) 13.dp else 6.dp, end = if (petRight) 6.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!petRight) {
            PetBadge(skin, Modifier.size(34.dp, 22.dp), mood = petMood, pulse = petPulse)
            Spacer(Modifier.width(6.dp))
        }
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(circleColor),
            contentAlignment = Alignment.Center
        ) {
            if (lightOn) {
                Text(
                    text = if (lightSeconds >= 0) lightSeconds.toString() else "灯",
                    color = Color.White,
                    fontSize = if (lightSeconds >= 100) 10.5.sp else 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            } else {
                val desc = turnActionLabel(nav.turnIcon).ifBlank { "导航中" }
                TurnArrowGlyph(
                    code = nav.turnIcon,
                    tint = skin.onAccent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = turn,
                    color = skin.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (dist.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = dist,
                        color = skin.readableAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    color = skin.text2,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (miniMedia != null) {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.width(1.dp).height(26.dp).background(skin.track))
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(skin.card)
                    .padding(start = 6.dp, end = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.clickNoRipple { onMiniMediaClick() }) {
                    Cover(miniMedia.art, 24.dp, 6.dp, skin)
                    miniMedia.appIcon?.let { ic ->
                        SourceAppBadge(
                            icon = ic,
                            size = 11.dp,
                            corner = 3.dp,
                            modifier = Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp)
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = miniMedia.title,
                    color = skin.text,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(58.dp).clickNoRipple { onMiniMediaClick() }
                )
                Spacer(Modifier.width(3.dp))
                Box(
                    Modifier.size(24.dp).clip(CircleShape).clickNoRipple { onMiniPlay() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (miniMedia.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (miniMedia.isPlaying) "暂停" else "播放",
                        tint = skin.text,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
        if (petRight) {
            Spacer(Modifier.width(6.dp))
            PetBadge(skin, Modifier.size(34.dp, 22.dp), mood = petMood, pulse = petPulse)
        }
    }
}
