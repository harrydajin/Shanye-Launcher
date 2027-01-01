package com.example.carwallpaper

import android.content.Context
import android.content.Intent

/** 与桌面（com.example.carlauncher）的轻量桥接：在山野壁纸里确认使用壁纸后，通知桌面重新启用动态壁纸模式。 */
object DesktopBridge {
    private const val DESKTOP_PKG = "com.example.carlauncher"
    private const val ACTION_ENABLE_LIVE = "com.example.carlauncher.action.ENABLE_SYSTEM_LIVE"
    private const val ACTION_DISABLE_LIVE = "com.example.carlauncher.action.DISABLE_SYSTEM_LIVE"

    // 桌面是静态背景状态的唯一来源。旧桌面收不到此请求时，不能把操作报为成功。
    fun lakeBackground(ctx: Context, enabled: Boolean?, done: (Boolean?) -> Unit) {
        val app = ctx.applicationContext
        val request = Intent("com.example.carlauncher.action.LAKE_BACKGROUND")
            .setPackage(DESKTOP_PKG).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        if (enabled != null) request.putExtra("enabled", enabled)
        try {
            if (app.packageManager.checkSignatures(app.packageName, DESKTOP_PKG) !=
                android.content.pm.PackageManager.SIGNATURE_MATCH) return done(null)
            app.sendOrderedBroadcast(request, null, object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    done(if (resultCode == android.app.Activity.RESULT_OK)
                        getResultExtras(false)?.getBoolean("enabled") else null)
                }
            }, null, android.app.Activity.RESULT_CANCELED, null, null)
        } catch (_: RuntimeException) {
            done(null)
        }
    }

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
