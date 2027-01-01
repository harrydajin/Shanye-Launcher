package com.example.carwallpaper

import android.app.ActivityManager
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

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

    fun screen(ctx: Context): LakeMode {
        val pm = ctx.packageManager
        val active = active(ctx)
        // 手动降档不能隐藏其他场景，也不能让用户失去切回完整模式的入口。
        if (active && driverFallback) return LakeMode.COMPAT
        val picker = runCatching {
            val wm = WallpaperManager.getInstance(ctx)
            wm.isWallpaperSupported && wm.isSetWallpaperAllowed &&
                request(ctx).resolveActivity(pm) != null
        }.getOrDefault(false)
        return choose(gl(ctx), active || pm.hasSystemFeature(PackageManager.FEATURE_LIVE_WALLPAPER),
            picker, active)
    }
}
