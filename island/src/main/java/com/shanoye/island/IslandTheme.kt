package com.shanoye.island

import com.shanoye.uikit.panelAccent
import com.shanoye.uikit.panelInk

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

internal const val VOICE_PKG = "com.shanoye.voice"

/** 液态胶囊几何：与 PC 端 Wisland 的 shape.py 对齐 —— 顶部贴边、两侧外扩 fillet、内凹收腰、底部圆角 */
internal const val FILLET_DP = 13f
internal const val SIDE_MARGIN_DP = 8f
internal const val SHADOW_BOTTOM_DP = 10f
internal const val BEZIER_K = 0.5523f
/** 展开态半透明玻璃额外垫底的强度：避免大面板直接透出桌面时钟、文字和亮部壁纸。 */
internal const val EXPANDED_GLASS_BACKING_ALPHA = 0.98f

internal const val THEME_DESKTOP = "desktop"
internal const val THEME_LIGHT = "light"
internal const val THEME_DARK = "dark"
internal const val THEME_ROUGE = "rouge"
internal const val THEME_SKY = "sky"
internal const val THEME_CAR = "car"

/** 当前生效的触控目标下限（dp）：按缩放反向补偿，9 寸/小分辨率缩放后仍保持 ≥44dp 可点 */
internal val LocalTouchDp = staticCompositionLocalOf { 44.dp }

internal enum class IslandMode { IDLE, MEDIA, ACTIVITY, NAV, PET, EDGE }

internal enum class IslandTab(val key: String, val label: String) {
    OVERVIEW("overview", "概览"),
    MEDIA("media", "媒体"),
    PLUGINS("plugins", "组件"),
    CONTROL("control", "控制")
}

internal fun tabIcon(tab: IslandTab): ImageVector = when (tab) {
    IslandTab.OVERVIEW -> Icons.Rounded.Home
    IslandTab.MEDIA -> Icons.Rounded.MusicNote
    IslandTab.PLUGINS -> Icons.Rounded.Extension
    IslandTab.CONTROL -> Icons.Rounded.Tune
}

internal fun tabFromKey(key: String): IslandTab =
    IslandTab.values().firstOrNull { it.key == key } ?: IslandTab.OVERVIEW

internal fun tabListFromPrefs(ctx: Context): List<IslandTab> =
    Prefs.visibleTabs(ctx).map { tabFromKey(it) }.distinct().ifEmpty { listOf(IslandTab.OVERVIEW) }

/** 色板取自 PC 端 theme.py 的 dark / light 毛玻璃主题 */
internal data class IslandPalette(
    val dark: Boolean,
    val glassTop: Color,
    val glassBottom: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val accent: Color,
    val onAccent: Color,
    val card: Color,
    val hover: Color,
    val pill: Color,
    val pillFg: Color,
    val track: Color,
    val rimTop: Color,
    val rimBottom: Color,
    val outline: Color
) {
    // 大面积填充仍用桌面原色，小字、指示和高亮控件使用相同色相的前景色。
    val readableAccent = panelAccent(accent, dark)
    val controlInk = panelInk(dark)
}

internal fun darkBase(): IslandPalette = IslandPalette(
    dark = true,
    glassTop = Color(0xD61E2028),
    glassBottom = Color(0xC214161C),
    text = Color(0xFFFFFFFF),
    text2 = Color(0xA8FFFFFF),
    text3 = Color(0x73FFFFFF),
    accent = Color(0xFF3B82F6),
    onAccent = Color(0xFFFFFFFF),
    card = Color(0x1AFFFFFF),
    hover = Color(0x1EFFFFFF),
    pill = Color(0x34FFFFFF),
    pillFg = Color(0xFFFFFFFF),
    track = Color(0x22FFFFFF),
    rimTop = Color(0x3CFFFFFF),
    rimBottom = Color(0x0EFFFFFF),
    outline = Color(0x46000000)
)

internal fun lightBase(): IslandPalette = IslandPalette(
    dark = false,
    glassTop = Color(0xD9F2F4F9),
    glassBottom = Color(0xC7E7EBF2),
    text = Color(0xFF101218),
    text2 = Color(0xBD101218),
    text3 = Color(0x8F101218),
    accent = Color(0xFF2F6FE0),
    onAccent = Color(0xFFFFFFFF),
    card = Color(0x96FFFFFF),
    hover = Color(0x0E000000),
    pill = Color(0xFAFFFFFF),
    pillFg = Color(0xFF101218),
    track = Color(0x1E000000),
    rimTop = Color(0xC8FFFFFF),
    rimBottom = Color(0x3CFFFFFF),
    outline = Color(0x28000000)
)

internal fun onAccentFor(accent: Color): Color =
    if (accent.luminance() > 0.56f) Color(0xFF0C1018) else Color.White

internal fun tuneAccent(accent: Color, darkBg: Boolean): Color =
    if (darkBg && accent.luminance() < 0.34f) lerp(accent, Color.White, 0.34f) else accent

/**
 * 主题配色：
 *  - desktop 跟随桌面主题的强调色与日夜状态；
 *  - light / dark 为 PC 端浅色 / 深色玻璃；
 *  - rouge 胭脂撞色、sky 晴空渐变取自 PC 主题色板；
 *  - 壁纸磨砂模式下玻璃始终是深色底图，只让强调色跟随所选主题。
 */
