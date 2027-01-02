package com.example.carlauncher.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.io.FileOutputStream

/** 磨砂、主题、时钟都会读取播放状态。服务能力仅在安装、替换、停用或显式启用时复核。 */
internal class DesktopServiceCache {
    @Volatile private var verified: Boolean? = null

    fun ready(probe: () -> Boolean): Boolean =
        verified ?: synchronized(this) { verified ?: probe().also { verified = it } }

    @Synchronized fun reset() { verified = null }
}

/**
 * 桌面壁纸。**日间、夜间各一张**。
 *
 * 走系统的 SAF 拿本地图片，权限持久化在那张 URI 上 —— 换掉壁纸、
 * 重启车机之后还能解开，不需要每次开机重新选。
 *
 * 为什么要拆成两张：白天用的图和夜里用的图本来就不是一张。以前只有
 * 一个 slot，用户选了夜景照片，白天也是它；选了白天图，夜里一压就糊。
 * 现在按 darkness 在两张之间交叉淡入，和主题自带的日/夜实景壁纸同一套逻辑。
 *
 * 解码时先读一遍尺寸再按采样率缩到屏幕大小：车机上用户随手选的可能是
 * 4000×3000 的照片，直接整张解出来要 48MB，桌面第一次绘制就 OOM。
 */
object Wallpaper {

    private const val FILE = "car_launcher_prefs"

    /** 老版本只有一个 slot，升级时把它同时写进日/夜，用户不会突然少一张 */
    private const val KEY_OLD = "wallpaper_uri"
    private const val KEY_DAY = "wallpaper_uri_day"
    private const val KEY_NIGHT = "wallpaper_uri_night"
    /** 本地导入的动态壁纸（应用内部 MP4 路径）与对应封面缓存路径 */
    private const val KEY_DAY_DYNAMIC = "wallpaper_dynamic_day"
    private const val KEY_NIGHT_DYNAMIC = "wallpaper_dynamic_night"
    private const val KEY_DAY_DYNAMIC_COVER = "wallpaper_dynamic_cover_day"
    private const val KEY_NIGHT_DYNAMIC_COVER = "wallpaper_dynamic_cover_night"
    /** true = 桌面透出系统的动态壁纸（例如 Wallpaper Engine），不再画自己的静态图 */
    private const val KEY_SYSTEM_LIVE = "wallpaper_system_live"
    private const val KEY_DESKTOP_LIVE = "wallpaper_desktop_live"
    private const val KEY_LAKE = "wallpaper_lake_static"
    private val desktopService = DesktopServiceCache()

    // 只读取同签名壁纸 APK 的固定资源，不加载其代码，不替换用户保存的日夜槽位。
    private fun lakeAssets(ctx: Context): android.content.res.AssetManager? = runCatching {
        val pm = ctx.packageManager
        val pkg = SystemLiveWallpaper.OWN_PKG
        check(pm.checkSignatures(ctx.packageName, pkg) == android.content.pm.PackageManager.SIGNATURE_MATCH)
        pm.getResourcesForApplication(pkg).assets
    }.getOrNull()

    fun lakeStill(ctx: Context) = sp(ctx).getBoolean(KEY_LAKE, false) &&
        !isDesktopLive(ctx) && lakeAssets(ctx) != null

    private fun lakePath(night: Boolean) = if (night) "wallpapers/lake/night.webp" else "wallpapers/lake/day.webp"

    fun setLakeStill(ctx: Context, on: Boolean): Boolean {
        if (on) {
            val assets = lakeAssets(ctx) ?: return false
            if (runCatching {
                    for (night in listOf(false, true)) assets.open(lakePath(night)).use { check(it.read() >= 0) }
                }.isFailure) return false
        } else if (!sp(ctx).getBoolean(KEY_LAKE, false)) return true
        if (!sp(ctx).edit().putBoolean(KEY_LAKE, on).remove(KEY_DESKTOP_LIVE)
                .putBoolean(KEY_SYSTEM_LIVE, false).commit()) return false
        if (on) notifyWallpaperEnabled(ctx, false)
        version.value++
        return true
    }

