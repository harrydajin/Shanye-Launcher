package com.shanye.scene

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES30 as GL
import android.opengl.GLUtils
import android.text.TextPaint
import android.text.TextUtils

/** Short-lived in-memory snapshot. The renderer never reads the media session or opens artwork URLs. */
data class SceneTrack(val title: String, val artist: String, val positionMs: Long, val durationMs: Long)

/** A compact alternative to scripted desktop media widgets. Only upload on text/progress changes. */
internal class SceneMedia {
    private val id = IntArray(1)
    private val bitmap = Bitmap.createBitmap(640,152,Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private var title = ""
    private var artist = ""
    private var progress = -2

    fun update(track: SceneTrack): Int {
        val value = if (track.durationMs <= 0L) -1 else
            (track.positionMs.toDouble()/track.durationMs*576).toInt().coerceIn(0,576)
        if (title == track.title && artist == track.artist && progress == value) return id[0]
        progress = value
        title = track.title
        artist = track.artist
        bitmap.eraseColor(Color.TRANSPARENT)
        paint.color = 0x970b1526.toInt()
        canvas.drawRoundRect(0f,0f,640f,152f,28f,28f,paint)
        fun line(text: String, y: Float, primary: Boolean) {
            paint.typeface = if (primary) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            paint.textSize = if (primary) 46f else 32f
            paint.color = if (primary) Color.WHITE else 0xffd0e0ee.toInt()
            val shown = TextUtils.ellipsize(text,paint,576f,TextUtils.TruncateAt.END)
            canvas.drawText(shown,0,shown.length,32f,y,paint)
        }
        line(title,if (artist.isBlank()) 85f else 61f,true)
        if (artist.isNotBlank()) line(artist,107f,false)
        if (value >= 0) {
            paint.color = 0x56ffffff
            canvas.drawRoundRect(32f,128f,608f,133f,2.5f,2.5f,paint)
            paint.color = 0xff93d3ff.toInt()
            if (value > 0) canvas.drawRoundRect(32f,128f,32f+value,133f,2.5f,2.5f,paint)
        }
        if (id[0] == 0) GL.glGenTextures(1,id,0)
        GL.glBindTexture(GL.GL_TEXTURE_2D,id[0])
        GL.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_MIN_FILTER,GL.GL_LINEAR)
        GL.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_MAG_FILTER,GL.GL_LINEAR)
        GLUtils.texImage2D(GL.GL_TEXTURE_2D,0,bitmap,0)
        return id[0]
    }

    fun release() {
        GL.glDeleteTextures(1,id,0)
        bitmap.recycle()
    }
}