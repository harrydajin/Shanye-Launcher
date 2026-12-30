package com.example.carlauncher.data

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

data class WallpaperItem(
    val id: String,
    val name: String,
    /** static / dynamic */
    val kind: String,
    /** album / usb */
    val source: String,
    val format: String,
    val filePath: String,
    val thumbPath: String,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val addedAt: Long = 0L
) {
    val isDynamic: Boolean get() = kind == WallpaperLibrary.KIND_DYNAMIC
}

data class ScanItem(
    val id: String,
    val name: String,
    val source: String,
    /** static / dynamic（疑似实况 JPG 或 MP4） */
    val kindHint: String,
    val format: String,
    val uriString: String? = null,
    val filePath: String? = null,
    val sizeBytes: Long = 0L,
    val detail: String = "",
    /** 明确不支持的原因；为空且点击导入时再校验编码/分辨率/时长等 */
    val incompatible: String = ""
) {
    val blocked: Boolean get() = incompatible.isNotBlank()
}

data class ScanResult(
    val items: List<ScanItem> = emptyList(),
    val message: String = ""
)

sealed class WallpaperImportResult {
    data class Ok(val item: WallpaperItem, val duplicate: Boolean = false) : WallpaperImportResult()
    data class Fail(val reason: String) : WallpaperImportResult()
}

/**
 * 本地壁纸库：静态图片与动态视频分区、U 盘/相册扫描、磁盘缩略图缓存、
 * 实况 JPG 视频轨道提取与不兼容提示。
 *
 * 导入后的静态图/动态 MP4 与封面都复制到应用内部目录，拔 U 盘或删源文件不影响已导入素材。
 * 动态壁纸导入沿用 NiSA 的保护性限制：H.264 普通 8-bit、≤1280×720、≤30fps、≤2 分钟、源文件≤100MB。
 */
object WallpaperLibrary {
    const val KIND_STATIC = "static"
    const val KIND_DYNAMIC = "dynamic"
    const val SOURCE_ALBUM = "album"
    const val SOURCE_USB = "usb"
    private const val PREVIEW_W = 480
    private const val PREVIEW_H = 270
    private const val MAX_STATIC_BYTES = 80L * 1024 * 1024
    private const val MAX_SCAN_FILES = 240

    val version = mutableStateOf(0)

    private val thumbMemory = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val previewMemory = object : LruCache<String, Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    /** 仅移除可重新生成的缓存引用。Compose 仍可能正在展示位图，不能 recycle。 */
    fun trimPreviews() {
        thumbMemory.evictAll()
        previewMemory.evictAll()
    }

    @Volatile
    private var cached: List<WallpaperItem>? = null

    private fun rootDir(ctx: Context): File =
        File(ctx.applicationContext.filesDir, "wallpaper_library")
    private fun staticDir(ctx: Context) = File(rootDir(ctx), "static").apply { mkdirs() }
    private fun dynamicDir(ctx: Context) = File(rootDir(ctx), "dynamic").apply { mkdirs() }
    private fun thumbDir(ctx: Context) = File(rootDir(ctx), "thumbs").apply { mkdirs() }
    private fun indexFile(ctx: Context) = File(rootDir(ctx), "library.json")

