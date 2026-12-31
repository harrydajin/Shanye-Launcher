package com.shanye.scene

import org.json.JSONArray

/** Positive edge values lift that edge in scene space. Screen pixel Y grows downwards. */
internal data class VerticalSkew(val left: Float, val right: Float) {
    fun offset(x: Float) = left * (1f - x) + right * (1f + x)

    companion object {
        val NONE = VerticalSkew(0f,0f)
        fun parse(effects: JSONArray?): VerticalSkew {
            if (effects == null) return NONE
            for (i in 0 until minOf(effects.length(),48)) {
                val e = effects.optJSONObject(i) ?: continue
                if (SceneArchive.normal(e.optString("file")) != "effects/skew/effect.json") continue
                val visible = e.optJSONObject("visible")?.opt("value") ?: e.opt("visible")
                if (visible?.toString() in listOf("false","0")) continue
                val p = e.optJSONArray("passes")?.optJSONObject(0) ?: continue
                if (p.optJSONObject("combos")?.optInt("MODE",1) == 0) continue
                val values = p.optJSONObject("constantshadervalues") ?: continue
                fun edge(name: String): Float {
                    val value = values.optJSONObject(name)?.opt("value") ?: values.opt(name)
                    return value?.toString()?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-1f,1f) ?: 0f
                }
                return VerticalSkew(edge("left"),edge("right"))
            }
            return NONE
        }
    }
}
