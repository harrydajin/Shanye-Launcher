package com.example.carwallpaper

import android.opengl.GLES30 as GL
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import kotlin.random.Random

/** Mobile point-sprite pass. Values are resolved once per emitter, animation runs on the GPU. */
internal class SceneParticles {
    data class Emitter(val x: Float, val y: Float, val dx: Float, val dy: Float,
        val vx: Float, val vy: Float, val life: Float, val radius: Float, val count: Int,
        val color: FloatArray, val alpha: Float, val leaf: Boolean, val seed: Int)

    private var program = 0
    private var clock = 0
    private var viewport = 0
    private var count = 0
    private val attributes = IntArray(3)
    private var buf: java.nio.FloatBuffer? = null
    fun load(emitters: List<Emitter>, width: Float, height: Float) {
        if (emitters.isEmpty()) return
        val points = minOf(480,emitters.sumOf { it.count })
        if (points == 0) return
        val data = ByteBuffer.allocateDirect(points * 48).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (e in emitters) {
            val rng = Random(e.seed)
            fun signed() = rng.nextFloat()*2f-1f
            for (i in 0 until e.count) {
                if (count == points) break
                data.put(e.x - width*.5f + signed()*e.dx).put(e.y - height*.5f + signed()*e.dy)
                data.put(e.life * (.8f+.2f*signed())).put(rng.nextFloat())
                data.put(e.vx * (1f+.4f*signed())).put(e.vy * (1f+.4f*signed()))
                data.put(e.radius * (.85f+.35f*signed())).put(if (e.leaf) 1f else 0f)
                data.put(e.color[0]).put(e.color[1]).put(e.color[2]).put(e.alpha)
                count++
            }
        }
        data.rewind()
        buf = data
        program = GL.glCreateProgram()
        fun attach(type: Int, text: String) {
            val shader = GL.glCreateShader(type)
            GL.glShaderSource(shader,text)
            GL.glCompileShader(shader)
            GL.glAttachShader(program,shader)
            GL.glDeleteShader(shader)
        }
        attach(GL.GL_VERTEX_SHADER,"""
            attribute vec4 spawn;
            attribute vec4 flow;
            attribute vec4 color;
            uniform vec2 clock;
            uniform vec3 viewport;
            varying vec4 shade;
            varying vec2 style;
            void main() {
                float age = fract(clock.x / spawn.z + spawn.w);
                float angle = spawn.w * 78.0 + clock.x * 1.7;
                vec2 drift = flow.xy * spawn.z * age;
                drift.x += flow.w * 9.0 * sin(angle);
                gl_Position = vec4((spawn.xy + drift) * viewport.xy,0.0,1.0);
                gl_PointSize = clamp(flow.z * viewport.z,1.2,28.0);
                float light = sin(age * 3.14159) * (0.76 + 0.24*cos(angle*2.1) + 0.3 * clock.y);
                shade = vec4(color.rgb,color.a*light);
                style = vec2(flow.w,angle);
            }
        """)
        attach(GL.GL_FRAGMENT_SHADER,"""
            precision mediump float;
            varying vec4 shade;
            varying vec2 style;
            void main() {
                vec2 d = gl_PointCoord * 2.0 - 1.0;
                float l = dot(d, d);
                if (style.x > 0.5) {
                    float v = dot(d,vec2(cos(style.y),sin(style.y)));
                    l += 4.0 * v * v;
                }
                gl_FragColor = vec4(shade.rgb, shade.a * (1.0 - smoothstep(0.0, 1.0, l)));
            }
        """)
        GL.glLinkProgram(program)
        val ok = IntArray(1)
        GL.glGetProgramiv(program,GL.GL_LINK_STATUS,ok,0)
        if (ok[0] == 0) { release(); return }
        listOf("spawn","flow","color").forEachIndexed { i, name -> attributes[i] = GL.glGetAttribLocation(program,name) }
        clock = GL.glGetUniformLocation(program,"clock")
        viewport = GL.glGetUniformLocation(program,"viewport")
    }

    fun draw(t: Float, audio: Float, zoom: Float, w: Int, h: Int) {
        val data = buf ?: return
        GL.glUseProgram(program)
        GL.glUniform2f(clock,t,audio)
        GL.glUniform3f(viewport,2f*zoom/w,2f*zoom/h,zoom)
        GL.glBlendFuncSeparate(GL.GL_SRC_ALPHA,GL.GL_ONE_MINUS_SRC_ALPHA,GL.GL_ONE,GL.GL_ONE_MINUS_SRC_ALPHA)
        for (i in 0..2) {
            data.position(i*4)
            GL.glEnableVertexAttribArray(attributes[i])
            GL.glVertexAttribPointer(attributes[i],4,GL.GL_FLOAT,false,48,data)
        }
        GL.glDrawArrays(GL.GL_POINTS,0,count)
        for (i in attributes) GL.glDisableVertexAttribArray(i)
    }

    fun release() {
        if (program != 0) GL.glDeleteProgram(program)
        program = 0
        buf = null
        count = 0
    }

    companion object {
        fun parse(node: JSONObject, particle: JSONObject): Emitter? {
            val name = (node.optString("particle")+" "+particle.optString("material")).lowercase()
            val leaf = "leav" in name || "leaf" in name
            if (!leaf && listOf("halo","star","spark","dust","firefl","glow","snow").none { it in name }) return null
            if ("shooting" in name || "bird" in name) return null
            val emitter = particle.optJSONArray("emitter")?.optJSONObject(0) ?: return null
            val over = node.optJSONObject("instanceoverride") ?: JSONObject()
            val options = mutableMapOf<String,JSONObject>()
            val array = particle.optJSONArray("initializer")
            for (i in 0 until minOf(32,array?.length() ?: 0)) {
                val opt = array?.optJSONObject(i) ?: continue
                options[opt.optString("name")] = opt
            }
            fun JSONObject.number(k: String, d: Float) = optDouble(k,d.toDouble()).toFloat().takeIf { it.isFinite() } ?: d
            fun JSONObject.vec(k: String, d: Float): FloatArray {
                val v = (optJSONObject(k)?.optString("value") ?: optString(k)).trim().split(' ',limit=4)
                return FloatArray(3) { v.getOrNull(it)?.toFloatOrNull()?.takeIf { n -> n.isFinite() } ?: d }
            }
            val pos = node.vec("origin",0f)
            val scale = node.vec("scale",1f)
            val extent = emitter.vec("distancemax",emitter.number("distancemax",100f))
            val life = ((options["lifetimerandom"]?.number("max",4f) ?: 4f) * over.number("lifetime",1f)).coerceIn(.4f,60f)
            val n = (minOf(emitter.number("rate",1f)*life,particle.number("maxcount",32f))*over.number("count",1f)).toInt().coerceIn(0,160)
            val velocity = options["velocityrandom"]?.vec("min",0f) ?: FloatArray(3)
            val size = options["sizerandom"]?.number("max",6f) ?: 6f
            val rgb = options["colorrandom"]?.vec("max",255f) ?: FloatArray(3) { 255f }
            for (k in rgb.indices) rgb[k] = (rgb[k]/255f).coerceIn(0f,1f)
            return Emitter(pos[0],pos[1],extent[0]*scale[0],extent[1]*scale[1],
                velocity[0]*scale[0],velocity[1]*scale[1],life,
                (size*abs(scale[0])*over.number("size",1f)).coerceIn(1f,24f),n,rgb,
                over.number("alpha",1f).coerceIn(0f,1f)*.62f,leaf,node.optInt("id"))
        }
    }
}
