package com.example.carwallpaper

import android.content.Context
import android.graphics.Paint
import android.graphics.RectF
import android.opengl.EGL14 as EGL
import android.opengl.GLES20
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceHolder

/** 旧车机只需一个窗口，不申请共享上下文、镜像 pbuffer、深度缓冲或 GLES 3。 */
internal class LakeWindow(
    private val app: Context,
    private val surfaceTarget: android.view.Surface,
    private val frameBounds: () -> android.graphics.Rect,
    private val alive: () -> Boolean,
    private val visible: () -> Boolean,
    private val phase: () -> LakeScene.Light? = { null },
    private val desktop: Boolean = false,
    private val staticOnly: Boolean = false,
    private val onMode: (LakeMode) -> Unit = {}
) {
    constructor(app: Context, holder: SurfaceHolder, alive: () -> Boolean, visible: () -> Boolean,
                phase: () -> LakeScene.Light?, staticOnly: Boolean, onMode: (LakeMode) -> Unit) :
        this(app, holder.surface, { holder.surfaceFrame }, alive, visible, phase, false, staticOnly, onMode)

    private fun ready() = alive() && !Thread.currentThread().isInterrupted && surfaceTarget.isValid

    fun render(dynamic: Boolean) {
        if (dynamic) {
            try {
                renderGl()
                return
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Throwable) {
                if (!ready()) return
                Log.w(TAG, "Lake ES2 unavailable, using stills", e)
            }
        }
        if (ready()) stills()
    }

    private fun renderGl() {
        while (ready() && !visible()) Thread.sleep(100)
        if (!ready()) return
        val start = SystemClock.uptimeMillis()
        val display = EGL.eglGetDisplay(EGL.EGL_DEFAULT_DISPLAY)
        check(display != EGL.EGL_NO_DISPLAY && EGL.eglInitialize(display, null, 0, null, 0))
        var surface = EGL.EGL_NO_SURFACE
        var context = EGL.EGL_NO_CONTEXT
        var lake: LakeRenderer? = null
        try {
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val count = IntArray(1)
            val attrs = intArrayOf(
                EGL.EGL_SURFACE_TYPE, EGL.EGL_WINDOW_BIT, EGL.EGL_RENDERABLE_TYPE, EGL.EGL_OPENGL_ES2_BIT,
                EGL.EGL_RED_SIZE, 5, EGL.EGL_GREEN_SIZE, 6, EGL.EGL_BLUE_SIZE, 5, EGL.EGL_NONE
            )
            check(EGL.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] > 0)
            context = EGL.eglCreateContext(display, configs[0], EGL.EGL_NO_CONTEXT,
                intArrayOf(EGL.EGL_CONTEXT_CLIENT_VERSION, 2, EGL.EGL_NONE), 0)
            check(context != EGL.EGL_NO_CONTEXT)
            surface = EGL.eglCreateWindowSurface(display, configs[0], surfaceTarget, intArrayOf(EGL.EGL_NONE), 0)
            check(surface != EGL.EGL_NO_SURFACE && EGL.eglMakeCurrent(display, surface, surface, context))
            LakeGraphics.capture(desktop)
            if (staticOnly) {
                lake = LakeRenderer(app, compact = LakeSupport.gl(app) in 1 until 0x30000)
                var last = -1
                var width = 0
                var height = 0
                while (ready()) {
                    val frame = frameBounds()
                    if (!visible() || frame.width() < 1 || frame.height() < 1) {
                        last = -1
                        Thread.sleep(150)
                        continue
                    }
                    val index = (phase() ?: LakeScene.current(app, System.currentTimeMillis())).dominant
                    if (index != last || frame.width() != width || frame.height() != height) {
                        width = frame.width()
                        height = frame.height()
                        lake.drawStill(index, width, height)
                        check(GLES20.glGetError() == GLES20.GL_NO_ERROR && EGL.eglSwapBuffers(display, surface))
                        if (last < 0) onMode(LakeMode.STATIC)
                        last = index
                    }
                    Thread.sleep(if (desktop) 500 else 160)
                }
                return
            }
            val cover = (phase() ?: LakeScene.current(app, System.currentTimeMillis())).dominant
            lake = LakeRenderer(app, compact = true).apply {
                init(cover) {
                    if (!ready()) throw InterruptedException()
                    val frame = frameBounds()
                    it.drawCover(frame.width().coerceAtLeast(1), frame.height().coerceAtLeast(1))
                    check(EGL.eglSwapBuffers(display, surface))
                    Log.i(TAG, "Lake cover in ${SystemClock.uptimeMillis() - start} ms")
                }
            }
            var first = true
            while (ready()) {
                val started = SystemClock.uptimeMillis()
                val frame = frameBounds()
                val w = frame.width()
                val h = frame.height()
                if (w <= 0 || h <= 0 || !visible()) {
                    if (desktop) WallpaperPerfMonitor.pause()
                    Thread.sleep(100)
                    continue
                }
                lake.update(System.currentTimeMillis(), phase())
                lake.draw(w, h)
                if (first) check(GLES20.glGetError() == GLES20.GL_NO_ERROR)
                check(EGL.eglSwapBuffers(display, surface))
                if (first) {
                    Log.i(TAG, "Lake ES2 first frame ${w}x$h")
                    if (desktop) WallpaperPerfMonitor.onEngineLoaded("lake_compat")
                    onMode(LakeMode.COMPAT)
                    first = false
                }
                if (desktop) WallpaperPerfMonitor.onFrame("lake_compat", w, h)
                val wait = 42L - (SystemClock.uptimeMillis() - started)
                if (wait > 0L) Thread.sleep(wait)
            }
        } finally {
            if (desktop) WallpaperPerfMonitor.pause()
            lake?.release()
            EGL.eglMakeCurrent(display, EGL.EGL_NO_SURFACE, EGL.EGL_NO_SURFACE, EGL.EGL_NO_CONTEXT)
            if (surface != EGL.EGL_NO_SURFACE) EGL.eglDestroySurface(display, surface)
            if (context != EGL.EGL_NO_CONTEXT) EGL.eglDestroyContext(display, context)
            EGL.eglTerminate(display)
        }
    }

    // 系统已绑定服务，但 EGL 或着色器不可用时，仍可直接在原 Surface 上显示静态场景。
    private fun stills() {
        var last = -1
        var width = 0
        var height = 0
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        while (ready()) {
            if (!visible()) {
                last = -1
                Thread.sleep(250)
                continue
            }
            val index = (phase() ?: LakeScene.current(app, System.currentTimeMillis())).dominant
            val frame = frameBounds()
            if (index != last || frame.width() != width || frame.height() != height) {
                val bmp = LakeScene.decode(app, index, if (frame.width() <= 836 && frame.height() <= 470) 2 else 1)
                try {
                    val canvas = surfaceTarget.lockCanvas(null)
                    if (canvas != null) {
                        try {
                            width = canvas.width
                            height = canvas.height
                            val scale = maxOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
                            val x = (width - bmp.width * scale) / 2
                            val y = (height - bmp.height * scale) / 2
                            canvas.drawBitmap(bmp, null, RectF(x, y, width - x, height - y), paint)
                        } finally {
                            surfaceTarget.unlockCanvasAndPost(canvas)
                        }
                        if (last < 0) onMode(LakeMode.STATIC)
                        last = index
                    }
                } finally { bmp.recycle() }
            }
            Thread.sleep(500)
        }
    }

    private companion object { const val TAG = "CarWallpaper" }
}
