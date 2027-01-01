package com.shanye.scene

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.opengl.EGL14 as EGL
import android.opengl.EGLConfig
import android.opengl.GLES30 as GL
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.util.Calendar

/** Offline device test. No sample, screenshot or external path is included in the library. */
class SceneProbe : Instrumentation() {
    private val width = 640
    private val height = 360
    private val pixels = ByteBuffer.allocateDirect(width * height * 4)
    private val colors = IntArray(width * height)

    private var measuredFrames = 0
    private var fixedClock: Long? = null
    private var checkControls = false
    private var timeline = emptyList<Long>()
    override fun onCreate(arguments: Bundle?) {
        fixedClock = arguments?.getString("clockMs")?.toLongOrNull()
        measuredFrames = arguments?.getString("measure")?.toIntOrNull()?.coerceIn(0,120) ?: 0
        checkControls = arguments?.getString("controls") == "1"
        timeline = arguments?.getString("timesMs").orEmpty().split(',').take(40)
            .mapNotNull { it.toLongOrNull()?.takeIf { ms -> ms in 0L..600000L } }
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            val root = targetContext.filesDir
            val scenes = File(root,"input").listFiles().orEmpty().filter { it.extension == "mpkg" }.sortedBy { it.name }
            val output = File(root,"frames").apply { mkdirs() }
            val report = JSONArray()
            var failures = 0
            withEgl {
                CompositionCheck.run(root)
                result.putString("synthetic","passed")
                val device = GL.glGetString(GL.GL_RENDERER)
                result.putString("gpu",device)
                for ((index,file) in scenes.withIndex()) {
                    val record = JSONObject().put("sample",file.name).put("id",index).put("device",device)
                    report.put(record)
                    try {
                        if (SceneArchive(file).use { it.video() != null }) {
                            record.put("video",true)
                            continue
                        }
                        capture(file,index,output,record)
                    } catch (ex: Exception) {
                        record.put("error",ex.toString())
                        failures++
                    }
                }
            }
            File(output,"report.json").writeText(report.toString(2))
            result.putInt("samples",scenes.size)
            result.putInt("failed",failures)
            check(failures == 0) { "See frames/report.json" }
            finish(Activity.RESULT_OK,result)
        } catch (failure: Throwable) {
            result.putString("error",failure.stackTraceToString().take(1800))
            finish(Activity.RESULT_CANCELED,result)
        }
    }

    private fun capture(file: File, index: Int, output: File, record: JSONObject) {
        var now = 100000L
        val date = Calendar.getInstance().apply { clear(); set(2026,5,1,12,0,0) }
        val controls = SceneArchive(file).use { it.properties() }
        val engine = SceneRenderer({ now },{ fixedClock ?: date.timeInMillis })
        fixedClock?.let { record.put("clockMs",it) }
        fun setHour(hour: Int, night: Double) {
            val values = JSONObject()
            if (fixedClock == null || controls.has("car_time_of_day")) values.put("car_time_of_day",hour / 24.0)
            if (fixedClock == null || controls.has("car_night")) values.put("car_night",night)
            engine.properties(values.toString())
        }
        try {
            val loading = System.nanoTime()
            engine.load(file)
            record.put("loadMs",(System.nanoTime()-loading)/1e6)
            engine.properties("""{"@media":true}""")
            check(!engine.wantsMedia) { "Scene properties must not enable access to private media" }
            engine.applyControls(emptyMap())
            record.put("controls",JSONArray().apply { for (control in engine.controls) put(control.key) })
            val frames = JSONArray()
            // Exercise a full car display before switching to smaller capture buffers.
            GL.glViewport(0,0,1280,720)
            setHour(12,0.0)
            engine.draw(1280,720)
            GL.glFinish()
            check(GL.glGetError() == GL.GL_NO_ERROR)
            record.put("fbo720",engine.bufferBytes)
            record.put("pixels720",engine.effectPixels)
            record.put("passes720",engine.effectPasses)
            if (measuredFrames > 0) {
                // Keep readback, PNG encoding and initial shader compilation outside the timed interval.
                val samples = LongArray(measuredFrames)
                val fft = FloatArray(64) { if (it < 8) .7f else .2f }
                for (i in -4 until measuredFrames) {
                    now += 33L
                    val begin = System.nanoTime()
                    engine.audio(fft)
                    engine.draw(1280,720)
                    GL.glFinish()
                    if (i >= 0) samples[i] = System.nanoTime() - begin
                }
                check(GL.glGetError() == GL.GL_NO_ERROR)
                samples.sort()
                record.put("measuredFrames",samples.size)
                    .put("medianMs",samples[(samples.size-1)/2] / 1e6)
                    .put("p95Ms",samples[(samples.size*95-1)/100] / 1e6)
                // Reload to keep the visual comparison independent of benchmark length.
                now = 100000L
                engine.load(file)
            }
            record.put("frames",frames)
            // Optional fixed-noon captures separate motion from changes in lighting or input.
            val custom = timeline.isNotEmpty()
            if (custom) record.put("timesMs",JSONArray(timeline))
            val hours = if (custom) List(timeline.size) { 12 } else listOf(12,12,18,23,23)
            for ((step,hour) in hours.withIndex()) {
                date.set(Calendar.HOUR_OF_DAY,hour)
                setHour(hour,if (custom) 0.0 else listOf(0.0,0.0,0.5,1.0,1.0)[step])
                if (!custom && step == 4) {
                    engine.touch(true,320f,180f,1f)
                    engine.audio(FloatArray(64) { if (it < 8) .7f else .2f })
                }
                now = if (custom) 100000L + timeline[step] else now + (if (step == 4) 160L else 650L)
                GL.glViewport(0,0,width,height)
                engine.draw(width,height)
                record.put("layers",engine.layerCount).put("textureBytes",engine.textureBytes)
                    .put("fboBytes",engine.bufferBytes).put("skipped",engine.skippedEffects)
                    .put("labels",maxOf(record.optInt("labels"),engine.labelsDrawn))
                    .put("bars",maxOf(record.optInt("bars"),engine.barsDrawn))
                    .put("effectPixels",maxOf(record.optLong("effectPixels"),engine.effectPixels))
                    .put("passes",maxOf(record.optInt("passes"),engine.effectPasses))
                pixels.clear()
                GL.glReadPixels(0,0,width,height,GL.GL_RGBA,GL.GL_UNSIGNED_BYTE,pixels)
                val error = GL.glGetError()
                check(error == GL.GL_NO_ERROR) { "GL error $error at frame $step" }
                var min = 765
                var max = 0
                for (i in colors.indices) {
                    val r = pixels.get().toInt() and 255
                    val g = pixels.get().toInt() and 255
                    val b = pixels.get().toInt() and 255
                    pixels.get()
                    min = minOf(min,r+g+b)
                    max = maxOf(max,r+g+b)
                    colors[(height - 1 - i / width) * width + i % width] = android.graphics.Color.rgb(r,g,b)
                }
                val name = "$index-$step.png"
                val bitmap = Bitmap.createBitmap(colors,width,height,Bitmap.Config.ARGB_8888)
                File(output,name).outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
                bitmap.recycle()
                frames.put(name)
                check(max - min > 5) { "Uniform frame $step" }
                if (step == 4 && checkControls) {
                    val delta = JSONObject()
                    fun changed(): Int {
                        engine.draw(width,height)
                        pixels.clear()
                        GL.glReadPixels(0,0,width,height,GL.GL_RGBA,GL.GL_UNSIGNED_BYTE,pixels)
                        check(GL.glGetError() == GL.GL_NO_ERROR)
                        var changes = 0
                        for (i in colors.indices) {
                            val rgb = android.graphics.Color.rgb(pixels.get().toInt() and 255,
                                pixels.get().toInt() and 255,pixels.get().toInt() and 255)
                            pixels.get()
                            if (rgb != colors[(height-1-i/width)*width+i%width]) changes++
                        }
                        return changes
                    }
                    val reference = colors.copyOf()
                    fun baseline() {
                        engine.applyControls(emptyMap())
                        changed()
                        pixels.rewind()
                        for (i in colors.indices) {
                            val rgb = android.graphics.Color.rgb(pixels.get().toInt() and 255,
                                pixels.get().toInt() and 255,pixels.get().toInt() and 255)
                            pixels.get()
                            colors[(height-1-i/width)*width+i%width] = rgb
                        }
                    }
                    val alternatives = JSONObject()
                    fun testPending() {
                        for (option in engine.controls) {
                            if (delta.optInt(option.key,0) > 0) continue
                            val other = if (option.initial == option.min) option.max else option.min
                            val range = if (option.kind == SceneControl.Kind.CHOICE) option.min..option.max else other..other
                            var best = 0
                            for (value in range) {
                                if (value == option.initial) continue
                                engine.applyControls(mapOf(option.key to value))
                                if (option.key == "@media") engine.media(SceneTrack("山间来信","山野 · 测试",46000,123000))
                                val diff = changed()
                                if (option.options.isNotEmpty()) alternatives.put(option.key+"="+option.values[value],diff)
                                if (option.key == "@media") {
                                    engine.media(null)
                                    check(changed() == 0) { "Stopped media remained visible" }
                                }
                                best = maxOf(best,diff)
                            }
                            delta.put(option.key,best)
                        }
                    }
                    testPending()
                    engine.applyControls(emptyMap())
                    var difference = changed()
                    // A touch on the centre of the sky cannot verify a pond or an edge curtain.
                    // Exercise both regions, plus a night-only effect and late arrivals.
                    if (engine.controls.any { delta.optInt(it.key) == 0 }) {
                        setHour(23,1.0)
                        engine.properties("""{"car_time_of_day":0.9583333}""")
                        now += 9000
                        engine.touch(true,width*.07f,height*.47f,1f)
                        now += 40
                        engine.touch(true,width*.48f,height*.83f,1f)
                        now += 145
                        baseline()
                        testPending()
                        engine.applyControls(emptyMap())
                        difference += changed()
                        reference.copyInto(colors)
                    }
                    if (engine.usesTilt) {
                        baseline()
                        engine.gravity(.68f,-.35f)
                        record.put("tiltPixels",changed())
                        engine.gravity(0f,0f)
                        difference += changed()
                    }
                    // An automatic daytime branch should equal manual day until the sun sets.
                    if (engine.controls.any { it.key == "timeofday" }) {
                        engine.properties("""{"car_time_of_day":0.9583333,"car_night":1}""")
                        baseline()
                        for (option in engine.controls.filter { it.key == "timeofday" }) {
                            for (j in option.values.indices) {
                                if (j == option.initial) continue
                                val k = option.key+"="+option.values[j]
                                engine.applyControls(mapOf(option.key to j))
                                alternatives.put(k,maxOf(alternatives.optInt(k),changed()))
                            }
                        }
                        engine.applyControls(emptyMap())
                        difference += changed()
                    }
                    // A draggable label looks exactly like a static one until an actual drag ends.
                    for (option in engine.controls) {
                        val stepIndex = option.options.indexOf("可拖动")
                        if (stepIndex < 0) continue
                        val id = option.key+"="+option.values[stepIndex]
                        val plan = SceneArchive(file).use { SceneGraph.read(it) }
                        val layer = plan.layers.firstOrNull { l -> l.draggable &&
                            l.gates.any { it.choice.key == option.key && it.value == option.values[stepIndex] } } ?: continue
                        val scale = maxOf(width/plan.width,height/plan.height)
                        val x = width*.5f+(layer.x-plan.width*.5f)*scale
                        val y = height*.5f-(layer.y-plan.height*.5f)*scale
                        engine.touch(false,x,y,0f)
                        engine.applyControls(mapOf(option.key to stepIndex))
                        engine.touch(true,x,y,1f)
                        engine.draw(width,height)
                        engine.touch(true,x+80f,y+96f,1f)
                        engine.draw(width,height)
                        engine.touch(false,x+80f,y+96f,0f)
                        baseline()
                        engine.applyControls(mapOf(option.key to stepIndex))
                        alternatives.put(id,changed())
                        engine.applyControls(emptyMap())
                        difference += changed()
                    }
                    record.put("choicePixels",alternatives)
                    record.put("controlPixels",delta).put("resetPixels",difference)
                    check(difference == 0) { "Reset changed $difference pixels" }
                }
            }
        } finally {
            engine.release()
            check(engine.bufferBytes == 0 && engine.textureBytes == 0 && !engine.ready)
            check(GL.glGetError() == GL.GL_NO_ERROR)
        }
    }

    private inline fun withEgl(run: () -> Unit) {
        val display = EGL.eglGetDisplay(EGL.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(EGL.eglInitialize(display,v,0,v,1))
        try {
            val cfg = intArrayOf(EGL.EGL_SURFACE_TYPE,EGL.EGL_PBUFFER_BIT,EGL.EGL_RENDERABLE_TYPE,
                EGL.EGL_OPENGL_ES2_BIT,EGL.EGL_RED_SIZE,8,EGL.EGL_GREEN_SIZE,8,EGL.EGL_BLUE_SIZE,8,
                EGL.EGL_ALPHA_SIZE,8,EGL.EGL_NONE)
            val configs = arrayOfNulls<EGLConfig>(1)
            check(EGL.eglChooseConfig(display,cfg,0,configs,0,1,v,0) && v[0] > 0)
            val context = EGL.eglCreateContext(display,configs[0],EGL.EGL_NO_CONTEXT,
                intArrayOf(EGL.EGL_CONTEXT_CLIENT_VERSION,3,EGL.EGL_NONE),0)
            val surface = EGL.eglCreatePbufferSurface(display,configs[0],
                intArrayOf(EGL.EGL_WIDTH,1280,EGL.EGL_HEIGHT,720,EGL.EGL_NONE),0)
            try {
                check(EGL.eglMakeCurrent(display,surface,surface,context))
                run()
            } finally {
                EGL.eglMakeCurrent(display,EGL.EGL_NO_SURFACE,EGL.EGL_NO_SURFACE,EGL.EGL_NO_CONTEXT)
                EGL.eglDestroySurface(display,surface)
                EGL.eglDestroyContext(display,context)
            }
        } finally {
            EGL.eglTerminate(display)
        }
    }
}
