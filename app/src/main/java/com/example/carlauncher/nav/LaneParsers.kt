package com.example.carlauncher.nav

import org.json.JSONObject

/**
 * 高德车机版 13012 广播：EXTRA_DRIVE_WAY 为车道线 JSON 串。
 *
 * 实际字段（来自高德 9.5 APK DriveWayInfoDisAction）：
 * {
 *   "drive_way_enabled": true,
 *   "drive_way_size": 3,
 *   "drive_way_info": [
 *     {"drive_way_number": 1, "drive_way_lane_Back_icon": "1",
 *      "drive_way_lane_Extended": "0", "trafficLaneAdvised": true,
 *      "trafficLaneExtendedNew": 0, "trafficLaneType": 0}
 *   ]
 * }
 * drive_way_lane_Back_icon 取值 0..23（0 直行 / 1 左转 / 2 直行+左转 / 3 右转 ...），
 * 21=公交车道，23=可变车道。字段可能是字符串也可能是数字，这里统一宽松解析。
 */
object LaneParsers {
    const val MAX_JSON_CHARS = 4096
    const val MAX_LANES = 12
    const val LANE_STALE_MS = 8_000L

    /**
     * 解析成功且有效时返回按车道编号排序的列表；enabled=false 或列表为空返回空列表；
     * JSON 非法/超限返回 null，调用方应忽略本次广播而不清掉已有车道。
     */
    fun parseDriveWay(raw: String): List<NavLane>? {
        if (raw.length > MAX_JSON_CHARS) return null
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (!optBool(o, "drive_way_enabled")) return emptyList()
        val arr = o.optJSONArray("drive_way_info") ?: return emptyList()
        val out = ArrayList<NavLane>()
        val n = minOf(arr.length(), MAX_LANES)
        for (i in 0 until n) {
            val lo = arr.optJSONObject(i) ?: continue
            val icon = optInt(lo, "drive_way_lane_Back_icon") ?: continue
            if (icon !in 0..255) continue
            val number = optInt(lo, "drive_way_number") ?: (i + 1)
            if (number !in 0..99) continue
            val advised = optBool(lo, "trafficLaneAdvised") ||
                optInt(lo, "drive_way_lane_Extended") == 1
            out += NavLane(number = number, icon = icon, advised = advised)
        }
        return out.sortedBy { it.number }
    }

    private fun optInt(o: JSONObject, key: String): Int? = when (val v = o.opt(key)) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull()
        is Boolean -> if (v) 1 else 0
        else -> null
    }

    private fun optBool(o: JSONObject, key: String): Boolean = when (val v = o.opt(key)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v.trim().equals("true", true) || v.trim() == "1"
        else -> false
    }
}