package com.example.carlauncher.data

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.view.WindowManager
import com.example.carlauncher.data.Wallpaper
import com.example.carlauncher.MainActivity
import com.example.carshared.DesktopWallpaperContract

/** 自研动态壁纸的磨砂镜像配置：由山野壁纸 App 的「磨砂输出与模糊」统一管理 */
data class LiveFrostConfig(
    val mirrorWidth: Int,
    val blurRadius: Int,
    val mirrorFps: Int = DEFAULT_FPS,
) {
    /** 桌面读取镜像帧的节奏，与壁纸发布的帧率对齐 */
    val intervalMs: Long
        get() {
            val f = mirrorFps.coerceIn(MIN_FPS, MAX_FPS)
            return ((1000 + f / 2) / f).toLong().coerceAtLeast(33L)
        }

    companion object {
        const val DEFAULT_WIDTH = 320
        const val DEFAULT_RADIUS = 1
        const val DEFAULT_FPS = 10
        const val MIN_FPS = 5
        const val MAX_FPS = 30
    }
}

/** 自研动态壁纸的音乐状态：active=壁纸运行中，hasMusic=当前壁纸带音乐，playing=正在播放 */
data class LiveMusicState(
    val active: Boolean,
    val hasMusic: Boolean,
    val playing: Boolean,
    val title: String = "",
    val enabled: Boolean = true,
    val slideshowEnabled: Boolean = false,
)

/** 一帧镜像画面及其版本号；版本号相同说明壁纸端还没发布新帧，桌面可跳过重复模糊 */
data class LiveMirrorFrame(
    val bitmap: Bitmap,
    val version: Long,
    /** 壁纸端已做 GPU 模糊时为 true，桌面直接使用，不再做 CPU 像素模糊 */
    val preblurred: Boolean = false,
)

/** 壁纸共享内存镜像通道的一帧元数据（不含像素） */
data class MirrorMeta(
    val version: Long,
    val slot: Int,
    val generation: Int,
    val width: Int,
    val height: Int,
    val blurred: Boolean,
)

/**
 * 系统动态壁纸（Wallpaper Engine 等）支持。
 *
 * 不把渲染引擎搬进桌面：系统 WallpaperService 在桌面窗口后面渲染，
 * 桌面主窗口打开 FLAG_SHOW_WALLPAPER 并把自己背景设成全透明，
 * Compose 侧壁纸层在动态壁纸模式下只画很淡的压暗遮罩，
 * 其余界面（状态栏、卡片、底栏）照常盖在上面。
 */
object SystemLiveWallpaper {
    const val WE_PKG = "io.wallpaperengine.weclient"
    const val WE_SERVICE = "io.wallpaperengine.weclient.WEWallpaperService"

    /** 自研 3D 动态壁纸（山野动态壁纸） */
    const val OWN_PKG = DesktopWallpaperContract.WALLPAPER
    const val OWN_SERVICE = "com.example.carwallpaper.MountainWallpaperService"
    internal const val IPC_PERMISSION = "com.example.carlauncher.permission.ECOSYSTEM_IPC"
    private const val STATE_URI = "content://com.example.carwallpaper.state"
    private val stateUri = android.net.Uri.parse(STATE_URI)
    private val inFlight = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var replacing = false
    @Volatile private var retryAt = 0L
    @Volatile private var lifetime: android.os.IBinder? = null
    private val lifetimeLock = Any()

    private fun providerGone(token: android.os.IBinder) = synchronized(lifetimeLock) {
        if (lifetime === token) {
            retryAt = android.os.SystemClock.elapsedRealtime() + 2500L
            lifetime = null
        }
    }

    // 外部安装器不经过工具页。旧系统收到进程死亡通知后给包管理器留出替换时间。
    private fun watchProvider(token: android.os.IBinder) {
        if (lifetime === token) return
        synchronized(lifetimeLock) {
            if (lifetime === token) return
            lifetime = token
            try {
                token.linkToDeath({ providerGone(token) }, 0)
            } catch (_: android.os.RemoteException) {
                providerGone(token)
            }
        }
    }

