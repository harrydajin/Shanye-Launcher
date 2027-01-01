package com.example.carlauncher.util

import android.Manifest
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.net.AppEndpoints

/**
 * 设备能力与厂商适配探测。
 *
 * 目标不是"识别出某一台车机"，而是让上层只依赖标准能力和可替换的适配器：
 * 默认走标准 Android 路径，检测到已知厂商服务时才启用对应适配器，并且把
 * 最终命中的能力展示给诊断页。任何系统命令/Root 能力都不能在这里主动申请。
 */
object DeviceProfile {

    data class SettingsTarget(
        val id: String,
        val label: String,
        val component: ComponentName,
    )

    data class Snapshot(
        val manufacturer: String,
        val model: String,
        val androidRelease: String,
        val sdk: Int,
        val abis: String,
        val widthPx: Int,
        val heightPx: Int,
        val densityDpi: Int,
        val orientation: String,
        val isDefaultHome: Boolean,
        val hasSyuToolkit: Boolean,
        val hasDoFunSettings: Boolean,
        val hasSyuSettings: Boolean,
        val bluetoothAdapter: String,
        val settingsTarget: String,
        val navSummary: String,
        val liveWallpaper: String,
    )

    fun isPackageInstalled(ctx: Context, pkg: String): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    fun hasSyuToolkit(ctx: Context): Boolean = isPackageInstalled(ctx, "com.syu.ms")

    fun hasDoFunWeather(ctx: Context): Boolean =
        isPackageInstalled(ctx, "com.dofun.dofunweather.main")

    /** 当前默认 HOME 是不是本应用；不触发系统设置修改 */
    fun isDefaultHome(ctx: Context): Boolean = runCatching {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val r = ctx.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
            ?: return@runCatching false
        r.activityInfo?.packageName == ctx.packageName
    }.getOrDefault(false)

    /**
     * 系统设置候选入口：只在对应厂商包存在时加入，最后永远保留 AOSP 兜底。
     * 顺序即优先级。没有安装厂商包时不会把私有 component 塞进启动流程。
     */
    fun settingsTargets(ctx: Context): List<SettingsTarget> {
        val out = ArrayList<SettingsTarget>(4)
        if (isPackageInstalled(ctx, "com.dofun.carsetting")) {
            out += SettingsTarget(
                "dofun", "厂商车机设置",
                ComponentName("com.dofun.carsetting", "com.dofun.carsetting.ui.MainActivity")
            )
        }
        if (isPackageInstalled(ctx, "com.syu.settings")) {
            out += SettingsTarget(
                "syu", "车机设置",
                ComponentName("com.syu.settings", "com.syu.settings.MainActivity")
            )
        }
        out += SettingsTarget(
            "aosp_home", "系统设置",
            ComponentName("com.android.settings", "com.android.settings.homepage.SettingsHomepageActivity")
        )
        out += SettingsTarget(
            "aosp", "系统设置",
            ComponentName("com.android.settings", "com.android.settings.Settings")
        )
        return out
    }

