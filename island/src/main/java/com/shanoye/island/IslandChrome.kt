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
internal fun IslandBubbleView(
    skin: IslandPalette,
    bubble: IslandBubbleMessage,
    waiting: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(18.dp)
    val bg = if (skin.dark) Color(0xF5161820) else Color(0xFAFFFFFF)
    val borderColor = if (skin.dark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.10f)
    val iconBg = if (skin.dark) Color.White.copy(alpha = 0.12f) else skin.accent.copy(alpha = 0.16f)
    val iconTint = if (skin.dark) Color.White.copy(alpha = 0.92f) else skin.accent
    val touch = LocalTouchDp.current
    Row(
        modifier = modifier
            .widthIn(min = 220.dp, max = 460.dp)
            .shadow(12.dp, shape)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(iconBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Notifications,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                if (bubble.title.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = bubble.title,
                            color = skin.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (waiting > 0) {
                            Text(
                                text = "还有 $waiting 条",
                                color = skin.text3,
                                fontSize = 11.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                    }
                }
                if (bubble.message.isNotBlank()) {
                    Text(
                        text = bubble.message,
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(touch)
                    .clip(CircleShape)
                    .clickNoRipple { onDismiss() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭气泡",
                    tint = skin.text2,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

// ======================================================================== 液态毛玻璃表面

internal fun buildLiquidPath(
    canvasW: Float,
    bodyW: Float,
    bodyH: Float,
    fillet: Float,
    cornerR: Float,
    waveAmp: Float,
    phase: Float,
    out: Path = Path()
): Path {
    val bodyLeft = (canvasW - bodyW) / 2f
    val bodyRight = bodyLeft + bodyW
    val f = min(fillet, bodyW / 2f)
    val br = min(cornerR, min(bodyW / 2f, bodyH / 2f))
    val topY = -2f
    val p = out
    p.reset()
    p.moveTo(bodyLeft - f, topY)
    p.lineTo(bodyRight + f, topY)
    p.lineTo(bodyRight + f, 0f)
    p.cubicTo(
        bodyRight + f * (1f - BEZIER_K), 0f,
        bodyRight, f * (1f - BEZIER_K),
        bodyRight, f
    )
    p.lineTo(bodyRight, bodyH - br)
    p.cubicTo(
        bodyRight, bodyH - br + br * BEZIER_K,
        bodyRight - br + br * BEZIER_K, bodyH,
        bodyRight - br, bodyH
    )
    val xStart = bodyRight - br
    val xEnd = bodyLeft + br
    if (waveAmp > 0.01f && xStart - xEnd > 8f) {
        val segs = 28
        for (i in 1..segs) {
            val t = i.toFloat() / segs
            val x = xStart + (xEnd - xStart) * t
            val edge = abs(t - 0.5f) * 2f
            val weight = sin(t * PI.toFloat()) * (0.35f + 0.65f * edge)
            val wy = waveAmp * weight * sin(t * 7.5f + phase * 6.2f)
            p.lineTo(x, bodyH + wy)
        }
    } else {
        p.lineTo(bodyLeft + br, bodyH)
    }
    p.cubicTo(
        bodyLeft + br - br * BEZIER_K, bodyH,
        bodyLeft, bodyH - br + br * BEZIER_K,
        bodyLeft, bodyH - br
    )
    p.lineTo(bodyLeft, f)
    p.cubicTo(
        bodyLeft, f * (1f - BEZIER_K),
        bodyLeft - f * (1f - BEZIER_K), 0f,
        bodyLeft - f, 0f
    )
    p.close()
    return p
}

/** 玻璃离屏缓存键：只包含影响静态底图/阴影的内容，不含动画相位。 */
internal data class LiquidGlassKey(
    val w: Int,
    val h: Int,
    val skin: IslandPalette,
    val tint: Color?,
    /** 展开进度（0..1000，随垫底/染色动画同步），避免动画中途用旧的收起态罩层缓存 */
    val expandMix: Int
)

/** 稳态静态层缓存：玻璃罩层 + 外阴影各一张小位图，只在尺寸/主题/主色完全稳定后按精确键复用。 */
internal class LiquidGlassCache {
    var builtKey: LiquidGlassKey? = null
    var fill: ImageBitmap? = null
    var shadow: ImageBitmap? = null
    private var rimSkin: IslandPalette? = null
    private var rimEndY = -1f
    private var rimBrush: Brush? = null

    fun build(
        key: LiquidGlassKey,
        bw: Float,
        bh: Float,
        cornerRpx: Float,
        density: Density,
        layoutDirection: LayoutDirection
    ) {
        val w = key.w.toFloat()
        val h = key.h.toFloat()
        val fillBmp = ImageBitmap(key.w, key.h)
        CanvasDrawScope().draw(
            density = density,
            layoutDirection = layoutDirection,
            canvas = ComposeCanvas(fillBmp),
            size = Size(w, h)
        ) {
            // 只缓存玻璃罩层（主色柔光 + 顶部/底部光泽），底图/磨砂实时绘制，
            // 这样壁纸磨砂帧更新时无需反复重建缓存
            drawLiquidGlassOverlay(key.skin, key.tint, bw, bh, key.expandMix / 1000f)
        }
        val shadowBmp = ImageBitmap(key.w, key.h)
        val basePath = Path()
        val strokePath = Path()
        CanvasDrawScope().draw(
            density = density,
            layoutDirection = layoutDirection,
            canvas = ComposeCanvas(shadowBmp),
            size = Size(w, h)
        ) {
            buildLiquidPath(
                canvasW = w,
                bodyW = bw,
                bodyH = bh,
                fillet = FILLET_DP.dp.toPx(),
                cornerR = cornerRpx,
                waveAmp = 0f,
                phase = 0f,
                out = basePath
            )
            val shadowDy = 1.5.dp.toPx()
            val widths = floatArrayOf(14f, 8f, 4f)
            val alphas = floatArrayOf(0.020f, 0.035f, 0.055f)
            for (i in widths.indices) {
                strokePath.reset()
                strokePath.addPath(basePath)
                strokePath.translate(Offset(0f, shadowDy))
                drawPath(
                    path = strokePath,
                    color = Color.Black.copy(alpha = alphas[i]),
                    style = Stroke(width = widths[i].dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
        builtKey = key
        fill = fillBmp
        shadow = shadowBmp
    }

    fun rimBrush(skin: IslandPalette, endY: Float): Brush {
        val cached = rimBrush
        if (cached != null && rimSkin == skin && rimEndY == endY) return cached
        return Brush.verticalGradient(
            colors = listOf(skin.rimTop, skin.rimBottom),
            startY = 0f,
            endY = endY
        ).also {
            rimSkin = skin
            rimEndY = endY
            rimBrush = it
        }
    }
}

/** 玻璃底层：壁纸磨砂实时画面，或纯色玻璃渐变（展开态叠一层深色垫底挡住下层内容）。 */
internal fun DrawScope.drawLiquidGlassBase(
    skin: IslandPalette,
    frost: IslandBackdrop?,
    bh: Float,
    glassBacking: Float = 0f,
    expandedBgOpacity: Float = 1f
) {
    val h = max(bh, 1f)
    if (frost != null) {
        drawFrostBackdrop(frost)
    } else {
        val backing = glassBacking.coerceIn(0f, 1f)
        // 仅展开态按用户不透明度压淡垫底与渐变；收起态（backing=0）保持原有观感
        val layerAlpha = IslandGlassOpacity.layerAlpha(backing, expandedBgOpacity)
        if (backing > 0.001f) {
            drawRect(
                color = skin.glassBottom.copy(
                    alpha = backing * EXPANDED_GLASS_BACKING_ALPHA * (layerAlpha * 1.10f).coerceAtMost(1f)
                ),
                size = Size(size.width, h)
            )
        }
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    skin.glassTop.copy(alpha = skin.glassTop.alpha * layerAlpha),
                    skin.glassBottom.copy(alpha = skin.glassBottom.alpha * layerAlpha)
                ),
                startY = 0f,
                endY = h
            ),
            size = Size(size.width, h)
        )
    }
}

/** 玻璃罩层（透明底）：媒体主色柔光 + 顶部/底部光泽；适合离屏缓存后叠加在实时底图上。 */
internal fun DrawScope.drawLiquidGlassOverlay(
    skin: IslandPalette,
    mediaTint: Color?,
    bw: Float,
    bh: Float,
    expandMix: Float
) {
    if (mediaTint != null) {
        val left = (size.width - bw) / 2f
        // 展开页整面（含左右内边距）统一由封面色柔光染色，展开强度随展开进度平滑过渡，
        // 不再在展开瞬间从收起强度硬切到展开强度（否则会看到背景先错后对的突变）
        val mx = expandMix.coerceIn(0f, 1f)
        val tintAlpha = if (skin.dark) {
            0.22f + (0.34f - 0.22f) * mx
        } else {
            0.13f + (0.20f - 0.13f) * mx
        }
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    mediaTint.copy(alpha = tintAlpha),
                    mediaTint.copy(alpha = 0f)
                ),
                center = Offset(left + min(bw * 0.22f, 120.dp.toPx()), max(bh * 0.52f, 1f)),
                radius = max(bw * 0.62f, 130.dp.toPx())
            ),
            size = Size(size.width, max(bh, 1f))
        )
    }
    drawRect(
        brush = Brush.verticalGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(alpha = if (skin.dark) 0.055f else 0.10f),
                0.42f to Color.Transparent,
                0.72f to Color.Transparent,
                1f to Color.White.copy(alpha = 0.04f)
            ),
            startY = 0f,
            endY = max(bh, 1f)
        ),
        size = Size(size.width, max(bh, 1f))
    )
}

@Composable
internal fun LiquidSurface(
    modifier: Modifier,
    bodyW: Dp,
    bodyH: Dp,
    cornerR: Dp,
    expanded: Boolean,
    edgeAmount: Float = 0f,
    edgeHeight: Dp = Prefs.DEFAULT_EDGE_HEIGHT_DP.dp,
    playing: Boolean,
    skin: IslandPalette,
    phase: State<Float>,
    powerSave: Boolean = false,
    edgeFlow: String = Prefs.EDGE_FLOW_SMOOTH,
    backdrop: State<IslandBackdrop?>?,
    mediaTint: Color? = null,
    glassBacking: Float = 0f,
    expandedBgOpacity: Float = 1f,
    expandMix: Float = 0f
) {
    // 复用路径缓存，避免 20Hz 播放/流光动画每帧创建多条 Path
    val pathCache = remember { Path() }
    val shadowCache = remember { Path() }
    // 稳态缓存：玻璃罩层 + 外阴影只在尺寸/主题/主色完全稳定后按精确键生成一次；
    // 形变过渡帧直接走实时路径，不再把上一张旧尺寸的阴影位图拉伸到新尺寸，避免出现错位大阴影
    val glassCache = remember { LiquidGlassCache() }
    val density = LocalDensity.current
    val cw = with(density) { ceil((bodyW + 56.dp).toPx()).toInt().coerceAtLeast(1) }
    val ch = with(density) { ceil((bodyH + 34.dp).toPx()).toInt().coerceAtLeast(1) }
    val expandMixClamped = expandMix.coerceIn(0f, 1f)
    val glassKey = LiquidGlassKey(cw, ch, skin, mediaTint, (expandMixClamped * 1000f).roundToInt())
    var settledKey by remember { mutableStateOf<LiquidGlassKey?>(null) }
    LaunchedEffect(glassKey) {
        settledKey = null
        delay(80)
        settledKey = glassKey
    }
    val glassSettled = settledKey == glassKey
    Box(modifier) {
        val edge = edgeAmount.coerceIn(0f, 1f)
        // 常规液态玻璃表面：进入极细边时随尺寸收缩并淡出，避免从胶囊硬切成一条线
        if (edge < 0.999f) {
            // 只在自己的包围盒内绘制（不再铺满整屏），减少每帧重绘面积
            val surfacePadW = 56.dp
            val surfacePadH = 34.dp
            Canvas(
                Modifier
                    .align(Alignment.TopCenter)
                    .width(bodyW + surfacePadW)
                    .height(bodyH + surfacePadH)
                    .graphicsLayer { alpha = 1f - edge }
            ) {
                val bw = bodyW.toPx()
                val bh = bodyH.toPx()
                val ph = phase.value
                val frost = backdrop?.value
        val breathe = if (!powerSave && (playing || expanded)) 1f + 0.07f * sin(ph * 1.7f) else 1f
        val fillet = FILLET_DP.dp.toPx() * breathe
        val waveAmp = if (!powerSave && playing) 2.6.dp.toPx() * (0.72f + 0.28f * sin(ph * 5.1f)) else 0f
        val path = buildLiquidPath(
            canvasW = size.width,
            bodyW = bw,
            bodyH = bh,
            fillet = fillet,
            cornerR = cornerR.toPx(),
            waveAmp = waveAmp,
            phase = ph,
            out = pathCache
        )
        if (glassSettled && glassCache.builtKey != glassKey) {
            glassCache.build(glassKey, bw, bh, cornerR.toPx(), this, layoutDirection)
        }
        val useCache = glassSettled && glassCache.builtKey == glassKey &&
            glassCache.fill != null && glassCache.shadow != null
        if (useCache) {
            val shadowBmp = glassCache.shadow!!
            drawImage(
                image = shadowBmp,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(shadowBmp.width, shadowBmp.height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(cw, ch),
                filterQuality = FilterQuality.Low
            )
        } else {
            // 形变过渡帧走实时阴影，但保持与稳态缓存相同的三层描边，避免稳态切换时阴影突然变深
            val shadowDy = 1.5.dp.toPx()
            for (i in 0..2) {
                val strokeW = when (i) { 0 -> 14f; 1 -> 8f; else -> 4f }.dp.toPx()
                val strokeA = when (i) { 0 -> 0.020f; 1 -> 0.035f; else -> 0.055f }
                shadowCache.reset()
                shadowCache.addPath(path)
                shadowCache.translate(Offset(0f, shadowDy))
                drawPath(
                    path = shadowCache,
                    color = Color.Black.copy(alpha = strokeA),
                    style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
        // 底图/玻璃渐变、媒体主色柔光与光泽统一在一次 clipPath 内合成
        clipPath(path) {
            // 底层（实时磨砂/纯色渐变）按当前尺寸绘制；只有罩层缓存键与当前尺寸/进度完全一致才复用，
            // 过渡帧直接按当前尺寸与展开进度实时绘制，避免拉伸旧位图后突然跳到正确渲染
            drawLiquidGlassBase(skin, frost, bh, glassBacking, expandedBgOpacity)
            val bmp = glassCache.fill
            if (bmp != null && glassCache.builtKey == glassKey) {
                drawImage(
                    image = bmp,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(bmp.width, bmp.height),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(cw, ch),
                    filterQuality = FilterQuality.Low
                )
            } else {
                drawLiquidGlassOverlay(skin, mediaTint, bw, bh, expandMixClamped)
            }
        }
        // 外轮廓 + 上亮下暗的 rim 高光边
        drawPath(
            path = path,
            color = skin.outline,
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = path,
            brush = glassCache.rimBrush(skin, max(bh, 1f)),
            style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        // 底部缓慢游走的径向高光（静止时停在偏右位置）
        val bodyLeft = (size.width - bw) / 2f
        val gxFrac = if (powerSave) 0.68f else 0.5f + 0.34f * sin(ph * 0.55f + 0.7f)
        val gx = bodyLeft + bw * gxFrac
        val gy = max(bh - 1.dp.toPx(), 1f)
        val glowRadius = max(bw * 0.32f, 72.dp.toPx())
        val glintColor = Color.White.copy(alpha = if (skin.dark) 0.26f else 0.42f)
        drawPath(
                    path = path,
                    brush = Brush.radialGradient(
                        colors = listOf(glintColor, Color.Transparent),
                        center = Offset(gx, gy),
                        radius = glowRadius
                    ),
                    style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
        // 极细边流光：独立一层淡入，尺寸固定，避免过渡帧被画成大块高亮面板
        if (edge > 0.001f) {
            // 与主轮廓共用同一组视觉尺寸：108×可配置高度 dp；触摸热区由代理窗口单独保持 128dp 宽
            Canvas(
                Modifier
                    .align(Alignment.TopCenter)
                    .width(IslandGeometry.EDGE_VISUAL_W_DP.dp + 28.dp)
                    .height(edgeHeight + 8.dp)
                    .graphicsLayer { alpha = edge }
            ) {
                val edgeW = IslandGeometry.EDGE_VISUAL_W_DP.dp.toPx()
                val left = (size.width - edgeW) / 2f
                val h = edgeHeight.toPx()
                val radius = CornerRadius(h / 2f, h / 2f)
                // 底是低亮主题色细条，两端渐隐，避免整条像一根发光灯管；
                // 先铺一层深色底，保证在白色页面（设置、地图等）上也有足够对比度可见
                drawRoundRect(
                    color = Color(0xFF0B1220).copy(alpha = 0.42f),
                    topLeft = Offset(left, 0f),
                    size = Size(edgeW, h),
                    cornerRadius = radius
                )
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            skin.accent.copy(alpha = 0.0f),
                            skin.accent.copy(alpha = 0.42f),
                            skin.accent.copy(alpha = 0.62f),
                            skin.accent.copy(alpha = 0.42f),
                            skin.accent.copy(alpha = 0.0f)
                        ),
                        startX = left,
                        endX = left + edgeW
                    ),
                    topLeft = Offset(left, 0f),
                    size = Size(edgeW, h),
                    cornerRadius = radius
                )
                // 真正的流光：柔光带沿横向循环扫过（phase 在 EDGE 模式下持续推进；关闭或省电时只保留静态底条）
                val flowOn = edgeFlow != Prefs.EDGE_FLOW_OFF && !powerSave
                if (flowOn) {
                    val travel = (phase.value * 0.36f) % 1f
                    val sweepX = left - edgeW * 0.30f + edgeW * 1.60f * travel
                    val halo = edgeW * 0.30f
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                skin.accent.copy(alpha = 0.0f),
                                skin.accent.copy(alpha = 0.18f),
                                Color.White.copy(alpha = 0.34f),
                                skin.accent.copy(alpha = 0.18f),
                                skin.accent.copy(alpha = 0.0f)
                            ),
                            startX = sweepX - halo,
                            endX = sweepX + halo
                        ),
                        topLeft = Offset(left, 0f),
                        size = Size(edgeW, h),
                        cornerRadius = radius
                    )
                    val core = edgeW * 0.16f
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                skin.accent.copy(alpha = 0.0f),
                                skin.accent.copy(alpha = 0.38f),
                                Color.White.copy(alpha = 0.68f),
                                skin.accent.copy(alpha = 0.38f),
                                skin.accent.copy(alpha = 0.0f)
                            ),
                            startX = sweepX - core,
                            endX = sweepX + core
                        ),
                        topLeft = Offset(left + 0.5.dp.toPx(), 1.5.dp.toPx()),
                        size = Size(edgeW - 1.dp.toPx(), h - 3.dp.toPx()),
                        cornerRadius = CornerRadius((h - 3.dp.toPx()) / 2f, (h - 3.dp.toPx()) / 2f)
                    )
                }
            }
        }
    }
}

/** 把桌面推来的整屏模糊壁纸按悬浮窗在屏幕上的位置裁一块出来铺进液态轮廓里 */
internal fun DrawScope.drawFrostBackdrop(backdrop: IslandBackdrop) {
    val img = backdrop.image
    if (backdrop.screenW <= 0 || backdrop.screenH <= 0 || img.width <= 0 || img.height <= 0) return
    val winW = size.width
    val winH = size.height
    if (winW <= 0f || winH <= 0f) return
    // 悬浮窗 Gravity.CENTER_HORIZONTAL，宽度由目标胶囊宽度决定；左上角在屏幕内的位置
    val winLeft = (backdrop.screenW - winW) / 2f
    val winTop = 0f
    val sx = img.width / backdrop.screenW.toFloat()
    val sy = img.height / backdrop.screenH.toFloat()
    val srcL = floor(winLeft * sx).toInt().coerceIn(0, img.width - 1)
    val srcT = floor(winTop * sy).toInt().coerceIn(0, img.height - 1)
    val srcR = ceil((winLeft + winW) * sx).toInt().coerceIn(srcL + 1, img.width)
    val srcB = ceil((winTop + winH) * sy).toInt().coerceIn(srcT + 1, img.height)
    drawImage(
        image = img,
        srcOffset = IntOffset(srcL, srcT),
        srcSize = IntSize(srcR - srcL, srcB - srcT),
        dstOffset = IntOffset(0, 0),
        dstSize = IntSize(
            winW.roundToInt().coerceAtLeast(1),
            winH.roundToInt().coerceAtLeast(1)
        ),
        filterQuality = FilterQuality.Low
    )
}

/** 插件 v3 常驻胶囊位：来源图标 + 标题 + 值，点击直达插件；多插件轮播时带一个小圆点提示 */
@Composable
internal fun PinnedSlotChip(
    skin: IslandPalette,
    pinned: IslandPluginPinned,
    reservedWidth: Dp = Dp.Unspecified,
    onClick: () -> Unit
) {
    // 视觉仍是 24dp 小胶囊，点击区域纵向铺满胶囊高度，避免 9 寸屏上必须点得很准
    // 收起媒体态传入固定槽位宽度：轮播切换/数值变长时只让胶囊自身平滑伸缩，不挤压歌词区域
    val slotModifier = if (reservedWidth != Dp.Unspecified) Modifier.width(reservedWidth) else Modifier
    val vehicleMetric = IslandVehicleSummary.metricFor(pinned.cardKey)
    val trafficDot: Color? = if (pinned.cardKey.endsWith("/traffic")) {
        when {
            pinned.title.contains("红") -> Color(0xFFEF4444)
            pinned.title.contains("绿") -> Color(0xFF22C55E)
            pinned.title.contains("黄") -> Color(0xFFF59E0B)
            pinned.value.contains("严重拥堵") || pinned.value.contains("拥堵") -> Color(0xFFEF4444)
            pinned.value.contains("缓行") -> Color(0xFFF59E0B)
            pinned.value.contains("畅通") -> Color(0xFF22C55E)
            else -> Color(0xFF38BDF8)
        }
    } else null
    Box(
        Modifier.fillMaxHeight().then(slotModifier).clickNoRipple { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(skin.card)
                .animateContentSize(tween(240, easing = FastOutSlowInEasing))
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (vehicleMetric != null) {
                VehicleGlyph(vehicleMetric, skin, 16)
            } else if (trafficDot != null) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(trafficDot))
            } else {
                Icon(Icons.Rounded.Extension, null, tint = skin.readableAccent, modifier = Modifier.size(12.dp))
            }
            if (pinned.badge.isNotBlank()) {
                Spacer(Modifier.width(3.dp))
                Text(
                    pinned.badge.take(4),
                    color = skin.readableAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
            if (vehicleMetric == null && pinned.title.isNotBlank()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    pinned.title,
                    color = skin.text2,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 44.dp)
                )
            }
            if (pinned.value.isNotBlank()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    pinned.value,
                    color = skin.text,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 58.dp)
                )
            }
        }
    }
}
