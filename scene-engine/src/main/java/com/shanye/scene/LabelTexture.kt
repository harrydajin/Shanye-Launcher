package com.shanye.scene

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES30 as GL
import java.nio.ByteBuffer
import java.time.ZoneId
import kotlin.math.min

/** A bounded R8 glyph mask. No per-frame allocation or upload between clock ticks. */
internal class LabelTexture(private val label: SceneLabel, face: Typeface?) {
    private val bitmap = Bitmap.createBitmap(W,H,Bitmap.Config.ALPHA_8)
    private val canvas = Canvas(bitmap)
    private val pixels = ByteBuffer.allocateDirect(W*H)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = when {
            label.weekday && face == null -> 55f
            !label.weekday && face != null -> 59f
            else -> 64f
        }
        typeface = face ?: Typeface.create(when {
            label.weekday -> "sans-serif-light"
            "mono" in label.font -> "monospace"
            else -> "sans-serif"
        },Typeface.NORMAL)
        letterSpacing = when {
            label.weekday -> if (face != null) .30f else .21f
            face != null -> 0f
            else -> .025f
        }
        if (label.blur > 0f) maskFilter = android.graphics.BlurMaskFilter(
            label.blur*1.1f,android.graphics.BlurMaskFilter.Blur.NORMAL)
        if (label.glow > 0f) setShadowLayer(5f,0f,0f,Color.argb(
            (100f*label.glow).toInt().coerceIn(0,180),255,255,255))

    }
    private val fallbackSans = face == null && "mono" !in label.font
    private var tick = Long.MIN_VALUE
    private var shown = ""
    private val id = IntArray(1)
    val texture get() = id[0]
    val width get() = W * label.points / 14f
    val height get() = H * label.points / 14f

    fun refresh(ms: Long, zone: ZoneId) {
        val at = ms/label.refreshMs
        if (at == tick) return
        tick = at
        val next = label.value(ms,zone)
        if (next == shown) return
        shown = next
        bitmap.eraseColor(Color.TRANSPARENT)
        if (label.digital) {
            canvas.save()
            canvas.translate(.08f*H*.5f,1f)
            canvas.skew(-.08f,0f)
            drawSegments(next)
            canvas.restore()
        } else {
            paint.textScaleX = 1f
            val preferred = when {
                !fallbackSans -> 1f
                label.weekday -> .89f
                else -> 1.08f
            }
            paint.textScaleX = min(preferred,(W-12f)/paint.measureText(next).coerceAtLeast(1f))
            val baseline = H*.5f-(paint.ascent()+paint.descent())*.5f
            canvas.drawText(next,W*.5f,baseline + if (label.weekday) 9f else 4f,paint)
        }
        pixels.clear()
        bitmap.copyPixelsToBuffer(pixels)
        pixels.rewind()
        val target = GL.GL_TEXTURE_2D
        GL.glActiveTexture(GL.GL_TEXTURE0)
        if (id[0] == 0) {
            GL.glGenTextures(1,id,0)
            if (id[0] == 0) return
            GL.glBindTexture(target,id[0])
            GL.glTexParameteri(target,GL.GL_TEXTURE_MIN_FILTER,GL.GL_LINEAR_MIPMAP_LINEAR)
            GL.glTexParameteri(target,GL.GL_TEXTURE_MAG_FILTER,GL.GL_LINEAR)
            GL.glTexParameteri(target,GL.GL_TEXTURE_WRAP_S,GL.GL_CLAMP_TO_EDGE)
            GL.glTexParameteri(target,GL.GL_TEXTURE_WRAP_T,GL.GL_CLAMP_TO_EDGE)
            GL.glTexParameteri(target,GL.GL_TEXTURE_SWIZZLE_R,GL.GL_ONE)
            GL.glTexParameteri(target,GL.GL_TEXTURE_SWIZZLE_G,GL.GL_ONE)
            GL.glTexParameteri(target,GL.GL_TEXTURE_SWIZZLE_B,GL.GL_ONE)
            GL.glTexParameteri(target,GL.GL_TEXTURE_SWIZZLE_A,GL.GL_RED)
            GL.glTexImage2D(target,0,GL.GL_R8,W,H,0,GL.GL_RED,GL.GL_UNSIGNED_BYTE,pixels)
        } else {
            GL.glBindTexture(target,id[0])
            GL.glTexSubImage2D(target,0,0,0,W,H,GL.GL_RED,GL.GL_UNSIGNED_BYTE,pixels)
        }
        // Small labels often cover just a few pixels. Filter from the glyph mask, not the scene.
        GL.glGenerateMipmap(target)
    }

    private fun drawSegments(value: String) {
        var x = W*.5f - (value.length * 32 - value.count { it == ':' } * 20)*.5f
        val y = H*.5f
        for (char in value) {
            if (char == ':') {
                canvas.drawCircle(x+6,y-10,2.3f,paint)
                canvas.drawCircle(x+6,y+10,2.3f,paint)
                x += 12
                continue
            }
            val mask = when (char) {
                in '0'..'9' -> DIGITS[char-'0']
                '-' -> 64
                else -> 0
            }
            for (i in SEGMENTS.indices) {
                if (mask and (1 shl i) == 0) continue
                val s = SEGMENTS[i]
                canvas.drawRoundRect(x+s[0]-.38f,y+s[1]-.38f,x+s[2]+.38f,y+s[3]+.38f,1f,1f,paint)
            }
            x += 32
        }
    }

    fun release() {
        if (id[0] != 0) GL.glDeleteTextures(1,id,0)
        id[0] = 0
        bitmap.recycle()
    }
    companion object {
        const val W = 768
        const val H = 96
        const val STORAGE = W*H*4/3+32
        private val DIGITS = intArrayOf(63,6,91,79,102,109,125,7,127,111)
        private val SEGMENTS = arrayOf(
            floatArrayOf(6f,-23f,26f,-19f),floatArrayOf(25f,-19f,29f,-1f),
            floatArrayOf(25f,1f,29f,19f),floatArrayOf(6f,19f,26f,23f),
            floatArrayOf(3f,1f,7f,19f),floatArrayOf(3f,-19f,7f,-1f),
            floatArrayOf(6f,-2f,26f,2f)
        )
    }
}
