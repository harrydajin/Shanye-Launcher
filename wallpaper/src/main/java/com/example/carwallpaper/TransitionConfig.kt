package com.example.carwallpaper

import android.content.Context

/**
 * 壁纸时间过渡的行为开关。
 *
 * [autoMultiStage] 开启时，大幅日夜切换会先探测时间轴中点是否存在独立中间相
 * （如黄昏），有则分两段快进过渡；关闭时不再探测，始终整段交叉淡化到目标状态。
 */
object TransitionConfig {
    private const val PREFS = "wallpaper_scene"
    private const val KEY_AUTO_MULTI_STAGE = "auto_multi_stage_transition"
    const val DEFAULT_AUTO_MULTI_STAGE = true

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun autoMultiStage(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_AUTO_MULTI_STAGE, DEFAULT_AUTO_MULTI_STAGE)

    fun setAutoMultiStage(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_MULTI_STAGE, enabled).apply()
    }
}