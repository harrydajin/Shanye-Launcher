package com.example.carwallpaper

import android.app.Activity
import android.app.ActivityManager
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** The OEM may omit its feature declaration but still install a working picker. */
internal enum class LiveAccess {
    ACTIVE, DIRECT, CHOOSER, DESKTOP, MISSING, BLOCKED;

    companion object {
        fun detect(active: Boolean, permitted: Boolean, direct: Boolean, chooser: Boolean, desktop: Boolean = false) = when {
            active -> ACTIVE
            !permitted -> BLOCKED
            direct -> DIRECT
            chooser -> CHOOSER
            desktop -> DESKTOP
            else -> MISSING
        }
    }
}

/** The catalog, settings and import never require a system wallpaper picker. */
internal data class WallpaperSupport(val gl: Int, val access: LiveAccess, val driverFallback: Boolean = false) {
    val previewMode = when {
        gl in 1 until 0x20000 -> LakeMode.STATIC
        driverFallback || gl in 0x20000 until 0x30000 -> LakeMode.COMPAT
        else -> LakeMode.FULL
    }
    val desktopMode = when (access) {
        LiveAccess.MISSING, LiveAccess.BLOCKED -> LakeMode.STATIC
        else -> previewMode
    }
    val canApplyScenes get() = desktopMode == LakeMode.FULL
    val desktopPlayback get() = access == LiveAccess.DESKTOP && desktopMode != LakeMode.STATIC
    fun isPlaying(enabled: Boolean, directEnabled: Boolean) =
        enabled && (access == LiveAccess.ACTIVE || (desktopPlayback && directEnabled))
    fun isPlaying(ctx: Context) = isPlaying(SceneStore.isEnabled(ctx), DesktopBridge.directEnabled(ctx))
    fun useLakePreview(lake: Boolean) = lake && !canApplyScenes
    val reason get() = when {
        access == LiveAccess.BLOCKED -> "系统限制设置动态壁纸"
        access == LiveAccess.MISSING -> "未找到系统动态壁纸选择器"
        driverFallback -> "图形驱动已切换为兼容模式"
        previewMode != LakeMode.FULL -> "当前图形能力为 OpenGL ES ${LakeSupport.version(gl)}"
        else -> ""
    }
}

internal enum class LakeMode(val label: String) {
    FULL("完整动态"), COMPAT("兼容动态"), STATIC("静态日夜")
}

internal enum class LakeChoice(val label: String) {
    AUTO("自动选择"), FULL("完整动态"), COMPAT("兼容动态"), STATIC("静态日夜");

    fun allowed(cap: LakeMode) = when (this) {
        AUTO, STATIC -> true
        FULL -> cap == LakeMode.FULL
        COMPAT -> cap != LakeMode.STATIC
    }

    fun resolve(cap: LakeMode, slow: Boolean = false): LakeMode = when {
        cap == LakeMode.STATIC || this == STATIC -> LakeMode.STATIC
        cap == LakeMode.COMPAT || this == COMPAT || (this == AUTO && slow) -> LakeMode.COMPAT
        else -> LakeMode.FULL
    }

    companion object {
        fun read(raw: String?) = values().firstOrNull { it.name == raw } ?: AUTO
    }
}

/** 只计算连续、完整的桌面采样窗口。短暂卡顿与切换动画不会改变画质。 */
internal class LakeSpeed {
    private var slowWindows = 0
    fun reset() { slowWindows = 0 }
    fun sample(fps: Float, automatic: Boolean): Boolean {
        slowWindows = if (automatic && fps > 0f && fps < 15f) slowWindows + 1 else 0
        return slowWindows == 3
    }
}

internal object LakeSupport {
    private const val KEY = "lake_render_choice"
    @Volatile var runningMode: LakeMode? = null
    @Volatile var limitedBySpeed = false
    @Volatile var driverFallback = false
    fun choice(ctx: Context) = LakeChoice.read(
        ctx.getSharedPreferences(SceneStore.PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    fun select(ctx: Context, value: LakeChoice) {
        limitedBySpeed = false
        ctx.getSharedPreferences(SceneStore.PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, value.name).apply()
    }

    fun version(gl: Int) = if (gl > 0) "${gl ushr 16}.${gl and 0xffff}" else "未上报"

    fun preferred(ctx: Context, cap: LakeMode) = choice(ctx).resolve(cap, limitedBySpeed)

    // 未上报 GLES 版本的车机仍先试完整渲染，由实际 EGL 结果决定是否降级。
    fun choose(gl: Int, live: Boolean, picker: Boolean, active: Boolean): LakeMode = when {
        !live || (!picker && !active) || gl in 1 until 0x20000 -> LakeMode.STATIC
        gl in 0x20000 until 0x30000 -> LakeMode.COMPAT
        else -> LakeMode.FULL
    }

    fun request(ctx: Context) = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
        .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(ctx, MountainWallpaperService::class.java))

    fun active(ctx: Context) = runCatching {
        WallpaperManager.getInstance(ctx).wallpaperInfo?.component ==
            ComponentName(ctx, MountainWallpaperService::class.java)
    }.getOrDefault(false)

    fun gl(ctx: Context) = ctx.getSystemService(ActivityManager::class.java)
        ?.deviceConfigurationInfo?.reqGlEsVersion ?: 0

    private fun chooser() = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)

    fun inspect(ctx: Context): WallpaperSupport {
        val pm = ctx.packageManager
        val active = active(ctx)
        val permitted = active || runCatching {
            val wm = WallpaperManager.getInstance(ctx)
            wm.isWallpaperSupported && wm.isSetWallpaperAllowed
        }.getOrDefault(false)
        val direct = !active && permitted && runCatching { request(ctx).resolveActivity(pm) != null }.getOrDefault(false)
        val generic = !active && permitted && !direct && runCatching {
            chooser().resolveActivity(pm) != null
        }.getOrDefault(false)
        val desktop = !active && permitted && !direct && !generic && DesktopBridge.supportsDirect(ctx)
        val access = LiveAccess.detect(active, permitted, direct, generic, desktop)
        return WallpaperSupport(gl(ctx), access, driverFallback && (active || (desktop && DesktopBridge.directEnabled(ctx))))
    }

    fun screen(ctx: Context) = inspect(ctx).desktopMode

    /** Opening a picker does not mean the service was activated. The caller verifies on return. */
    fun confirm(activity: Activity, code: Int): Boolean {
        val support = inspect(activity)
        if (support.desktopPlayback || support.access == LiveAccess.BLOCKED || support.previewMode == LakeMode.STATIC) return false
        val choices = if (support.access == LiveAccess.CHOOSER) listOf(chooser(), request(activity))
            else listOf(request(activity), chooser())
        for (intent in choices) {
            try {
                activity.startActivityForResult(intent, code)
            } catch (_: RuntimeException) {
                continue
            }
            if (intent.action == WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
                Toast.makeText(activity, "请选择「山野壁纸」并确认", Toast.LENGTH_LONG).show()
            return true
        }
        return false
    }
}
