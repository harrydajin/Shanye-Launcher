package com.example.carlauncher.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 配色体系：所有主题、主题包和壁纸取色共用的一套语义色推导与对比度校正。
 *
 * 输入只有三个色（底色、卡片面、强调色），其余语义色都从这三个色和背景实际亮度派生：
 *   - 文字深浅：按卡片面/底色合成后的实际亮度选择深字或浅字，不再写死"白天用深字"；
 *   - 正文（主/次文字）：对底色/卡面对比度 ≥ 4.5:1；
 *   - 辅助文字、强调色（图标/选中态）和状态色：对比度 ≥ 3:1；
 *   - 强调色上的文字/图标（onAccent）按强调色亮度自动取深或浅；
 *   - 描边、遮罩、强调色淡底、渐变两端一起派生。
 *
 * 达不到门槛的颜色只在原色上做最小幅度调整（保留色相，向白/黑靠），
 * 所以原本已经达标的既有主题颜色不会变。
 */
object ThemePalette {

    /** 正文文字门槛（WCAG AA） */
    const val BODY_CONTRAST = 4.5f
    /** 大字、图标、强调色和辅助文字门槛 */
    const val LARGE_CONTRAST = 3.0f

    private val DarkInk = Color(0xFF101418)
    private val LightInk = Color(0xFFFFFFFF)
    private val DaySecondarySeed = Color(0xFF5A6470)
    private val NightSecondarySeed = Color(0xFF9AA6B4)
    private val DayTertiarySeed = Color(0xFF8A94A0)
    private val NightTertiarySeed = Color(0xFF5F6B7A)
    private val OnAccentDarkSeed = Color(0xFF08120E)
    private val Scrim = Color(0xFF000000).copy(alpha = 0.55f)

    private val DaySuccessSeed = Color(0xFF1F8F57)
    private val DayWarningSeed = Color(0xFF9A6700)
    private val DayDangerSeed = Color(0xFFC7354B)
    private val NightSuccessSeed = Color(0xFF3DD68C)
    private val NightWarningSeed = Color(0xFFFFD166)
    private val NightDangerSeed = Color(0xFFFF6B7A)

