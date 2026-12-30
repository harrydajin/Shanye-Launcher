package com.example.carlauncher.ui.components

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.carlauncher.data.SystemLiveWallpaper
import com.example.carlauncher.data.Wallpaper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 仅隐藏用户明确选择过的那一张。旧版壁纸服务、第三方壁纸、查询失败均保留桌面时钟。 */
internal object SceneClockPreference {
    private const val KEY = "scene_clock_hidden"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("home_presentation", Context.MODE_PRIVATE)
    private fun exclusions(ctx: Context) = prefs(ctx).getStringSet(KEY, emptySet()).orEmpty()

    private fun identity(ctx: Context): String? {
        if (!Wallpaper.isSystemLive(ctx) || !SystemLiveWallpaper.isOwnActive(ctx)) return null
        return ctx.contentResolver.call(Uri.parse("content://com.example.carwallpaper.state"),
            "active_scene_id", null, null)?.getString("id")?.takeIf { it.isNotBlank() }
    }

    fun hidden(ctx: Context, id: String?) = !id.isNullOrBlank() && id in exclusions(ctx)

    fun toggle(ctx: Context, id: String) {
        if (id.isBlank()) return
        val current = exclusions(ctx)
        prefs(ctx).edit().putStringSet(KEY, if (id in current) current - id else current + id).apply()
    }

    @Composable
    fun active(settings: Boolean = false): String? {
        val app = LocalContext.current.applicationContext
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        if (!settings && exclusions(app).isEmpty()) return null
        val state by produceState<String?>(null, app, lifecycle, settings) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    value = withContext(Dispatchers.IO) { runCatching { identity(app) }.getOrNull() }
                    delay(if (settings) 2000L else 4000L)
                }
            }
        }
        return state
    }
}
