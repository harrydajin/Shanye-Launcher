package com.example.carshared

/**
 * 昼夜过渡统一配置：桌面与山野壁纸共用同一份时长。
 *
 * 覆盖壁纸调色、双壁纸交叉淡化、Mt.Fuji 分层淡入，以及桌面色板 / 图标 / 卡片 / 磨砂。
 * 日→夜与夜→日两个方向都只读取这一个值，不再为不同元素维护各自的时长。
 */
object DayNightTransition {
    /** 全部昼夜过渡的时长（毫秒） */
    const val DURATION_MS: Long = 1500L
}