    fun snapshot(ctx: Context): Snapshot {
        val dm = ctx.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        val targets = settingsTargets(ctx)
        val nav = com.example.carlauncher.nav.NavEngine.let { engine ->
            val list = engine.installed(ctx)
            if (list.isEmpty()) "未检测到常见导航应用"
            else list.joinToString(" / ") { it.label }
        }
        val live = runCatching {
            WallpaperManager.getInstance(ctx).wallpaperInfo?.packageName
        }.getOrNull().orEmpty()
        val bluetooth = when {
            hasSyuToolkit(ctx) -> "SYU Toolkit（车机私有协议）"
            Build.VERSION.SDK_INT >= 31 && !hasPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) ->
                "标准 Android 蓝牙（待授权）"
            else -> "标准 Android 蓝牙"
        }
        return Snapshot(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdk = Build.VERSION.SDK_INT,
            abis = Build.SUPPORTED_ABIS?.joinToString("/").orEmpty(),
            widthPx = w,
            heightPx = h,
            densityDpi = dm.densityDpi,
            orientation = if (w >= h) "横屏" else "竖屏",
            isDefaultHome = isDefaultHome(ctx),
            hasSyuToolkit = hasSyuToolkit(ctx),
            hasDoFunSettings = targets.any { it.id == "dofun" },
            hasSyuSettings = targets.any { it.id == "syu" },
            bluetoothAdapter = bluetooth,
            settingsTarget = targets.firstOrNull()?.label ?: "系统设置",
            navSummary = nav,
            liveWallpaper = live.ifBlank { "静态壁纸" },
        )
    }

    fun screenLabel(ctx: Context): String {
        val dm = ctx.resources.displayMetrics
        val o = if (dm.widthPixels >= dm.heightPixels) "横屏" else "竖屏"
        return "${dm.widthPixels}×${dm.heightPixels} · $o · ${dm.densityDpi}dpi"
    }

    /** 供文案展示的虚拟屏工作区尺寸（按实际屏幕和 56dp 底栏计算，不再写死 1280×664） */
    fun containerWorkSize(ctx: Context): Pair<Int, Int> {
        val dm = ctx.resources.displayMetrics
        val w = dm.widthPixels.takeIf { it > 0 } ?: 1280
        val h = dm.heightPixels.takeIf { it > 0 } ?: 720
        val dock = (56f * dm.density).toInt()
        return w to (h - dock).coerceAtLeast(1)
    }

    fun hasPermission(ctx: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * 首启/设置页统一检查的运行时权限。只列出普通应用能动态申请的权限；
     * 通知使用权、悬浮窗、默认桌面仍走各自的系统设置页。
     */
    fun missingCorePermissions(ctx: Context): List<String> {
        val out = ArrayList<String>()
        fun need(p: String) {
            if (!hasPermission(ctx, p)) out += p
        }
        need(Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT >= 31) {
            need(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            need(Manifest.permission.BLUETOOTH)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            need(Manifest.permission.POST_NOTIFICATIONS)
            need(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            need(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT <= 29) {
            need(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            need(Manifest.permission.ACCESS_FINE_LOCATION)
            need(Manifest.permission.ACCESS_COARSE_LOCATION)
        } else {
            need(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return out
    }

    private fun permissionLabel(p: String): String = when (p) {
        Manifest.permission.READ_PHONE_STATE -> "电话状态"
        Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH -> "蓝牙状态"
        Manifest.permission.POST_NOTIFICATIONS -> "通知"
        Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_EXTERNAL_STORAGE -> "U 盘音频"
        Manifest.permission.WRITE_EXTERNAL_STORAGE -> "存储写入"
        Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION -> "位置"
        else -> p.substringAfterLast('.')
    }

    fun permissionSummary(ctx: Context): String {
        val missing = missingCorePermissions(ctx)
        return if (missing.isEmpty()) "已授权"
        else "待授权：" + missing.map { permissionLabel(it) }.distinct().joinToString("、")
    }

    fun diagnostics(ctx: Context, rooted: Boolean?): String {
        val s = snapshot(ctx)
        return buildString {
            appendLine("设备：${s.manufacturer} ${s.model}")
            appendLine("系统：Android ${s.androidRelease}（API ${s.sdk}）")
            appendLine("屏幕：${s.widthPx}×${s.heightPx} · ${s.orientation} · ${s.densityDpi}dpi")
            appendLine("ABI：${s.abis}")
            appendLine("默认桌面：${if (s.isDefaultHome) "本应用" else "系统/其他桌面"}")
            appendLine("蓝牙适配：${s.bluetoothAdapter}")
            appendLine("系统设置入口：${s.settingsTarget}")
            appendLine("导航：${s.navSummary}")
            appendLine("动态壁纸：${s.liveWallpaper}")
            appendLine("Root：${when (rooted) { true -> "已授权"; false -> "不可用"; else -> "未主动检测" }}")
            appendLine("运行时权限：${permissionSummary(ctx)}")
            appendLine("通知使用权：${if (NotifAccess.isGranted(ctx)) "已开启" else "未开启"}")
            appendLine("开机静默自启：${if (Prefs.bootGuardEnabled(ctx)) "开启" else "关闭"}")
            appendLine("停用预装天气：${if (Prefs.deviceCleanupEnabled(ctx)) "开启" else "关闭"}")
            val rs = AppEndpoints.resolvedServices(ctx)
            appendLine("服务模式：${rs.mode.label}")
            appendLine("账号登录：${if (AppEndpoints.hasAccountCredential(ctx)) "已登录" else "未登录"}")
            appendLine("语音服务：${if (rs.voiceBase.isBlank()) "未启用" else "已配置"}")
            appendLine("内容资源：${if (rs.contentBase.isBlank()) "未启用" else "已配置"}")
            appendLine("地理查询：${if (rs.geoBase.isBlank()) "未启用" else "已配置"}")
            appendLine("更新源：${when {
                rs.releaseBase.isNotBlank() -> "独立配置"
                AppEndpoints.updateEnabled(ctx) -> "跟随云端"
                else -> "CNB / GitHub"
            }}")
            appendLine(
                "更新通道：${AppEndpoints.updateChannel(ctx)}（${
                    if (AppEndpoints.updateManifestUrl(ctx).isBlank()) "未配置更新源" else "已配置"
                }）"
            )
            appendLine("工具源：${if (AppEndpoints.toolsBase(ctx).isBlank()) "CNB / GitHub（手动）" else "自建"}")
            append("壁纸云库：${if (AppEndpoints.wallpapersBase(ctx).isBlank()) "未启用" else "已配置"}")
        }
    }
}
