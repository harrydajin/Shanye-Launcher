package com.example.carlauncher.scene

import org.json.JSONArray
import org.json.JSONObject

internal object SceneSlots {
    const val MAX = 5

    fun encode(slots: List<SceneRule>) = JSONArray().apply {
        slots.take(MAX).forEach { rule ->
            put(JSONObject().put("on", rule.enabled).put("actions", rule.actions.joinToString(",") { it.name })
                .put("delay", rule.delaySeconds).put("phone", rule.requirePhone).put("outside", rule.outsideNavigation)
                .put("restore", rule.restoreTrip).put("time", rule.time.encode()))
        }
    }.toString()

    fun decode(event: SceneEvent, raw: String?): List<SceneRule> {
        val items = runCatching { JSONArray(raw ?: return emptyList()) }.getOrNull() ?: return emptyList()
        return (0 until minOf(MAX, items.length())).mapNotNull { i ->
            val obj = items.optJSONObject(i) ?: return@mapNotNull null
            val time = SceneTime.decode(obj.optString("time")) ?: return@mapNotNull null
            val delay = obj.optInt("delay", -1).takeIf { it in SceneRule.delays } ?: return@mapNotNull null
            event.normalize(SceneRule(obj.optBoolean("on"), event.decode(obj.optString("actions")), delay,
                obj.optBoolean("phone"), obj.optBoolean("outside"), obj.optBoolean("restore"), time))
        }
    }
}
