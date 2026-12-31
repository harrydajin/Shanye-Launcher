package com.shanye.scene

import android.opengl.GLES30 as GL
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/** Procedural spectrum geometry, authored through declarative bar parameters. */
internal class SpectrumBars {
    data class Style(val count: Int, val spacing: Float, val rgb: FloatArray, val opacity: Float,
                     val low: Float, val high: Float, val countKey: String, val opacityKey: String,
                     val skew: VerticalSkew)
    private var program = 0
    private var vertex = -1
    private var color = -1
    private var transform = -1
    private var origin = -1
    private val levels = FloatArray(64)
    private val points = ByteBuffer.allocateDirect(MAX_BARS*6*2*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    var drawn = 0
        private set
    fun prepare() {
        program = SceneProgram.link("""
            attribute vec2 vertex;
            uniform vec4 transform;
            uniform vec2 origin;
            void main() {
                vec2 p = vec2(dot(vertex,transform.xy),dot(vertex,transform.zw));
                gl_Position = vec4(origin+p,0.0,1.0);
            }
        ""","""
            precision mediump float;
            uniform vec4 color;
            void main() { gl_FragColor = color; }
        """)
        vertex = GL.glGetAttribLocation(program,"vertex")
        transform = GL.glGetUniformLocation(program,"transform")
        origin = GL.glGetUniformLocation(program,"origin")
        color = GL.glGetUniformLocation(program,"color")
    }
    fun audio(samples: FloatArray) {
        for (i in levels.indices) {
            val value = samples.getOrNull(i) ?: 0f
            levels[i] = if (value.isFinite()) value.coerceIn(0f,1f) else 0f
        }
    }
    fun modulation(pulse: SceneEffect.Pulse, fresh: Boolean): Float {
        if (!fresh || pulse.weight <= 0f) return 0f
        var k = 0f
        for (i in pulse.first..pulse.last) k = max(k,levels[i])
        val range = pulse.max - pulse.min
        val v = if (k == 0f) 0f else if (kotlin.math.abs(range) < .00001f)
            (if (k >= pulse.max) 1f else 0f) else ((k-pulse.min)/range).coerceIn(0f,1f)
        return Math.pow(v.toDouble(),pulse.exponent.toDouble()).toFloat()
    }

    fun peak(index: Int, n: Int): Float {
        // Above the 64 input bins, interpolate between neighbours rather than leaving gaps.
        if (n > levels.size) {
            val at = index.toFloat()*levels.lastIndex/(n-1)
            val left = at.toInt().coerceIn(0,levels.lastIndex)
            val right = minOf(left+1,levels.lastIndex)
            return levels[left] + (levels[right]-levels[left])*(at-left)
        }
        var peak = 0f
        for (k in index*64/n until (index+1)*64/n) peak = max(peak,levels[k])
        return peak
    }

    fun draw(style: Style, props: JSONObject, m: SceneGraph.Transform, x: Float, y: Float,
             w: Float, h: Float, sx: Float, sy: Float, alpha: Float) {
        if (program == 0) return
        val n = props.optInt(style.countKey,style.count).coerceIn(1,MAX_BARS)
        val opacity = props.optDouble(style.opacityKey,style.opacity.toDouble()).toFloat().coerceIn(0f,1f)
        val half = (1f-style.spacing)/n
        points.clear()
        for (i in 0 until n) {
            val peak = peak(i,n)
            if (peak < .005f) continue
            val center = (i+.5f)*2f/n-1f
            val left = center-half
            val right = center+half
            val bottom = 2f*style.low-1f + style.skew.offset(center)
            val top = bottom + 2f*(style.high-style.low)*peak
            points.put(left).put(bottom).put(right).put(bottom).put(left).put(top)
            points.put(left).put(top).put(right).put(bottom).put(right).put(top)
        }
        if (points.position() == 0) return
        val size = points.position()/2
        drawn += size/6
        points.rewind()
        GL.glUseProgram(program)
        GL.glUniform2f(origin,x*sx,y*sy)
        GL.glUniform4f(transform,m.a*w*sx,m.b*h*sx,m.c*w*sy,m.d*h*sy)
        GL.glUniform4f(color,style.rgb[0],style.rgb[1],style.rgb[2],opacity*alpha)
        GL.glBlendFuncSeparate(GL.GL_SRC_ALPHA,GL.GL_ONE_MINUS_SRC_ALPHA,GL.GL_ONE,GL.GL_ONE_MINUS_SRC_ALPHA)
        GL.glEnableVertexAttribArray(vertex)
        GL.glVertexAttribPointer(vertex,2,GL.GL_FLOAT,false,0,points)
        GL.glDrawArrays(GL.GL_TRIANGLES,0,size)
        GL.glDisableVertexAttribArray(vertex)
    }
    fun begin() { drawn = 0 }
    fun release() {
        if (program != 0) GL.glDeleteProgram(program)
        program = 0
        levels.fill(0f)
        drawn = 0
    }
    companion object {
        const val MAX_BARS = 200
        fun parse(effects: JSONArray?, properties: JSONObject): Style? {
            var style: Style? = null
            val skew = VerticalSkew.parse(effects)
            for (i in 0 until minOf(48,effects?.length() ?: 0)) {
                val e = effects?.optJSONObject(i) ?: continue
                val visible = e.optJSONObject("visible")?.opt("value") ?: e.opt("visible")
                if (visible?.toString() in listOf("false","0")) continue
                val p = e.optJSONArray("passes")?.optJSONObject(0)?.optJSONObject("constantshadervalues") ?: continue
                if (!p.has("Bar Count") || style != null) continue
                fun key(name: String) = p.optJSONObject(name)?.opt("user") as? String ?: ""
                fun value(name: String) = properties.optJSONObject(key(name))?.opt("value")
                    ?: p.optJSONObject(name)?.opt("value") ?: p.opt(name)
                fun number(name: String, fallback: Float) =
                    value(name)?.toString()?.toFloatOrNull()?.takeIf { it.isFinite() } ?: fallback
                fun vector(name: String, vararg defaults: Float): FloatArray {
                    val parts = value(name)?.toString()?.replace(",","")?.split(' ',limit=4) ?: return defaults
                    return FloatArray(defaults.size) { j ->
                        parts.getOrNull(j)?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f,1f) ?: defaults[j]
                    }
                }
                val range = vector("Lower/Upper Bar Bounds",0f,1f)
                val opacity = "ui_editor_properties_opacity"
                style = Style(number("Bar Count",32f).toInt().coerceIn(1,MAX_BARS),
                    number("Bar Spacing",.3f).coerceIn(0f,.95f),vector("Bar Color",1f,1f,1f),
                    number(opacity,1f).coerceIn(0f,1f),range[0],range[1],key("Bar Count").ifBlank { "@bars" },key(opacity),skew)
            }
            return style
        }
    }
}
