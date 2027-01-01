package com.example.carlauncher.theme

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.carlauncher.R
import com.example.carlauncher.data.SystemLiveWallpaper
import com.example.carlauncher.data.Wallpaper
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * 从壁纸里取一个"种子色"，生成一套配色主题。
 *
 * 思路和 Material You / Kvaesitso 一样：一张壁纸给一个主色，其余颜色由这个
 * 主色按固定比例推出来 —— 区别是我们不接 RRO、不算 65 个颜色位，只喂给
 * [ThemePack.keyTheme]，出来的就是和手写 `keys` 主题一模一样的一套色板。
 *
 * 提取故意做得笨一点：
 *   - 先把壁纸缩到 96×54，够看整体色调，又不至于被一撮噪点带偏；
 *   - 丢掉太灰（s < 0.18）、太黑、太白的像素 —— 雪山、夜空这类壁纸大部分
 *     区域是无彩色，统计它们只会得到一个灰不拉几的"主色"；
 *   - 剩下的按色相分 12 桶，桶的权重是 `饱和度² × 像素数`，压一下大面积
 *     但很淡的天空，抬一手小面积但很浓的晚霞；
 *   - 最后把明度/饱和度夹到可用区间，保证这个色当强调色不会糊进背景。
 *
 * 两种用法：
 *   - 手动"从壁纸取色"：拿着色结果写一份普通主题 json（`themes/auto.json`），
 *     用户看得见、删得掉、也能拿去改；
 *   - 颜色主题里的"跟随系统"：不落主题文件，常驻按当前实际显示的壁纸取色，
 *     换壁纸、主题自带壁纸变化或动态壁纸画面变化时自动更新。
 */
object WallpaperSeed {

    const val ID = "auto"
    const val FOLLOW_ID = "follow_system"
    const val FOLLOW_NAME = "跟随系统"
    private const val TAG = "WallpaperSeed"
    private const val NAME = "壁纸取色"

    /** 采样用的缩略图尺寸 */
    private const val SAMPLE_W = 96
    private const val SAMPLE_H = 54

    private const val SP = "car_theme"
    private const val K_FOLLOW_SIG = "follow_sig"
    private const val K_FOLLOW_DAY = "follow_day"
    private const val K_FOLLOW_NIGHT = "follow_night"

    private const val FALLBACK_DAY = 0xFF0E9F6EL
    private const val FALLBACK_NIGHT = 0xFF35D0A5L

    /** 跟随壁纸取色完成后自增，Compose 读它触发主题重算 */
    val revision = mutableStateOf(0)

    private data class FollowSeeds(val day: Long, val night: Long, val sig: String)
    private data class SampledSeeds(val day: Long?, val night: Long?)

    @Volatile private var cachedFollow: FollowSeeds? = null
    @Volatile private var followAttemptSig: String? = null
    @Volatile private var cachedTheme: AppTheme? = null
    @Volatile private var cachedThemeDay = 0L
    @Volatile private var cachedThemeNight = 0L
    private val followBusy = AtomicBoolean(false)

    /**
     * 取种子色（手动"从壁纸取色"按钮用）。按实际显示优先级取：动态壁纸 →
     * 用户静态壁纸（日优先）→ 主题自带壁纸 → 内置兜底。
     */
    fun seedOf(ctx: Context): Long? {
        val sampled = runCatching { sampleSeeds(ctx) }.getOrNull() ?: return null
        return sampled.day ?: sampled.night
    }

    /**
     * 当前"跟随系统"配色。Compose 里可直接调用：有缓存立刻返回；缓存和当前
     * 壁纸来源不一致时自动起后台线程重算，算完 [revision] 自增触发重组。
     */
    fun followTheme(ctx: Context): AppTheme {
        val app = ctx.applicationContext
        val sig = followSignature(app)
        val cached = loadFollowCache(app)
        if (cached != null && cached.sig == sig) return followThemeFrom(cached)
        if (followAttemptSig != sig) {
            followAttemptSig = sig
            startAsync(app)
        }
        return cached?.let { followThemeFrom(it) } ?: themeById("jade")
    }

    /** 设置页打开时预热一次，点「跟随系统」时色点不会先闪一下兜底色 */
    fun warmFollow(ctx: Context) {
        val app = ctx.applicationContext
        val sig = followSignature(app)
        val cached = loadFollowCache(app)
        if (cached != null && cached.sig == sig) return
        followAttemptSig = sig
        if (!followBusy.compareAndSet(false, true)) return
        try {
            computeAndApply(app, force = false)
        } catch (t: Throwable) {
            Log.w(TAG, "跟随系统预热取色失败", t)
        } finally {
            followBusy.set(false)
        }
    }

