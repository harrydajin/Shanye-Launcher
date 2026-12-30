package com.example.carlauncher.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.example.carlauncher.service.NavNotificationListener

/**
 * 通知使用权（Notification access）。
 *
 * 这是个"沉默权限"：manifest 里声明了 service 也没用，Android 默认不给，
 * 必须用户自己去系统设置里勾。没勾的时候监听器根本不会连上，
 * 导航状态永远是初始值 —— 之前卡片一直显示"准备出发"就是这个原因。
 */
object NotifAccess {

    private fun component(ctx: Context) =
        ComponentName(ctx, NavNotificationListener::class.java)

    fun isGranted(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(
            ctx.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        if (flat.isBlank()) return false
        val target = component(ctx).flattenToString()
        val short = component(ctx).flattenToShortString()
        return flat.split(":").any {
            it.equals(target, true) || it.equals(short, true)
        }
    }

    /**
     * 跳到系统设置。API 30+ 能直接停在"车机桌面"这一条上；
     * 更低的版本只能打开列表让用户自己找。
     */
    fun openSettings(ctx: Context) {
        val intent = if (Build.VERSION.SDK_INT >= 30) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    component(ctx).flattenToString()
                )
            }
        } else {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // 个别深度定制的车机 ROM 把这两个页面裁了，兜底跳应用详情
        val ok = runCatching { ctx.startActivity(intent) }.isSuccess
        if (!ok) {
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }
}
