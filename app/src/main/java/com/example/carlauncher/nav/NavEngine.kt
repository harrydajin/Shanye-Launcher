package com.example.carlauncher.nav

import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.net.CloudAccess
import com.example.carlauncher.util.RootShell
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 可选的导航引擎。
 *
 * 桌面不该假设用户装的是高德 —— 车机上百度车机版、腾讯地图都很常见。
 * 每一家都有自己的一套 URI 协议，这里把它们收成同一组动作，
 * 上层 UI 只管"导航回家"、"搜加油站"、"去这个坐标"，不关心背后是谁。
 */
enum class NavApp(
    val id: String,
    val label: String,
    val pkgs: List<String>
) {
    // 高德车机版在不同渠道包名不一样：官包是 amapauto，部分车厂/刷机版是
    // amapautp（末尾 p，不是笔误，这台车机上装的就是它）。漏一个就整块
    // 导航卡变成"未装地图"，按钮全部失灵。
    AMAP_AUTO(
        "amap_auto", "高德车机版",
        listOf("com.autonavi.amapautp", "com.autonavi.amapauto", "com.autonavi.amapauto.car")
    ),
    BAIDU_AUTO("baidu_auto", "百度地图汽车版", listOf("com.baidu.naviauto", "com.baidu.navi")),
    AMAP_PHONE("amap_phone", "高德地图", listOf("com.autonavi.minimap")),
    BAIDU_PHONE("baidu_phone", "百度地图", listOf("com.baidu.BaiduMap")),
    TENCENT("tencent", "腾讯地图", listOf("com.tencent.map"));

    /** 这台机器上实际存在的包，没有则 null */
    fun installedPkg(ctx: Context): String? = pkgs.firstOrNull { pkg ->
        runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess
    }

    fun isInstalled(ctx: Context): Boolean = installedPkg(ctx) != null
}

/**
 * 导航动作的统一入口。
 *
 * 高德车机版那部分不是照文档写的 —— 文档讲的是手机版 amapuri://，车机版压根
 * 不认。这里的每条 URI 都是从它自己的 classes.dex 里反出来的，而且不是猜的：
 * 直接照着它家桌面小部件按钮的实现抄（AmapSchma.j / .n / .o 三个方法）。
 *
 *  arroundpoi?sourceApplication=X&keywords=加油站&timestamp=<ms>
 *      小部件"加油站""停车场"走的就是这条。坐标和 dev 参数压根没拼进去 ——
 *      它内部用当前定位做周边搜索，我们不需要自己有定位权限。
 *  settingHomeOrCompany?sourceApplication=X&settingtype=1&timestamp=<ms>
 *      settingtype=1 回家、=2 去公司，用的是高德自己存的收藏地址。
 *  route?slat&slon&sname&dlat&dlon&dname&dev=0&m=0
 *      真正带坐标的路线规划。
 *
 * 三个动作都要 setPackage + addCategory(DEFAULT) + FLAG_ACTIVITY_NEW_TASK，
 * 少一个高德都可能不认。
 */
object NavEngine {

    private const val SRC = "CarLauncher"

    // settingHomeOrCompany 里的 settingtype，来自高德自己的 WidgetGoHomeCompanyAction
    private const val AMAP_HOME = 1
    private const val AMAP_COMPANY = 2

    // 高德车机版 AutoWidgetReceiver 接收的 action（它自己桌面小部件用的那套）
    private const val AMAP_ACT_GO_HOME = "com.autonavi.amapauto.AUTO_WIDGET_GO_HOME"
    private const val AMAP_ACT_GO_COMPANY = "com.autonavi.amapauto.AUTO_WIDGET_GO_COMPANY"
    private const val AMAP_ACT_ADD_OIL = "com.autonavi.amapauto.AUTO_WIDGET_ADD_OIL"

    /**
     * 装了哪几家，按"车机版优先"排序。
     *
     * 结果缓存 30 秒：这里每家 2~3 个包名，一次问下来是十几次 getPackageInfo 的
     * binder 调用。以前首页卡片每重组一次就查一遍（nav 状态每秒都在推），
     * 主线程被这些查询切得七零八落，点卡片就"先愣一下"。
     * 装/卸载、换导航之后调 [invalidate] 打掉缓存即可。
     */
    @Volatile private var cacheAt = 0L
    @Volatile private var cacheApps: List<NavApp>? = null
    @Volatile private var cacheCurrent: NavApp? = null
    /** 应用 → 这台机器上真实存在的那个包名（一家地图有 2~3 个渠道包） */
    @Volatile private var cachePkgs: Map<NavApp, String> = emptyMap()
    private const val CACHE_MS = 30_000L

    private fun fresh(ctx: Context) {
        val pm = ctx.packageManager
        val apps = ArrayList<NavApp>(2)
        val pkgs = HashMap<NavApp, String>(4)
        for (a in NavApp.entries) {
            val p = a.pkgs.firstOrNull { runCatching { pm.getPackageInfo(it, 0) }.isSuccess }
            if (p != null) {
                apps.add(a)
                pkgs[a] = p
            }
        }
        val saved = NavApp.entries.firstOrNull { it.id == Prefs.getNavApp(ctx) }
        // 首页容器显式绑定的若本身是地图（例如设置里把容器默认应用选成百度地图），
        // 在没有单独指定过导航应用时也把它当作当前导航，避免容器显示百度、
        // 导航卡片动作却仍发给枚举里排在前面的高德。
        val bound = navAppForPackage(Prefs.containerApp(ctx))
        cacheApps = apps
        cachePkgs = pkgs
        cacheCurrent = when {
            saved != null && apps.contains(saved) -> saved
            bound != null && apps.contains(bound) -> bound
            else -> apps.firstOrNull()
        }
        cacheAt = android.os.SystemClock.elapsedRealtime()
    }

