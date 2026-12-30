package com.example.carlauncher.plugin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * 开机/桌面更新后，按插件管理页的「开机自启」配置唤醒支持自启的插件。
 * 桌面本身是 HOME，正常也会被系统拉起；这个接收器兜底部分车机不按常序启动 HOME 的情况。
 * 系统刚发出 BOOT_COMPLETED 时仍处于开机广播洪峰，立刻发广播可能投递不到，所以错峰补发几次。
 */
class PluginBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        val ok = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        if (!ok) return
        val app = context?.applicationContext ?: return
        // 先确保本应用还是系统默认 HOME：更新/重启后默认 HOME 可能落回原厂桌面，
        // 那样系统不会自动拉起桌面界面，开机看到的就是原厂桌面
        com.example.carlauncher.util.HomeController.ensureDefaultHomeAsync(app, "boot")
        CardPlugins.init(app)
        CardPlugins.startAutostart(app)
        val h = Handler(Looper.getMainLooper())
        // 等系统开机广播收尾、包管理稳定后再补两次
        h.postDelayed({
            com.example.carlauncher.util.HomeController.ensureDefaultHomeAsync(app, "boot+10s")
            CardPlugins.startAutostart(app)
        }, 10_000)
        h.postDelayed({
            com.example.carlauncher.util.HomeController.ensureDefaultHomeAsync(app, "boot+20s")
            CardPlugins.startAutostart(app)
        }, 20_000)
    }
}