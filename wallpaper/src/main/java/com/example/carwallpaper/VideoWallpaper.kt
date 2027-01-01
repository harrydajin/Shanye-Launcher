package com.example.carwallpaper

import com.shanye.scene.SceneArchive

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.File
import kotlin.math.roundToInt

/**
 * 视频壁纸（mp4 等）识别与缩略图工具。
 *
 * 播放链路在 [MountainWallpaperService] 中：MediaPlayer 走硬件解码输出到
 * SurfaceTexture（OES 纹理），再由 GPU 采样完成裁切、昼夜调色、交叉淡化，
 * 全程不经过 CPU 像素拷贝。
 */
object VideoWallpaper {
    fun fileExtension(path: String?) = SceneArchive.fileExtension(path)
    fun hasVideoExtension(path: String?) = SceneArchive.hasVideoExtension(path)
    fun isVideoPath(path: String?) = hasVideoExtension(path) || SceneArchive.videoRange(path) != null
    fun isVideoFile(file: File?) = file != null && file.isFile && isVideoPath(file.absolutePath)

    private inline fun feed(path: String, regular: () -> Unit, slice: (java.io.FileDescriptor, Long, Long) -> Unit) {
        val cached = VideoCompatibility.proxy(java.io.File(path))
        if (cached.isFile && cached.length() > 1024 && cached.lastModified() >= java.io.File(path).lastModified()) {
            cached.inputStream().use { slice(it.fd,0L,cached.length()) }
            return
        }
        val range = SceneArchive.videoRange(path)
        if (range == null) regular()
        else java.io.FileInputStream(path).use { slice(it.fd, range.offset, range.length.toLong()) }
    }
    fun setSource(player: android.media.MediaPlayer, path: String) =
        feed(path, { player.setDataSource(path) }, player::setDataSource)
    fun setSource(player: android.media.MediaExtractor, path: String) =
        feed(path, { player.setDataSource(path) }, player::setDataSource)
    fun setSource(player: android.media.MediaMetadataRetriever, path: String) =
        feed(path, { player.setDataSource(path) }, player::setDataSource)

    /**
     * 从视频里取一帧缩略图（限制在 640×360 内，避免把 4K 原帧整张读进内存）。
     * 用于壁纸列表、生效区和拖拽预览；耗时操作，调用方需放在后台线程。
     */
    fun loadThumbnail(path: String, maxWidth: Int = 640, maxHeight: Int = 360): Bitmap? =
        runCatching {
            val mmr = MediaMetadataRetriever()
            try {
                setSource(mmr, path)
                val rawW = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                val rawH = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                val rotation = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0
                val dispW = if (rotation == 90 || rotation == 270) rawH else rawW
                val dispH = if (rotation == 90 || rotation == 270) rawW else rawH

                var targetW = maxWidth
                var targetH = maxHeight
                if (dispW > 0 && dispH > 0) {
                    val scale = minOf(
                        maxWidth.toFloat() / dispW,
                        maxHeight.toFloat() / dispH,
                        1f
                    )
                    targetW = (dispW * scale).roundToInt().coerceAtLeast(1)
                    targetH = (dispH * scale).roundToInt().coerceAtLeast(1)
                }

                // 取 1 秒处画面，避开部分视频开头的黑帧/淡入
                val oneSec = 1_000_000L
                if (android.os.Build.VERSION.SDK_INT < 27) {
                    if (dispW.toLong() * dispH > 4096L * 2304L) return@runCatching null
                    val frame = mmr.getFrameAtTime(oneSec, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    frame?.let { original ->
                        val thumb = android.graphics.Bitmap.createScaledBitmap(original, targetW, targetH, true)
                        if (thumb !== original) original.recycle()
                        thumb
                    }
                } else mmr.getScaledFrameAtTime(
                    oneSec, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, targetW, targetH
                ) ?: mmr.getScaledFrameAtTime(
                    0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, targetW, targetH
                ) ?: mmr.getFrameAtTime(oneSec, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } finally {
                runCatching { mmr.release() }
            }
        }.getOrNull()
}