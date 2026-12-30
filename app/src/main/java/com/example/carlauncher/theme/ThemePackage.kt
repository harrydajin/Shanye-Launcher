package com.example.carlauncher.theme

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.example.carlauncher.data.Wallpaper
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * `.cltheme` 主题包：把一套主题（json + 图片）打成 zip，用户选一次就能装上。
 *
 * 包里只允许两样东西，多一个文件都拒收 —— 主题是**数据**，不是插件：
 * ```
 * theme.json          和 /sdcard/CarLauncher/themes 目录里的 json 同一个 schema
 * images/day.png      壁纸，可选；夜间那张省了就复用白天
 * images/night.png
 * images/preview.jpg  设置页里那张 16:9 缩略图，可选（theme.json 里写 "preview"）
 * ```
 *
 * 装好之后落在 `/sdcard/CarLauncher/themes/<id>/`，[ThemeStore] 扫目录时和散装
 * json 一起读。装完立刻 [ThemeStore.reload]，不重启桌面就能在设置里看到。
 *
 * 为什么要自己解压而不是直接改后缀：zip 里的路径可以是 `../../`，可以塞一千万个
 * 空文件，可以放一张 8000×8000 的图。这三件事都会让"别人发来的一个文件"变成
 * 一次事故，所以大小、数量、路径、图片尺寸全部在写入之前验一遍。
 */
object ThemePackage {

    private const val TAG = "ThemePackage"

    /** 约定扩展名。也接受 .zip，反正选文件时用户可能顺手改过名 */
    val EXTENSIONS = listOf(".cltheme", ".zip")

    private const val MAX_ENTRIES = 96
    private const val MAX_JSON_BYTES = 128 * 1024
    private const val MAX_IMAGE_BYTES = 3 * 1024 * 1024
    private const val MAX_ICON_BYTES = 512 * 1024
    private const val MAX_TOTAL_BYTES = 16 * 1024 * 1024
    private const val MAX_IMAGE_EDGE = 3840
    private const val MAX_ICON_EDGE = 1024

    /** 常见车机屏幕的底线：低于 960×540 铺到 800×480 屏幕上也会糊 */
    private const val MIN_W = 960
    private const val MIN_H = 540

    /** 强调色对底色的最低对比度：低于 3:1 的字和图标在车里基本看不清 */
    private const val MIN_CONTRAST = 3.0

    private val IMAGE_ENTRY = Regex("""images/[A-Za-z0-9._-]+\.(png|jpg|jpeg|webp)""", RegexOption.IGNORE_CASE)
    private val ICON_ENTRY = Regex("""icons/[A-Za-z0-9._-]+\.(png|jpg|jpeg|webp)""", RegexOption.IGNORE_CASE)
    private val ID_RULE = Regex("""^[a-z][a-z0-9_-]{1,23}$""")

    sealed class Result {
        data class Ok(val theme: AppTheme, val dir: File) : Result()

        /** 拒收：`reason` 直接给用户看，所以都是人话 */
        data class Rejected(val reason: String) : Result()
    }

