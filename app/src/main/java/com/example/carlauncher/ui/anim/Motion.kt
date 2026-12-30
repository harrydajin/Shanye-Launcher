package com.example.carlauncher.ui.anim

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import com.example.carshared.DayNightTransition

/**
 * 车机动画规格统一收口。
 *
 * 铁律：车机动画不是"好看"，是"不打断"。
 * 手机上 300ms 叫优雅，车机上超过 200ms 就叫卡。
 */
object Motion {

    // ---- 时长（毫秒）----
    const val PRESS_MS = 80        // 按下反馈：必须极短，超过 100ms 就觉得迟钝
    const val TAP_MS = 150         // Dock 选中
    const val TRANSTION_MS = 200   // 页面转场：车机上限
    const val NUMBER_MS = 250      // 数字变化
    const val PROGRESS_MS = 500    // 进度条追值
    const val BOOT_MS = 800        // 冷启动渐显：全程只播一次
    /** 昼夜切换：壁纸、色板、图标、卡片、磨砂全部共用共享配置里的同一个时长 */
    val DAY_NIGHT_MS = DayNightTransition.DURATION_MS.toInt()

    // ---- 位移量（dp）----
    const val PAGE_SHIFT_DP = 8f   // 页面转场位移
    const val NUMBER_SHIFT_DP = 4f // 数字上移
    const val BOOT_SHIFT_DP = 12f  // 冷启动上移

    // ---- 按下缩放 ----
    const val PRESS_SCALE = 0.96f

    /**
     * 标准缓动：起步快、收尾稳。
     * 车机上慎用弹跳（Overshoot），会让内容"晃"，余光看着难受。
     */
    val EaseOut: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    val EaseStandard: Easing = FastOutSlowInEasing
    val EaseLinearOut: Easing = LinearOutSlowInEasing
}
