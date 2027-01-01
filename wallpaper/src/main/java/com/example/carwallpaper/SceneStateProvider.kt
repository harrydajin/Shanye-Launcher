package com.example.carwallpaper

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle

/** 给桌面等外部应用读取当前壁纸的昼夜状态：content://com.example.carwallpaper.state */
class SceneStateProvider : ContentProvider() {
    // Android 8 在覆盖安装时可能连续停止旧进程两次。用进程令牌让桌面在第一次退出时即停止轮询。
    private val lifetime = android.os.Binder()
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val ctx = context ?: throw IllegalStateException("no context")
        val cols = arrayOf("is_night", "brightness", "sun_elevation", "mode", "minutes")
        val c = MatrixCursor(cols)
        val sp = ctx.getSharedPreferences(SceneClock.PREFS, android.content.Context.MODE_PRIVATE)
        val mode = sp.getString(SceneClock.KEY_MODE, SceneClock.MODE_AUTO) ?: SceneClock.MODE_AUTO
        val cal = java.util.Calendar.getInstance()
        val minutes = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        if (!SceneClock.followSystem(ctx)) {
            // 日夜总开关关闭：壁纸固定显示日间原画面，对外也回报日间状态，避免桌面配错浅色字板
            c.addRow(
                arrayOf<Any>(
                    0,
                    1f,
                    0f,
                    mode,
                    minutes,
                )
            )
            return c
        }
        val st = SceneClock.state(ctx, System.currentTimeMillis())
        c.addRow(
            arrayOf<Any>(
                if (st.nightMix >= 0.5f) 1 else 0,
                (1f - st.nightMix).coerceIn(0f, 1f),
                st.solarElevation,
                st.mode,
                st.minutes,
            )
        )
        return c
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.carwallpaper.state"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    /** 桌面主题档位切换时通过 call("set_mode", "AUTO|LIGHT|DARK") 同步给壁纸 */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val result = state(method, arg, extras)
        if (android.os.Build.VERSION.SDK_INT <= 27 &&
            (method == "get_frost_config" || method == "music_state" || method == "get_frame" || method == "mirror_generation")) {
            result?.putBinder("wallpaper_lifetime", lifetime)
        }
        return result
    }

    private fun state(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (method == "active_scene_id") {
            // 和渲染服务用相同的昼夜及轮播选择。桌面不需要文件路径或用户图片名。
            val path = runCatching { DayNight.resolveActive(ctx, System.currentTimeMillis())?.path }
                .getOrNull()?.takeIf { it.isNotBlank() } ?: return null
            return Bundle().apply {
                putString("id", java.util.UUID.nameUUIDFromBytes(path.toByteArray(Charsets.UTF_8)).toString())
            }
        }
        if (method == "set_mode") {
            SceneClock.setThemeMode(ctx, arg ?: SceneClock.THEME_AUTO)
            extras?.let {
                if (it.containsKey("night")) SceneClock.setSystemNight(ctx, it.getBoolean("night"))
            }
            return Bundle().apply { putBoolean("ok", true) }
        }
        if (method == "get_frost_config") {
            val cfg = FrostConfigStore.get(ctx)
            return Bundle().apply {
                putBoolean("ok", true)
                putInt("mirror_width", cfg.mirrorWidth)
                putInt("blur_radius", cfg.blurRadius)
                putInt("mirror_fps", cfg.mirrorFps)
                putInt("blur_passes", FrostConfigStore.PASSES)
            }
        }
        if (method == "frame_version") {
            val ver = MirrorShm.meta()?.getLong("version") ?: FrameHub.version
            return Bundle().apply {
                putBoolean("ok", true)
                putLong("version", ver)
            }
        }
        if (method == "mirror_meta") {
            // 轻量元数据：旧版桌面拿到 version/slot 后直接读共享内存，不走 Binder 传像素
            val m = MirrorShm.meta() ?: return Bundle().apply { putBoolean("ok", false) }
            return Bundle(m).apply { putBoolean("ok", true) }
        }
        if (method == "mirror_generation") {
            // 新版桌面从共享内存帧头读帧；低频核对 generation，发现壁纸进程重启/换分辨率后重开映射
            return if (!MirrorShm.available) {
                Bundle().apply { putBoolean("ok", false) }
            } else {
                Bundle().apply {
                    putBoolean("ok", true)
                    putInt("generation", MirrorShm.generation)
                    putInt("width", MirrorShm.width)
                    putInt("height", MirrorShm.height)
                }
            }
        }
        if (method == "mirror_shm") {
            val sm = MirrorShm.sharedMemory()
            return if (sm == null || !MirrorShm.available) {
                Bundle().apply { putBoolean("ok", false) }
            } else {
                Bundle().apply {
                    putBoolean("ok", true)
                    putParcelable("shm", sm)
                    putInt("generation", MirrorShm.generation)
                    putInt("width", MirrorShm.width)
                    putInt("height", MirrorShm.height)
                }
            }
        }
        if (method == "get_frame") {
            val meta = MirrorShm.meta()
            if (meta != null) {
                val ver = meta.getLong("version")
                val since = arg?.toLongOrNull() ?: -1L
                if (since > 0L && since == ver) {
                    return Bundle().apply {
                        putBoolean("ok", true)
                        putBoolean("unchanged", true)
                        putLong("version", ver)
                    }
                }
                val snap = MirrorShm.snapshotBitmap()
                if (snap != null) {
                    return Bundle().apply {
                        putBoolean("ok", true)
                        putParcelable("frame", snap)
                        putLong("version", ver)
                        putBoolean("blurred", meta.getBoolean("blurred", false))
                    }
                }
            }
            val bmp = FrameHub.latest
            return if (bmp == null || bmp.isRecycled) {
                Bundle().apply { putBoolean("ok", false) }
            } else {
                val ver = FrameHub.version
                // 桌面轮询时带上已知版本号；版本没变就不跨 Binder 传整张图
                val since = arg?.toLongOrNull() ?: -1L
                if (since > 0L && since == ver) {
                    Bundle().apply {
                        putBoolean("ok", true)
                        putBoolean("unchanged", true)
                        putLong("version", ver)
                    }
                } else {
                    Bundle().apply {
                        putBoolean("ok", true)
                        putParcelable("frame", bmp)
                        putLong("version", ver)
                        putBoolean("blurred", FrameHub.blurred)
                    }
                }
            }
        }
        if (method == "perf_state") {
            val p = WallpaperPerfMonitor.snapshot()
            return Bundle().apply {
                putBoolean("ok", true)
                putBoolean("active", p.active)
                putString("engine", p.engine)
                putInt("width", p.width)
                putInt("height", p.height)
                putFloat("fps", p.fps)
                putFloat("avg_frame_ms", p.avgFrameMs)
                putLong("max_frame_ms", p.maxFrameMs)
                putFloat("jank_ratio", p.jankRatio)
                putLong("frames", p.frames)
                putBoolean("over_limit", p.overLimit)
                putString("reason", p.reason)
                putLong("updated_at", p.updatedAt)
                putString("renderer", p.renderer)
                putFloat("pss_mb", p.pssMb)
                putFloat("java_heap_mb", p.javaHeapMb)
                putInt("recent_over_limit_count", p.recentEvents.size)
                putString(
                    "recent_over_limit",
                    p.recentEvents.joinToString("\n") { e ->
                        "${e.timeMs} fps=${"%.1f".format(e.fps)} avg=${"%.1f".format(e.avgFrameMs)}ms " +
                            "max=${e.maxFrameMs}ms jank=${"%.0f".format(e.jankRatio * 100f)}% ${e.reason}"
                    }
                )
            }
        }
        if (method == "slideshow_step") {
            val trusted = ctx.packageManager.checkSignatures(android.os.Binder.getCallingUid(), android.os.Process.myUid()) ==
                android.content.pm.PackageManager.SIGNATURE_MATCH
            if (!trusted || (arg != "previous" && arg != "next")) return null
            val result = if (SceneStore.isEnabled(ctx)) WallpaperSlideshow.step(ctx, arg == "previous")
                else WallpaperSlideshow.StepResult.DISABLED
            return Bundle().apply { putString("status", result.name) }
        }
        if (method == "music_state") {
            val st = WallpaperMusic.snapshot()
            return Bundle().apply {
                putBoolean("ok", true)
                putBoolean("active", st.active)
                putBoolean("has_music", st.hasMusic)
                putBoolean("playing", st.playing)
                putString("title", st.title)
                putBoolean("enabled", st.enabled)
                putBoolean("slideshow_enabled", SceneStore.isEnabled(ctx) && WallpaperSlideshow.config(ctx).enabled)
            }
        }
        if (method == "music_toggle") {
            val st = WallpaperMusic.toggle(ctx)
            return Bundle().apply {
                putBoolean("ok", true)
                putBoolean("active", st.active)
                putBoolean("has_music", st.hasMusic)
                putBoolean("playing", st.playing)
                putString("title", st.title)
                putBoolean("enabled", st.enabled)
                putBoolean("slideshow_enabled", SceneStore.isEnabled(ctx) && WallpaperSlideshow.config(ctx).enabled)
            }
        }
        if (method == "set_music_enabled") {
            val on = arg == "1" || arg.equals("true", ignoreCase = true)
            val st = WallpaperMusic.setMusicEnabled(ctx, on)
            return Bundle().apply {
                putBoolean("ok", true)
                putBoolean("active", st.active)
                putBoolean("has_music", st.hasMusic)
                putBoolean("playing", st.playing)
                putString("title", st.title)
                putBoolean("enabled", st.enabled)
                putBoolean("slideshow_enabled", SceneStore.isEnabled(ctx) && WallpaperSlideshow.config(ctx).enabled)
            }
        }
        if (method == "music_voice_pause") {
            val paused = WallpaperMusic.pauseForVoiceSession(ctx)
            return Bundle().apply {
                putBoolean("ok", true)
                putBoolean("paused", paused)
            }
        }
        if (method == "music_voice_resume") {
            val resumed = WallpaperMusic.resumeForVoiceSession(ctx)
            return Bundle().apply {
                putBoolean("ok", true)
                putBoolean("resumed", resumed)
            }
        }
        if (method == "debug_dump") {
            val fromShm = MirrorShm.meta()
            val bmp = MirrorShm.snapshotBitmap() ?: FrameHub.latest
            if (bmp == null || bmp.isRecycled) return Bundle().apply { putBoolean("ok", false) }
            return runCatching {
                val f = java.io.File(ctx.cacheDir, "mirror_debug.png")
                java.io.FileOutputStream(f).use {
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                Bundle().apply {
                    putBoolean("ok", true)
                    putString("path", f.absolutePath)
                    putLong("version", fromShm?.getLong("version") ?: FrameHub.version)
                    putLong("size", f.length())
                }
            }.getOrElse { Bundle().apply { putBoolean("ok", false); putString("err", it.toString()) } }
        }
        return super.call(method, arg, extras)
    }
}