    /** 安装期间不能让磨砂读帧等轮询再次启动正在被替换的 Provider。 */
    internal suspend fun replacePackage(install: suspend () -> Int): Int {
        replacing = true
        try {
            kotlinx.coroutines.withTimeoutOrNull(1200L) {
                while (inFlight.get() > 0) kotlinx.coroutines.delay(40)
            }
            return install()
        } finally {
            retryAt = android.os.SystemClock.elapsedRealtime() + 1500L
            replacing = false
        }
    }

    // 不让桌面与壁纸进程绑定生死。更新、进程回收时跳过本次读取，不重放控制命令。
    private fun <T> withProvider(ctx: Context, read: (android.content.ContentProviderClient) -> T?): T? {
        if (replacing || android.os.SystemClock.elapsedRealtime() < retryAt) return null
        val token = lifetime
        if (token != null && !token.isBinderAlive) {
            providerGone(token)
            return null
        }
        inFlight.incrementAndGet()
        try {
            if (replacing || android.os.SystemClock.elapsedRealtime() < retryAt) return null
            val client = ctx.contentResolver.acquireUnstableContentProviderClient(stateUri)
            if (client == null) {
                retryAt = android.os.SystemClock.elapsedRealtime() + 1500L
                return null
            }
            return client.use(read)
        } catch (_: android.os.RemoteException) {
            retryAt = android.os.SystemClock.elapsedRealtime() + 1500L
            return null
        } finally {
            inFlight.decrementAndGet()
        }
    }

    private fun stateCall(ctx: Context, method: String, arg: String?, extras: android.os.Bundle?) =
        withProvider(ctx) { it.call(method, arg, extras) }?.also { result ->
            if (android.os.Build.VERSION.SDK_INT <= 27) {
                result.getBinder("wallpaper_lifetime")?.let { watchProvider(it) }
            }
        }

    internal fun activeSceneId(ctx: Context): String? =
        stateCall(ctx, "active_scene_id", null, null)?.getString("id")?.takeIf { it.isNotBlank() }

    /** 桌面窗口底色，和 Theme.CarLauncher 的 windowBackground 保持一致 */
    private const val STATIC_WINDOW_BG = 0xFF070A0E.toInt()

