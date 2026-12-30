package com.shanoye.obdbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/** 按应用内“开机自动启动”配置拉起车况桥前台服务 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = context.getSharedPreferences("obdbridge", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auto_start", false)) return
        if (prefs.getString("device_mac", "").isNullOrBlank()) return
        val i = Intent(context, ObdBridgeService::class.java).setAction(ObdBridgeService.ACTION_START)
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }
    }
}