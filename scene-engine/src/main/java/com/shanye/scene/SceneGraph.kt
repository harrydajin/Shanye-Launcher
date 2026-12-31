package com.shanye.scene

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.sin

/** Declarative scene subset. Package scripts, binaries and shader programs are never executed. */
internal object SceneGraph {
    const val CLOUD_BASE = "#generated-cloud"
    data class Layer(
        val texture: String, val x: Float, val y: Float, val sx: Float, val sy: Float,
        val fixedSize: FloatArray?, val tint: FloatArray, val alpha: Float, val parentAlpha: Float,
        val blend: Int, val parallax: Float, val night: Boolean, val hand: Int,
        val slots: List<Slot>,
        val variants: List<String>, val effects: List<SceneEffect>, val transform: Transform,
        val alphaKey: String, val visibleKey: String, val parentKeys: List<String>, val bars: SpectrumBars.Style?,
        val label: SceneLabel?, val alphaWindow: Window?, val order: Int,
        val gates: List<SceneChoice.Gate> = emptyList(), val draggable: Boolean = false
    ) {
        val postProcess get() = texture.isEmpty() && bars == null && label == null
    }
    data class Transform(val a: Float, val b: Float, val c: Float, val d: Float) {
        operator fun times(v: Transform) = Transform(a*v.a+b*v.c,a*v.b+b*v.d,c*v.a+d*v.c,c*v.b+d*v.d)
    }
    data class Slot(val time: Float, val index: Int, val duration: Float)
    /** A slot marks the end of the transition. Interpolate into the next slot before its boundary. */
    data class Transition(val from: Int, val to: Int, val weight: Float)
    fun transition(slots: List<Slot>, hour: Float): Transition {
        val next = slots.indexOfFirst { it.time > hour }.let { if (it < 0) 0 else it }
        val current = slots[if (next == 0) slots.lastIndex else next-1]
        val target = slots[next]
        val remaining = target.time - hour + if (target.time <= hour) 24f else 0f
        val f = (1f - remaining / target.duration).coerceIn(0f,1f)
        return Transition(current.index, target.index, f*f*(3f-2f*f))
    }
    /** Three-image day / twilight / night presets without explicit blend boundaries. */
    fun daylightStage(hour: Float): Float {
        val distance = kotlin.math.abs(hour-12f)
        fun smooth(start: Float): Float {
            val f = ((distance-start)/1.5f).coerceIn(0f,1f)
            return f*f*(3f-2f*f)
        }
        return smooth(4.75f)+smooth(6.25f)
    }

    data class Window(val open: Float, val close: Float) {
        fun active(hour: Float) = if (open <= close) hour >= open && hour < close
            else hour >= open || hour < close
    }
    fun timeWindow(script: String): Window? {
        if ("timeOfDay" !in script) return null
        val a = start.param(script) ?: return null
        val b = end.param(script) ?: return null
        return if (a in 0f..24f && b in 0f..24f && a != b) Window(a,b) else null
    }
    private val start = Regex("""\bSTART_HOUR\s*=\s*([0-9.]+)""")
    private val end = Regex("""\bEND_HOUR\s*=\s*([0-9.]+)""")
    private val fade = Regex("""\bBLEND_DURATION\s*=\s*([0-9.]+)""")
    private fun Regex.param(value: String) = find(value)?.groupValues?.get(1)?.toFloatOrNull()
    data class Plan(val width: Float, val height: Float, val layers: List<Layer>, val clear: FloatArray, val emitters: List<SceneParticles.Emitter>, val skippedEffects: Int, val mediaSide: Int = 0, val mesh: SceneMesh? = null)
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

    private fun JSONObject.hour(key: String, project: JSONObject): Float? {
        val field = optJSONObject(key) ?: return null
        val bound = project.optJSONObject(field.optString("user"))
        val hour = (bound ?: field).number("value",Float.NaN)
        return hour.takeIf { it in 0f..24f }?.rem(24f)
    }

