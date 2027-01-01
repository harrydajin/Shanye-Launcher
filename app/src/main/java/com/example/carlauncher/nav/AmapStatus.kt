package com.example.carlauncher.nav

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.example.carlauncher.data.AppPanes
import com.example.carlauncher.nav.AmapPollPolicy.Probe
import android.util.Log
import java.lang.reflect.Method

/**
 * 高德车机版（AmapAuto）导航 / 红绿灯 / 路况广播。
 *
 * 实测与 APK 核对（高德车机版 9.5）：
 * 外部 -> 高德：action = AUTONAVI_STANDARD_BROADCAST_RECV
 *               KEY_TYPE = 10019 查询导航状态
 * 高德 -> 外部：action = AUTONAVI_STANDARD_BROADCAST_SEND
 *   KEY_TYPE 10019  状态机变化（EXTRA_STATE）
 *   KEY_TYPE 10001  导航实时信息（每秒一条）：ROUTE_REMAIN_DIS / ROUTE_REMAIN_TIME /
 *                   endPOIName / CUR_ROAD_NAME / NEXT_ROAD_NAME / ICON / SEG_REMAIN_DIS，
 *                   并带 TRAFFIC_LIGHT_NUM、routeRemainTrafficLightNum（信号灯数量）
 *   KEY_TYPE 60073  红绿灯倒计时（TrafficLightsCountdownInfoDisAction）：
 *                   trafficLightStatus / dir / redLightCountDownSeconds / waitRound /
 *                   greenLightLastSecond（后两版条件携带）
 *   KEY_TYPE 13011  沿途 TMC 路况（TmcSegmentDispatchAction）：EXTRA_TMC_SEGMENT 为 JSON 串
 *   KEY_TYPE 13012  车道线引导（DriveWayInfoDisAction）：EXTRA_DRIVE_WAY 为 JSON 串，
 *                   内含 drive_way_info 各车道的编号与方向图标编码
 *
 * 采集跟随桌面当前默认导航应用（NavEngine.current）：只有默认导航是高德车机版时才接收并透传，
 * 切换到百度等其它默认导航时自动清掉高德数据，避免多地图同时运行串台。
 * 广播接收始终开启。主动查询只在可见地图、导航断流或用户操作确认期间使用。
 */
object AmapStatus {

    const val ACTION_SEND = "AUTONAVI_STANDARD_BROADCAST_SEND"
    private const val ACTION_RECV = "AUTONAVI_STANDARD_BROADCAST_RECV"
    private const val AMAP_RECEIVER_SUFFIX = ".adapter.internal.AmapAutoBroadcastReceiver"
    private const val KEY_TYPE = "KEY_TYPE"

    private const val TYPE_NAVI_INFO = 10001
    private const val TYPE_STATE = 10019
    private const val TYPE_END_GUIDANCE = 10010
    @Volatile private var pendingEnd: AmapEndCheck? = null
    @Volatile private var submittedAt = 0L
    private const val TYPE_CRUISE_ROAD = 60021
    private const val TYPE_TRAFFIC_LIGHT = 60073
    private const val TYPE_TMC_SEGMENT = 13011
    private const val TYPE_DRIVE_WAY = 13012

    private const val TAG = "NavListener"
    private val laneFrames = AmapLaneFrames()

    internal fun discardEarlyLanes() = laneFrames.reset()

    // 高德广播是外部输入：对距离、倒计时、信号灯数、灯态做范围校验，异常值直接忽略
    private const val MAX_ROUTE_REMAIN_DIS_M = 5_000_000
    private const val MAX_ROUTE_REMAIN_TIME_S = 3 * 24 * 3600
    private const val MAX_SEGMENT_DIST_M = 100_000
    private const val MAX_LIGHT_COUNT = 999
    private const val MAX_LIGHT_SECONDS = 999
    private const val MAX_WAIT_ROUND = 99
    private const val MAX_ICON_CODE = 1000
    private const val MAX_SPEED_KPH = 300
    private const val MIN_SPEED_LIMIT_KPH = 5
    private const val MIN_CAMERA_SPEED_KPH = 20
    private const val MAX_CAMERA_DIST_M = 100_000
    private const val MAX_CAMERA_TYPE = 10_000

