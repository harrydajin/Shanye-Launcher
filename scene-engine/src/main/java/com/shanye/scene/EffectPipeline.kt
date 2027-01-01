package com.shanye.scene

import android.opengl.GLES30 as GL
import org.json.JSONObject
import java.nio.FloatBuffer

internal class EffectPipeline(private val quad: FloatBuffer) {
    data class Step(val effect: SceneEffect, val mask: Int, val auxiliary: Int = 0)
    private val buffers = SceneTargets()
    private var program = 0
    private var vertex = -1
    private var op = -1
    private var stage = -1
    private var a = -1
    private var b = -1
    private var c = -1
    private var frame = -1
    private var regionUV = -1
    private var auxUV = -1
    private var masked = -1
    private var inputPt = -1
    private var trail = -1
    private var aspect = -1
    private var tilt = -1
    private var amount = -1
    private var weather = -1
    private var shape = -1
    private var skyTop = -1
    private var skyBottom = -1
    private val waterSampler = IntArray(1)
    private var lighting = false
    var passes = 0
        private set
    var fragments = 0L
        private set
    fun scaleX(texture: Int) = buffers.scaleX(texture)
    fun scaleY(texture: Int) = buffers.scaleY(texture)
    fun insetX(texture: Int) = buffers.insetX(texture)
    fun insetY(texture: Int) = buffers.insetY(texture)
    val bytes get() = buffers.bytes

    fun prepare(light: Boolean) {
        lighting = light
        try {
            program = SceneProgram.link(EffectShaders.VERTEX,EffectShaders.FRAGMENT)
        } catch (failure: IllegalStateException) {
            android.util.Log.w("ShanyeScene","Effect program unavailable, using base layers",failure)
            return
        }
        fun loc(name: String) = GL.glGetUniformLocation(program,name)
        // Tile only the water normal. Its edge texels must filter across the seam,
        // without changing the clamp mode of shared images, masks or framebuffers.
        GL.glGenSamplers(1,waterSampler,0)
        GL.glSamplerParameteri(waterSampler[0],GL.GL_TEXTURE_MIN_FILTER,GL.GL_LINEAR)
        GL.glSamplerParameteri(waterSampler[0],GL.GL_TEXTURE_MAG_FILTER,GL.GL_LINEAR)
        GL.glSamplerParameteri(waterSampler[0],GL.GL_TEXTURE_WRAP_S,GL.GL_REPEAT)
        GL.glSamplerParameteri(waterSampler[0],GL.GL_TEXTURE_WRAP_T,GL.GL_REPEAT)
        vertex = GL.glGetAttribLocation(program,"vertex")
        op = loc("op")
        stage = loc("stage")
        a = loc("a")
        b = loc("b")
        c = loc("c")
        frame = loc("frame")
        inputPt = loc("inputPt")
        trail = loc("trail[0]")
        aspect = loc("aspect")
        tilt = loc("tilt")
        amount = loc("amount")
        weather = loc("weather")
        shape = loc("shape")
        skyTop = loc("skyTop")
        skyBottom = loc("skyBottom")
        regionUV = loc("regionUV")
        auxUV = loc("auxUV")
        masked = loc("masked")
        GL.glUseProgram(program)
        GL.glUniform1i(loc("source"),0)
        GL.glUniform1i(loc("auxiliary"),1)
        GL.glUniform1i(loc("region"),2)
        GL.glUseProgram(0)
    }

    fun begin(width: Int, height: Int, limit: Int): Boolean {
        passes = 0
        fragments = 0L
        return program != 0 && buffers.begin(width,height,limit,lighting)
    }

    private fun bind(unit: Int, id: Int) {
        GL.glActiveTexture(GL.GL_TEXTURE0+unit)
        GL.glBindTexture(GL.GL_TEXTURE_2D,id)
    }

