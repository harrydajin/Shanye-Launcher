package com.example.carlauncher.plugin

import android.content.Context
import android.os.SystemClock
import android.util.Log

/**
 * 把车况策略产出的提醒交给灵动岛气泡队列。
 * 灵动岛不在线时不消耗策略档位，等它上线后的下一帧车况广播再判断，避免消息在暂存队列里过期。
 */
object IslandAlerts {
    private const val TAG = "IslandAlerts"
    private const val HOST_PKG = "com.example.carlauncher"
    private val policy = IslandAlertPolicy()

    @Synchronized
    fun onVehicle(ctx: Context?, car: IslandCarStatus) {
        val app = ctx?.applicationContext ?: return
        if (!car.connected || !IslandBridge.isIslandOnline()) return
        val alerts = runCatching { policy.evaluate(car, SystemClock.elapsedRealtime()) }
            .getOrDefault(emptyList())
        for (a in alerts) {
            Log.i(TAG, "车况提醒 ${a.id} ${a.severity} ${a.title}")
            IslandBridge.pushBubble(
                ctx = app,
                id = a.id,
                title = a.title,
                message = a.message,
                pkg = HOST_PKG,
                durationMs = a.durationMs,
                priority = a.severity.priority
            )
        }
    }
}