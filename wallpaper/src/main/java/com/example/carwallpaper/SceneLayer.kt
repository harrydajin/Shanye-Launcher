package com.example.carwallpaper

import com.shanye.scene.SceneArchive
import com.shanye.scene.SceneRenderer

import android.content.Context
import android.opengl.GLES30 as GL
import java.io.File

/** Owned by a single EGL renderer. Only touch input crosses the UI thread. */
internal class SceneLayer(context: Context) {
    private val app = context.applicationContext
    var tuner: SceneTuner? = null
        private set
    private data class Touch(val down: Boolean, val x: Float, val y: Float, val force: Float, val releaseAfter: Boolean = false)
    private val pendingTouch = java.util.concurrent.atomic.AtomicReference<Touch?>()
    private data class Alignment(val x: Float, val y: Float, val zoom: Float)
    @Volatile private var align = Alignment(.5f,.5f,1f)
    @Volatile private var tiltX = 0f
    @Volatile private var tiltY = 0f
    private val photo = PhotoRenderer()
    private val scene = SceneRenderer(particleSeed = kotlin.random.Random.nextInt())
    private var external: SceneExtension? = null
    private var source: File? = null
    private var requested = false
    private var latestProperties: String? = null
    private var fft: FloatArray? = null
    private var width = 1
    private var height = 1
    val pacedScene get() = scene.ready
    val ready get() = photo.ready || scene.ready || external != null

    fun load(file: File) {
        release()
        if (MediaFormat.isPhoto(file.name)) photo.load(file)
        else {
            require(SceneArchive.isPackage(file.name))
            source = file
            selectRenderer(file, SceneExtension.selected(app))
        }
    }

    private fun selectRenderer(file: File, useExtension: Boolean) {
        closeRenderer()
        requested = useExtension
        if (useExtension) {
            try {
                resetBindings()
                external = SceneExtension.open(app, file)
                if (width > 1 && height > 1) external?.resize(width, height)
                latestProperties?.let { external?.properties(it) }
                return
            } catch (failure: Throwable) {
                fallback(file, failure)
                return
            }
        }
        loadLocal(file)
    }

    // Both renderers share this EGL context. Unbind the previous renderer's objects.
    private fun resetBindings() {
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, 0)
        GL.glBindVertexArray(0)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, 0)
        GL.glBindBuffer(GL.GL_PIXEL_UNPACK_BUFFER, 0)
        GL.glPixelStorei(GL.GL_UNPACK_ROW_LENGTH, 0)
        GL.glColorMask(true, true, true, true)
        GL.glDisable(GL.GL_STENCIL_TEST)
        for (i in 0..3) GL.glBindSampler(i, 0)
        GL.glActiveTexture(GL.GL_TEXTURE0)
        if (width > 1 && height > 1) GL.glViewport(0, 0, width, height)
    }

    private fun loadLocal(file: File) {
        resetBindings()
        scene.load(file)
        tuner = SceneTuner(app, file, scene)
        latestProperties?.let { scene.properties(it) }
    }

    private fun fallback(file: File, failure: Throwable) {
        if (failure is InterruptedException || failure is Error && failure !is LinkageError) throw failure
        android.util.Log.w("SceneExtension", "扩展不可用，已回退至自研内核", failure)
        closeRenderer()
        if (!SceneExtension.available(app)) {
            requested = false
            SceneExtension.select(app, false)
        }
        loadLocal(file)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(app, "壁纸扩展不可用，当前场景已使用山野内核", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun resize(w: Int, h: Int) {
        width = w
        height = h
        try { external?.resize(w, h) } catch (failure: Throwable) {
            fallback(requireNotNull(source), failure)
        }
    }
    fun draw() {
        val file = source
        if (file != null) {
            val wanted = SceneExtension.selected(app)
            if (wanted != requested) selectRenderer(file, wanted)
            external?.let { engine ->
                try {
                    pendingTouch.getAndSet(null)?.let {
                        engine.touch(it.down, it.x, it.y)
                        if (it.releaseAfter) engine.touch(false, it.x, it.y)
                    }
                    fft?.let { engine.audio(it) }
                    fft = null
                    engine.draw()
                    return
                } catch (failure: Throwable) { fallback(file, failure) }
            }
        }
        if (photo.ready) photo.draw(width,height)
        else if (scene.ready) {
            pendingTouch.getAndSet(null)?.let {
                scene.touch(it.down,it.x,it.y,it.force)
                if (it.releaseAfter) scene.touch(false,it.x,it.y,it.force)
            }
            align.let { scene.alignment(it.x,it.y,it.zoom) }
            scene.gravity(tiltX,tiltY)
            tuner?.update()
            scene.draw(width,height)
        }
    }
    fun audio(samples: FloatArray) {
        if (external != null) fft = samples else scene.audio(samples)
    }
    fun properties(json: String) {
        latestProperties = json
        val engine = external
        if (engine == null) scene.properties(json)
        else try { engine.properties(json) } catch (failure: Throwable) {
            fallback(requireNotNull(source), failure)
        }
    }
    fun align(x: Float, y: Float, zoom: Float = 1f) { align = Alignment(x,y,zoom) }
    fun gravity(x: Float, y: Float) { tiltX = x; tiltY = y }
    fun touch(down: Boolean, x: Float, y: Float, force: Float = 1f) {
        pendingTouch.updateAndGet { previous ->
            if (!down && previous?.down == true) previous.copy(releaseAfter=true) else Touch(down,x,y,force)
        }
    }
    fun release() {
        pendingTouch.set(null)
        source = null
        latestProperties = null
        photo.release()
        closeRenderer()
    }
    private fun closeRenderer() {
        fft = null
        runCatching { external?.close() }
        external = null
        tuner?.close()
        tuner = null
        scene.release()
    }
}