    /**
     * 阻塞刷新（必须在 IO 线程调用）。
     * [force] = true 用于动态壁纸周期采样：同来源只在主色明显变化时才更新，
     * 避免水波/云层轻微运动导致界面颜色来回跳。
     */
    fun refreshFollow(ctx: Context, force: Boolean = false): AppTheme? {
        val app = ctx.applicationContext
        if (!force) followAttemptSig = followSignature(app)
        if (!followBusy.compareAndSet(false, true)) {
            return cachedFollow?.let { followThemeFrom(it) }
        }
        return try {
            computeAndApply(app, force = force)
        } catch (t: Throwable) {
            Log.w(TAG, "跟随系统刷新失败", t)
            null
        } finally {
            followBusy.set(false)
        }
    }

    private fun startAsync(app: Context) {
        if (!followBusy.compareAndSet(false, true)) return
        Thread({
            try {
                computeAndApply(app, force = false)
            } catch (t: Throwable) {
                Log.w(TAG, "跟随系统取色失败", t)
            } finally {
                followBusy.set(false)
            }
        }, "wallpaper-follow").apply { isDaemon = true }.start()
    }

    private fun computeAndApply(app: Context, force: Boolean): AppTheme? {
        val sig = followSignature(app)
        val cached = loadFollowCache(app)
        if (!force && cached != null && cached.sig == sig) return followThemeFrom(cached)

        val sampled = runCatching { sampleSeeds(app) }.getOrNull()
        val day = sampled?.day ?: sampled?.night
        val night = sampled?.night ?: sampled?.day
        if (day == null || night == null) {
            // 动态壁纸某一帧太素（比如转场黑屏）时保留上一套，不要突然跳成兜底绿
            if (force && cached != null) return followThemeFrom(cached)
            val fb = FollowSeeds(FALLBACK_DAY, FALLBACK_NIGHT, sig)
            applyFollow(app, fb)
            return followThemeFrom(fb)
        }
        val next = FollowSeeds(day, night, sig)
        if (force && cached != null && cached.sig == sig && !meaningfulChange(cached, next)) {
            return followThemeFrom(cached)
        }
        applyFollow(app, next)
        return followThemeFrom(next)
    }

    private fun applyFollow(app: Context, seeds: FollowSeeds) {
        cachedFollow = seeds
        sp(app).edit()
            .putString(K_FOLLOW_SIG, seeds.sig)
            .putLong(K_FOLLOW_DAY, seeds.day)
            .putLong(K_FOLLOW_NIGHT, seeds.night)
            .apply()
        Log.i(TAG, "跟随系统取色：day=#${hex(seeds.day)} night=#${hex(seeds.night)} sig=${seeds.sig}")
        Handler(Looper.getMainLooper()).post {
            revision.value++
            ThemeSignal.notifyChanged()
        }
    }

    private fun loadFollowCache(ctx: Context): FollowSeeds? {
        cachedFollow?.let { return it }
        val s = sp(ctx)
        val sig = s.getString(K_FOLLOW_SIG, null) ?: return null
        val day = s.getLong(K_FOLLOW_DAY, 0L)
        val night = s.getLong(K_FOLLOW_NIGHT, 0L)
        if (day == 0L || night == 0L) return null
        return FollowSeeds(day, night, sig).also { cachedFollow = it }
    }

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    /**
     * 当前壁纸来源签名。来源（动态/用户静态 URI/主题资源）或壁纸版本一变就变，
     * 用来判断缓存是否还对应眼前这张图。
     */
    private fun followSignature(ctx: Context): String {
        val ver = Wallpaper.version.value
        if (Wallpaper.lakeStill(ctx)) return "lake|$ver"
        if (Wallpaper.isSystemLive(ctx)) {
            val owner = SystemLiveWallpaper.currentLiveOwner(ctx) ?: "unknown"
            val own = if (owner == SystemLiveWallpaper.OWN_PKG) "own" else owner
            return "live|$own|$ver|${ThemePrefs.uiTheme(ctx)}"
        }
        val day = Wallpaper.uriString(ctx, false).orEmpty()
        val night = Wallpaper.uriString(ctx, true).orEmpty()
        if (day.isNotBlank() || night.isNotBlank()) return "user|$day|$night|$ver"
        val ui = ThemePrefs.uiTheme(ctx)
        val bd = runCatching { themeById(ui).backdrop }.getOrNull()
        val dayRes = bd?.wallDay ?: 0
        val nightRes = bd?.wallNight ?: 0
        return "theme|$ui|$dayRes|$nightRes|$ver"
    }

