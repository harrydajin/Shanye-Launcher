package com.example.carlauncher.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.util.Log
import com.example.carlauncher.util.RootShell

/**
 * 桌面小部件宿主。
 *
 * 为什么需要这么一层：Android 不信任普通应用去托管别人的 widget。要在自己
 * 的视图树里显示一个 AppWidget，必须持有 `BIND_APPWIDGET` 这个 signature
 * 级权限。拿不到的话 `bindAppWidgetIdIfAllowed` 永远返回 false，而且不抛异常，
 * 外面看到的就是"分配到了 id，但视图是空的"。
 *
 * 两条路：
 *   1. 正式途径 —— 发 `ACTION_APPWIDGET_BIND` 让用户在系统弹框里点允许；
 *   2. root —— `appwidget grantbind --package <包名> --user 0`，
 *      等价于把本应用加进系统的"允许绑定 widget 的包"名单。
 *
 * 车机有 root，走第 2 条：一次授权，之后所有绑定都直接成功，不打扰用户。
 * 第 1 条留着做 system_server 不认 grantbind 时的兜底。
 */
object WidgetHost {

    private const val TAG = "WidgetHost"

    /**
     * hostId 只要和应用内唯一即可，用来标识"这些 widget 是归我这个宿主管的"。
     * 换一个值等于换一套 widget 实例，之前的绑定全部失效，所以写死。
     */
    private const val HOST_ID = 0x0CAA

    @Volatile
    private var host: AppWidgetHost? = null

    /**
     * 授权状态。null = 还没试过，false = 试过但失败。
     *
     * 缓存失败结果，别每次进容器都去跑一遍 shell —— grantbind 本身要几百毫秒，
     * 而且一旦系统不认这条命令，重试多少次都一样。
     */
    @Volatile
    private var granted: Boolean? = null

    fun host(ctx: Context): AppWidgetHost {
        host?.let { return it }
        val app = ctx.applicationContext
        val h = AppWidgetHost(app, HOST_ID)
        // startListening 之后系统才会把 APPWIDGET_UPDATE 广播投给本进程，
        // widget 才会自己刷新。不调的话画面停在第一次创建时那一帧。
        runCatching { h.startListening() }
            .onFailure { Log.w(TAG, "startListening 失败", it) }
        host = h
        return h
    }

    /** 进程退出前调一次，避免系统一直往一个死掉的宿主投广播 */
    fun stop() {
        runCatching { host?.stopListening() }
        host = null
    }

    /**
     * 用 root 给自己授 BIND_APPWIDGET。
     *
     * 命令的回显不可靠：成功时多数 ROM 什么都不打印，失败时打印 "Error" 或
     * "Unknown command"。所以这里不看退出码，只看有没有明显的错误字样，
     * 真正的判据放到 [bind] —— 能不能 bind 成功才是唯一标准。
     */
    fun grant(ctx: Context): Boolean {
        granted?.let { return it }
        val pkg = ctx.packageName
        val out = RootShell.exec("appwidget grantbind --package $pkg --user 0 2>&1", 12)
            .orEmpty()
        val bad = out.contains("Error", true) ||
            out.contains("Unknown command", true) ||
            out.contains("not found", true)
        val ok = !bad
        granted = ok
        Log.i(TAG, "grantbind pkg=$pkg ok=$ok out=${out.take(200)}")
        return ok
    }

    /** 当前系统里所有可放置的小部件（已安装应用声明的） */
    fun providers(ctx: Context): List<AppWidgetProviderInfo> = runCatching {
        AppWidgetManager.getInstance(ctx).installedProviders
            ?: emptyList()
    }.getOrDefault(emptyList())

    /**
     * 申请一个新的 widget 实例并绑定到指定 provider。
     *
     * 返回 appWidgetId；失败返回 -1。
     *
     * 失败最常见的原因就是没权限 —— `bindAppWidgetIdIfAllowed` 在无权时返回
     * false 而不是抛异常，所以这里必须把 false 当成失败，并且把刚分配的 id
     * 还回去，否则会一直泄漏 id。
     */
    fun bind(ctx: Context, info: AppWidgetProviderInfo): Int {
        val mgr = AppWidgetManager.getInstance(ctx)
        val h = host(ctx)
        val id = runCatching { h.allocateAppWidgetId() }.getOrDefault(-1)
        if (id < 0) {
            Log.w(TAG, "allocateAppWidgetId 失败")
            return -1
        }
        var ok = runCatching { mgr.bindAppWidgetIdIfAllowed(id, info.provider) }
            .getOrDefault(false)
        if (!ok && granted != true) {
            // 第一次绑必然被拒 —— 还没走过 grantbind。这里顺手授一次再绑一次，
            // 别让用户先失败一次、再点一次才成功。
            grant(ctx)
            ok = runCatching { mgr.bindAppWidgetIdIfAllowed(id, info.provider) }
                .getOrDefault(false)
        }
        if (!ok) {
            Log.w(TAG, "bindAppWidgetIdIfAllowed 被拒 ${info.provider}")
            runCatching { h.deleteAppWidgetId(id) }
            return -1
        }
        return id
    }

    /**
     * 创建承载这个 widget 的视图。
     *
     * 尺寸必须显式告诉它：`updateAppWidgetSize` 传的是 dp（不是 px），
     * widget 自己按这个尺寸决定内部布局（比如 2x2 还是 4x2）。
     * 不传的话它会用 provider 声明的 minWidth/minHeight 排，
     * 放到格子这种非标准尺寸里就是一片空白或者严重错位。
     */
    fun makeView(ctx: Context, id: Int, wDp: Int, hDp: Int): AppWidgetHostView? {
        val app = ctx.applicationContext
        // 三参 createView 才是公开 API；单参那个是 @hide，编译期根本拿不到
        val info = runCatching { AppWidgetManager.getInstance(app).getAppWidgetInfo(id) }
            .getOrNull() ?: return null
        val v = runCatching { host(app).createView(app, id, info) }.getOrNull() ?: return null
        runCatching { v.updateAppWidgetSize(null, wDp, hDp, wDp, hDp) }
        // 边框和背景交给外层容器画，widget 自己的背景保持原样
        runCatching { v.setPadding(0, 0, 0, 0) }
        return v
    }

    fun delete(ctx: Context, id: Int) {
        if (id < 0) return
        runCatching { host(ctx).deleteAppWidgetId(id) }
    }

    /** 清掉授权缓存，设置页点"重新授权"时用 */
    fun resetGrant() {
        granted = null
    }
}
