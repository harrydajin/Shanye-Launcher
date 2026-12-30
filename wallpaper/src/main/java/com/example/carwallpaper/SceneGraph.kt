package com.example.carwallpaper

import org.json.JSONArray
import org.json.JSONObject

/** Declarative scene subset. Package scripts, binaries and shader programs are never executed. */
internal object SceneGraph {
    data class Layer(
        val texture: String, val x: Float, val y: Float, val sx: Float, val sy: Float,
        val fixedSize: FloatArray?, val angle: Float, val tint: FloatArray, val alpha: Float,
        val blend: Int, val parallax: Float, val night: Boolean, val hand: Int,
        val slots: List<Slot>,
        val variants: List<String>, val water: String?, val wind: String?, val motion: Boolean,
        val scrollX: Float, val scrollY: Float, val glow: Boolean, val wave: Float,
        val alphaKey: String, val visibleKey: String
    )
    data class Slot(val time: Float, val index: Int, val duration: Float)
    private val start = Regex("""\bSTART_HOUR\s*=\s*([0-9.]+)""")
    private val end = Regex("""\bEND_HOUR\s*=\s*([0-9.]+)""")
    private val fade = Regex("""\bBLEND_DURATION\s*=\s*([0-9.]+)""")
    private fun Regex.param(value: String) = find(value)?.groupValues?.get(1)?.toFloatOrNull()
    data class Plan(val width: Float, val height: Float, val layers: List<Layer>, val clear: FloatArray, val emitters: List<SceneParticles.Emitter>)
    private fun JSONObject.scalar(key: String) = optJSONObject(key)?.opt("value") ?: opt(key)
    private fun JSONObject.number(key: String, fallback: Float) =
        scalar(key)?.toString()?.toFloatOrNull()?.takeIf { it.isFinite() } ?: fallback
    private fun JSONObject.vector(key: String, vararg fallback: Float): FloatArray {
        val parts = scalar(key)?.toString()?.trim()?.split(' ',limit = 5) ?: return fallback
        return FloatArray(fallback.size) { i -> parts.getOrNull(i)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: fallback[i] }
    }
    private fun JSONObject.visible() = scalar("visible")?.toString() !in listOf("false","0")
    private fun JSONArray?.stringAt(i: Int) = this?.optString(i)?.takeUnless { it.isBlank() || it == "null" }
    private fun JSONObject.binding(key: String) =
        optJSONObject(key)?.opt("user") as? String ?: ""