    /**
     * 按 [com.example.carlauncher.ui.components.WallpaperLayer] 的显示优先级采样：
     * 系统动态壁纸 → 用户静态日/夜壁纸 → 主题自带 wallDay/wallNight → 内置 bg_day/bg_night。
     */
    private fun sampleSeeds(ctx: Context): SampledSeeds? {
        // 1. 系统动态壁纸（桌面实际透出的就是它）；自研壁纸能直接读镜像帧，其它用系统缩略图。
        //    活跃的动态壁纸取不到颜色时就返回空，让上层用兜底色/保留上一套，
        //    不能偷偷去采一张当前没显示的静态图。
        if (Wallpaper.isSystemLive(ctx)) {
            val bmp = if (SystemLiveWallpaper.isOwnActive(ctx)) {
                runCatching { SystemLiveWallpaper.readOwnFrame(ctx) }.getOrNull()
            } else {
                systemWallpaperBitmap(ctx)
            }
            val seed = bmp?.let { runCatching { fromBitmap(it) }.getOrNull() }
            return if (seed != null) SampledSeeds(seed, seed) else SampledSeeds(null, null)
        }

        // 2. 用户自己设的静态日/夜壁纸；缺哪张就用另一张
        val dayBmp = runCatching { Wallpaper.load(ctx, false, SAMPLE_W, SAMPLE_H) }.getOrNull()
        val nightBmp = runCatching { Wallpaper.load(ctx, true, SAMPLE_W, SAMPLE_H) }.getOrNull()
        if (dayBmp != null || nightBmp != null) {
            val daySeed = (dayBmp ?: nightBmp)?.let { runCatching { fromBitmap(it) }.getOrNull() }
            val nightSeed = (nightBmp ?: dayBmp)?.let { runCatching { fromBitmap(it) }.getOrNull() }
            // 纯黑白用户壁纸也停在这一层：画面本身就是灰的，不该拿主题自带图凑色
            return SampledSeeds(daySeed ?: nightSeed, nightSeed ?: daySeed)
        }

        // 3. 主题自带壁纸 / 内置兜底（山野、比亚迪这类骨架资源）
        val bd = runCatching { themeById(ThemePrefs.uiTheme(ctx)).backdrop }.getOrNull()
        val wallDay = bd?.wallDay ?: 0
        val wallNight = bd?.wallNight ?: 0
        val dayRes = when {
            wallDay != 0 -> wallDay
            wallNight != 0 -> wallNight
            else -> R.drawable.bg_day
        }
        val nightRes = when {
            wallNight != 0 -> wallNight
            wallDay != 0 -> wallDay
            else -> R.drawable.bg_night
        }
        return SampledSeeds(decodeResSeed(ctx, dayRes), decodeResSeed(ctx, nightRes))
    }

    private fun decodeResSeed(ctx: Context, resId: Int): Long? = runCatching {
        val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
        val bmp = BitmapFactory.decodeResource(ctx.resources, resId, opts)
            ?: return@runCatching null
        fromBitmap(bmp)
    }.getOrNull()