    private fun loadLake(ctx: Context, night: Boolean, w: Int, h: Int): Bitmap? {
        if (!sp(ctx).getBoolean(KEY_LAKE, false) || isDesktopLive(ctx)) return null
        val assets = lakeAssets(ctx) ?: return null
        return runCatching {
            assets.open(lakePath(night)).use { input ->
                BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply {
                    inSampleSize = when {
                        w <= 418 && h <= 235 -> 4
                        w <= 836 && h <= 470 -> 2
                        else -> 1
                    }
                })
            }
        }.getOrNull()
    }

    /** 换图 / 清除后自增，Compose 靠它重新读一次位图 */
    val version = mutableStateOf(0)

    /** 两张图各缓存一份，切昼夜来回不用反复解码 */
    private val cache = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
            if (size <= 4) return false
            eldest?.value?.recycle()
            return true
        }
    }

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 从单槽版本升级：只在两个新键都不存在时迁移一次 */
    private fun migrate(ctx: Context) {
        val s = sp(ctx)
        if (s.contains(KEY_DAY) || s.contains(KEY_NIGHT)) return
        val old = s.getString(KEY_OLD, null) ?: return
        s.edit().putString(KEY_DAY, old).putString(KEY_NIGHT, old).apply()
    }

    fun uriString(ctx: Context, night: Boolean): String? {
        migrate(ctx)
        val s = sp(ctx)
        return s.getString(if (night) KEY_NIGHT else KEY_DAY, null)
            ?: s.getString(KEY_OLD, null)
    }

    fun hasWallpaper(ctx: Context, night: Boolean): Boolean =
        !uriString(ctx, night).isNullOrBlank() || dynamicPath(ctx, night) != null

    /** 当前时段的本地动态壁纸视频路径；文件被删或为空时自动忽略 */
    fun dynamicPath(ctx: Context, night: Boolean): String? {
        val s = sp(ctx)
        val key = if (night) KEY_NIGHT_DYNAMIC else KEY_DAY_DYNAMIC
        val path = s.getString(key, null)?.trim().orEmpty()
        if (path.isEmpty()) return null
        val f = File(path)
        return if (f.isFile && f.length() > 0L) path else null
    }

    fun dynamicCoverPath(ctx: Context, night: Boolean): String? {
        val s = sp(ctx)
        val cover = s.getString(
            if (night) KEY_NIGHT_DYNAMIC_COVER else KEY_DAY_DYNAMIC_COVER, null
        )?.trim().orEmpty()
        if (cover.isNotEmpty() && File(cover).isFile) return cover
        val video = dynamicPath(ctx, night) ?: return null
        return WallpaperLibrary.coverForVideoPath(ctx, video)?.absolutePath
    }

    fun setDynamic(ctx: Context, videoPath: String, coverPath: String?, night: Boolean) {
        sp(ctx).edit()
            .putString(if (night) KEY_NIGHT_DYNAMIC else KEY_DAY_DYNAMIC, videoPath)
            .putString(
                if (night) KEY_NIGHT_DYNAMIC_COVER else KEY_DAY_DYNAMIC_COVER,
                coverPath.orEmpty()
            )
            .putBoolean(KEY_SYSTEM_LIVE, false)
            .remove(KEY_DESKTOP_LIVE)
            .remove(KEY_LAKE)
            .commit()
        notifyWallpaperEnabled(ctx, false)
        invalidate()
    }

    /** 直放仅占用桌面背景，不改系统壁纸或用户保存的日夜图、视频和封面。 */
    internal fun desktopSelected(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_DESKTOP_LIVE, false)

    fun isDesktopLive(ctx: Context): Boolean =
        desktopSelected(ctx) && desktopService.ready { SystemLiveWallpaper.hasDesktopService(ctx) }

    fun setDesktopLive(ctx: Context, enabled: Boolean): Boolean {
        val prefs = sp(ctx)
        if (enabled) {
            desktopService.reset()
            if (!desktopService.ready { SystemLiveWallpaper.hasDesktopService(ctx) }) return false
        } else if (!prefs.getBoolean(KEY_DESKTOP_LIVE, false)) {
            // 迟到的直放关闭请求不能关闭随后选择的系统动态壁纸或栖湖静态背景。
            return true
        }
        val edit = prefs.edit().putBoolean(KEY_DESKTOP_LIVE, enabled)
        // 旧版用户可能正使用栖湖静态日夜。直放期间只遮住它，关闭后仍能回到原场景。
        if (enabled) edit.remove(KEY_SYSTEM_LIVE)
        if (!edit.commit()) return false
        notifyWallpaperEnabled(ctx, enabled, direct = enabled)
        version.value++
        return true
    }

    internal fun onDesktopWallpaperPackageChanged(ctx: Context, removed: Boolean) {
        desktopService.reset()
        if (!desktopSelected(ctx)) return
        if (removed) sp(ctx).edit().remove(KEY_DESKTOP_LIVE).apply()
        else if (isDesktopLive(ctx)) notifyWallpaperEnabled(ctx, true, direct = true)
        version.value++
    }

    /**
     * 直放和系统动态壁纸共享时钟、主题、磨砂及媒体控制逻辑。
     *
     * 不能只看偏好开关：动态壁纸进程崩溃、被系统停掉、升级替换或系统切回默认静态壁纸时，
     * WallpaperManager 里的动态壁纸组件会变回 ImageWallpaper（wallpaperInfo == null），
     * 但偏好里仍留着 true。若不校验实际组件，桌面会一直保持透明，透出系统默认背景
     * （粉色星点那张），而不是回落到主题自带壁纸。
     */
    fun isSystemLive(ctx: Context): Boolean {
        if (isDesktopLive(ctx)) return true
        if (!sp(ctx).getBoolean(KEY_SYSTEM_LIVE, false)) return false
        val info = runCatching {
            android.app.WallpaperManager.getInstance(ctx.applicationContext).wallpaperInfo
        }.getOrNull()
        return info != null
    }

    /** 低频巡检只在选择了动态播放方式时检查。 */
    fun hasSystemLivePref(ctx: Context): Boolean =
        sp(ctx).let { it.getBoolean(KEY_SYSTEM_LIVE, false) || it.getBoolean(KEY_DESKTOP_LIVE, false) }

    /** 系统壁纸组件变化（动态壁纸退出/崩溃/恢复）后通知 Compose 与窗口重新计算模式 */
    fun onSystemWallpaperChanged() {
        version.value++
    }

    /** 切到系统动态壁纸：保留已选的静态图 URI，方便随时切回；但桌面只认动态壁纸 */
    fun setSystemLive(ctx: Context) {
        sp(ctx).edit().putBoolean(KEY_SYSTEM_LIVE, true).remove(KEY_DESKTOP_LIVE).remove(KEY_LAKE).commit()
        notifyWallpaperEnabled(ctx, true)
        invalidate()
    }

    /** 同步山野壁纸 App 里的「启用壁纸」开关状态 */
    private fun notifyWallpaperEnabled(ctx: Context, enabled: Boolean, direct: Boolean = false) {
        runCatching {
            ctx.applicationContext.sendBroadcast(
                android.content.Intent("com.example.carwallpaper.action.SET_ENABLED")
                    .setPackage(SystemLiveWallpaper.OWN_PKG)
                    .putExtra("enabled", enabled)
                    .putExtra("direct", enabled && direct),
                SystemLiveWallpaper.IPC_PERMISSION
            )
        }
    }

    fun set(ctx: Context, uri: Uri, night: Boolean) {
        // 不持久化的话，进程一重启这张 URI 就读不动了（SAF 只给临时授权）
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        sp(ctx).edit()
            .putString(if (night) KEY_NIGHT else KEY_DAY, uri.toString())
            // 选了静态图就退出动态壁纸模式，并清掉该时段的本地动态视频
            .putBoolean(KEY_SYSTEM_LIVE, false)
            .remove(KEY_DESKTOP_LIVE)
            .remove(KEY_LAKE)
            .remove(if (night) KEY_NIGHT_DYNAMIC else KEY_DAY_DYNAMIC)
            .remove(if (night) KEY_NIGHT_DYNAMIC_COVER else KEY_DAY_DYNAMIC_COVER)
            // 换主题可能随即重启桌面进程，壁纸 URI 必须在重启前落盘。
            .commit()
        notifyWallpaperEnabled(ctx, false)
        invalidate()
    }

    /** 兼容老调用：不带昼夜参数的一律当日间图 */
    fun set(ctx: Context, uri: Uri) = set(ctx, uri, false)

    internal fun clearStatic(ctx: Context, night: Boolean) {
        sp(ctx).edit().remove(if (night) KEY_NIGHT else KEY_DAY).apply()
        invalidate()
    }

    fun clear(ctx: Context, night: Boolean) {
        sp(ctx).edit()
            .remove(KEY_LAKE)
            .remove(if (night) KEY_NIGHT else KEY_DAY)
            .remove(if (night) KEY_NIGHT_DYNAMIC else KEY_DAY_DYNAMIC)
            .remove(if (night) KEY_NIGHT_DYNAMIC_COVER else KEY_DAY_DYNAMIC_COVER)
            .commit()
        invalidate()
    }

    fun clear(ctx: Context) {
        sp(ctx).edit()
            .remove(KEY_DAY).remove(KEY_NIGHT).remove(KEY_OLD)
            .remove(KEY_DAY_DYNAMIC).remove(KEY_NIGHT_DYNAMIC)
            .remove(KEY_DAY_DYNAMIC_COVER).remove(KEY_NIGHT_DYNAMIC_COVER)
            .remove(KEY_LAKE)
            .putBoolean(KEY_SYSTEM_LIVE, false)
            .remove(KEY_DESKTOP_LIVE)
            .commit()
        notifyWallpaperEnabled(ctx, false)
        invalidate()
    }

    /** 清除所有引用某个内部动画/封面文件的昼夜槽位（删除壁纸库项目时调用） */
    fun clearDynamicRefs(ctx: Context, videoPath: String, coverPath: String?) {
        val s = sp(ctx)
        val edit = s.edit()
        var changed = false
        for ((videoKey, coverKey) in listOf(
            KEY_DAY_DYNAMIC to KEY_DAY_DYNAMIC_COVER,
            KEY_NIGHT_DYNAMIC to KEY_NIGHT_DYNAMIC_COVER
        )) {
            val v = s.getString(videoKey, null)
            val c = s.getString(coverKey, null)
            if (v == videoPath || (v != null && File(v).name == File(videoPath).name) ||
                (coverPath != null && c == coverPath)
            ) {
                edit.remove(videoKey).remove(coverKey)
                changed = true
            }
        }
        if (changed) edit.commit()
    }

    /** 只关动态壁纸，退回已保存的静态图或主题自带壁纸 */
    fun clearSystemLive(ctx: Context) {
        sp(ctx).edit().putBoolean(KEY_SYSTEM_LIVE, false).remove(KEY_DESKTOP_LIVE).remove(KEY_LAKE).commit()
        notifyWallpaperEnabled(ctx, false)
        invalidate()
    }

    private fun invalidate() {
        cache.values.forEach { if (!it.isRecycled) it.recycle() }
        cache.clear()
        thumbCache.values.forEach { if (!it.isRecycled) it.recycle() }
        thumbCache.clear()
        version.value++
    }

    /**
     * 解出壁纸位图。失败（文件被删、权限失效）返回 null，调用方退回渐变底。
     *
     * maxW/maxH 默认取屏幕实际像素，不再写死 1600×1000：壁纸是全屏 Crop 铺的，
     * 只要解出来两个方向都不小于屏幕，裁切就是 1:1，看不出任何差别；而多解出来的
     * 那部分像素纯粹占内存（1600×1000 的 ARGB 是 6.4MB，720p 屏只用得上 3.7MB，
     * 日/夜两张就差 5MB 多）。
     */
    fun load(ctx: Context, night: Boolean, maxW: Int = 0, maxH: Int = 0): Bitmap? {
        val dm = ctx.resources.displayMetrics
        val wantW = if (maxW > 0) maxW else dm.widthPixels
        val wantH = if (maxH > 0) maxH else dm.heightPixels
        loadLake(ctx, night, wantW, wantH)?.let { return it }
        val s = uriString(ctx, night) ?: return null
        val key = "$s|$wantW|$wantH"
        cache[key]?.let { if (!it.isRecycled) return it }

        val bmp = decodeScaled(ctx, s, wantW, wantH) ?: return null
        cache[key] = bmp
        return bmp
    }

    /**
     * 设置页里给"当前壁纸"用的缩略图（16:9 小图）。
     *
     * 单独一份缓存，不走 [cache]：主缓存只留全屏那两张，缩略图挤进去会把它们顶掉，
     * 桌面每次回前台都要重新解一遍 3.7MB 的大图。缩略图 240×135 只有 130KB 左右。
     */
    fun thumb(ctx: Context, night: Boolean, maxW: Int = 240, maxH: Int = 135): Bitmap? {
        loadLake(ctx, night, maxW, maxH)?.let { return it }
        val s = if (dynamicPath(ctx, night) != null) {
            dynamicCoverPath(ctx, night)?.let { Uri.fromFile(File(it)).toString() }
        } else {
            uriString(ctx, night)
        } ?: return null
        val key = "$s|$maxW|$maxH"
        thumbCache[key]?.let { if (!it.isRecycled) return it }
        val bmp = decodeScaled(ctx, s, maxW, maxH) ?: return null
        thumbCache[key] = bmp
        return bmp
    }

    /** 缩略图缓存：换图后由 invalidate() 一并清掉 */
    private val thumbCache = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
            if (size <= 4) return false
            eldest?.value?.recycle()
            return true
        }
    }

    /**
     * 按目标尺寸降采样解一张图。
     *
     * 先只读边界量尺寸，再按 2 的幂次算 inSampleSize：车机上用户随手选的可能是
     * 4000×3000 的照片，整张解出来是 48MB，桌面第一次绘制就 OOM。
     * 循环条件是"两个方向都还不小于目标"，所以解出来的图永远够铺满，不会放大糊掉。
     */
    private fun decodeScaled(ctx: Context, s: String, wantW: Int, wantH: Int): Bitmap? {
        val uri = runCatching { Uri.parse(s) }.getOrNull() ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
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
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }.getOrNull()
    }

    /** 兼容老调用：只要白天那张 */
    fun load(ctx: Context, maxW: Int = 1600, maxH: Int = 1000): Bitmap? =
        load(ctx, false, maxW, maxH)

    /**
     * 主题自带日/夜壁纸的存放目录：/sdcard/CarLauncher/wallpapers/
     * 更换壁纸时默认就打开这里，用户可以直接选这两张，也可以把别的图放进来。
     */
    fun themeWallpaperDir(): File =
        File(android.os.Environment.getExternalStorageDirectory(), "CarLauncher/wallpapers")

    /**
     * 把当前主题的日间、夜间壁纸原图导出到默认文件夹。
     * 用主题资源 id 做标记：主题没换过就不重复覆盖，用户自己替换过文件也不会被冲掉。
     */
    fun ensureThemeWallpapers(ctx: Context) {
        val dir = themeWallpaperDir()
        if (!dir.exists()) dir.mkdirs()
        val bd = runCatching { com.example.carlauncher.theme.resolvedTheme(ctx).backdrop }.getOrNull()
        val dayRes = bd?.wallDay?.takeIf { it != 0 }
            ?: com.example.carlauncher.R.drawable.wall_sky_day
        val nightRes = bd?.wallNight?.takeIf { it != 0 }
            ?: com.example.carlauncher.R.drawable.wall_sky_night
        val dayFile = File(dir, "日间壁纸.jpg")
        val nightFile = File(dir, "夜间壁纸.jpg")
        val marker = File(dir, ".theme_wallpapers")
        val sig = "$dayRes:$nightRes"
        val already = marker.exists() && runCatching { marker.readText().trim() }.getOrNull() == sig &&
            dayFile.exists() && dayFile.length() > 0 &&
            nightFile.exists() && nightFile.length() > 0
        if (already) return
        runCatching {
            copyRawResource(ctx, dayRes, dayFile)
            copyRawResource(ctx, nightRes, nightFile)
            marker.writeText(sig)
        }
    }

    private fun copyRawResource(ctx: Context, resId: Int, dst: File) {
        val tmp = File(dst.parentFile, dst.name + ".tmp")
        ctx.resources.openRawResource(resId).use { input ->
            FileOutputStream(tmp).use { out -> input.copyTo(out) }
        }
        if (dst.exists()) dst.delete()
        if (!tmp.renameTo(dst)) {
            tmp.copyTo(dst, overwrite = true)
            tmp.delete()
        }
    }
}
