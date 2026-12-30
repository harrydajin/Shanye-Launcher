package com.example.carwallpaper

import java.io.File

internal object MpkgHeader {
    fun validateContent(file: File) {
        SceneArchive(file).use { pack ->
            val video = pack.video()
            if (video == null) {
                val plan = SceneGraph.read(pack)
                val data = requireNotNull(pack.bytes(plan.layers.first().texture,32 * 1024 * 1024)) {
                    "未找到可读取的主纹理"
                }
                SceneTexture.decode(data)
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