    /** 包名对应哪一家地图；非地图应用返回 null */
    fun navAppForPackage(pkg: String?): NavApp? =
        if (pkg.isNullOrBlank()) null
        else NavApp.entries.firstOrNull { pkg in it.pkgs }

    private fun ensureFresh(ctx: Context) {
        if (cacheApps == null || android.os.SystemClock.elapsedRealtime() - cacheAt >= CACHE_MS) {
            fresh(ctx)
        }
    }

    fun installed(ctx: Context): List<NavApp> {
        ensureFresh(ctx)
        return cacheApps ?: emptyList()
    }

    /**
     * 某个导航应用的真实包名。
     *
     * 走缓存，不在点击路径上再问一次 PackageManager —— 一次点击要问 2~3 个包名，
     * 虽然是毫秒级，但它发生在"点下去到 Intent 发出去"之间，能省就省。
     */
    fun pkgOf(ctx: Context, app: NavApp): String? {
        ensureFresh(ctx)
        return cachePkgs[app]
    }

    fun invalidate() {
        cacheApps = null
        cacheCurrent = null
        cachePkgs = emptyMap()
        cacheAt = 0L
    }

    /** 当前生效的导航。用户选过且还在就尊重；否则自动取第一个可用的 */
    fun current(ctx: Context): NavApp? {
        ensureFresh(ctx)
        return cacheCurrent
    }

    fun setCurrent(ctx: Context, app: NavApp) {
        Prefs.setNavApp(ctx, app.id)
        invalidate()
        // 默认导航切换要立刻清掉上一家地图的路况/导航数据，避免串台
        TrafficRepo.setDefaultSource(app.id, app.label)
        TrafficRepo.clearData()
    }

    /** 给 UI 显示的名字 */
    fun label(ctx: Context): String = current(ctx)?.label ?: "未装地图"

    fun hasAny(ctx: Context): Boolean = installed(ctx).isNotEmpty()

    // ---------------- 三个业务动作 ----------------

    /** 回家 */
    fun goHome(ctx: Context): Boolean = goFavorite(ctx, home = true)

    /** 去公司 */
    fun goCompany(ctx: Context): Boolean = goFavorite(ctx, home = false)

    private fun goFavorite(ctx: Context, home: Boolean): Boolean {
        val ok = sendFavorite(ctx, home)
        if (ok) com.example.carlauncher.scene.SceneHabits.requested(home)
        if (ok && current(ctx) == NavApp.AMAP_AUTO) AmapStatus.routeSubmitted()
        return ok
    }

    private fun sendFavorite(ctx: Context, home: Boolean): Boolean {
        val app = current(ctx)
        val name = if (home) "家" else "公司"
        // 高德车机版自带桌面小部件广播：GO_HOME / GO_COMPANY。
        // 这是官方入口，进的是它自己的收藏页；我们之前拼的
        // settingHomeOrCompany 深链在 9.5 上实测毫无反应。
        if (app == NavApp.AMAP_AUTO &&
            broadcastAmap(
                ctx,
                if (home) AMAP_ACT_GO_HOME else AMAP_ACT_GO_COMPANY
            )
        ) return true
        val uris = when {
            app == null -> listOf("geo:0,0?q=${Uri.encode(name)}")
            app == NavApp.AMAP_AUTO -> listOf(
                // 高德自己的收藏，最准的一条。timestamp 不能省，它靠这个判新旧。
                "androidauto://settingHomeOrCompany?sourceApplication=$SRC" +
                    "&settingtype=${if (home) AMAP_HOME else AMAP_COMPANY}" +
                    "&timestamp=${System.currentTimeMillis()}"
            )
            app == NavApp.AMAP_PHONE -> listOf(
                "amapuri://route/plan/?sourceApplication=$SRC&dname=${Uri.encode(name)}&dev=0&t=0"
            )
            app.isBaiduKind() -> listOf(
                "baidumap://map/navi?coord_type=gcj02&query=${Uri.encode(name)}&src=$SRC"
            )
            else -> listOf(
                "qqmap://map/routeplan?type=drive&to=${Uri.encode(name)}&referer=$SRC"
            )
        }
        return tryUris(ctx, uris, app) || tryUris(ctx, listOf("geo:0,0?q=${Uri.encode(name)}"), null)
    }

    fun searchOrRoute(ctx: Context, keyword: String) = NavPick.begin(ctx, keyword)

    /** 打开底图。选点前不向地图发送路线请求。 */
    fun showMap(ctx: Context): Boolean {
        val app = current(ctx) ?: return false
        if (app == NavApp.AMAP_AUTO) {
            val uri = "androidauto://rootmap?sourceApplication=$SRC"
            if (deliverOnPane(ctx, uri) || tryUris(ctx, listOf(uri), app)) return true
        }
        val pkg = pkgOf(ctx, app) ?: return false
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return start(ctx, intent, ensureOnPane(pkg))
    }