    /**
     * 导入一个主题包。整个过程在 IO 线程做，调用方自己切。
     *
     * 先全部读到内存再落盘：一半校验失败一半文件已经写进去的目录，下次扫描会读到
     * 一个缺图的主题，比直接失败更难查。
     */
    fun import(ctx: Context, uri: Uri): Result {
        val entries = try {
            readEntries(ctx, uri)
        } catch (e: ReadFail) {
            return Result.Rejected(e.reason)
        } catch (e: Exception) {
            return Result.Rejected("读不了这个文件：${e.message}")
        }

        val jsonBytes = entries["theme.json"]
            ?: return Result.Rejected("包里没有 theme.json")

        val json = runCatching { JSONObject(String(jsonBytes, Charsets.UTF_8)) }
            .getOrElse { return Result.Rejected("theme.json 不是合法 JSON") }

        val schema = json.optInt("schemaVersion", ThemePack.SCHEMA_VERSION)
        if (schema > ThemePack.SCHEMA_VERSION) {
            return Result.Rejected("这个包是 schema $schema，当前版本只认到 ${ThemePack.SCHEMA_VERSION}")
        }
        val id = json.optString("id").trim()
        if (!ID_RULE.matches(id)) {
            return Result.Rejected("id「$id」不合规：只能小写字母开头，允许 a-z 0-9 _ -，2~24 位")
        }
        val existing = ThemeStore.all().firstOrNull { it.id == id }
        if (existing != null && existing.builtin) {
            return Result.Rejected("id「$id」和内置主题重名，换个名字再打包")
        }

        // 图片引用必须在包里真实存在，不然装上去是一套没壁纸的主题
        val images = json.optJSONObject("images")
        val imageRefs = mutableListOf<String>()
        if (images != null) {
            val day = images.optString("day").ifBlank { null }
                ?: return Result.Rejected("images.day 没写")
            if (entries[day] == null) return Result.Rejected("包里找不到 images.day 指的 $day")
            imageRefs += day
            val night = images.optString("night").ifBlank { null }
            if (night != null) {
                if (entries[night] == null) return Result.Rejected("包里找不到 images.night 指的 $night")
                imageRefs += night
            }
        }

        // 效果图可选：设置页里那张 16:9 的缩略图，没有就退到色样
        val previewRel = json.optString("preview").ifBlank { null }
        if (previewRel != null) {
            if (!IMAGE_ENTRY.matches(previewRel)) {
                return Result.Rejected("preview 只能指向 images/ 下的图片：$previewRel")
            }
            if (entries[previewRel] == null) return Result.Rejected("包里找不到 preview 指的 $previewRel")
        }
        checkImages(imageRefs, previewRel, entries)
        checkIcons(entries)?.let { return Result.Rejected(it) }

        val root = File(android.os.Environment.getExternalStorageDirectory(), "CarLauncher/themes")
        if (!root.isDirectory && !root.mkdirs()) {
            return Result.Rejected("写不进 $root")
        }

        // 先写到临时目录，全部验过了再整体换名，失败就删掉，不留下半套主题
        val tmp = File(root, ".import-$id")
        val final = File(root, id)
        runCatching { tmp.deleteRecursively() }
        if (!tmp.mkdirs()) return Result.Rejected("建不了临时目录 $tmp")

        val theme = runCatching {
            File(tmp, "theme.json").writeBytes(jsonBytes)
            entries.forEach { (name, bytes) ->
                if (name == "theme.json") return@forEach
                val f = File(tmp, name)
                f.parentFile?.mkdirs()
                f.writeBytes(bytes)
            }
            // base 指向临时目录：images 的相对路径在这里解
            val parsed = ThemePack.parse(String(jsonBytes, Charsets.UTF_8), "import/$id", tmp)
                ?: error("theme.json 解析失败，检查键名和颜色格式")
            contrastProblem(parsed)?.let { error(it) }
            parsed
        }.getOrElse {
            tmp.deleteRecursively()
            Log.w(TAG, "导入 $id 失败：${it.message}")
            return Result.Rejected(it.message ?: "解析失败")
        }

        runCatching {
            if (final.exists()) final.deleteRecursively()
            if (!tmp.renameTo(final)) {
                tmp.copyRecursively(final, overwrite = true)
                tmp.deleteRecursively()
            }
        }.onFailure {
            tmp.deleteRecursively()
            return Result.Rejected("落盘失败：${it.message}")
        }

        // 临时目录 → 正式目录之后，图片路径要按正式目录再解一次
        val installed = ThemePack.parse(File(final, "theme.json").readText(), final.name, final)
            ?: return Result.Rejected("装好了但读不回来，删掉重试")

        ThemeStore.reload(ctx)
        ThemeIcons.clear()
        Log.i(TAG, "导入主题包完成：$id → ${final.absolutePath}")
        return Result.Ok(installed, final)
    }

    /**
     * 主题自带壁纸：切到这套主题时把日/夜两张铺上去。
     *
     * 返回 true 表示真的换了壁纸。主题没有图片时不碰用户自己选的壁纸 ——
     * 换套配色就把人家的照片顶掉是不讲道理的。
     */
    fun applyWallpaper(ctx: Context, theme: AppTheme): Boolean {
        val img = theme.images ?: return false
        val day = runCatching { Wallpaper.set(ctx, Uri.fromFile(File(img.day)), night = false) }.isSuccess
        val night = runCatching { Wallpaper.set(ctx, Uri.fromFile(File(img.night)), night = true) }.isSuccess
        return day || night
    }

