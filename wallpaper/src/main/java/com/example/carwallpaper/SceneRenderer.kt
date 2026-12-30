package com.example.carwallpaper

import android.opengl.GLES30 as GL
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** All GL resources live on the wallpaper or preview EGL thread, never in a global cache. */
internal class SceneRenderer {
    private data class Tex(val id: Int, val w: Int, val h: Int)
    private data class Sprite(
        val model: SceneGraph.Layer, val frames: List<Tex>, val water: Tex?, val wind: Tex?,
        val halfW: Float, val halfH: Float, val c: Float, val s: Float
    )
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f,-1f,1f,-1f,-1f,1f,1f,1f)); position(0)
    }
    private var program = 0
    private val textures = mutableMapOf<String,Tex>()
    private val sprites = mutableListOf<Sprite>()
    private val particles = SceneParticles()
    private var anchorX = .5f
    private var anchorY = .5f
    private var alignScale = 1f
    private var tiltX = 0f
    private var tiltY = 0f
    private var pressure = 1f
    private var lastAudio = 0L
    private val zone = java.util.TimeZone.getDefault()
    private var canvasW = 0f
    private var canvasH = 0f
    private var clear = floatArrayOf(0f,0f,0f)
    private var start = 0L
    private var night = Float.NaN
    private var hour = Float.NaN
    private var energy = 0f
    private var touched = -10000L
    private var tx = 0f
    private var ty = 0f
    private var properties = JSONObject()
    private var vertex = 0
    private var placement = 0
    private var rotation = 0
    private var viewport = 0
    private var tint = 0
    private var dynamic = 0
    private var motion = 0
    private var contact = 0
    private var scroll = 0
    private var maxTexture = 0
    private var resident = 0
    val ready get() = program != 0 && sprites.isNotEmpty()

    private fun link() {
        fun compile(type: Int, code: String) {
            val id = GL.glCreateShader(type)
            check(id != 0)
            try {
                GL.glShaderSource(id, code)
                GL.glCompileShader(id)
                val result = IntArray(1)
                GL.glGetShaderiv(id, GL.GL_COMPILE_STATUS, result, 0)
                check(result[0] == 1) { GL.glGetShaderInfoLog(id) }
                GL.glAttachShader(program,id)
            } finally { GL.glDeleteShader(id) }
        }
        program = GL.glCreateProgram()
        check(program != 0)
        compile(GL.GL_VERTEX_SHADER,SceneShaders.VERTEX)
        compile(GL.GL_FRAGMENT_SHADER,SceneShaders.FRAGMENT)
        GL.glLinkProgram(program)
        val status = IntArray(1)
        GL.glGetProgramiv(program,GL.GL_LINK_STATUS,status,0)
        check(status[0] == 1) { GL.glGetProgramInfoLog(program) }
        GL.glGetIntegerv(GL.GL_MAX_TEXTURE_SIZE,status,0)
        maxTexture = status[0]
        fun loc(name: String) = GL.glGetUniformLocation(program,name)
        vertex = GL.glGetAttribLocation(program,"vertex")
        placement = loc("placement")
        rotation = loc("rotation")
        viewport = loc("viewport")
        tint = loc("tint")
        dynamic = loc("dynamic")
        motion = loc("motion")
        contact = loc("contact")
        scroll = loc("scroll")
        GL.glUseProgram(program)
        listOf("imageA","imageB","surfaceMask","branchMask").forEachIndexed { i,k -> GL.glUniform1i(loc(k),i) }
        GL.glUseProgram(0)
    }

    private fun upload(texture: SceneTexture): Tex {
        val w = texture.width
        val h = texture.height
        require(w <= maxTexture && h <= maxTexture)
        val bytes = texture.data
        require(resident + bytes.size <= 96 * 1024 * 1024)
        val ids = IntArray(1)
        GL.glGenTextures(1,ids,0)
        check(ids[0] != 0)
        val target = GL.GL_TEXTURE_2D
        try {
            GL.glBindTexture(target,ids[0])
            GL.glTexParameteri(target,GL.GL_TEXTURE_MAG_FILTER,GL.GL_LINEAR)
            GL.glTexParameteri(target,GL.GL_TEXTURE_MIN_FILTER,GL.GL_LINEAR)
            GL.glTexParameteri(target,GL.GL_TEXTURE_WRAP_S,GL.GL_CLAMP_TO_EDGE)
            GL.glTexParameteri(target,GL.GL_TEXTURE_WRAP_T,GL.GL_CLAMP_TO_EDGE)
            GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT,1)
            val buf = ByteBuffer.wrap(bytes)
            if (texture.format == 5) {
                GL.glCompressedTexImage2D(target,0,GL.GL_COMPRESSED_RGBA8_ETC2_EAC,w,h,0,bytes.size,buf)
            } else {
                val external = when(texture.format) { 9 -> GL.GL_RED; 8 -> GL.GL_RG; else -> GL.GL_RGBA }
                val internal = when(texture.format) { 9 -> GL.GL_R8; 8 -> GL.GL_RG8; else -> GL.GL_RGBA8 }
                GL.glTexImage2D(target,0,internal,w,h,0,external,GL.GL_UNSIGNED_BYTE,buf)
            }
            val error = GL.glGetError()
            check(error == GL.GL_NO_ERROR) { "纹理上传失败 ($error)" }
            val result = Tex(ids[0],texture.contentWidth,texture.contentHeight)
            resident += bytes.size
            ids[0] = 0
            return result
        } finally {
            GL.glPixelStorei(GL.GL_UNPACK_ALIGNMENT,4)
            GL.glBindTexture(target,0)
            if (ids[0] != 0) GL.glDeleteTextures(1,ids,0)
        }
    }

    fun load(file: File) {
        release()
        try {
            GL.glActiveTexture(GL.GL_TEXTURE0)
            for (i in 0..7) if (GL.glGetError() == GL.GL_NO_ERROR) break
            link()
            SceneArchive(file).use { pack ->
                val plan = SceneGraph.read(pack)
                val props = pack.properties()
                val keys = props.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = props.optJSONObject(key)?.opt("value")
                    if (value is Number || value is Boolean) properties.put(key,value)
                }
                canvasW = plan.width
                canvasH = plan.height
                clear = plan.clear
                val skipped = mutableSetOf<String>()
                fun get(name: String?): Tex? {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    if (name == null || name in skipped) return null
                    textures[name]?.let { return it }
                    if (resident >= 96 * 1024 * 1024) return null
                    return try {
                        val raw = requireNotNull(pack.bytes(name,32 * 1024 * 1024))
                        upload(SceneTexture.decode(raw)).also { textures[name] = it }
                    } catch (cancel: InterruptedException) {
                        throw cancel
                    } catch (ex: Exception) {
                        skipped += name
                        android.util.Log.w("ShanyeScene","Unsupported texture: " + ex.javaClass.simpleName)
                        null
                    }
                }
                particles.load(plan.emitters,canvasW,canvasH)
                for (item in plan.layers) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val image = get(item.texture) ?: continue
                    val w = (item.fixedSize?.get(0) ?: image.w.toFloat()) * item.sx * .5f
                    val h = (item.fixedSize?.get(1) ?: image.h.toFloat()) * item.sy * .5f
                    val frames = listOf(image) + item.variants.mapNotNull { get(it) }
                    sprites += Sprite(item,frames,get(item.water),get(item.wind),w,h,cos(item.angle),sin(item.angle))
                }
            }
            require(ready) { "本机未能解码场景中的图层" }
            start = SystemClock.uptimeMillis()
            android.util.Log.i("ShanyeScene","layers="+sprites.size+" textures="+textures.size+" gpuKiB="+resident/1024)
        } catch (e: Throwable) {
            release()
            throw e
        }
    }

    fun properties(json: String) {
        val p = runCatching { JSONObject(json) }.getOrNull() ?: return
        val keys = p.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = p.optJSONObject(key)?.opt("value") ?: p.opt(key) ?: continue
            val f = value.toString().toFloatOrNull()
            if (f != null && f.isFinite() && key == "car_night") night = f.coerceIn(0f,1f)
            else if (f != null && f.isFinite() && key == "car_time_of_day") hour = f.coerceIn(0f,1f) * 24f
            else properties.put(key,value)
        }
    }

    fun alignment(x: Float, y: Float, scale: Float) {
        anchorX = x.coerceIn(0f,1f)
        anchorY = y.coerceIn(0f,1f)
        alignScale = scale.coerceIn(1f,3f)
    }
    fun gravity(x: Float, y: Float) {
        tiltX = x.coerceIn(-1f,1f)
        tiltY = y.coerceIn(-1f,1f)
    }
    fun audio(samples: FloatArray) {
        lastAudio = SystemClock.uptimeMillis()
        var bass = 0f
        for (i in 0 until minOf(12,samples.size)) if (samples[i].isFinite()) bass = max(bass,samples[i])
        energy = energy * .6f + bass.coerceIn(0f,1f) * .4f
    }

    fun touch(down: Boolean, x: Float, y: Float, force: Float) {
        pressure = force.coerceIn(.15f,1.25f)
        if (down) {
            touched = SystemClock.uptimeMillis()
            tx = x
            ty = y
        }
    }

    private fun bind(unit: Int, id: Int) {
        GL.glActiveTexture(GL.GL_TEXTURE0 + unit)
        GL.glBindTexture(GL.GL_TEXTURE_2D,id)
    }

    fun draw(width: Int, height: Int) {
        if (!ready || width < 1 || height < 1) return
        val now = SystemClock.uptimeMillis()
        val t = (now - start) / 1000f
        val ms = System.currentTimeMillis()
        val local = (ms + zone.getOffset(ms)) % 86400000L
        if (now - lastAudio > 200) energy = 0f
        val time = if (hour.isFinite()) hour % 24f else if (night.isFinite()) 12f+night*11f else local/3600000f
        val darkness = if (night.isFinite()) night else max(((7f-time)/2f),((time-17f)/2f)).coerceIn(0f,1f)
        val age = (now - touched) / 1000f
        val touch = (1f - age / 1.4f).coerceIn(0f,1f) * pressure
        val zoom = max(width/canvasW,height/canvasH)*alignScale
        val adjustX = (.5f-anchorX)*(canvasW-width/zoom)
        val adjustY = (anchorY-.5f)*(canvasH-height/zoom)
        val px = (tx - width*.5f) / zoom
        val py = (ty - height*.5f) / zoom
        GL.glDisable(GL.GL_DEPTH_TEST)
        GL.glDisable(GL.GL_CULL_FACE)
        GL.glDisable(GL.GL_SCISSOR_TEST)
        GL.glClearColor(clear[0],clear[1],clear[2],1f)
        GL.glClear(GL.GL_COLOR_BUFFER_BIT)
        GL.glEnable(GL.GL_BLEND)
        GL.glBlendEquation(GL.GL_FUNC_ADD)
        GL.glUseProgram(program)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER,0)
        GL.glEnableVertexAttribArray(vertex)
        GL.glVertexAttribPointer(vertex,2,GL.GL_FLOAT,false,0,quad)
        GL.glUniform2f(viewport, 2f*zoom/width,2f*zoom/height)
        for (index in sprites.indices) {
            val sprite = sprites[index]
            val layer = sprite.model
            if (layer.visibleKey.isNotEmpty() && !properties.optBoolean(layer.visibleKey,true)) continue
            val alpha = if (layer.alphaKey.isEmpty()) layer.alpha else
                properties.optDouble(layer.alphaKey,layer.alpha.toDouble()).toFloat().coerceIn(0f,1f)
            val opacity = if (layer.night) darkness else alpha
            if (opacity < .001f) continue
            val frames = sprite.frames
            val slots = layer.slots
            val first: Tex
            val second: Tex
            val amount: Float
            if (slots.isNotEmpty() && frames.size == layer.variants.size+1) {
                var at = slots.indexOfLast { it.time <= time }
                if (at == -1) at = slots.lastIndex
                val slot = slots[at]
                first = frames[slots[if (at == 0) slots.lastIndex else at-1].index]
                second = frames[slot.index]
                val a = ((time-slot.time+24f)%24f / slot.duration).coerceIn(0f,1f)
                amount = a*a*(3f-2f*a)
            } else {
                val stage = when (frames.size) {
                    1 -> 0f
                    2 -> darkness
                    else -> if (night.isFinite()) darkness * 2f else (abs(time - 12f) - 4f).coerceIn(0f,2f)
                }
                val base = stage.toInt().coerceIn(0,frames.lastIndex)
                amount = stage - base
                first = frames[base]
                second = frames[minOf(base+1,frames.lastIndex)]
            }
            bind(0,first.id)
            bind(1,second.id)
            bind(2,sprite.water?.id ?: first.id)
            bind(3,sprite.wind?.id ?: first.id)
            val mx = .012f * (layer.parallax + index * .015f)
            val x = layer.x - canvasW*.5f + adjustX + mx*(px*touch + tiltX*canvasW + 15f*sin(t*.38f))
            val y = layer.y - canvasH*.5f + adjustY - mx*(py*touch + tiltY*canvasH + 10f*cos(t*.44f))
            GL.glUniform4f(placement,x,y,sprite.halfW,sprite.halfH)
            if (layer.hand == 0) {
                GL.glUniform4f(rotation,sprite.c,-sprite.s,sprite.s,sprite.c)
            } else {
                val period = when(layer.hand) { 1 -> 43200000L; 2 -> 3600000L; else -> 60000L }
                val a = layer.angle - ((local % period) * 2.0 * Math.PI / period).toFloat()
                GL.glUniform4f(rotation,cos(a),-sin(a),sin(a),cos(a))
            }
            GL.glUniform4f(tint,layer.tint[0],layer.tint[1],layer.tint[2],opacity)
            GL.glUniform4f(dynamic,t,amount,energy,if (layer.blend == 31) 1f else 0f)
            GL.glUniform4f(motion,if (sprite.water!=null) layer.wave else 0f,if (sprite.wind!=null) 1f else 0f,
                if (layer.motion && sprite.water==null && sprite.wind==null) 1f else 0f,if (layer.glow) 1f else 0f)
            GL.glUniform4f(contact,.5f+(px-x)/max(1f,sprite.halfW*2f),.5f+(py+y)/max(1f,sprite.halfH*2f),age,touch)
            GL.glUniform2f(scroll,layer.scrollX,layer.scrollY)
            GL.glBlendFuncSeparate(if (layer.blend == 31) GL.GL_ONE else GL.GL_SRC_ALPHA,when (layer.blend) {
                -1 -> GL.GL_ONE
                31 -> GL.GL_ONE_MINUS_SRC_COLOR
                else -> GL.GL_ONE_MINUS_SRC_ALPHA
            },GL.GL_ONE,GL.GL_ONE_MINUS_SRC_ALPHA)
            GL.glDrawArrays(GL.GL_TRIANGLE_STRIP,0,4)
        }
        for (i in 3 downTo 0) bind(i,0)
        GL.glDisableVertexAttribArray(vertex)
        particles.draw(t,energy,zoom,width,height)
        GL.glDisable(GL.GL_BLEND)
        GL.glUseProgram(0)
    }

    fun release() {
        for (tex in textures.values) GL.glDeleteTextures(1,intArrayOf(tex.id),0)
        if (program != 0) GL.glDeleteProgram(program)
        program = 0
        particles.release()
        textures.clear()
        sprites.clear()
        resident = 0
        energy = 0f
        touched = -10000L
        properties = JSONObject()
        hour = Float.NaN
        night = Float.NaN
    }
}
