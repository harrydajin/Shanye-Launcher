package com.example.carlauncher.nav

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArraySet

/** 红绿灯/路况数据的有效期：1Hz 广播下留几秒抖动余量，超时自动隐藏避免残留旧倒计时。 */
object TrafficTtl {
    /** 实车 60073 最大帧间隔约 4.6 秒，留足广播间隔余量避免红绿灯倒计时闪烁/消失 */
    const val LIGHT_MS = 10_000L
    const val ROAD_MS = 12_000L
    const val REMAIN_LIGHTS_MS = 8_000L
}

enum class TrafficLightColor(val wire: String, val label: String) {
    NONE("", ""),
    RED("red", "红灯"),
    GREEN("green", "绿灯"),
    YELLOW("yellow", "黄灯"),
    UNKNOWN("unknown", "红绿灯");

    companion object {
        fun fromWire(s: String): TrafficLightColor =
            entries.firstOrNull { it.wire == s.trim().lowercase() } ?: NONE
    }
}

enum class RoadCongestion(val wire: String, val label: String, val rank: Int) {
    UNKNOWN("", "", 0),
    CLEAR("clear", "畅通", 1),
    SLOW("slow", "缓行", 2),
    CONGESTED("congested", "拥堵", 3),
    SEVERE("severe", "严重拥堵", 4);

    companion object {
        fun fromWire(s: String): RoadCongestion =
            entries.firstOrNull { it.wire == s.trim().lowercase() } ?: UNKNOWN
    }
}

/** 数据源接入状态：用于在权限/服务不可用时如实提示，不伪造路况数据。 */
enum class TrafficAccess {
    IDLE,
    CONNECTING,
    WAITING_NAV,
    READY,
    UNAVAILABLE
}

data class TrafficLightSnapshot(
    val color: TrafficLightColor = TrafficLightColor.NONE,
    /** 收到报文那一刻的剩余秒数；-1 表示该灯态没有提供倒计时 */
    val seconds: Int = -1,
    val direction: Int = -1,
    val waitRound: Int = -1,
    val rawStatus: Int = -1,
    val updatedAt: Long = 0L
) {
    val active: Boolean get() = color != TrafficLightColor.NONE && updatedAt > 0L

    fun fresh(nowMs: Long, ttlMs: Long = TrafficTtl.LIGHT_MS): Boolean {
        if (!active) return false
        val age = nowMs - updatedAt
        return age in 0..ttlMs
    }

    /** 同秒内原样重发的倒计时不重新起表。变色、方向变化或新的整秒读数优先。 */
    internal fun accept(next: TrafficLightSnapshot): TrafficLightSnapshot {
        if (!active || !next.active || seconds < 0) return next
        val delta = next.updatedAt - updatedAt
        return if (delta in 0L..999L && next.copy(updatedAt = updatedAt) == this) this else next
    }

    fun secondsAt(nowMs: Long): Int {
        if (seconds < 0) return -1
        val elapsed = ((nowMs - updatedAt).coerceAtLeast(0L) / 1000L).toInt()
        return (seconds - elapsed).coerceAtLeast(0)
    }
}

data class RoadTrafficSegment(
    val congestion: RoadCongestion = RoadCongestion.UNKNOWN,
    val distanceM: Int = -1
)

data class RoadTrafficSnapshot(
    val congestion: RoadCongestion = RoadCongestion.UNKNOWN,
    val congestedMeters: Int = -1,
    val slowMeters: Int = -1,
    val totalMeters: Int = -1,
    val updatedAt: Long = 0L,
    /** 前方路段顺序片段，用于导航台绘制类似高德的分段路况条；老来源可为空 */
    val segments: List<RoadTrafficSegment> = emptyList()
) {
    val active: Boolean get() = congestion != RoadCongestion.UNKNOWN && updatedAt > 0L

    fun fresh(nowMs: Long, ttlMs: Long = TrafficTtl.ROAD_MS): Boolean {
        if (!active) return false
        val age = nowMs - updatedAt
        return age in 0..ttlMs
    }
}

data class TrafficState(
    /** 当前默认导航应用 id（与 NavApp.id 对应），数据只跟随默认导航应用 */
    val sourceId: String = "",
    val sourceLabel: String = "",
    val remainLights: Int = -1,
    val remainLightsAt: Long = 0L,
    val light: TrafficLightSnapshot = TrafficLightSnapshot(),
    val road: RoadTrafficSnapshot = RoadTrafficSnapshot(),
    /** 数据源接入状态（目前仅百度接入会更新；高德保持 IDLE） */
    val access: TrafficAccess = TrafficAccess.IDLE,
    /** 不可用原因，例如“缺少 Root 授权”；UI 只在 UNAVAILABLE 时直接展示 */
    val accessMessage: String = ""
) {
    fun remainLightsFresh(nowMs: Long): Boolean {
        if (remainLights < 0 || remainLightsAt <= 0L) return false
        return nowMs - remainLightsAt in 0..TrafficTtl.REMAIN_LIGHTS_MS
    }

    fun hasVisualData(nowMs: Long): Boolean =
        light.fresh(nowMs) || road.fresh(nowMs) || remainLightsFresh(nowMs)
}

