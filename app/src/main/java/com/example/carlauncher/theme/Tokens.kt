package com.example.carlauncher.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/**
 * 全屏唯一彩色 = accent。两套色板只改明度与强调色的深浅，色相保持不变。
 */
data class Tokens(
    val bg: Color,
    val surface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val accentSoft: Color,
    val hairline: Color,
    /** 渐变的下半段。纯色底在 1280 宽的大屏上很平，同色系压两档就有层次了 */
    val bg2: Color = bg,
    val surface2: Color = surface,
    /** 强调色底上的文字/图标色（按强调色亮度自动取深/浅） */
    val onAccent: Color = Color.White,
    /** 模态遮罩 / 压暗层的统一底色 */
    val scrim: Color = Color(0xFF000000).copy(alpha = 0.55f),
    /** 语义状态色：按底色明暗派生并保证 3:1 可读 */
    val success: Color = Color(0xFF1F8F57),
    val warning: Color = Color(0xFF9A6700),
    val danger: Color = Color(0xFFC7354B),
)

/** 页面底：自上而下由 bg 过渡到 bg2 */
fun Tokens.bgBrush(): Brush = Brush.verticalGradient(listOf(bg, bg2, bg))

/**
 * 顶栏 / 底栏：用的就是卡片那层面（surface → surface2），只是带一点透明度。
 *
 * 以前这两条是 `bg` 单色压一层，跟卡片完全不是一个色系 —— 用户看出来的
 * "状态栏和菜单栏跟卡片不匹配"就是这个。两张栏现在只是"同一块面"的最上/最下一层：
 * 顶栏自上而下 surface → surface2，底栏反着来，视觉上都朝屏幕中间收。
 */
fun Tokens.topBarBrush(a: Float): Brush = Brush.verticalGradient(
    listOf(surface.copy(alpha = a), surface2.copy(alpha = a))
)

fun Tokens.bottomBarBrush(a: Float): Brush = Brush.verticalGradient(
    listOf(surface2.copy(alpha = a), surface.copy(alpha = a))
)

/** 卡片面：surface → surface2 的极轻渐变，别做成彩色玻璃 */
fun Tokens.surfaceBrush(): Brush = Brush.linearGradient(listOf(surface, surface2))

/** 白天：浅灰底，强调色必须加深，否则浅底上发飘 */
val DayTokens = Tokens(
    bg = Color(0xFFE8ECEF),
    surface = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF101418),
    textSecondary = Color(0xFF5A6470),
    textTertiary = Color(0xFF8A94A0),
    accent = Color(0xFF0E9F6E),
    accentSoft = Color(0x1A0E9F6E),
    hairline = Color(0x14000000),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF1F8F57),
    warning = Color(0xFF9A6700),
    danger = Color(0xFFC7354B),
)

/** 夜间：近黑底，强调色提亮 */
val NightTokens = Tokens(
    bg = Color(0xFF070A0E),
    surface = Color(0xFF161D26),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF9AA6B4),
    textTertiary = Color(0xFF5F6B7A),
    accent = Color(0xFF35D0A5),
    accentSoft = Color(0x2635D0A5),
    hairline = Color(0x14FFFFFF),
    onAccent = Color(0xFF08120E),
    success = Color(0xFF3DD68C),
    warning = Color(0xFFFFD166),
    danger = Color(0xFFFF6B7A),
)

/**
 * 按 darkness 在 0..1 之间线性插值。
 * t=0 全白天，t=1 全夜间，中间是黄昏/清晨的过渡态。
 */
fun lerpTokens(t: Float): Tokens {
    val f = t.coerceIn(0f, 1f)
    return Tokens(
        bg = lerp(DayTokens.bg, NightTokens.bg, f),
        surface = lerp(DayTokens.surface, NightTokens.surface, f),
        textPrimary = lerp(DayTokens.textPrimary, NightTokens.textPrimary, f),
        textSecondary = lerp(DayTokens.textSecondary, NightTokens.textSecondary, f),
        textTertiary = lerp(DayTokens.textTertiary, NightTokens.textTertiary, f),
        accent = lerp(DayTokens.accent, NightTokens.accent, f),
        accentSoft = lerp(DayTokens.accentSoft, NightTokens.accentSoft, f),
        hairline = lerp(DayTokens.hairline, NightTokens.hairline, f),
        onAccent = lerp(DayTokens.onAccent, NightTokens.onAccent, f),
        scrim = lerp(DayTokens.scrim, NightTokens.scrim, f),
        success = lerp(DayTokens.success, NightTokens.success, f),
        warning = lerp(DayTokens.warning, NightTokens.warning, f),
        danger = lerp(DayTokens.danger, NightTokens.danger, f),
    )
}