    private fun draw(src: Int, dest: Int, phase: Int, t: Float, blend: Float = 0f, aux: Int = src): Int {
        buffers.target(dest)
        bind(0,src)
        bind(1,aux)
        val sx = buffers.scaleX(src)
        val sy = buffers.scaleY(src)
        val isLight = dest >= 2 && phase > 0
        val dx = if (isLight) .5f*sx/buffers.width(2) else buffers.insetX(src)
        val dy = if (isLight) .5f*sy/buffers.height(2) else buffers.insetY(src)
        GL.glUniform4f(regionUV,sx,sy,dx,dy)
        val ax = buffers.scaleX(aux)
        val ay = buffers.scaleY(aux)
        GL.glUniform4f(auxUV,ax,ay,if (phase == 4) .5f*ax/buffers.width(2) else 0f,
            if (phase == 4) .5f*ay/buffers.height(2) else 0f)
        GL.glUniform1i(stage,phase)
        GL.glUniform4f(frame,t,blend,1f/buffers.width(dest),1f/buffers.height(dest))
        GL.glDrawArrays(GL.GL_TRIANGLE_STRIP,0,4)
        fragments += buffers.width(dest)*buffers.height(dest)
        passes++
        return buffers.texture(dest)
    }

    fun compose(steps: List<Step>, properties: JSONObject, first: Int, second: Int, mix: Float, t: Float, hour: Float,
                x: Float, y: Float, age: Float, touch: Float, tiltX: Float, tiltY: Float, width: Int, height: Int, contacts: FloatArray,
                spectrum: SpectrumBars, audioFresh: Boolean, pixelAligned: Boolean = false): Int {
        buffers.tile(width,height,pixelAligned)
        GL.glDisable(GL.GL_BLEND)
        GL.glUseProgram(program)
        GL.glEnableVertexAttribArray(vertex)
        GL.glVertexAttribPointer(vertex,2,GL.GL_FLOAT,false,0,quad)
        try {
            var input = if (first == 0) buffers.snapshot() else first
            if (input == 0) return 0
            GL.glUniform4f(inputPt,x,y,age,touch)
            GL.glUniform2f(tilt,tiltX,tiltY)
            GL.glUniform1f(aspect,(width.toFloat()/height.coerceAtLeast(1)).coerceIn(.01f,100f))
            // Multiple refractions on one layer amplify shimmer. Limit their combined
            // RMS displacement, while a single ripple or a lone wave keeps its gain.
            var ripples = 0
            var waves = 0
            for (i in steps.indices) {
                val fx = steps[i].effect
                if (fx.kind != SceneEffect.Kind.RIPPLE && fx.kind != SceneEffect.Kind.WAVES) continue
                if (fx.window?.active(hour) == false || fx.a[0] == 0f ||
                    fx.enabledKey.isNotEmpty() && !properties.optBoolean(fx.enabledKey,true)) continue
                if (fx.kind == SceneEffect.Kind.WAVES) waves++ else ripples++
            }
            val waterGain = if (waves == 0 || ripples == 0) 1f else 1f/kotlin.math.sqrt((waves+ripples).toFloat())
            var packedWave: SceneEffect? = null
            for (i in steps.indices) {
                val step = steps[i]
                val fx = step.effect
                if (fx.window?.active(hour) == false) continue
                if (fx.enabledKey.isNotEmpty() && !properties.optBoolean(fx.enabledKey,true)) continue
                // At this radius even the outer Gaussian pair is less than 1/15 pixel from center.
                if (fx.kind == SceneEffect.Kind.BLUR && maxOf(fx.a[0],fx.a[1]) < .02f) continue
                if (fx.kind == SceneEffect.Kind.TOUCH) {
                    if (touch == 0f) continue
                    GL.glUniform4fv(trail,RippleTrail.CAPACITY,contacts,0)
                }
                if (fx.kind == SceneEffect.Kind.DEPTH && touch == 0f && tiltX == 0f && tiltY == 0f) continue
                if (fx.kind == SceneEffect.Kind.MIX && (mix == 0f || input == second || second == 0)) continue
                if (fx.kind == SceneEffect.Kind.MIX && mix == 1f) {
                    input = second
                    continue
                }
                // A packed water mask displaces the original image once. Avoid filtering
                // the reflection twice, but allow independent wave/ripple switches.
                if (fx.kind == SceneEffect.Kind.WAVES && fx.greenMask) {
                    val next = steps.getOrNull(i+1)
                    if (next != null && next.mask == step.mask && next.effect.greenMask &&
                        next.effect.kind == SceneEffect.Kind.RIPPLE && next.effect.window?.active(hour) != false &&
                        (next.effect.enabledKey.isEmpty() || properties.optBoolean(next.effect.enabledKey,true))) {
                        packedWave = fx
                        continue
                    }
                }
                GL.glUniform1i(op,fx.kind.ordinal)
                GL.glUniform4fv(a,1,fx.a,0)
                GL.glUniform4fv(b,1,fx.b,0)
                GL.glUniform4fv(c,1,packedWave?.a ?: fx.c,0)
                fx.cloudField?.let { GL.glUniform4fv(weather,1,it,0) }
                fx.cloudShape?.let {
                    GL.glUniform4fv(shape,1,it,0)
                    if (it.size == 12) {
                        GL.glUniform4fv(skyTop,1,it,4)
                        GL.glUniform4fv(skyBottom,1,it,8)
                    } else {
                        GL.glUniform4f(skyTop,0f,0f,1f,0f)
                        GL.glUniform4f(skyBottom,0f,1f,1f,1f)
                    }
                }
                fx.light?.let { GL.glUniform4fv(weather,1,it,0) }
                fx.pulse?.let {
                    GL.glUniform4f(weather,it.weight,spectrum.modulation(it,audioFresh),0f,0f)
                }
                val value = if (fx.amountKey.isEmpty()) fx.a[0] else
                    properties.optDouble(fx.amountKey,fx.a[0].toDouble()).toFloat().coerceIn(0f,1f)
                GL.glUniform1f(amount,when (fx.kind) {
                    SceneEffect.Kind.CLOUDS -> fx.exponent
                    // Packed waves share one sample footprint rather than filtering in sequence.
                    SceneEffect.Kind.RIPPLE -> if (packedWave != null) kotlin.math.sqrt(waterGain) else waterGain
                    SceneEffect.Kind.WAVES -> waterGain
                    else -> value
                })
                packedWave = null
                GL.glUniform1i(masked,if (step.mask == 0) 0 else if (fx.greenMask) 2 else 1)
                // Always bind a complete, non-aliased texture, including on unmasked branch passes.
                bind(2,if (step.mask == 0) input else step.mask)
                input = when (fx.kind) {
                    SceneEffect.Kind.RIPPLE, SceneEffect.Kind.FLOW -> {
                        val mapped = step.auxiliary != 0
                        val repeat = mapped && fx.kind == SceneEffect.Kind.RIPPLE
                        if (repeat) GL.glBindSampler(1,waterSampler[0])
                        try {
                            draw(input,buffers.next(input),0,t,if (mapped) 1f else 0f,
                                if (mapped) step.auxiliary else input)
                        } finally {
                            if (repeat) GL.glBindSampler(1,0)
                        }
                    }
                    SceneEffect.Kind.MIX -> draw(input,buffers.next(input),0,t,mix,second)
                    SceneEffect.Kind.BLUR -> {
                        val horizontal = draw(input,buffers.next(input),0,t)
                        if (step.mask == 0) bind(2,horizontal)
                        draw(horizontal,buffers.next(horizontal),1,t)
                    }
                    SceneEffect.Kind.RAYS, SceneEffect.Kind.BLOOM -> {
                        // Preserve the full-resolution original for the final light composite.
                        val bright = draw(input,2,0,t)
                        val scattered = if (fx.kind == SceneEffect.Kind.RAYS) draw(bright,3,1,t) else bright
                        val horizontal = draw(scattered,if (scattered == bright) 3 else 2,2,t)
                        val vertical = draw(horizontal,if (horizontal == bright) 3 else 2,3,t)
                        draw(input,buffers.next(input),4,t,aux=vertical)
                    }
                    else -> draw(input,buffers.next(input),0,t)
                }
            }
            return input
        } finally {
            buffers.restore()
            GL.glDisableVertexAttribArray(vertex)
            GL.glEnable(GL.GL_BLEND)
        }
    }

    fun release() {
        buffers.release()
        if (waterSampler[0] != 0) GL.glDeleteSamplers(1,waterSampler,0)
        waterSampler[0] = 0
        if (program != 0) GL.glDeleteProgram(program)
        program = 0
        passes = 0
        fragments = 0L
    }
}
