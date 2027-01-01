package com.example.carwallpaper

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20.*
import android.opengl.GLUtils
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** 详情、壁纸窗口、过渡快照和磨砂卡片都使用相同的光照、时刻和取景。 */
internal class LakeRenderer(private val app: Context, private val compact: Boolean = false) {
    private class Pass(val id: Int) {
        val crop = glGetUniformLocation(id, "crop")
        val frame = glGetUniformLocation(id, "frame")
        val light = glGetUniformLocation(id, "light")
        val hearth = glGetUniformLocation(id, "hearth")
        val wind = glGetUniformLocation(id, "wind")
        val bird = glGetUniformLocation(id, "birdAlpha")
        val glint = glGetUniformLocation(id, "glint")
    }
    private lateinit var land: Pass
    private lateinit var water: Pass
    private val textures = IntArray(9)
    private val vertices = IntArray(1)
    private val fbo = IntArray(1)
    private val previousFbo = IntArray(1)
    private var layerWidth = 0
    private var layerHeight = 0
    private var rendered = -1L
    private var aspect = 1f
    private val lighting = LakeScene.Lighting()
    private val hearth = LakeScene.Hearth()
    private var poll = -1L
    private var override: LakeScene.Light? = null
    private var time = 0L

    private var stillIndex = -1

