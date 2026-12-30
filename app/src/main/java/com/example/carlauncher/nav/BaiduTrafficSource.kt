package com.example.carlauncher.nav

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.example.carlauncher.util.RootShell
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

/**
 * 百度地图汽车版（默认导航）后台红绿灯 / 路况采集。
 *
 * 技术路线：
 * 1. 桌面通过 bindService 保活百度导出的隐藏服务 LBSApiService（22.2.1 实测）；
 * 2. 确认拿到 Root 后，用 `su 1000 -c` 启动 assets 里的桥接 dex；
 * 3. 桥接进程以 UID 1000 通过 ActivityManager.peekService 拿到 Binder 并完成
 *    AIDL 握手，持续输出红绿灯 / 路况 / 剩余里程事件；
 * 4. 桌面解析后写入 TrafficRepo / NavStateRepo，由现有插件推送到灵动岛。
 *
 * 百度该服务只对 UID 1000、平台签名或白名单签名开放，所以普通应用直接调用
 * 会被签名校验拒绝；同时它只在“正在导航”时提供红绿灯与路况（后台导航可以，
 * 无目的地巡航不保证提供）。缺少 Root 授权、版本不支持或服务不可用时，仅
 * 更新接入状态为 UNAVAILABLE，UI 显示“无法获取”，不拿高德数据冒充。
 */
object BaiduTrafficSource {
    private const val TAG = "BaiduTraffic"
    private const val BAIDU_PKG = "com.baidu.naviauto"
    private const val BAIDU_ACTION = "com.baidu.naviauto.imaplbs.lbsservice"
    private const val BRIDGE_ASSET = "baidu_bridge.dex"
    private const val BRIDGE_DEX_REMOTE = "/data/local/tmp/shanoye_baidu_bridge.dex"
    private const val BRIDGE_CLASS = "com.example.carlauncher.baidu.BaiduBridgeMain"
    const val NAV_RAW = "baidu_lbs"

    private const val WATCH_MS = 2_000L
    private const val HELPER_RETRY_MS = 3_000L
    private const val HELPER_FAIL_BACKOFF_MS = 10_000L
    private const val NAV_STALE_MS = 15_000L

    @Volatile private var started = false
    @Volatile private var appCtx: Context? = null
    private var watchThread: Thread? = null

    @Volatile private var proc: Process? = null
    @Volatile private var helperPid = -1
    @Volatile private var helperStatus = ""
    @Volatile private var helperStartedAt = 0L
    @Volatile private var lastStartAttemptAt = 0L
    @Volatile private var helperRetryAt = 0L
    @Volatile private var generation = 0
    @Volatile private var dexPrepared = false

    @Volatile private var bound = false
    @Volatile private var boundPackage: String? = null
    private var conn: ServiceConnection? = null

