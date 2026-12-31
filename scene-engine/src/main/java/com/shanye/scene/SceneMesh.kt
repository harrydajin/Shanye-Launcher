package com.shanye.scene

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer

/** Indexed triangle lists. Decode only known layouts and never load package shader sources. */
internal class SceneMesh private constructor(val parts: List<Part>, val camera: List<Shot>, val palette: FloatArray) {
    data class Part(val data: FloatBuffer, val indices: ShortBuffer, val map: String?, val shader: String,
                    val pose: Pose, val rig: SceneRig?, val gates: List<SceneChoice.Gate>)
    data class Pose(val origin: FloatArray, val scale: FloatArray, val angles: FloatArray, val parent: Pose?)
    data class View(val time: Float, val eye: FloatArray, val center: FloatArray, val up: FloatArray)
    data class Shot(val length: Float, val keys: List<View>)
    class Builder(private val pack: SceneArchive) {
        private val parts = mutableListOf<Part>()
        private var left = 12*1024*1024
        fun add(item: JSONObject, parents: Map<Int,JSONObject>, gates: List<SceneChoice.Gate>) {
            val name = item.optString("model")
            if (parts.size >= 48 || !name.endsWith(".mdl",true)) return
            val entry = pack.entries[SceneArchive.normal(name)] ?: return
            if (entry.length !in 40..left) return
            left -= entry.length
            val bytes = pack.bytes(name,entry.length) ?: return
            fun pose(node: JSONObject, depth: Int): Pose {
                require(depth < 24)
                val parent = if (node.has("parent")) parents[node.optInt("parent")] else null
                return Pose(node.vector("origin"),node.vector("scale",1f),node.vector("angles"),
                    parent?.let { pose(it,depth+1) })
            }
            val transform = pose(item,0)
            val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(String(bytes,0,9,Charsets.US_ASCII) == "MDLV0013\u0000")
            input.position(9)
            val stride = when (input.int) { 9 -> 20; 15 -> 48; else -> error("Unknown vertex layout") }
            require(input.int == 1)
            val count = input.int
            require(count in 1..minOf(32,48-parts.size))
            val group = ArrayList<Part>()
            repeat(count) {
                val start = input.position()
                while (input.get().toInt() != 0) require(input.position()-start < 256)
                val material = String(bytes,start,input.position()-start-1,Charsets.UTF_8)
                require(input.int == 0)
                val size = input.int
                require(size >= 3*stride && size <= input.remaining()-4 && size%stride == 0)
                val n = size/stride
                require(n <= 65536)
                val pos = input.position()
                input.position(pos+size)
                val length = input.int
                require(length in 6..input.remaining() && length%6 == 0)
                val idx = direct(length).asShortBuffer()
                repeat(length/2) {
                    val value = input.short
                    require((value.toInt() and 65535) < n)
                    idx.put(value)
                }
                idx.rewind()
                val data = direct(n*32).asFloatBuffer()
                fun read(offset: Int) = input.getFloat(offset).also { require(it in -1e6f..1e6f) }
                repeat(n) { i ->
                    val a = pos+i*stride
                    data.put(read(a)).put(read(a+4)).put(read(a+8))
                    if (stride == 48) data.put(read(a+12)).put(read(a+16)).put(read(a+20))
                    else data.put(0f).put(1f).put(0f)
                    data.put(read(a+stride-8)).put(read(a+stride-4))
                }
                data.rewind()
                val pass = runCatching { pack.json(material) }.getOrNull()?.optJSONArray("passes")?.optJSONObject(0)
                val texture = pass?.optJSONArray("textures")?.opt(0) as? String
                val map = texture?.let { "materials/"+SceneArchive.normal(it).removePrefix("materials/").removeSuffix(".tex")+".tex" }
                val shader = pass?.optString("shader").orEmpty()
                val style = if (shader == "car" && pass?.optString("blending") == "translucent") "glass"
                    else if (shader == "car" && pass?.optJSONObject("usershadervalues")?.has("carbodycolor") == true) "paint"
                    else shader
                val rig = if (count == 1) item.optJSONObject("rig")?.let { SceneRig.parse(it,n) } else null
                group += Part(data,idx,map?.takeIf { it in pack.entries },style,transform,rig,gates)
            }
            parts.addAll(group)
        }

        fun build(root: JSONObject): SceneMesh? {
            if (parts.isEmpty()) return null
            val camera = root.optJSONObject("camera") ?: JSONObject()
            val path = camera.optJSONArray("paths")?.optString(0).orEmpty()
            val track = runCatching { pack.json(path) }.getOrNull()?.optJSONArray("paths")
            val shots = mutableListOf<Shot>()
            fun key(o: JSONObject): View {
                val center = o.vector("center")
                val eye = o.vector("eye")
                val up = o.vector("up")
                if ((0..2).all { kotlin.math.abs(eye[it]-center[it]) < .0001f }) center[2] -= 1f
                if (up.all { it == 0f }) up[1] = 1f
                return View(o.number("timestamp",0f),eye,center,up)
            }
            for (i in 0 until minOf(32,track?.length() ?: 0)) {
                val shot = track?.optJSONObject(i) ?: continue
                val points = shot.optJSONArray("transforms") ?: continue
                val frames = (0 until minOf(256,points.length())).mapNotNull { points.optJSONObject(it)?.let(::key) }
                if (frames.isNotEmpty()) shots += Shot(shot.number("duration",5f).coerceIn(.01f,3600f),frames.sortedBy { it.time })
            }
            if (shots.isEmpty()) shots += Shot(1f,listOf(key(camera)))
            val colors = pack.properties()
            val palette = FloatArray(27)
            listOf("colorsuntop","colorsunbottom","gridbackground","gridnear","gridfar","horizon",
                "carbodycolor","carstripescolor","schemecolor").forEachIndexed { i,key ->
                val shade = colors.optJSONObject(key)?.vector("value")
                    ?: floatArrayOf(.3f,.42f,.6f)
                for (j in 0..2) palette[i*3+j] = shade[j].coerceIn(0f,1f)
            }
            return SceneMesh(parts.sortedBy { it.shader == "glass" },shots,palette)
        }
    }

    companion object {
        fun direct(n: Int): ByteBuffer = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
        fun JSONObject.vector(name: String, fallback: Float = 0f): FloatArray {
            val v = (optJSONObject(name)?.optString("value") ?: optString(name)).trim().split(' ',limit=4)
            return FloatArray(3) { v.getOrNull(it)?.toFloatOrNull()?.takeIf { x -> x in -1e5f..1e5f } ?: fallback }
        }
        fun JSONObject.number(name: String, d: Float) = optString(name).toFloatOrNull()?.takeIf { it.isFinite() } ?: d
    }
}