internal fun paletteFor(
    mode: String,
    night: Boolean,
    desktopAccent: Long?,
    frost: Boolean,
    desktopOnAccent: Long? = null
): IslandPalette {
    val desktopColor = desktopAccent?.let { Color(it.toInt()) }
    val desktopIconColor = desktopOnAccent?.let { Color(it.toInt()) }
    val kind = when (mode) {
        THEME_LIGHT, THEME_DARK, THEME_ROUGE, THEME_SKY, THEME_CAR -> mode
        else -> if (night) THEME_DARK else THEME_LIGHT
    }
    var base = when (kind) {
        // 车机强光挡位：高对比深底 + 琥珀强调色 + 更实的内容底与高亮描边，强光/白天也一眼可读
        THEME_CAR -> darkBase().copy(
            glassTop = Color(0xF20A1018),
            glassBottom = Color(0xEB05080D),
            text = Color(0xFFFFFFFF),
            text2 = Color(0xE0FFFFFF),
            text3 = Color(0xB3FFFFFF),
            accent = Color(0xFFFFB020),
            onAccent = Color(0xFF141006),
            card = Color(0x2EFFFFFF),
            hover = Color(0x3DFFB020),
            pill = Color(0xE6FFB020),
            pillFg = Color(0xFF141006),
            track = Color(0x38FFFFFF),
            rimTop = Color(0xA6FFD27A),
            rimBottom = Color(0x33FFB020),
            outline = Color(0xCC000000)
        )
        THEME_ROUGE -> darkBase().copy(
            glassTop = Color(0xE61A0A12),
            glassBottom = Color(0xCC0E0509),
            text = Color(0xFFFFFFFF),
            text2 = Color(0xB3FFFFFF),
            text3 = Color(0x80FFFFFF),
            accent = Color(0xFFFF7CA2),
            onAccent = Color(0xFF1A0A10),
            card = Color(0x22FFFFFF),
            hover = Color(0x30FF9CB8),
            pill = Color(0xEBFF7CA2),
            pillFg = Color(0xFF1A0A10),
            track = Color(0x33FFFFFF),
            rimTop = Color(0xB3FFA8C2),
            rimBottom = Color(0x1FFF7CA2),
            outline = Color(0x66000000)
        )
        THEME_SKY -> lightBase().copy(
            glassTop = Color(0xD732ABFD),
            glassBottom = Color(0xE6F7EFE1),
            text = Color(0xFF0C2038),
            text2 = Color(0xC70C2038),
            text3 = Color(0x990C2038),
            accent = Color(0xFF1667C9),
            onAccent = Color(0xFFFFFFFF),
            card = Color(0x69FFFFFF),
            hover = Color(0x78FFFFFF),
            pill = Color(0xBEFFFFFF),
            pillFg = Color(0xFF0C2038),
            track = Color(0x220C2038),
            rimTop = Color(0xD2FFFFFF),
            rimBottom = Color(0x46FFFFFF),
            outline = Color(0x3C0C2038)
        )
        THEME_DARK -> darkBase()
        else -> lightBase()
    }
    if (frost) {
        base = base.copy(
            dark = true,
            text = Color(0xFFF2F5F9),
            text2 = Color(0xCCFFFFFF),
            text3 = Color(0x99FFFFFF),
            glassTop = Color(0xE6101B27),
            glassBottom = Color(0xD904080E),
            card = Color(0x1AFFFFFF),
            hover = Color(0x24FFFFFF),
            pill = Color(0x34FFFFFF),
            pillFg = Color(0xFFFFFFFF),
            track = Color(0x22FFFFFF),
            rimTop = Color(0x42FFFFFF),
            rimBottom = Color(0x12FFFFFF),
            outline = Color(0x66000000)
        )
    }
    // 统一规则：强调色只由主题决定，明暗/磨砂挡位不再覆盖强调色。
    // 「跟随桌面」以及浅色/深色挡位都直接使用桌面当前颜色主题的强调色（含 onAccent）；
    // 胭脂 / 晴空 / 车机强光是独立配色，使用自己的强调色。
    val themedAccent = when (mode) {
        THEME_ROUGE -> Color(0xFFFF7CA2)
        THEME_SKY -> Color(0xFF1667C9)
        THEME_CAR -> Color(0xFFFFB020)
        else -> null
    }
    val accent = when {
        themedAccent != null -> tuneAccent(themedAccent, base.dark)
        desktopColor != null -> desktopColor
        else -> tuneAccent(base.accent, base.dark)
    }
    val onAccent = when {
        themedAccent != null -> onAccentFor(accent)
        desktopColor != null -> desktopIconColor ?: onAccentFor(desktopColor)
        else -> onAccentFor(accent)
    }
    return base.copy(accent = accent, onAccent = onAccent)
}

internal fun activityPriority(a: IslandActivity): Int = when {
    a.key == "nav" -> 100
    a.isVoice || a.pkg == VOICE_PKG -> 80
    a.key.contains("media", true) || a.pkg.contains("music", true) -> 60
    a.key.startsWith("hud:") -> 70
    else -> 40
}

internal fun weatherRes(code: Int?): Int = when (code ?: -1) {
    0, 1 -> R.drawable.ic_sun
    2, 3, 45, 48 -> R.drawable.ic_cloud
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82, 95, 96, 99 -> R.drawable.ic_cloud_rain
    71, 73, 75, 77, 85, 86 -> R.drawable.ic_snow
    else -> R.drawable.ic_cloud
}
