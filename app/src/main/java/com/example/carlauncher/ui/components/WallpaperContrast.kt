package com.example.carlauncher.ui.components

internal object WallpaperContrast {
    fun luma(argb: Int) = ((argb ushr 16) and 255) * .2126f +
        ((argb ushr 8) and 255) * .7152f + (argb and 255) * .0722f

    /** 动态壁纸经过明暗临界点时保留原字色，避免来回闪烁。 */
    fun whiteInk(level: Float, previous: Boolean?): Boolean = when {
        level <= 116f -> true
        level >= 148f -> false
        else -> previous ?: (level < 132f)
    }
}
