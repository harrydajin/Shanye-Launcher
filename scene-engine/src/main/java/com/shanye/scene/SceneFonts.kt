package com.shanye.scene

import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import java.nio.ByteBuffer

/** Read a small number of embedded single-face fonts. No file paths, downloads or font installation. */
internal class SceneFonts(private val pack: SceneArchive) {
    private val cache = HashMap<String,Typeface?>()
    private var remaining = 2 * 1024 * 1024

    fun face(path: String): Typeface? {
        // Below API 29 text is still drawn using the renderer's system font.
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        if (path in cache) return cache[path]
        if (cache.size >= 6 || !path.startsWith("fonts/") ||
            !(path.endsWith(".ttf") || path.endsWith(".otf"))) return null
        val bytes = pack.bytes(path,minOf(remaining,1024*1024)) ?: return null
        remaining -= bytes.size
        val result = if (!validDirectory(bytes)) null else try {
            val data = ByteBuffer.allocateDirect(bytes.size)
            data.put(bytes).rewind()
            val family = FontFamily.Builder(Font.Builder(data).build()).build()
            Typeface.CustomFallbackBuilder(family).build()
        } catch (_: Exception) { null }
        cache[path] = result
        return result
    }

    companion object {
        internal fun validDirectory(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            val data = ByteBuffer.wrap(bytes)
            if (data.int !in listOf(0x00010000,0x4f54544f)) return false
            val count = data.short.toInt()
            val end = 12+16*count
            if (count !in 3..96 || end > bytes.size) return false
            val tags = HashSet<Int>()
            for (i in 0 until count) {
                val at = 12 + 16*i
                if (!tags.add(data.getInt(at))) return false
                val start = data.getInt(at+8)
                val length = data.getInt(at+12)
                if (start !in end..bytes.size || length !in 0..bytes.size-start) return false
            }
            return tags.containsAll(listOf(0x636d6170,0x68656164,0x6d617870)) // cmap, head, maxp
        }
    }
}
