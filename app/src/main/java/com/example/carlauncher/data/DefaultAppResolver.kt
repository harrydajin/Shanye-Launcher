package com.example.carlauncher.data

import android.content.Context
import android.content.Intent

/**
 * 主题默认布局里的「应用位」解析。
 *
 * 主题默认布局会带上本机常用的那几个应用（导航、音乐、壁纸、灵动岛、蓝牙）。
 * 换到别的车机时，这些包名可能一个都没装 —— 这里按功能找一辆车上已经装好的
 * 同类应用顶上，避免主题默认布局里出现一片「应用不可用」。
 *
 * 只用于生成/恢复主题默认布局；用户自己保存过的布局不受影响。
 */
object DefaultAppResolver {

    /**
     * 返回 [preferred] 在本机可用的包名：
     *  - 装了就原样返回；
     *  - 没装则按它代表的功能找同类应用；
     *  - 连同类应用也找不到时返回 null（由布局侧丢掉这个空位）。
     */
    fun resolve(ctx: Context, preferred: String): String? {
        val pkg = preferred.trim()
        if (pkg.isEmpty()) return null
        if (isLaunchable(ctx, pkg)) return pkg

        return when (pkg) {
            // ---- 导航：车机版高德 → 百度/腾讯地图 → 按名称识别 ----
            "com.autonavi.amapauto",
            "com.autonavi.amapautp",
            "com.autonavi.amapauto.car",
            "com.autonavi.minimap",
            "com.baidu.naviauto",
            "com.baidu.navi",
            "com.baidu.naviwidget",
            "com.baidu.BaiduMap",
            "com.tencent.map" -> {
                com.example.carlauncher.nav.NavEngine.current(ctx)
                    ?.installedPkg(ctx)
                    ?.takeIf { isLaunchable(ctx, it) }
                    ?: AppRepository.findNavigator(ctx)?.takeIf { isLaunchable(ctx, it) }
            }

            // ---- 音乐：白名单与自动识别都交给 MusicEngine，新装音源也能认 ----
            "com.tencent.qqmusiccar",
            "com.kugou.android.auto",
            "cn.kuwo.kwmusiccar",
            "cn.kuwo.tingshucar",
            "com.netease.cloudmusic.iot",
            "com.netease.cloudmusic.car",
            "com.luna.music",
            "com.tencent.qqmusic",
            "com.netease.cloudmusic",
            "com.kugou.android",
            "cn.kuwo.player",
            "com.android.music",
            "com.miui.player",
            "com.oppo.music",
            "com.huawei.music",
            "com.sec.android.app.music",
            "com.sonyericsson.music" ->
                com.example.carlauncher.music.MusicEngine.current(ctx)
                    ?.pkg
                    ?.takeIf { isLaunchable(ctx, it) }
                    ?: com.example.carlauncher.music.MusicEngine.installed(ctx)
                        .firstOrNull()
                        ?.pkg
                        ?.takeIf { isLaunchable(ctx, it) }

            // ---- 动态壁纸 / 主题：先找常见动态壁纸，再按「壁纸/主题」语义找 ----
            "com.example.carwallpaper",
            "io.wallpaperengine.weclient",
            "com.deluxeware.earthmoon.wp" -> resolveByRole(
                ctx,
                exact = listOf(
                    "com.example.carwallpaper",
                    "io.wallpaperengine.weclient",
                    "com.deluxeware.earthmoon.wp",
                    "com.vecio.video.wallpaper",
                    "com.zhongce.launcher.wallpaper",
                    "com.miui.miwallpaper",
                    "com.huawei.android.thememanager",
                    "com.samsung.android.themestore",
                ),
                words = Regex("(wallpaper|livewall|壁纸|动态壁纸|主题)", RegexOption.IGNORE_CASE)
            )

            // ---- 灵动岛 / 悬浮助手：先找悬浮窗/灵动岛，再退到语音助手 ----
            "com.shanoye.island" -> resolveByRole(
                ctx,
                exact = listOf("com.shanoye.island"),
                words = Regex("(island|灵动岛|悬浮球|悬浮窗|悬浮)", RegexOption.IGNORE_CASE)
            ) ?: resolveByRole(
                ctx,
                exact = listOf("com.shanoye.voice"),
                words = Regex("(语音助手|智能助手|小智)", RegexOption.IGNORE_CASE)
            )

            // ---- 蓝牙：优先车机蓝牙应用，再按名称/包名找 ----
            "com.syu.bt" -> resolveByRole(
                ctx,
                exact = listOf("com.syu.bt", "com.tw.bluetooth", "com.android.bluetooth"),
                words = Regex("(bluetooth|蓝牙)", RegexOption.IGNORE_CASE),
                pkgWords = Regex("(\\.bt$|bluetooth)", RegexOption.IGNORE_CASE)
            )

            else -> null
        }
    }

    private fun resolveByRole(
        ctx: Context,
        exact: List<String>,
        words: Regex,
        pkgWords: Regex? = null
    ): String? {
        exact.firstOrNull { isLaunchable(ctx, it) }?.let { return it }
        val apps = launchableApps(ctx)
        apps.firstOrNull { app ->
            words.containsMatchIn(app.label) || words.containsMatchIn(app.packageName) ||
                (pkgWords?.containsMatchIn(app.packageName) == true)
        }?.let { return it.packageName }
        return null
    }

    private data class LaunchApp(val packageName: String, val label: String)

    /**
     * 只查启动入口和名字，不解码图标：换机兜底本来只发生在目标应用没装的少数情况，
     * 不值得为它走 AppRepository.load 那套图标裁剪。
     */
    private fun launchableApps(ctx: Context): List<LaunchApp> {
        val pm = ctx.packageManager
        val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val resolved = runCatching { pm.queryIntentActivities(probe, 0) }.getOrNull().orEmpty()
        return resolved.mapNotNull { ri ->
            val pkg = ri.activityInfo.packageName
            if (pkg == ctx.packageName) return@mapNotNull null
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault("")
            LaunchApp(pkg, label)
        }.distinctBy { it.packageName }
    }

    private fun isLaunchable(ctx: Context, pkg: String): Boolean {
        if (pkg.isBlank() || pkg == ctx.packageName) return false
        if (AppRepository.entryOverride(pkg) != null && AppRepository.isInstalled(ctx, pkg)) return true
        return runCatching { ctx.packageManager.getLaunchIntentForPackage(pkg) != null }
            .getOrDefault(false)
    }
}