    /** sRGB 通道线性化（WCAG 2.x 定义） */
    fun linearize(v: Float): Float {
        val c = v.coerceIn(0f, 1f)
        return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

    /** 相对亮度 0..1，忽略 alpha（调用方传已合成的实色） */
    fun relativeLuminance(color: Color): Float =
        0.2126f * linearize(color.red) + 0.7152f * linearize(color.green) + 0.0722f * linearize(color.blue)

    /** 两色的对比度（1..21） */
    fun contrast(a: Color, b: Color): Float {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }

    /** 半透明卡片面压到底色上的实际颜色 */
    fun flatten(bg: Color, surface: Color): Color {
        val a = surface.alpha.coerceIn(0f, 1f)
        return Color(
            red = bg.red * (1f - a) + surface.red * a,
            green = bg.green * (1f - a) + surface.green * a,
            blue = bg.blue * (1f - a) + surface.blue * a,
            alpha = 1f,
        )
    }

    /** 背景上更适合用浅字（true）还是深字（false） */
    fun prefersLightInk(background: Color): Boolean =
        contrast(LightInk, background) >= contrast(DarkInk, background)

    /**
     * 把 [color] 向 [toward] 线性靠近，直到对所有 [backgrounds] 都达到 [minRatio]。
     * 已经达标时原样返回，不改变既有主题外观。
     */
    fun ensureContrast(
        color: Color,
        backgrounds: List<Color>,
        minRatio: Float,
        toward: Color,
    ): Color {
        if (backgrounds.isEmpty()) return color
        val targets = backgrounds.map { if (it.alpha >= 0.999f) it else it.copy(alpha = 1f) }
        fun ok(c: Color): Boolean = targets.all { contrast(c, it) >= minRatio }
        if (ok(color)) return color
        val end = toward.copy(alpha = color.alpha)
        if (!ok(end)) return end
        var lo = 0f
        var hi = 1f
        repeat(20) {
            val mid = (lo + hi) * 0.5f
            val c = lerp(color, toward, mid).copy(alpha = color.alpha)
            if (ok(c)) hi = mid else lo = mid
        }
        return lerp(color, toward, hi).copy(alpha = color.alpha)
    }

    private fun targetsFor(bg: Color, flatSurface: Color, lightInk: Boolean): List<Color> {
        // 卡片面是文字的主要落点；只有底色和卡片面同一明暗方向时才把底色也算进去，
        // 避免"深底浅卡"这种刻意反差的主题被强行调成同一调子。
        val list = mutableListOf(flatSurface)
        if (prefersLightInk(bg) == lightInk) list += bg
        return list
    }

    private fun readable(
        seed: Color,
        bg: Color,
        flatSurface: Color,
        minRatio: Float,
        lightInk: Boolean,
    ): Color = ensureContrast(
        seed,
        targetsFor(bg, flatSurface, lightInk),
        minRatio,
        if (lightInk) LightInk else Color.Black,
    )

    /** 强调色在卡片面上至少要有 3:1（图标、进度条、选中态要立得住） */
    fun accentOn(accent: Color, flatSurface: Color): Color =
        ensureContrast(
            accent,
            listOf(flatSurface),
            LARGE_CONTRAST,
            if (prefersLightInk(flatSurface)) LightInk else Color.Black,
        )

    /** 播放中的壁纸音乐徽标跟随顶栏前景明暗，用实底隔开动态壁纸，只保留少量主题色。 */
    internal fun musicBadge(barInk: Color, accent: Color): Color =
        flatten(if (prefersLightInk(barInk)) DarkInk else LightInk, accent.copy(alpha = .18f))

    /**
     * 强调色上的文字/图标颜色。
     *
     * 现有界面里强调色按钮/播放键在浅绿、亮蓝上用的是白字或深字，按"白字能否
     * 达到 3:1"判定，既保证可读，又让山野青碧、比亚迪蓝这些既有主题不变。
     */
    fun onAccent(accent: Color): Color {
        val a = accent.copy(alpha = 1f)
        if (contrast(LightInk, a) >= LARGE_CONTRAST) return LightInk
        return ensureContrast(OnAccentDarkSeed, listOf(a), LARGE_CONTRAST, Color.Black)
    }

    /**
     * 从底色 / 卡片面 / 强调色生成一整套语义 token。
     *
     * @param day 只影响默认的卡片透明度；文字深浅、对比度校正一律按实际底色亮度判断。
     */
    fun palette(
        day: Boolean,
        bg: Long,
        surface: Long,
        accent: Long,
        surfaceAlpha: Float = if (day) 0.78f else 0.80f,
    ): Tokens {
        val bgColor = Color(bg)
        val surfaceColor = Color(surface).copy(alpha = surfaceAlpha.coerceIn(0f, 1f))
        val flatSurface = flatten(bgColor, surfaceColor)
        val lightInk = prefersLightInk(flatSurface)
        val accentColor = accentOn(Color(accent), flatSurface)

        val textPrimary = readable(
            if (lightInk) LightInk else DarkInk,
            bgColor, flatSurface, BODY_CONTRAST, lightInk,
        )
        val textSecondary = readable(
            if (lightInk) NightSecondarySeed else DaySecondarySeed,
            bgColor, flatSurface, BODY_CONTRAST, lightInk,
        )
        val textTertiary = readable(
            if (lightInk) NightTertiarySeed else DayTertiarySeed,
            bgColor, flatSurface, LARGE_CONTRAST, lightInk,
        )
        val success = readable(
            if (lightInk) NightSuccessSeed else DaySuccessSeed,
            bgColor, flatSurface, LARGE_CONTRAST, lightInk,
        )
        val warning = readable(
            if (lightInk) NightWarningSeed else DayWarningSeed,
            bgColor, flatSurface, LARGE_CONTRAST, lightInk,
        )
        val danger = readable(
            if (lightInk) NightDangerSeed else DayDangerSeed,
            bgColor, flatSurface, LARGE_CONTRAST, lightInk,
        )

        return Tokens(
            bg = bgColor,
            surface = surfaceColor,
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            textTertiary = textTertiary,
            accent = accentColor,
            accentSoft = accentColor.copy(alpha = if (lightInk) 0.15f else 0.10f),
            hairline = if (lightInk) Color(0x14FFFFFF) else Color(0x14000000),
            bg2 = lerp(bgColor, accentColor, if (lightInk) 0.28f else 0.22f),
            surface2 = lerp(surfaceColor, accentColor, if (lightInk) 0.14f else 0.16f),
            onAccent = onAccent(accentColor),
            scrim = Scrim,
            success = success,
            warning = warning,
            danger = danger,
        )
    }
}