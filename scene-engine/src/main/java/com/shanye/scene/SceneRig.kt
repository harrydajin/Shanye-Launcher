package com.shanye.scene

import android.opengl.Matrix
import com.shanye.scene.SceneMesh.Companion.number
import com.shanye.scene.SceneMesh.Companion.vector
import org.json.JSONObject
import java.nio.FloatBuffer

/** Optional Shanye mesh extension. Bind-space pivots, parent-first joints and two weights per vertex. */
internal class SceneRig private constructor(private val duration: Float, private val bones: List<Bone>, val weights: FloatBuffer) {
    private data class Frame(val time: Float, val angles: FloatArray, val translation: FloatArray)
    private data class Bone(val parent: Int, val pivot: FloatArray, val frames: List<Frame>)
    private val pose = FloatArray(bones.size*16)
    private val local = FloatArray(16)
    private val combined = FloatArray(16)
    fun sample(seconds: Float): FloatArray {
        val time = seconds % duration
        bones.forEachIndexed { i,b ->
            val next = b.frames.indexOfFirst { it.time > time }.let { if (it < 0) b.frames.size else it }
            val a = b.frames[maxOf(0,next-1)]
            val z = b.frames[minOf(next,b.frames.lastIndex)]
            val u = if (z.time <= a.time) 0f else (time-a.time)/(z.time-a.time)
            val p = b.pivot
            fun position(k: Int) = p[k]+a.translation[k]+(z.translation[k]-a.translation[k])*u
            Matrix.setIdentityM(local,0)
            Matrix.translateM(local,0,position(0),position(1),position(2))
            for (k in 2 downTo 0) {
                val angle = a.angles[k]+(z.angles[k]-a.angles[k])*u
                if (angle != 0f) Matrix.rotateM(local,0,angle*57.29578f,
                    if (k==0) 1f else 0f,if (k==1) 1f else 0f,if (k==2) 1f else 0f)
            }
            Matrix.translateM(local,0,-p[0],-p[1],-p[2])
            if (b.parent == -1) local.copyInto(pose,i*16)
            else {
                Matrix.multiplyMM(combined,0,pose,b.parent*16,local,0)
                combined.copyInto(pose,i*16)
            }
        }
        return pose
    }

    companion object {
        fun parse(spec: JSONObject,n: Int): SceneRig? = runCatching {
            val duration = spec.number("duration",0f)
            require(duration in .01f..3600f)
            val array = spec.getJSONArray("bones")
            require(array.length() in 1..24)
            val bones = List(array.length()) { i ->
                val b = array.getJSONObject(i)
                val parent = b.optInt("parent",-1)
                require(parent in -1 until i)
                val raw = b.getJSONArray("keys")
                require(raw.length() in 1..256)
                val keys = List(raw.length()) { j ->
                    val k = raw.getJSONObject(j)
                    val t = k.number("time",0f)
                    require(t in 0f..duration)
                    Frame(t,k.vector("angles"),k.vector("translation"))
                }.sortedBy { it.time }
                Bone(parent,b.vector("pivot"),keys)
            }
            val links = spec.getJSONArray("weights")
            require(links.length() == n)
            val weights = SceneMesh.direct(n*12).asFloatBuffer()
            repeat(n) { i ->
                val link = links.getJSONArray(i)
                val a = link.getInt(0)
                val b = link.optInt(1,a)
                val weight = link.optDouble(2,1.0).toFloat()
                require(a in bones.indices && b in bones.indices && weight in 0f..1f)
                weights.put(a.toFloat()).put(b.toFloat()).put(weight)
            }
            weights.rewind()
            SceneRig(duration,bones,weights)
        }.getOrNull()
    }
}