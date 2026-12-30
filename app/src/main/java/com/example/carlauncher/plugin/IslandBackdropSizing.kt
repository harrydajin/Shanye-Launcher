package com.example.carlauncher.plugin

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 整屏磨砂底图的输出尺寸上限：
 * - 1280×720 车机保持原来的四分之一（320×180）；
 * - 高分辨率屏幕不再按四分之一无限放大，最长边不超过 [MAX_SIDE]，总像素不超过 [MAX_PIXELS]。
 */
object IslandBackdropSizing {
    const val MAX_SIDE = 360
    const val MAX_PIXELS = 90_000

    data class Size(val width: Int, val height: Int)

    fun fit(screenW: Int, screenH: Int): Size {
        if (screenW <= 0 || screenH <= 0) return Size(1, 1)
        val maxSideScale = MAX_SIDE.toFloat() / maxOf(screenW, screenH).toFloat()
        val pixelsScale = sqrt(MAX_PIXELS.toFloat() / (screenW.toLong() * screenH.toLong()).toFloat())
        val scale = minOf(0.25f, maxSideScale, pixelsScale).coerceAtLeast(1f / maxOf(screenW, screenH))
        return Size(
            (screenW * scale).roundToInt().coerceAtLeast(1),
            (screenH * scale).roundToInt().coerceAtLeast(1)
        )
    }
}