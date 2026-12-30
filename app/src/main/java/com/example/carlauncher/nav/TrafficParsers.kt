package com.example.carlauncher.nav

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * 高德车机版红绿灯 / 路况广播字段解析。
 *
 * 字段出处（本机高德 9.5 APK dex 核对）：
 * - KEY_TYPE=60073：trafficLightStatus / dir / redLightCountDownSeconds / waitRound /
 *   greenLightLastSecond（高德车机版标准广播，RspTrafficLightsCountdownInfoModel）；
 * - KEY_TYPE=13011：EXTRA_TMC_SEGMENT（JSON 字符串），结构来自 TmcSegmentDispatchAction：
 *   { tmc_segment_enabled, total_distance, residual_distance, finish_distance,
 *     tmc_segment_size, tmc_info: [{ tmc_segment_number, tmc_status,
 *     tmc_segment_distance, tmc_traveltime, tmc_segment_percent }] }；
 * - KEY_TYPE=10001：TRAFFIC_LIGHT_NUM / routeRemainTrafficLightNum（红线内信号灯数）。
 */
object TrafficParsers {

    /** 高德路况广播是外部输入：限制 JSON 长度、分段数量与距离范围，避免畸形/伪造广播拖慢解析 */
    const val MAX_TMC_JSON_CHARS = 64 * 1024
    const val MAX_TMC_ITEMS = 256
    const val MAX_TRAFFIC_SEGMENTS = 16
    private const val MAX_DISTANCE_M = 5_000_000
    private const val MAX_PERCENT = 100.0

    data class LightResult(
        val color: TrafficLightColor,
        val seconds: Int,
        val inferred: Boolean = false
    )

    /**
     * 高德灯态枚举按 AutoSDK 常见顺序：0=INIT，1=红，2=绿，3=黄，4/5/6=对应闪烁。
     * 同时用倒计时字段兜底：若灯态与唯一非零的倒计时字段矛盾（例如版本枚举顺序差异），
     * 以非零倒计时字段反推灯色，避免出现“绿灯 28 秒红倒计时”这类错配。
     */
    fun resolveLight(status: Int, redSeconds: Int, greenSeconds: Int): LightResult {
        val base = when (status) {
            1, 4 -> TrafficLightColor.RED
            2, 5 -> TrafficLightColor.GREEN
            3, 6 -> TrafficLightColor.YELLOW
            0 -> TrafficLightColor.NONE
            else -> TrafficLightColor.UNKNOWN
        }
        val redPos = redSeconds > 0
        val greenPos = greenSeconds > 0

        if (base == TrafficLightColor.NONE) {
            if (!redPos && !greenPos) return LightResult(TrafficLightColor.NONE, -1)
            val inferredColor = when {
                redPos && !greenPos -> TrafficLightColor.RED
                greenPos && !redPos -> TrafficLightColor.GREEN
                else -> TrafficLightColor.UNKNOWN
            }
            val sec = if (redPos && !greenPos) redSeconds else if (greenPos && !redPos) greenSeconds
                else maxOf(redSeconds, greenSeconds)
            return LightResult(inferredColor, sec.coerceAtLeast(-1), inferred = true)
        }

        if (base == TrafficLightColor.RED && !redPos && greenPos) {
            return LightResult(TrafficLightColor.GREEN, greenSeconds, inferred = true)
        }
        if (base == TrafficLightColor.GREEN && !greenPos && redPos) {
            return LightResult(TrafficLightColor.RED, redSeconds, inferred = true)
        }

        val sec = when (base) {
            TrafficLightColor.RED -> redSeconds.takeIf { it >= 0 } ?: -1
            TrafficLightColor.GREEN -> greenSeconds.takeIf { it >= 0 } ?: -1
            TrafficLightColor.YELLOW -> when {
                greenSeconds > 0 -> greenSeconds
                redSeconds > 0 -> redSeconds
                greenSeconds >= 0 -> greenSeconds
                redSeconds >= 0 -> redSeconds
                else -> -1
            }
            TrafficLightColor.UNKNOWN -> when {
                redSeconds >= 0 && greenSeconds >= 0 -> maxOf(redSeconds, greenSeconds)
                redSeconds >= 0 -> redSeconds
                greenSeconds >= 0 -> greenSeconds
                else -> -1
            }
            else -> -1
        }
        return LightResult(base, sec)
    }

    /**
     * 解析 13011 的 EXTRA_TMC_SEGMENT。兼容官方 TmcSegmentDispatchAction 的
     * tmc_info 结构，也兼容 RouteTMCSegment 的 tmcInfoList 结构。
     */
    fun parseTmc(raw: String?, nowMs: Long): RoadTrafficSnapshot {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return RoadTrafficSnapshot(updatedAt = nowMs)
        if (text.length > MAX_TMC_JSON_CHARS) return RoadTrafficSnapshot(updatedAt = nowMs)
        return runCatching {
            if (text.startsWith("[")) {
                val arr = JSONArray(text)
                val top = collectSegmentObjects(arr)
                buildTmc(top, enabled = true, totalDistance = -1, nowMs)
            } else {
                val o = JSONObject(text)
                val enabled = parseBool(o.opt("tmc_segment_enabled")) ?: true
                if (!enabled) return@runCatching RoadTrafficSnapshot(updatedAt = nowMs)
                val arr = o.optJSONArray("tmc_info")
                    ?: o.optJSONArray("tmcInfoList")
                    ?: o.optJSONArray("tmc_segments")
                val items = if (arr != null) collectSegmentObjects(arr) else emptyList()
                val total = parseInt(o.opt("total_distance"))
                    .takeIf { it > 0 }
                    ?.coerceAtMost(MAX_DISTANCE_M)
                    ?: parseInt(o.opt("totalDistance"))
                        .takeIf { it > 0 }
                        ?.coerceAtMost(MAX_DISTANCE_M)
                    ?: -1
                buildTmc(items, enabled = true, totalDistance = total, nowMs)
            }
        }.getOrElse { RoadTrafficSnapshot(updatedAt = nowMs) }
    }

