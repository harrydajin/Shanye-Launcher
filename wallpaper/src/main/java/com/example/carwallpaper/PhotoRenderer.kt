package com.example.carwallpaper

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES20 as GL
import android.opengl.GLUtils
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One instance per EGL context. Decode once when switching, then reuse the texture. */
internal class PhotoRenderer {
    private var texture = 0
    private var program = 0
    private var aspect = 1f
    private var position = 0
    private var scale = 0
    private var sampler = 0
    private var phase = -1
    private var landscape = false
    val ready get() = texture != 0
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder())
        .asFloatBuffer().apply { put(floatArrayOf(-1f,-1f, 1f,-1f, -1f,1f, 1f,1f)); rewind() }

    fun load(file: File) {
        val max = IntArray(1)
        GL.glGetIntegerv(GL.GL_MAX_TEXTURE_SIZE, max, 0)
        val bitmap = decode(file.absolutePath, minOf(max[0], 3072).coerceAtLeast(1))
            ?: throw IllegalArgumentException("无法读取图片")
        val ids = IntArray(1)
        try {
            if (program == 0) initProgram()
            GL.glGenTextures(1, ids, 0)
            check(ids[0] != 0)
            GL.glActiveTexture(GL.GL_TEXTURE0)
            GL.glBindTexture(GL.GL_TEXTURE_2D, ids[0])
            GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR)
            GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR)
            GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE)
            GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GL.GL_TEXTURE_2D, 0, bitmap, 0)
            if (ready) GL.glDeleteTextures(1, intArrayOf(texture), 0)
            texture = ids[0]
            ids[0] = 0
            landscape = StudioScenes.title(file) != null
            aspect = bitmap.width.toFloat() / bitmap.height
        } finally {
            GL.glBindTexture(GL.GL_TEXTURE_2D, 0)
            if (ids[0] != 0) GL.glDeleteTextures(1, ids, 0)
            bitmap.recycle()
        }
    }

    private fun initProgram() {
        val candidate = GL.glCreateProgram()
        try {
            fun attach(type: Int, source: String) {
                val shader = GL.glCreateShader(type)
                try {
                    GL.glShaderSource(shader, source)
                    GL.glCompileShader(shader)
                    GL.glAttachShader(candidate, shader)
                } finally { GL.glDeleteShader(shader) }
            }
            attach(GL.GL_VERTEX_SHADER, """
                attribute vec2 aPos;
                uniform vec2 crop;
                varying vec2 uv;
                void main() {
                    gl_Position = vec4(aPos,0.0,1.0);
                    uv = vec2(0.5) + aPos * vec2(0.5,-0.5) * crop;
                }
            """)
            attach(GL.GL_FRAGMENT_SHADER, """
                precision mediump float;
                uniform sampler2D imageTex;
                varying vec2 uv;
                uniform float phase;
                void main() {
                    vec3 col = texture2D(imageTex,uv).rgb;
                    if (phase >= 0.0 && uv.y > 0.616) {
                        // Interference of two slow trains of capillary waves in reflected light.
                        float d = uv.y - 0.616;
                        float wave = 0.5 + 0.25*sin(uv.y*360.0 + uv.x*34.0 - phase*3.0)
                                         + 0.25*sin(uv.y*243.0 - uv.x*18.0 - phase*2.0);
                        float bright = smoothstep(0.42,0.93,max(col.r,col.g));
                        col *= 1.0 + (wave - 0.56)*bright*smoothstep(0.0,0.026,d)*0.38;
                    }
                    gl_FragColor = vec4(col,1.0);
                }
            """)
            GL.glLinkProgram(candidate)
            val ok = IntArray(1)
            GL.glGetProgramiv(candidate, GL.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { GL.glGetProgramInfoLog(candidate) }
            position = GL.glGetAttribLocation(candidate, "aPos")
            scale = GL.glGetUniformLocation(candidate, "crop")
            sampler = GL.glGetUniformLocation(candidate, "imageTex")
            phase = GL.glGetUniformLocation(candidate, "phase")
            program = candidate
        } finally { if (program == 0) GL.glDeleteProgram(candidate) }
    }

    fun draw(width: Int, height: Int) {
        if (!ready || width < 1 || height < 1) return
        val ratio = width.toFloat() / height / aspect
        GL.glDisable(GL.GL_BLEND)
        GL.glDisable(GL.GL_DEPTH_TEST)
        GL.glDisable(GL.GL_SCISSOR_TEST)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, 0)
        GL.glUseProgram(program)
        GL.glActiveTexture(GL.GL_TEXTURE0)
        GL.glBindTexture(GL.GL_TEXTURE_2D, texture)
        GL.glUniform1i(sampler, 0)
        GL.glUniform1f(phase, if (landscape) (android.os.SystemClock.uptimeMillis() % 18000L) * (6.2831853f / 18000f) else -1f)
        GL.glUniform2f(scale, minOf(1f, ratio), minOf(1f, 1f / ratio))
        GL.glEnableVertexAttribArray(position)
        GL.glVertexAttribPointer(position, 2, GL.GL_FLOAT, false, 0, quad)
        GL.glDrawArrays(GL.GL_TRIANGLE_STRIP, 0, 4)
        GL.glDisableVertexAttribArray(position)
        GL.glBindTexture(GL.GL_TEXTURE_2D, 0)
        GL.glUseProgram(0)
    }

    fun release() {
        if (ready) GL.glDeleteTextures(1, intArrayOf(texture), 0)
        if (program != 0) GL.glDeleteProgram(program)
        texture = 0
        program = 0
    }

    companion object {
        fun decodePreview(buf: ByteArray, limit: Int): Bitmap? {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(buf,0,buf.size,opts)
            val edge = maxOf(opts.outWidth,opts.outHeight)
            if (edge !in 1..32768 || limit <= 0) return null
            while (edge / opts.inSampleSize.coerceAtLeast(1) > limit) {
                opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
            }
            opts.inJustDecodeBounds = false
            return BitmapFactory.decodeByteArray(buf,0,buf.size,opts)
        }

        fun decode(path: String, limit: Int): Bitmap? {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            val edge = maxOf(opts.outWidth, opts.outHeight)
            if (edge <= 0 || edge > 65536 || limit <= 0) return null
            opts.inSampleSize = 1
            while ((edge + opts.inSampleSize - 1) / opts.inSampleSize > limit) opts.inSampleSize *= 2
            opts.inJustDecodeBounds = false
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888
            return BitmapFactory.decodeFile(path, opts)
        }
    }
}
