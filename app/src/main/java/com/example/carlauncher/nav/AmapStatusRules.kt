package com.example.carlauncher.nav

/**
 * 高德导航/巡航状态的纯生命周期规则，便于 JVM 单测覆盖。
 *
 * 设计取舍（对齐 NiSA 的保护性实现，但保留我方 6 秒首跳）：
 * - 导航态：6 秒收不到 10001 时，如果高德最近的 10019 仍明确报告“导航中(15)”，
 *   允许最多 30 秒断流宽限，避免隧道/高负载丢帧让导航台整块消失；否则 6 秒退出。
 * - 巡航态：10001 的剩余里程/时间为 0，只看最近 12 秒内是否仍有巡航帧或 60021 路名。
 * - 车道：导航同一引导段（NEXT_ROAD_NAME 不变）最多保留 5 分钟；换引导段立即清空。
 *   巡航/无导航没有转向引导段，最多保留 120 秒，满足实车 13012 约 2~3 帧/分钟的发送节奏。
 */
object AmapStatusRules {
    const val NAV_STALE_MS = 6_000L
    const val NAV_GRACE_MS = 30_000L
    const val CRUISE_STALE_MS = 12_000L
    const val STATE_FRESH_MS = 30_000L
    const val LANE_STALE_MS = 300_000L
    const val LANE_IDLE_STALE_MS = 120_000L
    const val MAX_LANES = 12

    fun icon(raw: Int): Int = when (raw) {
        65 -> 4 // 左前
        66 -> 5 // 右前
        15 -> 9 // 到达（对齐我方的 flag 编码）
        else -> raw
    }

    /** 优先保留高德的历史拼法，兼容正常拼法。 */
    fun roundaboutExit(legacy: Int, alternate: Int): Int =
        legacy.takeIf { it in 1..20 } ?: alternate.takeIf { it in 1..20 } ?: -1

    fun turnIcon(prev: NavState, icon: Int, road: String, destination: String): Int = when {
        icon > 0 -> icon
        !prev.active || prev.demo -> 0
        road.isNotBlank() && prev.turnRoad.isNotBlank() && road != prev.turnRoad -> 0
        destination.isNotBlank() && prev.destination.isNotBlank() && destination != prev.destination -> 0
        else -> prev.turnIcon
    }

    /** 同一出口的稀疏帧可能只给剩余距离。换路、重算、出口信息不可靠时不猜。 */
    fun exitForTurn(
        prev: NavState, icon: Int, exit: Int, road: String, distance: Int, destination: String
    ): Int = when {
        icon != 10 -> -1
        exit in 1..20 -> exit
        !prev.active || prev.demo || prev.turnIcon != 10 || prev.roundaboutNum !in 1..20 -> -1
        road.isBlank() || road != prev.turnRoad || distance !in 0..prev.turnDistanceM -> -1
        destination.isNotBlank() && prev.destination.isNotBlank() && destination != prev.destination -> -1
        else -> prev.roundaboutNum
    }

    fun lanesVisible(state: NavState, nowMs: Long): Boolean {
        if (state.lanes.isEmpty() || state.lanesAt <= 0L) return false
        val age = nowMs - state.lanesAt
        if (age < 0L) return false
        // 仅导航态按同一引导段保留 5 分钟；巡航没有转向引导段，按无导航 120 秒过期
        if (age > (if (state.active) LANE_STALE_MS else LANE_IDLE_STALE_MS)) return false
        val segment = state.turnRoad.trim()
        val laneSegment = state.lanesRoad.trim()
        if (state.active && segment.isNotBlank() && laneSegment.isNotBlank() && segment != laneSegment) {
            return false
        }
        return true
    }

    /** 清理过期字段；只返回新状态，不做 IO。 */
    fun prune(state: NavState, nowMs: Long): NavState {
        if (state == NavState()) return state
        var out = state
        val frameAt = if (out.lastFrameAt > 0L) out.lastFrameAt else out.updatedAt
        val stateFresh = out.amapState == 15 && out.amapStateAt > 0L &&
            nowMs - out.amapStateAt in 0L..STATE_FRESH_MS

        if (out.active) {
            val age = if (frameAt > 0L) nowMs - frameAt else Long.MAX_VALUE
            when {
                age <= NAV_STALE_MS -> Unit
                stateFresh && age <= NAV_GRACE_MS -> Unit
                else -> out = out.copy(
                    active = false,
                    turnIcon = 0,
                    turnDistanceM = -1,
                    turnRoad = "",
                    nextNextRoad = "",
                    nextNextTurnIcon = 0,
                    roundaboutNum = -1,
                    routeRemainMeters = -1,
                    routeRemainSeconds = -1,
                    minutes = 0,
                    distanceKm = "",
                    distanceMeters = -1,
                    destination = "",
                    lanes = emptyList(),
                    lanesAt = 0L,
                    lanesRoad = ""
                )
            }
        }
        if (!out.active && out.cruising) {
            val age = if (frameAt > 0L) nowMs - frameAt else Long.MAX_VALUE
            if (age > CRUISE_STALE_MS) {
                out = out.copy(
                    cruising = false,
                    road = "",
                    lanes = emptyList(),
                    lanesAt = 0L,
                    lanesRoad = "",
                    limitedSpeed = -1,
                    curSpeed = -1,
                    cameraDist = -1,
                    cameraSpeed = -1,
                    cameraType = -1
                )
            }
        }
        if (out.lanes.isNotEmpty() && !lanesVisible(out, nowMs)) {
            out = out.copy(lanes = emptyList(), lanesAt = 0L, lanesRoad = "")
        }
        if (out.lanes.isEmpty() && out.lanesAt != 0L) {
            out = out.copy(lanesAt = 0L, lanesRoad = "")
        }
        // 导航态下若已有车道但记录时还没拿到引导道路，补记为当前引导段
        if (out.active && out.lanes.isNotEmpty() && out.lanesRoad.isBlank() && out.turnRoad.isNotBlank()) {
            out = out.copy(lanesRoad = out.turnRoad)
        }
        return out
    }

    /** 10001 是否属于巡航帧：没有转向动作、没有区间距离/剩余里程。 */
    fun isCruiseFrame(
        disM: Int,
        sec: Int,
        icon: Int,
        segDis: Int?,
        routeRemainM: Int
    ): Boolean = icon <= 0 && disM <= 0 && sec <= 0 &&
        (segDis == null || segDis <= 0) && routeRemainM <= 0
}