    private fun collectSegmentObjects(arr: JSONArray): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        val topLimit = minOf(arr.length(), MAX_TMC_ITEMS)
        outer@ for (i in 0 until topLimit) {
            if (out.size >= MAX_TMC_ITEMS) break
            val o = arr.optJSONObject(i) ?: continue
            // 兼容数组元素本身是 TmcSegmentModel（内含 tmcInfoList / tmc_info 数组）
            val nested = o.optJSONArray("tmcInfoList") ?: o.optJSONArray("tmc_info")
            if (nested != null) {
                val nestedLimit = minOf(nested.length(), MAX_TMC_ITEMS - out.size)
                for (j in 0 until nestedLimit) {
                    if (out.size >= MAX_TMC_ITEMS) break@outer
                    nested.optJSONObject(j)?.let { out.add(it) }
                }
            } else {
                out.add(o)
            }
        }
        return out
    }

    private fun buildTmc(
        items: List<JSONObject>,
        enabled: Boolean,
        totalDistance: Int,
        nowMs: Long
    ): RoadTrafficSnapshot {
        if (!enabled || items.isEmpty()) return RoadTrafficSnapshot(updatedAt = nowMs)
        var clear = 0L
        var slow = 0L
        var congested = 0L
        var severe = 0L
        var sumTotal = 0L
        var worst = RoadCongestion.UNKNOWN
        val ordered = ArrayList<RoadTrafficSegment>()
        for (item in items) {
            val status = parseCongestion(item.opt("tmc_status") ?: item.opt("status"))
            var dist = parseInt(item.opt("tmc_segment_distance"))
            if (dist < 0) dist = parseInt(item.opt("distance"))
            if (dist < 0) {
                val pct = parseDouble(item.opt("tmc_segment_percent") ?: item.opt("percent"))
                    .takeIf { it.isFinite() }
                    ?.coerceIn(0.0, MAX_PERCENT)
                    ?: 0.0
                if (pct > 0.0 && totalDistance > 0) {
                    dist = (totalDistance * pct / 100.0).roundToInt()
                }
            }
            val d = dist.coerceIn(0, MAX_DISTANCE_M).toLong()
            when (status) {
                RoadCongestion.CLEAR -> clear += d
                RoadCongestion.SLOW -> slow += d
                RoadCongestion.CONGESTED -> congested += d
                RoadCongestion.SEVERE -> severe += d
                RoadCongestion.UNKNOWN -> Unit
            }
            if (d > 0) sumTotal += d
            if (status.rank > worst.rank) worst = status
            if (d > 0 && status != RoadCongestion.UNKNOWN) {
                val last = ordered.lastOrNull()
                if (last != null && last.congestion == status) {
                    ordered[ordered.size - 1] = last.copy(
                        distanceM = (last.distanceM.coerceAtLeast(0) + d.coerceAtMost(Int.MAX_VALUE.toLong()))
                            .coerceAtMost(MAX_DISTANCE_M.toLong()).toInt()
                    )
                } else if (ordered.size < MAX_TRAFFIC_SEGMENTS) {
                    ordered.add(RoadTrafficSegment(status, d.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()))
                }
            }
        }
        if (worst == RoadCongestion.UNKNOWN) return RoadTrafficSnapshot(updatedAt = nowMs)
        fun clampMeters(v: Long): Int = v.coerceIn(0L, MAX_DISTANCE_M.toLong()).toInt()
        val total = if (sumTotal > 0L) sumTotal else totalDistance.toLong()
        return RoadTrafficSnapshot(
            congestion = worst,
            congestedMeters = if (congested + severe > 0L) clampMeters(congested + severe) else -1,
            slowMeters = if (slow > 0L) clampMeters(slow) else -1,
            totalMeters = if (total > 0L) clampMeters(total) else -1,
            updatedAt = nowMs,
            segments = ordered
        )
    }

    private fun parseCongestion(v: Any?): RoadCongestion {
        val s = v?.toString()?.trim()?.lowercase().orEmpty()
        if (s.isEmpty()) return RoadCongestion.UNKNOWN
        return when (s) {
            "1", "clear", "smooth", "畅通" -> RoadCongestion.CLEAR
            "2", "slow", "缓行" -> RoadCongestion.SLOW
            "3", "congested", "jam", "拥堵" -> RoadCongestion.CONGESTED
            "4", "severe", "heavy", "严重拥堵" -> RoadCongestion.SEVERE
            else -> RoadCongestion.UNKNOWN
        }
    }

    private fun parseBool(v: Any?): Boolean? = when (v) {
        null -> null
        is Boolean -> v
        is Number -> v.toInt() != 0
        else -> when (v.toString().trim().lowercase()) {
            "1", "true", "yes", "on" -> true
            "0", "false", "no", "off" -> false
            else -> null
        }
    }

    private fun parseInt(v: Any?): Int {
        if (v == null || v == JSONObject.NULL) return -1
        if (v is Number) return v.toInt()
        val s = v.toString().trim()
        return s.toIntOrNull() ?: s.toDoubleOrNull()?.roundToInt() ?: -1
    }

    private fun parseDouble(v: Any?): Double {
        if (v == null || v == JSONObject.NULL) return -1.0
        if (v is Number) return v.toDouble()
        return v.toString().trim().toDoubleOrNull() ?: -1.0
    }
}