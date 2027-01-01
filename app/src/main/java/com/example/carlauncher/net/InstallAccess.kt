package com.example.carlauncher.net

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import com.example.carlauncher.util.RootShell

internal object InstallAccess {
    internal fun pauseReason(moving: Boolean, navigating: Boolean, resumed: Boolean): String? = when {
        moving -> "请停车后再确认安装"
        navigating -> "请结束导航后再确认安装"
        !resumed -> "请返回桌面设置确认安装"
        else -> null
    }

    fun pauseReason(ctx: Context): String? {
        val host = ctx as? androidx.activity.ComponentActivity
        return pauseReason(com.example.carlauncher.scene.SceneSensors.movingNow(),
            com.example.carlauncher.nav.NavStateRepo.state.value.active,
            host != null && !host.isFinishing && host.hasWindowFocus() &&
                host.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
    }

    fun ready(ctx: Context): Boolean {
        if (RootShell.isKnownRooted() ||
            runCatching { ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(false)) return true
        val hint = "请允许山野桌面安装应用，返回后再点下载安装。"
        runCatching {
            AlertDialog.Builder(ctx).setTitle("需要安装应用权限")
                .setMessage(hint + "关闭此权限仍可检查更新。")
                .setNegativeButton("取消", null)
                .setPositiveButton("去设置") { _, _ ->
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { Toast.makeText(ctx, "请到系统安全设置中允许安装未知应用", Toast.LENGTH_LONG).show() }
                }.show()
        }.onFailure { Toast.makeText(ctx, hint, Toast.LENGTH_LONG).show() }
        return false
    }
}
