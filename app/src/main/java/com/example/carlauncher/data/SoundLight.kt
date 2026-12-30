package com.example.carlauncher.data

import android.content.Context
import android.media.AudioManager
import android.view.Window
import android.view.WindowManager

/**
 * 音量与亮度。
 *
 * 车上这两件事的优先级比在手机上高得多 —— 一个嫌吵一个嫌晃眼，
 * 都得能在屏幕上直接拖，而不是去方向盘上摸滚轮。
 *
 * 亮度走的是**窗口亮度**（WindowManager.LayoutParams.screenBrightness），
 * 不需要申请 WRITE_SETTINGS 那个特殊权限，拖了立刻生效。
 * 代价是只作用于本应用窗口；桌面占了 Screen 绝大部分时间，够用。
 */
object SoundLight {

    private const val MIN_BRIGHT = 0.08f

    // ---------------- 音量 ----------------

    private fun am(ctx: Context) = ctx.getSystemService(AudioManager::class.java)

    fun volume(ctx: Context): Float = runCatching {
        val am = am(ctx) ?: return 0.5f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }.getOrDefault(0.5f)

    fun setVolume(ctx: Context, fraction: Float) {
        runCatching {
            val am = am(ctx) ?: return
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val v = (fraction.coerceIn(0f, 1f) * max).toInt().coerceIn(0, max)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
        }
    }

    fun isMuted(ctx: Context): Boolean = runCatching {
        val am = am(ctx) ?: return false
        am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
    }.getOrDefault(false)

    // ---------------- 亮度 ----------------

    /** 读当前窗口亮度；-1 表示跟随系统 */
    fun brightness(window: Window?): Float {
        val v = window?.attributes?.screenBrightness ?: -1f
        return if (v < 0f) 0.6f else v
    }

    fun setBrightness(window: Window?, fraction: Float) {
        window ?: return
        runCatching {
            val lp = window.attributes
            lp.screenBrightness = fraction.coerceIn(MIN_BRIGHT, 1f)
            window.attributes = lp
        }
    }

    /** 交还给系统自动亮度 */
    fun resetBrightness(window: Window?) {
        window ?: return
        runCatching {
            val lp = window.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
        }
    }
}
