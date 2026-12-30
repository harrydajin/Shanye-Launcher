package com.example.carlauncher.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.RoundaboutRight
import androidx.compose.material.icons.rounded.Straight
import androidx.compose.material.icons.rounded.TurnLeft
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material.icons.rounded.TurnSharpLeft
import androidx.compose.material.icons.rounded.TurnSharpRight
import androidx.compose.material.icons.rounded.TurnSlightLeft
import androidx.compose.material.icons.rounded.TurnSlightRight
import androidx.compose.material.icons.rounded.UTurnLeft
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 高德车机版 10001 广播里的 ICON 编码 -> Material 箭头。
 *
 * 编码含义按高德导航那套常用值来，其中 3=右转是在实车上对着高德画面
 * 核对过的（10001 报 ICON=3 时高德显示的就是右转进望洛路）。
 * 其它值先按同一套顺序走，遇到对不上的版本，改这一个 when 就行。
 * 认不出的编码一律给通用导航箭头，绝不猜方向 —— 指错方向比不指更糟。
 */
fun turnIconOf(code: Int): ImageVector? = when (code) {
    1 -> Icons.Rounded.Straight
    2 -> Icons.Rounded.TurnLeft
    3 -> Icons.Rounded.TurnRight
    4 -> Icons.Rounded.TurnSlightLeft
    5 -> Icons.Rounded.TurnSlightRight
    6 -> Icons.Rounded.TurnSharpLeft
    7 -> Icons.Rounded.TurnSharpRight
    8 -> Icons.Rounded.UTurnLeft
    9 -> Icons.Rounded.Flag
    10 -> Icons.Rounded.RoundaboutRight
    else -> null
}

@Composable
fun TurnArrow(
    code: Int,
    size: Dp,
    tint: Color,
    bg: Color,
) {
    val icon = turnIconOf(code) ?: Icons.Rounded.Navigation
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size / 3.2f))
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = "转向",
            tint = tint,
            modifier = Modifier.size(size * 0.62f)
        )
    }
}

/** 到下一个路口的距离：不到 1 公里说"米"，否则说"公里" */
fun turnDistanceText(meters: Int): String = when {
    meters < 0 -> ""
    meters < 1000 -> "$meters 米"
    else -> {
        val km = meters / 1000.0
        if (km >= 10) String.format("%.0f 公里", km) else String.format("%.1f 公里", km)
    }
}

@Suppress("unused")
private val previewDp = 1.dp
