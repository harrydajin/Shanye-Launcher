package com.example.carlauncher.voice

import android.content.Context
import android.widget.Toast

/**
 * 云端凭据/额度异常的轻量提示。
 *
 * 动态语音合成失败会回退预录提示音，声音上听不出原因；这里用 Toast 明确说明
 * 「哪个服务、什么原因」，并按服务做 5 分钟节流，避免每次播报都弹。
 * 状态页与账号服务页仍会持续展示完整状态，Toast 只是及时提醒。
 */
object CloudIssueNotifier {
    private const val PREFS = "cloud_issue_notice"
    private const val THROTTLE_MS = 5 * 60_000L

    fun notify(context: Context, service: String, message: String, suffix: String = "") {
        val app = context.applicationContext
        val key = "last_" + service.ifBlank { "cloud" }
        val now = System.currentTimeMillis()
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(key, 0L)
        if (now - last in 0 until THROTTLE_MS) return
        prefs.edit().putLong(key, now).apply()
        val text = message.trim().trimEnd('。', '；', ';') + suffix
        Toast.makeText(app, text, Toast.LENGTH_LONG).show()
    }
}