package com.example.carwallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Mt. Fuji 富士山动态壁纸场景：不走 Wallpaper Engine 的 scene.pkg，
 * 使用 Day / Sunset / Night 三张背景图层做交叉淡化，并叠加夜间星星与飞鸟动态层。
 *
 * 现在它作为云端壁纸发布（mtfuji.zip），本地安装目录为 files/wallpapers/mtfuji/。
 * 升级前内置在 assets 里的同一套素材仍保留作首次迁移种子：首次启动时自动解开为本地已安装项，
 * 之后可以像其他本地壁纸一样删除；需要时再从云端重新下载。
 */
object MtFujiScene {
    const val PATH = "special:mtfuji"
    const val TITLE = "Mt. Fuji 富士山"
    private const val PREFS = "wallpaper_scene"
    private const val KEY_SEEDED = "mtfuji_seeded"
    private const val DIR = "wallpapers/mtfuji"
    private const val MAX_ZIP_FILE_BYTES = 8L * 1024 * 1024
    private const val MAX_ZIP_TOTAL_BYTES = 32L * 1024 * 1024
    private val FILES = listOf("day.jpg", "sunset.jpg", "night.jpg", "birds.png")

    enum class Phase(val asset: String) {
        DAY("wallpapers/mtfuji/day.jpg"),
        SUNSET("wallpapers/mtfuji/sunset.jpg"),
        NIGHT("wallpapers/mtfuji/night.jpg"),
    }

    fun isMtFuji(path: String?): Boolean = path == PATH

    fun installedDir(ctx: Context): File =
        File(ctx.applicationContext.filesDir, DIR)

    fun isInstalled(ctx: Context): Boolean {
        val dir = installedDir(ctx)
        return FILES.all { File(dir, it).let { f -> f.isFile && f.length() > 512 } }
    }

    /** 首次启动 / 升级时把旧内置素材落到 files 目录，之后它就是可删除的普通本地壁纸 */
    fun ensureSeeded(ctx: Context) {
        val app = ctx.applicationContext
        val sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (isInstalled(app) || sp.getBoolean(KEY_SEEDED, false)) return
        val dir = installedDir(app).apply { mkdirs() }
        val copied = FILES.all { name ->
            runCatching {
                app.assets.open("$DIR/$name").use { input ->
                    FileOutputStream(File(dir, name)).use { out -> input.copyTo(out) }
                }
                File(dir, name).length() > 512
            }.getOrDefault(false)
        }
        if (copied) {
            sp.edit().putBoolean(KEY_SEEDED, true).apply()
        } else {
            dir.deleteRecursively()
        }
    }

    /** 从云端 zip 包安装到 files/wallpapers/mtfuji（覆盖旧文件） */
    fun installFromZip(ctx: Context, zipFile: File): Boolean {
        val app = ctx.applicationContext
        val dir = installedDir(app)
        val tmp = File(app.cacheDir, "mtfuji_unzip").apply {
            deleteRecursively()
            mkdirs()
        }
        return try {
            val allowed = FILES.toSet()
            var totalBytes = 0L
            ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory) {
                        val name = entry.name.substringAfterLast('/')
                        if (name in allowed) {
                            FileOutputStream(File(tmp, name)).use { out ->
                                val buf = ByteArray(64 * 1024)
                                var fileBytes = 0L
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n < 0) break
                                    fileBytes += n
                                    totalBytes += n
                                    if (fileBytes > MAX_ZIP_FILE_BYTES || totalBytes > MAX_ZIP_TOTAL_BYTES) {
                                        throw IllegalStateException("zip 解压体积超限")
                                    }
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
            val complete = FILES.all { File(tmp, it).let { f -> f.isFile && f.length() > 512 } }
            if (!complete) return false
            dir.deleteRecursively()
            dir.mkdirs()
            for (name in FILES) {
                File(tmp, name).copyTo(File(dir, name), overwrite = true)
            }
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SEEDED, true).apply()
            isInstalled(app)
        } catch (t: Throwable) {
            false
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** 删除本地富士山文件并记住已删过，之后不再由内置素材自动补回 */
    fun deleteInstalled(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val selected = isMtFuji(SceneStore.selectedRel(app))
        if (SceneStore.isEnabled(app) && selected) return false
        val ok = installedDir(app).deleteRecursively()
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SEEDED, true).apply()
        if (ok || !isInstalled(app)) {
            if (selected) SceneStore.clearSelection(app, PATH)
            DayNight.removeReferences(app, PATH)
            return true
        }
        return false
    }

    fun phaseFor(ctx: Context, nowMs: Long): Phase {
        // 日夜总开关（SceneClock.followSystem）关闭时固定显示日间原画面
        if (!SceneClock.followSystem(ctx)) return Phase.DAY
        val el = runCatching {
            SceneClock.state(ctx, nowMs).solarElevation
        }.getOrDefault(30f)
        return phaseForElevation(el)
    }

    fun phaseForElevation(el: Float): Phase = when {
        el > 6f -> Phase.DAY
        el >= -6f -> Phase.SUNSET
        else -> Phase.NIGHT
    }

    fun weightsFor(phase: Phase): FloatArray = when (phase) {
        Phase.DAY -> floatArrayOf(1f, 0f, 0f)
        Phase.SUNSET -> floatArrayOf(0f, 1f, 0f)
        Phase.NIGHT -> floatArrayOf(0f, 0f, 1f)
    }

    /** 优先读取云端下载到本地的文件，尚未迁移时回落到内置素材 */
    fun decodeBitmap(ctx: Context, asset: String, inSampleSize: Int = 1): Bitmap? =
        runCatching {
            val app = ctx.applicationContext
            val opts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize.coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val local = File(installedDir(app), asset.substringAfterLast('/'))
            val stream = if (local.isFile && local.length() > 512) {
                local.inputStream()
            } else {
                app.assets.open(asset)
            }
            stream.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
}