    /**
     * 卸载外来主题包（内置的不让删）；删完重扫一遍。
     *
     * 两种放法都要认：目录型 `themes/<id>/`，和散装 `themes/<id>.json`。
     * 散装包只删那个 json —— 图片可能和别的包共用同一个 images/ 目录，
     * 一并删掉是替用户做决定。
     */
    fun remove(ctx: Context, id: String): Boolean {
        if (ThemeStore.all().firstOrNull { it.id == id }?.builtin != false) return false
        val root = File(android.os.Environment.getExternalStorageDirectory(), "CarLauncher/themes")
        val dir = File(root, id)
        val json = File(root, "$id.json")
        val ok = when {
            dir.isDirectory -> dir.deleteRecursively()
            json.isFile -> json.delete()
            else -> false
        }
        ThemeStore.reload(ctx)
        ThemeIcons.clear()
        Log.i(TAG, "卸载主题包 $id：$ok")
        return ok
    }

    /** 设置页"已装主题包"列表用的：外来主题 + 占多大地方 */
    data class Installed(
        val id: String,
        val name: String,
        val role: ThemeRole,
        val bytes: Long,
        val isDir: Boolean,
        val icons: Int = 0,
    )

    fun installed(): List<Installed> {
        val root = File(android.os.Environment.getExternalStorageDirectory(), "CarLauncher/themes")
        return ThemeStore.all().filter { !it.builtin }.mapNotNull { t ->
            val dir = File(root, t.id)
            val json = File(root, "${t.id}.json")
            when {
                dir.isDirectory -> Installed(
                    t.id, t.name, t.role,
                    dir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                    true,
                    File(dir, "icons").listFiles()?.count { it.isFile } ?: 0
                )
                json.isFile -> Installed(t.id, t.name, t.role, json.length(), false)
                // 磁盘上找不到对应文件（比如内置主题的 json 写了 builtin:false）就不当"已装"，
                // 否则列表里会出现一个删不掉的幽灵条目
                else -> null
            }
        }
    }

    /**
     * 开机自动收件：`/sdcard/CarLauncher/themes/` 下丢着的 `.cltheme` 全部装一遍。
     *
     * 这条路径是给"没有系统文件选择器的机器"准备的 —— 不少车机 ROM 把 DocumentsUI
     * 裁掉了，SAF 一按没有任何反应。用户把包用 U 盘/车机文件管理器放进这个目录，
     * 重启桌面就等于点了"导入"。
     *
     * 装成功的包原地删掉（内容已经解到 `themes/<id>/`，留着等于存两份）；
     * 装失败的**保留**，用户还能自己看一眼文件名再修。
     */
    fun autoImport(ctx: Context): List<AppTheme> {
        val root = File(android.os.Environment.getExternalStorageDirectory(), "CarLauncher/themes")
        if (!root.isDirectory) return emptyList()
        val packs = root.listFiles { f ->
            f.isFile && EXTENSIONS.any { f.name.endsWith(it, ignoreCase = true) }
        }.orEmpty()
        val ok = mutableListOf<AppTheme>()
        packs.forEach { f ->
            when (val r = import(ctx, Uri.fromFile(f))) {
                is Result.Ok -> {
                    ok += r.theme
                    f.delete()
                }
                is Result.Rejected -> Log.w(TAG, "自动导入 ${f.name} 被拒：${r.reason}")
            }
        }
        return ok
    }

    /* ==================== 读包 ==================== */

    /** 读包失败用异常传 reason，比一层层返回 null 清楚 */
    private class ReadFail(val reason: String) : Exception(reason)

    private fun readEntries(ctx: Context, uri: Uri): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ctx.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name.replace('\\', '/')
                    if (e.isDirectory) {
                        zip.closeEntry()
                        if (out.size > MAX_ENTRIES) throw ReadFail("文件太多了（上限 $MAX_ENTRIES 个）")
                        continue
                    }
                    // 只认这几个形状：zip 里出现别的路径一律拒收，顺手也就挡住了路径穿越
                    val accepted = name == "theme.json" ||
                        IMAGE_ENTRY.matches(name) ||
                        ICON_ENTRY.matches(name) ||
                        name == "images" ||
                        name == "icons"
                    if (!accepted) throw ReadFail("包里有个不认识的文件「$name」；只允许 theme.json、images/ 和 icons/ 下的图片")
                    if (out.containsKey(name)) throw ReadFail("包里有重复文件「$name」")
                    if (out.size >= MAX_ENTRIES) throw ReadFail("文件太多了（上限 $MAX_ENTRIES 个）")

