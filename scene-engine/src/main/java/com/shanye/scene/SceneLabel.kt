package com.shanye.scene

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Recognize declarative clock/calendar controls. Only numeric properties and known formats are used. */
internal class SceneLabel private constructor(
    val format: String, val points: Float, val skew: VerticalSkew, val digital: Boolean,
    val weekday: Boolean, private val uppercase: Boolean, val font: String, val blur: Float, val glow: Float
) {
    private val formatter = DateTimeFormatter.ofPattern(format,Locale.ENGLISH)
    val refreshMs = if (format.contains("ss")) 1000L else 60000L
    fun value(ms: Long, zone: ZoneId): String {
        val text = formatter.format(Instant.ofEpochMilli(ms).atZone(zone))
        return if (uppercase) text.uppercase(Locale.ENGLISH) else text
    }

    companion object {
        fun parse(item: JSONObject, project: JSONObject): SceneLabel? {
            val text = item.optJSONObject("text") ?: return null
            val controls = text.optJSONObject("scriptproperties") ?: JSONObject()
            val sample = text.optString("value").take(100)
            val name = item.optString("name").lowercase(Locale.ROOT).replace(" ","")
            val font = item.optString("font").substringAfterLast('/').lowercase(Locale.ROOT)
            fun resolved(raw: Any?): Any? {
                var value = raw
                repeat(6) {
                    val binding = value as? JSONObject ?: return value
                    val user = binding.opt("user") as? String
                    value = user?.let { project.optJSONObject(it)?.opt("value") } ?: binding.opt("value")
                }
                return null
            }
            fun flag(key: String, fallback: Boolean) = when (resolved(controls.opt(key))?.toString()) {
                "true","1" -> true
                "false","0" -> false
                else -> fallback
            }
            val day = name == "day" || name == "daytext" || name == "weekday" || name == "星期"
            val digital = "segment" in font
            val format = when {
                day -> "EEEE"
                name.contains("clock") || name == "time" || name == "时间" || controls.has("use24hFormat") -> {
                    val use24 = flag("use24hFormat",!sample.contains("AM") && !sample.contains("PM"))
                    val seconds = flag("showSeconds",false)
                    (if (use24) "HH:mm" else "hh:mm") + (if (seconds) ":ss" else "") +
                        (if (use24) "" else " a")
                }
                name.startsWith("date") || name == "日期" || controls.has("monthFormat") -> when {
                    digital || controls.has("showYear") -> if (flag("showYear",true)) "yyyy-MM-dd" else "MM-dd"
                    controls.has("format") -> "EEEE, MMMM d, yyyy"
                    flag("showDay",false) -> "EEEE MMMM d"
                    controls.optString("monthFormat") == "3" -> "d MMMM yyyy"
                    else -> "d MMM yyyy"
                }
                else -> return null
            }
            val points = resolved(item.opt("pointsize"))?.toString()?.toFloatOrNull()
                ?.takeIf { it.isFinite() }?.coerceIn(2f,160f) ?: 20f
            val effects = item.optJSONArray("effects")
            var blur = 0f
            var glow = 0f
            for (i in 0 until minOf(effects?.length() ?: 0,32)) {
                val fx = effects?.optJSONObject(i) ?: continue
                if (resolved(fx.opt("visible"))?.toString() in listOf("false","0")) continue
                val kind = fx.optString("file").substringBeforeLast('/').substringAfterLast('/')
                val steps = fx.optJSONArray("passes") ?: continue
                fun number(pass: Int, key: String, default: Float): Float {
                    val value = steps.optJSONObject(pass)?.optJSONObject("constantshadervalues")?.opt(key)
                    return resolved(value)?.toString()?.substringBefore(' ')?.toFloatOrNull()
                        ?.takeIf { it.isFinite() }?.coerceIn(0f,4f) ?: default
                }
                when (kind) {
                    "blurprecise" -> blur = number(0,"scale",1f)
                    "shine" -> glow = number(1,"rayintensity",.5f)
                }
            }
            return SceneLabel(format,points,VerticalSkew.parse(effects),
                digital,day,day || format == "d MMM yyyy",SceneArchive.normal(item.optString("font")),blur,glow)
        }
    }
}
