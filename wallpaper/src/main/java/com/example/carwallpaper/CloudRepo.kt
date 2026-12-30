package com.example.carwallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.carshared.ServiceConfigWire
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class CloudWallpaper(
    val id: String,
    val title: String,
    val description: String,
    val kind: String,
    val url: String,
    val previewUrl: String,
    val size: Long,
    val sha256: String,
    val dayNightNative: Boolean = false,
    val dayNightPhases: List<String> = emptyList(),
    val hasMusic: Boolean = false,
    val category: String = "",
) {
    val isVideo: Boolean get() = kind.equals("video", ignoreCase = true) || VideoWallpaper.isVideoPath(url)

    /** 云端文件落盘后缀：图片、富士山 zip、视频保留 mp4 等原后缀。 */
    val fileExt: String get() {
        if (isVideo) return VideoWallpaper.fileExtension(url).ifEmpty { "mp4" }
        if (kind == "mtfuji") return "zip"
        return VideoWallpaper.fileExtension(url)
    }
}

/**
 * 山野壁纸云端仓库客户端。
 *
 * 仓库是服务器上的静态目录（/car/wallpapers/）：
 *   catalog.json  -> 壁纸清单
 *   <id>.jpg / <id>.mp4 / <id>.zip -> 图片、视频或富士山壁纸
 *   <id>.jpg      -> 640x360 预览图
 * 车机只读清单、按需下载到 files/wallpapers/cloud_<id>.<ext>，删除本地文件不影响云端。
 *
 * 安全约束：清单项必须有合法 id、有效 SHA-256 与大小；下载全程限制体积并校验摘要；
 * 自建服务使用系统信任的 HTTPS 证书；预览缓存文件名按清洗后的 id 生成。
 */
object CloudRepo {
    private const val PROVIDER_CONFIG_URI = "content://com.example.carlauncher.serverconfig/config"

    private const val MAX_CATALOG_BYTES = 2L * 1024 * 1024
    private const val MAX_PREVIEW_BYTES = 2L * 1024 * 1024
    private const val MAX_PACKAGE_BYTES = 200L * 1024 * 1024

    private val SAFE_ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val SHA256_RE = Regex("^[0-9a-fA-F]{64}$")

