package com.example.carlauncher.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 当前主题（含色板 + 形状 + 菜单栏 + 背景参数）。
 *
 * 页面里取样式只有两条入口：
 *   - `LocalTokens.current`   —— 只关心颜色时用它（老代码都是这么写的）
 *   - `LocalTheme.current`    —— 需要圆角/栏高/动效/背景构成时用它
 *
 * 两者由同一个 CarTheme 提供，永远指向同一套主题的同一半（日/夜）。
 */
val LocalTheme = staticCompositionLocalOf<AppTheme> { AppThemes.first() }

/** 语义化别名，读起来更像"取主题规格" */
@Composable
fun themeSpec(): AppTheme = LocalTheme.current