    // 只上传当前时段的一张图。使用原 EGL 窗口，避免 lockCanvas 后切不回动态渲染。
    fun drawStill(index: Int, width: Int, height: Int) {
        if (stillIndex != index) {
            if (stillIndex >= 0) release()
            init(index, stillOnly = true)
            stillIndex = index
        }
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, textures[index])
        drawCover(width, height)
    }

    fun init(cover: Int = -1, stillOnly: Boolean = false, showCover: ((LakeRenderer) -> Unit)? = null) {
        val sample = if (compact) 2 else 1
        try {
            val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
            quad.put(floatArrayOf(-1f,-1f, 1f,-1f, -1f,1f, 1f,1f)).position(0)
            glGenBuffers(1, vertices, 0)
            glBindBuffer(GL_ARRAY_BUFFER, vertices[0])
            glBufferData(GL_ARRAY_BUFFER, 32, quad, GL_STATIC_DRAW)
            glBindBuffer(GL_ARRAY_BUFFER, 0)
            glGenTextures(textures.size, textures, 0)
            glActiveTexture(GL_TEXTURE0)
            fun upload(i: Int) {
                val bmp = when (i) {
                    3 -> noiseBitmap()
                    in 4..6 -> LakeScene.decode(app, i - 4, sample, backdrop = true)
                    7 -> LakeBirds.atlas()
                    else -> LakeScene.decode(app, i, sample)
                }
                try {
                    if (i == 0 || i == cover) {
                        aspect = bmp.width.toFloat() / bmp.height
                        layerWidth = bmp.width
                        layerHeight = (bmp.height * .66f + .5f).toInt()
                    }
                    val wrap = if (i == 3) GL_REPEAT else GL_CLAMP_TO_EDGE
                    glBindTexture(GL_TEXTURE_2D, textures[i])
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap)
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap)
                    GLUtils.texImage2D(GL_TEXTURE_2D, 0, bmp, 0)
                } finally { bmp.recycle() }
            }
            if (cover in 0..2) {
                upload(cover)
                if (stillOnly) return
                showCover?.invoke(this)
            }
            land = link(R.raw.lake_frag)
            water = link(R.raw.lake_water)
            for (i in 0..7) if (i != cover) upload(i)
            // 主上下文只画一次上半景。合成上下文直接采样共享贴图，不跨上下文绑定 FBO。
            glBindTexture(GL_TEXTURE_2D, textures[8])
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, layerWidth, layerHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
            glBindTexture(GL_TEXTURE_2D, 0)
            glGetIntegerv(GL_FRAMEBUFFER_BINDING, previousFbo, 0)
            glGenFramebuffers(1, fbo, 0)
            glBindFramebuffer(GL_FRAMEBUFFER, fbo[0])
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures[8], 0)
            val complete = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE
            glBindFramebuffer(GL_FRAMEBUFFER, previousFbo[0])
            check(complete) { "Lake reflection framebuffer" }
        } catch (failure: Throwable) {
            release()
            throw failure
        }
    }

    // 先复用当前时段的底图上屏，再编译完整着色器、加载其余五张图层。
    fun drawCover(width: Int, height: Int) {
        val cover = link(R.raw.lake_still)
        try {
            glViewport(0, 0, width, height)
            glBindBuffer(GL_ARRAY_BUFFER, vertices[0])
            glEnableVertexAttribArray(0)
            glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, 0)
            glUniform4f(cover.frame, 0f, 0f, 1f, 1f)
            drawCropped(cover, width.toFloat() / height)
        } finally {
            glDisableVertexAttribArray(0)
            glBindBuffer(GL_ARRAY_BUFFER, 0)
            glUseProgram(0)
            glDeleteProgram(cover.id)
        }
    }

    private fun link(fragment: Int): Pass {
        val program = glCreateProgram()
        try {
            attach(program, GL_VERTEX_SHADER, R.raw.lake_vert)
            attach(program, GL_FRAGMENT_SHADER, fragment)
            glBindAttribLocation(program, 0, "position")
            glLinkProgram(program)
            val status = IntArray(1)
            glGetProgramiv(program, GL_LINK_STATUS, status, 0)
            check(status[0] != 0) { glGetProgramInfoLog(program) }
            glUseProgram(program)
            val samplers = listOf("dayImage", "duskImage", "nightImage", "noiseMap",
                "bareDay", "bareDusk", "bareNight", "scene")
            samplers.forEachIndexed { index, name ->
                glUniform1i(glGetUniformLocation(program, name), index)
            }
            return Pass(program)
        } catch (failure: Throwable) {
            glDeleteProgram(program)
            throw failure
        }
    }

    private fun attach(program: Int, kind: Int, res: Int) {
        val shader = glCreateShader(kind)
        try {
            glShaderSource(shader, app.resources.openRawResource(res).bufferedReader().use { it.readText() })
            glCompileShader(shader)
            val ok = IntArray(1)
            glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { glGetShaderInfoLog(shader) }
            glAttachShader(program, shader)
        } finally { glDeleteShader(shader) }
    }

    fun update(now: Long, preview: LakeScene.Light? = null) {
        time = SystemClock.elapsedRealtime()
        val refresh = poll < 0L || time - poll >= 500L || preview != override
        val next = if (refresh) {
            poll = time
            override = preview
            preview ?: LakeScene.current(app, now)
        } else null
        lighting.update(time, next)
        if (lighting.night > 0f) hearth.update(time)
    }

    fun draw(width: Int, height: Int, displayAspect: Float = width.toFloat() / height) {
        glDisable(GL_DEPTH_TEST)
        glDisable(GL_BLEND)
        glDisable(GL_CULL_FACE)
        glDisable(GL_SCISSOR_TEST)
        glColorMask(true, true, true, true)
        glBindBuffer(GL_ARRAY_BUFFER, vertices[0])
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, 0)
        val fresh = rendered != time
        for (i in (if (fresh) 6 else 3) downTo 0) {
            glActiveTexture(GL_TEXTURE0 + i)
            glBindTexture(GL_TEXTURE_2D, textures[i])
        }
        if (fresh) {
            glGetIntegerv(GL_FRAMEBUFFER_BINDING, previousFbo, 0)
            glBindFramebuffer(GL_FRAMEBUFFER, fbo[0])
            glViewport(0, 0, layerWidth, layerHeight)
            setup(land)
            glUniform4f(land.crop, 0f, 0f, 1f, .66f)
            glUniform1f(land.glint, 0f)
            glUniform1f(land.bird, -1f)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
            drawGlints()
            drawBirds()
            glBindTexture(GL_TEXTURE_2D, textures[0])
            glBindFramebuffer(GL_FRAMEBUFFER, previousFbo[0])
            rendered = time
        }
        glViewport(0, 0, width, height)
        glActiveTexture(GL_TEXTURE7)
        glBindTexture(GL_TEXTURE_2D, textures[8])
        glActiveTexture(GL_TEXTURE0)
        setup(water)
        drawCropped(water, displayAspect)
        glDisableVertexAttribArray(0)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
    }

    private fun drawCropped(pass: Pass, displayAspect: Float) {
        val sx = (displayAspect / aspect).coerceAtMost(1f)
        val sy = (aspect / displayAspect).coerceAtMost(1f)
        val left = .65f * (1f - sx)
        val top = .30f * (1f - sy)
        glUniform4f(pass.crop, left, top, sx, sy)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun setup(pass: Pass) {
        glUseProgram(pass.id)
        glUniform4f(pass.frame, 0f, 0f, 1f, 1f)
        val dusk = (1f - lighting.day - lighting.night).coerceAtLeast(0f)
        glUniform3f(pass.light, lighting.day, dusk, lighting.night)
        glUniform3f(pass.hearth, hearth.flame, hearth.drift, hearth.warmth)
        // 整数周期、无缝纹理。长时间运行不会因为 float 精度而抖动或突然重置。
        glUniform4f(pass.wind, time % 384000L / 384000f, time % 256000L / 256000f,
            time % 192000L / 192000f, (time % 19000L * (2 * PI / 19000)).toFloat())
    }

    // 从夜景原画取星点中心。每颗独立起落，大部分时间只保留底层星光。
    private val stars = intArrayOf(
        43,85, 85,144, 130,42, 170,108, 218,74, 203,158, 354,80, 496,173,
        559,37, 524,93, 672,29, 600,117, 799,127, 813,123, 919,85, 1064,40,
        1050,102, 1168,29, 1263,47, 1200,95, 1394,96, 1454,52, 1421,69, 1546,60, 1634,63
    )

    private fun drawGlints() {
        if (lighting.night < .01f) return
        glEnable(GL_BLEND)
        glBlendFuncSeparate(GL_ONE, GL_ONE, GL_ZERO, GL_ONE)
        glUniform4f(land.crop, 0f, 0f, 1f, 1f)
        for (i in 0 until stars.size / 2) {
            val beat = (time + i * 3847L) % (8300L + (i * 1987L % 7200L))
            if (beat >= 1600L) continue
            val pulse = sin(PI * beat / 1600.0).toFloat()
            val radius = 4f + pulse * 5f
            glUniform1f(land.glint, lighting.night * pulse * pulse * (.52f + (i % 4) * .09f))
            // 星点标注来自原始底图，兼容模式的半尺寸纹理仍使用同一组归一化坐标。
            val w = if (compact) 1672 else layerWidth
            val h = if (compact) 621 else layerHeight
            glUniform4f(land.frame, (stars[2*i] + .5f) * 2 / w - 1,
                1 - (stars[2*i+1] + .5f) * 2 / h, radius * 2 / w, radius * 2 / h)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        }
        glUniform1f(land.glint, 0f)
        glDisable(GL_BLEND)
    }

    private fun drawBirds() {
        val visibility = LakeBirds.visibility(lighting.day, lighting.night)
        glEnable(GL_BLEND)
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE)
        glBindTexture(GL_TEXTURE_2D, textures[7])
        for (b in LakeBirds.flights) {
            val t = ((time + b.offset * 1000L) % (b.period * 1000L)) / 1000f
            if (t > b.crossing) continue
            val x = .5f + b.direction * 1.10f * (t / b.crossing - .5f)
            val y = b.height + .024f * sin(.39f * t) + .006f * sin(1.21f * t)
            val span = b.span * (1f + .14f * sin(.24f * t))
            val index = LakeBirds.frame(t, b)
            glUniform4f(land.frame, x * 2 - 1, 1 - y * 2 / .66f, span, span * aspect / .66f)
            glUniform4f(land.crop, (index % LakeBirds.COLS).toFloat() / LakeBirds.COLS,
                (index / LakeBirds.COLS).toFloat() / LakeBirds.ROWS, 1f / LakeBirds.COLS, 1f / LakeBirds.ROWS)
            glUniform1f(land.bird, b.opacity * visibility)
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        }
        glDisable(GL_BLEND)
    }

    fun release() {
        glDeleteTextures(textures.size, textures, 0)
        glDeleteBuffers(1, vertices, 0)
        glDeleteFramebuffers(1, fbo, 0)
        if (::land.isInitialized) glDeleteProgram(land.id)
        if (::water.isInitialized) glDeleteProgram(water.id)
        fbo[0] = 0
        textures.fill(0)
        vertices[0] = 0
    }

    /** 红通道是四层周期噪声构成的云，绿通道为短波。只在创建 GL 资源时生成。 */
    private fun noiseBitmap(): Bitmap {
        val size = 256
        val random = Random(27182)
        val density = FloatArray(size * size)
        for (n in intArrayOf(8, 16, 32, 64, 128)) {
            val field = FloatArray(n * n) { random.nextFloat() - .5f }
            val stride = size / n
            fun blend(index: Int): Float {
                val v = (index % stride).toFloat() / stride
                return v * v * (3 - 2 * v)
            }
            val strength = when (n) { 8 -> .55f; 16 -> .34f; 32 -> .24f; 64 -> .16f; else -> .09f }
            for (y in 0 until size) {
                val row = (y / stride) * n
                val row2 = (row + n) % field.size
                val fy = blend(y)
                for (x in 0 until size) {
                    val col = x / stride
                    val col2 = (col + 1) % n
                    val fx = blend(x)
                    val a = (1 - fx) * field[row + col] + fx * field[row + col2]
                    val b = (1 - fx) * field[row2 + col] + fx * field[row2 + col2]
                    density[y * size + x] += strength * (a + (b - a) * fy)
                }
            }
        }
        val data = IntArray(size * size) { i ->
            val value = (128 + 255 * density[i]).toInt().coerceIn(0, 255)
            -0x1000000 or (value shl 16) or (random.nextInt(256) shl 8)
        }
        return Bitmap.createBitmap(data, size, size, Bitmap.Config.ARGB_8888)
    }
}