    fun items(ctx: Context): List<WallpaperItem> {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val out = ArrayList<WallpaperItem>()
            val f = indexFile(ctx)
            if (f.isFile) {
                runCatching {
                    val arr = JSONArray(f.readText())
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val item = WallpaperItem(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            kind = o.optString("kind", KIND_STATIC),
                            source = o.optString("source"),
                            format = o.optString("format"),
                            filePath = o.optString("filePath"),
                            thumbPath = o.optString("thumbPath"),
                            width = o.optInt("width", 0),
                            height = o.optInt("height", 0),
                            durationMs = o.optLong("durationMs", 0L),
                            sizeBytes = o.optLong("sizeBytes", 0L),
                            addedAt = o.optLong("addedAt", 0L)
                        )
                        if (item.id.isBlank() || item.filePath.isBlank()) continue
                        if (!File(item.filePath).isFile) continue
                        out += item
                    }
                }
            }
            val sorted = out.sortedByDescending { it.addedAt }
            cached = sorted
            return sorted
        }
    }

    fun items(ctx: Context, kind: String): List<WallpaperItem> =
        items(ctx).filter { it.kind == kind }

    private fun persist(ctx: Context, list: List<WallpaperItem>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("kind", item.kind)
                put("source", item.source)
                put("format", item.format)
                put("filePath", item.filePath)
                put("thumbPath", item.thumbPath)
                put("width", item.width)
                put("height", item.height)
                put("durationMs", item.durationMs)
                put("sizeBytes", item.sizeBytes)
                put("addedAt", item.addedAt)
            })
        }
        val f = indexFile(ctx)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(arr.toString())
        try {
            java.nio.file.Files.move(tmp.toPath(), f.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(tmp.toPath(), f.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        cached = list.sortedByDescending { it.addedAt }
        version.value++
    }

    fun coverForVideoPath(ctx: Context, videoPath: String): File? {
        val name = File(videoPath).nameWithoutExtension
        if (name.isBlank()) return null
        val f = File(thumbDir(ctx), "$name.jpg")
        return if (f.isFile && f.length() > 0L) f else null
    }

    fun slotOf(ctx: Context, item: WallpaperItem): List<String> {
        val out = ArrayList<String>(2)
        for ((label, night) in listOf("day" to false, "night" to true)) {
            val match = if (item.isDynamic) {
                Wallpaper.dynamicPath(ctx, night) == item.filePath
            } else {
                val uri = Wallpaper.uriString(ctx, night)
                uri == Uri.fromFile(File(item.filePath)).toString() ||
                    uri?.let { runCatching { Uri.parse(it).path }.getOrNull() } == item.filePath
            }
            if (match) out += label
        }
        return out
    }

    fun applyToSlot(ctx: Context, item: WallpaperItem, night: Boolean) {
        val file = File(item.filePath)
        if (!file.isFile) return
        if (item.isDynamic) {
            val cover = if (item.thumbPath.isNotBlank() && File(item.thumbPath).isFile) item.thumbPath else null
            Wallpaper.setDynamic(ctx, item.filePath, cover, night)
        } else {
            Wallpaper.set(ctx, Uri.fromFile(file), night)
        }
        version.value++
    }

    fun delete(ctx: Context, item: WallpaperItem) {
        if (item.isDynamic) Wallpaper.clearDynamicRefs(ctx, item.filePath, item.thumbPath)
        for (night in listOf(false, true)) {
            if (!item.isDynamic) {
                val uri = Wallpaper.uriString(ctx, night)
                val path = uri?.let { runCatching { Uri.parse(it).path }.getOrNull() }
                if (path == item.filePath) Wallpaper.clearStatic(ctx, night)
            }
        }
        runCatching { File(item.filePath).delete() }
        runCatching { if (item.thumbPath.isNotBlank()) File(item.thumbPath).delete() }
        thumbMemory.remove(item.thumbPath)
        persist(ctx, items(ctx).filterNot { it.id == item.id })
        Wallpaper.version.value++
    }

    // ---------------- 扫描 ----------------

    fun requiredAlbumPermissions(ctx: Context): Array<String> {
        return if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(
                android.Manifest.permission.READ_MEDIA_IMAGES,
                android.Manifest.permission.READ_MEDIA_VIDEO
            )
        } else {
            arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    suspend fun scan(ctx: Context, source: String): ScanResult = withContext(Dispatchers.IO) {
        when (source) {
            SOURCE_USB -> scanUsb(ctx)
            else -> scanAlbum(ctx)
        }
    }

    private fun scanAlbum(ctx: Context): ScanResult {
        val out = ArrayList<ScanItem>()
        val perms = requiredAlbumPermissions(ctx)
        val granted = perms.all {
            ctx.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (!granted) {
            return ScanResult(message = "需要相册读取权限：请先授予权限后再扫描相册")
        }
        var imageCount = 0
        var videoCount = 0
        runCatching {
            val proj = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.WIDTH,
                MediaStore.MediaColumns.HEIGHT,
                MediaStore.MediaColumns.DATE_ADDED
            )
            ctx.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val wCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
                val hCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
                while (c.moveToNext() && imageCount < 140) {
                    val id = c.getLong(idCol)
                    val name = c.getString(nameCol) ?: continue
                    val size = c.getLong(sizeCol)
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    val ext = name.substringAfterLast('.', "").lowercase()
                    val (kind, fmt, bad, detail) = classifyImage(name, ext, size)
                    out += ScanItem(
                        id = "album:$uri",
                        name = name,
                        source = SOURCE_ALBUM,
                        kindHint = kind,
                        format = fmt,
                        uriString = uri.toString(),
                        sizeBytes = size,
                        detail = detail,
                        incompatible = bad
                    )
                    imageCount++
                }
            }
            ctx.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                while (c.moveToNext() && videoCount < 80) {
                    val id = c.getLong(idCol)
                    val name = c.getString(nameCol) ?: continue
                    val size = c.getLong(sizeCol)
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    val ext = name.substringAfterLast('.', "").lowercase()
                    val (kind, fmt, bad, detail) = classifyVideo(name, ext, size)
                    out += ScanItem(
                        id = "album:$uri",
                        name = name,
                        source = SOURCE_ALBUM,
                        kindHint = kind,
                        format = fmt,
                        uriString = uri.toString(),
                        sizeBytes = size,
                        detail = detail,
                        incompatible = bad
                    )
                    videoCount++
                }
            }
        }.onFailure { e ->
            return ScanResult(message = "扫描相册失败：${e.message ?: "无法读取媒体库"}")
        }
        if (out.isEmpty()) {
            // 精简车机 ROM 可能没有媒体扫描服务，MediaStore 里查不到刚拷进去的照片；
            // 回落到常见相册目录直接扫描，避免“相册扫描”在这类设备上永远为空。
            val roots = listOf("Pictures", "DCIM", "Download")
                .map { File(android.os.Environment.getExternalStorageDirectory(), it) }
            for (dir in roots) {
                if (dir.isDirectory && dir.canRead() && out.size < MAX_SCAN_FILES) {
                    walkMedia(dir, 0, out, SOURCE_ALBUM)
                }
            }
        }
        return if (out.isEmpty()) {
            ScanResult(message = "相册里没有找到图片或视频")
        } else {
            ScanResult(items = out, message = "相册共找到 ${out.size} 个素材（图片 $imageCount · 视频 $videoCount）".let {
                if (imageCount + videoCount == 0) "相册目录共找到 ${out.size} 个素材" else it
            })
        }
    }

    private suspend fun scanUsb(ctx: Context): ScanResult {
        val root = UsbStorage.findRoot(ctx)
        if (root.isBlank()) return ScanResult(message = "未检测到 U 盘，请插入后重新扫描")
        val rootDir = File(root)
        if (!rootDir.isDirectory || !rootDir.canRead()) {
            return ScanResult(message = "U 盘挂载目录不可读：$root")
        }
        val out = ArrayList<ScanItem>()
        walkMedia(rootDir, 0, out, SOURCE_USB)
        val sorted = out.sortedWith(
            compareBy<ScanItem> { it.blocked }.thenByDescending { it.detail }
        )
        return if (sorted.isEmpty()) {
            ScanResult(message = "U 盘里没有找到可识别的图片或视频")
        } else {
            ScanResult(items = sorted, message = "U 盘共找到 ${sorted.size} 个素材（来源 ${rootDir.name}）")
        }
    }

    private fun walkMedia(
        dir: File,
        depth: Int,
        out: MutableList<ScanItem>,
        source: String
    ) {
        if (depth > 4 || out.size >= MAX_SCAN_FILES) return
        val list = runCatching { dir.listFiles() }.getOrNull() ?: return
        list.sortByDescending { it.lastModified() }
        for (f in list) {
            if (out.size >= MAX_SCAN_FILES) return
            if (f.isDirectory) {
                if (f.name.startsWith(".") || f.name.equals("Android", true)) continue
                walkMedia(f, depth + 1, out, source)
                continue
            }
            if (f.name.startsWith(".")) continue
            val ext = f.extension.lowercase()
            val size = f.length()
            if (size <= 0L) continue
            when (ext) {
                "jpg", "jpeg" -> {
                    val embedded = runCatching { WallpaperMp4Probe.findEmbeddedVideoOffset(f) >= 0L }
                        .getOrDefault(false)
                    val live = embedded && size <= WallpaperMp4Probe.MAX_BYTES
                    out += ScanItem(
                        id = "$source:${f.absolutePath}",
                        name = f.name,
                        source = source,
                        kindHint = if (live) KIND_DYNAMIC else KIND_STATIC,
                        format = if (live) "LIVE_JPG" else ext.uppercase(),
                        filePath = f.absolutePath,
                        sizeBytes = size,
                        detail = buildString {
                            append(if (live) "实况 JPG · 含视频轨道" else "静态图片")
                            append(" · ${fmtSize(size)}")
                        },
                        incompatible = if (embedded && size > WallpaperMp4Probe.MAX_BYTES)
                            "实况 JPG ${fmtSize(size)} 超过 100MB 上限" else ""
                    )
                }
                "png", "webp", "bmp" -> out += ScanItem(
                    id = "$source:${f.absolutePath}",
                    name = f.name,
                    source = source,
                    kindHint = KIND_STATIC,
                    format = ext.uppercase(),
                    filePath = f.absolutePath,
                    sizeBytes = size,
                    detail = "静态图片 · ${fmtSize(size)}"
                )
                "mp4", "m4v" -> out += ScanItem(
                    id = "$source:${f.absolutePath}",
                    name = f.name,
                    source = source,
                    kindHint = KIND_DYNAMIC,
                    format = ext.uppercase(),
                    filePath = f.absolutePath,
                    sizeBytes = size,
                    detail = "视频 · ${fmtSize(size)}（导入时校验编码/分辨率/帧率）"
                )
                "gif" -> out += ScanItem(
                    id = "$source:${f.absolutePath}",
                    name = f.name,
                    source = source,
                    kindHint = KIND_STATIC,
                    format = "GIF",
                    filePath = f.absolutePath,
                    sizeBytes = size,
                    detail = "GIF 动图",
                    incompatible = "GIF 动图暂不支持：请转为静态帧（JPG/PNG）或 H.264 MP4 动态壁纸"
                )
                "apng", "heic", "heif", "avif" -> out += ScanItem(
                    id = "$source:${f.absolutePath}",
                    name = f.name,
                    source = source,
                    kindHint = KIND_STATIC,
                    format = ext.uppercase(),
                    filePath = f.absolutePath,
                    sizeBytes = size,
                    detail = "${ext.uppercase()} 图片",
                    incompatible = "${ext.uppercase()} 格式暂不支持：请转为 JPG/PNG/WebP 静态图"
                )
                "mov", "mkv", "avi", "webm", "flv", "wmv", "ts", "3gp" -> out += ScanItem(
                    id = "$source:${f.absolutePath}",
                    name = f.name,
                    source = source,
                    kindHint = KIND_DYNAMIC,
                    format = ext.uppercase(),
                    filePath = f.absolutePath,
                    sizeBytes = size,
                    detail = "${ext.uppercase()} 视频",
                    incompatible = "仅支持 H.264 普通 MP4：${ext.uppercase()} 请先转换为 ≤720p、≤30fps 的 H.264 MP4"
                )
            }
        }
    }

    private fun classifyImage(name: String, ext: String, size: Long): ImageClass {
        return when (ext) {
            "jpg", "jpeg" -> ImageClass(KIND_STATIC, "JPG", "", "静态图片 · ${fmtSize(size)}")
            "png" -> ImageClass(KIND_STATIC, "PNG", "", "静态图片 · ${fmtSize(size)}")
            "webp" -> ImageClass(KIND_STATIC, "WEBP", "", "静态图片（若为动态 WebP 将无法导入）· ${fmtSize(size)}")
            "bmp" -> ImageClass(KIND_STATIC, "BMP", "", "静态图片 · ${fmtSize(size)}")
            "gif" -> ImageClass(
                KIND_STATIC, "GIF",
                "GIF 动图暂不支持：请转为静态帧（JPG/PNG）或 H.264 MP4 动态壁纸",
                "GIF 动图"
            )
            "apng", "heic", "heif", "avif" -> ImageClass(
                KIND_STATIC, ext.uppercase(),
                "${ext.uppercase()} 格式暂不支持：请转为 JPG/PNG/WebP 静态图",
                "${ext.uppercase()} 图片"
            )
            else -> ImageClass(KIND_STATIC, ext.uppercase(), "不支持的图片格式", name)
        }
    }

    private fun classifyVideo(name: String, ext: String, size: Long): ImageClass {
        return when (ext) {
            "mp4", "m4v" -> ImageClass(
                KIND_DYNAMIC, ext.uppercase(), "",
                "视频 · ${fmtSize(size)}（导入时校验编码/分辨率/帧率）"
            )
            else -> ImageClass(
                KIND_DYNAMIC, ext.uppercase(),
                "仅支持 H.264 普通 MP4：${ext.uppercase()} 请先转换为 ≤720p、≤30fps 的 H.264 MP4",
                "${ext.uppercase()} 视频"
            )
        }
    }

    private data class ImageClass(
        val kind: String,
        val format: String,
        val bad: String,
        val detail: String
    )

    // ---------------- 导入 ----------------

    suspend fun import(ctx: Context, scan: ScanItem, targetKind: String? = null): WallpaperImportResult =
        withContext(Dispatchers.IO) {
            if (scan.blocked) return@withContext WallpaperImportResult.Fail(scan.incompatible)
            val kind = targetKind ?: scan.kindHint
            when {
                scan.format == "LIVE_JPG" || (kind == KIND_DYNAMIC && scan.format in setOf("JPG", "JPEG")) ->
                    importDynamic(ctx, scan, liveJpg = true)
                kind == KIND_DYNAMIC -> importDynamic(ctx, scan, liveJpg = false)
                else -> importStatic(ctx, scan)
            }
        }

    private fun openSource(ctx: Context, scan: ScanItem): InputStream? {
        val uri = scan.uriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (uri != null) return runCatching { ctx.contentResolver.openInputStream(uri) }.getOrNull()
        val p = scan.filePath ?: return null
        return runCatching { FileInputStream(File(p)) }.getOrNull()
    }

    private fun idOf(scan: ScanItem, kind: String): String {
        val raw = "${scan.source}|${scan.uriString ?: scan.filePath}|${scan.sizeBytes}|$kind"
        val md = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        return md.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun importStatic(ctx: Context, scan: ScanItem): WallpaperImportResult {
        val ext = scan.name.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("jpg", "jpeg", "png", "webp", "bmp")) {
            return WallpaperImportResult.Fail("静态壁纸仅支持 JPG / PNG / WebP / BMP；${scan.format} 请先转换")
        }
        if (scan.sizeBytes > MAX_STATIC_BYTES) {
            return WallpaperImportResult.Fail("图片大小 ${fmtSize(scan.sizeBytes)}，超过 80MB 上限")
        }
        val id = idOf(scan, KIND_STATIC)
        items(ctx).firstOrNull { it.id == id && File(it.filePath).isFile }?.let {
            return WallpaperImportResult.Ok(it, duplicate = true)
        }
        val dst = File(staticDir(ctx), "$id.$ext")
        val tmp = File(dst.parentFile, "$id.tmp")
        try {
            val input = openSource(ctx, scan)
                ?: return WallpaperImportResult.Fail("无法读取源文件（权限不足或文件已被移除）")
            input.use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o) } }
            if (tmp.length() <= 0L) return WallpaperImportResult.Fail("图片文件为空")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return WallpaperImportResult.Fail("无法解析图片：文件可能损坏，或该图片实际编码与后缀不符")
            }
            if (bounds.outWidth > 12000 || bounds.outHeight > 12000) {
                return WallpaperImportResult.Fail("图片分辨率 ${bounds.outWidth}×${bounds.outHeight} 过大，请缩小后再导入")
            }
            if (dst.exists()) dst.delete()
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
                tmp.delete()
            }
            val thumb = File(thumbDir(ctx), "$id.jpg")
            val bmp = decodeFileScaled(dst, PREVIEW_W * 2, PREVIEW_H * 2)
                ?: return WallpaperImportResult.Fail("无法解码图片内容，请确认是静态 JPG/PNG/WebP")
            saveCenterCropJpeg(bmp, thumb, PREVIEW_W, PREVIEW_H)
            if (!bmp.isRecycled) bmp.recycle()
            if (!thumb.isFile || thumb.length() <= 0L) {
                return WallpaperImportResult.Fail("生成缩略图失败")
            }
            val item = WallpaperItem(
                id = id,
                name = scan.name,
                kind = KIND_STATIC,
                source = scan.source,
                format = ext.uppercase(),
                filePath = dst.absolutePath,
                thumbPath = thumb.absolutePath,
                width = bounds.outWidth,
                height = bounds.outHeight,
                sizeBytes = dst.length(),
                addedAt = System.currentTimeMillis()
            )
            persist(ctx, items(ctx) + item)
            return WallpaperImportResult.Ok(item)
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            return WallpaperImportResult.Fail("导入静态壁纸失败：${t.message ?: "未知错误"}")
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
        }
    }

    private fun importDynamic(ctx: Context, scan: ScanItem, liveJpg: Boolean): WallpaperImportResult {
        val id = idOf(scan, KIND_DYNAMIC)
        items(ctx).firstOrNull { it.id == id && File(it.filePath).isFile }?.let {
            return WallpaperImportResult.Ok(it, duplicate = true)
        }
        if (scan.sizeBytes > WallpaperMp4Probe.MAX_BYTES) {
            return WallpaperImportResult.Fail(
                "源文件 ${fmtSize(scan.sizeBytes)}，超过 100MB 上限"
            )
        }
        val dst = File(dynamicDir(ctx), "$id.mp4")
        val tmpMp4 = File(dynamicDir(ctx), "$id.tmp.mp4")
        val tmpSrc = File(dynamicDir(ctx), "$id.source.tmp")
        try {
            if (liveJpg) {
                val srcFile = materializeSource(ctx, scan, tmpSrc)
                    ?: return WallpaperImportResult.Fail("无法读取实况 JPG 源文件")
                val offset = WallpaperMp4Probe.findEmbeddedVideoOffset(srcFile)
                if (offset < 0L) {
                    return WallpaperImportResult.Fail(
                        "这张 JPG 中没有检测到实况照片视频轨道；普通 JPG 请导入到静态壁纸"
                    )
                }
                RandomAccessFile(srcFile, "r").use { raf ->
                    val len = raf.length()
                    raf.seek(offset)
                    val buf = ByteArray(256 * 1024)
                    var remaining = len - offset
                    FileOutputStream(tmpMp4).use { out ->
                        while (remaining > 0L) {
                            val n = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            remaining -= n
                        }
                    }
                }
                runCatching { tmpSrc.delete() }
                if (tmpMp4.length() <= 0L) {
                    return WallpaperImportResult.Fail("实况 JPG 中提取视频轨道失败")
                }
            } else {
                val input = openSource(ctx, scan)
                    ?: return WallpaperImportResult.Fail("无法读取视频源文件（权限不足或文件已被移除）")
                input.use { i -> FileOutputStream(tmpMp4).use { o -> i.copyTo(o) } }
            }
            val probe = WallpaperMp4Probe.probe(tmpMp4)
            if (!probe.ok) {
                return WallpaperImportResult.Fail(probe.reason)
            }
            if (dst.exists()) dst.delete()
            if (!tmpMp4.renameTo(dst)) {
                tmpMp4.copyTo(dst, overwrite = true)
                tmpMp4.delete()
            }
            val thumb = File(thumbDir(ctx), "$id.jpg")
            val frame = videoFrameFile(dst, 1000L) ?: videoFrameFile(dst, 0L)
                ?: run {
                    runCatching { dst.delete() }
                    return WallpaperImportResult.Fail("系统无法解码该视频画面，请确认是 H.264 8bit、720p 以内 MP4")
                }
            saveCenterCropJpeg(frame, thumb, PREVIEW_W, PREVIEW_H)
            if (!frame.isRecycled) frame.recycle()
            if (!thumb.isFile || thumb.length() <= 0L) {
                runCatching { dst.delete() }
                return WallpaperImportResult.Fail("生成动态壁纸封面失败")
            }
            val item = WallpaperItem(
                id = id,
                name = scan.name,
                kind = KIND_DYNAMIC,
                source = scan.source,
                format = if (liveJpg) "LIVE_JPG" else "MP4",
                filePath = dst.absolutePath,
                thumbPath = thumb.absolutePath,
                width = probe.width,
                height = probe.height,
                durationMs = probe.durationMs,
                sizeBytes = dst.length(),
                addedAt = System.currentTimeMillis()
            )
            persist(ctx, items(ctx) + item)
            return WallpaperImportResult.Ok(item)
        } catch (t: Throwable) {
            runCatching { tmpMp4.delete() }
            runCatching { tmpSrc.delete() }
            return WallpaperImportResult.Fail("导入动态壁纸失败：${t.message ?: "未知错误"}")
        } finally {
            // 失败分支提前 return 时也清掉临时文件；成功并已改名时 delete 是空操作
            runCatching { if (tmpMp4.exists()) tmpMp4.delete() }
            runCatching { if (tmpSrc.exists()) tmpSrc.delete() }
        }
    }

    private fun materializeSource(ctx: Context, scan: ScanItem, tmp: File): File? {
        val local = scan.filePath?.let { File(it).takeIf { f -> f.isFile } }
        if (local != null) {
            if (local.absolutePath == tmp.absolutePath) return local
            // 直接返回源文件，调用方只读
            return local
        }
        val input = openSource(ctx, scan) ?: return null
        input.use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o) } }
        return if (tmp.isFile) tmp else null
    }

    // ---------------- 缩略图与预览 ----------------

    fun thumb(ctx: Context, item: WallpaperItem): Bitmap? {
        val key = item.thumbPath
        thumbMemory.get(key)?.let { if (!it.isRecycled) return it }
        if (key.isNotBlank()) {
            val f = File(key)
            if (f.isFile) {
                decodeFileScaled(f, PREVIEW_W, PREVIEW_H)?.let {
                    thumbMemory.put(key, it)
                    return it
                }
            }
        }
        // 封面丢了：从原图或视频首帧重建并落盘
        val rebuilt = if (item.isDynamic) {
            val frame = videoFrameFile(File(item.filePath), 1000L) ?: videoFrameFile(File(item.filePath), 0L)
            frame
        } else decodeFileScaled(File(item.filePath), PREVIEW_W, PREVIEW_H)
        if (rebuilt != null && key.isNotBlank()) {
            runCatching { saveCenterCropJpeg(rebuilt, File(key), PREVIEW_W, PREVIEW_H) }
            thumbMemory.put(key, rebuilt)
        }
        return rebuilt
    }

    suspend fun preview(ctx: Context, scan: ScanItem): Bitmap? = withContext(Dispatchers.IO) {
        previewMemory.get(scan.id)?.let { if (!it.isRecycled) return@withContext it }
        if (scan.blocked) return@withContext null
        val bmp = when {
            scan.kindHint == KIND_DYNAMIC && scan.format !in setOf("LIVE_JPG", "JPG", "JPEG") -> {
                val uri = scan.uriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
                if (uri != null) videoFrameUri(ctx, uri) else videoFrameFile(File(scan.filePath.orEmpty()), 0L)
            }
            scan.uriString != null -> decodeUriScaled(ctx, Uri.parse(scan.uriString), PREVIEW_W, PREVIEW_H)
            scan.filePath != null -> decodeFileScaled(File(scan.filePath), PREVIEW_W, PREVIEW_H)
            else -> null
        } ?: return@withContext null
        val cropped = centerCrop(bmp, PREVIEW_W, PREVIEW_H)
        if (cropped !== bmp) bmp.recycle()
        previewMemory.put(scan.id, cropped)
        cropped
    }

    private fun decodeFileScaled(file: File, wantW: Int, wantH: Int): Bitmap? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }.onFailure { return null }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= wantW && bounds.outHeight / (sample * 2) >= wantH) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
    }

    private fun decodeUriScaled(ctx: Context, uri: Uri, wantW: Int, wantH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        }.onFailure { return null }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= wantW && bounds.outHeight / (sample * 2) >= wantH) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

    private fun videoFrameFile(file: File, atMs: Long): Bitmap? {
        if (!file.isFile) return null
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            mmr.getFrameAtTime(atMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: mmr.getFrameAtTime()
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun videoFrameUri(ctx: Context, uri: Uri): Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(ctx, uri)
            mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: mmr.getFrameAtTime()
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun centerCrop(src: Bitmap, dstW: Int, dstH: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return src
        val scale = maxOf(dstW.toFloat() / w, dstH.toFloat() / h)
        val dx = (w * scale - dstW) / 2f
        val dy = (h * scale - dstH) / 2f
        val out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.translate(-dx, -dy)
        canvas.scale(scale, scale)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }

    private fun saveCenterCropJpeg(src: Bitmap, dst: File, dstW: Int, dstH: Int) {
        dst.parentFile?.mkdirs()
        val cropped = centerCrop(src, dstW, dstH)
        try {
            FileOutputStream(dst).use { out ->
                cropped.compress(Bitmap.CompressFormat.JPEG, 84, out)
            }
        } finally {
            if (cropped !== src && !cropped.isRecycled) cropped.recycle()
        }
    }

    private fun fmtSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> "%.1fMB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.0fKB".format(bytes / 1024.0)
        else -> "${bytes}B"
    }
}