/** 纯状态规则，方便 JVM 单测；不改 Android 状态。 */
object TrafficStateRules {
    fun pruned(state: TrafficState, nowMs: Long): TrafficState {
        var out = state
        if (out.light.updatedAt > 0L && !out.light.fresh(nowMs)) {
            out = out.copy(light = TrafficLightSnapshot())
        }
        if (out.road.updatedAt > 0L && !out.road.fresh(nowMs)) {
            out = out.copy(road = RoadTrafficSnapshot())
        }
        if (out.remainLightsAt > 0L && !out.remainLightsFresh(nowMs)) {
            out = out.copy(remainLights = -1, remainLightsAt = 0L)
        }
        return out
    }
}

/**
 * 路口红绿灯与沿途路况的统一状态源。
 *
 * 数据源跟随桌面当前默认导航应用（NavEngine.current）：高德车机版通过标准广播
 * 60073（红绿灯倒计时）、13011（TMC 分段路况）、10001（导航信息中的信号灯数）
 * 写入；切换默认导航时自动清空上一来源的数据，避免串台。
 */
object TrafficRepo {
    private val _state = MutableStateFlow(TrafficState())
    val state: StateFlow<TrafficState> = _state.asStateFlow()

    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun emit(next: TrafficState) {
        if (next == _state.value) return
        _state.value = next
        listeners.forEach { runCatching { it() } }
    }

    /** 桌面默认导航变化时调用；来源改变会清掉旧来源的实时数据，保留新来源标识。 */
    fun setDefaultSource(sourceId: String, sourceLabel: String) {
        val cur = _state.value
        if (cur.sourceId == sourceId && cur.sourceLabel == sourceLabel) return
        val next = if (cur.sourceId == sourceId) {
            cur.copy(sourceLabel = sourceLabel)
        } else {
            TrafficState(sourceId = sourceId, sourceLabel = sourceLabel)
        }
        emit(next)
    }

    fun updateLight(light: TrafficLightSnapshot) {
        val cur = _state.value
        emit(cur.copy(light = cur.light.accept(light)))
    }

    fun updateRoad(road: RoadTrafficSnapshot) {
        val cur = _state.value
        emit(cur.copy(road = road))
    }

    fun updateRemainLights(count: Int, nowMs: Long) {
        val cur = _state.value
        val safe = count.coerceAtLeast(0)
        if (cur.remainLights == safe && cur.remainLightsAt > 0L && nowMs - cur.remainLightsAt < 500L) return
        emit(cur.copy(remainLights = safe, remainLightsAt = nowMs))
    }

    fun clearLight() {
        val cur = _state.value
        if (cur.light == TrafficLightSnapshot()) return
        emit(cur.copy(light = TrafficLightSnapshot()))
    }

    fun clearRoad() {
        val cur = _state.value
        if (cur.road == RoadTrafficSnapshot()) return
        emit(cur.copy(road = RoadTrafficSnapshot()))
    }

    fun clearRemainLights() {
        val cur = _state.value
        if (cur.remainLights < 0 && cur.remainLightsAt == 0L) return
        emit(cur.copy(remainLights = -1, remainLightsAt = 0L))
    }

    /** 清掉实时数据但保留当前默认导航来源、名称与接入状态。 */
    fun clearData() {
        val cur = _state.value
        val next = cur.copy(
            remainLights = -1,
            remainLightsAt = 0L,
            light = TrafficLightSnapshot(),
            road = RoadTrafficSnapshot()
        )
        emit(next)
    }

    /** 更新接入状态；与数据更新分离，状态变化也能立刻通知插件刷新卡片。 */
    fun setAccess(access: TrafficAccess, message: String = "") {
        val cur = _state.value
        if (cur.access == access && cur.accessMessage == message) return
        emit(cur.copy(access = access, accessMessage = message))
    }

    /** 定时清理超时字段；返回清理后的快照，不做副作用版本可用 pruned()。 */
    fun prune(nowMs: Long): TrafficState {
        val next = TrafficStateRules.pruned(_state.value, nowMs)
        emit(next)
        return next
    }

    fun pruned(nowMs: Long): TrafficState = TrafficStateRules.pruned(_state.value, nowMs)

    fun hasVisualData(nowMs: Long): Boolean = pruned(nowMs).hasVisualData(nowMs)

    /** 测试用：清空全部状态和监听（非测试路径不要调用）。 */
    internal fun resetForTest() {
        _state.value = TrafficState()
    }
}