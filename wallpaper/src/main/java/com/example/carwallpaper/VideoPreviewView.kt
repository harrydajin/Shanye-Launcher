package com.example.carwallpaper

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.util.Log
import android.view.Surface
import android.view.TextureView
import java.io.File

private const val TAG = "CarWallpaper"

/**
 * 详情页的静音循环视频预览。MediaPlayer 直接输出到 TextureView 的
 * SurfaceTexture，按屏幕比例做居中裁切（cover）。
 */
class VideoPreviewView(
    context: Context,
    private val file: File,
    private val baseKey: String,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null
    private var inputSurface: Surface? = null
    private var wantRendering = true
    private var videoW = 0
    private var videoH = 0

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun setRendering(on: Boolean) {
        wantRendering = on
        val mp = player ?: return
        runCatching {
            if (on) {
                if (!mp.isPlaying) mp.start()
            } else {
                if (mp.isPlaying) mp.pause()
            }
        }
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        createPlayer(st)
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        applyCrop(width, height)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        releasePlayer()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    private fun createPlayer(st: SurfaceTexture) {
        releasePlayer()
        val mp = MediaPlayer()
        val surface = Surface(st)
        player = mp
        inputSurface = surface
        try {
            VideoWallpaper.setSource(mp, file.absolutePath)
            mp.setSurface(surface)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { _, w, h ->
                videoW = w
                videoH = h
                applyCrop(width, height)
            }
            mp.setOnPreparedListener { prepared ->
                if (wantRendering && !prepared.isPlaying) runCatching { prepared.start() }
            }
            mp.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "video preview error what=$what extra=$extra")
                true
            }
            mp.prepareAsync()
        } catch (t: Throwable) {
            Log.e(TAG, "video preview failed: ${file.absolutePath}", t)
            releasePlayer()
        }
    }

    private fun applyCrop(viewW: Int = width, viewH: Int = height) {
        if (viewW <= 0 || viewH <= 0 || videoW <= 0 || videoH <= 0) return
        val scale = maxOf(viewW.toFloat() / videoW, viewH.toFloat() / videoH)
        val sx = videoW * scale / viewW
        val sy = videoH * scale / viewH
        val m = Matrix()
        m.setScale(sx, sy, viewW / 2f, viewH / 2f)
        setTransform(m)
    }

    private fun releasePlayer() {
        val mp = player
        player = null
        if (mp != null) {
            runCatching { if (mp.isPlaying) mp.pause() }
            runCatching { mp.setSurface(null) }
            runCatching { mp.release() }
        }
        runCatching { inputSurface?.release() }
        inputSurface = null
    }
}