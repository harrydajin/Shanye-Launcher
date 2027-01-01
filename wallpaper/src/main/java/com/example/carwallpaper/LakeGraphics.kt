package com.example.carwallpaper

import android.opengl.EGL14 as EGL
import android.opengl.GLES20
import java.util.concurrent.atomic.AtomicBoolean

/** GPU 取自实际 GL 上下文。设置页首次打开且服务没启动时，用 1×1 离屏窗口查询。 */
internal object LakeGraphics {
    @Volatile var gpu = ""
        private set
    @Volatile var desktopVersion = ""
        private set
    private val querying = AtomicBoolean()

    fun capture(desktop: Boolean) {
        val name = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty().trim()
        if (name.isNotEmpty()) gpu = name
        if (desktop) {
            val version = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
            desktopVersion = Regex("""\d+\.\d+""").find(version)?.value.orEmpty()
            WallpaperPerfMonitor.setRenderer(name)
        }
    }

    fun queryIfNeeded() {
        if (gpu.isNotBlank() || !querying.compareAndSet(false, true)) return
        Thread({
            try {
                probe()
            } catch (_: RuntimeException) {
                // 部分车机没有离屏配置，等待实际渲染窗口提供 GPU 信息。
            } finally {
                querying.set(false)
            }
        }, "LakeGpuInfo").start()
    }

    private fun probe() {
        val display = EGL.eglGetDisplay(EGL.EGL_DEFAULT_DISPLAY)
        if (display == EGL.EGL_NO_DISPLAY || !EGL.eglInitialize(display, null, 0, null, 0)) return
        var ctx = EGL.EGL_NO_CONTEXT
        var surface = EGL.EGL_NO_SURFACE
        try {
            val attrs = intArrayOf(EGL.EGL_SURFACE_TYPE, EGL.EGL_PBUFFER_BIT,
                EGL.EGL_RENDERABLE_TYPE, EGL.EGL_OPENGL_ES2_BIT, EGL.EGL_NONE)
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            if (!EGL.eglChooseConfig(display, attrs, 0, configs, 0, 1, IntArray(1), 0) || configs[0] == null) return
            ctx = EGL.eglCreateContext(display, configs[0], EGL.EGL_NO_CONTEXT,
                intArrayOf(EGL.EGL_CONTEXT_CLIENT_VERSION, 2, EGL.EGL_NONE), 0)
            if (ctx == EGL.EGL_NO_CONTEXT) return
            surface = EGL.eglCreatePbufferSurface(display, configs[0],
                intArrayOf(EGL.EGL_WIDTH, 1, EGL.EGL_HEIGHT, 1, EGL.EGL_NONE), 0)
            if (surface != EGL.EGL_NO_SURFACE && EGL.eglMakeCurrent(display, surface, surface, ctx)) capture(false)
        } finally {
            EGL.eglMakeCurrent(display, EGL.EGL_NO_SURFACE, EGL.EGL_NO_SURFACE, EGL.EGL_NO_CONTEXT)
            if (surface != EGL.EGL_NO_SURFACE) EGL.eglDestroySurface(display, surface)
            if (ctx != EGL.EGL_NO_CONTEXT) EGL.eglDestroyContext(display, ctx)
            EGL.eglTerminate(display)
        }
    }
}
