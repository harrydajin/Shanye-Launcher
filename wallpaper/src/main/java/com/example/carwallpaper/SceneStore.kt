package com.example.carwallpaper

import com.shanye.scene.SceneArchive

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream

/** 系统图片、视频及内置昼夜场景的选择和导入。 */
object SceneStore {
    private const val TAG = "CarWallpaper"
    const val PREFS = "wallpaper_scene"
    const val KEY_SCENE = "scene_file"
    const val KEY_TITLE = "scene_title"
    const val KEY_ENABLED = "wallpaper_enabled"
    const val DEFAULT_ASSET = "wallpapers/mtfuji/day.jpg"

    /** 山野壁纸总开关：关闭后桌面使用自己的静态/主题壁纸 */
    fun isEnabled(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun isSpecialPath(path: String?): Boolean = path?.startsWith("special:") == true

    /** 当前选择：特殊内置场景返回 special: 标识，其余统一解析成可读文件绝对路径 */
    fun currentKey(ctx: Context): String {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val v = sp.getString(KEY_SCENE, null)
        if (!v.isNullOrEmpty() && (isSpecialPath(v) || (MediaFormat.isStandardMedia(v) || SceneArchive.isPackage(v)))) {
            if (isSpecialPath(v)) return v
            if (v.startsWith("/")) {
                val f = File(v)
                if (f.exists() && f.length() > 1024) return f.absolutePath
            } else {
                runCatching { return ensureAsset(ctx, normalizedAssetRel(v)).absolutePath }
                    .onFailure { Log.w(TAG, "asset scene missing: $v") }
            }
        }
        MtFujiScene.ensureSeeded(ctx)
        if (MtFujiScene.isInstalled(ctx)) return MtFujiScene.PATH
        return ensureAsset(ctx, DEFAULT_ASSET).absolutePath
    }

    fun currentFile(ctx: Context): File {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val v = sp.getString(KEY_SCENE, null)
        if (!v.isNullOrEmpty() && (isSpecialPath(v) || (MediaFormat.isStandardMedia(v) || SceneArchive.isPackage(v)))) {
            if (isSpecialPath(v)) return ensureAsset(ctx, DEFAULT_ASSET)
            if (v.startsWith("/")) {
                val f = File(v)
                if (f.exists() && f.length() > 1024) return f
            } else {
                runCatching { return ensureAsset(ctx, normalizedAssetRel(v)) }
                    .onFailure { Log.w(TAG, "asset scene missing: $v") }
            }
        }
        return ensureAsset(ctx, DEFAULT_ASSET)
    }

    fun currentTitle(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TITLE, null) ?: MtFujiScene.TITLE

    /** 内置资源路径统一去掉 "assets/" 前缀，方便交给 AssetManager */
    fun normalizedAssetRel(path: String): String = path.removePrefix("assets/")

    /**
     * 把列表里的路径（内置相对路径或导入的绝对路径）解析成实际可读文件。
     * 内置场景会按需从 assets 复制到 files/wallpapers。
     */
    fun resolveFile(ctx: Context, path: String): File? {
        if (path.isBlank() || (!MediaFormat.isStandardMedia(path) && !SceneArchive.isPackage(path))) return null
        if (path.startsWith("/")) {
            val f = File(path)
            return if (f.exists() && f.length() > 1024) f else null
        }
        return runCatching { ensureAsset(ctx, normalizedAssetRel(path)) }.getOrNull()
    }

    /** 用户导入或从云端下载的本地场景文件（不含内置场景） */
    fun importedFiles(ctx: Context): List<File> {
        val dir = File(ctx.filesDir, "wallpapers")
        return dir.listFiles()
            ?.filter {
                it.isFile && (MediaFormat.isStandardMedia(it.name) || SceneArchive.isPackage(it.name)) && it.length() > 1024 &&
                    (it.name.startsWith("import_") || it.name.startsWith("cloud_"))
            }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun isCloudFile(file: File): Boolean = file.name.startsWith("cloud_")
    fun isImportedFile(file: File): Boolean = file.name.startsWith("import_")

    private fun cloudIdOf(file: File): String =
        file.name.removePrefix("cloud_").substringBeforeLast('.')

    fun cloudFile(ctx: Context, id: String, ext: String = "mpkg"): File {
        val dir = File(ctx.filesDir, "wallpapers").apply { mkdirs() }
        val safeExt = ext.lowercase().replace(Regex("[^a-z0-9]"), "").ifEmpty { "jpg" }
        return File(dir, "cloud_${id.replace(Regex("[^A-Za-z0-9._\\-]"), "_")}.$safeExt")
    }

    fun saveCloudMeta(
        ctx: Context,
        id: String,
        title: String,
        dayNightNative: Boolean = false,
        dayNightPhases: List<String> = emptyList(),
        category: String = "",
    ) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("cloud_title_$id", title)
            .putBoolean("cloud_native_$id", dayNightNative)
            .putString("cloud_phases_$id", dayNightPhases.joinToString(","))
            .putString("cloud_category_$id", category.trim())
            .apply()
    }

    fun saveCloudCategory(ctx: Context, id: String, category: String) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("cloud_category_$id", category.trim())
            .apply()
    }

