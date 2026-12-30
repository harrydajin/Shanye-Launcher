package com.example.carwallpaper

import android.content.Context
import android.content.Intent

/** 与桌面（com.example.carlauncher）的轻量桥接：在山野壁纸里确认使用壁纸后，通知桌面重新启用动态壁纸模式。 */
object DesktopBridge {
    private const val DESKTOP_PKG = "com.example.carlauncher"
    private const val ACTION_ENABLE_LIVE = "com.example.carlauncher.action.ENABLE_SYSTEM_LIVE"
    private const val ACTION_DISABLE_LIVE = "com.example.carlauncher.action.DISABLE_SYSTEM_LIVE"

    fun enableLive(ctx: Context) {
        runCatching {
            ctx.sendBroadcast(Intent(ACTION_ENABLE_LIVE).setPackage(DESKTOP_PKG))
        }
    }

    /** 关闭山野壁纸，让桌面退回自己的壁纸（保留桌面已设置的静态日/夜壁纸） */
    fun disableLive(ctx: Context) {
        runCatching {
            ctx.sendBroadcast(Intent(ACTION_DISABLE_LIVE).setPackage(DESKTOP_PKG))
        }
    }
}