    @android.annotation.SuppressLint("MissingPermission") // API 26–32 only, with READ_EXTERNAL_STORAGE.
    private fun systemWallpaperBitmap(ctx: Context): Bitmap? = runCatching {
        // Do not request broad file access just to sample a theme color.
        if (android.os.Build.VERSION.SDK_INT >= 33 ||
            ctx.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            return@runCatching null
        val d = try { WallpaperManager.getInstance(ctx.applicationContext).drawable }
            catch (_: SecurityException) { return@runCatching null }
            ?: return@runCatching null
        val bmp = Bitmap.createBitmap(SAMPLE_W, SAMPLE_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, SAMPLE_W, SAMPLE_H)
        d.draw(c)
        bmp
    }.getOrNull()

    fun fromBitmap(bmp: Bitmap): Long? {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return null

        // 12 个色相桶，各存 权 / r / g / b
        val weight = FloatArray(12)
        val sumR = FloatArray(12)
        val sumG = FloatArray(12)
        val sumB = FloatArray(12)

        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val hsv = FloatArray(3)
        var counted = 0
        px.forEach { c ->
            if (AColor.alpha(c) < 128) return@forEach
            AColor.colorToHSV(c, hsv)
            val hue = hsv[0]
            val sat = hsv[1]
            val v = hsv[2]
            if (sat < 0.18f || v < 0.12f || v > 0.95f) return@forEach
            val bin = ((hue / 30f).toInt()).coerceIn(0, 11)
            val wgt = sat * sat
            weight[bin] += wgt
            sumR[bin] += AColor.red(c) * wgt
            sumG[bin] += AColor.green(c) * wgt
            sumB[bin] += AColor.blue(c) * wgt
            counted++
        }
        // 整张图没有一块彩色（纯黑白壁纸）：不硬凑，交给上层提示
        if (counted < w * h / 40) return null

        val best = (0 until 12).maxByOrNull { weight[it] } ?: return null
        if (weight[best] <= 0f) return null
        val r = (sumR[best] / weight[best]).toInt().coerceIn(0, 255)
        val g = (sumG[best] / weight[best]).toInt().coerceIn(0, 255)
        val b = (sumB[best] / weight[best]).toInt().coerceIn(0, 255)

        return clampUsable(AColor.rgb(r, g, b))
    }

    /**
     * 把取到的色夹成"能当强调色"的样子：太灰的提饱和，太暗太亮的挪明度。
     * 车机上强调色要用来画图标、进度条、选中态，灰了就等于没有。
     */
    private fun clampUsable(color: Int): Long {
        val hsv = FloatArray(3)
        AColor.colorToHSV(color, hsv)
        hsv[1] = hsv[1].coerceIn(0.45f, 1f)
        hsv[2] = hsv[2].coerceIn(0.38f, 0.86f)
        return (0xFF000000L or AColor.HSVToColor(hsv).toLong()) and 0xFFFFFFFFL
    }

    /**
     * 取色 → 生成 `themes/auto.json` → 重扫主题表。
     *
     * 返回生成的主题；读不到壁纸或壁纸几乎无彩色时返回 null（上层给提示）。
     */
    fun generate(ctx: Context): AppTheme? {
        val seed = seedOf(ctx) ?: return null
        val neutral = desaturate(seed)
        val theme = ThemePack.keyTheme(ID, NAME, seed, neutral)
        val ok = write(ctx, seed, neutral)
        if (!ok) return null
        ThemeStore.reload(ctx)
        Log.i(TAG, "壁纸取色：seed=#${hex(seed)} neutral=#${hex(neutral)}")
        return ThemeStore.all().firstOrNull { it.id == ID } ?: theme
    }

    private fun followThemeFrom(seeds: FollowSeeds): AppTheme {
        val old = cachedTheme
        if (old != null && cachedThemeDay == seeds.day && cachedThemeNight == seeds.night) return old
        val t = ThemePack.keyThemeDual(
            id = FOLLOW_ID,
            name = FOLLOW_NAME,
            dayPrimary = seeds.day,
            nightPrimary = seeds.night,
            dayNeutral = desaturate(seeds.day),
            nightNeutral = desaturate(seeds.night),
        )
        cachedThemeDay = seeds.day
        cachedThemeNight = seeds.night
        cachedTheme = t
        return t
    }

    private fun meaningfulChange(a: FollowSeeds, b: FollowSeeds): Boolean =
        visiblyDifferent(a.day, b.day) || visiblyDifferent(a.night, b.night)

    private fun visiblyDifferent(a: Long, b: Long): Boolean {
        val ha = FloatArray(3).also { AColor.colorToHSV(a.toInt(), it) }
        val hb = FloatArray(3).also { AColor.colorToHSV(b.toInt(), it) }
        val dh = abs(ha[0] - hb[0]).let { if (it > 180f) 360f - it else it }
        return dh > 10f || abs(ha[1] - hb[1]) > 0.22f || abs(ha[2] - hb[2]) > 0.12f
    }

    /** 中性色：把种子色往灰里拉，桌面底色才不是一片同色 */
    private fun desaturate(seed: Long): Long {
        val c = Color(seed.toInt())
        val gray = (c.red * 0.3f + c.green * 0.59f + c.blue * 0.11f)
        val mix = 0.72f
        val r = c.red * (1 - mix) + gray * mix
        val g = c.green * (1 - mix) + gray * mix
        val b = c.blue * (1 - mix) + gray * mix
        return (0xFF000000L or Color(r, g, b).toArgb().toLong()) and 0xFFFFFFFFL
    }

    private fun write(ctx: Context, seed: Long, neutral: Long): Boolean = runCatching {
        val root = File(android.os.Environment.getExternalStorageDirectory(), "CarLauncher/themes")
        if (!root.isDirectory && !root.mkdirs()) error("建不了 $root")
        val json = """
            {
              "schemaVersion": 1,
              "id": "$ID",
              "name": "$NAME",
              "role": "color",
              "builtin": false,
              "keys": { "primary": "#${hex(seed)}", "neutral": "#${hex(neutral)}" }
            }
        """.trimIndent()
        File(root, "$ID.json").writeText(json)
        true
    }.getOrElse {
        Log.w(TAG, "写 auto.json 失败", it)
        false
    }

    private fun hex(v: Long): String = "%06X".format(v and 0xFFFFFF)

    /** 两个颜色的相对亮度比，统一走 [ThemePalette] 的同一套算法 */
    fun contrast(a: Long, b: Long): Double =
        ThemePalette.contrast(Color(a.toInt()), Color(b.toInt())).toDouble()

    /** 色相差，纯给日志/调试用 */
    fun hueGap(a: Long, b: Long): Float {
        val ha = FloatArray(3).also { AColor.colorToHSV(a.toInt(), it) }[0]
        val hb = FloatArray(3).also { AColor.colorToHSV(b.toInt(), it) }[0]
        val d = abs(ha - hb)
        return if (d > 180) 360 - d else d
    }
}