    fun isEngineInstalled(ctx: Context): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(WE_PKG, 0); true }.getOrDefault(false)

    /** 只在第一次使用、明确启用和应用变动后执行。无需启动壁纸进程。 */
    internal fun hasDesktopService(ctx: Context): Boolean = runCatching {
        val pm = ctx.packageManager
        if (pm.checkSignatures(ctx.packageName, OWN_PKG) != PackageManager.SIGNATURE_MATCH ||
            ctx.checkSelfPermission(IPC_PERMISSION) != PackageManager.PERMISSION_GRANTED) return@runCatching false
        val id = ComponentName(OWN_PKG, DesktopWallpaperContract.SERVICE)
        val service = pm.resolveService(Intent().setComponent(id), 0)?.serviceInfo ?: return@runCatching false
        service.packageName == id.packageName && service.name == id.className &&
            service.exported && service.enabled && service.applicationInfo.enabled &&
            service.permission == IPC_PERMISSION
    }.getOrDefault(false)

    /** 桌面直放优先。系统当前组件可能仍指向另一款壁纸。 */
    fun currentLiveOwner(ctx: Context): String? =
        if (Wallpaper.isDesktopLive(ctx)) OWN_PKG
        else runCatching { WallpaperManager.getInstance(ctx).wallpaperInfo?.packageName }.getOrNull()

    fun isEngineActive(ctx: Context): Boolean = currentLiveOwner(ctx) == WE_PKG

    fun isOwnInstalled(ctx: Context): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(OWN_PKG, 0); true }.getOrDefault(false)

    fun isOwnActive(ctx: Context): Boolean = currentLiveOwner(ctx) == OWN_PKG

    /** 只有自研动态壁纸提供实时镜像帧；其他壁纸自动降级为不取帧 */
    fun supportsFrost(ctx: Context): Boolean = isOwnActive(ctx)

    /** 读取自研壁纸的昼夜状态：true=应用夜间浅字色板；没装/未启用/查询失败返回 null */
    fun readOwnNight(ctx: Context): Boolean? = runCatching {
        if (!isOwnActive(ctx)) return@runCatching null
        withProvider(ctx) { client ->
            client.query(stateUri, arrayOf("is_night", "brightness"), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getInt(0) == 1 || c.getFloat(1) < 0.72f else null
            }
        }
    }.getOrNull()

    /**
     * 读取自研动态壁纸的最新低分辨率镜像帧（带版本号），供磨砂卡片做背景模糊。
     *
     * [sinceVersion] 会通过 ContentProvider 透传给壁纸进程：版本没变时只回一个
     * 小 Bundle，不把整张 Bitmap 再跨一次 Binder；桌面轮询比壁纸发布快时能省掉
     * 大量无意义的 Bitmap 拷贝/分配。默认 0 保持旧调用语义。
     * [assumeActive] 用于桌面已经确认「当前就是自研动态壁纸」的热路径，省掉每帧
     * 一次 WallpaperManager IPC；默认 false，仍做 owner 校验。
     */
    fun readOwnFrameVersioned(
        ctx: Context,
        sinceVersion: Long = 0L,
        assumeActive: Boolean = false
    ): LiveMirrorFrame? = runCatching {
        if (!assumeActive && !isOwnActive(ctx)) return@runCatching null
        val b = stateCall(ctx, "get_frame",
            sinceVersion.coerceAtLeast(0L).toString(),
            null
        ) ?: return@runCatching null
        if (!b.getBoolean("ok", false)) return@runCatching null
        if (b.getBoolean("unchanged", false)) return@runCatching null
        @Suppress("DEPRECATION")
        val bmp = b.getParcelable<Bitmap>("frame") ?: return@runCatching null
        LiveMirrorFrame(bmp, b.getLong("version", 0L), b.getBoolean("blurred", false))
    }.getOrNull()

    fun readOwnFrame(ctx: Context): Bitmap? = readOwnFrameVersioned(ctx)?.bitmap

    /** 新版山野壁纸的共享内存镜像是否可用；返回一帧轻量元数据（版本/槽位/尺寸） */
    fun readMirrorMeta(ctx: Context): MirrorMeta? = runCatching {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O_MR1) {
            return@runCatching null
        }
        val b = stateCall(ctx, "mirror_meta", null, null) ?: return@runCatching null
        if (!b.getBoolean("ok", false)) return@runCatching null
        MirrorMeta(
            version = b.getLong("version", 0L),
            slot = b.getInt("slot", 0),
            generation = b.getInt("generation", 0),
            width = b.getInt("width", 0),
            height = b.getInt("height", 0),
            blurred = b.getBoolean("blurred", false),
        )
    }.getOrNull()

    /** 新版共享内存通道的 generation；同时用于核对壁纸进程是否重启/重建了映射（桌面低频校验） */
    fun readMirrorGeneration(ctx: Context): Int? = runCatching {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O_MR1) {
            return@runCatching null
        }
        val b = stateCall(ctx, "mirror_generation", null, null) ?: return@runCatching null
        if (!b.getBoolean("ok", false)) return@runCatching null
        b.getInt("generation", 0).takeIf { it != 0 }
    }.getOrNull()

    /** 打开共享内存镜像的只读映射（旧版壁纸不支持时返回 null，由调用方回落 Bitmap 通道） */
    fun openMirrorReader(ctx: Context): MirrorShmReader? = runCatching {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O_MR1) {
            return@runCatching null
        }
        val b = stateCall(ctx, "mirror_shm", null, null) ?: return@runCatching null
        if (!b.getBoolean("ok", false)) return@runCatching null
        @Suppress("DEPRECATION")
        val shm = b.getParcelable<android.os.SharedMemory>("shm") ?: return@runCatching null
        val map = shm.mapReadOnly()
        MirrorShmReader(
            shm = shm,
            map = map,
            generation = b.getInt("generation", 0),
            width = b.getInt("width", 0),
            height = b.getInt("height", 0),
        )
    }.getOrNull()

    /** 读取山野壁纸的磨砂镜像配置（输出分辨率 + 模糊半径 + 刷新帧率）；旧版本壁纸或失败时返回 null */
    fun readFrostConfig(ctx: Context): LiveFrostConfig? = runCatching {
        if (!isOwnActive(ctx)) return@runCatching null
        val b = stateCall(ctx, "get_frost_config", null, null) ?: return@runCatching null
        if (!b.getBoolean("ok", false)) return@runCatching null
        val w = b.getInt("mirror_width", 0)
        val r = b.getInt("blur_radius", 0)
        val fps = b.getInt("mirror_fps", LiveFrostConfig.DEFAULT_FPS)
            .coerceIn(LiveFrostConfig.MIN_FPS, LiveFrostConfig.MAX_FPS)
        if (w <= 0 || r <= 0) null else LiveFrostConfig(w, r.coerceIn(1, 12), fps)
    }.getOrNull()

    data class SlideResult(val message: String, val changed: Boolean = false)

    /** 仅在山野壁纸生效时发出切换请求。壁纸进程最终检查开关和当前可用列表。 */
    fun stepSlideshow(ctx: Context, previous: Boolean): SlideResult = runCatching {
        if (!isOwnActive(ctx)) return@runCatching SlideResult("请先使用山野动态壁纸")
        val result = stateCall(ctx, "slideshow_step",
            if (previous) "previous" else "next", null)
        when (result?.getString("status")) {
            "CHANGED" -> SlideResult(if (previous) "已切到上一张壁纸" else "已切到下一张壁纸", true)
            "DISABLED" -> SlideResult("请在山野壁纸中开启幻灯片播放")
            "SINGLE" -> SlideResult("当前时段只有一张可用壁纸")
            "EMPTY" -> SlideResult("请先向播放列表添加可用壁纸")
            else -> SlideResult("请更新山野壁纸后重试")
        }
    }.getOrElse { SlideResult("壁纸暂时无法切换，请稍后再试") }

    /** 读取山野壁纸当前音乐状态；旧版本壁纸或未运行时返回 null */
    fun readOwnMusicState(ctx: Context, assumeActive: Boolean = false): LiveMusicState? = runCatching {
        if (!assumeActive && !isOwnActive(ctx)) return@runCatching null
        val b = stateCall(ctx, "music_state", null, null) ?: return@runCatching null
        if (!b.getBoolean("ok", false)) return@runCatching null
        LiveMusicState(
            active = b.getBoolean("active", false),
            hasMusic = b.getBoolean("has_music", false),
            playing = b.getBoolean("playing", false),
            title = b.getString("title", "") ?: "",
            enabled = b.getBoolean("enabled", true),
            slideshowEnabled = b.getBoolean("slideshow_enabled", false),
        )
    }.getOrNull()

    /** 点击状态栏壁纸音乐图标：切换播放/暂停 */
    fun toggleOwnMusic(ctx: Context): LiveMusicState? = runCatching {
        if (!isOwnActive(ctx)) return@runCatching null
        val b = stateCall(ctx, "music_toggle", null, null) ?: return@runCatching null
        if (!b.getBoolean("ok", false)) return@runCatching null
        LiveMusicState(
            active = b.getBoolean("active", false),
            hasMusic = b.getBoolean("has_music", false),
            playing = b.getBoolean("playing", false),
            title = b.getString("title", "") ?: "",
            enabled = b.getBoolean("enabled", true),
            slideshowEnabled = b.getBoolean("slideshow_enabled", false),
        )
    }.getOrNull()

    /**
     * 设置山野壁纸「壁纸音乐」总开关：关闭后所有壁纸不再播放音乐。
     * 允许在桌面未显示山野壁纸时调用，偏好由壁纸进程统一持久化，供壁纸设置与语音控制共用。
     */
    fun setOwnMusicEnabled(ctx: Context, enabled: Boolean): Boolean? = runCatching {
        if (!isOwnInstalled(ctx)) return@runCatching null
        val b = stateCall(ctx, "set_music_enabled",
            if (enabled) "1" else "0",
            null
        ) ?: return@runCatching null
        if (b.getBoolean("ok", false)) b.getBoolean("enabled", enabled) else null
    }.getOrNull()

    /** 语音会话开始：临时暂停山野壁纸音乐，返回本次是否确实暂停了播放 */
    fun pauseOwnMusicForVoice(ctx: Context): Boolean = runCatching {
        if (!isOwnInstalled(ctx)) return@runCatching false
        val b = stateCall(ctx, "music_voice_pause", null, null) ?: return@runCatching false
        b.getBoolean("ok", false) && b.getBoolean("paused", false)
    }.getOrDefault(false)

    /** 语音会话结束：恢复被语音临时暂停的山野壁纸音乐 */
    fun resumeOwnMusicForVoice(ctx: Context): Boolean = runCatching {
        if (!isOwnInstalled(ctx)) return@runCatching false
        val b = stateCall(ctx, "music_voice_resume", null, null) ?: return@runCatching false
        b.getBoolean("ok", false) && b.getBoolean("resumed", false)
    }.getOrDefault(false)

    /**
     * 把桌面主题档位（AUTO/LIGHT/DARK）和当前实际日/夜状态同步给自研场景壁纸。
     * 桌面切日间/夜间（含 AUTO 的日出日落）时，壁纸的昼夜调色一起切换。
     */
    fun pushOwnThemeMode(ctx: Context, mode: String, night: Boolean? = null) {
        if (!isOwnInstalled(ctx)) return
        runCatching {
            val extras = android.os.Bundle().apply {
                if (night != null) putBoolean("night", night)
            }
            stateCall(ctx, "set_mode", mode, extras)
        }
    }

    fun openOwnApp(ctx: Context): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(OWN_PKG) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(i) }.isSuccess
    }

    /** 只有系统 WallpaperService 需要透明窗口。直放画布和静态图都在桌面内绘制。 */
    fun applyWindow(activity: Activity) {
        val live = !Wallpaper.isDesktopLive(activity) && Wallpaper.isSystemLive(activity)
        val w = activity.window ?: return
        val hasFlag = (w.attributes.flags and WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER) != 0
        if (live) {
            if (!hasFlag) w.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            // 窗口 Surface 必须是半透明格式，系统动态壁纸才会在窗口底下露出来；
            // 只设透明背景不改窗口格式的话，底层仍是不透明 Surface，会把壁纸盖住。
            w.setFormat(PixelFormat.TRANSLUCENT)
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            runCatching { w.decorView.setBackgroundColor(Color.TRANSPARENT) }
        } else {
            if (hasFlag) w.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            w.setFormat(PixelFormat.OPAQUE)
            w.setBackgroundDrawable(ColorDrawable(STATIC_WINDOW_BG))
            runCatching { w.decorView.setBackgroundColor(STATIC_WINDOW_BG) }
        }
    }

    /**
     * 拉起系统动态壁纸选择/确认页。
     * 已装自研动态壁纸时直达它的 MountainWallpaperService 确认页；
     * 其次 Wallpaper Engine；都没有则退回系统动态壁纸选择器（内置动态壁纸也能用）。
     */
    fun pickLiveWallpaper(ctx: Context): Boolean {
        if (isOwnInstalled(ctx)) {
            val own = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(OWN_PKG, OWN_SERVICE)
                )
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(own) }.isSuccess) return true
        }
        val direct = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(WE_PKG, WE_SERVICE)
            )
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (isEngineInstalled(ctx)) {
            if (runCatching { ctx.startActivity(direct) }.isSuccess) return true
        }
        val chooser = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(chooser) }.isSuccess
    }

    fun openEngineApp(ctx: Context): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(WE_PKG) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(i) }.isSuccess
    }
}
