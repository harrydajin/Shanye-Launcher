package com.example.carlauncher.nav

import android.content.Context
import android.util.Log
import com.example.carlauncher.data.AppPanes
import com.example.carlauncher.util.RootShell
import com.example.carlauncher.util.VirtualPane
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 判断高德车机版此刻是不是在“后台”（没有真正显示在屏幕上）。
 *
 * 这台车机的桌面会把部分应用嵌在容器/虚拟屏里，所以只看桌面 Activity 是否在前台不够：
 * 桌面可见但容器里摆着高德时，高德其实正显示在屏幕上。这里分两步：
 * 1. 桌面可见时，直接看容器/自由窗口里是不是高德（主线程调用，读 Compose 状态）；
 * 2. 桌面不可见时（全屏应用在前台），用 root 的 dumpsys 查当前 mResumedActivity 包名，
 *    后台线程节流刷新，避免在状态推送路径上 fork/阻塞。
 *
 * 拿不到任何信息时按“高德在前台”保守处理，避免把导航速览中间态盖到高德地图自己身上。
 */
object AmapBgWatch {
    private const val TAG = "AmapBgWatch"
    private const val POLL_INTERVAL_MS = 900L
    private const val TOP_STALE_MS = 6_000L

    private val amapPkgs: Set<String> = NavApp.AMAP_AUTO.pkgs.toSet()
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "amap-bg-watch").apply { isDaemon = true }
    }
    private val polling = AtomicBoolean(false)

    @Volatile private var topPkg = ""
    @Volatile private var topAt = 0L
    @Volatile private var lastAttemptAt = 0L
    @Volatile private var lastLogged = ""

    /** 主线程状态推送时顺手触发一次后台刷新，最多 1 秒查一回。 */
    fun refreshAsync(interval: Long = POLL_INTERVAL_MS) {
        val now = System.currentTimeMillis()
        if (now - lastAttemptAt in 0L until interval) return
        if (!polling.compareAndSet(false, true)) return
        lastAttemptAt = now
        if (!RootShell.isKnownRooted()) {
            polling.set(false)
            return
        }
        executor.execute {
            try {
                val out = RootShell.execFast(FG_QUERY, 1000).orEmpty()
                var pkg = parsePackage(out)
                if (pkg.isNullOrBlank()) {
                    val win = RootShell.execFast(FOCUS_QUERY, 800).orEmpty()
                    pkg = parsePackage(win)
                }
                if (!pkg.isNullOrBlank()) {
                    topPkg = pkg
                    topAt = System.currentTimeMillis()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "读取前台应用失败: ${t.message}")
            } finally {
                polling.set(false)
            }
        }
    }

    /** 只采信下发动作之后采集的前台记录，不依据历史进程猜测已经打开。 */
    fun confirmLaunch(pkg: String, requestedAt: Long): Boolean? {
        if (AppPanes.desktopVisible &&
            (AppPanes.primary.value == pkg || AppPanes.secondary.value == pkg ||
                AppPanes.freeformApp.value == pkg) && AppPanes.screenOf(true)?.pkg == pkg) return true
        if (!AppPanes.desktopVisible && topAt >= requestedAt && topPkg == pkg) return true
        if (!RootShell.isKnownRooted()) return null
        refreshAsync()
        return null
    }

    /** 主动探测必须有正面证据，不能复用“未知时为防止遮挡而按前台处理”的 UI 规则。 */
    internal fun confirmedVisible(): Boolean {
        if (VirtualPane.zoomed && VirtualPane.zoomedPkg in amapPkgs) return true
        if (AppPanes.desktopVisible) return inAmap(AppPanes.primary.value) ||
            inAmap(AppPanes.secondary.value) || inAmap(AppPanes.freeformApp.value)
        return topAt > 0 && System.currentTimeMillis() - topAt in 0L..TOP_STALE_MS && topPkg in amapPkgs
    }

    /** 当前高德是否显示在屏幕上（桌面容器内嵌也算可见）。主线程调用。 */
    fun isAmapForeground(ctx: Context): Boolean {
        if (VirtualPane.zoomed && VirtualPane.zoomedPkg in amapPkgs) return true
        if (AppPanes.desktopVisible) {
            // 桌面在前台：只有容器/分屏/自由窗口里摆着高德时才不算后台
            return inAmap(AppPanes.primary.value) ||
                inAmap(AppPanes.secondary.value) ||
                inAmap(AppPanes.freeformApp.value)
        }
        val now = System.currentTimeMillis()
        val fresh = topAt > 0L && topPkg.isNotBlank() && now - topAt <= TOP_STALE_MS
        if (!fresh) return true
        // 刚切到高德/切回桌面时的进程切换瞬间：若 top 不是高德且不是自己，说明是别的应用在前台
        if (topPkg in amapPkgs) return true
        if (topPkg != ctx.packageName) return false
        // top 仍是桌面包名但桌面不可见，多半是切换中的旧值，保守按高德前台处理
        return true
    }

    /**
     * 当前是否有来自高德、且高德处于后台的导航/巡航数据。
     * 导航以 AmapStatus 写入的 rawText=10001 为准；巡航没有有效剩余里程，只能靠高德来源的
     * 红绿灯 / 沿途路况 / 剩余信号灯数据判断。
     */
    fun isAmapBackgroundData(
        ctx: Context,
        nav: NavState,
        traffic: TrafficState,
        nowMs: Long
    ): Boolean {
        if (isAmapForeground(ctx)) return false
        val amapNav = (nav.active || nav.cruising) && nav.rawText == "10001" &&
            NavEngine.current(ctx) == NavApp.AMAP_AUTO
        val amapTraffic = traffic.sourceId == NavApp.AMAP_AUTO.id && (
            traffic.light.fresh(nowMs) ||
                traffic.road.fresh(nowMs) ||
                traffic.remainLightsFresh(nowMs)
            )
        val result = amapNav || amapTraffic
        val snapshot = "fg=${isAmapForeground(ctx)} nav=$amapNav traffic=$amapTraffic top=$topPkg bg=$result"
        if (snapshot != lastLogged) {
            lastLogged = snapshot
            Log.i(TAG, snapshot)
        }
        return result
    }

    private fun inAmap(pkg: String?): Boolean = pkg != null && pkg in amapPkgs

    private fun parsePackage(out: String): String? {
        if (out.isBlank()) return null
        return Regex("""u0\s+([A-Za-z0-9_.]+)/""").find(out)?.groupValues?.get(1)
            ?: Regex("""\s([A-Za-z0-9_.]+)/[A-Za-z0-9_.$]+""").find(out)?.groupValues?.get(1)
    }

    // su 的 PATH 会被重置，dumpsys/grep 必须写绝对路径；只取一行避免整份 dumpsys 进内存
    private val FG_QUERY =
        "PATH=/system/bin:/system/xbin:/sbin:\$PATH; " +
            "/system/bin/dumpsys activity activities | /system/bin/grep -m1 mResumedActivity"
    private val FOCUS_QUERY =
        "PATH=/system/bin:/system/xbin:/sbin:\$PATH; " +
            "/system/bin/dumpsys window | /system/bin/grep -m1 mCurrentFocus"
}