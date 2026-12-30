package com.shanoye.uikit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * 灵动岛和导航浮层共用的前景强调色。只对比度不足时向白或黑混合，
 * 保留桌面 sRGB 色相。小字落在深色卡片或浅色玻璃上，选中背景还会叠色。
 * 在生成色板时计算一次，不在绘制或倒计时回调中计算。
 */
internal fun panelAccent(source: Color, dark: Boolean): Color {
    val seed = source.copy(alpha = 1f)
    fun readable(c: Color) = if (dark) c.luminance() >= .56f else c.luminance() <= .125f
    if (readable(seed)) return seed

    val end = if (dark) 1f else 0f
    var low = 0f
    var high = 1f
    var best = if (dark) Color.White else Color.Black
    repeat(9) {
        val amount = (low + high) * .5f
        val candidate = Color(
            seed.red + (end - seed.red) * amount,
            seed.green + (end - seed.green) * amount,
            seed.blue + (end - seed.blue) * amount
        )
        if (readable(candidate)) {
            high = amount
            best = candidate
        } else low = amount
    }
    return best
}

/** 仅配合 panelAccent 填充的按钮和编号使用。 */
internal fun panelInk(dark: Boolean): Color = if (dark) Color(0xFF10141C) else Color.White
