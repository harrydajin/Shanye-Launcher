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

/**
 * 媒体页参考原版播放器编排：有歌词时顶部收紧为 56dp 小封面 + 曲名/歌手/来源角标，
 * 把主要高度让给歌词；底部固定「进度条 + 三键播控」。无歌词时才展示大封面。
 * 保留完整时间轴滚动、点句跳转、翻译与本地进度拖动。
 */
@Composable
internal fun MediaPage(
    ctx: Context,
    skin: IslandPalette,
    media: IslandMedia,
    mediaActive: Boolean,
    lyricsOn: Boolean,
    lyricsTranslation: Boolean,
    phase: State<Float>,
    onDragState: (Boolean) -> Unit = {},
    onTouch: () -> Unit
) {
    val sourceIcon = media.appIcon ?: remember(media.pkg) {
        media.pkg.takeIf { it.isNotBlank() }?.let { loadAppIconBitmap(ctx, it) }
    }
    val sourceLabel = remember(media.appName, media.pkg) { mediaSourceLabel(media) }
    val openMusic: () -> Unit = { onTouch(); HostBridge.cmd(ctx, HostBridge.CMD_OPEN_MUSIC) }
    val switchable = media.sources.size > 1
    var pickerOpen by remember { mutableStateOf(false) }
    val openSourcePicker: () -> Unit = {
        onTouch()
        if (switchable) pickerOpen = true else openMusic()
    }

    Box(Modifier.fillMaxSize()) {
        if (!mediaActive) {
            // 切到新音源但还没有可恢复的歌曲时：来源图标/名称也要切过来，不再显示旧音源的歌
            Column(
                Modifier.fillMaxSize().padding(bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (sourceIcon != null) {
                    SourceAppBadge(icon = sourceIcon, size = 46.dp, corner = 13.dp)
                } else {
                    Icon(Icons.Rounded.MusicNote, null, tint = skin.text3, modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (sourceLabel.isNotBlank()) "已切换到 $sourceLabel" else "暂无正在播放的音乐",
                    color = skin.text2,
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "播放音乐后会显示在这里",
                    color = skin.text3,
                    fontSize = 11.5.sp
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val touch = LocalTouchDp.current
                    Box(
                        Modifier.height(touch).widthIn(min = touch).clickNoRipple { openMusic() },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(skin.accent)
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text("打开音乐", color = skin.onAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (switchable) {
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier.height(touch).widthIn(min = touch).clickNoRipple { openSourcePicker() },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(skin.card)
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Text("切换音源", color = skin.text2, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(bottom = 14.dp)) {
            if (lyricsOn) {
                // 紧凑头部：给歌词留出约 105dp 的三行展示区（旧版 132dp 大封面会把歌词挤到只剩一行）
                Row(
                    Modifier.fillMaxWidth().height(58.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.clip(RoundedCornerShape(15.dp)).clickNoRipple { openMusic() }) {
                        Cover(media.art, 56.dp, 15.dp, skin)
                        sourceIcon?.let { ic ->
                            SourceAppBadge(
                                icon = ic,
                                size = 20.dp,
                                corner = 6.dp,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = media.title.ifBlank { "正在播放" },
                                color = skin.text,
                                fontSize = 16.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (media.isPlaying) {
                                Spacer(Modifier.width(7.dp))
                                AudioBars(
                                    playing = true,
                                    phase = phase,
                                    color = skin.readableAccent,
                                    modifier = Modifier.width(22.dp).height(16.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = media.artist.ifBlank { "未知歌手" },
                            color = skin.text2,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (sourceIcon != null || sourceLabel.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        SourceTag(
                            icon = sourceIcon,
                            name = sourceLabel,
                            skin = skin,
                            switchable = switchable,
                            modifier = Modifier.clickNoRipple { openSourcePicker() }
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    val openTouch = LocalTouchDp.current
                    Box(
                        Modifier.height(openTouch).widthIn(min = openTouch).clickNoRipple { openMusic() },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(skin.card),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.OpenInNew, "打开音乐", tint = skin.text2, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                // 歌词主体：完整时间轴 / 4 行窗口 / 单句回退，均支持点句跳转
                BoxWithConstraints(
                    Modifier.fillMaxWidth().weight(1f).clipToBounds().padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val win = media.lyricWindow
                    if (win.isEmpty()) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            val cur = media.lyric
                            val next = media.nextLyric
                            AnimatedContent(
                                targetState = if (cur.isNotBlank()) cur else if (media.hasLyric) "…" else "暂无歌词",
                                transitionSpec = {
                                    (slideInVertically(tween(300, easing = FastOutSlowInEasing)) { it / 2 } + fadeIn(tween(240))) togetherWith
                                        (slideOutVertically(tween(260, easing = FastOutSlowInEasing)) { -it / 2 } + fadeOut(tween(200)))
                                },
                                label = "mediaLyric"
                            ) { line ->
                                Text(
                                    text = line,
                                    color = if (cur.isNotBlank()) skin.text else skin.text3,
                                    fontSize = if (cur.isNotBlank()) 17.5.sp else 14.sp,
                                    fontWeight = if (cur.isNotBlank()) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 23.sp
                                )
                            }
                            if (lyricsTranslation && media.lyricTranslation.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = media.lyricTranslation,
                                    color = skin.text2,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                            if (next.isNotBlank()) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = next,
                                    color = skin.text2.copy(alpha = 0.72f),
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else {
                        val full = media.lyricLines
                        if (full.isNotEmpty()) {
                            val ciFull = MediaClock.activeLyricIndex(full, media.positionMs)
                            val listState = rememberLazyListState()
                            // 当前句垂直居中：按歌词区实际高度算上下留白，每句固定滚到视口中央，
                            // 上方露上一句、下方露下一句，其余用渐隐遮罩收边，不挤到进度条。
                            val curLine = full.getOrNull(ciFull)
                            val curSlot = if (lyricsTranslation && curLine != null && curLine.translation.isNotBlank()) 50.dp else 34.dp
                            val centerPad = ((maxHeight - curSlot) / 2).coerceIn(8.dp, 72.dp)
                            LaunchedEffect(ciFull, media.title, lyricsTranslation) {
                                if (ciFull >= 0) listState.animateScrollToItem(ciFull, 0)
                            }
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize()
                                    // 上下渐隐遮罩，靠近边缘的歌词自然淡出，当前句成为视觉中心
                                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                    .drawWithContent {
                                        drawContent()
                                        drawRect(
                                            brush = Brush.verticalGradient(
                                                0f to Color.Transparent,
                                                0.10f to Color.Black,
                                                0.90f to Color.Black,
                                                1f to Color.Transparent
                                            ),
                                            blendMode = BlendMode.DstIn
                                        )
                                    }
                                    .pointerInput(Unit) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                            onTouch()
                                        }
                                    },
                                contentPadding = PaddingValues(top = centerPad, bottom = centerPad),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                itemsIndexed(full) { i, line ->
                                    val isCur = i == ciFull
                                    val distance = abs(i - ciFull.coerceAtLeast(0))
                                    LyricLineRow(
                                        line = line,
                                        skin = skin,
                                        current = isCur,
                                        ahead = i > ciFull,
                                        showTranslation = lyricsTranslation,
                                        dim = distance > 1,
                                        onClick = {
                                            if (line.atMs > 0L && media.durationKnown) {
                                                onTouch()
                                                HostBridge.seekMs(ctx, line.atMs)
                                            }
                                        }
                                    )
                                }
                            }
                        } else {
                            val ci = MediaClock.activeLyricIndex(win, media.positionMs)
                            val first = if (ci < 0) 0 else (ci - 1).coerceAtLeast(0)
                            val last = minOf(win.lastIndex, if (ci < 0) 2 else ci + 1)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                for (i in first..last) {
                                    val line = win[i]
                                    val isCur = i == ci
                                    val distance = abs(i - ci.coerceAtLeast(0))
                                    LyricLineRow(
                                        line = line,
                                        skin = skin,
                                        current = isCur,
                                        ahead = i > ci,
                                        showTranslation = lyricsTranslation,
                                        dim = distance > 1,
                                        onClick = {
                                            if (line.atMs > 0L && media.durationKnown) {
                                                onTouch()
                                                HostBridge.seekMs(ctx, line.atMs)
                                            }
                                        }
                                    )
                                    if (i != last) Spacer(Modifier.height(if (isCur && lyricsTranslation && line.translation.isNotBlank()) 5.dp else 4.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(3.dp))
            } else {
                // 无歌词时展示完整封面与曲目信息
                Row(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.clip(RoundedCornerShape(24.dp)).clickNoRipple { openMusic() }) {
                        Cover(media.art, 104.dp, 24.dp, skin)
                        sourceIcon?.let { ic ->
                            SourceAppBadge(
                                icon = ic,
                                size = 26.dp,
                                corner = 8.dp,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(20.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = media.title.ifBlank { "正在播放" },
                            color = skin.text,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = media.artist.ifBlank { "未知歌手" },
                            color = skin.text2,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (sourceIcon != null || sourceLabel.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            SourceTag(
                                icon = sourceIcon,
                                name = sourceLabel,
                                skin = skin,
                                switchable = switchable,
                                modifier = Modifier.clickNoRipple { openSourcePicker() }
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(42.dp).clip(CircleShape).background(skin.card)
                            .clickNoRipple { openMusic() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.OpenInNew, "打开音乐", tint = skin.text2, modifier = Modifier.size(18.dp))
                    }
                }
            }
            // 底部控制区：进度条与三键播控收拢在一起，和歌词区形成清晰层次
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(media.elapsedText(), color = skin.text3, fontSize = 11.sp)
                Spacer(Modifier.width(8.dp))
                SeekableProgress(
                    ctx = ctx,
                    media = media,
                    skin = skin,
                    barHeight = 4.dp,
                    onDragState = onDragState,
                    onTouch = onTouch,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(media.totalText(), color = skin.text3, fontSize = 11.sp)
            }
            Spacer(Modifier.height(1.dp))
            Row(
                Modifier.fillMaxWidth().height(48.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CtrlButton(Icons.Rounded.SkipPrevious, "上一首", skin, 44.dp, filled = false, bg = skin.card) {
                    onTouch(); HostBridge.cmd(ctx, HostBridge.CMD_PREV)
                }
                Spacer(Modifier.width(22.dp))
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(skin.accent)
                        .clickNoRipple { onTouch(); HostBridge.cmd(ctx, HostBridge.CMD_TOGGLE) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (media.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (media.isPlaying) "暂停" else "播放",
                        tint = skin.onAccent,
                        modifier = Modifier.size(23.dp)
                    )
                }
                Spacer(Modifier.width(22.dp))
                CtrlButton(Icons.Rounded.SkipNext, "下一首", skin, 44.dp, filled = false, bg = skin.card) {
                    onTouch(); HostBridge.cmd(ctx, HostBridge.CMD_NEXT)
                }
            }
        }
        }
        if (pickerOpen) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp))
                        .background(Color(0x80000000))
                        .pointerInput(Unit) {
                            detectTapGestures {
                                onTouch()
                                pickerOpen = false
                            }
                        }
                )
                Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                    MusicSourcePicker(
                        ctx = ctx,
                        skin = skin,
                        sources = media.sources,
                        currentPkg = media.pkg,
                        onDismiss = { onTouch(); pickerOpen = false },
                        onPick = { src ->
                            onTouch()
                            pickerOpen = false
                            HostBridge.switchSource(ctx, src.pkg)
                        }
                    )
                }
            }
        }
    }
}

/**
 * 媒体页音源切换面板：两列卡片列出自动识别的音乐应用（及 U 盘），当前音源高亮打勾。
 * 点选后由宿主直接切换并在后台续播，不拉起目标 App 界面；音源较多时列表可滚动。
 */
@Composable
internal fun MusicSourcePicker(
    ctx: Context,
    skin: IslandPalette,
    sources: List<IslandMediaSource>,
    currentPkg: String,
    onDismiss: () -> Unit,
    onPick: (IslandMediaSource) -> Unit
) {
    val touch = LocalTouchDp.current
    val icons = remember(sources) {
        sources.associate { src ->
            src.pkg to if (src.pkg == "usb.storage") null else loadAppIconBitmap(ctx, src.pkg)
        }
    }
    val cardBg = if (skin.dark) Color(0xF21B1E28) else Color(0xF7FFFFFF)
    val tileBg = if (skin.dark) Color(0x1FFFFFFF) else Color(0x0F000000)
    Column(
        Modifier.widthIn(max = 380.dp).fillMaxWidth(0.86f).heightIn(max = 236.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(cardBg)
            .border(1.dp, skin.outline, RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* 吃掉面板内空白点击，避免穿透到遮罩把面板关掉 */ }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().height(touch),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = skin.readableAccent,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = "切换音源",
                color = skin.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Box(
                Modifier.size(touch).clip(CircleShape).clickNoRipple { onDismiss() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭",
                    tint = skin.text2,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            sources.chunked(2).forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row.forEach { src ->
                        val on = src.pkg == currentPkg
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (on) skin.accent.copy(alpha = 0.22f) else tileBg)
                                .clickNoRipple { onPick(src) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                        if (src.pkg == "usb.storage") {
                            Box(
                                Modifier.size(26.dp).clip(RoundedCornerShape(8.dp))
                                    .background(skin.accent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Usb,
                                    contentDescription = "U盘音乐",
                                    tint = if (on) skin.readableAccent else skin.text2,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else {
                            val bmp = icons[src.pkg]
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = src.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(26.dp).clip(RoundedCornerShape(7.dp))
                                )
                            } else {
                                Box(
                                    Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(skin.card),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = src.name.take(1),
                                        color = if (on) skin.readableAccent else skin.text2,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = src.name,
                            color = if (on) skin.readableAccent else skin.text,
                            fontSize = 13.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (on) {
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "当前音源",
                                tint = skin.readableAccent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        }
    }
}

@Composable
internal fun LyricLineRow(
    line: IslandLyricLine,
    skin: IslandPalette,
    current: Boolean,
    ahead: Boolean,
    showTranslation: Boolean,
    dim: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().clickNoRipple { onClick() }
    ) {
        Text(
            text = line.text,
            color = when {
                current -> skin.text
                dim -> skin.text3.copy(alpha = 0.62f)
                ahead -> skin.text2
                else -> skin.text3
            },
            fontSize = if (current) 18.sp else 13.sp,
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            lineHeight = if (current) 23.sp else 17.sp,
            maxLines = if (current) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        if (current && showTranslation && line.translation.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = line.translation,
                color = skin.text2,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}
