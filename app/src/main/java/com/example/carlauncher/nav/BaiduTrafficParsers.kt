package com.example.carlauncher.nav

import org.json.JSONArray
import org.json.JSONObject

/**
 * 百度地图汽车版 LBSApiService 回调字段解析。
 *
 * 数据来自 UID 1000 桥接进程转发的 AIDL 事件（实测 22.2.1）：
 * - add_traffic_info_change_listener：DirectionLightInfo[]，mPeriodLights 里
 *   mLightType 1=红 2=黄 3=绿 4=黄闪，mRemainSec 为倒计时秒数，mShowCountDown=false
 *   时不显示倒计时；同一路口会按方向给出多条，优先取 mTargetDirection=true 的最近一条。
 * - add_on_road_condition_change_listener / add_app_road_condition_change_listener：
 *   RoadCondition[]，roadConditionType 0=无效 1=畅通 2=缓行 3=拥堵 4=严重拥堵。
 * - add_on_remain_info_change_listener / get_remain_info：
 *   { remainDistance(米), remainTime(秒) }。
 * - get_ahead_traffic_light_text：形如“离目的地剩余5个红绿灯”，取数字作为剩余信号灯数。
 * - get_ahead_road_condition_text：结构化路况尚未到达时的兜底文案。
 */
object BaiduTrafficParsers {

    enum class ParseStatus { DATA, EMPTY, INVALID }

    data class LightParse(
        val status: ParseStatus,
        val snapshot: TrafficLightSnapshot? = null
    )

    data class RoadParse(
        val status: ParseStatus,
        val snapshot: RoadTrafficSnapshot? = null
    )

    data class RemainParse(
        val status: ParseStatus,
        val distanceM: Int = -1,
        val remainSec: Int = -1
    )

    private data class LightCandidate(
        val obj: JSONObject,
        val dist: Int,
        val target: Boolean,
        val order: Int
    )

    fun parseTrafficLights(raw: String?, nowMs: Long): LightParse {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return LightParse(ParseStatus.INVALID)
        val arr = runCatching { JSONArray(text) }.getOrNull()
            ?: return LightParse(ParseStatus.INVALID)
        if (arr.length() == 0) return LightParse(ParseStatus.EMPTY)

        val candidates = ArrayList<LightCandidate>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val periods = obj.optJSONArray("mPeriodLights") ?: continue
            if (periods.length() == 0) continue
            val remain = optInt(obj, "mRemainDist", -1).takeIf { it >= 0 }
                ?: optInt(obj, "mAddDist", -1).takeIf { it >= 0 }
                ?: 0
            candidates += LightCandidate(
                obj = obj,
                dist = remain,
                target = optBool(obj, "mTargetDirection", false),
                order = i
            )
        }
        if (candidates.isEmpty()) return LightParse(ParseStatus.EMPTY)

        val targeted = candidates.filter { it.target }
        val pool = if (targeted.isNotEmpty()) targeted else candidates
        val ordered = pool.sortedWith(compareBy<LightCandidate> { it.dist }.thenBy { it.order })