val LocalTokens = staticCompositionLocalOf { NightTokens }

/**
 * 换板进度：0 = 白天的定版色板，1 = 夜间的，中间是过渡帧。
 *
 * 令牌（Tokens）本身已经按这个值插过了，问题是"明暗二选一"的那些硬编码色
 * 还在用 `t.bg.luminance() > 0.5f` 判断 —— 底色插到一半刚好跨过 0.5，
 * 那一帧整条底栏、每枚图标的白/黑底托同时跳一次，看着就是"别的都在渐变、
 * 只有图标啪一下翻面"。所以这里把同一个进度给出来，凡是这种二选一都走
 * [dayNight]，和卡片踩同一条曲线。
 */
val LocalNightFade = staticCompositionLocalOf { 0f }

/** 昼夜二选一的颜色：按换板进度从 [day] 插到 [night] */
@Composable
fun dayNight(day: Color, night: Color): Color =
    lerp(day, night, LocalNightFade.current.coerceIn(0f, 1f))

/** 昼夜二选一的标量（透明度、强度这类），和 [dayNight] 同一份进度 */
@Composable
fun dayNight(day: Float, night: Float): Float {
    val f = LocalNightFade.current.coerceIn(0f, 1f)
    return day + (night - day) * f
}

/**
 * 两套定版色板之间的插值，只用于换板那 300ms 的过渡帧。
 *
 * 和 [lerpTokens] 的区别：那个是从写死的 Day/Night 常量插，这个是拿当前主题
 * 实际的两组色板插 —— 换 UI 主题、换颜色主题时也能正确过渡。
 *
 * 中间灰只存在不到两百毫秒，是"渐变"；以前那个长达两小时的中间态才是要躲开的东西。
 */
fun lerpTokens(a: Tokens, b: Tokens, t: Float): Tokens {
    val f = t.coerceIn(0f, 1f)
    return Tokens(
        bg = lerp(a.bg, b.bg, f),
        surface = lerp(a.surface, b.surface, f),
        textPrimary = lerp(a.textPrimary, b.textPrimary, f),
        textSecondary = lerp(a.textSecondary, b.textSecondary, f),
        textTertiary = lerp(a.textTertiary, b.textTertiary, f),
        accent = lerp(a.accent, b.accent, f),
        accentSoft = lerp(a.accentSoft, b.accentSoft, f),
        hairline = lerp(a.hairline, b.hairline, f),
        bg2 = lerp(a.bg2, b.bg2, f),
        surface2 = lerp(a.surface2, b.surface2, f),
        onAccent = lerp(a.onAccent, b.onAccent, f),
        scrim = lerp(a.scrim, b.scrim, f),
        success = lerp(a.success, b.success, f),
        warning = lerp(a.warning, b.warning, f),
        danger = lerp(a.danger, b.danger, f),
    )
}

/**
 * 按主题的背景参数出渐变：所有页面统一用它，主题换背景构成时
 * 页面代码不用改。
 */
fun Tokens.bgBrush(bd: BackdropTokens): Brush {
    if (!bd.gradient) return SolidColor(bg)
    val mid = (0.5f * bd.midWeight + 0.25f).coerceIn(0.05f, 0.95f)
    return Brush.verticalGradient(0f to bg, mid to bg2, 1f to bg)
}

/**
 * 卡面。
 *
 * 默认是 surface→surface2 的上下渐变（内置五套都靠它出"同色系"质感）；
 * 主题把 [BackdropTokens.cardFlat] 打开就退回单色 rgba —— home-v3 那种
 * "半透明玻璃片"要的就是单色，渐变反而显脏。
 */
fun Tokens.cardBrush(bd: BackdropTokens): Brush =
    if (bd.cardFlat) SolidColor(surface) else surfaceBrush()

/** 当前明暗该用哪一组实景色：没给就按色板派生一组 */
fun Tokens.skyColors(bd: BackdropTokens): SkyColors {
    val light = bg.luminance() > 0.5f
    val explicit = if (light) bd.skyDay else bd.skyNight
    if (explicit != null) return explicit
    // 兜底：天色三段由 bg/bg2 派生，山逐层压深，雾按明暗给
    val far = lerp(bg2, bg, 0.30f)
    return SkyColors(
        top = bg.value.toLong(), mid = bg2.value.toLong(), bottom = bg.value.toLong(),
        hillFar = far.value.toLong(),
        hillMid = lerp(bg2, bg, 0.46f).value.toLong(),
        hillNear = lerp(bg2, bg, 0.62f).value.toLong(),
        hillNearest = lerp(bg2, bg, 0.78f).value.toLong(),
        mist = if (light) 0x9EFFFFFF else 0x295A8CB4
    )
}