    /** 由实际安装的高德变体决定，兼容 amapauto / amamautp / amapauto.car；未装为空 */
    @Volatile
    private var amapPkg = ""

    /** 高德应用 UID：用于可用时校验广播发送方身份 */
    @Volatile
    private var amapUid = -1

    @Volatile
    private var amapReceiver = ""

    @Volatile
    private var appCtx: Context? = null

    private var receiver: BroadcastReceiver? = null
    @Volatile private var pump: Handler? = null
    private lateinit var health: AmapHealth
    private var lastProbe = Probe.PASSIVE
    private var lastAttempt = -1L
    private var sentCount = 0L
    private var rxThread: HandlerThread? = null
    private var rxHandler: Handler? = null
    private var senderCheckLogged = false
    private var lastSpoofLogAt = 0L

    /**
     * Android 公开 API 拿不到广播发送方 UID；部分系统版本保留了隐藏的
     * BroadcastReceiver.getSentFromUid()。能取到就要求必须来自高德 UID，
     * 取不到时退化为输入长度/范围校验（并打一次日志说明）。
     */
    private val sentFromUidMethod: Method? by lazy {
        runCatching { BroadcastReceiver::class.java.getMethod("getSentFromUid") }.getOrNull()
    }

    private fun sentFromUid(r: BroadcastReceiver): Int? {
        val m = sentFromUidMethod
        if (m == null) {
            logSenderCheckOnce("当前系统不支持发送方 UID 校验")
            return null
        }
        return runCatching {
            (m.invoke(r) as? Int)?.takeIf { it > 0 }
        }.getOrElse {
            logSenderCheckOnce("发送方 UID 校验被系统限制")
            null
        }
    }

    private fun logSenderCheckOnce(reason: String) {
        if (senderCheckLogged) return
        senderCheckLogged = true
        Log.w(TAG, "高德广播来源校验：$reason，已启用输入范围/长度校验")
    }

    // 单一串行队列。定时与操作触发共用同一回调，不积压补查或在主线程做进程检查。
    private val tick = object : Runnable {
        override fun run() {
            val app = appCtx ?: return
            val delay = try { pumpOnce(app) } catch (e: Exception) {
                Log.w(TAG, "地图状态检查失败 ${e.javaClass.simpleName}")
                2_000L
            }
            pump?.postDelayed(this, delay)
        }
    }

    private fun scheduleSoon(delay: Long) {
        val h = pump ?: return
        h.post {
            h.removeCallbacks(tick)
            h.postDelayed(tick, delay)
        }
    }

    fun screenChanged() = scheduleSoon(250L)

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        if (receiver != null) return