    fun cloudCategoryById(ctx: Context, id: String): String =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("cloud_category_$id", null)
            ?.trim()
            .orEmpty()

    fun cloudCategory(ctx: Context, file: File): String =
        if (isCloudFile(file)) cloudCategoryById(ctx, cloudIdOf(file)) else ""

    fun categoryForPath(ctx: Context, path: String): String = when {
        path == MtFujiScene.PATH -> cloudCategoryById(ctx, "mtfuji").ifBlank { "风景" }
        path.startsWith("/") && StudioScenes.title(File(path)) != null -> "风景"
        path.startsWith("/") -> cloudCategory(ctx, File(path))
        else -> ""
    }

    fun cloudSupportsNative(ctx: Context, file: File): Boolean {
        if (!isCloudFile(file)) return false
        val id = cloudIdOf(file)
        return ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("cloud_native_$id", false)
    }

    fun cloudDayNightPhases(ctx: Context, file: File): List<String> {
        if (!isCloudFile(file)) return emptyList()
        val id = cloudIdOf(file)
        return ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("cloud_phases_$id", null)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
    }

    private fun cloudTitle(ctx: Context, file: File): String {
        val id = cloudIdOf(file)
        return ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("cloud_title_$id", null)
            ?.takeIf { it.isNotBlank() }
            ?: id
    }

    fun localTitle(ctx: Context, file: File): String =
        StudioScenes.title(file) ?: if (isCloudFile(file)) cloudTitle(ctx, file) else importedTitle(file)

    /** 删除本地导入/云端下载的壁纸；启用壁纸时正在使用的壁纸返回 false，由界面提示先切换 */
    fun deleteLocal(ctx: Context, file: File): Boolean {
        if (!isCloudFile(file) && !isImportedFile(file)) return false
        if (!file.exists()) return false
        val selected = selectedRel(ctx)
        val isSelected = selected == file.absolutePath ||
            (selected != null && normalizedAssetRel(selected) == normalizedAssetRel(file.absolutePath))
        if (isEnabled(ctx) && isSelected) return false
        val ok = runCatching { file.delete() }.getOrDefault(false)
        if (ok) {
            VideoCompatibility.proxy(file).delete()
            val ed = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            if (isCloudFile(file)) {
                val cid = cloudIdOf(file)
                ed.remove("cloud_title_$cid")
                ed.remove("cloud_native_$cid")
                ed.remove("cloud_phases_$cid")
                ed.remove("cloud_category_$cid")
            }
            if (isSelected) ed.remove(KEY_SCENE).remove(KEY_TITLE)
            ed.apply()
            DayNight.removeReferences(ctx, file.absolutePath)
        }
        return ok
    }

    /** 已选中的壁纸是否仍然存在且可用（用于重新启用壁纸前检查） */
    fun hasValidSelection(ctx: Context): Boolean {
        val v = selectedRel(ctx)?.takeIf { it.isNotBlank() } ?: return false
        if (isSpecialPath(v)) return v == MtFujiScene.PATH && MtFujiScene.isInstalled(ctx)
        if (v.startsWith("/")) {
            val f = File(v)
            return f.isFile && f.length() > 1024
        }
        return runCatching {
            ctx.assets.openFd(normalizedAssetRel(v)).use { true }
        }.getOrDefault(false)
    }

    /** 删除壁纸后清掉指向它的选中记录 */
    fun clearSelection(ctx: Context, path: String) {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val selected = sp.getString(KEY_SCENE, null) ?: return
        if (selected == path || normalizedAssetRel(selected) == normalizedAssetRel(path)) {
            sp.edit().remove(KEY_SCENE).remove(KEY_TITLE).apply()
        }
    }

    fun importedTitle(file: File): String =
        file.name.removePrefix("import_")
            .replaceFirst(Regex("^\\d+_"), "")
            .substringBeforeLast('.')

