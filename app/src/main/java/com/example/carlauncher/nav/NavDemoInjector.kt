package com.example.carlauncher.nav

import android.content.Context
import android.os.SystemClock

/**
 * 导航演示注入器：不依赖高德安装/后台运行，也不依赖 Root 或广播权限，
 * 直接向 NavStateRepo / TrafficRepo 写入与真实高德广播同构的模拟数据。
 *
 * 用于在车机上验收：导航转向、次级引导、环岛出口、到达、巡航态、车道、红绿灯倒计时、
 * 车速/限速/电子眼、TMC 路况分段与灵动岛导航台详细/简洁布局。
 * 演示期间 AmapStatus 会停止真实广播覆盖；停止后恢复真实数据来源。
 */
object NavDemoInjector {
    enum class Mode(val label: String) { OFF("停止演示"), NAV("导航演示"), CRUISE("巡航演示") }

    @Volatile
    var mode: Mode = Mode.OFF
        private set

    @Volatile
    private var running = false
    private var worker: Thread? = null

    fun start(ctx: Context, newMode: Mode) {
        stopInternal(clear = true)
        if (newMode == Mode.OFF) return
        mode = newMode
        running = true
        val app = ctx.applicationContext
        val t = Thread({ runLoop(app, newMode) }, "nav-demo-injector")
        t.isDaemon = true
        worker = t
        t.start()
    }

    fun stop() {
        stopInternal(clear = true)
    }

    private fun stopInternal(clear: Boolean) {
        running = false
        mode = Mode.OFF
        worker?.interrupt()
        worker = null
        if (clear) {
            AmapStatus.discardEarlyLanes()
            NavStateRepo.clear()
            TrafficRepo.clearData()
        }
    }

    private fun runLoop(app: Context, demoMode: Mode) {
        val startedAt = SystemClock.elapsedRealtime()
        try {
            while (running) {
                val now = System.currentTimeMillis()
                val elapsedSec = ((SystemClock.elapsedRealtime() - startedAt) / 1000L).toInt()
                when (demoMode) {
                    Mode.NAV -> injectNav(now, elapsedSec)
                    Mode.CRUISE -> injectCruise(now, elapsedSec)
                    Mode.OFF -> return
                }
                injectTraffic(now, elapsedSec)
                Thread.sleep(1_000L)
            }
        } catch (_: InterruptedException) {
            // 正常停止
        } catch (t: Throwable) {
            android.util.Log.w("NavDemoInjector", "演示注入异常: ${t.message}")
            running = false
            mode = Mode.OFF
        }
    }

    private fun injectNav(now: Long, sec: Int) {
        // 每段 12 秒，循环覆盖：左转+次级引导 → 环岛 → 直行 → 掉头 → 到达
        val step = (sec / 12) % 5
        val inStep = sec % 12
        val baseRemain = (5200 - sec * 18).coerceAtLeast(180)
        val turnDis = (280 - inStep * 20).coerceAtLeast(25)
        val (icon, turnRoad, nextNextIcon, nextNextRoad, roundabout) = when (step) {
            0 -> NavStep(2, "泽州路", 3, "迎宾街", -1)
            1 -> NavStep(10, "中原街", 1, "太行路", 3)
            2 -> NavStep(1, "太行路", 8, "文博路", -1)
            3 -> NavStep(8, "文博路", 2, "泽州路", -1)
            else -> NavStep(9, "晋城市人民政府", 0, "", -1)
        }
        val curRoad = when (step) {
            0 -> "建设街"
            1 -> "泽州路"
            2 -> "中原街"
            3 -> "太行路"
            else -> "文博路"
        }
        val lanes = when (step) {
            0 -> listOf(
                NavLane(1, 1, false), NavLane(2, 2, true),
                NavLane(3, 2, false), NavLane(4, 3, false)
            )
            1 -> listOf(
                NavLane(1, 2, false), NavLane(2, 1, true),
                NavLane(3, 1, true), NavLane(4, 3, false)
            )
            2 -> listOf(
                NavLane(1, 1, true), NavLane(2, 1, false), NavLane(3, 3, false)
            )
            3 -> listOf(
                NavLane(1, 8, true), NavLane(2, 2, false), NavLane(3, 3, false)
            )
            else -> listOf(NavLane(1, 1, true), NavLane(2, 1, false))
        }
        val speed = if (step == 4) 18 else 42 + (inStep % 4) * 2
        val state = NavState(
            active = true,
            cruising = false,
            demo = true,
            minutes = ((baseRemain / 750.0).coerceAtLeast(0.5)).toInt().coerceAtLeast(1),
            distanceKm = if (baseRemain >= 1000) "%.1f".format(baseRemain / 1000.0) else "",
            distanceMeters = baseRemain,
            turnIcon = icon,
            turnDistanceM = if (step == 4) -1 else turnDis,
            turnRoad = turnRoad,
            nextNextRoad = nextNextRoad,
            nextNextTurnIcon = nextNextIcon,
            roundaboutNum = roundabout,
            routeRemainMeters = baseRemain,
            routeRemainSeconds = baseRemain / 12,
            routeAllMeters = 5200,
            routeAllSeconds = 440,
            destination = "晋城市人民政府",
            road = "$curRoad → $turnRoad",
            limitedSpeed = 50,
            curSpeed = speed,
            cameraDist = (360 - sec * 12 % 300).coerceAtLeast(60),
            cameraSpeed = 60,
            cameraType = 1015,
            lanes = lanes,
            lanesAt = now,
            lanesRoad = turnRoad,
            lastFrameAt = now,
            amapState = 15,
            amapStateAt = now,
            rawText = "10001"
        )
        NavStateRepo.update(state)
    }

