package com.example.carwallpaper

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.EGLExt
import android.view.Choreographer
import android.view.WindowManager
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Created with the render thread on the UI looper. Only the GL thread waits.
 * A single pending tick is enough: never replay missed frames or slow down the scene clock.
 */
internal class SceneFrameClock(context: Context) : Choreographer.FrameCallback {
    private val source = Choreographer.getInstance()
    @Suppress("DEPRECATION")
    private val hz = context.getSystemService(WindowManager::class.java)?.defaultDisplay?.refreshRate
        ?.takeIf { it in 24f..240f } ?: 60f
    private val cadence = SceneCadence(hz)
    private val tick = Semaphore(0)
    private val armed = AtomicBoolean()
    @Volatile private var requested = 0L
    @Volatile private var spacing = 0L
    @Volatile private var emitted = 0L
    private var presentAt = 0L
    private var supported: Boolean? = null

    // Do not let a slightly earlier GPU completion pull one frame into the previous
    // refresh slot. Consume each deadline once. Full-rate scenes keep the fast path.
    fun beforeSwap(display: EGLDisplay, surface: EGLSurface) {
        val target = presentAt
        presentAt = 0L
        if (target <= System.nanoTime() || supported == false) return
        if (supported == null) {
            supported = EGL14.eglQueryString(display,EGL14.EGL_EXTENSIONS)
                ?.split(' ')?.contains("EGL_ANDROID_presentation_time") == true
            if (supported != true) return
        }
        if (!EGLExt.eglPresentationTimeANDROID(display,surface,target)) {
            EGL14.eglGetError()
            supported = false
        }
    }

    fun awaitNext() {
        val now = System.nanoTime()
        if (now-requested > IDLE_NS) {
            tick.drainPermits()
            cadence.reset(now)
        }
        requested = now
        spacing = cadence.interval(now)
        if (armed.compareAndSet(false,true)) source.postFrameCallback(this)
        // A stalled UI looper must never block wallpaper teardown or background rendering.
        presentAt = if (tick.tryAcquire(52L,TimeUnit.MILLISECONDS)) cadence.presentation(emitted) else 0L
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (System.nanoTime()-requested > IDLE_NS) {
            armed.set(false)
            // Handle a request racing the last callback. No callback chain while invisible.
            if (System.nanoTime()-requested <= IDLE_NS && armed.compareAndSet(false,true))
                source.postFrameCallback(this)
            return
        }
        if (frameTimeNanos-emitted >= spacing) {
            emitted = frameTimeNanos
            if (tick.availablePermits() == 0) tick.release()
        }
        source.postFrameCallback(this)
    }

    private companion object { const val IDLE_NS = 140_000_000L }
}

/** Choose an integral refresh divisor after warm-up. A 59 Hz panel cannot present
 * 34 evenly spaced frames per second. Leave headroom for the compositor and launcher. */
internal class SceneCadence(hz: Float) {
    private val refresh = (1_000_000_000.0 / hz).toLong()
    private val initial = kotlin.math.ceil(hz / 62f).toInt().coerceAtLeast(1)
    private var divisor = initial
    private var started = 0L
    private var samples = 0
    fun reset(now: Long) {
        divisor = initial
        started = now
        samples = 0
    }
    // The allotted frame time plus compositor headroom. The fractional offset
    // keeps the timestamp clear of a vsync boundary even with a rounded refresh rate.
    fun presentation(vsync: Long): Long =
        if (divisor == 1) 0L else vsync + refresh*divisor + refresh*5/4

    fun interval(now: Long): Long {
        val elapsed = now-started
        if (elapsed >= 1_200_000_000L) {
            // Re-evaluate under sustained load, including 90/120 Hz panels. Never
            // schedule below 24 Hz and never halve a 30 Hz panel.
            if (samples > 0 && elapsed / samples > refresh*divisor*6/5 &&
                refresh*(divisor+1) <= 1_000_000_000L/24) divisor++
            started = now
            samples = 0
        }
        samples++
        // Half a refresh of tolerance for an imprecise vendor-reported mode.
        return refresh*divisor-refresh/2
    }
}
