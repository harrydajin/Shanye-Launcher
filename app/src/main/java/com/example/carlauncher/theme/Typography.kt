package com.example.carlauncher.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.example.carlauncher.BuildConfig

/** 经典桌面沿用原来的 MiSans 可变字体及四档字重，缺字由 Android 回退。 */
val AppFont: FontFamily = if (BuildConfig.MISANS_FONT != 0) {
    FontFamily(
        Font(BuildConfig.MISANS_FONT, FontWeight.Normal),
        Font(BuildConfig.MISANS_FONT, FontWeight.Medium),
        Font(BuildConfig.MISANS_FONT, FontWeight.SemiBold),
        Font(BuildConfig.MISANS_FONT, FontWeight.Bold),
    )
} else FontFamily.SansSerif
