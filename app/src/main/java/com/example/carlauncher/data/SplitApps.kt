package com.example.carlauncher.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toBitmap

data class SplitApp(
    val pkg: String,
    val cls: String,
    val label: String,
    val icon: Bitmap?,
    /**
     * 它自己是否声明了可缩放（清单里的 android:resizeableActivity）。
     *
     * Android 10 对没声明的应用有一条硬规则：把 ActivityOptions 里的
     * launchDisplayId 静默改回主屏 —— 不抛异常、回显还是成功。
     * 所以这类应用进了容器也只会全屏弹回主屏，必须在选的时候就告诉用户。
     */
    val canSplit: Boolean = true,
    /** 桌面自己：选中它是"把桌面放过去" */
    val self: Boolean = false
)

/**
 * 分屏可选的应用清单。
 *
 * 只收有 LAUNCHER 入口的，因为分屏要靠 component 直接拉起；没有入口的车机
 * 专用应用退一步用 MAIN 解析。
 */
object SplitApps {

    fun load(ctx: Context): List<SplitApp> {
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val resolved = pm.queryIntentActivities(main, 0)
        val bad = Prefs.splitBad(ctx)

        val out = LinkedHashMap<String, SplitApp>()
        for (ri in resolved) {
            val pkg = ri.activityInfo.packageName
            if (pkg == ctx.packageName) continue
            if (out.containsKey(pkg)) continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            val icon = runCatching { ri.loadIcon(pm).toBitmapSafe(96) }.getOrNull()
            // 能不能进格子：先问系统"这个 Activity 解析后是否允许缩放"。
            //
            // 注意不能用 ri.activityInfo.resizeableActivity 这个字段 —— 它是清单
            // 原始值，没显式写 android:resizeableActivity 时恒为 false，而系统对
            // targetSdk>=24 的应用默认允许分屏，用它判断会把 Chrome、设置这类
            // 明明能分屏的全标成"锁定"。
            // 也不能直接写 activityInfo.isResizeable() —— 那是 @hide 方法，
            // android.jar 里没有，编译不过。**反射调用**就绕过了编译期限制，
            // 运行时拿到的是 PackageParser 算好的正确值。
            //
            // 反射失败时才退回"实测记忆"：以前真的落在主屏过的包，标红。
            val canSplit = resizeable(ri.activityInfo) ?: !bad.contains(pkg)
            out[pkg] = SplitApp(pkg, ri.activityInfo.name, label, icon, canSplit && !bad.contains(pkg))
        }

        val list = out.values.sortedBy { it.label.lowercase() }.toMutableList()
        // 车机桌面排第一格：最常见的用法是"左边导航、右边桌面音乐页"
        list.add(
            0,
            SplitApp(
                pkg = ctx.packageName,
                cls = "${ctx.packageName}.MainActivity",
                label = "车机桌面",
                icon = null,
                self = true
            )
        )
        return list
    }

    private fun Drawable.toBitmapSafe(size: Int): Bitmap =
        runCatching { toBitmap(size, size) }.getOrElse {
            toBitmap()
        }

    /**
     * 反射问系统：这个 Activity 能不能缩放。
     *
     * ActivityInfo.isResizeable() 是 @hide，直接调用编译不过，但运行时方法
     * 一定存在 —— 反射是唯一能拿到解析后结果的路子。
     * 返回 null 表示反射失败（ROM 改了实现），由调用方退回实测记忆。
     */
    private fun resizeable(a: android.content.pm.ActivityInfo): Boolean? = try {
        val c = android.content.pm.ActivityInfo::class.java
        val m = runCatching { c.getMethod("isResizeable") }
            .getOrElse { c.getDeclaredMethod("isResizeable").apply { isAccessible = true } }
        m.invoke(a) as Boolean
    } catch (t: Throwable) {
        // API 30 起这个方法没了（改成 supportsSplitScreenMultiWindow），
        // Android 10 上一般还在。拿不到就交给实测记忆判断，不猜。
        null
    }

    /** 车机专用应用可能只有 MAIN 没有 LAUNCHER，需要时补查 */
    fun resolveEntry(ctx: Context, pkg: String): String? = runCatching {
        val pm = ctx.packageManager
        pm.getLaunchIntentForPackage(pkg)?.component?.className
            ?: Intent(Intent.ACTION_MAIN).setPackage(pkg).let {
                @Suppress("DEPRECATION")
                pm.resolveActivity(it, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.name
            }
    }.getOrNull()
}