    fun read(pack: SceneArchive): Plan {
        val project = pack.properties()
        val root = requireNotNull(pack.json(pack.scenePath())) { "未找到场景描述" }
        val settings = root.optJSONObject("general") ?: JSONObject()
        val camera = if (settings.optBoolean("cameraparallax",true))
            settings.number("cameraparallaxamount",1f).coerceIn(0f,2f) else 0f
        val ortho = settings.optJSONObject("orthogonalprojection") ?: JSONObject()
        val w = ortho.number("width",1920f).coerceIn(1f,32768f)
        val h = ortho.number("height",1080f).coerceIn(1f,32768f)
        val objects = root.getJSONArray("objects")
        val layers = mutableListOf<Layer>()
        val emitters = mutableListOf<SceneParticles.Emitter>()
        var mediaSide = 0
        var labelCount = 0
        var skippedEffects = 0
        val budget = PassBudget()
        val meshes = SceneMesh.Builder(pack)
        val byId = HashMap<Int,JSONObject>()
        for (i in 0 until minOf(2048,objects.length())) {
            val node = objects.optJSONObject(i) ?: continue
            if (node.has("id")) byId[node.optInt("id")] = node
        }
        val choices = mutableMapOf<String, SceneChoice?>()
        fun gate(node: JSONObject): SceneChoice.Gate? {
            val spec = node.optJSONObject("visible")?.optJSONObject("user") ?: return null
            val key = spec.optString("name")
            val value = spec.optString("condition")
            if (key !in choices) choices[key] = SceneChoice.parse(key,project.optJSONObject(key))
            val choice = choices[key] ?: return null
            return if (value in choice.values) SceneChoice.Gate(choice,value) else null
        }
        fun inVisibleGroup(node: JSONObject, gates: MutableList<SceneChoice.Gate>): Boolean {
            var current = node
            repeat(24) {
                val rule = gate(current)
                if (rule != null) gates += rule
                else if (!current.visible()) {
                    val key = current.binding("visible")
                    if (!current.has("particle") || project.optJSONObject(key)?.optString("type") != "bool") return false
                }
                if (current.number("alpha",1f) <= 0f && current.binding("alpha").isEmpty()) return false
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
            if (item.has("text")) {
                when (item.optString("name").trim().lowercase()) {
                    "song", "track", "歌曲" -> mediaSide = -1
                    "song title", "track title", "歌曲名" -> mediaSide = 1
                }
            }
            val gates = mutableListOf<SceneChoice.Gate>()
            if (!inVisibleGroup(item,gates)) continue
            if (item.opt("model") is String) {
                try { meshes.add(item,byId,gates) } catch (cancel: InterruptedException) {
                    throw cancel
                } catch (_: Exception) {
                    skippedEffects++
                }
            }
            if (item.has("particle") && emitters.size < 24) {
                val particle = runCatching { pack.json(item.optString("particle")) }.getOrNull()
                if (particle != null) {
                    val n = minOf(24-emitters.size,particle.optJSONArray("emitter")?.length() ?: 0)
                    val material = runCatching { pack.json(particle.optString("material")) }.getOrNull()
                    val pass = material?.optJSONArray("passes")?.optJSONObject(0)
                    val sheet = texture(pass?.optJSONArray("textures").stringAt(0))
                    val additive = pass?.optString("blending") == "additive"
                    val switches = mutableListOf<String>()
                    var parent = item
                    // The visibility walk above already bounded this chain and rejected cycles.
                    while (true) {
                        parent.binding("visible").takeIf { it.isNotBlank() }?.let { switches += it }
                        if (!parent.has("parent")) break
                        parent = byId[parent.optInt("parent")] ?: break
                    }
                    if (switches.isEmpty()) switches += "@particles"
                    val halos = if (n > 0) SceneParticles.halos(particle,pack) else emptyList()
                    val burst = if (n > 0) runCatching { SceneParticles.burst(particle,pack) }.getOrNull() else null
                    for (em in 0 until n) {
                        SceneParticles.parse(item,particle,em,sheet,i,additive,if (burst == null) halos else emptyList(),switches,burst)?.let { emitters += it.copy(gates=gates) }
                    }
                }
            }
            val label = if (!item.has("image") && item.has("text") && labelCount < 12) {
                SceneLabel.parse(item,pack.properties()) ?: continue
            } else null
            if (!item.has("image") && label == null) continue
            val path = SceneArchive.normal(item.optString("image"))
            val post = path == "models/util/projectlayer.json" || path == "models/util/fullscreenlayer.json"
            val bars = if (path == "models/util/composelayer.json" || path == "models/util/solidlayer.json")
                SpectrumBars.parse(item.optJSONArray("effects"),pack.properties()) else null
            val cloud = path == "models/util/composelayer.json" && bars == null &&
                item.optJSONArray("effects")?.optJSONObject(0)?.optString("file")?.endsWith("/procedural_noise/effect.json") == true
            val generated = post || bars != null || label != null || cloud
            if (generated && layers.isEmpty()) continue
            val model = if (generated) JSONObject() else pack.json(path) ?: continue
            val pass = if (generated) JSONObject() else pack.json(model.optString("material"))
                ?.optJSONArray("passes")?.optJSONObject(0) ?: continue
            val diffuse = if (cloud) CLOUD_BASE else if (generated) "" else texture(pass.optJSONArray("textures").stringAt(0)) ?: continue
            val origin = item.vector("origin",w / 2f,h / 2f)
            val scale = item.vector("scale",1f,1f)
            val size = if (!cloud && bars == null && label == null && model.optBoolean("autosize",true)) null else item.vector("size",w,h)
            // Packaged Euler angles are already in radians.
            val angle = item.vector("angles",0f,0f,0f)[2]
            var matrix = Transform(cos(angle),-sin(angle),sin(angle),cos(angle))
            var parent = item
            var inheritedAlpha = 1f
            val keys = mutableListOf<String>()
            // inVisibleGroup has already rejected cycles and chains deeper than 24.
            while (parent.has("parent")) {
                parent = byId[parent.optInt("parent")] ?: break
                val pos = parent.vector("origin",0f,0f)
                val sc = parent.vector("scale",1f,1f)
                val rad = parent.vector("angles",0f,0f,0f)[2]
                val m = Transform(cos(rad)*sc[0],-sin(rad)*sc[1],sin(rad)*sc[0],cos(rad)*sc[1])
                val ox = origin[0]
                origin[0] = pos[0] + m.a*ox + m.b*origin[1]
                origin[1] = pos[1] + m.c*ox + m.d*origin[1]
                matrix = m * matrix
                inheritedAlpha *= parent.number("alpha",1f).coerceIn(0f,1f)
                parent.binding("visible").takeIf { it.isNotEmpty() }?.let { keys.add(it) }
            }
            if (!origin.all { it.isFinite() } || !matrix.a.isFinite() || !matrix.b.isFinite() ||
                !matrix.c.isFinite() || !matrix.d.isFinite()) continue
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
            val chain = mutableListOf<SceneEffect>()
            val effects = if (bars == null && label == null) item.optJSONArray("effects") else null
            for (j in 0 until minOf(48,effects?.length() ?: 0)) {
                val e = effects?.optJSONObject(j) ?: continue
                if (!e.visible()) continue
                val type = SceneArchive.normal(e.optString("file")).removePrefix("effects/").substringBefore('/')
                if (type != "blend" && !type.endsWith("_mix")) {
                    val ops = SceneEffect.steps(e)
                    if (ops.any { it.mask != null && it.mask !in pack.entries } ||
                        !budget.reserve(ops.sumOf { it.kind.cost })) {
                        skippedEffects++
                    } else chain.addAll(ops)
                    continue
                }
                // A day/night sequence may be declared as several successive blends.
                val before = variants.size
                val passes = e.optJSONArray("passes") ?: continue
                for (passIndex in 0 until minOf(passes.length(),8)) {
                    val p = passes.optJSONObject(passIndex) ?: continue
                    val tex = p.optJSONArray("textures")
                    val values = p.optJSONObject("constantshadervalues")
                    for (index in 1..3) {
                        val k = texture(tex.stringAt(index)) ?: continue
                        if (k.startsWith("materials/masks/") || k.startsWith("materials/effects/")) continue
                        if (k != diffuse) variants += k
                        val id = if (k == diffuse) 0 else variants.indexOf(k) + 1
                        if (id > 3) continue
                        // Extract numeric time boundaries only. No evaluation of scene code.
                        val key = if (index == 1) "multiply" else "multiply$index"
                        val binding = values?.optJSONObject(key) ?: continue
                        val script = binding.optString("script")
                        val fields = binding.optJSONObject("scriptproperties")
                        if (fields != null && "timeOfDay" in script) {
                            // Layered overlays share a morning reset, including a possible post-midnight slot.
                            val reset = fields.hour("timeZ",project)
                            val boundary = fields.hour("time",project)
                            if (reset != null && boundary != null && reset != boundary) {
                                val duration = (fade.param(script) ?: .004f).coerceIn(.001f,2f)
                                schedule += Slot(boundary,id,duration)
                                returnTimes += Slot(reset,0,duration)
                                continue
                            }
                        }
                        val a = start.param(script) ?: continue
                        val b = end.param(script) ?: continue
                        val duration = (fade.param(script) ?: .4f).coerceIn(.01f,2f)
                        if (a in 0f..24f && b in 0f..24f) {
                            schedule += Slot(a % 24f,id,duration)
                            returnTimes += Slot(b % 24f,0,duration)
                        }
                    }
                }
                if (before == 0 && variants.isNotEmpty()) {
                    if (budget.reserve(SceneEffect.Kind.MIX)) chain += SceneEffect(SceneEffect.Kind.MIX)
                    else skippedEffects++
                }
            }
            if (post && chain.isEmpty()) continue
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
            val parallax = item.vector("parallaxDepth",0f,0f)[0]*camera
            layers += Layer(diffuse,origin[0],origin[1],scale[0],scale[1],size,
                item.vector("color",1f,1f,1f),item.number("alpha",1f).coerceIn(0f,1f),inheritedAlpha,
                if (pass.optString("blending") == "additive") -1 else item.optInt("colorBlendMode"),parallax.coerceIn(-2f,2f),
                "night" in title && layers.isNotEmpty() && item.optJSONObject("alpha") != null,hand,schedule,
                variants.take(3),chain,matrix,item.binding("alpha"),item.binding("visible"),keys,bars,label,
                timeWindow(item.optJSONObject("alpha")?.optString("script").orEmpty()),i,gates,
                label != null && item.optJSONObject("origin")?.optString("script")?.contains("isDragging") == true)
            if (label != null) labelCount++
        }
        val mesh = meshes.build(root)
        require(layers.isNotEmpty() || mesh != null) { "此壁纸没有支持的可见图层" }
        SceneEffect.sceneBloom(settings)?.let { bloom ->
            // The global halo samples the finished scene, including particles after the last image.
            if (budget.reserve(bloom.kind)) {
                layers += Layer("",0f,0f,1f,1f,null,floatArrayOf(1f,1f,1f),1f,1f,0,0f,false,0,
                    emptyList(),emptyList(),listOf(bloom),Transform(1f,0f,0f,1f),"","",emptyList(),
                    null,null,null,Int.MAX_VALUE)
            } else skippedEffects++
        }
        return Plan(w,h,layers,settings.vector("clearcolor",0f,0f,0f),emitters,skippedEffects,
            mediaSide,mesh)
    }
}