    private fun injectCruise(now: Long, sec: Int) {
        val roads = listOf("迎宾街", "泽州路", "太行路", "文博路")
        val idx = (sec / 10) % roads.size
        val lanes = listOf(
            NavLane(1, 1, true),
            NavLane(2, 1, true),
            NavLane(3, 1, false),
            NavLane(4, 3, false)
        )
        val state = NavState(
            active = false,
            cruising = true,
            demo = true,
            road = roads[idx],
            limitedSpeed = 50,
            curSpeed = 38 + (sec % 9),
            cameraDist = (240 - sec * 9 % 200).coerceAtLeast(40),
            cameraSpeed = 60,
            cameraType = 1017,
            lanes = lanes,
            lanesAt = now,
            lanesRoad = "",
            lastFrameAt = now,
            amapState = 40,
            amapStateAt = now,
            rawText = "10001"
        )
        NavStateRepo.update(state)
    }

    private fun injectTraffic(now: Long, sec: Int) {
        // 信号灯 40 秒周期：红灯 25 秒 → 绿灯 12 秒 → 黄灯 3 秒
        val phase = sec % 40
        val color: TrafficLightColor
        val seconds: Int
        when {
            phase < 25 -> {
                color = TrafficLightColor.RED
                seconds = 25 - phase
            }
            phase < 37 -> {
                color = TrafficLightColor.GREEN
                seconds = 37 - phase
            }
            else -> {
                color = TrafficLightColor.YELLOW
                seconds = 40 - phase
            }
        }
        TrafficRepo.updateLight(
            TrafficLightSnapshot(
                color = color,
                seconds = seconds,
                direction = -1,
                waitRound = if (sec >= 40) 2 else 1,
                rawStatus = when (color) {
                    TrafficLightColor.RED -> 3
                    TrafficLightColor.GREEN -> 1
                    else -> 2
                },
                updatedAt = now
            )
        )
        val road = RoadTrafficSnapshot(
            congestion = RoadCongestion.SLOW,
            congestedMeters = 420,
            slowMeters = 0,
            totalMeters = 1300,
            updatedAt = now,
            segments = listOf(
                RoadTrafficSegment(RoadCongestion.CLEAR, 320),
                RoadTrafficSegment(RoadCongestion.SLOW, 280),
                RoadTrafficSegment(RoadCongestion.CONGESTED, 360),
                RoadTrafficSegment(RoadCongestion.SEVERE, 160),
                RoadTrafficSegment(RoadCongestion.CLEAR, 180)
            )
        )
        TrafficRepo.updateRoad(road)
        TrafficRepo.updateRemainLights(3, now)
    }

    private data class NavStep(
        val icon: Int,
        val road: String,
        val nextNextIcon: Int,
        val nextNextRoad: String,
        val roundabout: Int
    )
}