    fun read(pack: SceneArchive): Plan {
        val root = requireNotNull(pack.json("scene.json")) { "未找到场景描述" }
        val settings = root.optJSONObject("general") ?: JSONObject()
        val ortho = settings.optJSONObject("orthogonalprojection") ?: JSONObject()
        val w = ortho.number("width",1920f).coerceIn(1f,32768f)
        val h = ortho.number("height",1080f).coerceIn(1f,32768f)
        val objects = root.getJSONArray("objects")
        val layers = mutableListOf<Layer>()
        val emitters = mutableListOf<SceneParticles.Emitter>()
        val byId = HashMap<Int,JSONObject>()
        for (i in 0 until minOf(2048,objects.length())) {
            val node = objects.optJSONObject(i) ?: continue
            if (node.has("id")) byId[node.optInt("id")] = node
        }
        fun inVisibleGroup(node: JSONObject): Boolean {
            var current = node
            repeat(24) {
                if (!current.visible() || current.number("alpha",1f) <= 0f && current.binding("alpha").isEmpty()) return false
                if (!current.has("parent")) return true
                current = byId[current.optInt("parent")] ?: return true
            }
            return false
        }
        fun texture(name: String?): String? {
            if (name == null) return null
            val path = "materials/" + SceneArchive.normal(name).removePrefix("materials/").removeSuffix(".tex") + ".tex"
            return path.takeIf { it in pack.entries }
        }
        for (i in 0 until minOf(objects.length(),2048)) {
            if (layers.size >= 96) break
            val item = objects.optJSONObject(i) ?: continue
            if (!inVisibleGroup(item)) continue
            if (item.has("particle") && emitters.size < 24) {
                val particle = runCatching { pack.json(item.optString("particle")) }.getOrNull()
                if (particle != null) SceneParticles.parse(item,particle)?.let { emitters += it }
            }
            if (!item.has("image")) continue
            val model = pack.json(item.optString("image")) ?: continue
            val material = pack.json(model.optString("material")) ?: continue
            val pass = material.optJSONArray("passes")?.optJSONObject(0) ?: continue
            val diffuse = texture(pass.optJSONArray("textures").stringAt(0)) ?: continue
            val origin = item.vector("origin",w / 2f,h / 2f)
            val scale = item.vector("scale",1f,1f)
            val size = if (model.optBoolean("autosize",true)) null else item.vector("size",w,h)
            val angle = Math.toRadians(item.vector("angles",0f,0f,0f)[2].toDouble()).toFloat()
            val spin = item.optJSONObject("angles")?.optString("script").orEmpty()
            val hand = when {
                "timeOfDay" !in spin -> 0
                "1440" in spin -> 3
                "720" in spin -> 1
                "24" in spin -> 2
                else -> 0
            }
            val schedule = mutableListOf<Slot>()
            val returnTimes = mutableListOf<Slot>()
            val variants = linkedSetOf<String>()
            var water: String? = null
            var wind: String? = null
            var waving = false
            var scrollX = 0f
            var scrollY = 0f
            var glow = false
            var strength = 1f
            val effects = item.optJSONArray("effects")
            for (j in 0 until minOf(48,effects?.length() ?: 0)) {
                val e = effects?.optJSONObject(j) ?: continue
                if (!e.visible()) continue
                val name = e.optString("file").lowercase()
                val p = e.optJSONArray("passes")?.optJSONObject(0) ?: continue
                val tex = p.optJSONArray("textures")
                val values = p.optJSONObject("constantshadervalues")
                val mask = texture(tex.stringAt(1))?.takeIf { it.startsWith("materials/masks/") }
                when {
                    "water" in name || "motion" in name -> {
                        waving = true
                        if (mask != null && water == null) water = mask
                        strength = values?.number("ripplestrength",1f)?.let { if (it > 0 && it < .1f) it * 140f else it } ?: 1f
                    }
                    "foliage" in name || "shake" in name || "sway" in name -> {
                        waving = true
                        if (mask != null && wind == null) wind = mask
                    }
                    "godrays" in name || "bloom" in name || "pulse" in name -> glow = true
                    "/scroll/" in name -> {
                        scrollX = values?.number("speedx",0f) ?: 0f
                        scrollY = values?.number("speedy",0f) ?: 0f
                    }
                    "/blend/" in name || "_mix/" in name -> {
                        for (index in 1..3) {
                            val k = texture(tex.stringAt(index)) ?: continue
                            if (k.startsWith("materials/masks/") || k.startsWith("materials/effects/")) continue
                            if (k != diffuse) variants += k
                            val id = if (k == diffuse) 0 else variants.indexOf(k) + 1
                            if (id > 3) continue
                            // Extract numeric time boundaries only. No evaluation of scene code.
                            val key = if (index == 1) "multiply" else "multiply$index"
                            val script = values?.optJSONObject(key)?.optString("script").orEmpty()
                            val a = start.param(script) ?: continue
                            val b = end.param(script) ?: continue
                            val duration = (fade.param(script) ?: .4f).coerceIn(.01f,2f)
                            if (a in 0f..24f && b in 0f..24f) {
                                schedule += Slot(a % 24f,id,duration)
                                returnTimes += Slot(b % 24f,0,duration)
                            }
                        }
                    }
                }
            }
            if (schedule.isNotEmpty()) {
                for (slot in returnTimes) if (schedule.none { it.time == slot.time }) schedule += slot
                schedule.sortBy { it.time }
            } else if (variants.size == 3) {
                schedule += Slot(5f,0,1f)
                schedule += Slot(11f,1,1f)
                schedule += Slot(18f,2,1f)
                schedule += Slot(22f,3,1f)
            }
            val title = item.optString("name").lowercase()
            val parallax = item.vector("parallaxDepth",0f,0f)[0]
            layers += Layer(diffuse,origin[0],origin[1],scale[0],scale[1],size,angle,
                item.vector("color",1f,1f,1f),item.number("alpha",1f).coerceIn(0f,1f),
                if (pass.optString("blending") == "additive") -1 else item.optInt("colorBlendMode"),parallax.coerceIn(-2f,2f),
                "night" in title && layers.isNotEmpty() && item.optJSONObject("alpha") != null,hand,schedule,
                variants.take(3),water,wind,waving,scrollX.coerceIn(-2f,2f),scrollY.coerceIn(-2f,2f),
                glow,strength.coerceIn(.25f,2f),item.binding("alpha"),item.binding("visible"))
        }
        require(layers.isNotEmpty()) { "此壁纸没有支持的可见图层" }
        return Plan(w,h,layers,settings.vector("clearcolor",0f,0f,0f),emitters)
    }
}