    @Volatile private var navActive = false
    @Volatile private var lastRemainAt = 0L

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        if (started) return
        started = true
        watchThread = Thread({ watchLoop(app) }, "baidu-traffic-watch").apply {
            isDaemon = true
            start()
        }
    }

    /** 设置页展示当前百度路况接入状态。 */
    fun describe(snap: TrafficState): String = when (snap.access) {
        TrafficAccess.READY -> "已连接，导航中可获取"
        TrafficAccess.WAITING_NAV -> "已连接，等待百度导航开始"
        TrafficAccess.CONNECTING -> "正在连接百度导航…"
        TrafficAccess.UNAVAILABLE -> snap.accessMessage.ifBlank { "缺少授权或权限" }
        TrafficAccess.IDLE -> "等待接入"
    }

    private fun watchLoop(app: Context) {
        while (started) {
            try {
                val defaultNav = NavEngine.current(app)
                if (defaultNav != NavApp.BAIDU_AUTO) {
                    if (hasActiveComponents()) stopComponents(app, clearNav = true)
                    if (TrafficRepo.state.value.sourceId == NavApp.BAIDU_AUTO.id) {
                        TrafficRepo.clearData()
                    }
                    TrafficRepo.setDefaultSource(defaultNav?.id.orEmpty(), defaultNav?.label.orEmpty())
                    navActive = false
                    lastRemainAt = 0L
                } else {
                    TrafficRepo.setDefaultSource(NavApp.BAIDU_AUTO.id, NavApp.BAIDU_AUTO.label)
                    ensureBaidu(app)
                }
                sweepStale()
            } catch (e: Throwable) {
                Log.w(TAG, "watchLoop 异常: ${e.message}")
            }
            try {
                Thread.sleep(WATCH_MS)
            } catch (e: InterruptedException) {
                return
            }
        }
    }

    private fun ensureBaidu(app: Context) {
        val now = SystemClock.elapsedRealtime()
        val installed = NavApp.BAIDU_AUTO.installedPkg(app)
        if (installed == null) {
            setUnavailable(app, "未安装百度地图汽车版")
            if (hasActiveComponents()) stopComponents(app, clearNav = true)
            return
        }
        val hasLbsService = runCatching { app.packageManager.getPackageInfo(BAIDU_PKG, 0) }.isSuccess
        if (installed != BAIDU_PKG || !hasLbsService) {
            setUnavailable(app, "当前百度导航版本不支持")
            if (hasActiveComponents()) stopComponents(app, clearNav = true)
            return
        }

        // Root 检测会触发一次 Magisk 授权（首次），必须放在后台线程
        if (!RootShell.isRooted(app)) {
            setUnavailable(app, "缺少 Root 授权")
            if (hasActiveComponents()) stopComponents(app, clearNav = true)
            return
        }

        if (!ensureBridgeDex(app)) {
            setUnavailable(app, "桥接组件准备失败")
            if (hasActiveComponents()) stopComponents(app, clearNav = true)
            return
        }

        val bindOk = ensureBinding(app)
        if (!bindOk) {
            setUnavailable(app, "百度导航服务不可用")
            if (hasActiveComponents()) stopComponents(app, clearNav = true)
            return
        }

        ensureHelper(app, now)
    }

    private fun setUnavailable(app: Context, reason: String) {
        if (TrafficRepo.state.value.sourceId != NavApp.BAIDU_AUTO.id) return
        if (TrafficRepo.state.value.access == TrafficAccess.UNAVAILABLE &&
            TrafficRepo.state.value.accessMessage == reason &&
            !TrafficRepo.state.value.hasVisualData(System.currentTimeMillis())
        ) return
        val wasNavi = navActive
        clearBaiduTrafficData()
        clearBaiduNavState(force = wasNavi)
        TrafficRepo.setAccess(TrafficAccess.UNAVAILABLE, reason)
        navActive = false
        lastRemainAt = 0L
    }

    private fun ensureBridgeDex(app: Context): Boolean {
        if (dexPrepared) return true
        val local = File(app.filesDir, BRIDGE_ASSET)
        val copied = runCatching {
            app.assets.open(BRIDGE_ASSET).use { input ->
                local.outputStream().use { output -> input.copyTo(output) }
            }
            true
        }.getOrElse {
            Log.w(TAG, "读取桥接 dex 资源失败: ${it.message}")
            false
        }
        if (!copied) return false
        val path = local.absolutePath.replace("'", "'\\''")
        val out = RootShell.exec(
            "cp '$path' $BRIDGE_DEX_REMOTE && chmod 644 $BRIDGE_DEX_REMOTE && ls -l $BRIDGE_DEX_REMOTE",
            8
        )
        if (out == null || !out.contains("shanoye_baidu_bridge.dex")) {
            Log.w(TAG, "复制桥接 dex 到 /data/local/tmp 失败: ${out?.take(120)}")
            return false
        }
        dexPrepared = true
        return true
    }

    private fun ensureBinding(app: Context): Boolean {
        if (bound && boundPackage == BAIDU_PKG) return true
        // 百度被 force-stop 或服务进程重启后，旧连接不会自动恢复，需要重新 bindService 保活。
        conn?.let { old -> runCatching { app.unbindService(old) } }
        val c = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                Log.i(TAG, "已绑定百度 LBSApiService: $name")
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                Log.w(TAG, "百度 LBSApiService 断开，等待重新绑定")
                if (conn === this) {
                    bound = false
                    boundPackage = null
                }
            }

            override fun onBindingDied(name: ComponentName?) {
                Log.w(TAG, "百度 LBSApiService 绑定失效，等待重新绑定")
                if (conn === this) {
                    bound = false
                    boundPackage = null
                }
            }

            override fun onNullBinding(name: ComponentName?) {
                Log.w(TAG, "百度 LBSApiService 返回空绑定")
                if (conn === this) {
                    bound = false
                    boundPackage = null
                }
            }
        }.also { conn = it }
        val intent = Intent(BAIDU_ACTION).apply {
            setPackage(BAIDU_PKG)
            putExtra("package", app.packageName)
        }
        return try {
            val ok = app.bindService(intent, c, Context.BIND_AUTO_CREATE)
            if (ok) {
                bound = true
                boundPackage = BAIDU_PKG
                Log.i(TAG, "bindService 百度 LBSApiService 已发出")
            } else {
                Log.w(TAG, "bindService 百度 LBSApiService 返回 false")
            }
            ok
        } catch (e: Throwable) {
            Log.w(TAG, "bindService 异常: ${e.message}")
            false
        }
    }

    private fun ensureHelper(app: Context, now: Long) {
        val running = proc?.isAlive == true
        if (running) {
            if (helperStatus.isBlank()) {
                // 进程还活着但还没吐第一行，先显示连接中
                if (TrafficRepo.state.value.sourceId == NavApp.BAIDU_AUTO.id &&
                    TrafficRepo.state.value.access == TrafficAccess.IDLE
                ) {
                    TrafficRepo.setAccess(TrafficAccess.CONNECTING, "")
                }
            }
            return
        }
        if (now < helperRetryAt) return
        if (now - lastStartAttemptAt < HELPER_RETRY_MS) return
        lastStartAttemptAt = now

        val script = "AP=/system/bin/app_process64; [ -x \${AP} ] || AP=/system/bin/app_process; " +
            "export CLASSPATH=$BRIDGE_DEX_REMOTE; exec \${AP} -Djava.class.path=$BRIDGE_DEX_REMOTE /system/bin $BRIDGE_CLASS"
        // 上一次桌面进程被杀/升级后，旧 helper 可能还挂在百度服务上；先清掉再拉起，
        // 避免多个 UID 1000 桥接进程同时注册监听、互相干扰。
        cleanupStaleHelpers()
        val p = RootShell.startProcess(script, 1000)
        if (p == null) {
            if (TrafficRepo.state.value.sourceId == NavApp.BAIDU_AUTO.id) {
                clearBaiduTrafficData()
                clearBaiduNavState()
                TrafficRepo.setAccess(TrafficAccess.UNAVAILABLE, "无法启动百度桥接服务")
            }
            helperRetryAt = now + HELPER_FAIL_BACKOFF_MS
            return
        }
        val gen = ++generation
        proc = p
        helperPid = -1
        helperStatus = "starting"
        helperStartedAt = now
        helperRetryAt = 0L
        if (TrafficRepo.state.value.sourceId == NavApp.BAIDU_AUTO.id) {
            TrafficRepo.setAccess(TrafficAccess.CONNECTING, "")
        }
        Thread({ readBridge(p, gen) }, "baidu-bridge-reader").apply {
            isDaemon = true
            start()
        }
    }

    private fun cleanupStaleHelpers() {
        // grep 模式写成 [s]hanoye...，不会匹配到执行这条清理命令的 su/sh 自己。
        val script = "ps -A -o PID,ARGS | grep '[s]hanoye_baidu_bridge.dex' | " +
            "while read p rest; do kill -9 \"\$p\" 2>/dev/null; done; true"
        runCatching { RootShell.exec(script, 4) }
    }

    private fun readBridge(p: Process, gen: Int) {
        var gotOutput = false
        try {
            BufferedReader(InputStreamReader(p.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("BP|")) {
                        if (line.isNotBlank()) Log.d(TAG, "bridge: ${line.take(200)}")
                        continue
                    }
                    gotOutput = true
                    val obj = runCatching { JSONObject(line.substring(3)) }.getOrNull() ?: continue
                    if (gen != generation) break
                    handleBridgeMessage(gen, obj)
                }
            }
        } catch (e: Throwable) {
            if (gen == generation) Log.w(TAG, "读取桥接输出结束: ${e.message}")
        } finally {
            runCatching { p.inputStream.close() }
            runCatching { p.errorStream.close() }
            runCatching { p.outputStream.close() }
            onBridgeClosed(gen, p, gotOutput)
        }
    }

    private fun onBridgeClosed(gen: Int, p: Process, gotOutput: Boolean) {
        if (gen != generation || proc !== p) return
        val now = SystemClock.elapsedRealtime()
        proc = null
        helperPid = -1
        helperStatus = ""
        if (TrafficRepo.state.value.sourceId != NavApp.BAIDU_AUTO.id) return
        val lived = now - helperStartedAt
        if (!gotOutput || lived < 1200L) {
            clearBaiduTrafficData()
            clearBaiduNavState()
            TrafficRepo.setAccess(TrafficAccess.UNAVAILABLE, "无法启动百度桥接服务")
            helperRetryAt = now + HELPER_FAIL_BACKOFF_MS
        } else {
            TrafficRepo.setAccess(TrafficAccess.CONNECTING, "")
        }
    }

    private fun handleBridgeMessage(gen: Int, obj: JSONObject) {
        if (gen != generation) return
        when (obj.optString("t")) {
            "status" -> handleStatus(obj)
            "navi" -> handleNavi(obj.optBoolean("active", false))
            "event" -> handleEvent(obj.optString("f"), obj.opt("r")?.takeIf { it != JSONObject.NULL }?.toString())
        }
    }

    private fun handleStatus(obj: JSONObject) {
        val s = obj.optString("s")
        when (s) {
            "starting" -> {
                helperPid = obj.optInt("pid", -1)
                helperStatus = "starting"
                if (TrafficRepo.state.value.sourceId == NavApp.BAIDU_AUTO.id &&
                    !TrafficRepo.hasVisualData(System.currentTimeMillis())
                ) {
                    TrafficRepo.setAccess(TrafficAccess.CONNECTING, "")
                }
            }
            "connecting" -> {
                helperStatus = "connecting"
                if (TrafficRepo.state.value.sourceId == NavApp.BAIDU_AUTO.id && !navActive) {
                    TrafficRepo.setAccess(TrafficAccess.CONNECTING, "")
                }
            }
            "connected" -> {
                helperStatus = "connected"
                if (TrafficRepo.state.value.sourceId == NavApp.BAIDU_AUTO.id) {
                    TrafficRepo.setAccess(if (navActive) TrafficAccess.READY else TrafficAccess.WAITING_NAV, "")
                }
            }
            "denied" -> {
                helperStatus = "denied"
                markUnavailable("百度导航拒绝访问")
            }
            "unsupported" -> {
                helperStatus = "unsupported"
                markUnavailable("当前百度导航版本不支持")
            }
            "service_unavailable" -> {
                helperStatus = "service_unavailable"
                if (!navActive && !TrafficRepo.hasVisualData(System.currentTimeMillis())) {
                    markUnavailable("百度导航服务不可用")
                }
            }
        }
    }

    private fun markUnavailable(reason: String) {
        if (TrafficRepo.state.value.sourceId != NavApp.BAIDU_AUTO.id) return
        val wasNavi = navActive
        clearBaiduTrafficData()
        clearBaiduNavState(force = wasNavi)
        TrafficRepo.setAccess(TrafficAccess.UNAVAILABLE, reason)
        navActive = false
        lastRemainAt = 0L
    }

    private fun handleNavi(active: Boolean) {
        val wasActive = navActive
        navActive = active
        if (TrafficRepo.state.value.sourceId != NavApp.BAIDU_AUTO.id) return
        val now = SystemClock.elapsedRealtime()
        if (active) {
            TrafficRepo.setAccess(TrafficAccess.READY, "")
            val prev = NavStateRepo.state.value
            if (!prev.active || prev.rawText != NAV_RAW) {
                // 通知监听等来源可能残留不可靠的 road/目的地字段，百度导航态从干净状态重建
                NavStateRepo.update(NavState(active = true, rawText = NAV_RAW))
            }
            if (lastRemainAt == 0L) lastRemainAt = now
        } else {
            clearBaiduTrafficData()
            // 默认导航已是百度且桥接明确说不在导航，清掉可能被通知监听改写过 rawText 的旧状态
            clearBaiduNavState(force = wasActive || NavStateRepo.state.value.active)
            TrafficRepo.setAccess(TrafficAccess.WAITING_NAV, "")
            lastRemainAt = 0L
        }
    }

    private fun handleEvent(fn: String?, raw: String?) {
        if (fn.isNullOrBlank()) return
        if (TrafficRepo.state.value.sourceId != NavApp.BAIDU_AUTO.id) return
        val now = System.currentTimeMillis()
        when (fn) {
            "add_traffic_info_change_listener" -> {
                val parsed = BaiduTrafficParsers.parseTrafficLights(raw, now)
                when (parsed.status) {
                    BaiduTrafficParsers.ParseStatus.DATA -> {
                        parsed.snapshot?.let { TrafficRepo.updateLight(it) }
                        if (navActive) TrafficRepo.setAccess(TrafficAccess.READY, "")
                    }
                    BaiduTrafficParsers.ParseStatus.EMPTY -> TrafficRepo.clearLight()
                    BaiduTrafficParsers.ParseStatus.INVALID -> Unit
                }
            }
            "add_on_road_condition_change_listener" -> {
                val parsed = BaiduTrafficParsers.parseRoadConditions(raw, now)
                applyRoadParse(parsed)
            }
            "add_app_road_condition_change_listener" -> {
                val parsed = BaiduTrafficParsers.parseAppRoadCondition(raw, now)
                applyRoadParse(parsed)
            }
            "add_on_remain_info_change_listener", "get_remain_info" -> {
                val parsed = BaiduTrafficParsers.parseRemainInfo(raw)
                if (parsed.status == BaiduTrafficParsers.ParseStatus.DATA) {
                    val prev = NavStateRepo.state.value
                    val distM = parsed.distanceM
                    val sec = parsed.remainSec
                    val mins = if (sec > 0) Math.round(sec / 60.0).toInt().coerceAtLeast(1) else prev.minutes
                    NavStateRepo.update(
                        NavState(
                            active = true,
                            minutes = mins,
                            distanceKm = if (distM >= 0) fmtKm(distM) else prev.distanceKm,
                            distanceMeters = distM,
                            turnIcon = prev.turnIcon,
                            turnDistanceM = prev.turnDistanceM,
                            turnRoad = prev.turnRoad,
                            destination = prev.destination,
                            road = prev.road,
                            rawText = NAV_RAW
                        )
                    )
                    lastRemainAt = SystemClock.elapsedRealtime()
                    if (navActive) TrafficRepo.setAccess(TrafficAccess.READY, "")
                }
            }
            "get_ahead_traffic_light_text" -> {
                val count = BaiduTrafficParsers.parseRemainLightsText(raw)
                if (count != null) {
                    TrafficRepo.updateRemainLights(count, now)
                } else if (raw != null && (raw.contains("暂无") || raw.contains("无红绿灯"))) {
                    TrafficRepo.clearRemainLights()
                }
            }
            "get_ahead_road_condition_text" -> {
                val congestion = BaiduTrafficParsers.parseRoadConditionText(raw) ?: return
                if (!TrafficRepo.pruned(now).road.fresh(now)) {
                    TrafficRepo.updateRoad(
                        RoadTrafficSnapshot(
                            congestion = congestion,
                            congestedMeters = -1,
                            slowMeters = -1,
                            totalMeters = -1,
                            updatedAt = now
                        )
                    )
                }
            }
        }
    }

    private fun applyRoadParse(parsed: BaiduTrafficParsers.RoadParse) {
        when (parsed.status) {
            BaiduTrafficParsers.ParseStatus.DATA -> parsed.snapshot?.let { TrafficRepo.updateRoad(it) }
            BaiduTrafficParsers.ParseStatus.EMPTY -> TrafficRepo.clearRoad()
            BaiduTrafficParsers.ParseStatus.INVALID -> Unit
        }
    }

    private fun clearBaiduTrafficData() {
        if (TrafficRepo.state.value.sourceId != NavApp.BAIDU_AUTO.id) return
        TrafficRepo.clearLight()
        TrafficRepo.clearRoad()
        TrafficRepo.clearRemainLights()
    }

    private fun clearBaiduNavState(force: Boolean = false) {
        if (force || NavStateRepo.state.value.rawText == NAV_RAW) {
            NavStateRepo.clear()
        }
    }

    private fun sweepStale() {
        if (!navActive || lastRemainAt <= 0L) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRemainAt > NAV_STALE_MS) {
            clearBaiduNavState(force = true)
            lastRemainAt = 0L
        }
    }

    private fun hasActiveComponents(): Boolean = proc != null || bound

    private fun stopComponents(app: Context, clearNav: Boolean) {
        val wasNavi = navActive
        generation++
        val p = proc
        val pid = helperPid
        proc = null
        helperPid = -1
        helperStatus = ""
        if (pid > 0 && RootShell.isKnownRooted()) {
            // helper 被 root shell 拉起，直接 kill pid 比只 destroy 外层 su 更干净
            runCatching { RootShell.exec("kill -9 $pid 2>/dev/null", 3) }
        }
        if (p != null) {
            runCatching { p.outputStream.close() }
            runCatching { p.destroy() }
            runCatching { p.destroyForcibly() }
        }
        val c = conn
        if (c != null) {
            runCatching { app.unbindService(c) }.onFailure { Log.w(TAG, "unbindService 失败: ${it.message}") }
        }
        conn = null
        bound = false
        boundPackage = null
        navActive = false
        lastRemainAt = 0L
        if (clearNav) clearBaiduNavState(force = wasNavi)
    }

    private fun fmtKm(m: Int): String {
        val km = m / 1000.0
        return if (km >= 10) String.format("%.0f", km) else String.format("%.1f", km)
    }
}