        val installed = NavApp.AMAP_AUTO.installedPkg(app)
        amapPkg = installed.orEmpty()
        amapUid = if (installed != null) {
            runCatching { app.packageManager.getPackageUid(installed, 0) }.getOrDefault(-1)
        } else -1
        amapReceiver = if (installed != null) "$installed$AMAP_RECEIVER_SUFFIX" else ""
        // 广播解析（尤其是 TMC JSON）全部放到独立线程，不在主线程 onReceive 里做
        val thread = HandlerThread("amap-rx").apply { start() }
        rxThread = thread
        val handler = Handler(thread.looper)
        rxHandler = handler
        // 高德是外部应用，接收器只能导出；是否有发送方 UID 校验由系统能力决定，
        // 业务层再配合字段范围校验和后台解析降低伪造广播的影响。
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val i = intent ?: return
                if (i.action != ACTION_SEND) return
                val appNow = appCtx ?: c?.applicationContext ?: return
                val sender = sentFromUid(this)
                if (sender == null) {
                    // 方法存在但系统返回无效值也算无法校验，只提示一次
                    if (sentFromUidMethod != null) logSenderCheckOnce("发送方 UID 不可用")
                } else if (amapUid > 0 && sender != amapUid) {
                    val now = System.currentTimeMillis()
                    if (now - lastSpoofLogAt > 5000L) {
                        lastSpoofLogAt = now
                        Log.w(TAG, "丢弃非高德 UID 的导航广播 sender=$sender expect=$amapUid")
                    }
                    return
                }
                val request = pendingEnd
                val received = SystemClock.elapsedRealtime()
                handler.post { handleBroadcast(i, appNow, request, received) }
            }
        }
        val filter = IntentFilter(ACTION_SEND)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { app.registerReceiver(r, filter, Context.RECEIVER_EXPORTED) }
                .onFailure { runCatching { app.registerReceiver(r, filter) } }
        } else {
            // Android 12 及以下没有 RECEIVER_EXPORTED 常量，三参重载的 flags 语义不同，
            // 直接用两参重载：动态接收器默认导出，高德与调试广播都能送达
            runCatching { app.registerReceiver(r, filter) }
        }
        receiver = r

        syncDefaultSource(app)
        health = AmapHealth(app)
        val worker = HandlerThread("amap-pump", android.os.Process.THREAD_PRIORITY_BACKGROUND)
        worker.start()
        pump = Handler(worker.looper).also { it.postDelayed(tick, 1_000L) }
        Log.i(TAG, "高德状态广播已就绪（按需查询，pkg=${amapPkg.ifBlank { "未安装" }}）")
    }

    private fun pumpOnce(app: Context): Long {
        if (NavStateRepo.state.value.demo) {
            pendingEnd = null
            return 2_000L
        }
        val defaultNav = NavEngine.current(app)
        TrafficRepo.setDefaultSource(defaultNav?.id.orEmpty(), defaultNav?.label.orEmpty())
        val now = System.currentTimeMillis()
        val useAmap = defaultNav == NavApp.AMAP_AUTO && amapPkg.isNotBlank()
        if (!useAmap) {
            discardEarlyLanes()
            submittedAt = 0L
            pendingEnd = null
            // 默认导航已不是高德：清掉高德来源的导航态，避免旧导航信息残留
            val nav = NavStateRepo.state.value
            if ((nav.active || nav.cruising) && nav.rawText == "10001") {
                Log.i(TAG, "默认导航已切换为 ${defaultNav?.label ?: "无"}，清理高德导航态")
                NavStateRepo.clear()
            }
        }
        // 导航 6 秒无 10001 先退出；若 10019 仍明确报告导航中(15)，最多宽限 30 秒抗断流
        val nav = NavStateRepo.state.value
        val pruned = AmapStatusRules.prune(nav, now)
        if (pruned != nav) {
            if (nav.active && !pruned.active && !pruned.cruising) {
                Log.i(TAG, "amap 导航/巡航信息超时 -> 回到占位态")
            }
            // 后台检查与接收器并发，不能让过期快照覆盖刚到的转向帧。
            NavStateRepo.state.compareAndSet(nav, pruned.copy(updatedAt = now))
        }
        TrafficRepo.prune(now)
        if (!useAmap) return 2_000L
        val elapsed = SystemClock.elapsedRealtime()
        val interactive = health.interactive
        if (!interactive && !NavStateRepo.state.value.active) return 10_000L
        if (interactive && !AppPanes.desktopVisible) AmapBgWatch.refreshAsync(3_000L)
        val probe = currentProbe(now, elapsed)
        if (AmapPollPolicy.due(probe, lastProbe, lastAttempt, elapsed)) {
            lastAttempt = elapsed
            lastProbe = probe
            // EXCLUDE_STOPPED 本身挡不住普通的进程回收。先查存活，再复核异步等待期间的状态。
            if (health.running(amapPkg) && NavEngine.current(app) == NavApp.AMAP_AUTO &&
                probe == currentProbe(System.currentTimeMillis(), SystemClock.elapsedRealtime())) {
                ask(app, probe)
            }
        }
        if (interactive && probe != Probe.END && probe != Probe.SUBMIT) {
            health.sample(amapPkg, elapsed, sentCount)
        }
        return if (probe == Probe.SUBMIT || probe == Probe.END ||
            NavStateRepo.state.value.active || NavStateRepo.state.value.cruising) 1_000L else 2_000L
    }

    private fun currentProbe(now: Long, elapsed: Long) = AmapPollPolicy.choose(
        NavStateRepo.state.value, now, health.interactive, AmapBgWatch.confirmedVisible(),
        submittedAt, ending(elapsed), health.conserve(elapsed)
    )

    private fun syncDefaultSource(app: Context) {
        val nav = NavEngine.current(app)
        TrafficRepo.setDefaultSource(nav?.id.orEmpty(), nav?.label.orEmpty())
    }

    internal fun ending(elapsed: Long = SystemClock.elapsedRealtime()): Boolean =
        pendingEnd?.pending(elapsed) == true

    @Synchronized
    internal fun routeSubmitted() {
        discardEarlyLanes()
        pendingEnd = null
        submittedAt = System.currentTimeMillis()
        scheduleSoon(400L)
    }

    /** 只向当前高德车机版投递。成功发送不等于结束成功，等待高德回报或原有超时。 */
    @Synchronized
    internal fun endGuidance(ctx: Context, fromPanel: Boolean = false): NavEnd {
        val state = NavStateRepo.state.value
        if (state.demo) {
            NavDemoInjector.stop()
            return NavEnd.DEMO
        }
        if (NavEngine.current(ctx) != NavApp.AMAP_AUTO) return NavEnd.OTHER_MAP
        if (amapPkg.isEmpty()) return NavEnd.FAILED
        val now = System.currentTimeMillis()
        val navigating = state.active || (state.amapState == 15 && now - state.amapStateAt in 0L..10000L)
        // 地图前台或刚提交时，10001 可能还没有到。旧面板的迟到事件不能终止新建路线。
        if (!navigating && (fromPanel || (now - submittedAt !in 0L..45000L &&
                !AmapBgWatch.isAmapForeground(ctx)))) return NavEnd.IDLE
        if (ending()) return NavEnd.SENT
        val request = AmapEndCheck(SystemClock.elapsedRealtime())
        return try {
            discardEarlyLanes()
            pendingEnd = request
            ctx.applicationContext.sendBroadcast(Intent(ACTION_RECV).apply {
                setClassName(amapPkg, amapReceiver)
                putExtra(KEY_TYPE, TYPE_END_GUIDANCE)
                addFlags(Intent.FLAG_EXCLUDE_STOPPED_PACKAGES)
            })
            submittedAt = 0L
            scheduleSoon(350L)
            val app = ctx.applicationContext
            com.example.carlauncher.plugin.IslandBridge.syncNow(app)
            ui.postDelayed({
                synchronized(this) {
                    if (pendingEnd !== request) return@postDelayed
                    pendingEnd = null
                }
                com.example.carlauncher.plugin.IslandBridge.syncNow(app)
                val last = NavStateRepo.state.value
                if (!last.demo) {
                    val message = if (last.active && last.lastFrameAt > now + 3000L)
                        "导航仍在进行，请重试" else "未收到结束确认，请在高德中核对"
                    android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_SHORT).show()
                }
            }, AmapEndCheck.TIMEOUT_MS + 100L)
            Log.i(TAG, "结束引导已投递 type=10010 panel=$fromPanel active=${state.active}")
            NavEnd.SENT
        } catch (e: Exception) {
            pendingEnd = null
            Log.w(TAG, "结束引导投递失败 ${e.javaClass.simpleName}")
            NavEnd.FAILED
        }
    }

    private fun ask(ctx: Context, probe: Probe) {
        if (amapPkg.isBlank() || amapReceiver.isBlank()) return
        try {
            ctx.sendBroadcast(Intent(ACTION_RECV).apply {
                setClassName(amapPkg, amapReceiver)
                putExtra(KEY_TYPE, TYPE_STATE)
                addFlags(Intent.FLAG_EXCLUDE_STOPPED_PACKAGES)
            })
            sentCount++
            Log.d(TAG, "amap poll=$probe count=$sentCount")
        } catch (e: Exception) {
            // 查询失败只保留被动接收，不能绕过系统的停止状态重新拉起地图。
            Log.w(TAG, "amap 查询广播被拒 ${e.javaClass.simpleName}")
        }
    }

    private val ui by lazy { Handler(android.os.Looper.getMainLooper()) }

    // 延时任务仍在广播串行队列处理。切换地图、重新出发或晚到的引导帧均可否决旧请求。
    @Synchronized
    private fun confirmEnd(app: Context, request: AmapEndCheck) {
        val elapsed = SystemClock.elapsedRealtime()
        if (pendingEnd !== request || !request.ready(elapsed)) return
        if (NavEngine.current(app) != NavApp.AMAP_AUTO) return
        val current = NavStateRepo.state.value
        if (current.demo || !current.active || current.rawText != "10001") return
        val idle = NavState(updatedAt = System.currentTimeMillis())
        if (!NavStateRepo.state.compareAndSet(current, idle)) return
        pendingEnd = null
        discardEarlyLanes()
        TrafficRepo.clearData()
        com.example.carlauncher.plugin.IslandBridge.syncNow(app)
        ui.post {
            if (!NavStateRepo.state.value.active && submittedAt == 0L)
                android.widget.Toast.makeText(app, "导航已结束", android.widget.Toast.LENGTH_SHORT).show()
        }
        Log.i(TAG, "主动结束引导联合判断通过 elapsedMs=${elapsed - request.started}")
    }

    private fun handleBroadcast(i: Intent, appNow: Context, endRequest: AmapEndCheck?, received: Long) {
        if (NavStateRepo.state.value.demo) return
        val b = i.extras ?: return
        val type = bundleInt(b, KEY_TYPE, -1)
        val now = System.currentTimeMillis()
        if (NavEngine.current(appNow) != NavApp.AMAP_AUTO) return
        val check = endRequest?.takeIf { it === pendingEnd && it.pending(received) }
        val stateCode = if (type == TYPE_STATE) {
            bundleInt(b, "EXTRA_STATE", bundleInt(b, "STATE", -1))
        } else -1
        if (check != null) {
            val due = when (type) {
                TYPE_STATE -> check.onState(stateCode, received)
                // 台架实测退出时 60021 可能没有路名，只有用于显示时才要求路名非空。
                TYPE_CRUISE_ROAD -> check.onRoad(received)
                else -> null
            }
            if (due != null) {
                rxHandler?.postDelayed({ confirmEnd(appNow, check) },
                    (due - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            }
        }
        when (type) {
            10056 -> {
                val request = AmapRoutePreview.pending ?: return
                val raw = b.getString("EXTRA_ROAD_INFO") ?: return
                val route = RoutePreview.parseAll(raw, request.target)
                ui.post { AmapRoutePreview.receive(request, route) }
            }
            TYPE_NAVI_INFO -> onNaviInfo(b, now, check, received)
            TYPE_STATE -> onAmapState(stateCode, now, check != null)
            TYPE_CRUISE_ROAD -> onCruiseRoad(b, now, received)
            TYPE_TRAFFIC_LIGHT -> {
                // 倒计时从收到广播起算，不能把队列里等待的时间再加回去。
                val age = SystemClock.elapsedRealtime() - received
                if (age in 0L..TrafficTtl.LIGHT_MS) onTrafficLight(b, now - age)
            }
            TYPE_TMC_SEGMENT -> onTmcSegment(b, now)
            TYPE_DRIVE_WAY -> onDriveWay(b, now, received)
            else -> Unit
        }
    }

    private fun onNaviInfo(b: Bundle, now: Long, check: AmapEndCheck?, received: Long) {
        val disM = bundleInt(b, "ROUTE_REMAIN_DIS", -1)
            .takeIf { it in 0..MAX_ROUTE_REMAIN_DIS_M } ?: -1
        val sec = bundleInt(b, "ROUTE_REMAIN_TIME", -1)
            .takeIf { it in 0..MAX_ROUTE_REMAIN_TIME_S } ?: -1
        val dest0 = bundleString(b, "endPOIName").take(120)
        val lightNum1 = bundleInt(b, "routeRemainTrafficLightNum", -1)
        val lightNum2 = bundleInt(b, "TRAFFIC_LIGHT_NUM", -1)
        val lightNum = when {
            lightNum1 in 0..MAX_LIGHT_COUNT -> lightNum1
            lightNum2 in 0..MAX_LIGHT_COUNT -> lightNum2
            else -> -1
        }
        if (lightNum >= 0) {
            TrafficRepo.updateRemainLights(lightNum, now)
        }

        val dest = dest0
        val cur = bundleString(b, "CUR_ROAD_NAME").take(120)
        val next = bundleString(b, "NEXT_ROAD_NAME").take(120)
        val nextNext = bundleString(b, "NEXT_NEXT_ROAD_NAME").take(120)
        // NEW_ICON 是新版高德主字段，65/66 为左前/右前（普通 ICON 没有这两个编码），统一映射到 4/5
        val rawIcon = bundleInt(b, "NEW_ICON", 0).takeIf { it in 1..MAX_ICON_CODE }
            ?: bundleInt(b, "ICON", 0).takeIf { it in 0..MAX_ICON_CODE }
            ?: 0
        val icon = AmapStatusRules.icon(rawIcon)
        val nnRaw = bundleInt(b, "NEXT_NEXT_TURN_ICON", 0).takeIf { it in 1..MAX_ICON_CODE }
        val nextNextIcon = if (nnRaw != null) AmapStatusRules.icon(nnRaw) else 0
        val segDis = bundleInt(b, "SEG_REMAIN_DIS", -1).takeIf { it in 0..MAX_SEGMENT_DIST_M }
        val nextSegDis = bundleInt(b, "NEXT_SEG_REMAIN_DIS", -1).takeIf { it in 0..MAX_SEGMENT_DIST_M }
        val routeAllM = bundleInt(b, "ROUTE_ALL_DIS", -1)
            .takeIf { it in 0..MAX_ROUTE_REMAIN_DIS_M } ?: -1
        val routeAllSec = bundleInt(b, "ROUTE_ALL_TIME", -1)
            .takeIf { it in 0..MAX_ROUTE_REMAIN_TIME_S } ?: -1
        val roundabout = AmapStatusRules.roundaboutExit(
            bundleInt(b, "ROUNG_ABOUT_NUM", -1), bundleInt(b, "ROUND_ABOUT_NUM", -1)
        )
        val limitedSpeed = bundleInt(b, "LIMITED_SPEED", -1)
            .takeIf { it in MIN_SPEED_LIMIT_KPH..MAX_SPEED_KPH } ?: -1
        val curSpeed = bundleInt(b, "CUR_SPEED", -1)
            .takeIf { it in 0..MAX_SPEED_KPH } ?: -1
        val cameraDist = bundleInt(b, "CAMERA_DIST", -1)
            .takeIf { it in 0..MAX_CAMERA_DIST_M } ?: -1
        val cameraType = if (cameraDist >= 0) {
            bundleInt(b, "CAMERA_TYPE", -1).takeIf { it in 0..MAX_CAMERA_TYPE } ?: -1
        } else -1
        val cameraSpeed = if (cameraDist >= 0) {
            bundleInt(b, "CAMERA_SPEED", -1)
                .takeIf { it in MIN_CAMERA_SPEED_KPH..MAX_SPEED_KPH } ?: -1
        } else -1

        val prev = NavStateRepo.state.value
        // 巡航帧：没有转向、区间距离和剩余里程，只带当前道路/车速/限速/电子眼等
        if (AmapStatusRules.isCruiseFrame(disM, sec, icon, segDis ?: nextSegDis, disM)) {
            // 主动取消期间不让单条缺字段的 10001 提前清掉有效引导。
            if (prev.active && check != null) return
            val cruising = prev.copy(
                active = false,
                cruising = true,
                minutes = 0,
                distanceKm = "",
                distanceMeters = -1,
                turnIcon = 0,
                turnDistanceM = -1,
                turnRoad = "",
                nextNextRoad = "",
                nextNextTurnIcon = 0,
                roundaboutNum = -1,
                routeRemainMeters = -1,
                routeRemainSeconds = -1,
                routeAllMeters = -1,
                routeAllSeconds = -1,
                destination = "",
                road = cur.ifBlank { prev.road },
                limitedSpeed = limitedSpeed,
                curSpeed = curSpeed,
                cameraDist = cameraDist,
                cameraSpeed = cameraSpeed,
                cameraType = cameraType,
                lastFrameAt = now,
                measurementAt = now,
                rawText = "10001"
            )
            publishRoad(prev, cruising, now, received)
            return
        }

        check?.onGuidance(received)
        val turnDis = segDis ?: nextSegDis ?: -1
        val road = when {
            cur.isNotBlank() && next.isNotBlank() && cur != next -> "$cur → $next"
            next.isNotBlank() -> next
            else -> cur
        }
        // 分钟跟高德自己显示的对齐：高德 245 秒显示"4 分钟"，是四舍五入不是向上取整
        val mins = if (sec >= 0) {
            Math.round(sec / 60.0).toInt().coerceIn(1, 4320)
        } else {
            prev.minutes
        }
        val turnIcon = AmapStatusRules.turnIcon(prev, icon, next, dest)
        val navigating = NavState(
            active = true,
            cruising = false,
            minutes = mins,
            distanceKm = if (disM >= 0) fmtKm(disM) else prev.distanceKm,
            distanceMeters = disM,
            turnIcon = turnIcon,
            turnDistanceM = turnDis,
            turnRoad = next,
            nextNextRoad = nextNext,
            nextNextTurnIcon = nextNextIcon,
            roundaboutNum = AmapStatusRules.exitForTurn(prev, turnIcon, roundabout, next, turnDis, dest),
            routeRemainMeters = disM,
            routeRemainSeconds = sec,
            routeAllMeters = routeAllM,
            routeAllSeconds = routeAllSec,
            destination = dest.ifBlank { prev.destination },
            road = road.ifBlank { prev.road },
            limitedSpeed = limitedSpeed,
            curSpeed = curSpeed,
            cameraDist = cameraDist,
            cameraSpeed = cameraSpeed,
            cameraType = cameraType,
            lanes = prev.lanes,
            lanesAt = prev.lanesAt,
            lanesRoad = prev.lanesRoad,
            lastFrameAt = now,
            measurementAt = now,
            amapState = prev.amapState,
            amapStateAt = prev.amapStateAt,
            rawText = "10001",
        )
        publishRoad(prev, navigating, now, received)
        AmapRoutePreview.pending?.let { request ->
            ui.post {
                if (AmapRoutePreview.pending === request && NavStateRepo.state.value.active) {
                    NavPick.onMapStarted()
                }
            }
        }
    }

    /** 40 在引导中也曾出现。未确认的扩展事件不覆盖已有的断流保护状态。 */
    private fun onAmapState(state: Int, now: Long, duringEnd: Boolean) {
        if (state !in 0..99) {
            if (duringEnd && state in 100..999 && Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "结束期间高德扩展事件 state=$state")
            }
            return
        }
        val updated = NavStateRepo.state.value.copy(amapState = state, amapStateAt = now)
        NavStateRepo.update(AmapStatusRules.prune(updated, now))
    }

    /** 60021 巡航路名：高德巡航时即使没有 10001 转向帧，也能展示巡航态与道路名。 */
    private fun onCruiseRoad(b: Bundle, now: Long, received: Long) {
        val road = bundleString(b, "curRoadName").ifBlank { bundleString(b, "CUR_ROAD_NAME") }.take(120)
        if (road.isBlank()) return
        val prev = NavStateRepo.state.value
        if (prev.active) {
            // 导航中 60021 可能只是后台巡航路名，不覆盖当前引导；仅保留旧值
            return
        }
        val cruise = prev.copy(cruising = true, road = road, lastFrameAt = now, rawText = "10001")
        publishRoad(prev, cruise, now, received)
    }

    private fun publishRoad(prev: NavState, next: NavState, now: Long, received: Long) {
        val merged = laneFrames.onRoad(prev, next, received)
        NavStateRepo.update(AmapStatusRules.prune(merged, now))
    }

    private fun onTrafficLight(b: Bundle, now: Long) {
        val status = bundleInt(b, "trafficLightStatus", -1)
        // 高德灯态枚举只定义了 0..6，异常值直接忽略，不清掉当前有效灯态
        if (status !in 0..6) return
        val dir = bundleInt(b, "dir", -1).takeIf { it in -1..360 } ?: -1
        val red = bundleInt(b, "redLightCountDownSeconds", -1)
            .takeIf { it in 0..MAX_LIGHT_SECONDS } ?: -1
        val wait = bundleInt(b, "waitRound", -1).takeIf { it in 0..MAX_WAIT_ROUND } ?: -1
        val green = bundleInt(b, "greenLightLastSecond", -1)
            .takeIf { it in 0..MAX_LIGHT_SECONDS } ?: -1
        val resolved = TrafficParsers.resolveLight(status, red, green)
        if (resolved.color == TrafficLightColor.NONE) {
            TrafficRepo.clearLight()
            return
        }
        TrafficRepo.updateLight(
            TrafficLightSnapshot(
                color = resolved.color,
                seconds = resolved.seconds,
                direction = dir,
                waitRound = wait,
                rawStatus = status,
                updatedAt = now
            )
        )
    }

    private fun onTmcSegment(b: Bundle, now: Long) {
        val raw = bundleString(b, "EXTRA_TMC_SEGMENT")
        if (raw.length > TrafficParsers.MAX_TMC_JSON_CHARS) {
            Log.w(TAG, "忽略超长 TMC 广播 chars=${raw.length}")
            return
        }
        val snap = TrafficParsers.parseTmc(raw, now)
        if (snap.active) TrafficRepo.updateRoad(snap) else TrafficRepo.clearRoad()
    }

    private fun onDriveWay(b: Bundle, now: Long, received: Long) {
        val raw = bundleString(b, "EXTRA_DRIVE_WAY")
        if (raw.isBlank()) return
        if (raw.length > LaneParsers.MAX_JSON_CHARS) {
            Log.w(TAG, "忽略超长车道广播 chars=${raw.length}")
            return
        }
        val parsed = LaneParsers.parseDriveWay(raw) ?: return
        val prev = NavStateRepo.state.value
        val next = laneFrames.onLanes(prev, parsed, received, now)
        if (next !== prev) {
            val updated = AmapStatusRules.prune(next, now).copy(updatedAt = now)
            NavStateRepo.state.compareAndSet(prev, updated)
        }
    }

    private fun bundleInt(b: Bundle, key: String, fallback: Int): Int {
        if (!b.containsKey(key)) return fallback
        return runCatching {
            when (val v = b.get(key)) {
                is Number -> v.toInt()
                is String -> v.trim().toIntOrNull() ?: fallback
                is Boolean -> if (v) 1 else 0
                else -> fallback
            }
        }.getOrDefault(fallback)
    }

    private fun bundleString(b: Bundle, key: String): String = runCatching {
        b.getString(key).orEmpty()
    }.getOrDefault("")

    private fun fmtKm(m: Int): String {
        val km = m / 1000.0
        return if (km >= 10) String.format("%.0f", km) else String.format("%.1f", km)
    }
}