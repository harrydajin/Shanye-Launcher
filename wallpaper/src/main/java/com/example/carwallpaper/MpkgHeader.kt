package com.example.carwallpaper

import com.shanye.scene.SceneArchive

import java.io.File

internal object MpkgHeader {
    fun validateContent(file: File) {
        SceneArchive(file).use { pack ->
            val video = pack.video()
            if (video == null) {
                pack.validateScene()
            } else {
                require(video.length > 1024) { "视频不完整" }
                val reader = android.media.MediaMetadataRetriever()
                try {
                    file.inputStream().use { reader.setDataSource(it.fd,video.offset,video.length.toLong()) }
                    require(reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull()?.let { it > 0 } == true) { "无法读取包内视频" }
                } finally { reader.release() }
            }
        }
    }

    fun valid(file: File) = runCatching { SceneArchive(file).use { it.entries.isNotEmpty() } }.getOrDefault(false)
}