    /**
     * 仅从同签名桌面读取用户已保存的自建地址。
     */
    private fun sharedConfig(ctx: Context?): ServiceConfigWire.Resolved? {
        if (ctx == null) return null
        if (!com.example.carshared.ServiceHost.trusted(ctx)) return null
        return runCatching {
            ctx.contentResolver.query(
                Uri.parse(PROVIDER_CONFIG_URI), arrayOf("config"), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) ServiceConfigWire.selfHosted(ServiceConfigWire.parse(c.getString(0))) else null
            }
        }.getOrNull()
    }

    /** 未登录账号且未启用自建服务时，统一返回需要登录/自建服务的提示。 */
    fun accessBlockedMessage(ctx: Context?): String? {
        val config = sharedConfig(ctx)
        if (config == null || config.voiceToken.isBlank()) return ServiceConfigWire.LOGIN_OR_SELF_HOSTED
        return if (config.contentBase.isBlank()) "请在桌面自建服务中启用内容资源" else null
    }

    private fun contentBase(ctx: Context?): String =
        sharedConfig(ctx)?.takeIf { it.voiceToken.isNotBlank() }?.contentBase.orEmpty()
    fun baseUrl(ctx: Context?): String {
        val root = contentBase(ctx)
        return if (root.isBlank()) "" else "$root/car/wallpapers"
    }

    private fun resolveUrl(base: String, raw: String): String {
        val u = raw.trim()
        if (u.isEmpty()) return ""
        val b = Uri.parse(base)
        val baseOrigin = "${b.scheme}://${b.authority}"
        val target: Uri = when {
            u.startsWith("/") -> Uri.parse(baseOrigin + u)
            u.startsWith("http://", true) || u.startsWith("https://", true) -> {
                val t = Uri.parse(u)
                val path = t.encodedPath ?: ""
                if (t.host != b.host && !path.contains("/car/wallpapers/")) return ""
                // 统一改投当前仓库的协议与主机，避免旧清单把下载降级回明文 HTTP
                Uri.parse(baseOrigin + path + (t.encodedQuery?.let { "?$it" } ?: ""))
            }
            else -> Uri.parse("$base/${u.trimStart('/')}")
        }
        if (target.scheme != "http" && target.scheme != "https") return ""
        if (target.authority != b.authority) return ""
        val path = target.encodedPath ?: ""
        if (path.contains("..")) return ""
        return target.toString()
    }

    fun fetchCatalog(ctx: Context): List<CloudWallpaper> {
        accessBlockedMessage(ctx)?.let { throw IllegalStateException(it) }
        val base = baseUrl(ctx)
        if (base.isBlank()) throw IllegalStateException("未配置内容资源服务，云端壁纸已关闭")
        val catalogUrl = "$base/catalog.json"
        val conn = openHttp(ctx, catalogUrl, 8_000, 10_000).apply {
            requestMethod = "GET"
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = conn.responseCode
            if (code == 401 || code == 403) throw IllegalStateException(ServiceConfigWire.LOGIN_OR_SELF_HOSTED)
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val body = conn.inputStream.use { input -> readTextBounded(input, MAX_CATALOG_BYTES) }
            val root = JSONObject(body)
            val arr = root.optJSONArray("wallpapers") ?: return emptyList()
            val out = ArrayList<CloudWallpaper>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (!SAFE_ID.matches(id)) continue
                val url = resolveUrl(base, o.optString("url").trim())
                if (url.isEmpty()) continue
                val sha = o.optString("sha256").trim()
                val size = o.optLong("size", -1L)
                if (!SHA256_RE.matches(sha) || size <= 0L || size > MAX_PACKAGE_BYTES) continue
                val previewUrl = resolveUrl(base, o.optString("previewUrl").trim())
                val kind = when {
                    o.optString("kind") == "mtfuji" && VideoWallpaper.fileExtension(url) == "zip" -> "mtfuji"
                    VideoWallpaper.isVideoPath(url) -> "video"
                    MediaFormat.isPhoto(url) -> "image"
                    VideoWallpaper.fileExtension(url) == "mpkg" -> "mpkg"
                    else -> continue
                }
                val dn = o.optJSONObject("dayNight")
                var native = kind == "mpkg" && dn?.optBoolean("native", false) == true
                val phases = ArrayList<String>()
                val phaseArr = dn?.optJSONArray("phases")
                if (phaseArr != null) {
                    for (j in 0 until phaseArr.length()) {
                        val p = phaseArr.optString(j).trim().lowercase()
                        if (p.isNotEmpty() && !phases.contains(p)) phases.add(p)
                    }
                }
                if (kind == "mtfuji") {
                    native = true
                    if (phases.isEmpty()) {
                        phases.add("day")
                        phases.add("dusk")
                        phases.add("night")
                    }
                } else if (native && phases.isEmpty()) {
                    phases.add("day")
                    phases.add("night")
                }
                out.add(
                    CloudWallpaper(
                        id = id,
                        title = o.optString("title").trim().ifEmpty { id },
                        description = o.optString("description").trim(),
                        kind = kind,
                        url = url,
                        previewUrl = previewUrl,
                        size = size,
                        sha256 = sha,
                        dayNightNative = native,
                        dayNightPhases = phases,
                        hasMusic = o.optBoolean("hasMusic", false),
                        category = o.optString("category").trim(),
                    )
                )
            }
            return out
        } finally {
            conn.disconnect()
        }
    }

    /** 预览图缓存：先读 cacheDir，再按需从服务器拉一张，失败返回 null 让界面用兜底色块 */
    fun loadPreview(ctx: Context, item: CloudWallpaper, force: Boolean = false): Bitmap? {
        val safeId = item.id.takeIf { SAFE_ID.matches(it) } ?: return null
        val dir = File(ctx.cacheDir, "cloud_previews").apply { mkdirs() }
        val cache = File(dir, "$safeId.jpg")
        if (force || !cache.exists() || cache.length() < 512) {
            if (item.previewUrl.isBlank() || !sameOrigin(ctx, item.previewUrl)) return null
            val tmp = File(dir, "$safeId.jpg.${System.nanoTime()}.part")
            val ok = runCatching {
                val conn = openHttp(ctx, item.previewUrl, 6_000, 8_000).apply {
                    setRequestProperty("Cache-Control", "no-cache")
                }
                try {
                    if (conn.responseCode !in 200..299) return@runCatching false
                    conn.inputStream.use { input ->
                        FileOutputStream(tmp).use { fos ->
                            val buf = ByteArray(32 * 1024)
                            var total = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                total += n
                                if (total > MAX_PREVIEW_BYTES) throw IOException("预览图超过大小上限")
                                fos.write(buf, 0, n)
                            }
                        }
                    }
                    if (tmp.length() < 512) {
                        false
                    } else {
                        if (cache.exists()) cache.delete()
                        tmp.renameTo(cache) || runCatching {
                            tmp.copyTo(cache, overwrite = true); tmp.delete(); true
                        }.getOrDefault(false)
                    }
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)
            tmp.delete()
            if (!ok && !cache.exists()) return null
        }
        if (!cache.exists()) return null
        return runCatching { BitmapFactory.decodeFile(cache.absolutePath) }.getOrNull()
    }

    /**
     * 下载场景包到 .part 临时文件，进度 0..100。
     * 强制要求预期大小与 SHA-256，超限或校验失败时删除临时文件并抛异常。
     */
    fun download(
        ctx: Context,
        url: String,
        out: File,
        expectedSize: Long,
        expectedSha256: String,
        onProgress: (Int) -> Unit,
    ): Boolean {
        if (expectedSize <= 0L || expectedSize > MAX_PACKAGE_BYTES) {
            throw IllegalArgumentException("壁纸文件大小无效")
        }
        accessBlockedMessage(ctx)?.let { throw IllegalStateException(it) }
        if (!SHA256_RE.matches(expectedSha256)) throw IllegalArgumentException("壁纸缺少有效校验值")
        if (!sameOrigin(ctx, url)) throw IllegalArgumentException("壁纸地址不在当前服务器")
        out.parentFile?.mkdirs()
        val conn = openHttp(ctx, url, 10_000, 30_000).apply {
            setRequestProperty("Cache-Control", "no-cache")
        }
        var success = false
        try {
            val code = conn.responseCode
            if (code == 401 || code == 403) throw IllegalStateException(ServiceConfigWire.LOGIN_OR_SELF_HOSTED)
            if (code != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("HTTP $code")
            }
            val total = conn.contentLengthLong
            if (total > 0 && total != expectedSize) {
                throw IllegalStateException("文件大小不符")
            }
            val md = MessageDigest.getInstance("SHA-256")
            var read = 0L
            var lastPct = -2
            conn.inputStream.use { input ->
                FileOutputStream(out).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        read += n
                        if (read > expectedSize || read > MAX_PACKAGE_BYTES) {
                            throw IOException("文件超过大小上限")
                        }
                        fos.write(buf, 0, n)
                        md.update(buf, 0, n)
                        val p = ((read * 100) / expectedSize).toInt().coerceIn(0, 100)
                        if (p != lastPct) {
                            lastPct = p
                            onProgress(p)
                        }
                    }
                }
            }
            if (read != expectedSize) throw IOException("文件不完整")
            val actual = md.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                throw IOException("文件校验不通过")
            }
            success = true
            return true
        } finally {
            conn.disconnect()
            if (!success) out.delete()
        }
    }

    private fun openHttp(ctx: Context, url: String, connectMs: Int, readMs: Int): HttpURLConnection {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectMs
            readTimeout = readMs
            instanceFollowRedirects = false
            useCaches = false
            ServiceConfigWire.tokenFor(sharedConfig(ctx), url, content = true).takeIf { it.isNotEmpty() }?.let {
                setRequestProperty("X-CarCloud-Token", it)
            }
        }
        return conn
    }

    private fun sameOrigin(ctx: Context, url: String): Boolean = runCatching {
        val target = Uri.parse(url)
        val base = Uri.parse(baseUrl(ctx))
        (target.scheme == "http" || target.scheme == "https") &&
            target.scheme == base.scheme &&
            target.authority == base.authority &&
            target.encodedPath?.contains("..") != true
    }.getOrDefault(false)


    private fun readTextBounded(input: java.io.InputStream, limit: Long): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) throw IOException("响应体超过大小上限")
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}