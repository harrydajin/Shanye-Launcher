package com.example.carwallpaper

import android.content.Context
import java.io.File

/** Owned by a single EGL renderer. Only touch input crosses the UI thread. */
internal class SceneLayer(@Suppress("UNUSED_PARAMETER") context: Context) {
    private data class Touch(val down: Boolean, val x: Float, val y: Float, val force: Float)
    private val pendingTouch = java.util.concurrent.atomic.AtomicReference<Touch?>()
    private data class Alignment(val x: Float, val y: Float, val zoom: Float)
    @Volatile private var align = Alignment(.5f,.5f,1f)
    @Volatile private var tiltX = 0f
    @Volatile private var tiltY = 0f
    private val photo = PhotoRenderer()
    private val scene = SceneRenderer()
    private var width = 1
    private var height = 1
    val ready get() = photo.ready || scene.ready

    fun load(file: File) {
        release()
        if (MediaFormat.isPhoto(file.name)) photo.load(file)
        else {
            require(SceneArchive.isPackage(file.name))
            scene.load(file)
        }
    }
    fun resize(w: Int, h: Int) {
        width = w
        height = h
    }
    fun draw() {
        if (photo.ready) photo.draw(width,height)
        else if (scene.ready) {
            pendingTouch.getAndSet(null)?.let { scene.touch(it.down,it.x,it.y,it.force) }
            align.let { scene.alignment(it.x,it.y,it.zoom) }
            scene.gravity(tiltX,tiltY)
            scene.draw(width,height)
        }
    }
    fun audio(samples: FloatArray) = scene.audio(samples)
    fun properties(json: String) = scene.properties(json)
    fun align(x: Float, y: Float, zoom: Float = 1f) { align = Alignment(x,y,zoom) }
    fun gravity(x: Float, y: Float) { tiltX = x; tiltY = y }
    fun touch(down: Boolean, x: Float, y: Float, force: Float = 1f) {
        if (down) pendingTouch.set(Touch(true,x,y,force))
    }
    fun release() {
        pendingTouch.set(null)
        photo.release()
        scene.release()
    }
}