        for (c in ordered) {
            val snap = pickPeriod(c.obj, nowMs) ?: continue
            return LightParse(ParseStatus.DATA, snap)
        }
        return LightParse(ParseStatus.EMPTY)
    }

    private fun pickPeriod(entry: JSONObject, nowMs: Long): TrafficLightSnapshot? {
        val periods = entry.optJSONArray("mPeriodLights") ?: return null
        var fallbackUnknown: TrafficLightSnapshot? = null
        for (i in 0 until periods.length()) {
            val p = periods.optJSONObject(i) ?: continue
            val rawType = optInt(p, "mLightType", 0)
            val backup = p.optString("mBackupText", "") + p.optString("mBlinkText", "")
            val color = when (rawType) {
                1 -> TrafficLightColor.RED
                2, 4 -> TrafficLightColor.YELLOW
                3 -> TrafficLightColor.GREEN
                else -> inferColor(backup)
            }
            if (color == TrafficLightColor.NONE) continue
            val showCountDown = optBool(p, "mShowCountDown", true)
            val remainSec = optInt(p, "mRemainSec", -1)
            val seconds = if (showCountDown && remainSec >= 0) remainSec else -1
            val snap = TrafficLightSnapshot(
                color = color,
                seconds = seconds,
                direction = optInt(entry, "mLightDirection", -1),
                waitRound = -1,
                rawStatus = rawType,
                updatedAt = nowMs
            )
            if (color != TrafficLightColor.UNKNOWN) return snap
            if (fallbackUnknown == null) fallbackUnknown = snap
        }
        return fallbackUnknown
    }

    private fun inferColor(text: String): TrafficLightColor = when {
        text.contains("红") -> TrafficLightColor.RED
        text.contains("绿") -> TrafficLightColor.GREEN
        text.contains("黄") -> TrafficLightColor.YELLOW
        else -> TrafficLightColor.NONE
    }

    /** 解析 add_on_road_condition_change_listener 的数组，兼容单对象与 roadConditionList 包裹。 */
    fun parseRoadConditions(raw: String?, nowMs: Long): RoadParse {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return RoadParse(ParseStatus.INVALID)
        val items = ArrayList<JSONObject>()
        runCatching {
            if (text.startsWith("[")) {
                val arr = JSONArray(text)
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { items += it }
            } else if (text.startsWith("{")) {
                val o = JSONObject(text)
                val arr = o.optJSONArray("roadConditionList")
                    ?: o.optJSONArray("roadConditions")
                if (arr != null) {
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { items += it }
                } else if (o.has("roadConditionType")) {
                    items += o
                } else if (!o.has("progress") && !o.has("index")) {
                    return RoadParse(ParseStatus.INVALID)
                }
            } else {
                return RoadParse(ParseStatus.INVALID)
            }
        }.getOrElse { return RoadParse(ParseStatus.INVALID) }
        return buildRoad(items, nowMs)
    }

    /**
     * 解析 add_app_road_condition_change_listener：
     * index=0 是进度回调（无路况，跳过不算清空）；index=1 才带 roadConditionList。
     */
    fun parseAppRoadCondition(raw: String?, nowMs: Long): RoadParse {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || !text.startsWith("{")) return RoadParse(ParseStatus.INVALID)
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return RoadParse(ParseStatus.INVALID)
        val arr = o.optJSONArray("roadConditionList") ?: o.optJSONArray("roadConditions")
            ?: return RoadParse(ParseStatus.INVALID)
        val items = ArrayList<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { items += it }
        return buildRoad(items, nowMs)
    }

    private fun buildRoad(items: List<JSONObject>, nowMs: Long): RoadParse {
        if (items.isEmpty()) return RoadParse(ParseStatus.EMPTY)
        var total = 0
        var slow = 0
        var congested = 0
        var worst = RoadCongestion.UNKNOWN
        var anyKnown = false
        for (item in items) {
            val type = optInt(item, "roadConditionType", -1)
            val status = mapCongestionType(type)
            if (status == RoadCongestion.UNKNOWN) continue
            anyKnown = true
            val dist = optInt(item, "distance", -1).coerceAtLeast(0)
            total += dist
            if (status == RoadCongestion.SLOW) slow += dist
            if (status == RoadCongestion.CONGESTED || status == RoadCongestion.SEVERE) congested += dist
            if (status.rank > worst.rank) worst = status
        }
        if (!anyKnown || worst == RoadCongestion.UNKNOWN) {
            return RoadParse(ParseStatus.EMPTY)
        }
        return RoadParse(
            ParseStatus.DATA,
            RoadTrafficSnapshot(
                congestion = worst,
                congestedMeters = if (congested > 0) congested else -1,
                slowMeters = if (slow > 0) slow else -1,
                totalMeters = if (total > 0) total else -1,
                updatedAt = nowMs
            )
        )
    }

    private fun mapCongestionType(type: Int): RoadCongestion = when (type) {
        1 -> RoadCongestion.CLEAR
        2 -> RoadCongestion.SLOW
        3 -> RoadCongestion.CONGESTED
        4 -> RoadCongestion.SEVERE
        else -> RoadCongestion.UNKNOWN
    }

    fun parseRemainInfo(raw: String?): RemainParse {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || !text.startsWith("{")) return RemainParse(ParseStatus.INVALID)
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return RemainParse(ParseStatus.INVALID)
        val dist = optInt(o, "remainDistance", -1)
        val sec = optInt(o, "remainTime", -1)
        if (dist < 0 && sec < 0) return RemainParse(ParseStatus.INVALID)
        if (dist <= 0 && sec <= 0) return RemainParse(ParseStatus.EMPTY)
        return RemainParse(ParseStatus.DATA, dist.coerceAtLeast(0), sec.coerceAtLeast(0))
    }

    /** 从“离目的地剩余5个红绿灯”取剩余信号灯数量；没有数字时返回 null。 */
    fun parseRemainLightsText(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val m = Regex("""(\d+)\s*个红绿灯""").find(text)
            ?: Regex("""(\d+)""").find(text)
            ?: return null
        return m.groupValues.getOrNull(1)?.toIntOrNull()
    }

    /** 结构化路况缺失时的文案兜底。 */
    fun parseRoadConditionText(raw: String?): RoadCongestion? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return when {
            text.contains("严重拥堵") -> RoadCongestion.SEVERE
            text.contains("拥堵") -> RoadCongestion.CONGESTED
            text.contains("缓行") -> RoadCongestion.SLOW
            text.contains("畅通") -> RoadCongestion.CLEAR
            else -> null
        }
    }

    private fun optInt(o: JSONObject, key: String, def: Int): Int {
        if (!o.has(key) || o.isNull(key)) return def
        val v = o.opt(key)
        if (v is Number) return v.toInt()
        return v?.toString()?.trim()?.toIntOrNull() ?: v?.toString()?.trim()?.toDoubleOrNull()?.toInt() ?: def
    }

    private fun optBool(o: JSONObject, key: String, def: Boolean): Boolean {
        if (!o.has(key) || o.isNull(key)) return def
        val v = o.opt(key)
        return when (v) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            else -> when (v?.toString()?.trim()?.lowercase()) {
                "true", "1", "yes" -> true
                "false", "0", "no" -> false
                else -> def
            }
        }
    }
}