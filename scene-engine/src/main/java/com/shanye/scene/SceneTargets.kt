package com.shanye.scene

import android.opengl.GLES30 as GL
import kotlin.math.min
import kotlin.math.sqrt

/** All layers share two ping-pong buffers. The light branch owns only two half-size buffers.
 * Texture row zero is the TOP of a scene. Intermediate quads keep this convention until presentation.
 */
internal class SceneTargets {
    private val framebuffers = IntArray(4)
    private val textures = IntArray(4)
    private val output = IntArray(4)
    private val transparent = FloatArray(4)
    private val read = IntArray(1)
    private val draw = IntArray(1)
    private var w = 0
    private var h = 0
    private var tileW = 0
    private var tileH = 0
    private var count = 0
    private var disabled = false
    val bytes get() = if (count == 0) 0 else w*h*8 + if (count == 4) (w/2)*(h/2)*8 else 0

    companion object {
        fun dimensions(width: Int, height: Int, limit: Int): Pair<Int,Int> {
            val ratio = min(1.0,min(limit.toDouble()/maxOf(width,height),sqrt(2_304_000.0/width/height)))
            return (width*ratio).toInt().coerceAtLeast(2) to (height*ratio).toInt().coerceAtLeast(2)
        }
    }
    private var lastWidth = 0
    private var lastHeight = 0
    fun begin(width: Int, height: Int, limit: Int, lighting: Boolean): Boolean {
        if (lastWidth != width || lastHeight != height) {
            release()
            lastWidth = width
            lastHeight = height
        }
        if (disabled) return false
        GL.glGetIntegerv(GL.GL_DRAW_FRAMEBUFFER_BINDING,draw,0)
        GL.glGetIntegerv(GL.GL_READ_FRAMEBUFFER_BINDING,read,0)
        GL.glGetIntegerv(GL.GL_VIEWPORT,output,0)
        if (count != 0) return true
        // Multiple bilinear passes at display resolution smear distant wires, grass and reflections.
        // Keep intermediate detail above the output grid and downsample only on final composition.
        val factor = if (width <= 800 && height <= 600) 3 else 2
        val size = dimensions(width*factor,height*factor,limit)
        w = size.first
        h = size.second
        tileW = w
        tileH = h
        count = if (lighting) 4 else 2
        try {
            GL.glGenTextures(count,textures,0)
            GL.glGenFramebuffers(count,framebuffers,0)
            GL.glActiveTexture(GL.GL_TEXTURE0)
            for (i in 0 until count) {
                check(textures[i] != 0 && framebuffers[i] != 0)
                GL.glBindTexture(GL.GL_TEXTURE_2D,textures[i])
                GL.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_MIN_FILTER,GL.GL_LINEAR)
                GL.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_MAG_FILTER,GL.GL_LINEAR)
                GL.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_WRAP_S,GL.GL_CLAMP_TO_EDGE)
                GL.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_WRAP_T,GL.GL_CLAMP_TO_EDGE)
                GL.glTexImage2D(GL.GL_TEXTURE_2D,0,GL.GL_RGBA8,width(i),height(i),0,GL.GL_RGBA,GL.GL_UNSIGNED_BYTE,null)
                GL.glBindFramebuffer(GL.GL_DRAW_FRAMEBUFFER,framebuffers[i])
                GL.glFramebufferTexture2D(GL.GL_DRAW_FRAMEBUFFER,GL.GL_COLOR_ATTACHMENT0,GL.GL_TEXTURE_2D,textures[i],0)
                check(GL.glCheckFramebufferStatus(GL.GL_DRAW_FRAMEBUFFER) == GL.GL_FRAMEBUFFER_COMPLETE)
            }
            check(GL.glGetError() == GL.GL_NO_ERROR)
        } catch (error: IllegalStateException) {
            discard()
            disabled = true
            for (i in 0..7) if (GL.glGetError() == GL.GL_NO_ERROR) break
            android.util.Log.w("ShanyeScene","No offscreen buffers, using base layers",error)
        } finally {
            GL.glBindTexture(GL.GL_TEXTURE_2D,0)
            restore()
        }
        return !disabled
    }

    // A small animated sprite only shades the addressed rectangle of the shared texture.
    fun tile(width: Int, height: Int, pixelAligned: Boolean = false) {
        // A single unrotated water pass can shade each output texel directly. Avoid
        // both the fractional upscale and a second bilinear filter on the way back.
        if (pixelAligned && width in 2..w && height in 2..h) {
            tileW = width
            tileH = height
            return
        }
        tileW = (width.toLong()*w / lastWidth).coerceIn(2L,w.toLong()).toInt()
        tileH = (height.toLong()*h / lastHeight).coerceIn(2L,h.toLong()).toInt()
    }
    fun width(i: Int) = if (i < 2) tileW else tileW/2
    fun height(i: Int) = if (i < 2) tileH else tileH/2
    fun scaleX(texture: Int) = when (texture) {
        textures[0],textures[1] -> tileW.toFloat()/w
        textures[2],textures[3] -> if (texture == 0) 1f else (tileW/2).toFloat()/(w/2)
        else -> 1f
    }
    fun scaleY(texture: Int) = when (texture) {
        textures[0],textures[1] -> tileH.toFloat()/h
        textures[2],textures[3] -> if (texture == 0) 1f else (tileH/2).toFloat()/(h/2)
        else -> 1f
    }
    fun insetX(texture: Int) = if (texture == textures[0] || texture == textures[1]) .5f/w else 0f
    fun insetY(texture: Int) = if (texture == textures[0] || texture == textures[1]) .5f/h else 0f
    fun texture(i: Int) = textures[i]
    fun next(source: Int) = if (source == textures[0]) 1 else 0
    fun target(i: Int) {
        GL.glBindFramebuffer(GL.GL_DRAW_FRAMEBUFFER,framebuffers[i])
        // Do not invalidate reused attachments here. On Mali-G52 consecutive partial draws
        // in this ping-pong chain can leave visible 16x16 undefined blocks.
        // A defined clear lets the driver skip the previous tile load, including partial edges.
        GL.glClearBufferfv(GL.GL_COLOR,0,transparent,0)
        GL.glViewport(0,0,width(i),height(i))
    }

    /** Read the underlying *caller* framebuffer, which can be a slideshow FBO, not necessarily 0. */
    fun snapshot(): Int {
        GL.glBindFramebuffer(GL.GL_READ_FRAMEBUFFER,draw[0])
        target(0)
        val x = output[0]
        val y = output[1]
        GL.glBlitFramebuffer(x,y+output[3],x+output[2],y,0,0,tileW,tileH,GL.GL_COLOR_BUFFER_BIT,GL.GL_LINEAR)
        GL.glBindFramebuffer(GL.GL_READ_FRAMEBUFFER,read[0])
        return if (GL.glGetError() == GL.GL_NO_ERROR) textures[0] else 0
    }
    fun restore() {
        GL.glBindFramebuffer(GL.GL_DRAW_FRAMEBUFFER,draw[0])
        GL.glViewport(output[0],output[1],output[2],output[3])
    }
    private fun discard() {
        if (count == 0) return
        GL.glDeleteFramebuffers(count,framebuffers,0)
        GL.glDeleteTextures(count,textures,0)
        textures.fill(0)
        framebuffers.fill(0)
        count = 0
    }
    fun release() {
        discard()
        lastWidth = 0
        lastHeight = 0
        disabled = false
    }
}
