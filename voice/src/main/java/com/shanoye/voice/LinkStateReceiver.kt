package com.shanoye.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 桌面进程启动时询问当前「语音会话暂停壁纸音乐」开关。
 *
 * 设置保存在语音 App 本地；如果用户在桌面进程未运行时改过开关，
 * 桌面下次启动通过这条查询拿到最新值，避免只靠一次性广播丢状态。
 */
class LinkStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != VoiceBridge.ACTION_QUERY_WALLPAPER_LINK) return
        val ctx = context?.applicationContext ?: return
        VoiceBridge.sendWallpaperLinkState(ctx)
    }
}