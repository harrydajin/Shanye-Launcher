package com.example.carlauncher.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.ui.anim.Motion
import com.example.carlauncher.ui.anim.PressableBox

enum class DockTab(val icon: ImageVector) {
    NAV(Icons.Rounded.Navigation),
    MUSIC(Icons.Rounded.MusicNote),
    APPS(Icons.Rounded.Apps),
    SETTINGS(Icons.Rounded.Settings),
    /** 分屏：跳出选择器，把某个应用放到右半边 */ 
    SPLIT(Icons.Rounded.VerticalSplit)
}

/**
 * 两页共用 Dock：高 84dp，图标 30dp，可点区 58dp。
 * 720p 车机上 24dp 的线性图标显得过细，放大到 30dp 才像"实体按键"
 * 而不是"玻璃上的贴纸"。每个图标都带按下反馈（80ms 缩放）。
 *
 * 分屏时本应用只剩半屏，五个键按全屏间距会挤出去，所以紧凑版把
 * 间距和点区一起收窄，保证单手盲按的小目标还在。
 */
@Composable
fun Dock(
    selected: DockTab,
    onSelect: (DockTab) -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val t = LocalTokens.current
    val gap = if (compact) 10.dp else 26.dp
    val hit = if (compact) 54.dp else 64.dp
    val iconSize = if (compact) 30.dp else 36.dp
    val barHeight = if (compact) 72.dp else 90.dp

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight),
        horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DockTab.entries.forEach { tab ->
            val isOn = tab == selected

            val tint by animateColorAsState(
                targetValue = if (isOn) t.accent else t.textTertiary,
                animationSpec = tween(Motion.TAP_MS, easing = Motion.EaseOut),
                label = "dockTint"
            )
            val bg by animateColorAsState(
                targetValue = if (isOn) t.accentSoft else Color.Transparent,
                animationSpec = tween(Motion.TAP_MS, easing = Motion.EaseOut),
                label = "dockBg"
            )
            // 选中指示条。车机上图标整行扫过去，"哪一格是当前页"必须一眼分辨，
            // 只靠一层很淡的底色（accentSoft 才 10% 透明度）根本看不出来。
            val barW by animateDpAsState(
                targetValue = if (isOn) 20.dp else 0.dp,
                animationSpec = tween(Motion.TAP_MS, easing = Motion.EaseOut),
                label = "dockBar"
            )

            PressableBox(
                onClick = { onSelect(tab) },
                modifier = Modifier
                    .size(hit)
                    .clip(RoundedCornerShape(16.dp))
                    .background(bg)
            ) {
                Box(Modifier.size(hit), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.name,
                        tint = tint,
                        modifier = Modifier.size(iconSize)
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 9.dp)
                        .width(barW)
                        .height(3.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(t.accent)
                )
            }
        }
    }
}
