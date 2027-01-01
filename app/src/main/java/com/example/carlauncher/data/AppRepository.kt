package com.example.carlauncher.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/** 一个已安装、可启动的应用 */
data class AppInfo(
    val label: String,
    val packageName: String,
    val icon: ImageBitmap?,
    val category: Int = -1,
)

/**
 * 把图标一次性裁成统一圆角，之后当普通位图用。
 *
 * 为什么不在列表里裁：Canvas 上每个图标每帧做一次 clipPath，实测应用页
 * 上下滑动时中位帧多 2ms、99th 从 28ms 抬到 38ms。原厂图标形状本来就杂
 * （方角 / 自带圆角 / 圆盘），统一轮廓又必须做，那就把它挪到加载这一次：
 * 枚举时裁完存缓存，滚动时零裁切开销。
 *
 * 半径取短边的 24%，和底栏贴片、应用页原来的画布裁切一致。
 */
internal fun Bitmap.roundCorners(ratio: Float = 0.24f): Bitmap {
    val w = width
    val h = height
    if (w <= 0 || h <= 0) return this
    val r = minOf(w, h) * ratio
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val path = Path().apply {
        addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, Path.Direction.CW)
    }
    canvas.clipPath(path)
    canvas.drawBitmap(this, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG))
    return out
}

/**
 * 设备上所有可启动应用。
 *
 * 之前"找不到高德"的根因就是没有这一层：直接按写死的包名去试，
 * 装没装、装的是哪个导航、用户想用哪个，全都没法感知。
 */
object AppRepository {

    private const val TAG = "AppRepository"

    /**
     * 全量枚举很贵：PackageManager 的 query + 每个应用的 label/icon 解析，
     * 在这台车机上实测接近 1 秒。应用清单只会在装/卸/换主题时变，
     * 所以缓存不再用 10 秒短 TTL，而是常驻内存 + 广播失效；
     * 保留 5 分钟兜底重扫，防止极少数收不到广播的情况。
     */
    private const val CACHE_TTL_MS = 5 * 60_000L

    private data class Snapshot(val entries: List<AppInfo>, val byPackage: Map<String, AppInfo>,
                                val icons: String?, val loadedAt: Long)
    private data class VoiceLabels(val entries: List<AppInfo>, val loadedAt: Long)
    @Volatile private var voiceLabels: VoiceLabels? = null
    @Volatile private var snapshot: Snapshot? = null
    @Volatile private var generation = 0L
    private val scanLock = Any()
    private var watcherStarted = false

    /** 应用列表失效信号：装/卸/换主题时递增，界面据此重新读取 */
    val version = mutableIntStateOf(0)

