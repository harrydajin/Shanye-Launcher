package com.example.carlauncher.nav

/**
 * 13012 有时比首条 10001 / 60021 早到。只等一个很短的配对窗口，最多保留一组；
 * 收包先后按 elapsedRealtime，显示和已有状态的有效期仍用系统时间。
 */
internal class AmapLaneFrames {
    private data class Early(val lanes: List<NavLane>, val received: Long, val wallMs: Long)
    private var early: Early? = null

    @Synchronized fun reset() { early = null }

    @Synchronized fun onLanes(
        state: NavState, lanes: List<NavLane>, received: Long, wallMs: Long
    ): NavState {
        early = null
        if (state.demo) return state
        if (lanes.isEmpty()) return state.withoutLanes()
        val packet = Early(lanes.take(AmapStatusRules.MAX_LANES), received, wallMs)
        if (!state.active && !state.cruising) {
            early = packet
            return state
        }
        return state.attach(packet)
    }

    @Synchronized fun onRoad(previous: NavState, next: NavState, received: Long): NavState {
        val packet = early
        early = null
        if (next.demo) return next
        if (!next.active && !next.cruising) return next.withoutLanes()
        if (!previous.active && !previous.cruising && !previous.demo && packet != null &&
            received - packet.received in 0L..750L) return next.attach(packet)
        // 巡航车道不能充当导航推荐车道。路段有明确变化时也不能带入上一段。
        if (previous.active != next.active || previous.cruising != next.cruising ||
            previous.demo || (next.cruising && changed(previous.road, next.road)) ||
            (next.active && (changed(previous.destination, next.destination) ||
                changed(previous.turnRoad, next.turnRoad)))) return next.withoutLanes()
        return next
    }

    private fun changed(a: String, b: String) = a.isNotBlank() && b.isNotBlank() && a.trim() != b.trim()

    private fun NavState.attach(frame: Early) = copy(
        lanes = frame.lanes, lanesAt = frame.wallMs,
        lanesRoad = if (active) turnRoad.trim() else ""
    )

    private fun NavState.withoutLanes() =
        if (lanes.isEmpty() && lanesAt == 0L && lanesRoad.isEmpty()) this
        else copy(lanes = emptyList(), lanesAt = 0L, lanesRoad = "")
}
