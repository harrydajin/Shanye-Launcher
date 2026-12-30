package com.example.carlauncher.data

/** 应用页和桌面设置使用同一份图标边长，单位为 dp。 */
internal object AppIconSize {
    const val DEFAULT = 56
    val stops = listOf(44, 50, DEFAULT, 60, 66, 72, 80)
    val defaultIndex = stops.indexOf(DEFAULT)

    // 旧版保存的任意 dp 值只在读取时就近吸附。拖动用档位序号，刻度等距。
    fun normalized(dp: Float): Int = stops.minBy { kotlin.math.abs(it - dp) }

    data class Header(
        val inline: Boolean, val title: Boolean, val shortLabels: Boolean,
        val iconOnlyEdit: Boolean, val searchWidth: Float
    )

    // 按应用面板实际可用 dp 分配空间。先缩短次要标签，再缩短搜索框，仍不足时滑条独占一行。
    fun header(width: Float, fontScale: Float, grouped: Boolean, hasHidden: Boolean): Header {
        val reserve = (if (hasHidden) 84f else 0f) + (fontScale - 1.3f).coerceAtLeast(0f) * 310f
        val available = width - reserve + if (grouped) 0f else 45f
        val inline = available >= 700f
        val short = inline && available < 830f
        val iconOnly = available < 980f
        val title = available >= (if (grouped) 1170f else 1100f)
        val search = when {
            !inline -> (width * .30f).coerceIn(112f, 220f)
            short -> (available - 565f).coerceIn(132f, 200f)
            iconOnly -> (available - 675f).coerceIn(150f, 235f)
            else -> (available - (if (title) 920f else 765f)).coerceIn(170f, 280f)
        }
        return Header(inline, title, short, iconOnly, search)
    }

    // 固定列数放不下时仅减少当前显示的列数，缩小图标或加宽窗口后恢复原选择。
    // 分类卡片最少占两列，均摊边距、列间距和图标外框需 22 dp。
    fun maxColumns(width: Float, icon: Int, grouped: Boolean): Int {
        val available = if (grouped) width - 18f else width - 8f
        val slot = icon + if (grouped) 22 else 18
        return minOf((width / 86f).toInt(), (available / slot).toInt()).coerceAtLeast(1)
    }
}
