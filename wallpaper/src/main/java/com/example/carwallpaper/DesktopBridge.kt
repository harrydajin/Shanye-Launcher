package com.example.carwallpaper

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.example.carshared.DesktopWallpaperContract

/** 与桌面（com.example.carlauncher）的轻量桥接：在山野壁纸里确认使用壁纸后，通知桌面重新启用动态壁纸模式。 */
object DesktopBridge {
    private const val DESKTOP_PKG = DesktopWallpaperContract.LAUNCHER
    private const val KEY_DIRECT = "desktop_playback_enabled"
    private const val ACTION_ENABLE_LIVE = "com.example.carlauncher.action.ENABLE_SYSTEM_LIVE"
    private const val ACTION_DISABLE_LIVE = "com.example.carlauncher.action.DISABLE_SYSTEM_LIVE"

    private fun trusted(ctx: Context) = ctx.packageManager.checkSignatures(ctx.packageName, DESKTOP_PKG) ==
        PackageManager.SIGNATURE_MATCH

    private fun request(action: String) = Intent(action).setPackage(DESKTOP_PKG)
        .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)

    // 老桌面有同名接收器，但没有直放 action。探测时不可手动指定组件名。
    fun supportsDirect(ctx: Context) = runCatching {
        trusted(ctx) && ctx.packageManager.queryBroadcastReceivers(request(DesktopWallpaperContract.ACTION), 0)
            .any {
                val receiver = it.activityInfo
                receiver?.packageName == DESKTOP_PKG && receiver.name == DesktopWallpaperContract.RECEIVER &&
                    receiver.enabled && receiver.exported
            }
    }.getOrDefault(false)

    // 旧版本总开关默认为开，不能把它当成桌面直放授权。
    fun directEnabled(ctx: Context) = ctx.getSharedPreferences(SceneStore.PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_DIRECT, false)

    fun syncEnabled(ctx: Context, enabled: Boolean, direct: Boolean) {
        ctx.getSharedPreferences(SceneStore.PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_DIRECT, enabled && direct)
            .putBoolean(SceneStore.KEY_ENABLED, enabled).apply()
    }

    fun desktopPlayback(ctx: Context, enabled: Boolean?, done: (Boolean?) -> Unit) {
        val app = ctx.applicationContext
        if (enabled == true && !LakeSupport.inspect(app).desktopPlayback) return done(null)
        val intent = request(DesktopWallpaperContract.ACTION)
            .setClassName(DESKTOP_PKG, DesktopWallpaperContract.RECEIVER)
        exchange(app, intent, enabled) { actual ->
            // 查询未启用的桌面时，不改动原系统壁纸偏好，也不触发启用。
            if (actual != null && (actual || directEnabled(app) || enabled == false))
                syncEnabled(app, actual, direct = true)
            done(actual)
        }
    }

    // 桌面是背景状态的唯一来源。旧桌面收不到请求或缺少返回值时，不能报为成功。
    fun lakeBackground(ctx: Context, enabled: Boolean?, done: (Boolean?) -> Unit) {
        exchange(ctx, request("com.example.carlauncher.action.LAKE_BACKGROUND"), enabled, done)
    }

    private fun exchange(ctx: Context, request: Intent, enabled: Boolean?, done: (Boolean?) -> Unit) {
        val app = ctx.applicationContext
        if (enabled != null) request.putExtra("enabled", enabled)
        try {
            if (!trusted(app)) return done(null)
            app.sendOrderedBroadcast(request, null, object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val result = getResultExtras(false)
                    done(if (resultCode == android.app.Activity.RESULT_OK && result?.containsKey("enabled") == true)
                        result.getBoolean("enabled") else null)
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
