package com.example.carlauncher.net

import android.content.Context
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object UpdateCheck {
    // 只在手动核对时比较。相同、无法比较或核对失败均保留云端包。
    fun keepCloud(cloud: String, published: String?) =
        published == null || !CommunityReleases.newer(published, cloud)

    // 部分站点在清单路径返回 HTTP 200 的首页或空对象，不能据此认定桌面已经是新版。
    fun desktopManifest(body: String): JSONObject? = runCatching { JSONObject(body) }.getOrNull()?.takeIf {
        it.optInt("versionCode") > 0 && it.optString("versionName").isNotBlank() &&
            it.optString("sha256").matches(Regex("[0-9a-fA-F]{64}"))
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("update_checks", Context.MODE_PRIVATE)
    private fun key(ctx: Context, tools: Boolean): String {
        val url = if (tools) AppEndpoints.toolsBase(ctx) else AppEndpoints.updateManifestUrl(ctx)
        return (if (tools) "tools_" else "app_") + url.hashCode()
    }
    fun success(ctx: Context, tools: Boolean = false) {
        prefs(ctx).edit().putLong(key(ctx, tools), System.currentTimeMillis()).apply()
    }
    fun stamp(ctx: Context, tools: Boolean = false): String {
        val ms = prefs(ctx).getLong(key(ctx, tools), 0L)
        if (ms <= 0 || ms > System.currentTimeMillis()) return ""
        val label = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(ms))
        return "上次检查成功 $label"
    }
}