    /**
     * 进程启动时调一次：
     * 1. 注册包变化广播，后台提前作废缓存；
     * 2. 在后台线程预热应用列表，用户第一次点开应用面板时直接命中内存。
     */
    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (!watcherStarted) {
            watcherStarted = true
            val rx = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    if (i?.data?.schemeSpecificPart == SystemLiveWallpaper.OWN_PKG) {
                        if (i.action == Intent.ACTION_PACKAGE_REMOVED && !i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
                            Wallpaper.setLakeStill(app, false)
                        } else if (i.action == Intent.ACTION_PACKAGE_REPLACED && Wallpaper.lakeStill(app)) {
                            Wallpaper.onSystemWallpaperChanged()
                        }
                    }
                    invalidate()
                }
            }
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
            runCatching { app.registerReceiver(rx, f) }
        }
        Thread {
            runCatching { load(app) }
        }.apply { isDaemon = true; name = "app-list-warm" }.start()
    }

    /** 包变化后清缓存，并通知正在显示应用列表的界面刷新 */
    @Synchronized
    fun invalidate() {
        generation++
        snapshot = null
        voiceLabels = null
        version.intValue = version.intValue + 1
    }

    /** 同步取缓存（主题图标目录对得上才可用），让首次打开面板直接有内容 */
    fun cached(ctx: Context): List<AppInfo>? {
        val value = snapshot ?: return null
        return value.entries.takeIf { value.icons == com.example.carlauncher.theme.ThemeIcons.dirOf(ctx) }
    }

    private fun fresh(icons: String?): Snapshot? = snapshot?.takeIf {
        it.icons == icons && SystemClock.elapsedRealtime() - it.loadedAt in 0L until CACHE_TTL_MS
    }

    /** 扫描之间串行，读缓存、包变化与主题失效无需等待 PackageManager 或图片解码。 */
    fun load(ctx: Context, force: Boolean = false): List<AppInfo> {
        if (!force) fresh(com.example.carlauncher.theme.ThemeIcons.dirOf(ctx))?.let { return it.entries }
        return synchronized(scanLock) {
            val start = generation
            val icons = com.example.carlauncher.theme.ThemeIcons.dirOf(ctx)
            if (!force) fresh(icons)?.let { return it.entries }
            val list = scan(ctx, icons)
            val result = Snapshot(list, list.associateBy { it.packageName }, icons, SystemClock.elapsedRealtime())
            synchronized(this) {
                if (start == generation) {
                    snapshot = result
                    voiceLabels = null
                }
            }
            list
        }
    }

    /** 语音匹配只需要名字和包名。冷启动时不用等全部图标解码完成。 */
    fun namesForVoice(ctx: Context): List<AppInfo> {
        val start = generation
        val now = SystemClock.elapsedRealtime()
        snapshot?.takeIf { now - it.loadedAt in 0L until CACHE_TTL_MS }?.let { return it.entries }
        voiceLabels?.takeIf { now - it.loadedAt in 0L until CACHE_TTL_MS }?.let { return it.entries }
        val names = scan(ctx, null, labelsOnly = true)
        synchronized(this) {
            // 不用名称列表覆盖带图标的桌面快照，也不回填扫描期间已经失效的数据。
            if (generation == start && (snapshot?.loadedAt ?: -1L) < now) {
                voiceLabels = VoiceLabels(names, SystemClock.elapsedRealtime())
            }
        }
        return names
    }

    private fun scan(ctx: Context, iconDir: String?, labelsOnly: Boolean = false): List<AppInfo> {
        val t0 = SystemClock.elapsedRealtime()
        val pm = ctx.packageManager
        val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val resolved = pm.queryIntentActivities(probe, 0)

        // 先按包名去重再解析图标：一个包可能注册多个 LAUNCHER Activity，
        // 原来每个入口都会先 loadIcon + 裁剪一次，重复白做。
        val list = resolved.mapNotNull { ri ->
            val pkg = ri.activityInfo.packageName
            if (pkg == ctx.packageName) null else ri
        }.distinctBy { it.activityInfo.packageName }
            .mapNotNull { ri ->
                val pkg = ri.activityInfo.packageName
                runCatching {
                    AppInfo(
                        label = ri.loadLabel(pm).toString().ifBlank { pkg },
                        packageName = pkg,
                        category = ri.activityInfo.applicationInfo?.category ?: -1,
                        icon = if (labelsOnly) null else com.example.carlauncher.theme.ThemeIcons.bitmap(iconDir, pkg)?.asImageBitmap()
                            ?: runCatching {
                                ri.loadIcon(pm).toBitmap(72, 72).roundCorners().asImageBitmap()
                            }.getOrNull()
                    )
                }.getOrNull()
            }
            .sortedBy { it.label.lowercase() }

        Log.i(TAG, "load(labelsOnly=$labelsOnly): ${list.size} apps in ${SystemClock.elapsedRealtime() - t0}ms")
        return list
    }

    /** 查单个应用（主页绑定卡片只需要这一个，不必枚举全量） */
    fun iconOf(ctx: Context, pkg: String): AppInfo? = runCatching {
        fresh(com.example.carlauncher.theme.ThemeIcons.dirOf(ctx))?.byPackage?.get(pkg)?.let { return it }
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val appInfo = pm.getApplicationInfo(pkg, 0)
        AppInfo(
            label = pm.getApplicationLabel(appInfo).toString().ifBlank { pkg },
            packageName = pkg,
            category = appInfo.category,
            icon = com.example.carlauncher.theme.ThemeIcons.bitmap(
                com.example.carlauncher.theme.ThemeIcons.dirOf(ctx), pkg
            )?.asImageBitmap() ?: runCatching {
                pm.getApplicationIcon(appInfo).toBitmap(72, 72).roundCorners().asImageBitmap()
            }.getOrNull()
        )
    }.getOrNull()

    /**
     * 入口覆盖表。
     *
     * 有些新版车机应用把"手机遥控/引导"那层壳注册成了唯一的 LAUNCHER，
     * 真正的主界面反而没有 MAIN 过滤器。点图标起的是那层壳：壳一亮相就
     * finish，再自己去 start 真主界面 —— 但那一次 startActivity 发生在应用
     * 内部，不带屏号，于是被系统按默认投到主屏（display 0），容器屏上永远
     * 是空的，看起来就是"一打开就退出"。
     *
     * 高德 9.5 正是这样：LAUNCHER = com.autonavi.auto.remote.fill.UsbFillActivity，
     * 真地图 = com.autonavi.amapauto.MainMapActivity（exported=true，可以显式起）。
     * 显式指定真主界面，就把这一层壳整段绕过去了。
     */
    private val ENTRY_OVERRIDE: Map<String, String> = mapOf(
        "com.autonavi.amapauto" to "com.autonavi.amapauto.MainMapActivity",
    )

    /** 需要绕开壳时返回真入口类名，否则 null。容器启动那边也用这个。 */
    fun entryOverride(pkg: String): String? = ENTRY_OVERRIDE[pkg]

    fun launchIntent(ctx: Context, pkg: String): Intent? {
        val over = ENTRY_OVERRIDE[pkg]
        val i = if (over != null) {
            Intent().setComponent(android.content.ComponentName(pkg, over))
        } else {
            ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return null
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return i
    }


    /**
     * 打开应用。
     *
     * 容器模式：进的是那个**固定的双格容器页**，这个应用绑到左格，
     * 右格保留用户上次绑的（默认是音乐）。格子的位置是布局本身定死的，
     * 不随应用变化 —— 换应用只换格子里跑的东西，格子不动。
     * 容器里起不来会停在容器页并显示原因，用户可以点「全屏」在主屏打开。
     * 前置判一次 root，是为了避免"白闪一下又弹回来"。
     */
    fun launch(ctx: Context, pkg: String): Boolean {
        // 记一笔"这是人点的"：开机守护据此区分自启应用和用户主动打开
        com.example.carlauncher.util.UserLaunch.mark()
        // 多窗口这一套（虚拟屏嵌桌面 / 自由窗口 / 双格分屏）暂时停用：
        // 除首页容器外，一切应用都按系统默认的全屏打开。
        //
        // 原因不是"懒得做"，是这套东西在这台 ROM 上代价太高：跨屏启动要被
        // 系统静默改投主屏、容器里的触摸得靠 root 逐条注入、输入法还只认
        // 主屏。首页容器那条路继续用虚拟屏，其余一律全屏，稳定优先。
        // 分屏以后要恢复，从这里和 DockBar 的入口一起加回来即可。
        return launchFullscreen(ctx, pkg)
    }

    /** Only wire this to explicit taps. Restores and automatic launches must not train the assistant. */
    fun launchFromTap(ctx: Context, pkg: String): Boolean {
        com.example.carlauncher.util.UserLaunch.mark()
        return launchFullscreen(ctx, pkg, fromTap = true)
    }

    /** 旧的多窗口启动逻辑，保留着但当前不走（见 launch 里的说明） */
    @Suppress("unused")
    private fun launchWindowed(ctx: Context, pkg: String): Boolean {
        val rootOk = runCatching { com.example.carlauncher.util.RootShell.isRooted(ctx) }
            .getOrDefault(false)
        val mode = Prefs.launchMode(ctx, pkg)

        // ---- 用户在设置里点名的应用：按他指定的方式起，不再自己猜 ----
        if (mode == Prefs.MODE_FREE && rootOk) {
            // 自由窗口起不来（极少数 ROM 不认 windowingMode）就退回全屏，
            // 别让用户看到"点了没反应"，那时候应用其实已经在前台了。
            val ok = com.example.carlauncher.util.FreeformLauncher.launchFreeform(ctx, pkg)
            return if (ok) true else launchFullscreen(ctx, pkg)
        }
        if (mode == Prefs.MODE_VIRT && rootOk) {
            return AppPanes.open(ctx, pkg)
        }
        if (mode == Prefs.MODE_FULL) {
            return launchFullscreen(ctx, pkg)
        }

        if (Prefs.isContainerMode(ctx) && rootOk) {
            // 容器模式下不另起页面：把应用挂到桌面内嵌的应用层上，桌面
            // 自己把它画在状态栏和底栏之间。AppPanes.open 负责写状态并把
            // 桌面拉到前台，用户看到的是"桌面没动，中间长出来一个应用"。
            //
            // 但有两类应用进不去虚拟屏，别让它们每次都白闪一帧：
            //
            // 1. 以前试过并且失败的（进了 splitBad）。系统的拒绝理由是
            //    "应用不支持在辅助显示屏上启动"，而酷狗这类在清单里写的
            //    偏偏是 resizeableActivity=true —— 光看清单判不出来，
            //    只能靠实测记下来。记过账的包直接给自由窗口。
            // 2. 清单里就锁死不可缩放的（resizeMode=0）。
            //
            // 自由窗口是真实的主屏窗口，windowingMode 在启动那一刻生效，
            // 不会出现"先全屏、再被搬进副屏"的那一帧。起不来才退全屏。
            val freeformFirst = (pkg in Prefs.splitBad(ctx) ||
                !com.example.carlauncher.util.FreeformLauncher.isResizeable(ctx, pkg)) &&
                pkg !in Prefs.noFreeform(ctx)
            if (freeformFirst) {
                val ok = com.example.carlauncher.util.FreeformLauncher.launchFreeform(ctx, pkg)
                // 自由窗口失败时应用其实已经被拉起来了（落在主屏全屏），
                // 这时候再让 AppPanes 去开虚拟屏，会变成"应用铺在主屏、桌面包
                // 在后面又调一次投屏"的怪状态。直接把它当全屏应用收尾。
                // 顺手记一笔，下次不再为它多等那 1.5 秒。
                if (ok) return true
                Prefs.markNoFreeform(ctx, pkg, true)
                return launchFullscreen(ctx, pkg)
            }
            return AppPanes.open(ctx, pkg)
        }

        return launchFullscreen(ctx, pkg)
    }

    /**
     * 全屏打开。**除首页容器外，一切应用都按系统默认全屏启动。**
     *
     * 这里不做"起来之后再纠正窗口大小"那套补救：既会先闪一下小窗，
     * 又要为每次启动白等一次栈表。真正需要处理的只有一种情况 ——
     * 这个包上一次是在容器格子里跑的，它的 task 还带着格子尺寸
     * （或者干脆还挂在容器屏上），直接 startActivity 会把那个 task
     * 一起搬回来，出来就不是全屏。
     *
     * 判断只看 [Prefs.splitUsed]：进过格子才登记、退出容器就划掉，
     * 没登记过的应用（绝大多数）零额外开销，一次 startActivity 就完事。
     */
    private fun launchFullscreen(ctx: Context, pkg: String, fromTap: Boolean = false): Boolean {
        val intent = launchIntent(ctx, pkg) ?: return false
        fun start(): Boolean {
            val ok = runCatching { ctx.startActivity(intent) }.isSuccess
            if (ok && fromTap) com.example.carlauncher.scene.SceneTips.manualApp(pkg)
            return ok
        }
        val usedContainer = pkg in Prefs.splitUsed(ctx)
        // 这个包可能还留着容器守护或滞留在虚拟屏上的 task（最近在首页容器里跑过）：
        // 先把守护撤掉、把旧 task 搬回主屏并还原成全屏，再拉起。
        val paneRelated = usedContainer || Prefs.paneLastApp(ctx) == pkg ||
            AppPanes.primary.value == pkg || AppPanes.screenOf(true)?.pkg == pkg
        if (!paneRelated) {
            return start()
        }
        // 后台做清理/搬运，再回主线程拉起；否则会被旧守护或虚拟屏上的残留 task 拖住。
        Thread {
            runCatching {
                if (com.example.carlauncher.util.InputDaemon.ready &&
                    !com.example.carlauncher.util.PaneShell.isStandard()
                ) {
                    com.example.carlauncher.util.InputDaemon.guardOn(pkg, -1)
                }
            }
            var stillOnVirtual = false
            runCatching {
                val where = com.example.carlauncher.util.VirtualPane.whereIs(pkg)
                val onMain = where.isNotBlank() && where.split(',').any { it.trim() == "0" }
                if (where.isBlank() || !onMain) {
                    // 还没起来，或者 task 仍挂在容器屏上：搬回主屏全屏并带到前台。
                    val moved = com.example.carlauncher.util.VirtualPane.restoreTask(
                        ctx, pkg, bringToFront = true
                    )
                    if (!moved && where.isNotBlank() && !onMain) { stillOnVirtual = true }
                } else {
                    // 已经在主屏上：可能还带着容器格子的 bounds，顺手还原一次全屏尺寸。
                    com.example.carlauncher.util.VirtualPane.restoreTask(
                        ctx, pkg, bringToFront = false
                    )
                }
                Unit
            }
            if (usedContainer || stillOnVirtual) {
                runCatching {
                    com.example.carlauncher.util.PaneShell.forceStop(ctx, pkg)
                }
                Prefs.unmarkSplitUsed(ctx, pkg)
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                start()
            }
        }.apply { isDaemon = true; name = "full-launch" }.start()
        return true
    }
    fun isInstalled(ctx: Context, pkg: String): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    /** 找一个导航类应用：优先车机版高德，其次手机版高德，再次百度/腾讯，最后按名字猜 */
    fun findNavigator(ctx: Context): String? {
        val installed = load(ctx)
        val exact = listOf(
            "com.autonavi.amapauto",
            "com.autonavi.amapautp",
            "com.autonavi.amapauto.car",
            "com.autonavi.minimap",
            "com.baidu.naviauto",
            "com.baidu.navi",
            "com.baidu.naviwidget",
            "com.baidu.BaiduMap",
            "com.tencent.map",
        )
        exact.firstOrNull { p -> installed.any { it.packageName == p } }?.let { return it }
        return installed.firstOrNull { app ->
            app.label.contains("导航") || app.label.contains("地图")
        }?.packageName
    }
}