                    val bytes = zip.readBytes()
                    val limit = when {
                        name == "theme.json" -> MAX_JSON_BYTES
                        ICON_ENTRY.matches(name) -> MAX_ICON_BYTES
                        else -> MAX_IMAGE_BYTES
                    }
                    if (bytes.size > limit) {
                        throw ReadFail("「$name」有 ${bytes.size / 1024}KB，超过上限 ${limit / 1024}KB")
                    }
                    total += bytes.size
                    if (total > MAX_TOTAL_BYTES) throw ReadFail("整包超过 ${MAX_TOTAL_BYTES / 1024 / 1024}MB")
                    out[name] = bytes
                    zip.closeEntry()
                }
            }
        } ?: throw ReadFail("文件打不开")
        return out
    }

    /**
     * 图片尺寸要在写入之前验：8000×8000 的图解出来是 256MB，桌面第一帧就 OOM。
     *
     * 壁纸和效果图的要求不一样：壁纸要铺满 1280×720，少一个像素就糊，所以卡下限；
     * 效果图只是设置页里一张 290×163 的缩略图，640×360 就够，卡太死等于逼作者
     * 为一张预览图生成 4K。
     */
    private fun checkImages(wallpapers: List<String>, preview: String?, entries: Map<String, ByteArray>) {
        wallpapers.forEach { name ->
            val (w, h) = size(name, entries[name] ?: return@forEach)
            if (w < MIN_W || h < MIN_H) throw ReadFail("「$name」只有 ${w}×${h}，至少 ${MIN_W}×${MIN_H}")
            if (w > MAX_IMAGE_EDGE || h > MAX_IMAGE_EDGE) throw ReadFail("「$name」有 ${w}×${h}，单边不能超过 $MAX_IMAGE_EDGE")
            val ratio = w.toDouble() / h
            val landscape = ratio in 1.6..1.9
            val portrait = ratio in 0.52..0.64
            if (!landscape && !portrait) {
                throw ReadFail("「$name」是 ${w}×${h}，壁纸要接近 16:9 或 9:16，否则会被裁掉大半")
            }
        }
        if (preview != null) {
            val (w, h) = size(preview, entries[preview] ?: return)
            if (w < 320 || h < 180) throw ReadFail("效果图「$preview」只有 ${w}×${h}，至少 320×180")
            if (w > MAX_IMAGE_EDGE || h > MAX_IMAGE_EDGE) throw ReadFail("效果图「$preview」有 ${w}×${h}，单边不能超过 $MAX_IMAGE_EDGE")
            val ratio = w.toDouble() / h
            if (ratio < 1.5 || ratio > 2.0) throw ReadFail("效果图「$preview」是 ${w}×${h}，要接近 16:9")
        }
    }

    private fun checkIcons(entries: Map<String, ByteArray>): String? {
        entries.keys.filter { ICON_ENTRY.matches(it) }.forEach { name ->
            val (w, h) = try {
                size(name, entries.getValue(name))
            } catch (e: ReadFail) {
                return e.reason
            }
            if (w < 32 || h < 32) return "图标「$name」只有 ${w}×${h}，太小了（至少 32×32）"
            if (w > MAX_ICON_EDGE || h > MAX_ICON_EDGE) return "图标「$name」有 ${w}×${h}，单边不能超过 $MAX_ICON_EDGE"
            val ratio = w.toDouble() / h
            if (ratio < 0.6 || ratio > 1.6) return "图标「$name」是 ${w}×${h}，要做成方图（裁掉后会变形）"
        }
        return null
    }

    private fun size(name: String, bytes: ByteArray): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(ByteArrayInputStream(bytes), null, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) throw ReadFail("「$name」不是能解的图片（png / jpg / webp）")
        return w to h
    }

    /* ==================== 配色校验 ==================== */

    /**
     * 强调色和底色的对比度。
     *
     * 这条底线是从"车里看不看得清"倒推的：1280×720、1 米多看屏，3:1 以下
     * 的强调色（图标、进度条、选中态）基本糊成一片。内置主题不查，只有外来包查 ——
     * 自己的包自己已经看过实机了。
     */
    private fun contrastProblem(t: AppTheme): String? {
        val day = ThemePalette.contrast(
            t.day.accent,
            ThemePalette.flatten(t.day.bg, t.day.surface),
        )
        if (day < MIN_CONTRAST) {
            return "白天强调色和卡片底色对比度只有 ${"%.1f".format(day)}:1，至少要 $MIN_CONTRAST:1（换深一点的强调色）"
        }
        val night = ThemePalette.contrast(
            t.night.accent,
            ThemePalette.flatten(t.night.bg, t.night.surface),
        )
        if (night < MIN_CONTRAST) {
            return "夜间强调色和卡片底色对比度只有 ${"%.1f".format(night)}:1，至少要 $MIN_CONTRAST:1（换亮一点的强调色）"
        }
        return null
    }
}
