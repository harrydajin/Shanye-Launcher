package com.example.carlauncher.nav

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * 高德 9.5 车机版的算路页默认倒数 15 秒。只有用户请求看路线才允许打开。
 * 10055 仅选首条、明确不出发。核对 10056 的终点后再次停掉倒计时。
 * 未拿到匹配结果时提前退出算路页，所有动作均绑定本次请求。
 */
internal object AmapRoutePreview {
    private const val PKG = "com.autonavi.amapauto"
    private const val TESTED_VERSION = "9.5.0.600013"
    private val main = Handler(Looper.getMainLooper())
    class Request(val target: GeoLookup.Hit, val ctx: Context) {
        var result: List<RoutePreview>? = null
        var touched = false
    }
    @Volatile var pending: Request? = null
        private set

    fun supported(ctx: Context): Boolean {
        if (NavEngine.current(ctx) != NavApp.AMAP_AUTO || NavEngine.pkgOf(ctx, NavApp.AMAP_AUTO) != PKG) return false
        return runCatching {
            ctx.packageManager.getPackageInfo(PKG, 0).versionName == TESTED_VERSION
        }.getOrDefault(false)
    }

    private fun send(ctx: Context, type: Int, fill: Intent.() -> Unit): Boolean = runCatching {
        ctx.sendBroadcast(Intent("AUTONAVI_STANDARD_BROADCAST_RECV").apply {
            setClassName(PKG, "$PKG.adapter.internal.AmapAutoBroadcastReceiver")
            addFlags(Intent.FLAG_EXCLUDE_STOPPED_PACKAGES)
            putExtra("KEY_TYPE", type)
            fill()
        })
        true
    }.getOrDefault(false)

    private fun later(req: Request, delay: Long, work: () -> Unit) {
        main.postAtTime({ if (pending === req) work() }, req, SystemClock.uptimeMillis() + delay)
    }

    fun start(ctx: Context, hit: GeoLookup.Hit): Boolean {
        val state = NavStateRepo.state.value
        if (pending != null || state.active || AmapStatus.ending() ||
            (state.amapState == 15 && System.currentTimeMillis() - state.amapStateAt in 0L..10000L) ||
            !supported(ctx) || !AmapBgWatch.isAmapForeground(ctx)) return false
        val req = Request(hit, ctx.applicationContext)
        pending = req
        if (!send(ctx, 10007) {
                putExtra("EXTRA_DNAME", hit.name)
                putExtra("EXTRA_DLAT", hit.lat)
                putExtra("EXTRA_DLON", hit.lon)
                putExtra("EXTRA_DEV", 0)
                putExtra("EXTRA_M", 0)
            }) {
            pending = null
            return false
        }
        // 回包可能比页面创建更早，也可能因网络较慢而迟到。
        later(req, 650) { hold(req) }
        later(req, 1800) { if (req.result == null) hold(req) }
        later(req, 5200) { if (req.result == null) failed(req) }
        return true
    }

    private fun hold(req: Request): Boolean {
        if (req.touched) return false
        if (pending !== req) return false
        if (!send(req.ctx, 10055) {
                putExtra("EXTRA_CHANGE_ROAD", 1)
                putExtra("EXTRA_START_NAVI", false)
            }) {
            failed(req)
            return false
        }
        return true
    }

    fun receive(req: Request, result: List<RoutePreview>?) {
        if (pending !== req) return
        if (req.result != null) {
            if (result != req.result) markManual()
            return
        }
        if (result == null) return
        if (!hold(req)) return
        req.result = result
        later(req, 480) {
            if (hold(req)) {
                Log.i("NavPick", "高德预览已匹配，已请求仅选路线")
                NavPick.routeReady(req.target, result.first())
            }
        }
    }

    /** 手指操作地图后，高德不提供手选序号，不再用旧序号代替用户选择。 */
    fun markManual() {
        val req = pending ?: return
        if (req.touched || NavPick.planning) return
        req.touched = true
        NavPick.mapChanged()
    }

    fun select(item: GeoLookup.Hit, number: Int, depart: Boolean): RoutePreview? {
        val req = pending ?: return null
        if (req.touched || req.target !== item || NavStateRepo.state.value.active || AmapStatus.ending() ||
            !supported(req.ctx) || !AmapBgWatch.isAmapForeground(req.ctx)) return null
        val path = req.result?.getOrNull(number - 1) ?: return null
        if (!send(req.ctx, 10055) {
                putExtra("EXTRA_CHANGE_ROAD", number)
                putExtra("EXTRA_START_NAVI", depart)
            }) return null
        Log.i("NavPick", "高德路线请求 path=$number depart=$depart")
        return path
    }

    private fun failed(req: Request) {
        if (pending !== req) return
        close()
        NavPick.routeUnavailable(req.target)
    }

    fun close(resetMap: Boolean = true) {
        val req = pending ?: return
        pending = null
        main.removeCallbacksAndMessages(req)
        if (resetMap && !NavStateRepo.state.value.active && NavEngine.current(req.ctx) == NavApp.AMAP_AUTO) {
            NavEngine.showMap(req.ctx)
        }
    }
}
