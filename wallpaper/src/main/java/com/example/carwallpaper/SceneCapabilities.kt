package com.example.carwallpaper

import com.shanye.scene.SceneArchive

import java.io.File

/**
 * 读取 .mpkg 包内的场景线索，补足仅凭文件名/云端元数据无法判断的能力。
 *
 * - usesTimeOfDay：场景脚本读取 Wallpaper Engine 的 engine.timeOfDay，
 *   会自己按时段切换画面（比如宁静沙滩的日/夜贴图混合），应判为「自带日夜」。
 * - supportsCarNight：优化后的场景暴露 car_night 属性（0=日 1=夜），
 *   可由车机端按系统主题/跟随系统开关直接驱动日夜过渡。
 * - supportsCarTimeOfDay：发布中心自动适配后的场景暴露 car_time_of_day 属性
 *   （0..1 表示一天 24 小时），脚本优先读它、缺失时才回退 engine.timeOfDay。
 */
object SceneCapabilities {
    data class Capabilities(
        val usesTimeOfDay: Boolean,
        val supportsCarNight: Boolean,
        val supportsCarTimeOfDay: Boolean,
        /** 包里存在读取 g_AudioSpectrum 的着色器，渲染时喂 sendAudioData 才会响应音频。 */
        val audioReactive: Boolean = false,
    )

    private data class Cached(val length: Long, val mtime: Long, val result: Capabilities)

    private val cache = LinkedHashMap<String, Cached>()
    private val TIME_OF_DAY = Regex("engine\\s*\\.\\s*timeOfDay", RegexOption.IGNORE_CASE)
    private val CAR_NIGHT = Regex("car_night", RegexOption.IGNORE_CASE)
    private val CAR_TIME_OF_DAY = Regex("car_time_of_day", RegexOption.IGNORE_CASE)
    private val USER_PROPERTIES = Regex("userProperties", RegexOption.IGNORE_CASE)
    private const val MAX_SCENE_BYTES = 4 * 1024 * 1024
    private const val MAX_SHADER_BYTES = 512 * 1024
    private val AUDIO_SPECTRUM = "g_AudioSpectrum".toByteArray(Charsets.US_ASCII)

    @Synchronized
    fun capabilities(file: File): Capabilities {
        if (!file.isFile || file.length() <= 16) return Capabilities(false, false, false)
        val len = file.length()
        val mtime = file.lastModified()
        val path = file.absolutePath
        val hit = cache[path]
        if (hit != null && hit.length == len && hit.mtime == mtime) return hit.result
        val result = runCatching { detect(file) }.getOrDefault(Capabilities(false, false, false))
        if (cache.size >= 64) cache.remove(cache.keys.first())
        cache[path] = Cached(len, mtime, result)
        return result
    }

    fun usesTimeOfDay(file: File): Boolean = capabilities(file).usesTimeOfDay

    fun supportsCarNight(file: File): Boolean = capabilities(file).supportsCarNight

    fun supportsCarTimeOfDay(file: File): Boolean = capabilities(file).supportsCarTimeOfDay

    fun audioReactive(file: File): Boolean = capabilities(file).audioReactive

    private fun containsBytes(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }

    private fun detect(file: File): Capabilities {
        if (!SceneArchive.isPackage(file.name)) return Capabilities(false,false,false)
        SceneArchive(file).use { pack ->
            var budget = 4 * 1024 * 1024
            val audio = pack.entries.keys.any { name ->
                if (budget <= 0 || !(name.endsWith(".frag") || name.endsWith(".vert"))) false
                else {
                    val bytes = pack.bytes(name,minOf(budget,MAX_SHADER_BYTES)) ?: return@any false
                    budget -= bytes.size
                    containsBytes(bytes,AUDIO_SPECTRUM)
                }
            }
            val text = pack.bytes("scene.json",MAX_SCENE_BYTES)?.toString(Charsets.UTF_8).orEmpty()
            val time = TIME_OF_DAY.containsMatchIn(text)
            val hasProperties = USER_PROPERTIES.containsMatchIn(text)
            return Capabilities(
                usesTimeOfDay = time,
                supportsCarNight = hasProperties && CAR_NIGHT.containsMatchIn(text),
                supportsCarTimeOfDay = time || (hasProperties && CAR_TIME_OF_DAY.containsMatchIn(text)),
                audioReactive = audio || "Bar Count" in text || "audioamount" in text ||
                    "audioresponsive" in text.lowercase(),
            )
        }
    }
}
