package com.shanoye.island

import androidx.compose.ui.graphics.ImageBitmap

/** 桌面推来的整屏壁纸磨砂底图（已按桌面卡片同款叠好夜色、veil 与玻璃色调） */
data class IslandBackdrop(
    val image: ImageBitmap,
    val screenW: Int,
    val screenH: Int
)