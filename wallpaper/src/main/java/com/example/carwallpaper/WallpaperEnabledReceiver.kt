package com.example.carwallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 桌面关闭动态壁纸（恢复默认背景、改选静态壁纸等）时，把山野壁纸的「启用壁纸」
 * 开关同步成关闭，避免下次打开 App 还显示为已启用。
 */
class WallpaperEnabledReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_SET_ENABLED || !intent.hasExtra(EXTRA_ENABLED)) return
        DesktopBridge.syncEnabled(context, intent.getBooleanExtra(EXTRA_ENABLED, false),
            intent.getBooleanExtra("direct", false))
    }

    companion object {
        const val ACTION_SET_ENABLED = "com.example.carwallpaper.action.SET_ENABLED"
        const val EXTRA_ENABLED = "enabled"
    }
}
