package com.shanye.scene

import org.json.JSONObject
import kotlin.math.abs

/** One authored effect may require several GPU passes. Only named, built-in operations are allowed. */
internal data class SceneEffect(
    val kind: Kind, val mask: String? = null,
    val a: FloatArray = ZERO, val b: FloatArray = ZERO, val c: FloatArray = ZERO,
    val enabledKey: String = "", val amountKey: String = "", val window: SceneGraph.Window? = null, val greenMask: Boolean = false,
    val auxiliaryMap: String? = null, val exponent: Float = 1f,
    val cloudField: FloatArray? = null, val cloudShape: FloatArray? = null,
    val pulse: Pulse? = null, val light: FloatArray? = null
) {
    data class Pulse(val first: Int, val last: Int,
                     val weight: Float, val exponent: Float, val min: Float, val max: Float)
    enum class Kind(val cost: Int = 1) {
        MIX, RIPPLE, WAVES, FOLIAGE, FLOW, SHAKE, SCROLL, DEPTH, TOUCH,
        TINT, OPACITY, PULSE, REFLECT, RADIAL, BLUR(2), RAYS(5), BLOOM(4), SWING, TWIRL, VIGNETTE, PERSPECTIVE, GRADING, CLOUDS
    }

    companion object {
        private val ZERO = FloatArray(4)
        private fun vec(x: Float, y: Float = 0f, z: Float = 0f, w: Float = 0f) = floatArrayOf(x,y,z,w)
        private fun JSONObject.valueOf(key: String) = optJSONObject(key)?.opt("value") ?: opt(key)
        private fun JSONObject.n(key: String, fallback: Float, min: Float = -64f, max: Float = 64f) =
            valueOf(key)?.toString()?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(min,max) ?: fallback
        private fun JSONObject.v(key: String, vararg fallback: Float): FloatArray {
            val parts = valueOf(key)?.toString()?.trim()?.split(' ',limit=5) ?: return fallback
            return FloatArray(fallback.size) { i ->
                parts.getOrNull(i)?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-16f,16f) ?: fallback[i]
            }
        }

        fun sceneBloom(settings: JSONObject): SceneEffect? {
            val field = settings.optJSONObject("bloom")
            val enabled = settings.valueOf("bloom")?.toString()
            if (enabled != "true" && enabled != "1") return null
            val color = settings.v("bloomtint",1f,1f,1f)
            val intensity = settings.n("bloomstrength",1f,0f,4f)
            if (intensity == 0f) return null
            return SceneEffect(Kind.BLOOM,a=vec(settings.n("bloomthreshold",.7f,0f,1f),0f,intensity),
                c=vec(color[0],color[1],color[2],3f),light=vec(3f),
                enabledKey=field?.opt("user") as? String ?: "")
        }

        /** Some mobile exports pack the tree and water regions into R and G of one texture. */
        fun steps(effect: JSONObject): List<SceneEffect> {
            if (SceneArchive.normal(effect.optString("file")) != "effects/sixth_motion/effect.json") {
                return listOfNotNull(parse(effect))
            }
            val first = effect.optJSONArray("passes")?.optJSONObject(0) ?: return emptyList()
            val parameters = first.optJSONObject("constantshadervalues") ?: return emptyList()
            val mask = first.optJSONArray("textures")?.opt(1) as? String ?: return emptyList()
            if (mask.isBlank()) return emptyList()
            val result = mutableListOf<SceneEffect>()
            fun branch(kind: String, prefix: String, vararg names: String) {
                if (!parameters.has(prefix+"strength")) return
                val constants = JSONObject()
                for (name in names) {
                    val src = name.substringBefore(':')
                    val dst = name.substringAfter(':')
                    parameters.opt(prefix+src)?.let { constants.put(dst,it) }
                }
                val maps = org.json.JSONArray().put(JSONObject.NULL).put(mask)
                // Packed scenes reserve slot 2 for foliage noise and slot 3 for water.
                // A standalone ripple pass expects its normal map in slot 2.
                if (prefix == "ripple") {
                    (first.optJSONArray("textures")?.opt(3) as? String)?.let { maps.put(it) }
                }
                val pass = JSONObject().put("constantshadervalues",constants).put("textures",maps)
                val node = JSONObject().put("file","effects/$kind/effect.json")
                    .put("passes",org.json.JSONArray().put(pass))
                effect.opt("visible")?.let { node.put("visible",it) }
                parse(node)?.let { result += it.copy(greenMask=prefix!="tree") }
            }
            branch("foliagesway","tree","strength","phase","power","ratio","scale","direction:scrolldirection","speeduv")
            branch("waterwaves","wave","strength","speed","scale","direction")
            branch("waterripple","ripple","strength:ripplestrength","animspeed:animationspeed","ratio","scale",
                "direction:scrolldirection","scrollspeed")
            return result
        }

        private fun parse(effect: JSONObject): SceneEffect? {
            val path = SceneArchive.normal(effect.optString("file"))
            if (!path.startsWith("effects/")) return null
            val type = if (path.startsWith("effects/workshop/")) {
                val name = path.substringBeforeLast('/').substringAfterLast('/')
                if (name !in listOf("cutout_vignette","color_grading","procedural_noise","waterripple")) return null
                name
            } else path.removePrefix("effects/").substringBefore('/')
            val passes = effect.optJSONArray("passes") ?: return null
            if (passes.length() == 0) return null
            fun values(i: Int) = passes.optJSONObject(i)?.optJSONObject("constantshadervalues") ?: JSONObject()
            fun mask(i: Int = 0, unit: Int = 1): String? {
                val raw = passes.optJSONObject(i)?.optJSONArray("textures")?.opt(unit) as? String ?: return null
                if (raw.isBlank() || raw == "null") return null
                return "materials/" + SceneArchive.normal(raw).removePrefix("materials/").removeSuffix(".tex") + ".tex"
            }
            val p = values(0)
            val alpha = p.n("alpha",1f,0f,1f)
            val speed = p.n("speed",1f)
            val strength = p.n("strength",.2f,-3f,3f)
            val phase = p.n("phase",0f)
            // Scroll sliders are signed square roots of texture widths per second.
            // Water ripple controls instead encode a squared magnitude; direction is separate.
            fun scrollRate(key: String): Float {
                val v = p.n(key,0f,-2f,2f)
                return v * kotlin.math.abs(v)
            }
            fun rippleRate(key: String, default: Float): Float {
                val v = p.n(key,default,-4f,4f)
                return v * v
            }
            val color = p.v("color",1f,1f,1f)
            val amplitude = p.n("amount",.15f,-4f,4f)
            val center = p.v("center",.5f,.5f)
            fun corners(kind: Kind, a: FloatArray? = null): SceneEffect {
                val tl = p.v("point0",0f,0f)
                val tr = p.v("point1",1f,0f)
                val br = p.v("point2",1f,1f)
                val bl = p.v("point3",0f,1f)
                val top = vec(tl[0],tl[1],tr[0],tr[1])
                val bottom = vec(bl[0],bl[1],br[0],br[1])
                return if (a == null) SceneEffect(kind,mask(),top,bottom)
                else SceneEffect(kind,mask(),a,top,bottom)
            }
            val op = when (type) {
                "procedural_noise" -> {
                    val lo = p.v("Color low",1f,1f,1f)
                    val hi = p.v("Color high",1f,1f,1f)
                    val scale = p.v("Scale",1f,1f)
                    val offset = p.v("Offset",0f,0f)
                    val direction = p.n("scrollirection",p.n("scrolldirection",0f))
                    val speedCloud = p.n("scrollspeed",.002f)
                    val depth = p.n("Depth fade",1f,0f,1f)
                    val corners = corners(Kind.PERSPECTIVE)
                    val perspective = passes.optJSONObject(0)?.optJSONObject("combos")?.optInt("PERSPSWITCH") == 1
                    val shape = vec(p.n("Fractal influence",.5f,0f,.85f),p.n("Fractal scaling",2f,1f,3f),
                        p.n("Fractals",5f,1f,8f),p.n("Seed",0f))
                    SceneEffect(Kind.CLOUDS,null,
                        vec(lo[0],lo[1],lo[2],p.n("Thresholds offset",0f,-1f,1f)),
                        vec(hi[0],hi[1],hi[2],p.n("Opacity",1f,0f,1f)),
                        vec(scale[0],scale[1],p.n("animationspeed",.01f),depth),
                        exponent = p.n("Exponent",1f,.25f,8f),
                        cloudField = vec(offset[0],offset[1],kotlin.math.cos(direction)*speedCloud,
                            kotlin.math.sin(direction)*speedCloud),
                        cloudShape = if (perspective) shape + corners.a + corners.b else shape)
                }
                "color_grading" -> {
                    val rgb = p.v("Channel influence",1f,1f,1f)
                    val extended = passes.optJSONObject(0)?.optJSONObject("combos")?.optInt("TOOLS") == 2
                    SceneEffect(Kind.GRADING,mask(),
                        vec(p.n("Brightness",0f,-1f,1f),p.n("Contrast",0f,-1f,1f),
                            p.n("Saturation",0f,-1f,1f),p.n("Corrected display gamma",1f,.5f,2f)),
                        vec(p.n("Opacity",1f,0f,1f),p.n("Luminance",0f,-1f,1f),p.n("Vibrance",0f,-1f,1f)),
                        vec(rgb[0],rgb[1],rgb[2],if (extended) 1f else 0f))
                }
                "waterripple" -> SceneEffect(Kind.RIPPLE,mask(),
                    vec(p.n("ripplestrength",.05f,-.25f,.25f),rippleRate("animationspeed",.15f),
                        p.n("scale",1f,.02f,10f),p.n("ratio",1f,.05f,12f)),
                    vec(p.n("scrolldirection",0f),rippleRate("scrollspeed",0f)),auxiliaryMap = mask(0,2))
                "waterwaves" -> SceneEffect(Kind.WAVES,mask(),
                    vec(strength.coerceIn(-.5f,.5f),p.n("speed",5f),p.n("scale",200f,-1024f,1024f),p.n("direction",0f)),
                    vec(p.n("perspective",0f),p.n("exponent",1f,.01f,8f)))
                "waterflow" -> SceneEffect(Kind.FLOW,mask() ?: return null,
                    vec(strength,p.n("speed",.02f),p.n("phasescale",1f)),auxiliaryMap = mask(0,2))
                "foliagesway","sway" -> SceneEffect(Kind.FOLIAGE,mask(),
                    vec(p.n("strength",.4f,-1f,1f),p.n("speeduv",if (p.has("speed")) speed else 5f),
                        p.n("scrolldirection",0f),p.n("phase",.5f)),
                    vec(p.n("scale",.05f,0f,1f),p.n("ratio",.3f,.01f,10f),p.n("power",1f,.01f,6f)))
                "shake","motion" -> SceneEffect(Kind.SHAKE,mask(),vec(strength,speed,phase))
                "depthparallax" -> {
                    val scale = p.v("scale",1f,1f)
                    // Without a depth map the entire plane has one depth.
                    SceneEffect(Kind.DEPTH,mask(),vec(scale[0],scale[1],p.n("center",.5f),p.n("sens",1f)))
                }
                "scroll" -> {
                    val repeat = p.v("repeat",1f,1f)
                    SceneEffect(Kind.SCROLL,mask(),vec(scrollRate("speedx"),scrollRate("speedy"),repeat[0],repeat[1]))
                }
                "cursorripple" -> SceneEffect(Kind.TOUCH,mask(1),
                    vec(values(2).n("ripplestrength",.2f),values(1).n("ripplespeed",.3f),p.n("ripplescale",.25f),values(1).n("rippledecay",1f)))
                "reflection" -> corners(Kind.REFLECT,vec(alpha,p.n("offset",0f),p.n("direction",0f)))
                "blurprecise","blur" -> {
                    val first = if (type == "blur") 1 else 0
                    val h = values(first).v("scale",1f,1f)
                    val v = values(first+1).v("scale",h[0],h[1])
                    SceneEffect(Kind.BLUR,mask(first+1,2) ?: mask(first+2) ?: mask(),
                        vec(abs(h[0]),abs(v[1])))
                }
                "blurradial" -> SceneEffect(Kind.RADIAL,mask(),vec(center[0],center[1],p.n("scale",1f)))
                "godrays","bloom","shine" -> {
                    val q = values(1)
                    val origin = q.v("center",.5f,.05f)
                    val rgb = q.v("color",1f,1f,1f)
                    val sx = values(2).v(if (values(2).has("blurscale")) "blurscale" else "scale",1f,1f)
                    val sy = values(3).v(if (values(3).has("blurscale")) "blurscale" else "scale",sx[0],sx[1])
                    val direction = q.n("direction",0f)
                    SceneEffect(if (type == "bloom") Kind.BLOOM else Kind.RAYS, mask(),
                        vec(p.n("raythreshold",.72f,0f,1f),q.n("raylength",.5f,0f,1f),
                            q.n("rayintensity",1f,0f,4f),p.n("noiseamount",0f,0f,1f)),
                        vec(origin[0],origin[1],p.n("noisespeed",.05f),p.n("noisescale",3f)),
                        vec(rgb[0],rgb[1],rgb[2],abs(sx[0])), light=vec(abs(sy[1]),
                            p.n("noisesmoothness",.5f,0f,1f),direction,if (type == "shine") 1f else 0f))
                }
                "cutout_vignette" -> {
                    val rgb = p.v("Cutout Color",0f,0f,0f)
                    val inner = p.n("Cutout Gradient Value 1 (Fade = 0.1)",.1f,0f,.99f)
                    SceneEffect(Kind.VIGNETTE,mask(),vec(p.n("Cutout Alpha",.25f,0f,1f),
                        p.n("Cutout Scale",2f,.01f,8f),inner,p.n("Cutout Gradient Value 2 (Fade = 0.9)",1f,inner+.01f,2f)),
                        vec(rgb[0],rgb[1],rgb[2]))
                }
                "perspective" -> corners(Kind.PERSPECTIVE)
                "pulse" -> {
                    val lo = p.n("frequencymin",0f,0f,1f)
                    val hi = p.n("frequencymax",1f,0f,1f)
                    val bounds = p.v("audiobounds",0f,1f)
                    val dark = p.v("tintlow",0f,0f,0f)
                    val bright = p.v("tinthigh",1f,1f,1f)
                    val pulse = Pulse(
                        (minOf(lo,hi)*64).toInt().coerceAtMost(63),(maxOf(lo,hi)*64).toInt().coerceAtMost(63),
                        p.n("audioamount",0f,0f,1f),p.n("audioexponent",1f,.1f,8f),bounds[0],bounds[1])
                    val range = p.v("bounds",0f,1f)
                    SceneEffect(Kind.PULSE,mask(0,2) ?: mask(),vec(amplitude,speed,phase,p.n("power",1f,.1f,8f)),
                        vec(dark[0],dark[1],dark[2],range[0]),
                        vec(bright[0],bright[1],bright[2],range[1]),pulse = pulse)
                }
                "tint" -> SceneEffect(Kind.TINT,mask(),vec(alpha,color[0],color[1],color[2]))
                "opacity" -> SceneEffect(Kind.OPACITY,mask(),vec(alpha))
                "swing" -> SceneEffect(Kind.SWING,mask(),vec(amplitude,speed,phase*6.2831855f,p.n("center",.5f)))
                "twirl" -> SceneEffect(Kind.TWIRL,mask(),vec(amplitude,speed,phase*6.2831855f,p.n("size",.5f,.01f,4f)),
                    vec(center[0],center[1],p.n("ratio",1f,.01f,10f)))
                else -> return null
            }
            val switch = effect.optJSONObject("visible")?.opt("user") as? String ?: when (op.kind) {
                Kind.RIPPLE -> "@water"
                Kind.WAVES -> "@waves"
                Kind.TOUCH -> "@touch"
                Kind.FOLIAGE -> "@leaves"
                Kind.RAYS -> "@rays"
                Kind.DEPTH -> "@depth"
                else -> ""
            }
            return op.copy(enabledKey = switch,
                amountKey = p.optJSONObject("alpha")?.opt("user") as? String ?: "",
                window = SceneGraph.timeWindow(effect.optJSONObject("visible")?.optString("script").orEmpty()))
        }
    }
}

/** Preserve author order. Limit each effect atomically so e.g. half a blur can never be emitted. */
internal class PassBudget(private var remaining: Int = 64) {
    fun reserve(kind: SceneEffect.Kind): Boolean = reserve(kind.cost)
    fun reserve(cost: Int): Boolean {
        if (cost !in 1..remaining) return false
        remaining -= cost
        return true
    }
}