    fun preview(ctx: Context, hit: GeoLookup.Hit): Boolean {
        val app = current(ctx) ?: return false
        if (app != NavApp.AMAP_AUTO) return false
        val uri = "androidauto://viewMap?sourceApplication=$SRC&poiname=" +
            Uri.encode(hit.name) + "&lat=" + hit.lat + "&lon=" + hit.lon + "&dev=0"
        return deliverOnPane(ctx, uri) || tryUris(ctx, listOf(uri), app)
    }

    // ---------------- 定位缓存 ----------------

    private const val PREF_FIX = "nav_last_fix"

    private fun saveFix(ctx: Context, lat: Double, lon: Double) {
        runCatching {
            ctx.applicationContext.getSharedPreferences("nav", Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_FIX, "$lat,$lon,${System.currentTimeMillis()}")
                .apply()
        }
    }

    private fun loadFix(ctx: Context): Pair<Double, Double>? {
        return try {
            val v = ctx.applicationContext.getSharedPreferences("nav", Context.MODE_PRIVATE)
                .getString(PREF_FIX, null) ?: return null
            val p = v.split(",")
            if (p.size != 3) return null
            if (System.currentTimeMillis() - p[2].toLong() > 24L * 3600_000L) return null
            p[0].toDouble() to p[1].toDouble()
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 按关键词打开地图的搜索结果页（区别于 [search] 的周边类别搜索）。
     *
     * 高德车机版：searchBase + keywords。以前这里记着"关键词传不进去"，
     * 实测是能传的 —— 参数名就是 keywords，和 arroundpoi 一致。
     */
    fun searchByKeyword(ctx: Context, keyword: String): Boolean {
        val app = current(ctx)
        val kw = Uri.encode(keyword)
        if (app == NavApp.AMAP_AUTO) {
            val paneUri = "androidauto://searchBase?sourceApplication=$SRC" +
                "&timestamp=${System.currentTimeMillis()}&keywords=$kw"
            if (deliverOnPane(ctx, paneUri)) return true
        }
        val uris = when {
            app == null -> listOf("geo:0,0?q=$kw")
            app == NavApp.AMAP_AUTO -> listOf(
                "androidauto://searchBase?sourceApplication=$SRC" +
                    "&timestamp=${System.currentTimeMillis()}&keywords=$kw"
            )
            app == NavApp.AMAP_PHONE -> listOf(
                "amapuri://poi?sourceApplication=$SRC&keywords=$kw",
                "androidamap://poi?sourceApplication=$SRC&keywords=$kw"
            )
            app.isBaiduKind() -> listOf(
                "baidumap://map/place/search?query=$kw&src=$SRC"
            )
            else -> listOf("qqmap://map/search?keyword=$kw&referer=$SRC")
        }
        return tryUris(ctx, uris, app) || tryUris(ctx, listOf("geo:0,0?q=$kw"), null)
    }

    /** 搜一类地点：加油站、停车场、充电站……
     *
     * 高德车机版走 arroundpoi（三个 r，这个名字很怪但就是它），只要 keywords。
     * 不要给 lat/lon —— 它用自己当前的定位搜；我们塞进去的坐标反而会让它
     * 跑到一个空页面去。这是之前"点了没反应"的根因。
     */
    fun search(ctx: Context, keyword: String): Boolean {
        val app = current(ctx)
        val kw = Uri.encode(keyword)
        // 容器里那份活着，就在它进程内补一次 onNewIntent —— 实测直接出结果列表，
        // 不新建页面、不搬屏、不重启。这条能成就没必要再折腾系统启动流程了。
        if (app == NavApp.AMAP_AUTO) {
            val paneUri = "androidauto://arroundpoi?sourceApplication=$SRC&keywords=$kw"
            if (deliverOnPane(ctx, paneUri)) return true
        }
        val uris = when {
            app == null -> listOf("geo:0,0?q=$kw")
            app == NavApp.AMAP_AUTO -> listOf(
                // 车机版一共有四个搜索入口，反编译看过它们到底干了什么：
                //   searchBase  -> 只打开搜索页，case 11 里写死 PageJumpModel(pageType=1)，
                //                  根本不读 keywords，所以"页面开了但框是空的"；
                //   aloneSearch -> 同样只跳页（u(5003)），不带词；
                //   arroundpoi  -> cc.d() 里走 AndroidProtocolExe.nativeSearch，纯查询，
                //                  结果当数据回传，UI 展不展示由它自己决定 ——
                //                  这就是容器里"地图轻轻挪一下"的真相；
                //   poi         -> searchType=0 的关键词搜索，等于手机版 amapuri://poi，
                //                  是要出搜索结果的，和 TS10 上看到的现象对得上。
                "androidauto://poi?sourceApplication=$SRC&keywords=$kw&dev=0",
                // 兜底一：退成打开搜索页（至少页面切过去，用户自己敲字）
                "androidauto://searchBase?sourceApplication=$SRC" +
                    "&timestamp=${System.currentTimeMillis()}",
                // 兜底二：周边检索，不弹页但至少把周边加油站标到图上
                "androidauto://arroundpoi?sourceApplication=$SRC&keywords=$kw" +
                    "&timestamp=${System.currentTimeMillis()}"
            )
            app == NavApp.AMAP_PHONE -> listOf(
                "amapuri://poi?sourceApplication=$SRC&keywords=$kw",
                "androidamap://poi?sourceApplication=$SRC&keywords=$kw"
            )
            app.isBaiduKind() -> listOf(
                "baidumap://map/place/search?query=$kw&src=$SRC",
                "baidumap://map/geocoder?address=$kw&src=$SRC"
            )
            else -> listOf(
                "qqmap://map/search?keyword=$kw&referer=$SRC"
            )
        }
        return tryUris(ctx, uris, app) || tryUris(ctx, listOf("geo:0,0?q=$kw"), null)
    }

    /** 按坐标导航：这才是唯一能真正"点完就出发"的动作 */
    fun routeTo(
        ctx: Context,
        lat: Double,
        lon: Double,
        name: String,
        from: Pair<Double, Double>? = null
    ): Boolean {
        com.example.carlauncher.scene.SceneHabits.cancel()
        val app = current(ctx)
        val encoded = Uri.encode(name)
        // 同 search：容器里那份活着就直接让它自己算路，省掉整条启动流程
        if (app == NavApp.AMAP_AUTO) {
            val ruri = if (from != null) {
                val (slat, slon) = from
                "androidauto://route?sourceApplication=$SRC" +
                    "&slat=$slat&slon=$slon&sname=${Uri.encode("我的位置")}" +
                    "&dlat=$lat&dlon=$lon&dname=$encoded&dev=0&m=0"
            } else {
                "androidauto://route?sourceApplication=$SRC" +
                    "&dlat=$lat&dlon=$lon&dname=$encoded&dev=0&m=0"
            }
            if (deliverOnPane(ctx, ruri)) return true
        }
        val uris = when {
            app == null -> listOf("geo:$lat,$lon?q=$lat,$lon($encoded)")
            app == NavApp.AMAP_AUTO -> listOfNotNull(
                // 有 GPS 就显式给起点；万一定位还没热（冷启动头几秒），
                // 就不传 slat/slon，让高德用自己那份定位 —— 它一直在请求更新，
                // 这种情况下比我们传给它的空值可靠。绝不能拿目的地坐标兜底，
                // 那会让起终点重合，高德认为没路可算，只停在主界面。
                if (from != null) {
                    val (slat, slon) = from
                    "androidauto://route?sourceApplication=$SRC" +
                        "&slat=$slat&slon=$slon&sname=${Uri.encode("我的位置")}" +
                        "&dlat=$lat&dlon=$lon&dname=$encoded&dev=0&m=0"
                } else {
                    "androidauto://route?sourceApplication=$SRC" +
                        "&dlat=$lat&dlon=$lon&dname=$encoded&dev=0&m=0"
                }
            )
            app == NavApp.AMAP_PHONE -> listOf(
                "amapuri://route/plan/?sourceApplication=$SRC&dlat=$lat&dlon=$lon&dname=$encoded&dev=0&t=0"
            )
            app.isBaiduKind() -> listOf(
                "baidumap://map/direction?destination=name:$encoded|latlng:$lat,$lon" +
                    "&mode=driving&coord_type=gcj02&src=$SRC"
            )
            else -> listOf(
                "qqmap://map/routeplan?type=drive&tocoord=$lat,$lon&to=$encoded&referer=$SRC"
            )
        }
        return tryUris(ctx, uris, app) || tryUris(ctx, listOf("geo:$lat,$lon?q=$encoded"), null)
    }

    /**
     * "设置目的地"：不能只是把地图 App 拉起来，得直接落到目的地输入态。
     *
     * 高德小部件上那个"设目的地"按钮发的是 searchBase（见 AmapSchma.n，日志里
     * 叫 goSetDestination）。只 startActivity 主界面的话用户还得自己找搜索框，
     * 等于没做。
     */
    fun open(ctx: Context): Boolean {
        val app = current(ctx) ?: return false
        val pkg = pkgOf(ctx, app) ?: return false
        // 目标屏同样要按"它现在到底在哪块屏"来定，别把主屏全屏的实例拉回容器
        val dsp = if (com.example.carlauncher.util.VirtualPane.zoomed) -1 else ensureOnPane(pkg)
        fun started(ok: Boolean): Boolean {
            if (ok && dsp > 0) showPaneNav(ctx)
            return ok
        }
        if (app == NavApp.AMAP_AUTO) {
            // 先进目的地输入态；这条不认再退到只打开主界面
            // 容器里那份活着就走进程内投递，实测能把搜索页直接翻出来且不搬屏
            val searchUri = "androidauto://searchBase?sourceApplication=$SRC" +
                "&timestamp=${System.currentTimeMillis()}"
            if (deliverOnPane(ctx, searchUri)) return true
            if (tryUris(
                    ctx,
                    listOf(searchUri),
                    app
                )
            ) return true
            val direct = Intent().apply {
                setClassName(pkg, "com.autonavi.amapauto.MainMapActivity")
                addCategory(Intent.CATEGORY_DEFAULT)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (started(start(ctx, direct, dsp))) return true
        }
        val main = Intent(Intent.ACTION_MAIN).apply {
            setPackage(pkg)
            addCategory(Intent.CATEGORY_LAUNCHER)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (started(start(ctx, main, dsp))) return true
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return started(start(ctx, launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), dsp))
    }

    // ---------------- 内部 ----------------

    private fun NavApp.isBaiduKind(): Boolean =
        this == NavApp.BAIDU_AUTO || this == NavApp.BAIDU_PHONE

    /**
     * 拿一次当前坐标，作为导航起点。
     *
     * 只调 getLastKnownLocation 是不够的：桌面从来没有请求过定位更新，系统的
     * "Last Known Locations" 一直是空的（dumpsys location 实拍为空，权限却是
     * granted=true）。所以这里主动 requestLocationUpdates 要一次，拿到就摘掉。
     * 必须跑在后台线程 —— 调用方的 searchOrRoute 里就是这么用的。
     */
    private fun currentLocation(ctx: Context, timeoutMs: Long): Pair<Double, Double>? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null

        if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
        cachedLocation(ctx,lm)?.let { return it }

        val latch = CountDownLatch(1)
        var got: Location? = null
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                got = location
                latch.countDown()
            }

            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }

        return try {
            listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            ).forEach { p ->
                // passive 不参与"定位开关"，isProviderEnabled 经常直接返回 false，
                // 但它其实是最好使的一条：高德/系统导航一直在请求定位，passive
                // 能立刻把它们的点转给我们。所以它不查开关，无条件挂上。
                val usable = p == LocationManager.PASSIVE_PROVIDER ||
                    runCatching { lm.isProviderEnabled(p) }.getOrDefault(false)
                if (usable) {
                    runCatching {
                        lm.requestLocationUpdates(p, 0L, 0f, listener, Looper.getMainLooper())
                    }.onFailure {
                        Log.w("NavEngine", "注册 $p 失败：${it.javaClass.simpleName} ${it.message}")
                    }
                } else {
                    Log.i("NavEngine", "$p 未启用，跳过")
                }
            }
            Log.i("NavEngine", "等待定位 ${timeoutMs}ms")
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            got?.let { it.latitude to it.longitude }
        } catch (e: Exception) {
            Log.w("NavEngine", "定位异常：${e.javaClass.simpleName} ${e.message}")
            null
        } finally {
            runCatching { lm.removeUpdates(listener) }
        }
    }

    /** 系统缓存里的点，超过 10 分钟就当他没有（车可能已经开出去几十公里） */
    private fun cachedLocation(ctx: Context, lm: LocationManager): Pair<Double, Double>? {
        if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
        var best: Location? = null
        listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).forEach { p ->
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: return@forEach
            if (System.currentTimeMillis() - loc.time > 10 * 60_000L) return@forEach
            if (best == null || loc.time > best!!.time) best = loc
        }
        return best?.let { it.latitude to it.longitude }
    }

    /**
     * 走高德车机版自己的 widget 广播投递。
     *
     * 高德在 manifest 里注册了 AutoWidgetReceiver，声明接收
     * AUTO_WIDGET_GO_HOME / GO_COMPANY / ADD_OIL / PARK 这一组 action ——
     * 就是它给桌面小部件准备的官方入口，进去的是它自己的原生页面，
     * 不用我们猜 scheme，也不会出现"投了但停在主界面"。
     *
     * 代价和深链一样：receiver 收到广播后会自己 startActivity，而 receiver
     * 没有屏归属，AMS 按默认屏（display 0）处理，于是整个 task 被拉到主屏。
     * 所以投完之后仍然要 keepOnPane 把它整栈搬回容器。
     */
    /**
     * 同屏投递能不能用 —— 就是"容器系统注入"那一行显示已生效。
     *
     * 缺任何一条（开关关着 / 模块没装 / 装了没启用没重启）都回落到 main 版的老路
     * （root 直投 + 带 --display 起）：老路在没补丁的系统上顶多"投了不翻页"，
     * 不会把整屏顶掉、也不会重建地图进程；而新路径是把一条不带 display 的普通
     * startActivity 发出去，没补丁时系统按默认屏 0 处理，直接把高德搬到主屏。
     */
    private fun injectUsable(ctx: Context): Boolean {
        val ready = com.example.carlauncher.util.PaneInject.state(ctx) ==
            com.example.carlauncher.util.PaneInject.READY
        if (!ready) Log.i("NavEngine", "注入没生效，走老路")
        return ready
    }

    /**
     * 把一条 scheme 直接喂给容器里那份高德，由它自己完成页面切换。
     *
     * 前提：它确实活着并且在容器屏上。不在就返回 false，让调用方走冷启动
     * 那条老路（虽然慢，但那是唯一还能出结果的路径）。
     */
    private fun deliverOnPane(ctx: Context, uri: String): Boolean {
        val pkg = pkgOf(ctx, NavApp.AMAP_AUTO) ?: return false
        // 先按普通字段判断有没有容器屏：标准模式没有容器时直接走普通 Intent，
        // 不去碰 PaneInject 的状态探测（它会读 root 心跳，不该在无 Root 时触发）。
        if (com.example.carlauncher.util.VirtualPane.zoomed) return false
        val target = runCatching { ensureOnPane(pkg) }.getOrDefault(-1)
        if (target <= 0) return false
        // 有容器屏才尝试进程内同屏投递；没有 PaneHook 就走后面的普通路径
        if (!injectUsable(ctx)) return false
        val onPane = runCatching {
            com.example.carlauncher.util.VirtualPane.taskIdOn(pkg, target) > 0
        }.getOrDefault(false)
        if (!onPane) {
            Log.i("NavEngine", "容器里没有在跑的地图，放弃进程内投递")
            return false
        }
        return runCatching {
            // 实验分支：不再往应用进程里塞广播，走一次正常的 startActivity，
            // 由 system_server 侧的同屏投递（PaneHook）把 intent 交给容器里那份实例。
            // 这样桌面侧不依赖"高德的进程内接收器"，任何应用都能按同样方式收外部启动。
            val i = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri))
            i.setPackage(pkg)
            i.addCategory(Intent.CATEGORY_DEFAULT)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            Log.i("NavEngine", "系统同屏投递")
            true
        }.getOrDefault(false)
    }

    /**
     * 是否允许把投递/搬移交给 Root 通道。
     *
     * 不按“设备有没有 Root”或“开没开容器模式”来选路：先看投递目标是不是容器虚拟屏
     * （target > 0），再用 [NavDeliveryProbe] 的检测结果判断当前 ROM 的跨屏投递
     * 是否确实需要 Root。主屏上的导航卡片（target <= 0）永远走普通 Intent/广播，
     * 即使 TS10 已经有 Root 也不会碰 su；只有检测确认跨屏受限、且用户已授权
     * Root 时，才用 Root 辅助容器屏投递。
     */
    private fun rootDeliveryAllowed(ctx: Context, target: Int): Boolean {
        if (target <= 0) return false
        if (!NavDeliveryProbe.crossDisplayNeedsRoot(ctx, target)) return false
        return RootShell.isKnownRooted()
    }

    @android.annotation.SuppressLint("WrongConstant") // FLAG_RECEIVER_INCLUDE_BACKGROUND is absent in the public SDK.
    private fun broadcastAmap(ctx: Context, action: String): Boolean {
        val pkg = pkgOf(ctx, NavApp.AMAP_AUTO) ?: return false
        val fullscreen = com.example.carlauncher.util.VirtualPane.zoomed
        val rawTarget = if (fullscreen) -1 else ensureOnPane(pkg)
        val target = if (rawTarget > 0) rawTarget else -1
        val rootAllowed = target > 0 && rootDeliveryAllowed(ctx, target)

        // 投之前先确保它在容器屏，否则搬回时没有落点。
        // 这些 task 查询/搬移本身就是 root 操作，只有 rootAllowed 时才走。
        if (rootAllowed) {
            // 先按"它到底在不在容器屏的栈分组里"判一次。这里不用 whereIs：
            // whereIs 认的是 task 归属，容器屏上常年挂着的那个同名空壳锚点
            // 会让它把"已经在容器里"判成"不在"，于是每次点按钮都白跑一趟
            // backToPane —— 那一步会重新 startAnchor，锚点一起来就把主屏
            // 焦点抢走一瞬间，桌面跟着重绘，屏幕白闪一下。
            val alreadyOnPane = runCatching {
                com.example.carlauncher.util.VirtualPane.taskIdOn(pkg, target) > 0
            }.getOrDefault(false)
            if (!alreadyOnPane) {
                val where = runCatching {
                    com.example.carlauncher.util.VirtualPane.whereIs(pkg)
                }.getOrDefault("")
                val onPane = where.isNotBlank() &&
                    com.example.carlauncher.util.VirtualPane.isOn(where, target)
                if (where.isNotBlank() && !onPane) {
                    runCatching {
                        com.example.carlauncher.util.VirtualPane.backToPane(pkg, target)
                    }
                }
            }
        }

        val ok = runCatching {
            val i = Intent(action).setPackage(pkg)
            // 高德这时多半在后台，不带这个 flag 会被 Android 10 的后台广播限制拦掉
            i.addFlags(0x01000000) // FLAG_RECEIVER_INCLUDE_BACKGROUND
            ctx.sendBroadcast(i)
            true
        }.getOrDefault(false)

        Log.i("NavEngine", "广播 ${action.substringAfterLast('.')} -> $pkg ok=$ok target=$target")
        if (ok && target > 0) {
            showPaneNav(ctx)
            if (rootAllowed) keepOnPane(pkg, target)
        }
        return ok
    }

    private fun tryUris(ctx: Context, uris: List<String>, app: NavApp?): Boolean {
        val pkg = app?.let { pkgOf(ctx, it) }
        // 容器应用正以「主屏全屏」方式跑着（用户点了全屏 / 桌面直接点开它）时，
        // 它的 task 在主屏 display 0 上。这时候还按容器屏投递，`am start --display N`
        // 会把那个 task 整体搬到虚拟屏 —— 用户看到的就是"一导航，全屏被强制切走"。
        // 全屏态一律按主屏处理，让前台那个实例收 onNewIntent。
        val fullscreen = com.example.carlauncher.util.VirtualPane.zoomed
        val target = if (fullscreen) -1 else ensureOnPane(pkg)

        // 链接要投给"容器里那一份"，不是主屏那一份。
        //
        // 桌面的容器被重建（桌面重启、退出全屏、系统的 task 迁移）之后，地图
        // 常常被留在了主屏上。这时候直接把链接投过去，系统会照着"它已经在主屏"
        // 把地图整块拉到前面 —— 用户点一下首页的加油站，整屏被地图顶掉。
        // 所以先确认它在容器屏，不在就先搬回来，然后再投。搬这一下走的是
        // daemon 的 binder，几十毫秒，用户看到的是地图在容器里动。
        if (pkg != null && target > 0 && !fullscreen) {
            val alreadyOnPane = runCatching {
                com.example.carlauncher.util.VirtualPane.taskIdOn(pkg, target) > 0
            }.getOrDefault(false)
            if (alreadyOnPane) {
                // 已经在容器里，一步都不用动
            } else {
            val where = runCatching {
                com.example.carlauncher.util.VirtualPane.whereIs(pkg)
            }.getOrDefault("")
            val onPane = where.isNotBlank() &&
                com.example.carlauncher.util.VirtualPane.isOn(where, target)
            if (where.isNotBlank() && !onPane) {
                val moved = runCatching {
                    com.example.carlauncher.util.VirtualPane.backToPane(pkg, target)
                }.getOrDefault(false)
                Log.i("NavEngine", "投递前把 $pkg 从 display=$where 搬回容器 moved=$moved")
            }
            }
        }

        // 有包名就先用 root 身份直投。桌面大多数时候在后台（用户正看着高德/视频），
        // 普通 startActivity 会被系统的"后台启动限制"静默丢弃 —— 调用返回成功，
        // 目标界面却纹丝不动。语音说"导航去万达广场"没反应就是这么来的（实测：
        // 日志里连一条投递记录都没有）。root 不受这条限制，常驻 daemon 直投
        // 十几毫秒，比 fork 一个 am 快得多。
        if (pkg != null && rootDeliveryAllowed(ctx, target)) {
            val d = if (target > 0) target else 0
            for (uri in uris) {
                if (startViaRoot(ctx, uri, pkg, d)) {
                    if (d > 0) showPaneNav(ctx)
                    return true
                }
            }
        }

        // root 不可用（没授予 / daemon 起不来）才退回普通投递
        for (uri in uris) {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
                if (pkg != null) setPackage(pkg)
                // 高德自己发时一定带 DEFAULT，缺了它部分入口不认
                addCategory(Intent.CATEGORY_DEFAULT)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val d = if (fullscreen) -1 else target
            if (start(ctx, i, d)) {
                if (d > 0) showPaneNav(ctx)
                return true
            }
        }
        return false
    }

    /**
     * 导航落在容器屏上时，把桌面叫回前台并切到首页。
     *
     * 容器里的高德跑在虚拟屏上，物理屏显示的是桌面自己 —— 用户当时可能在
     * 音乐页、应用页，或者干脆在别的 app 里。导航其实已经在容器里开始了，
     * 但他看不到，感觉就是"说了没反应"。这里把桌面拉到前台、翻回首页，
     * 容器的画面自然就露出来。
     *
     * 全屏态不发这条：那时高德本来就在主屏前台，硬叫桌面会把全屏顶掉。
     */
    private fun showPaneNav(ctx: Context) {
        // 按钮就是从桌面首页上点下来的：桌面本来就在最前面，这时候再发一次
        // REORDER_TO_FRONT，系统会让 MainActivity 走一遍 onPause → onStart，
        // 而 onStart 那边要把虚拟屏的输出面重新接一次 —— 摘掉到挂回来这几十
        // 毫秒里容器没有画面，整屏还要重绘一次，用户看到的就是"点一下按钮，
        // 屏幕白闪一下"。这种情况什么都不用做，容器本来就在眼前。
        if (ctx is com.example.carlauncher.MainActivity) return
        if (com.example.carlauncher.data.AppPanes.desktopVisible) return
        runCatching {
            val i = Intent(ctx, com.example.carlauncher.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                putExtra("nav_page", true)
            }
            ctx.startActivity(i)
        }
    }

    /**
     * 这个包现在到底该往哪块屏投。
     *
     * 光看 [launchDisplay] 不够：应用可能已经被搬到主屏全屏运行（系统把 task
     * 迁走了），而容器那块的屏号还留在变量里。按屏号硬投，`am start --display N`
     * 会把主屏那个 task 整体拉回虚拟屏 —— 全屏就这么被"切出去"了。
     *
     * 所以投之前问一句"它现在挂在哪块屏上"：只挂主屏（0）的就返回 -1（走主屏），
     * 同时挂在两块屏（残留）或者查不到时保持原来的容器屏号。
     * 这次查询走的是栈快照缓存，正常情况下不额外起进程。
     */
    private fun ensureOnPane(pkg: String?): Int {
        val d = launchDisplay
        if (d <= 0 || pkg == null) return d
        // 只说"投容器屏"，不再因为"它现在挂在主屏"就改投主屏。
        //
        // 以前那条 -1 分支的本意是"别把全屏的实例拽回容器"，但它判断不出来
        // 应用到底是"用户主动开成了全屏"还是"桌面重启/容器重建时被系统迁回主屏"。
        // 后一种一旦被判成主屏，链接就投在主屏上，高德原地变全屏 ——
        // 用户点一下首页的加油站，整块屏幕被地图顶掉。
        // 真正的全屏态由 VirtualPane.zoomed 单独判（tryUris 里已处理），
        // 这里只管把链接交到容器屏，剩下的归系统。
        return d
    }

    /**
     * 用 root 身份把一条深度链接投到指定屏上的高德。
     *
     * 两级：
     *   1. 常驻 root 进程 binder 直投（uid=0 不受"跨屏改投"限制），十几毫秒；
     *   2. 失败了才退回 `am start --display`：能成，但要 fork 一个 JVM，
     *      这台车机上 0.6~1.2 秒 —— 这是"点完回家要等一秒高德才动"的来源。
     * 成功回显两种（只有第 2 级才有）：
     *   Starting: ...                                    新 task/新实例
     *   Warning: ... intent has been delivered to ...    已在前台的实例收到 onNewIntent
     * 后者同样算成功 —— 高德在容器里跑着时走的就是它。
     */
    /**
     * 投递后盯住容器，别让应用留在主屏。
     *
     * 这台 ROM 在目标 resume 之后会补一刀 launchToSide，把 task 整块侧拉到主屏
     * （events 里是 `am_remove_task[...,launchToSide]`）。这一刀在应用侧挡不住，
     * 只能在它落下后把 task 搬回容器栈 —— 用 dumpsys 的 `Display #N` 分组判断
     * 位置（StackInfo.displayId 在这台机器上恒为 0，拿它判断会把容器里的应用
     * 认成在主屏，然后来回搬）。
     */
    private fun keepOnPane(pkg: String, displayId: Int) {
        if (displayId <= 0) return
        Thread {
            val until = System.currentTimeMillis() + 1500
            var moves = 0
            while (System.currentTimeMillis() < until && moves < 4) {
                val tid = runCatching { com.example.carlauncher.util.VirtualPane.taskIdOn(pkg, displayId) }
                    .getOrDefault(-1)
                if (tid > 0) return@Thread
                val moved = runCatching {
                    com.example.carlauncher.util.VirtualPane.backToPane(pkg, displayId)
                }.getOrDefault(false)
                if (moved) moves++
                android.os.SystemClock.sleep(120)
            }
            Log.i("NavEngine", "keepOnPane 收工 $pkg display=$displayId 搬了 $moves 次")
        }.apply { isDaemon = true; name = "nav-keep" }.start()
    }

    private fun startViaRoot(ctx: Context, uri: String, pkg: String, displayId: Int): Boolean {
        val t0 = System.currentTimeMillis()
        // 容器那块屏的栈号：带上它，系统在这个栈里找实例、走 onNewIntent；
        // 不带就变成"先把 task 切到主屏前台再处理"——用户看到整屏被地图顶掉。
        val stackId = if (displayId > 0)
            runCatching { com.example.carlauncher.util.VirtualPane.paneStack(displayId) }
                .getOrDefault(-1) else -1
        val fast = runCatching {
            val d = com.example.carlauncher.util.InputDaemon
            if (d.ready || d.ensure(ctx)) {
                d.startUri(pkg, uri, displayId, stackId)?.startsWith("OK") == true
            } else {
                false
            }
        }.getOrDefault(false)
        Log.i(
            "NavEngine",
            "URI 直投 display=$displayId stack=$stackId fast=$fast " +
                "${System.currentTimeMillis() - t0}ms"
        )
        if (fast) {
            keepOnPane(pkg, displayId)
            return true
        }

        val t1 = System.currentTimeMillis()
        val cmd = "am start --display $displayId" +
            " -a android.intent.action.VIEW" +
            " -c android.intent.category.DEFAULT" +
            " -d '$uri' -p $pkg 2>&1 | tail -3"
        val out = runCatching { RootShell.exec(cmd, 20) }.getOrNull() ?: return false
        val ok = out.contains("Starting:") || out.contains("delivered to")
        if (!ok) Log.w("NavEngine", "投递失败 display=$displayId :: $out")
        else Log.i("NavEngine", "am 兜底 ${System.currentTimeMillis() - t1}ms")
        return ok
    }

    /**
     * 启动统一从这里走。
     *
     * 容器改成虚拟屏之后，"回家/设置目的地"这类 Intent 必须投到容器那块屏上，
     * 否则会在主屏另起一个高德（或者把容器里的那个拽到主屏），用户看到的就是
     * "点了按钮，左边的地图没动"。显示号由桌面在容器打开时填进来。
     */
    @Volatile
    var launchDisplay: Int = -1

    private fun start(ctx: Context, i: Intent, display: Int = launchDisplay): Boolean {
        val d = display
        // 全屏态下 app 的 task 在主屏，不能再套容器的 displayId，
        // 否则系统会把主屏那个 task 搬回虚拟屏（= 全屏被踢掉）
        if (d > 0 && !com.example.carlauncher.util.VirtualPane.zoomed) {
            val ok = runCatching {
                val opts = android.app.ActivityOptions.makeBasic()
                opts.setLaunchDisplayId(d)
                ctx.startActivity(i, opts.toBundle())
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return runCatching { ctx.startActivity(i); true }.getOrDefault(false)
    }
}
