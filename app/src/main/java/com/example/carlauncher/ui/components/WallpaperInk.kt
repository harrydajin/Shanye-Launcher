package com.example.carlauncher.ui.components

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect

/** 使用桌面现成的低分辨率磨砂帧，避免截屏、拷贝原壁纸或逐帧触发界面重组。 */
@Composable
internal fun wallpaperInk(region: Rect?, fallback: Color): Color {
    var white by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(region) {
        if (region == null || region.isEmpty) {
            white = null
            return@LaunchedEffect
        }
        snapshotFlow { FrostedBackdrop.frame.value to FrostedBackdrop.dark.value }.collect { (frame, night) ->
            val bitmap = frame?.let { if (night > .5f) it.night ?: it.base else it.base ?: it.night }
            if (bitmap == null) {
                white = null
            } else {
                val y = runCatching {
                    val b = bitmap.asAndroidBitmap()
                    var sum = 0f
                    for (row in 0..2) for (col in 0..6) {
                        val x = (region.left + region.width * (col + .5f) / 7) * b.width
                        val y = (region.top + region.height * (row + .5f) / 3) * b.height
                        val pixel = b.getPixel(x.toInt().coerceIn(0, b.width - 1), y.toInt().coerceIn(0, b.height - 1))
                        sum += WallpaperContrast.luma(pixel)
                    }
                    sum / 21f
                }.getOrNull()
                if (y != null) {
                    val adjusted = when (frame.overlay) {
                        FrostedOverlay.USER -> y * (.82f - .18f * night)
                        FrostedOverlay.THEME -> y * (.9f - .06f * night) + 25f * (1f - night)
                        FrostedOverlay.BUILTIN -> y * (.9f - .16f * night)
                        FrostedOverlay.NONE -> y
                    }
                    white = WallpaperContrast.whiteInk(adjusted, white)
                }
            }
            delay(480)
        }
    }
    return when (white) {
        true -> Color(0xFFF9FCFF)
        false -> Color(0xFF101820)
        null -> fallback
    }
}
