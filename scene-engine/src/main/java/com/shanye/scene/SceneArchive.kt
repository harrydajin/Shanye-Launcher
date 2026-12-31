package com.shanye.scene

import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import org.json.JSONObject

/** Read only the slices we actually use. Package paths are never filesystem paths. */
class SceneArchive(file: File) : Closeable {
    data class Entry(val offset: Long, val length: Int)
    private val stream = RandomAccessFile(file, "r")
    val entries: Map<String,Entry>
    init {
        try {
            val length = stream.length()
            val raw = LinkedHashMap<String,Entry>()
            DataInputStream(file.inputStream().buffered()).use { input ->
                fun word() = Integer.reverseBytes(input.readInt())
                require(word() == 8 && input.readInt() == 0x504b474d)
                input.readInt()
                val count = word()
                require(count in 1..32768)
                var cursor = 16L
                repeat(count) {
                    val n = word()
                    require(n in 1..1024)
                    cursor += n + 12
                    require(cursor <= length && cursor <= 4 * 1024 * 1024)
                    val name = normal(ByteArray(n).also(input::readFully).toString(Charsets.UTF_8))
                    val offset = word().toLong() and 0xffffffffL
                    val len = word()
                    require(len >= 0 && name.isNotBlank() && '\u0000' !in name)
                    raw.putIfAbsent(name, Entry(offset, len))
                }
                require(raw.values.any { it.length > 0 })
                entries = raw.mapValues { (_, e) ->
                    require(cursor + e.offset + e.length <= length)
                    Entry(e.offset + cursor, e.length)
                }
            }
        } catch (t: Throwable) {
            stream.close()
            throw t
        }
    }
    fun bytes(path: String, limit: Int): ByteArray? {
        val entry = entries[normal(path)] ?: return null
        if (entry.length !in 1..limit) return null
        stream.seek(entry.offset)
        return ByteArray(entry.length).also(stream::readFully)
    }
    private var jsonBudget = 12 * 1024 * 1024
    fun json(path: String): JSONObject? {
        val buf = bytes(path, minOf(4 * 1024 * 1024, jsonBudget)) ?: return null
        jsonBudget -= buf.size
        return JSONObject(buf.toString(Charsets.UTF_8).trimStart('\ufeff'))
    }
    private val project by lazy { runCatching { json("project.json") }.getOrNull() ?: JSONObject() }
    fun projectString(key: String, locale: Locale = Locale.getDefault()): String? {
        val value = project.opt(key)
        val text = when (value) {
            is String -> value
            is JSONObject -> listOf(locale.toLanguageTag(),locale.language,"en","default")
                .mapNotNull { value.opt(it) as? String }.firstOrNull()
            else -> null
        } ?: return null
        val language = project.optJSONObject("general")?.optJSONObject("localization")
        val translated = language?.optJSONObject(locale.language)?.optString(text)?.takeIf { it.isNotEmpty() }
        return (translated ?: text).filter { !it.isISOControl() }.trim().take(120).ifBlank { null }
    }
    fun properties(): JSONObject = project.optJSONObject("general")?.optJSONObject("properties") ?: JSONObject()

    internal fun scenePath(): String {
        if ("scene.json" in entries) return "scene.json"
        val name = normal(project.optString("file"))
        return if (name.endsWith(".json") && name in entries && name != "project.json") name else "scene.json"
    }

    fun video(): Entry? {
        if (scenePath() in entries) return null
        return entries.filter { hasVideoExtension(it.key) }.values.maxByOrNull { it.length }
    }
    override fun close() = stream.close()
    fun validateScene() {
        val plan = SceneGraph.read(this)
        if (plan.mesh != null) return
        val data = requireNotNull(bytes(plan.layers.first().texture,32 * 1024 * 1024)) {
            "未找到可读取的主纹理"
        }
        SceneTexture.decode(data)
    }
    companion object {
        private val VIDEO_EXTS = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp")

        fun fileExtension(path: String?): String {
            if (path.isNullOrBlank()) return ""
            val name = path.substringAfterLast('/').substringBefore('?').substringBefore('#')
            val dot = name.lastIndexOf('.')
            if (dot <= 0 || dot == name.length - 1) return ""
            return name.substring(dot + 1).lowercase()
        }

        fun hasVideoExtension(path: String?) = fileExtension(path) in VIDEO_EXTS

        fun isPackage(path: String?) = path?.endsWith(".mpkg",true) == true
        fun normal(name: String) = name.replace('\\','/').removePrefix("./").lowercase(Locale.ROOT)
        fun preview(file: File): ByteArray? = SceneArchive(file).use { pack ->
            val key = pack.entries.keys.firstOrNull { it in setOf("preview.jpg","preview.jpeg","preview.png","preview.gif","preview.webp") }
                ?: pack.projectString("preview") ?: return null
            pack.bytes(key, 8 * 1024 * 1024)
        }
        private data class CachedVideo(val size: Long, val modified: Long, val range: Entry?)
        private val cache = LinkedHashMap<String,CachedVideo>()
        @Synchronized fun videoRange(path: String?): Entry? {
            if (path == null || !isPackage(path) || !path.startsWith("/")) return null
            val file = File(path)
            val size = file.length()
            val time = file.lastModified()
            cache[path]?.let { if (it.size == size && it.modified == time) return it.range }
            if (!file.isFile) return null
            val entry = runCatching { SceneArchive(file).use { it.video() } }.getOrNull()
            if (cache.size >= 64) cache.remove(cache.keys.first())
            cache[path] = CachedVideo(size,time,entry)
            return entry
        }
    }
}
