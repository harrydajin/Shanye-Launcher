package com.example.carlauncher.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import com.example.carlauncher.R
import com.example.carlauncher.data.LiveMirrorFrame
import com.example.carlauncher.data.Wallpaper
import com.example.carlauncher.data.WallpaperLibrary
import com.example.carshared.MirrorShmLayout
import com.example.carlauncher.theme.BackdropKind
import com.example.carlauncher.theme.LocalNightFade
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.ThemeSignal
import com.example.carlauncher.theme.bgBrush
import com.example.carlauncher.theme.computeTargetDarkness
import com.example.carlauncher.ui.anim.Motion
import com.example.carlauncher.ui.anim.UiTransition
import com.example.carlauncher.util.ResImage
import com.example.carlauncher.util.awaitResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 铺满整屏的壁纸。
 *
 * 两层意思：
 *  1. 用户自己选过图，就用他的图 —— 桌面不该抢这个决定权。
 *  2. 没选过，用主题自带的那套底，按日出日落算出的 darkness 在昼夜两张之间
 *     交叉淡入。白天到黄昏到夜里是连续变暗变蓝，不是到点硬切。
 *
 * 所有大图都不在组合期解码：要么走 `Wallpaper.load`（已经在线程池里），
 * 要么走 [ResImage]（IO 线程采样 + 缓存）。之前用 `painterResource()` 同步解，
 * 冷启动第一帧会在主线程里卡 280~850ms，正好被 gfxinfo 记成长帧。
 */
