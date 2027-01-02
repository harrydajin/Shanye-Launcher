package com.example.carlauncher.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.carlauncher.theme.ThemePrefs
import com.example.carshared.DesktopWallpaperContract

/**
 * 山野壁纸里点「使用」切换场景后，桌面按来源选择系统动态壁纸、桌面直放或栖湖静态背景。
 *
 * 在设置外观里点「恢复默认背景」会把桌面的动态壁纸开关关掉，但系统的动态壁纸
 * 组件仍然是山野壁纸。用户之后回到山野壁纸里重新使用某个场景时，需要由这里
 * 把桌面侧的开关重新打开，桌面才会重新透明、透出系统动态壁纸。
 */
class LiveWallpaperModeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            DesktopWallpaperContract.ACTION -> {
                if (!isOrderedBroadcast) return
                if (intent.hasExtra("enabled")) {
                    @Suppress("DEPRECATION")
                    val enabled = intent.extras?.get("enabled") as? Boolean ?: return
                    if (!Wallpaper.setDesktopLive(context, enabled)) return
                    if (enabled) syncTheme(context)
                }
                resultCode = android.app.Activity.RESULT_OK
                getResultExtras(true).putBoolean("enabled", Wallpaper.isDesktopLive(context))
            }
            ACTION_LAKE_BACKGROUND -> {
                if (!isOrderedBroadcast) return
                if (intent.hasExtra("enabled") &&
                    !Wallpaper.setLakeStill(context, intent.getBooleanExtra("enabled", false))) return
                resultCode = android.app.Activity.RESULT_OK
                getResultExtras(true).putBoolean("enabled", Wallpaper.lakeStill(context))
            }
            ACTION_ENABLE_LIVE -> {
                Wallpaper.setSystemLive(context)
                syncTheme(context)
            }
            ACTION_DISABLE_LIVE -> {
                // 只关动态壁纸透传，保留用户设置的静态日/夜壁纸
                Wallpaper.clearSystemLive(context)
            }
        }
    }

    private fun syncTheme(context: Context) {
        runCatching {
            SystemLiveWallpaper.pushOwnThemeMode(context, ThemePrefs.getMode(context).name,
                com.example.carlauncher.theme.isNightNow(context))
        }
    }

    companion object {
        const val ACTION_LAKE_BACKGROUND = "com.example.carlauncher.action.LAKE_BACKGROUND"
        const val ACTION_ENABLE_LIVE = "com.example.carlauncher.action.ENABLE_SYSTEM_LIVE"
        const val ACTION_DISABLE_LIVE = "com.example.carlauncher.action.DISABLE_SYSTEM_LIVE"
    }
}
