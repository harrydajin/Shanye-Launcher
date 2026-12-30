package com.example.carlauncher.ui.components

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File

/**
 * 桌面内置动态壁纸播放层：TextureView + MediaPlayer 静音循环，
 * 按屏幕等比裁切；桌面不可见/退后台时暂停，回到前台继续，释放时不占音频焦点。
 */
@Composable
fun DynamicWallpaperView(file: File, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val controller = remember(file.absolutePath) { VideoWallpaperController(ctx, file) }

    AndroidView(
        factory = { c ->
            TextureView(c).also { controller.attach(it) }
        },
        modifier = modifier.fillMaxSize()
    )

    DisposableEffect(controller, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> controller.resume()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> controller.pause()
                Lifecycle.Event.ON_DESTROY -> controller.release()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) controller.resume()
        onDispose {
            lifecycle.removeObserver(observer)
            controller.release()
        }
    }
}

private class VideoWallpaperController(
    private val ctx: Context,
    private val file: File
) : TextureView.SurfaceTextureListener {
    private var view: TextureView? = null
    private var surface: Surface? = null
    private var player: MediaPlayer? = null
    private var prepared = false
    private var resumed = false
    private var released = false

    fun attach(v: TextureView) {
        view = v
        v.isOpaque = true
        v.surfaceTextureListener = this
    }

    fun resume() {
        resumed = true
        if (released) return
        if (view?.isAvailable == true && player == null) prepare()
        val p = player
        if (p != null && prepared && !p.isPlaying) {
            runCatching { p.start() }
        }
    }

    fun pause() {
        resumed = false
        val p = player
        if (p != null && prepared) {
            runCatching { if (p.isPlaying) p.pause() }
        }
    }

    fun release() {
        released = true
        dropPlayer()
        view?.surfaceTextureListener = null
        view = null
    }

    private fun prepare() {
        if (released || !file.isFile) return
        val st = view?.surfaceTexture ?: return
        dropPlayer()
        val s = Surface(st)
        surface = s
        val mp = MediaPlayer()
        player = mp
        prepared = false
        runCatching {
            mp.setDataSource(file.absolutePath)
            mp.setSurface(s)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
            mp.setOnPreparedListener { p ->
                if (released || player !== p) return@setOnPreparedListener
                prepared = true
                if (resumed) runCatching { p.start() }
            }
            mp.setOnErrorListener { p, _, _ ->
                runCatching { p.reset() }
                true
            }
            mp.prepareAsync()
        }.onFailure {
            dropPlayer()
        }
    }

    private fun dropPlayer() {
        prepared = false
        val p = player
        player = null
        if (p != null) {
            runCatching { p.setOnPreparedListener(null) }
            runCatching { p.setOnErrorListener(null) }
            runCatching { if (p.isPlaying) p.stop() }
            runCatching { p.release() }
        }
        val s = surface
        surface = null
        runCatching { s?.release() }
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        if (resumed) prepare()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        dropPlayer()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
}