@Composable
fun WallpaperLayer(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val version = Wallpaper.version.value
    val bd = LocalTheme.current.backdrop
    // 系统动态壁纸模式：背后由系统 WallpaperService 渲染（如 Wallpaper Engine），
    // 这一层不再画任何自带背景，只留透明区域 + 很淡的压暗遮罩。
    val live = remember(version) { Wallpaper.isSystemLive(ctx) }
    val direct = remember(version) { Wallpaper.isDesktopLive(ctx) }
    val lakeStill = remember(version) { Wallpaper.lakeStill(ctx) }
    val ownWall = remember(version) { com.example.carlauncher.data.SystemLiveWallpaper.isOwnActive(ctx) }
    val nightShown = LocalNightFade.current >= 0.5f
    // 本地导入的应用内动态壁纸：按昼夜槽位取视频，缺一个时段时用另一个时段顶着
    val dynDay = remember(version) { Wallpaper.dynamicPath(ctx, false) }
    val dynNight = remember(version) { Wallpaper.dynamicPath(ctx, true) }
    val dynPath = if (live || lakeStill) null else if (nightShown) (dynNight ?: dynDay) else (dynDay ?: dynNight)
    val dynamicCover by produceState<ImageBitmap?>(null, dynPath) {
        value = if (dynPath == null) null else withContext(Dispatchers.IO) {
            val cover = WallpaperLibrary.coverForVideoPath(ctx, dynPath)
            if (cover != null && cover.isFile) {
                runCatching {
                    android.graphics.BitmapFactory.decodeFile(cover.absolutePath)?.asImageBitmap()
                }.getOrNull()
            } else null
        }
    }

    // 日、夜两张分开解。用户只选了一张时，那一张当底图，昼夜都铺它。
    val dayBmp by produceState<ImageBitmap?>(initialValue = null, version, live, dynPath) {
        value = if (live || dynPath != null) null else withContext(Dispatchers.IO) {
            Wallpaper.load(ctx, night = false)?.asImageBitmap()
        }
    }
    val nightBmp by produceState<ImageBitmap?>(initialValue = null, version, live, dynPath) {
        value = if (live || dynPath != null) null else withContext(Dispatchers.IO) {
            Wallpaper.load(ctx, night = true)?.asImageBitmap()
        }
    }

    // 主题自带的实景壁纸（大图）：初始值取缓存，没有就在 IO 线程解。
    val themeDay by produceState<ImageBitmap?>(
        initialValue = ResImage.cached(bd.wallDay),
        bd.wallDay
    ) {
        value = if (bd.wallDay != 0) {
            withContext(Dispatchers.IO) { ResImage.load(ctx, bd.wallDay) }
        } else null
    }
    val themeNight by produceState<ImageBitmap?>(
        initialValue = ResImage.cached(bd.wallNight),
        bd.wallNight
    ) {
        value = if (bd.wallNight != 0) {
            withContext(Dispatchers.IO) { ResImage.load(ctx, bd.wallNight) }
        } else null
    }

    // 没选壁纸又没配主题实景图时的内置昼夜两张
    val builtinDay by produceState<ImageBitmap?>(
        initialValue = ResImage.cached(R.drawable.bg_day)
    ) {
        value = withContext(Dispatchers.IO) { ResImage.load(ctx, R.drawable.bg_day) }
    }
    val builtinNight by produceState<ImageBitmap?>(
        initialValue = ResImage.cached(R.drawable.bg_night)
    ) {
        value = withContext(Dispatchers.IO) { ResImage.load(ctx, R.drawable.bg_night) }
    }

    // 和主题共用同一个 darkness 源：主题变深，壁纸跟着变深，两者不会打架。
    var target by remember { mutableStateOf(computeTargetDarkness(ctx)) }
    LaunchedEffect(ThemeSignal.tick) {
        while (true) {
            lifecycle.awaitResumed()
            target = computeTargetDarkness(ctx)
            delay(60_000)
        }
    }
    // 静态壁纸（主题自带 / 用户选的昼夜图）不再用连续 darkness 把两张照片半透明叠在一起：
    // 自动模式下黄昏那 40 分钟会同时看到雪山和星空（双重曝光）；而且主题色板在 0.7 就
    // 翻成夜间，壁纸夜图才 78% 不透明，底下白天图还透出来。现在跟主题色板同一个显示态
    // 二选一，整屏切换由 CarTheme 的快照淡出遮住；动态壁纸由壁纸 App 自己完成昼夜渲染。
    val darkTarget = if (live || dynPath != null) target else if (nightShown) 1f else 0f
    // 昼夜进度用 Animatable 而不是 animateFloatAsState 后按值读取：
    // 以前在组合里读 dark 再传给 Image(alpha=)/background()，1500ms 里
    // 壁纸层整棵子树每帧重组一次。现在 dark.value 只在 graphicsLayer /
    // drawBehind 的 lambda 里读，每帧只更新图层属性和绘制，不触发重组。
    val dark = remember { Animatable(darkTarget) }
    LaunchedEffect(darkTarget) {
        dark.animateTo(
            targetValue = darkTarget,
            animationSpec = tween(durationMillis = Motion.DAY_NIGHT_MS)
        ) {
            FrostedBackdrop.setDark(value)
        }
        FrostedBackdrop.setDark(darkTarget)
    }
    // 卡片里的磨砂背景必须和这里用同一个昼夜进度，否则夜图/veil 的两层会错开。
    LaunchedEffect(Unit) { FrostedBackdrop.setDark(dark.value) }
    DisposableEffect(Unit) {
        onDispose { FrostedBackdrop.clear() }
    }

    Box(modifier.fillMaxSize()) {
        if (live) {
            if (direct) {
                // 桌面窗口保持不透明。首帧尚未送达、壁纸升级或进程退出时保留本地背景。
                val cover = if (nightShown) themeNight ?: builtinNight else themeDay ?: builtinDay
                if (cover != null) Image(
                    bitmap = cover, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                DesktopWallpaperView(Modifier.fillMaxSize())
            }
            val glass = LocalTheme.current.shapes.glassCard
            if (ownWall && glass) {
                // 自研动态壁纸：从壁纸服务取低分辨率镜像帧，模糊后发布给磨砂卡片。
                // 镜像帧已经包含场景本身的昼夜调色，卡片里不再叠夜图，只按屏幕位置裁切。
                val dm = ctx.resources.displayMetrics
                val screenW = dm.widthPixels
                val screenH = dm.heightPixels
                LaunchedEffect(ownWall, glass, screenW, screenH, lifecycle) {
                    FrostedBackdrop.clear()
                    val initialCfg = withContext(Dispatchers.IO) {
                        com.example.carlauncher.data.SystemLiveWallpaper.readFrostConfig(ctx)
                    }
                    var blurRadius = initialCfg?.blurRadius
                        ?: com.example.carlauncher.data.LiveFrostConfig.DEFAULT_RADIUS
                    var mirrorIntervalMs = initialCfg?.intervalMs ?: 100L
                    var lastCfgAt = 0L
                    var lastFrameW = -1
                    var lastFrameVersion = -1L
                    var forceRepaint = false
                    // 新版壁纸走共享内存：桌面只拿一次 generation/尺寸，之后帧与配置都从帧头本地读，
                    // 稳态下不再每 50ms 调一次 mirror_meta。旧版壁纸仍回落到 Binder 轮询。
                    var shmReader: com.example.carlauncher.data.MirrorShmReader? = null
                    val shmPool = ArrayList<android.graphics.Bitmap>(3)
                    var shmPoolIndex = 0
                    var lastOpenAttemptAt = 0L
                    var lastGenCheckAt = 0L
                    var loggedHeaderMode = false
                    try {
                    while (true) {
                        // 不可见时挂起等待，不再每 250ms 醒来空转；回到前台立刻续上
                        lifecycle.awaitResumed()
                        val loopStart = android.os.SystemClock.elapsedRealtime()
                        var delayMs = mirrorIntervalMs
                        var reader = shmReader
                        // 壁纸换了分辨率（或性能降级/恢复）时会重建共享内存，旧映射的帧头会被标退役
                        if (reader != null && reader.isRetired()) {
                            val closing = reader
                            runCatching { closing.close() }
                            shmReader = null
                            reader = null
                            shmPool.clear()
                            shmPoolIndex = 0
                            lastFrameW = -1
                            lastFrameVersion = -1L
                            forceRepaint = true
                            lastOpenAttemptAt = 0L
                        }
                        // 壁纸进程被杀时旧映射不会自动失效：每 2s 轻量核对一次 generation，
                        // 发现新进程/新映射就关掉旧映射重开（相比原来 20Hz 轮询仍降低 97% 以上 Binder）。
                        if (reader != null && reader.isHeaderActive() &&
                            (lastGenCheckAt == 0L || loopStart - lastGenCheckAt >= 2000L)
                        ) {
                            lastGenCheckAt = loopStart
                            val checked = reader
                            val gen = withContext(Dispatchers.IO) {
                                com.example.carlauncher.data.SystemLiveWallpaper
                                    .readMirrorGeneration(ctx)
                            }
                            if (gen == null || gen != checked.generation) {
                                runCatching { checked.close() }
                                shmReader = null
                                reader = null
                                shmPool.clear()
                                shmPoolIndex = 0
                                lastFrameW = -1
                                lastFrameVersion = -1L
                                forceRepaint = true
                                loggedHeaderMode = false
                                lastOpenAttemptAt = 0L
                                continue
                            }
                        }
                        // 共享内存还没建立（壁纸刚启动）或刚换了一块：低频重试打开一次映射
                        if (reader == null &&
                            (lastOpenAttemptAt == 0L || loopStart - lastOpenAttemptAt >= 200L)
                        ) {
                            lastOpenAttemptAt = loopStart
                            val opened = withContext(Dispatchers.IO) {
                                com.example.carlauncher.data.SystemLiveWallpaper.openMirrorReader(ctx)
                            }
                            if (opened != null) {
                                reader = opened
                                shmReader = opened
                            }
                        }
                        val hr = reader
                        val headerMode = hr != null && hr.isHeaderActive()
                        if (headerMode && !loggedHeaderMode && hr != null) {
                            loggedHeaderMode = true
                            android.util.Log.i(
                                "CarLauncherWallpaper",
                                "mirror header mode active ${hr.width}x${hr.height} gen=${hr.generation}"
                            )
                        }
                        // 旧版壁纸路径：500ms 核对一次配置；新版路径直接从共享内存帧头读配置，
                        // 不再产生 isOwnActive/get_frost_config 的跨进程调用。
                        var reloadedCfg = false
                        fun reloadConfig(nowElapsed: Long) {
                            if (reloadedCfg || nowElapsed - lastCfgAt < 500L) return
                            reloadedCfg = true
                            lastCfgAt = nowElapsed
                            val cfg = com.example.carlauncher.data.SystemLiveWallpaper
                                .readFrostConfig(ctx)
                            if (cfg != null) {
                                if (cfg.blurRadius != blurRadius) forceRepaint = true
                                blurRadius = cfg.blurRadius
                                mirrorIntervalMs = cfg.intervalMs
                                delayMs = mirrorIntervalMs
                            }
                        }
                        if (headerMode) {
                            val cfgWord = hr!!.readConfigWord()
                            if (cfgWord != null && MirrorShmLayout.configValid(cfgWord)) {
                                val r = MirrorShmLayout.configRadius(cfgWord)
                                val f = MirrorShmLayout.configFps(cfgWord).coerceIn(
                                    com.example.carlauncher.data.LiveFrostConfig.MIN_FPS,
                                    com.example.carlauncher.data.LiveFrostConfig.MAX_FPS
                                )
                                val newInterval = ((1000 + f / 2) / f).toLong().coerceAtLeast(33L)
                                if (r != blurRadius) {
                                    blurRadius = r
                                    forceRepaint = true
                                }
                                if (newInterval != mirrorIntervalMs) mirrorIntervalMs = newInterval
                                delayMs = mirrorIntervalMs
                            }
                        } else {
                            reloadConfig(loopStart)
                        }

                        var frame: LiveMirrorFrame? = null
                        if (headerMode) {
                            val rr = hr!!
                            val word = rr.readFrameWord()
                            val ver = if (word != null) MirrorShmLayout.frameVersion(word) else 0L
                            val needFrame = word != null && ver > 0L &&
                                (ver != lastFrameVersion || rr.width != lastFrameW || forceRepaint)
                            if (needFrame) {
                                val slot = MirrorShmLayout.frameSlot(word!!)
                                val blurred = MirrorShmLayout.frameBlurred(word)
                                frame = withContext(Dispatchers.IO) {
                                    if (!rr.isHeaderActive()) return@withContext null
                                    if (blurred && rr.unchanged(slot, word, loopStart, forceRepaint || UiTransition.isActive)) {
                                        return@withContext null
                                    }
                                    if (shmPool.isEmpty() || shmPool[0].width != rr.width ||
                                        shmPool[0].height != rr.height || shmPool[0].isRecycled
                                    ) {
                                        shmPool.clear()
                                        repeat(3) {
                                            shmPool.add(
                                                android.graphics.Bitmap.createBitmap(
                                                    rr.width, rr.height,
                                                    android.graphics.Bitmap.Config.ARGB_8888
                                                )
                                            )
                                        }
                                        shmPoolIndex = 0
                                    }
                                    val idx = shmPoolIndex % shmPool.size
                                    val bmp = shmPool[idx]
                                    if (rr.copySlot(slot, bmp, expectedWord = word)) {
                                        if (blurred) rr.markPublished(loopStart)
                                        shmPoolIndex = (idx + 1) % shmPool.size
                                        LiveMirrorFrame(bmp, ver, blurred)
                                    } else null
                                }
                            }
                        } else {
                            frame = withContext(Dispatchers.IO) {
                                val meta = com.example.carlauncher.data.SystemLiveWallpaper
                                    .readMirrorMeta(ctx)
                                if (meta != null && meta.width > 0 && meta.height > 0) {
                                    if (meta.version == lastFrameVersion && meta.width == lastFrameW) {
                                        return@withContext null
                                    }
                                    var r = shmReader
                                    if (r == null || r.generation != meta.generation ||
                                        r.width != meta.width || r.height != meta.height
                                    ) {
                                        runCatching { r?.close() }
                                        shmReader = null
                                        val opened = com.example.carlauncher.data.SystemLiveWallpaper
                                            .openMirrorReader(ctx)
                                        if (opened != null) {
                                            shmReader = opened
                                            r = opened
                                        }
                                    }
                                    if (r != null) {
                                        if (shmPool.isEmpty() || shmPool[0].width != meta.width ||
                                            shmPool[0].height != meta.height || shmPool[0].isRecycled
                                        ) {
                                            shmPool.clear()
                                            repeat(3) {
                                                shmPool.add(
                                                    android.graphics.Bitmap.createBitmap(
                                                        meta.width, meta.height,
                                                        android.graphics.Bitmap.Config.ARGB_8888
                                                    )
                                                )
                                            }
                                            shmPoolIndex = 0
                                        }
                                        val idx = shmPoolIndex % shmPool.size
                                        val bmp = shmPool[idx]
                                        if (r.copySlot(meta.slot, bmp)) {
                                            shmPoolIndex = (idx + 1) % shmPool.size
                                            return@withContext LiveMirrorFrame(
                                                bmp, meta.version, meta.blurred
                                            )
                                        }
                                    }
                                }
                                // 只向壁纸进程要「比上次新」的帧；旧版壁纸没有共享内存通道时回落
                                // 原来的 Bitmap Bundle 协议，版本没变时回小包。
                                com.example.carlauncher.data.SystemLiveWallpaper
                                    .readOwnFrameVersioned(
                                        ctx,
                                        sinceVersion = lastFrameVersion.coerceAtLeast(0L),
                                        assumeActive = true
                                    )
                            }
                        }
                        if (frame != null) {
                            val bmp = frame.bitmap
                            val widthChanged = bmp.width != lastFrameW
                            // 帧宽变化（壁纸换了输出分辨率）时立刻重读配置（旧版路径需要；新版已在帧头跟随）
                            if (widthChanged && !headerMode) {
                                reloadedCfg = false
                                lastCfgAt = 0L
                                reloadConfig(android.os.SystemClock.elapsedRealtime())
                            }
                            // 旧版壁纸不支持 since 时仍会送回重复帧，按版本号跳过模糊
                            val duplicate = !widthChanged && frame.version > 0L &&
                                frame.version == lastFrameVersion
                            lastFrameW = bmp.width
                            if (frame.version > 0L) lastFrameVersion = frame.version
                            if (!duplicate || forceRepaint) {
                                forceRepaint = false
                                // 新版山野壁纸已在 GPU 上完成镜像模糊；旧版壁纸（未带
                                // preblurred 标记）才回落到桌面 CPU 模糊，保持兼容。
                                val blurred = if (frame.preblurred) {
                                    bmp.asImageBitmap()
                                } else {
                                    withContext(Dispatchers.Default) {
                                        blurLiveFrame(bmp, blurRadius)
                                    }
                                }
                                if (blurred != null) {
                                    FrostedBackdrop.publish(
                                        FrostedBackdropFrame(
                                            base = blurred,
                                            night = null,
                                            overlay = FrostedOverlay.NONE,
                                            screenW = screenW,
                                            screenH = screenH
                                        )
                                    )
                                }
                            }
                        }
                        val elapsed = android.os.SystemClock.elapsedRealtime() - loopStart
                        // 主题/日夜过渡期间降频但不完全暂停：整屏快照淡出时前景动画需要
                        // GPU 与主线程预算，20fps 镜像刷新会让底层卡片反复重绘（实测切
                        // 换过渡 84% jank）；同时也不能像早先那样整段冻结，否则 1.5s 后
                        // 磨砂背景会突然跳到新帧。降到 4fps 让背景缓慢跟上即可。
                        val intervalMs = if (UiTransition.isActive) {
                            maxOf(delayMs, 250L)
                        } else {
                            delayMs
                        }
                        delay((intervalMs - elapsed).coerceAtLeast(1L))
                    }
                    } finally {
                        // 不主动 recycle：Compose/RenderThread 可能还握着上一帧 ImageBitmap，
                        // 交给 GC 回收即可（最多 3 张镜像小图）。
                        runCatching { shmReader?.close() }
                        shmPool.clear()
                    }
                }
            } else {
                // 第三方动态壁纸/非玻璃主题：拿不到实时帧，退化为纯深色半透明玻璃底。
                SideEffect { FrostedBackdrop.clear() }
            }
            // 轻压暗，保证白色文字/图标在明亮壁纸上也能读；场景本身的日夜调色在壁纸 App 内完成。
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val a = if (ownWall) 0.03f else 0.10f + 0.08f * dark.value
                        // Android 8 透明窗口局部重绘可能保留上一次的遮罩，直接写入目标透明度。
                        if (!direct && android.os.Build.VERSION.SDK_INT <= 27) {
                            drawRect(Color.Black, alpha = a, blendMode = androidx.compose.ui.graphics.BlendMode.Src)
                        } else if (a > 0f) drawRect(Color.Black, alpha = a)
                    }
            )
        } else {
        // 白天有就先用白天那张；只选了夜间图，白天也铺它，总比空着强
        val base = dayBmp ?: nightBmp
        // 主题自带实景底（山野：天色 + 四层山峦）。
        // 内置那张抽象底相当于一张照片，压上去会把山、雾全盖住 ——
        // 所以实景底主题下不画它，只在用户自己选过壁纸时仍然尊重壁纸。
        val sky = bd.kind == BackdropKind.SKY
        // ---- 卡片磨砂背景 ----
        // 这块是后续视频动态壁纸的预留口：静态壁纸下先由 WallpaperLayer 生成
        // 低分辨率模糊帧；将来视频源可以按 FrostedBackdropFrame 的同样格式
        // 发布低帧率帧，卡片侧不需要知道背景是图还是视频。
        val glass = LocalTheme.current.shapes.glassCard
        val dm = ctx.resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        LaunchedEffect(
            glass, live, version, bd.wallDay, bd.wallNight, sky,
            base, dayBmp, nightBmp, themeDay, themeNight, builtinDay, builtinNight,
            dynPath, dynamicCover, screenW, screenH
        ) {
            if (live || !glass) {
                FrostedBackdrop.clear()
                return@LaunchedEffect
            }
            var srcBase: ImageBitmap? = null
            var srcNight: ImageBitmap? = null
            var overlay = FrostedOverlay.NONE
            when {
                dynPath != null -> {
                    // 动态壁纸用封面帧生成静态磨砂底，随昼夜槽位与视频封面切换；
                    // 不在桌面主线程每帧抓视频帧，避免抢占卡顿与功耗。
                    srcBase = dynamicCover
                    overlay = FrostedOverlay.USER
                }
                base != null -> {
                    srcBase = base
                    srcNight = if (dayBmp != null) nightBmp else null
                    overlay = FrostedOverlay.USER
                }
                bd.wallDay != 0 -> {
                    srcBase = themeDay
                    srcNight = themeNight
                    overlay = FrostedOverlay.THEME
                }
                !sky -> {
                    srcBase = builtinDay
                    srcNight = builtinNight
                    overlay = FrostedOverlay.BUILTIN
                }
            }
            if (srcBase == null && srcNight == null) {
                FrostedBackdrop.clear()
                return@LaunchedEffect
            }
            // 换图/换主题时先把旧帧撤掉，别让卡片短暂显示上一张壁纸的模糊色。
            FrostedBackdrop.clear()
            val blurred = withContext(Dispatchers.Default) {
                val baseBlur = srcBase?.let { blurWallpaper(it, screenW, screenH) }
                val nightBlur = srcNight?.let { blurWallpaper(it, screenW, screenH) }
                if (baseBlur == null && nightBlur == null) {
                    null
                } else FrostedBackdropFrame(
                    base = baseBlur,
                    night = nightBlur,
                    overlay = overlay,
                    screenW = screenW,
                    screenH = screenH
                )
            }
            FrostedBackdrop.publish(blurred)
        }
        if (dynPath != null) {
            // 本地导入的动态壁纸：封面兜底 → TextureView 静音循环播放 → 与静态图一致的压暗层
            val cover = dynamicCover
            if (cover != null) {
                Image(
                    bitmap = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            key(dynPath) {
                DynamicWallpaperView(file = java.io.File(dynPath), modifier = Modifier.fillMaxSize())
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(Color.Black, alpha = 0.18f + 0.18f * dark.value)
                    }
            )
        } else {
        if (sky) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(LocalTokens.current.bgBrush(bd))
            )
            if (base == null && bd.wallDay == 0) SkyBackdrop(Modifier.fillMaxSize())
        }
        // 兜底底：深色渐变（图片解不出来时至少不是纯黑一块）
        // 实景底主题已经在上面铺过天色，这层兜底会把山盖住，所以直接跳过。
        if (!sky) Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF0B1116),
                            Color(0xFF121A22),
                            Color(0xFF090D12)
                        )
                    )
                )
        )

        if (base != null) {
            // 只画当前这一张：日/夜两张都有时按主题显示态二选一，不把两张叠成双重曝光
            val shown = if (dayBmp != null && nightBmp != null) {
                if (nightShown) nightBmp!! else dayBmp!!
            } else base!!
            Image(
                bitmap = shown,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // 夜间把用户自己的照片也压一压，否则晚上白字照样糊在亮部上。
            // 压得比之前轻：用户选了自己的图，就该看得见，不该被压成黑底。
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(Color.Black, alpha = 0.18f + 0.18f * dark.value)
                    }
            )
        } else if (bd.wallDay != 0) {
            // ---- 主题自带的两套实景壁纸 ----
            // 同一时刻只铺一张（白天图或夜间图），避免自动模式黄昏时两张照片叠加；
            // 切换时刻和主题色板一致，整屏过渡交给 CarTheme 的旧画面快照淡出。
            val img = if (nightShown) (themeNight ?: themeDay) else (themeDay ?: themeNight)
            img?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            // veil：白天 rgba(255,255,255,.10) 提亮，夜里 rgba(3,7,12,.16) 压深
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(
                            androidx.compose.ui.graphics.lerp(
                                Color.White.copy(alpha = 0.10f),
                                Color(0xFF03070C).copy(alpha = 0.16f),
                                dark.value
                            )
                        )
                    }
            )
        } else if (!sky) {
            // ---- 内置昼夜两张图：同样只画当前一张，避免叠加 ----
            val img = if (nightShown) (builtinNight ?: builtinDay) else (builtinDay ?: builtinNight)
            img?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            // 夜里再压一层极淡的冷色，让"夜深"这件事更明显一点
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val a = 0.10f * dark.value
                        if (a > 0.0001f) drawRect(Color(0xFF04070C), alpha = a)
                    }
            )
            // 全局压暗：车机上卡片、图标都是白字，亮部必须压住。
            // 但不能压太狠 —— 压过头背景就成了一块纯黑，"昼夜过渡"也就没意义了。
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(Color(0xFF000000), alpha = 0.10f + 0.06f * dark.value)
                    }
            )
        }
        }
    }
}
}
