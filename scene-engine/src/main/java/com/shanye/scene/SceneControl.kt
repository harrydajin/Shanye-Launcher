package com.shanye.scene

import org.json.JSONObject
import kotlin.math.roundToInt

/** Integer UI steps. Only expose controls wired to an active renderer, never raw project code. */
data class SceneControl(val key: String, val label: String, val kind: Kind, val initial: Int,
                        val min: Int, val max: Int, val options: List<String> = emptyList(),
                        val values: List<String> = emptyList()) {
    enum class Kind { SWITCH, PERCENT, BARS, CHOICE }

    fun put(target: JSONObject, step: Int) {
        val value = step.coerceIn(min,max)
        when (kind) {
            Kind.SWITCH -> target.put(key,value == 1)
            Kind.PERCENT -> target.put(key,value/100.0)
            Kind.BARS -> target.put(key,value)
            Kind.CHOICE -> target.put(key,values[value])
        }
    }

    companion object {
        private val labels = mapOf(
            "fireworks" to "烟花", "@waves" to "波浪形变", "mousetrail" to "触摸反馈", "brightness" to "亮度",
            "sign" to "署名不透明度", "audioresponsive" to "音乐联动",
            "@particles" to "动态粒子", "@water" to "水面波纹", "@touch" to "触摸涟漪",
            "@leaves" to "枝叶摇曳", "@rays" to "光束", "@depth" to "景深视差",
            "blinkingstars" to "闪烁星光", "stars" to "星光", "shootingstar" to "流星",
            "shootingstars" to "流星", "meteor" to "流星", "birds" to "飞鸟",
            "butterflies" to "蝴蝶", "bokeh" to "散景光斑", "fireflys" to "萤火虫",
            "fireflies" to "萤火虫", "cloudsmovement" to "云层流动", "clouds" to "云层",
            "soundbar" to "音乐频谱", "audiobar" to "音乐频谱", "reflection" to "倒影强度",
            "waterinteraction" to "触摸涟漪", "clock" to "时钟", "time" to "时钟",
            "showclock" to "时钟", "date" to "日期", "daydatetime" to "日期与时钟",
            "clockopacity" to "时钟不透明度", "datetime" to "日期与时间不透明度",
            "calendaropacity" to "日期不透明度", "vignette" to "暗角", "godrayseffect" to "光束",
            "cat" to "猫咪", "trees" to "树木", "bush" to "灌木", "mountain" to "山体",
            "railing" to "栏杆", "houselights" to "房屋灯光", "electricalcabinet" to "配电箱",
            "curtainleft" to "左侧窗帘", "curtainright" to "右侧窗帘"
        )

        internal fun collect(layers: List<SceneGraph.Layer>, emitters: List<SceneParticles.Emitter>,
                             project: JSONObject): List<SceneControl> {
            val entries = linkedMapOf<String,SceneControl>()
            fun add(key: String, kind: Kind = Kind.SWITCH, fallback: Float = 1f, title: String? = null) {
                if (key.isBlank() || key.length > 80 || entries.size >= 32 || key in entries ||
                    key.startsWith("car_") || key.any { it.isISOControl() }) return
                val prop = project.optJSONObject(key)
                val type = prop?.optString("type").orEmpty()
                val toggle = kind == Kind.SWITCH
                if (type.isNotEmpty() && type != (if (toggle) "bool" else "slider")) return
                val label = title ?: labels[key.lowercase()] ?: prop?.optString("text")?.take(100)
                    ?.replace(Regex("<[^>]*>"),"")?.filterNot { it.isISOControl() }?.trim()?.take(24)
                    ?.takeIf { it.isNotBlank() && !it.startsWith("ui_") } ?: return
                val percent = kind == Kind.PERCENT
                val max = when (kind) { Kind.BARS -> SpectrumBars.MAX_BARS; Kind.PERCENT -> 100; else -> 1 }
                val min = if (kind == Kind.BARS) 1 else 0
                val scale = if (percent) 100.0 else 1.0
                fun number(name: String, default: Int) = prop?.optDouble(name)?.takeIf { it.isFinite() }
                    ?.let { (it*scale).coerceIn(min.toDouble(),max.toDouble()).roundToInt() } ?: default
                val lo = if (toggle) 0 else number("min",min)
                val hi = if (toggle) 1 else number("max",max)
                if (hi <= lo) return
                val initial = if (toggle) (if (prop?.optBoolean("value",true) == false) 0 else 1)
                    else number("value",(fallback*scale).roundToInt()).coerceIn(lo,hi)
                entries[key] = SceneControl(key,label,kind,initial,lo,hi)
            }
            // A binding that also hides the background must not blank the entire scene.
            val base = layers.firstOrNull()
            for (layer in layers) {
                if (layer !== base) {
                    add(layer.visibleKey)
                    for (key in layer.parentKeys) add(key)
                    add(layer.alphaKey,Kind.PERCENT,layer.alpha)
                }
                layer.bars?.let {
                    add(it.countKey,Kind.BARS,it.count.toFloat(),"频谱柱数")
                    add(it.opacityKey,Kind.PERCENT,it.opacity,"频谱不透明度")
                }
                for (fx in layer.effects) {
                    add(fx.enabledKey)
                    add(fx.amountKey,Kind.PERCENT,fx.a[0])
                }
            }
            for (emitter in emitters) for (key in emitter.switches) add(key)
            if (base != null) {
                entries.remove(base.visibleKey)
                entries.remove(base.alphaKey)
                for (key in base.parentKeys) entries.remove(key)
            }
            val gates = layers.flatMap { it.gates } + emitters.flatMap { it.gates }
            for ((key, rules) in gates.groupBy { it.choice.key }) {
                val choice = rules.first().choice
                // One value may disable all branches. Never offer an empty alternative for the base.
                val missing = choice.values.filter { id -> rules.none { it.value == id } }
                if (missing.size > 1 || missing.isNotEmpty() && base?.gates?.any { it.choice.key == key } == true) continue
                if (entries.size < 32) entries[key] = choice.control()
            }
            return entries.values.toList()
        }
    }
}
