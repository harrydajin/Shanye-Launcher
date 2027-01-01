package com.example.carwallpaper

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.util.Log
import com.example.carshared.LocalExtensions
import com.example.carshared.LocalExtensions.Module.SCENE
import io.wallpaperengine.wrapper.SceneLib
import java.io.File

/** EGL thread only. Native resources belong to the installed module, settings and files to the host. */
internal class SceneExtension private constructor(private val api: SceneLib, private val handle: Int) {
    fun resize(w: Int, h: Int) = api.resizeScene(handle, w, h)
    fun draw() = api.updateScene(handle)
    fun audio(fft: FloatArray) = api.sendAudioData(handle, fft)
    fun properties(json: String) = api.applySceneProperties(handle, json)
    fun touch(down: Boolean, x: Float, y: Float) = api.sendTouchInput(handle, down, x, y)
    fun close() {
        try { api.shutdownScene(handle) } finally { api.destroyContext(handle) }
    }

    companion object {
        private const val KEY = "external_engine"
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("wallpaper_rendering", Context.MODE_PRIVATE)
        fun supportsScenes(ctx: Context): Boolean {
            val version = ctx.getSystemService(android.app.ActivityManager::class.java)
                ?.deviceConfigurationInfo?.reqGlEsVersion ?: 0
            // Some head units don't report the GL version. Let EGL negotiate in that case.
            return version == 0 || version >= 0x30000
        }
        fun available(ctx: Context) = LocalExtensions.library(ctx, SCENE) != null && supportsScenes(ctx)
        fun selected(ctx: Context) = prefs(ctx).getBoolean(KEY, false)
        fun select(ctx: Context, value: Boolean) = prefs(ctx).edit().putBoolean(KEY, value).apply()

        fun open(ctx: Context, file: File): SceneExtension {
            check(available(ctx)) { "需要原生 ARM64 进程和 OpenGL ES 3.0" }
            val lib = requireNotNull(LocalExtensions.library(ctx, SCENE))
            val assets = requireNotNull(LocalExtensions.assets(ctx, SCENE))
            System.load(lib.absolutePath)
            val api = SceneLib()
            api.initialize(ctx, assets)
            val resources = object : ContextWrapper(ctx) {
                override fun getAssets(): AssetManager = assets
            }
            val handle = api.initContext(resources)
            check(handle != 0)
            val engine = SceneExtension(api, handle)
            try {
                api.shutdownScene(handle)
                api.initScene(handle, file.absolutePath, 0)
                Log.i("SceneExtension", "本机扩展渲染已初始化")
                return engine
            } catch (failure: Throwable) {
                runCatching { engine.close() }
                throw failure
            }
        }
    }
}
