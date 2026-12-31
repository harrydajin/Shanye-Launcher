package com.shanye.scene

import android.opengl.GLES30 as GL
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** All GL resources live on the wallpaper or preview EGL thread, never in a global cache. */
class SceneRenderer(
    private val uptime: () -> Long = { SystemClock.uptimeMillis() },
    private val wallTime: () -> Long = { System.currentTimeMillis() },
    private val particleSeed: Int = 0
) {
    private data class Tex(val id: Int, val w: Int, val h: Int, val grid: SpriteGrid? = null)
    private data class Sprite(
        val model: SceneGraph.Layer, val frames: List<Tex>, val steps: List<EffectPipeline.Step>,
        val halfW: Float, val halfH: Float, val label: LabelTexture?
    )
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f,-1f,1f,-1f,-1f,1f,1f,1f)); position(0)
    }
    private val pipeline = EffectPipeline(quad)
    private var hasEffects = false
    internal var skippedEffects = 0
        private set
    internal val effectPixels get() = pipeline.fragments
    internal val effectPasses get() = pipeline.passes
    private var mesh: MeshPass? = null
    internal val bufferBytes get() = pipeline.bytes + (mesh?.bytes ?: 0)
    internal val textureBytes get() = resident
    internal val layerCount get() = sprites.size
    private var program = 0
    private val textures = mutableMapOf<String,Tex>()
    private val sprites = mutableListOf<Sprite>()
    private val particles = SceneParticles()
    private val spectrum = SpectrumBars()
    private val offsets = mutableMapOf<Int,Pair<Float,Float>>()
    private var held = false
    private var pressed = false
    private var dragging = -1
    private var grabX = 0f
    private var grabY = 0f
    private var mediaSide = 0
    private var overlay: SceneMedia? = null
    private var track: SceneTrack? = null
    private var mediaAllowed = false
    val wantsMedia get() = mediaSide != 0 && mediaAllowed
    var usesTilt = false
        private set

    fun media(value: SceneTrack?) {
        track = value?.takeIf { wantsMedia && it.title.isNotBlank() }
    }

    var controls: List<SceneControl> = emptyList()
        private set
    private val originalValues = HashMap<String,Any>()
    internal val visibleEmitters get() = particles.visibleBatches
    internal val barsDrawn get() = spectrum.drawn
    private var anchorX = .5f
    private var anchorY = .5f
    private var alignScale = 1f
    private var tiltX = 0f
    private var tiltY = 0f
    private var pressure = 1f
    private var lastAudio = 0L
    private val zone = java.util.TimeZone.getDefault()
    private val clockZone = zone.toZoneId()
    internal var labelsDrawn = 0
        private set
    private var canvasW = 0f
    private var canvasH = 0f
    private var clear = floatArrayOf(0f,0f,0f)
    private var start = 0L
    private var night = Float.NaN
    private var hour = Float.NaN
    private val ripples = RippleTrail()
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
    private var pixelStep = 0
    private var tileUV = 0
    private var maxTexture = 0
    private var resident = 0
    val ready get() = program != 0 && (sprites.isNotEmpty() || mesh != null)

    private fun link() {
        program = SceneProgram.link(SceneShaders.VERTEX,SceneShaders.FRAGMENT)
        val status = IntArray(1)
        GL.glGetIntegerv(GL.GL_MAX_TEXTURE_SIZE,status,0)
        maxTexture = status[0]
        fun loc(name: String) = GL.glGetUniformLocation(program,name)
        vertex = GL.glGetAttribLocation(program,"vertex")
        placement = loc("placement")
        rotation = loc("rotation")
        viewport = loc("viewport")
        tint = loc("tint")
        dynamic = loc("dynamic")
        tileUV = loc("tileUV")
        pixelStep = loc("pixelStep")
        GL.glUseProgram(program)
        listOf("imageA","imageB").forEachIndexed { i,k -> GL.glUniform1i(loc(k),i) }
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
                val fonts = SceneFonts(pack)
                val props = pack.properties()
                val keys = props.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = props.optJSONObject(key)?.opt("value")
                    if (value is Number || value is Boolean ||
                        value is String && value.length <= 48 && props.optJSONObject(key)?.optString("type") == "combo")
                        properties.put(key,value)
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
                        if (name == SceneGraph.CLOUD_BASE) return upload(
                            SceneTexture(0,1,1,1,1,ByteArray(4))).also { textures[name] = it }
                        val raw = requireNotNull(pack.bytes(name,32 * 1024 * 1024))
                        val decoded = SceneTexture.decode(raw)
                        val grid = if (raw[22].toInt() and 4 != 0)
                            SpriteGrid.resolve(name,raw,decoded.width,decoded.height) else SpriteGrid.SINGLE
                        upload(decoded).copy(grid = grid).also { textures[name] = it }
                    } catch (cancel: InterruptedException) {
                        throw cancel
                    } catch (ex: Exception) {
                        skipped += name
                        android.util.Log.w("ShanyeScene","Unsupported texture: " + ex.javaClass.simpleName)
                        null
                    }
                }
                skippedEffects = plan.skippedEffects
                plan.mesh?.let { geometry ->
                    mesh = MeshPass(geometry) { name -> get(name)?.id ?: 0 }
                }
                var lights = false
                // Prioritize actual layer content over optional variants and masks in a tight budget.
                for (item in plan.layers) if (item.texture.isNotEmpty() && item.gates.all { it.matches(properties) }) get(item.texture)
                for (item in plan.layers) if (item.texture.isNotEmpty() && item.gates.any { !it.matches(properties) }) get(item.texture)
                for (item in plan.layers) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val image = if (item.texture.isEmpty()) Tex(0,0,0) else textures[item.texture] ?: continue
                    val w = (item.fixedSize?.get(0) ?: image.w.toFloat()) * item.sx * .5f
                    val h = (item.fixedSize?.get(1) ?: image.h.toFloat()) * item.sy * .5f
                    val frames = listOf(image) + item.variants.map { get(it) ?: image }
                    val ops = item.effects.mapNotNull { effect ->
                        val mask = get(effect.mask)
                        if (mask == null && effect.mask != null) {
                            skippedEffects++
                            return@mapNotNull null
                        }
                        if (effect.kind == SceneEffect.Kind.RAYS || effect.kind == SceneEffect.Kind.BLOOM) lights = true
                        EffectPipeline.Step(effect,mask?.id ?: 0,get(effect.auxiliaryMap)?.id ?: 0)
                    }
                    // The base compositor handles a lone timed blend without an extra render target.
                    val steps = if (ops.singleOrNull()?.effect?.kind == SceneEffect.Kind.MIX) emptyList() else ops
                    if (item.postProcess && (steps.isEmpty() || sprites.isEmpty() && mesh == null)) continue
                    if (steps.isNotEmpty()) hasEffects = true
                    val label = if (item.label != null) {
                        if (resident + LabelTexture.STORAGE > 96*1024*1024) continue
                        resident += LabelTexture.STORAGE
                        LabelTexture(item.label,fonts.face(item.label.font))
                    } else null
                    sprites += Sprite(item,frames,steps,w,h,label)
                }
                particles.load(plan.emitters,canvasW,canvasH,particleSeed) { name ->
                    get(name)?.let { it.id to it.grid }
                }
                if (hasEffects) pipeline.prepare(lights)
                if (sprites.any { it.model.bars != null }) {
                    try { spectrum.prepare() }
                    catch (error: IllegalStateException) {
                        android.util.Log.w("ShanyeScene","Spectrum shader unavailable",error)
                    }
                }
                controls = SceneControl.collect(sprites.map { it.model.copy(effects=it.steps.map { step -> step.effect }) },
                    particles.activeEmitters,props)
                // Mobile exports may omit the entire song/title hierarchy. Keep the optional
                // native widget available on those exports without altering the default picture.
                mediaSide = if (plan.mediaSide == 0) -1 else plan.mediaSide
                controls = controls.filterNot { it.key == "@media" } +
                    SceneControl("@media","正在播放信息",SceneControl.Kind.SWITCH,0,0,1)
                usesTilt = mesh != null || sprites.any { it.model.parallax != 0f || it.steps.any { s -> s.effect.kind == SceneEffect.Kind.DEPTH } }
                for (control in controls) properties.opt(control.key)?.let { originalValues[control.key] = it }
            }
            require(ready) { "本机未能解码场景中的图层" }
            start = uptime()
            android.util.Log.i("ShanyeScene","layers="+sprites.size+" textures="+textures.size+" gpuKiB="+resident/1024+" skippedFx="+skippedEffects)
        } catch (e: Throwable) {
            release()
            throw e
        }
    }

    /** Called only from the EGL thread. Missing overrides restore the exact authored value. */
    fun applyControls(values: Map<String,Int>) {
        // Only the explicit user preference can enable media, never a package-supplied property.
        mediaAllowed = values["@media"] == 1
        if (!mediaAllowed) track = null
        for (control in controls) {
            val step = values[control.key]
            if (step != null) control.put(properties,step)
            else if (control.key in originalValues) properties.put(control.key,originalValues[control.key])
            else properties.remove(control.key)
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
        lastAudio = uptime()
        spectrum.audio(samples)
    }

    fun touch(down: Boolean, x: Float, y: Float, force: Float) {
        if (!x.isFinite() || !y.isFinite() || !force.isFinite()) return
        pressure = force.coerceIn(.15f,1.25f)
        if (!down) {
            held = false
            dragging = -1
            pressed = false
            return
        }
        if (!held) pressed = true
        held = true
        touched = uptime()
        ripples.push(touched,x,y,pressure)
        tx = x
        ty = y
    }

    private fun alignedEdge(v: Float) = abs(v-kotlin.math.round(v)) < .01f

    private fun bind(unit: Int, id: Int) {
        GL.glActiveTexture(GL.GL_TEXTURE0 + unit)
        GL.glBindTexture(GL.GL_TEXTURE_2D,id)
    }

    fun draw(width: Int, height: Int) {
        if (!ready || width < 1 || height < 1) return
        val now = uptime()
        val t = (now - start) / 1000f
        val ms = wallTime()
        val local = (ms + zone.getOffset(ms)) % 86400000L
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
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER,0)
        mesh?.draw(width,height,t,tiltX+px*touch/canvasW,tiltY-py*touch/canvasH,properties)
        labelsDrawn = 0
        spectrum.begin()
        val useEffects = hasEffects && pipeline.begin(width,height,maxTexture)
        var needProgram = true
        particles.begin(spectrum,now-lastAudio in 0L..200L)
        for (index in sprites.indices) {
            val sprite = sprites[index]
            val layer = sprite.model
            // A foreground sprite or reflection must see only particles below it in the scene.
            if (particles.hasBefore(layer.order)) {
                if (!needProgram) GL.glDisableVertexAttribArray(vertex)
                needProgram = true
                particles.drawBefore(layer.order,t,zoom,width,height,adjustX,adjustY,time,properties)
            }
            if (layer.postProcess && !useEffects) continue
            if (layer.gates.any { !it.matches(properties) }) continue
            if (layer.parentKeys.any { !properties.optBoolean(it,true) }) continue
            if (layer.visibleKey.isNotEmpty() && !properties.optBoolean(layer.visibleKey,true)) continue
            val alpha = if (layer.alphaKey.isEmpty()) layer.alpha else
                properties.optDouble(layer.alphaKey,layer.alpha.toDouble()).toFloat().coerceIn(0f,1f)
            val opacity = layer.parentAlpha * when {
                layer.alphaWindow != null -> if (layer.alphaWindow.active(time)) 0f else alpha
                layer.night -> darkness
                else -> alpha
            }
            if (opacity < .001f) continue
            val frames = sprite.frames
            val slots = layer.slots
            val first: Tex
            val second: Tex
            val amount: Float
            if (slots.isNotEmpty() && frames.size == layer.variants.size+1) {
                val transition = SceneGraph.transition(slots,time)
                first = frames[transition.from]
                second = frames[transition.to]
                amount = transition.weight
            } else {
                val stage = when (frames.size) {
                    1 -> 0f
                    2 -> darkness
                    else -> if (!hour.isFinite() && night.isFinite()) darkness * 2f
                        else SceneGraph.daylightStage(time)
                }
                val base = stage.toInt().coerceIn(0,frames.lastIndex)
                amount = stage - base
                first = frames[base]
                second = frames[minOf(base+1,frames.lastIndex)]
            }
            val mx = .012f * layer.parallax
            var x = layer.x - canvasW*.5f + adjustX + mx*(px*touch + tiltX*canvasW)
            var y = layer.y - canvasH*.5f + adjustY - mx*(py*touch + tiltY*canvasH)
            if (layer.draggable && sprite.label != null) {
                val dx = offsets[index]?.first ?: 0f
                val dy = offsets[index]?.second ?: 0f
                val halfX = width*.5f/zoom
                val halfY = height*.5f/zoom
                val boxX = minOf(halfX*.94f,abs(sprite.label.width*layer.sx)*.5f)
                val boxY = minOf(halfY*.94f,max(20f/zoom,abs(sprite.label.height*layer.sy)*.5f))
                if (pressed && abs(px-x-dx) <= boxX && abs(-py-y-dy) <= boxY) {
                    dragging = index
                    grabX = px-x-dx
                    grabY = -py-y-dy
                }
                if (held && dragging == index) {
                    val targetX = (px-grabX).coerceIn(boxX-halfX,halfX-boxX)
                    val targetY = (-py-grabY).coerceIn(boxY-halfY,halfY-boxY)
                    offsets[index] = (targetX-x) to (targetY-y)
                    x = targetX
                    y = targetY
                } else {
                    x += dx
                    y += dy
                }
            }
            if (layer.bars != null) {
                if (now-lastAudio in 0L..200L) {
                    if (!needProgram) GL.glDisableVertexAttribArray(vertex)
                    needProgram = true
                    spectrum.draw(layer.bars,properties,layer.transform,x,y,sprite.halfW,sprite.halfH,
                        2f*zoom/width,2f*zoom/height,opacity)
                }
                continue
            }
            val label = sprite.label
            if (label != null) {
                label.refresh(ms,clockZone)
                if (label.texture == 0) continue
                labelsDrawn++
            }
            val m = layer.transform
            var a = m.a
            var b = m.b
            var c = m.c
            var d = m.d
            if (layer.hand != 0) {
                val period = when(layer.hand) { 1 -> 43200000L; 2 -> 3600000L; else -> 60000L }
                val angle = -((local % period) * 2.0 * Math.PI / period).toFloat()
                val co = cos(angle)
                val si = sin(angle)
                a = m.a*co + m.b*si
                b = m.b*co - m.a*si
                c = m.c*co + m.d*si
                d = m.d*co - m.c*si
            }
            val det = a*d-b*c
            if (!layer.postProcess && (abs(det) < 1e-6f || sprite.halfW == 0f || sprite.halfH == 0f)) continue
            val u = if (layer.postProcess) tx / width else .5f + ((px-x)*d+(py+y)*b)/(2f*det*sprite.halfW)
            val v = if (layer.postProcess) ty / height else .5f + ((py+y)*a+(px-x)*c)/(2f*det*sprite.halfH)
            val processed = useEffects && sprite.steps.isNotEmpty()
            // Preserve fine wires and edges by shading exactly at their final centers.
            // Only 1:1 unrotated geometry qualifies. Fractional layers keep supersampling.
            val op = sprite.steps.singleOrNull()?.effect?.kind
            val alignedLayer = processed && !layer.postProcess && width >= 960 &&
                (op == SceneEffect.Kind.RIPPLE || op == SceneEffect.Kind.FLOW || op == SceneEffect.Kind.FOLIAGE) &&
                b == 0f && c == 0f && abs(2f*abs(a*sprite.halfW)*zoom-width) < .01f &&
                abs(x*zoom) < .01f && alignedEdge(height*.5f+(y-d*sprite.halfH)*zoom) &&
                alignedEdge(height*.5f+(y+d*sprite.halfH)*zoom)
            val nativeReflection = width >= 960 && layer.postProcess &&
                sprite.steps.firstOrNull()?.effect?.kind == SceneEffect.Kind.REFLECT
            val image = if (processed) {
                if (!needProgram) GL.glDisableVertexAttribArray(vertex)
                needProgram = true
                val tileWidth = if (layer.postProcess) width else ceil(2f*abs(sprite.halfW)*zoom*hypot(a,c)).toInt()
                val tileHeight = if (layer.postProcess) height else ceil(2f*abs(sprite.halfH)*zoom*hypot(b,d)).toInt()
                if (touch > 0f && sprite.steps.any { it.effect.kind == SceneEffect.Kind.TOUCH }) {
                    if (layer.postProcess) {
                        ripples.project(now,u,v,1f/width,0f,0f,1f/height)
                    } else {
                        val dx = 1f/(2f*det*sprite.halfW*zoom)
                        val dy = 1f/(2f*det*sprite.halfH*zoom)
                        ripples.project(now,u,v,d*dx,b*dx,c*dy,a*dy)
                    }
                }
                pipeline.compose(sprite.steps,properties,first.id,second.id,amount,t,time,u,v,age,touch,tiltX,tiltY,
                    if (alignedLayer) width else tileWidth,
                    if (alignedLayer) kotlin.math.round(2f*abs(d*sprite.halfH)*zoom).toInt() else tileHeight,
                    ripples.projected,spectrum,now-lastAudio in 0L..200L,alignedLayer || nativeReflection)
            } else label?.texture ?: first.id
            if (image == 0) continue
            if (needProgram) {
                GL.glUseProgram(program)
                GL.glEnableVertexAttribArray(vertex)
                GL.glVertexAttribPointer(vertex,2,GL.GL_FLOAT,false,0,quad)
                needProgram = false
            }
            val blendAmount = if (processed || first.id == second.id) 0f else amount
            bind(0,if (blendAmount == 1f) second.id else image)
            bind(1,if (processed || label != null) image else second.id)
            if (layer.postProcess) {
                GL.glUniform2f(viewport,1f,1f)
                GL.glUniform4f(placement,0f,0f,1f,1f)
                GL.glUniform4f(rotation,1f,0f,0f,1f)
            } else {
                GL.glUniform2f(viewport,2f*zoom/width,2f*zoom/height)
                if (label == null) {
                    GL.glUniform4f(placement,x,y,sprite.halfW,sprite.halfH)
                    GL.glUniform4f(rotation,a,b,c,d)
                } else {
                    val skew = requireNotNull(layer.label).skew
                    val lift = skew.offset(0f)*sprite.halfH
                    val shear = (skew.right-skew.left)*sprite.halfH/sprite.halfW
                    GL.glUniform4f(placement,x+b*lift,y+d*lift,label.width*layer.sx*.5f,label.height*layer.sy*.5f)
                    GL.glUniform4f(rotation,a+b*shear,b,c+d*shear,d)
                }
            }
            if (processed) GL.glUniform4f(tileUV,pipeline.scaleX(image),pipeline.scaleY(image),
                pipeline.insetX(image),pipeline.insetY(image))
            else GL.glUniform4f(tileUV,1f,1f,0f,0f)
            GL.glUniform4f(tint,layer.tint[0],layer.tint[1],layer.tint[2],opacity)
            // Exclude UI, masks, particles, light maps and small sprites. Apply only once
            // on the final layer composite, never inside the effect chain or after blending.
            val detail = if (layer.texture.isNotEmpty() && first.w >= 640 && first.h >= 128 &&
                layer.blend == 0 && abs(sprite.halfW)*zoom >= width*.32f &&
                abs(sprite.halfH)*zoom >= height*.075f) {
                val du = 1f/(2f*det*sprite.halfW*zoom)
                val dv = 1f/(2f*det*sprite.halfH*zoom)
                GL.glUniform4f(pixelStep,d*du,c*dv,-b*du,-a*dv)
                if (alignedLayer) .20f else if (processed) .82f else .56f
            } else 0f
            GL.glUniform4f(dynamic,if (blendAmount == 1f) 0f else blendAmount,
                if (layer.blend == 31) 1f else 0f,if (label != null) -.78f else 0f,detail)
            GL.glBlendFuncSeparate(if (layer.blend == 31) GL.GL_ONE else GL.GL_SRC_ALPHA,when (layer.blend) {
                -1 -> GL.GL_ONE
                31 -> GL.GL_ONE_MINUS_SRC_COLOR
                else -> GL.GL_ONE_MINUS_SRC_ALPHA
            },GL.GL_ONE,GL.GL_ONE_MINUS_SRC_ALPHA)
            GL.glDrawArrays(GL.GL_TRIANGLE_STRIP,0,4)
        }
        pressed = false
        for (i in 3 downTo 0) bind(i,0)
        GL.glDisableVertexAttribArray(vertex)
        particles.drawBefore(Int.MAX_VALUE,t,zoom,width,height,adjustX,adjustY,time,properties)
        val playing = track
        if (wantsMedia && playing != null) {
            GL.glActiveTexture(GL.GL_TEXTURE0)
            val tile = overlay ?: SceneMedia().also { overlay = it }
            val texture = tile.update(playing)
            val w = minOf(width*.34f,height*.47f)
            val h = w*152f/640f
            GL.glUseProgram(program)
            GL.glEnableVertexAttribArray(vertex)
            GL.glVertexAttribPointer(vertex,2,GL.GL_FLOAT,false,0,quad)
            bind(0,texture)
            GL.glUniform2f(viewport,2f/width,2f/height)
            GL.glUniform4f(placement,mediaSide*(width*.465f-w*.5f),if (mediaSide < 0) height*.355f-h*.5f else -height*.12f,w*.5f,h*.5f)
            GL.glUniform4f(rotation,1f,0f,0f,1f)
            GL.glUniform4f(tileUV,1f,1f,0f,0f)
            GL.glUniform4f(tint,1f,1f,1f,1f)
            GL.glUniform4f(dynamic,0f,0f,0f,0f)
            GL.glBlendFunc(GL.GL_ONE,GL.GL_ONE_MINUS_SRC_ALPHA)
            GL.glDrawArrays(GL.GL_TRIANGLE_STRIP,0,4)
            GL.glDisableVertexAttribArray(vertex)
            bind(0,0)
        } else if (overlay != null) {
            overlay?.release()
            overlay = null
        }
        GL.glDisable(GL.GL_BLEND)
        GL.glUseProgram(0)
    }

    fun release() {
        for (tex in textures.values) GL.glDeleteTextures(1,intArrayOf(tex.id),0)
        if (program != 0) GL.glDeleteProgram(program)
        program = 0
        mesh?.release()
        mesh = null
        pipeline.release()
        hasEffects = false
        skippedEffects = 0
        particles.release()
        spectrum.release()
        lastAudio = 0L
        textures.clear()
        for (sprite in sprites) sprite.label?.release()
        labelsDrawn = 0
        sprites.clear()
        resident = 0
        touched = -10000L
        ripples.clear()
        offsets.clear()
        pressed = false
        held = false
        dragging = -1
        properties = JSONObject()
        controls = emptyList()
        overlay?.release()
        overlay = null
        usesTilt = false
        tiltX = 0f
        tiltY = 0f
        track = null
        mediaSide = 0
        mediaAllowed = false
        originalValues.clear()
        hour = Float.NaN
        night = Float.NaN
    }
}