    /** Only retire exact factory copies created by a previous build. Never touch imports. */
    @Synchronized
    fun retireOldSamples(ctx: Context) {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!sp.getBoolean("builtins_seeded", false)) return
        val dir = File(ctx.filesDir, "wallpapers")
        val editor = sp.edit()
        var complete = true
        for (id in LegacySamples.ids) {
            val file = File(dir, "cloud_$id.mpkg")
            if (file.exists()) {
                val original = runCatching { LegacySamples.matches(file) }.getOrNull()
                if (original == null) { complete = false; continue }
                if (!original) continue
                if (!file.delete()) { complete = false; continue }
            }
            val selected = sp.getString(KEY_SCENE, null)
            val rel = "wallpapers/$id.mpkg"
            if (selected == file.absolutePath || selected?.removePrefix("assets/") == rel) {
                editor.remove(KEY_SCENE).remove(KEY_TITLE)
            }
            for (key in listOf("title", "native", "phases", "category")) {
                editor.remove("cloud_" + key + "_" + id)
            }
            DayNight.removeReferences(ctx, file.absolutePath)
            WallpaperSlideshow.removeReferences(ctx, file.absolutePath)
        }
        if (complete) editor.remove("builtins_seeded").remove("builtins_seed_version")
        editor.apply()
    }

    fun ensureAsset(ctx: Context, rel: String): File {
        val dir = File(ctx.filesDir, "wallpapers").apply { mkdirs() }
        val out = File(dir, rel.substringAfterLast('/'))
        val assetSize = runCatching {
            ctx.assets.openFd(rel).use { it.length }
        }.getOrDefault(-1L)
        if (out.exists() && out.length() > 1024 && (assetSize < 0 || out.length() == assetSize)) {
            return out
        }
        ctx.assets.open(rel).use { input ->
            FileOutputStream(out).use { fos ->
                val buf = ByteArray(128 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    fos.write(buf, 0, n)
                }
            }
        }
        return out
    }

    fun selectAsset(ctx: Context, rel: String, title: String) {
        ensureAsset(ctx, normalizedAssetRel(rel))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SCENE, normalizedAssetRel(rel))
            .putString(KEY_TITLE, title)
            .apply()
    }

    fun selectFile(ctx: Context, file: File, title: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SCENE, file.absolutePath)
            .putString(KEY_TITLE, title)
            .apply()
    }

    /** 选择 App 内置的特殊场景（如 Mt. Fuji 图片组场景） */
    fun selectSpecial(ctx: Context, path: String, title: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SCENE, path)
            .putString(KEY_TITLE, title)
            .apply()
    }

    fun importFromUri(ctx: Context, uri: Uri, displayName: String?, progress: (Int) -> Unit = {}): File {
        val dir = File(ctx.filesDir, "wallpapers").apply { mkdirs() }
        val raw = displayName?.takeIf { it.isNotBlank() } ?: run {
            val mime = ctx.contentResolver.getType(uri) ?: ""
            val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            "wallpaper.$ext"
        }
        require(MediaFormat.isStandardMedia(raw) || SceneArchive.isPackage(raw)) { "请选择 .mpkg、JPG、PNG、WebP 图片或支持的视频" }
        val safe = raw.replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]"), "_").takeLast(60)
        val temp = File.createTempFile("pending_", ".part", dir)
        try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output ->
                    val buf = ByteArray(65536)
                    var size = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        size += n
                        require(size <= 512L * 1024 * 1024) { "文件超过 512 MB" }
                        output.write(buf, 0, n)
                    }
                    require(size > 1024) { "文件过小或不完整" }
                }
            } ?: error("无法读取所选文件")
            if (SceneArchive.isPackage(raw)) {
                MpkgHeader.validateContent(temp)
            } else {
                val preview = if (MediaFormat.isPhoto(raw)) PhotoRenderer.decode(temp.path, 640)
                    else VideoWallpaper.loadThumbnail(temp.path)
                requireNotNull(preview) { "无法解码，请更换图片或视频" }.recycle()
            }
            val out = File(dir, "import_" + System.nanoTime() + "_" + safe)
            if (!MediaFormat.isPhoto(raw)) {
                VideoCompatibility.prepare(temp,out,SceneArchive.isPackage(raw),progress)
            }
            if (!temp.renameTo(out)) {
                VideoCompatibility.proxy(out).delete()
                error("保存失败")
            }
            return out
        } finally {
            temp.delete()
        }
    }

    fun selectedRel(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SCENE, null)
}
