package com.example.carwallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLUtils
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import com.example.carshared.DayNightTransition
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * 场景动态壁纸（可选用本机安装的场景引擎）。
 *
 * 场景渲染内核每帧会自行绑定默认帧缓冲，普通离屏 FBO 截不到输出。这里给 EGL 上下文
 * 配一块 pbuffer 离屏表面：先让内核把场景画到 pbuffer，再读回像素、在壁纸 App 内
 * 用自写着色器做昼夜调色（曝光/色温/饱和度），最后合成到真正的系统壁纸表面。
 * 全部逻辑都在本 App 内完成，不依赖桌面做任何处理。
 */
class MountainWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = SystemEngine()

    private inner class SystemEngine : Engine() {
        private lateinit var session: ScenePlayback.Session

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            session = ScenePlayback.open(applicationContext, isPreview)
            setTouchEventsEnabled(true)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            session.attach(holder.surface, width, height)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            session.visibility(visible)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            session.detach()
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            session.close()
            super.onDestroy()
        }

        override fun onOffsetsChanged(xOffset: Float, yOffset: Float, xOffsetStep: Float,
                                      yOffsetStep: Float, xPixelOffset: Int, yPixelOffset: Int) {
            session.offset(if (xOffsetStep > 0f) xOffset else .5f, if (yOffsetStep > 0f) yOffset else .5f)
        }

        override fun onTouchEvent(event: MotionEvent) {
            super.onTouchEvent(event)
            session.touch(event)
        }
    }

    companion object {
        fun gradeForElevation(el: Float) = ScenePlayback.gradeForElevation(el)
    }
}

/** 系统壁纸和桌面直放共用渲染器。只有创建 Surface 的一方负责释放它。 */
internal class SceneTarget(val surface: Surface, w: Int, h: Int) {
    @Volatile var surfaceFrame = android.graphics.Rect(0, 0, w, h)
}

internal class ScenePlayback private constructor(private val applicationContext: Context) {
    @Volatile private var musicOwner: Session? = null
    private val liveEngines = mutableListOf<Session>()

    private fun claimMusicOwner(engine: Session) {
        musicOwner = engine
    }

    private fun releaseMusicOwner(engine: Session) {
        if (musicOwner !== engine) return
        val next = liveEngines.lastOrNull { it !== engine && it.canOwnMusic() }
        musicOwner = next
        if (next == null) WallpaperMusic.detach() else next.requestMusicAttach()
    }

    inner class Session(val isPreview: Boolean) {
        private var thread: RenderThread? = null
        private var target: SceneTarget? = null
        private var visible = true

        init { liveEngines.add(this) }

        fun canOwnMusic() = thread != null && target != null
        fun requestMusicAttach() { thread?.requestMusicAttach() }

        // 旧线程完成 EGL 清理后再启动下一档画质。过期请求不能抢走新的 Surface。
        internal fun restartAfter(previous: RenderThread) {
            android.os.Handler(applicationContext.mainLooper).post {
                val current = target ?: return@post
                if (thread !== previous || !current.surface.isValid) return@post
                thread = null
                start(current)
            }
        }

        private fun start(output: SceneTarget) {
            val bounds = output.surfaceFrame
            val next = RenderThread(this, SceneLayer(applicationContext), output, bounds.width(), bounds.height())
            thread = next
            next.setVisible(visible)
            next.start()
        }

        fun attach(surface: Surface, width: Int, height: Int) {
            if (width <= 0 || height <= 0 || !surface.isValid) return
            if (target?.surface !== surface) {
                detach()
                target = SceneTarget(surface, width, height)
            }
            resize(width, height)
        }

        fun resize(width: Int, height: Int) {
            val current = target ?: return
            if (width <= 0 || height <= 0) return
            current.surfaceFrame = android.graphics.Rect(0, 0, width, height)
            val existing = thread
            if (existing != null && existing.isAlive) {
                if (musicOwner !== this) {
                    claimMusicOwner(this)
                    existing.requestMusicAttach()
                }
                existing.resize(width, height)
            } else {
                claimMusicOwner(this)
                start(current)
            }
        }

        fun visibility(show: Boolean) {
            visible = show
            if (show && musicOwner !== this && canOwnMusic()) {
                claimMusicOwner(this)
                requestMusicAttach()
            }
            thread?.setVisible(show)
        }

        fun detach() {
            target = null
            val t = thread
            thread = null
            t?.shutdown()
            releaseMusicOwner(this)
        }

        fun close() {
            liveEngines.remove(this)
            detach()
        }

        fun offset(x: Float, y: Float) { thread?.offset(x, y) }
        fun touch(event: MotionEvent) {
            val t = thread ?: return
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                    t.sendTouch(true, event.x, event.y, event.pressure)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    t.sendTouch(false, event.x, event.y)
            }
        }
    }

    internal inner class RenderThread(
        private val engine: Session,
        private val lib: SceneLayer,
        private val holder: SceneTarget,
        private var width: Int,
        private var height: Int,
    ) : Thread("CarWallpaperRender") {
        private val frameClock = SceneFrameClock(applicationContext)
        @Volatile private var running = true
        @Volatile private var visible = true
        @Volatile private var pendingWidth = width
        @Volatile private var pendingHeight = height
        @Volatile private var musicAttachPending = false

        internal fun requestMusicAttach() {
            musicAttachPending = true
        }

        private fun ownsMusic(): Boolean = musicOwner === engine

        private var loadedPath: String? = null
        private var loadedStamp: Pair<Long, Long>? = null
        private var loadedLandscape = false
        private var lake: LakeRenderer? = null
        private val landscapeTag get() = if (lake != null) "lake" else "mtfuji"
        private val landscapeReady get() = lake != null || (mtProgram != 0 && mtDayTex != 0)

        private fun releaseLake() {
            lake?.release()
            lake = null
        }
        // 包内暴露 car_night / car_time_of_day 属性的场景：由车机端按系统主题/日夜总开关驱动
        private var loadedCarNight = false
        private var loadedCarTime = false
        // 包内着色器使用 g_AudioSpectrum 数组：每帧把系统输出混音的 64 段 FFT 喂给原生场景
        private var loadedAudioReactive = false
        private val spectrumFrame = FloatArray(64)
        private var sceneNightReady = false
        private var sceneNight = 0f
        private var sceneNightFrom = 0f
        private var sceneNightTarget = 0f
        // 当前主题语义上的昼夜程度（与场景是否暴露 car_night 无关）：用来判断
        // car_time_of_day 的大跳变是不是真的跨了日/夜，而不是自动↔固定日间这种同一时段内的对时。
        private var sceneDayNightTarget = 0f
        private var sceneNightAnimStart = 0L
        private var sceneNightLastPoll = 0L
        private var sceneNightApplied = Float.NaN
        private var sceneTime = 0.5f
        private var sceneTimeFrom = 0.5f
        private var sceneTimeTarget = 0.5f
        private var sceneTimeAnimStart = 0L
        private var sceneTimeApplied = Float.NaN

        // 视频壁纸：MediaPlayer 硬件解码 → SurfaceTexture(OES) → GPU 采样进 pbuffer，
        // 再走和场景相同的 GPU 调色/交叉淡化/镜像合成链路，全程不做 CPU 像素拷贝。
        private var loadedVideo = false
        private var videoHasAudioTrack = false
        private var videoAppliedGain = 0f
        private var lastMusicEnabled: Boolean? = null
        private var videoPlayer: MediaPlayer? = null
        private var videoSurfaceTexture: SurfaceTexture? = null
        private var videoInputSurface: Surface? = null
        private var videoOesTex = 0
        private var videoProgram = 0
        // 视频直出着色器（OES 采样 + 调色一次完成，正常播放不经过中间 FBO）
        private var videoGradedProgram = 0
        private var vgAPos = 0
        private var vgAUv = 0
        private var vgUTex = 0
        private var vgUTexMatrix = 0
        private var vgUUvScale = 0
        private var vgUUvOffset = 0
        private var vgUFlip = 0
        private var vgUBright = 0
        private var vgUTint = 0
        private var vgUSat = 0
        private var videoSx = 1f
        private var videoSy = 1f
        private var videoOx = 0f
        private var videoOy = 0f
        private var videoQuadVbo = 0
        private var videoAPos = 0
        private var videoAUv = 0
        private var videoUTex = 0
        private var videoUTexMatrix = 0
        private var videoUUvScale = 0
        private var videoUUvOffset = 0
        private var videoWidth = 0
        private var videoHeight = 0
        private var videoHasFrame = false
        private var videoPausedHidden = false
        private val videoMtx = FloatArray(16)
        private val videoFrameMs = 33L
        private var videoLastFrameTs = 0L
        // 视频直通合成：OES 直接在 compContext 里渲染进 textureId 的 FBO，
        // 不再经过“场景上下文画 pbuffer → glCopyTexSubImage2D → 合成上下文”的
        // 两次上下文切换和一次整屏 GPU 拷贝。
        private var videoFbo = 0
        private var videoFboTex = 0
        private var videoFboW = 0
        private var videoFboH = 0

        // Mt. Fuji 轻型场景：三张背景贴图 + 权重交叉淡化 + 夜间星星/飞鸟动态层
        private var mtProgram = 0
        private var mtQuadVbo = 0
        private var mtAPos = 0
        private var mtAUv = 0
        private var mtUDay = 0
        private var mtUSunset = 0
        private var mtUNight = 0
        private var mtUWeights = 0
        private var mtDayTex = 0
        private var mtSunsetTex = 0
        private var mtNightTex = 0
        // Mt. Fuji 动态层：夜间闪烁星星（点精灵）+ 飞鸟（十六帧序列帧）
        private var mtBirdProgram = 0
        private var mtBirdVbo = 0
        private var mtBirdTex = 0
        private var mtBirdAPos = 0
        private var mtBirdAUv = 0
        private var mtBirdAAlpha = 0
        private var mtBirdUTex = 0
        private var mtBirdUColor = 0
        private var mtStarProgram = 0
        private var mtStarVbo = 0
        private var mtStarAPos = 0
        private var mtStarASize = 0
        private var mtStarAAlpha = 0
        private val mtStarVerts = FloatArray(MtFujiEffects.STAR_COUNT * 4)
        private val mtBirdVerts = FloatArray(MtFujiEffects.birds.size * 6 * 5)
        private val mtEffectBuf = ByteBuffer.allocateDirect(
            maxOf(MtFujiEffects.STAR_COUNT * 4, MtFujiEffects.birds.size * 6 * 5) * 4
        ).order(ByteOrder.nativeOrder()).asFloatBuffer()
        private var mtWeights = floatArrayOf(1f, 0f, 0f)
        private var mtFrom = floatArrayOf(1f, 0f, 0f)
        private var mtTarget = floatArrayOf(1f, 0f, 0f)
        private var mtAnimStart = 0L
        private var mtLastPoll = 0L
        private var mtDirty = true
        // Mt.Fuji 壁纸切换过渡：在 scene 上下文里把当前帧渲染到共享纹理的 FBO，
        // 再用合成着色器与上一张壁纸交叉淡化；非过渡期仍直接画窗口，不增加额外开销。
        private var mtFbo = 0
        private var mtFboTex = 0
        private var pbufW = 0
        private var pbufH = 0
        private val mtEase =
            android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)

        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var compContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var mirrorSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var eglConfig: EGLConfig? = null

        // 给桌面磨砂卡片用的镜像帧：分辨率、模糊半径由山野壁纸设置里的磨砂配置控制
        private var mirrorW = 0
        private var mirrorH = 0
        private var mirrorPixelBuf: ByteBuffer? = null
        // 三缓冲复用输出位图：每帧 createBitmap 会在壁纸进程产生 ~1MB/帧的分配
        // （640×360@20fps 约 18MB/s），频繁触发 GC 拖慢整个系统。
        private var mirrorBitmaps: Array<Bitmap?> = emptyArray()
        private var mirrorBitmapIndex = 0
        private var lastMirrorAt = 0L
        private var mirrorIntervalMs = FrostConfigStore.intervalMsForFps(
            FrostConfigStore.DEFAULT_FPS
        )
        private var mirrorBlurRadius = FrostConfigStore.DEFAULT_RADIUS
        private var mirrorFrameFps = FrostConfigStore.DEFAULT_FPS
        // 运行时性能自动降级：超限时临时降低镜像帧率/宽度/模糊半径，30 秒后恢复
        // Reduce the secondary mirror only. The actual wallpaper keeps its animation clock and resolution.
        private val modestMirror = android.os.Build.VERSION.SDK_INT < 27 ||
            applicationContext.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
        private var perfDegradeActive = false
        private var perfDegradeUntil = 0L
        // GPU 侧镜像模糊：2 遍可分离盒式模糊（每遍 H + V），在壁纸进程完成，
        // 桌面收到的直接是已模糊帧，不再在桌面线程里做 CPU 像素模糊。
        private var mirrorBlurProgram = 0
        private var mirrorBlurAPos = 0
        private var mirrorBlurAUv = 0
        private var mirrorBlurUTex = 0
        private var mirrorBlurUStep = 0
        private var mirrorBlurURadius = 0
        private var mirrorBlurTex = IntArray(2)
        private var mirrorBlurFbo = 0
        private var mirrorBlurW = 0
        private var mirrorBlurH = 0

        private var mirrorFlipBuf: ByteBuffer? = null
        // 镜像异步读回：双 PBO + fence，把 glReadPixels 的 GPU→CPU 等待挪到帧末空闲时间，
        // 不阻塞场景渲染提交；失败时回落到原来的同步 readMirrorPixels。
        private val mirrorPbo = IntArray(2)
        private var mirrorPboNextIndex = 0
        private var mirrorPboSize = 0
        private var mirrorPboPending = false
        private var mirrorPboActiveId = 0
        private var mirrorPboActiveTopDown = false
        private var mirrorPboActivePreblurred = false
        private var mirrorPboFence = 0L
        private var mirrorPboFallback = false
        /** 场景上下文里把窗口后缓冲直接缩放到镜像尺寸的 FBO/纹理，供直出帧省掉整屏拷贝 */
        private var mirrorBlitFbo = 0
        private var mirrorBlitTex = 0
        private var mirrorBlitW = 0
        private var mirrorBlitH = 0
        private var textureId = 0
        /** 上一帧是否走了稳态直出窗口表面（直出帧不更新 textureId；非直出帧会同步更新 textureId） */
        private var genericDrawnDirect = false
        private var program = 0
        private var quadVbo = 0
        private var aPos = 0
        private var aUv = 0
        private var uTex = 0
        private var uTint = 0
        private var uBright = 0
        private var uSat = 0
        // 场景切换（指定日/夜壁纸等）时，用上一帧画面做统一的昼夜过渡交叉淡化
        private var uOldTex = 0
        private var uTrans = 0
        private var uFlip = 0
        private var transFromTex = 0
        private var transTexW = 0
        private var transTexH = 0
        // 视频快照写入过渡贴图的 FBO（compContext 内）
        private var transFbo = 0
        private var transStartElapsed = 0L
        private var transAlpha = 1f
        // 强制日/夜大跳变时的多段平滑快进：沿时间正向拆成若干关键相（如 日→黄昏→夜），
        // 每段把上一相的末帧存进过渡贴图再交叉淡化到下一相，整段总时长仍为 DAY_NIGHT_MS。
        private var timeCrossActive = false
        private var timeCrossKeys = FloatArray(0)
        private var timeCrossIndex = 0
        private var timeCrossStartElapsed = 0L
        private var timeCrossSegMs = 1L
        // 强制日夜跳变前用 64×36 小图探测时间轴中点是否真的存在独立中间相（如黄昏）。
        // 只有两相（日/夜）的壁纸中点会与起点或终点几乎一致，此时回退到单段交叉淡化，
        // 避免无意义的“半程等待/半程空放”。
        private var probeFbo = 0
        private var probeReadFbo = 0
        private var probeTex = 0
        private var probeBuf: java.nio.ByteBuffer? = null
        private val phaseThumbDiffThreshold = 8f
        // 过渡期间旧壁纸仍为动态源时保持其存活并逐帧重画，避免交叉淡化一开始就冻住
        private var transOldVideo = false
        private var transOldVideoGrade = floatArrayOf(1f, 1f, 1f, 1f, 1f)
        private var transOldScene = false
        private var genericFrameReady = false
        private val transEase =
            android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)

        // 昼夜调色参数：亮度、RGB 色温、饱和度
        @Volatile private var grade = floatArrayOf(1f, 1f, 1f, 1f, 1f)
        // 目标调色与过渡起点：切换日/夜档位时走统一的昼夜过渡时长，
        // 和桌面图标、卡片的色板过渡同步，不再硬切闪一下
        private var gradeTarget = floatArrayOf(1f, 1f, 1f, 1f, 1f)
        private var gradeFrom = floatArrayOf(1f, 1f, 1f, 1f, 1f)
        private var gradeAnimStart = 0L
        private var gradeReady = false
        private val gradeEase =
            android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)

        fun setVisible(v: Boolean) {
            if (v && !visible) mtDirty = true
            visible = v
            if (ownsMusic()) WallpaperMusic.setVisible(applicationContext, v)
        }
        fun resize(w: Int, h: Int) { pendingWidth = w; pendingHeight = h }

        fun shutdown() {
            running = false
            interrupt()
            runCatching { join(1200) }
        }

        fun offset(x: Float, y: Float) = lib.align(x,y)
        fun sendTouch(down: Boolean, x: Float, y: Float, force: Float = 1f) {
            lib.touch(down, x, y, force)
        }

        private var restart = false
        private val speed = LakeSpeed()
        private var nextModeCheck = 0L

        private fun targetMode(cap: LakeMode): LakeMode {
            val app = applicationContext
            val selected = LakeSupport.preferred(app, cap)
            if (cap != LakeMode.FULL || selected == LakeMode.FULL) return selected
            // 非栖湖场景、下一张幻灯片均继续使用原管线。
            val key = runCatching {
                DayNight.resolveActive(app, System.currentTimeMillis(), engine.isPreview)?.path
                    ?: SceneStore.currentKey(app)
            }.getOrNull()
            if (key == LakeScene.PATH) return selected
            if (!engine.isPreview) LakeSupport.limitedBySpeed = false
            return LakeMode.FULL
        }

        private fun keepMode(cap: LakeMode, current: LakeMode): Boolean {
            if (!running || restart) return false
            // 壁纸隐藏期间不要为了判断档位而轮询幻灯片、解析文件。
            if (!visible) return true
            val now = android.os.SystemClock.elapsedRealtime()
            if (now >= nextModeCheck) {
                nextModeCheck = now + 400L
                if (targetMode(cap) != current) restart = true
            }
            return !restart
        }

        override fun run() {
            val app = applicationContext
            try {
                val cap = LakeSupport.choose(LakeSupport.gl(app), live = true, picker = false, active = true)
                val initial = targetMode(cap)
                val preview = engine.isPreview
                if (!preview) {
                    LakeSupport.runningMode = null
                    LakeSupport.driverFallback = false
                }
                if (initial == LakeMode.FULL) {
                    try {
                        runFull()
                        return
                    } catch (e: InterruptedException) {
                        throw e
                    } catch (e: Throwable) {
                        if (!running || !holder.surface.isValid) return
                        if (!lakeFallback) throw e
                        if (!preview) LakeSupport.driverFallback = true
                        Log.w(TAG, "Lake GL3 unavailable, trying ES2", e)
                    }
                }
                if (!running || !holder.surface.isValid) return
                if (!preview) FrameHub.clear()
                LakeWindow(app, holder.surface, { holder.surfaceFrame }, alive = { keepMode(cap, initial) },
                    visible = { visible && (preview || SceneStore.isEnabled(app)) },
                    desktop = !preview, staticOnly = initial == LakeMode.STATIC,
                    onMode = { mode ->
                        if (!preview) {
                            LakeSupport.runningMode = mode
                            if (mode != initial) LakeSupport.driverFallback = true
                            if (mode == LakeMode.STATIC) {
                                WallpaperPerfMonitor.onEngineLoaded("lake_static")
                                WallpaperPerfMonitor.pause()
                            }
                            Log.i(TAG, "Lake desktop mode=$mode")
                        }
                    }
                ).render(cap != LakeMode.STATIC)
            } catch (_: InterruptedException) {
                Log.i(TAG, "render thread interrupted")
            } catch (t: Throwable) {
                Log.e(TAG, "render thread failed", t)
            } finally {
                if (restart && running) engine.restartAfter(this)
            }
        }

        private var lakeFallback = true

        private fun runFull() {
            try {
                check(initEgl()) { "GLES 3 wallpaper window unavailable" }
                lakeFallback = false
                val appCtx = applicationContext
                SceneStore.retireOldSamples(appCtx)
                // 系统确认页可以预览默认场景，确认前不改动桌面开关。
                val systemPreview = engine.isPreview
                if (systemPreview || SceneStore.isEnabled(appCtx)) {
                    val initialKey = runCatching {
                        DayNight.resolveActive(appCtx, System.currentTimeMillis(), systemPreview)?.path
                            ?: SceneStore.currentKey(appCtx)
                    }.getOrElse { SceneStore.DEFAULT_SCENE }
                    if (LakeScene.isLandscape(initialKey)) {
                        loadLandscape(appCtx, initialKey)
                    } else if (VideoWallpaper.isVideoPath(initialKey)) {
                        loadVideo(File(initialKey))
                    } else {
                        loadScene(File(initialKey))
                    }
                }
                lastMusicEnabled = SceneStore.isEnabled(appCtx)

                var frames = 0L
                var lastPrefCheck = 0L
                var lastGradeCheck = 0L
                var lastMirrorCfgCheck = 0L
                var lastVideoDrawAt = -1L
                var lastDrawnGrade: FloatArray? = null
                while (running) {
                    if (!holder.surface.isValid) break
                    if (!visible) {
                        speed.reset()
                        lastVideoDrawAt = -1L
                        cancelPendingMirrorPbo()
                        if (!systemPreview) WallpaperPerfMonitor.pause()
                        syncVideoPlayback(false)
                        Thread.sleep(80)
                        continue
                    }
                    if (musicAttachPending) {
                        musicAttachPending = false
                        if (ownsMusic()) attachMusicForLoaded(appCtx)
                    }
                    val frameStart = android.os.SystemClock.elapsedRealtime()
                    val pw = pendingWidth
                    val ph = pendingHeight
                    if (pw > 0 && ph > 0 && (pw != width || ph != height)) {
                        lastVideoDrawAt = -1L
                        width = pw
                        height = ph
                        if (mirrorW > 0 && mirrorHeightFor(mirrorW, width, height) != mirrorH) {
                            FrameHub.clear()
                            createMirrorSurface(mirrorW, width, height)
                        }
                        if (loadedLandscape) {
                            mtDirty = true
                        } else {
                            recreateTarget(width, height)
                            EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                            if (!loadedVideo && lib.ready) {
                                lib.resize(width, height)
                            }
                        }
                    }
                    val now = System.currentTimeMillis()
                    val enabledNow = systemPreview || SceneStore.isEnabled(appCtx)
                    if (lastMusicEnabled != enabledNow) {
                        val prev = lastMusicEnabled
                        lastMusicEnabled = enabledNow
                        if (prev == true && !enabledNow) {
                            if (ownsMusic()) WallpaperMusic.detach()
                        } else if (prev == false && enabledNow) {
                            if (ownsMusic()) attachMusicForLoaded(appCtx)
                        }
                    }
                    // 与桌面同一时刻起步：轮询间隔从 1s 缩到 200ms，避免桌面色板/图标/卡片
                    // 已经开始 1500ms 过渡后，壁纸还晚最多 1s 才启动，看起来像两套时长。
                    if (now - lastPrefCheck >= 200L) {
                        lastPrefCheck = now
                        if (targetMode(LakeMode.FULL) != LakeMode.FULL) {
                            restart = true
                            return
                        }
                        checkSceneChange(appCtx, now)
                    }
                    // 性能超限时临时降级磨砂输出，恢复后再还原用户设置
                    if (WallpaperPerfMonitor.consumeOverLimitSignal()) {
                        perfDegradeActive = true
                        perfDegradeUntil = now + 30_000L
                        Log.i(TAG, "性能超限：临时降低磨砂输出（30 秒）")
                        applyMirrorRuntimeConfig(FrostConfigStore.get(appCtx), now)
                    }
                    if (perfDegradeActive && now >= perfDegradeUntil) {
                        perfDegradeActive = false
                        Log.i(TAG, "性能自动降级结束，恢复磨砂配置")
                        applyMirrorRuntimeConfig(FrostConfigStore.get(appCtx), now)
                    }
                    // 磨砂镜像配置变更：分辨率变了重建 pbuffer，帧率变了更新发布间隔
                    if (now - lastMirrorCfgCheck >= 500L) {
                        lastMirrorCfgCheck = now
                        applyMirrorRuntimeConfig(FrostConfigStore.get(appCtx), now)
                    }
                    // 关闭「启用壁纸」后不再使用任何壁纸：暂停渲染，等重新启用并选好壁纸再恢复
                    if (!enabledNow || (!loadedLandscape && loadedPath == null)) {
                        speed.reset()
                        cancelPendingMirrorPbo()
                        if (!systemPreview) WallpaperPerfMonitor.pause()
                        syncVideoPlayback(false)
                        if (FrameHub.latest != null) FrameHub.clear()
                        Thread.sleep(120)
                        continue
                    }
                    if (loadedVideo) {
                        // 先按当前焦点/外部音乐状态把音量设好再起播，避免返回桌面瞬间漏出一帧声音
                        syncVideoAudio()
                        syncVideoPlayback(true)
                    }

                    if (loadedLandscape) {
                        lake?.update(now) ?: updateMtFujiState(appCtx, now)
                        // 壁纸切换过渡（来自/前往其他壁纸）同样走统一交叉淡化计时
                        if (transStartElapsed > 0L || timeCrossActive) updateTransitionAlpha()
                        drawLandscape(now)
                        maybePublishLandscapeMirror(now)
                        mtDirty = false
                        frames++
                        if (!systemPreview) {
                            val fps = WallpaperPerfMonitor.onFrame(landscapeTag, width, height)
                            if (lake != null) {
                                LakeSupport.runningMode = LakeMode.FULL
                                if (transStartElapsed > 0L || timeCrossActive) speed.reset()
                                else if (fps != null && speed.sample(fps, LakeSupport.choice(appCtx) == LakeChoice.AUTO)) {
                                    LakeSupport.limitedBySpeed = true
                                    Log.i(TAG, "Lake sustained low FPS, switching to compatibility")
                                    restart = true
                                    return
                                }
                            } else {
                                LakeSupport.runningMode = null
                                speed.reset()
                            }
                        }
                        frameIdleWait(frameStart, MT_FRAME_MS)
                        continue
                    }

                    if (now - lastGradeCheck >= 250L) {
                        lastGradeCheck = now
                        val target = computeGrade(appCtx, now)
                        if (!gradeReady) {
                            gradeTarget = target
                            gradeFrom = target.copyOf()
                            grade = target.copyOf()
                            gradeAnimStart = now
                            gradeReady = true
                        } else if (gradeDiffers(target, gradeTarget)) {
                            gradeFrom = grade.copyOf()
                            gradeTarget = target
                            gradeAnimStart = now
                        }
                    }
                    if (loadedCarNight || loadedCarTime) updateSceneNightState(appCtx, now)
                    if (gradeReady) {
                        val t = ((now - gradeAnimStart) / DAY_NIGHT_MS).coerceIn(0f, 1f)
                        if (t < 1f) {
                            val e = gradeEase.getInterpolation(t)
                            grade = lerpGrade(gradeFrom, gradeTarget, e)
                        } else if (grade !== gradeTarget) {
                            grade = gradeTarget
                        }
                    }
                    updateTransitionAlpha()

                    // 1) 画源画面
                    val g = grade
                    var directVideo = false
                    // 通用场景稳态直出：无切换过渡、无调色时，场景渲染器 直接画到窗口表面并 swap，
                    // 跳过 pbuffer 拷贝和全屏合成 shader；只有需要发布磨砂镜像的帧才把窗口画面拷回纹理。
                    var directScene = !loadedVideo && !loadedLandscape && loadedPath != null && lib.ready &&
                        transStartElapsed <= 0L && !timeCrossActive && transAlpha >= 0.999f &&
                        isNeutralGrade(g)
                    var directSceneMirrorDue = false
                    var directSceneMirrorBlit = false
                    if (loadedVideo) {
                        // 视频直通：整个过程都在 compContext 内完成
                        EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)
                        val previousTs = videoLastFrameTs
                        val hasFrame = prepareVideoFrame()
                        // 正常播放：OES 直接采样 + 调色输出到窗口，一次全屏 pass 完成；
                        // 只有场景交叉淡化期间才落到 textureId 走混合 shader。
                        directVideo = hasFrame && transStartElapsed <= 0L
                        if (directVideo) {
                            // 仍然逐次轮询 SurfaceTexture。源帧未变且没有调色、过渡或镜像任务时，
                            // 跳过重复的全屏着色和 swap，低帧率视频尤其明显。
                            if (previousTs == videoLastFrameTs && lastDrawnGrade === g &&
                                lastVideoDrawAt >= 0L && frameStart - lastVideoDrawAt in 0L..120L &&
                                !timeCrossActive && !mirrorPublishDue()) {
                                frameIdleWait(frameStart, videoFrameMs)
                                continue
                            }
                            lastVideoDrawAt = frameStart
                            lastDrawnGrade = g
                            drawVideoGradedDirect(g)
                        } else {
                            lastVideoDrawAt = -1L
                            drawVideoToFbo()
                            // 旧场景→新视频：旧场景不关闭，过渡期间继续逐帧更新旧画面
                            if (transOldScene && transStartElapsed > 0L) {
                                refreshOldSceneTransitionTexture()
                            }
                        }
                    } else if (directScene) {
                        // 场景直接画到系统壁纸表面（场景渲染器 画默认帧缓冲 = windowSurface）
                        EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                        GLES20.glViewport(0, 0, width, height)
                        if (loadedCarNight || loadedCarTime) applySceneBridge()
                        if (loadedAudioReactive) {
                            WallpaperAudioSpectrum.fill(spectrumFrame)
                            lib.audio(spectrumFrame)
                        }
                        lib.draw()
                        if (mirrorPublishDue()) {
                            // 磨砂镜像只需 320x180 级别的画面：先用 GPU blit 直接缩放读窗口后缓冲，
                            // 省掉 1280x720 整屏拷贝到 textureId 再画一遍镜像合成；blit 失败则回落旧路径。
                            if (blitWindowToMirrorTarget()) {
                                directSceneMirrorBlit = true
                            } else {
                                if (textureId == 0) createCompositeTexture(width, height)
                                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
                                GLES20.glCopyTexSubImage2D(
                                    GLES20.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height
                                )
                                directSceneMirrorDue = true
                            }
                        }
                        if (lib.pacedScene) frameClock.beforeSwap(display,windowSurface)
                        EGL14.eglSwapBuffers(display, windowSurface)
                        genericDrawnDirect = true
                        genericFrameReady = true
                    } else {
                        // 非直出帧（昼夜调色 / 过渡）：同样由 场景渲染器 直接画到窗口后缓冲，
                        // 在同一场景上下文里拷进合成贴图再做全屏调色合成，省掉 pbuffer 中转和一次上下文切换。
                        EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                        GLES20.glViewport(0, 0, width, height)
                        if (loadedCarNight || loadedCarTime) applySceneBridge()
                        if (loadedAudioReactive) {
                            WallpaperAudioSpectrum.fill(spectrumFrame)
                            lib.audio(spectrumFrame)
                        }
                        lib.draw()
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                        genericDrawnDirect = false

                        // GPU 内直接把窗口后缓冲画面拷进合成贴图。
                        // 不再走 glReadPixels + glTexSubImage2D 的 CPU 往返：实测车机上 1280x720
                        // 回读单帧要 40~70ms，是切换过渡和日常帧率的主要瓶颈。
                        if (textureId == 0) createCompositeTexture(width, height)
                        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
                        GLES20.glCopyTexSubImage2D(
                            GLES20.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height
                        )
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
                    }
                    // 旧视频→新场景：旧视频播放器不释放，过渡期间继续解码并重画过渡贴图
                    if (!directVideo && transOldVideo && transStartElapsed > 0L) {
                        updateLiveOldVideoTransitionTexture()
                        if (!loadedVideo) {
                            // 新场景的调色合成仍在场景上下文内完成（上面刚画好的窗口后缓冲/合成贴图）
                            EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                        }
                    }
                    if (directVideo) {
                        EGL14.eglSwapBuffers(display, windowSurface)
                        maybePublishVideoMirrorDirect(g)
                        genericFrameReady = true
                    } else if (directScene) {
                        // 稳态直出已经在本帧内完成 swap；只有到点的镜像帧需要补发低分辨率模糊帧
                        if (directSceneMirrorBlit) maybePublishBlitMirror()
                        else if (directSceneMirrorDue) maybePublishCompositeMirror(g)
                    } else {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    GLES20.glViewport(0, 0, width, height)
                    GLES20.glDisable(GLES20.GL_DEPTH_TEST)
                    GLES20.glDisable(GLES20.GL_BLEND)
                    GLES20.glColorMask(true, true, true, true)
                    GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
                    GLES20.glDisable(GLES20.GL_CULL_FACE)
                    GLES20.glClearColor(0f, 0f, 0f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    GLES20.glUseProgram(program)
                    if (textureId == 0) createCompositeTexture(width, height)
                    // 合并到场景上下文后，场景渲染器 渲染可能在任意纹理单元留下 sampler 对象；
                    // 只用 glBindSampler(0,0) 清 unit0 会让 unit1 的旧画面走残留 sampler
                    //（滤波/环绕不匹配时采样为黑），导致日夜交叉淡化从黑场淡入。
                    android.opengl.GLES30.glBindSampler(0, 0)
                    android.opengl.GLES30.glBindSampler(1, 0)
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
                    GLES20.glUniform1i(uTex, 0)
                    GLES20.glUniform1f(uBright, g[0])
                    GLES20.glUniform3f(uTint, g[1], g[2], g[3])
                    GLES20.glUniform1f(uSat, g[4])
                    GLES20.glUniform1f(uFlip, 0f)
                    ensureTransitionTexture()
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, transFromTex)
                    GLES20.glUniform1i(uOldTex, 1)
                    GLES20.glUniform1f(uTrans, transAlpha)
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
                    GLES20.glEnableVertexAttribArray(aPos)
                    GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, 0)
                    GLES20.glEnableVertexAttribArray(aUv)
                    GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, 8)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    GLES20.glDisableVertexAttribArray(aPos)
                    GLES20.glDisableVertexAttribArray(aUv)
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
                    GLES20.glUseProgram(0)
                    if (!loadedVideo && transStartElapsed == 0L && lib.pacedScene)
                        frameClock.beforeSwap(display,windowSurface)
                    EGL14.eglSwapBuffers(display, windowSurface)
                    maybePublishCompositeMirror(g)
                    genericFrameReady = true
                    }

                    frames++
                    if (!systemPreview) {
                        LakeSupport.runningMode = null
                        speed.reset()
                        WallpaperPerfMonitor.onFrame(if (loadedVideo) "video" else "scene", width, height)
                    }
                    if (frames == 1L || frames == 60L || frames == 600L) {
                        Log.i(TAG, "frame $frames ok, err=${GLES20.glGetError()}, grade=${grade.joinToString { "%.2f".format(it) }}")
                    }
                    // 自研动态场景跟随显示刷新，视频与其他后端保持各自节奏。场景过渡（切换/日夜交叉淡化）
                    // 期间降到约 17fps：此时前景桌面也在做主题淡出，降低壁纸争抢 GPU
                    // 的频次；同时保留高于性能监控 15fps 下限的余量。
                    // 帧末空闲窗口顺便等待并发布上一帧排队的异步镜像回读，不推迟下一帧。
                    val targetMs = when {
                        loadedVideo -> videoFrameMs
                        transStartElapsed > 0L -> 56L
                        // Poll the mirror fence first, then pace animated scenes off the display.
                        lib.pacedScene -> 0L
                        else -> 42L
                    }
                    frameIdleWait(frameStart, targetMs)
                    if (targetMs == 0L) frameClock.awaitNext()
                }
                Log.i(TAG, "render loop exit, frames=$frames")
            } finally {
                if (display != EGL14.EGL_NO_DISPLAY && context != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                    releaseVideoGl()
                    releaseLake()
                    releaseMtFujiGl()
                }
                releaseScene()
                if (display != EGL14.EGL_NO_DISPLAY && compContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)
                    releaseGl()
                }
                releaseEgl()
                if (!engine.isPreview) WallpaperPerfMonitor.pause()
                if (ownsMusic()) WallpaperMusic.detach()
            }
        }

        private fun initEgl(): Boolean {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) {
                Log.e(TAG, "eglGetDisplay failed")
                return false
            }
            val ver = IntArray(2)
            if (!EGL14.eglInitialize(display, ver, 0, ver, 1)) {
                Log.e(TAG, "eglInitialize failed")
                return false
            }
            val cfgAttr = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 0,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            if (!EGL14.eglChooseConfig(display, cfgAttr, 0, configs, 0, 1, num, 0) || num[0] <= 0) {
                Log.e(TAG, "eglChooseConfig failed")
                return false
            }
            eglConfig = configs[0]
            val ctxAttr = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttr, 0)
            windowSurface = EGL14.eglCreateWindowSurface(
                display, configs[0], holder.surface, intArrayOf(EGL14.EGL_NONE), 0
            )
            if (context == EGL14.EGL_NO_CONTEXT || windowSurface == EGL14.EGL_NO_SURFACE ||
                !EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
            ) {
                Log.e(TAG, "EGL setup failed err=${EGL14.eglGetError()}")
                return false
            }
            compContext = EGL14.eglCreateContext(display, configs[0], context, ctxAttr, 0)
            if (compContext == EGL14.EGL_NO_CONTEXT) {
                Log.e(TAG, "comp EGL setup failed err=${EGL14.eglGetError()}")
                return false
            }
            if (!createTarget(width, height)) return false
            // 低分辨率镜像 pbuffer，供桌面读磨砂背景；与壁纸渲染上下文共享纹理/程序
            val frostCfg = FrostConfigStore.get(applicationContext)
            mirrorFrameFps = frostCfg.mirrorFps
            mirrorIntervalMs = frostCfg.intervalMs
            mirrorBlurRadius = frostCfg.blurRadius
            createMirrorSurface(frostCfg.mirrorWidth, width, height)
            if (!EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext) ||
                !initGlResources()
            ) return false
            // 回到场景上下文，后续 initScene 等调用都在原上下文执行
            EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
            val glVersion = GLES20.glGetString(GLES20.GL_VERSION) ?: ""
            val glRenderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: ""
            Log.i(TAG, "EGL ready: $glVersion / $glRenderer")
            LakeGraphics.capture(!engine.isPreview)
            return true
        }

        private fun createTarget(w: Int, h: Int): Boolean {
            pbufferSurface = EGL14.eglCreatePbufferSurface(
                display, eglConfig,
                intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0
            )
            if (pbufferSurface == EGL14.EGL_NO_SURFACE) {
                Log.e(TAG, "eglCreatePbufferSurface failed err=${EGL14.eglGetError()}")
                return false
            }
            pbufW = w
            pbufH = h
            Log.i(TAG, "target ${w}x$h pbuffer+texture ready")
            return true
        }

        private fun mirrorHeightFor(widthPx: Int, screenW: Int, screenH: Int): Int =
            (widthPx.toLong() * screenH / screenW.coerceAtLeast(1)).toInt().coerceAtLeast(1)

        private fun degradedMirrorWidth(baseW: Int): Int {
            val target = baseW * 2 / 3
            return FrostConfigStore.widthValues().lastOrNull { it <= target }
                ?: FrostConfigStore.MIN_WIDTH
        }

        private fun applyMirrorRuntimeConfig(frostCfg: FrostConfig, now: Long) {
            val degraded = modestMirror || (perfDegradeActive && now < perfDegradeUntil)
            val effFps = if (degraded) minOf(frostCfg.mirrorFps, 8) else frostCfg.mirrorFps
            val newInterval = FrostConfigStore.intervalMsForFps(effFps)
            if (effFps != mirrorFrameFps) {
                mirrorFrameFps = effFps
                Log.i(TAG, "mirror fps=$effFps${if (degraded) " 性能降级" else ""}")
            }
            if (newInterval != mirrorIntervalMs) {
                mirrorIntervalMs = newInterval
                Log.i(TAG, "mirror interval=${newInterval}ms (${effFps}fps${if (degraded) " 性能降级" else ""})")
            }
            val newRadius = if (degraded) FrostConfigStore.MIN_RADIUS else frostCfg.blurRadius
            if (newRadius != mirrorBlurRadius) {
                mirrorBlurRadius = newRadius
                Log.i(TAG, "mirror blur radius=${mirrorBlurRadius} (GPU${if (degraded) " 性能降级" else ""})")
            }
            val newWidth = if (degraded) degradedMirrorWidth(frostCfg.mirrorWidth) else frostCfg.mirrorWidth
            if (newWidth != mirrorW) {
                FrameHub.clear()
                createMirrorSurface(newWidth, width, height)
                if (degraded) Log.i(TAG, "mirror width=$newWidth 性能降级")
            }
            // 把生效配置写进共享内存帧头，桌面本地读取即可跟随，无需轮询 get_frost_config
            MirrorShm.updateConfig(mirrorBlurRadius, mirrorFrameFps, FrostConfigStore.PASSES)
        }

        /**
         * 创建/重建磨砂镜像 pbuffer。分辨率变化时由渲染线程调用：
         * 先切回主窗口上下文并销毁旧 surface，再按新尺寸分配读回缓冲区。
         */
        private fun createMirrorSurface(desiredW: Int, screenW: Int, screenH: Int): Boolean {
            if (display == EGL14.EGL_NO_DISPLAY || eglConfig == null) return false
            val w = desiredW.coerceIn(FrostConfigStore.MIN_WIDTH, FrostConfigStore.MAX_WIDTH)
            val h = mirrorHeightFor(w, screenW, screenH)
            if (mirrorSurface != EGL14.EGL_NO_SURFACE && mirrorW == w && mirrorH == h) return true
            cancelPendingMirrorPbo()
            mirrorPboSize = 0
            if (mirrorSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                EGL14.eglDestroySurface(display, mirrorSurface)
                mirrorSurface = EGL14.EGL_NO_SURFACE
            }
            val surf = EGL14.eglCreatePbufferSurface(
                display, eglConfig,
                intArrayOf(
                    EGL14.EGL_WIDTH, w,
                    EGL14.EGL_HEIGHT, h,
                    EGL14.EGL_NONE
                ), 0
            )
            if (surf == EGL14.EGL_NO_SURFACE) {
                mirrorPixelBuf = null
                Log.e(TAG, "eglCreatePbufferSurface mirror failed err=${EGL14.eglGetError()}")
                return false
            }
            mirrorSurface = surf
            mirrorW = w
            mirrorH = h
            // 优先建立共享内存通道；失败时 publishMirrorBuffer 会回落到旧的 Bitmap + Binder 路径
            MirrorShm.ensure(
                w, h,
                blurRadius = mirrorBlurRadius,
                fps = mirrorFrameFps,
                passes = FrostConfigStore.PASSES
            )
            mirrorPixelBuf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            mirrorFlipBuf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            mirrorBitmaps = Array(3) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
            mirrorBitmapIndex = 0
            lastMirrorAt = 0L
            Log.i(TAG, "mirror frame ${w}x$h ready")
            return true
        }

        private fun createCompositeTexture(w: Int, h: Int) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            textureId = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            Log.i(TAG, "composite texture created id=$textureId ${w}x$h")
        }

        private fun recreateTarget(w: Int, h: Int) {
            genericFrameReady = false
            EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(display, pbufferSurface)
                pbufferSurface = EGL14.EGL_NO_SURFACE
            }
            if (textureId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
                textureId = 0
                mtFboTex = 0
            }
            createTarget(w, h)
        }

        private fun initGlResources(): Boolean {
            val vs = "#version 100\n" +
                "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv;\n" +
                "void main(){ gl_Position=vec4(aPos,0.0,1.0); vUv=aUv; }"
            val fs = "#version 100\n" +
                "precision mediump float; varying vec2 vUv; uniform sampler2D uTex;\n" +
                "uniform sampler2D uOld; uniform float uTrans; uniform float uFlip;\n" +
                "uniform vec3 uTint; uniform float uBright; uniform float uSat;\n" +
                "void main(){\n" +
                "vec2 uv = vUv; if (uFlip > 0.5) uv.y = 1.0 - uv.y;\n" +
                "vec3 c=texture2D(uTex,uv).rgb; float l=dot(c, vec3(0.299,0.587,0.114));\n" +
                "c=mix(vec3(l), c, uSat); c=c*uTint*uBright;\n" +
                "vec3 o=texture2D(uOld,uv).rgb; c=mix(o, c, uTrans);\n" +
                "gl_FragColor=vec4(c,1.0); }"
            val vsh = compileShader(GLES20.GL_VERTEX_SHADER, vs)
            val fsh = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
            if (vsh == 0 || fsh == 0) return false
            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vsh)
            GLES20.glAttachShader(program, fsh)
            GLES20.glLinkProgram(program)
            val link = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, link, 0)
            GLES20.glDeleteShader(vsh)
            GLES20.glDeleteShader(fsh)
            if (link[0] == 0) {
                Log.e(TAG, "program link failed: ${GLES20.glGetProgramInfoLog(program)}")
                return false
            }
            uTex = GLES20.glGetUniformLocation(program, "uTex")
            uTint = GLES20.glGetUniformLocation(program, "uTint")
            uBright = GLES20.glGetUniformLocation(program, "uBright")
            uSat = GLES20.glGetUniformLocation(program, "uSat")
            uOldTex = GLES20.glGetUniformLocation(program, "uOld")
            uTrans = GLES20.glGetUniformLocation(program, "uTrans")
            uFlip = GLES20.glGetUniformLocation(program, "uFlip")
            aPos = GLES20.glGetAttribLocation(program, "aPos")
            aUv = GLES20.glGetAttribLocation(program, "aUv")
            val inter = floatArrayOf(
                -1f, -1f, 0f, 0f,
                1f, -1f, 1f, 0f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 1f, 1f,
            )
            val quad = ByteBuffer.allocateDirect(inter.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            quad.put(inter).position(0)
            val vbo = IntArray(1)
            GLES20.glGenBuffers(1, vbo, 0)
            quadVbo = vbo[0]
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, inter.size * 4, quad, GLES20.GL_STATIC_DRAW)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            ensureTransitionTexture()
            return true
        }

        /** 场景切换过渡用的旧帧贴图；分辨率变化时重新分配 */
        private fun ensureTransitionTexture() {
            if (transFromTex == 0) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                transFromTex = ids[0]
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, transFromTex)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                transTexW = 0
                transTexH = 0
            }
            if (transTexW != width || transTexH != height) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, transFromTex)
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
                )
                transTexW = width
                transTexH = height
            }
        }

        /** 把当前壁纸的最后一帧存进过渡贴图，再加载新壁纸做交叉淡化 */
        private fun captureTransitionFromCurrent(now: Long = System.currentTimeMillis()) {
            timeCrossActive = false
            timeCrossKeys = FloatArray(0)
            timeCrossIndex = 0
            releaseTransitionOldMedia()
            if (!loadedLandscape && !genericFrameReady) {
                transStartElapsed = 0L
                transAlpha = 1f
                return
            }
            if (!loadedLandscape && !loadedVideo && textureId == 0 && !genericDrawnDirect) {
                transStartElapsed = 0L
                transAlpha = 1f
                return
            }
            val ok = runCatching {
                if (loadedLandscape) {
                    // 内置风景直接画窗口、不维护 textureId：切走时用同一组贴图/效果
                    // 把当前画面渲染进过渡贴图，供新壁纸淡入。
                    if (!EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)) {
                        return@runCatching false
                    }
                    if (!landscapeReady) return@runCatching false
                    ensureTransitionTexture()
                    if (!bindLandscapeFbo(transFromTex)) return@runCatching false
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, mtFbo)
                    GLES20.glViewport(0, 0, width, height)
                    renderLandscape(now)
                    GLES20.glFlush()
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    true
                } else if (loadedVideo) {
                    // 视频正常播放是直出窗口，不维护 textureId；切走时把当前 OES
                    // 原始帧直接画进过渡贴图，供新场景/新视频交叉淡化。
                    if (!EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)) {
                        return@runCatching false
                    }
                    if (videoProgram == 0 || videoOesTex == 0 || !videoHasFrame) {
                        return@runCatching false
                    }
                    ensureTransitionTexture()
                    if (transFbo == 0) {
                        val fbo = IntArray(1)
                        GLES20.glGenFramebuffers(1, fbo, 0)
                        transFbo = fbo[0]
                    }
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, transFbo)
                    GLES20.glFramebufferTexture2D(
                        GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                        GLES20.GL_TEXTURE_2D, transFromTex, 0
                    )
                    if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) !=
                        GLES20.GL_FRAMEBUFFER_COMPLETE
                    ) {
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                        return@runCatching false
                    }
                    GLES20.glViewport(0, 0, width, height)
                    GLES20.glDisable(GLES20.GL_DEPTH_TEST)
                    GLES20.glDisable(GLES20.GL_BLEND)
                    GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
                    GLES20.glDisable(GLES20.GL_CULL_FACE)
                    GLES20.glColorMask(true, true, true, true)
                    GLES20.glClearColor(0f, 0f, 0f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    transOldVideoGrade = grade.copyOf()
                    drawVideoOes(graded = true, flipY = false, g = transOldVideoGrade)
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    true
                } else {
                    // 通用场景直接画进窗口后缓冲，再把当前帧拷进过渡贴图；
                    // 不再依赖 pbuffer 保留上一帧，直出/非直出状态都能拿到最新画面。
                    captureCurrentSceneToTransition()
                }
            }.getOrDefault(false)
            if (ok) {
                transStartElapsed = android.os.SystemClock.elapsedRealtime()
                transAlpha = 0f
            } else {
                transStartElapsed = 0L
                transAlpha = 1f
            }
            genericFrameReady = false
        }

        /** 日夜主题强制切换时把场景当前帧拷入过渡贴图，供 1.5s 交叉淡化使用 */
        private fun captureSceneForTimeCrossfade(): Boolean {
            if (!genericFrameReady || loadedVideo || loadedLandscape || !lib.ready) return false
            return captureCurrentSceneToTransition()
        }

        /** 用当前场景状态在窗口后缓冲里画一帧并拷进过渡贴图（不 swap，不显示给用户） */
        private fun captureCurrentSceneToTransition(): Boolean {
            if (!lib.ready) return false
            if (!EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)) return false
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, width, height)
            if (loadedCarNight || loadedCarTime) applySceneBridge()
            if (loadedAudioReactive) {
                WallpaperAudioSpectrum.fill(spectrumFrame)
                lib.audio(spectrumFrame)
            }
            lib.draw()
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            ensureTransitionTexture()
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, transFromTex)
            GLES20.glCopyTexSubImage2D(
                GLES20.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height
            )
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            genericDrawnDirect = false
            return true
        }

        /** 小图探测 FBO：在场景上下文内用 64×36 缩略图比较不同时间点的画面 */
        private fun ensureProbeTarget(): Boolean {
            if (probeFbo != 0 && probeReadFbo != 0 && probeTex != 0 && probeBuf != null) return true
            return runCatching {
                val texIds = IntArray(1)
                GLES20.glGenTextures(1, texIds, 0)
                probeTex = texIds[0]
                if (probeTex == 0) return@runCatching false
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, probeTex)
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 64, 36, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
                )
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                val fboIds = IntArray(1)
                GLES20.glGenFramebuffers(1, fboIds, 0)
                probeFbo = fboIds[0]
                if (probeFbo == 0) return@runCatching false
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, probeFbo)
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                    GLES20.GL_TEXTURE_2D, probeTex, 0
                )
                val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                val readIds = IntArray(1)
                GLES20.glGenFramebuffers(1, readIds, 0)
                probeReadFbo = readIds[0]
                if (status != GLES20.GL_FRAMEBUFFER_COMPLETE || probeReadFbo == 0) {
                    Log.w(TAG, "phase probe fbo incomplete: $status")
                    return@runCatching false
                }
                probeBuf = java.nio.ByteBuffer.allocateDirect(64 * 36 * 4)
                    .order(java.nio.ByteOrder.nativeOrder())
                true
            }.getOrDefault(false)
        }

        /** 把源贴图缩到 64×36 并读回 RGBA 字节，用于相位差异比较（仅强制日夜切换时调用） */
        private fun captureProbeThumb(srcTex: Int): ByteArray? {
            if (srcTex == 0) return null
            return runCatching {
                if (!ensureProbeTarget()) {
                    Log.w(TAG, "phase probe ensure target failed")
                    return@runCatching null
                }
                val buf = probeBuf ?: return@runCatching null
                android.opengl.GLES30.glBindFramebuffer(
                    android.opengl.GLES30.GL_READ_FRAMEBUFFER, probeReadFbo
                )
                GLES20.glFramebufferTexture2D(
                    android.opengl.GLES30.GL_READ_FRAMEBUFFER,
                    GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, srcTex, 0
                )
                val srcStatus = GLES20.glCheckFramebufferStatus(
                    android.opengl.GLES30.GL_READ_FRAMEBUFFER
                )
                if (srcStatus != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                    Log.w(TAG, "phase probe src fbo incomplete: $srcStatus")
                    android.opengl.GLES30.glBindFramebuffer(
                        android.opengl.GLES30.GL_READ_FRAMEBUFFER, 0
                    )
                    return@runCatching null
                }
                android.opengl.GLES30.glBindFramebuffer(
                    android.opengl.GLES30.GL_DRAW_FRAMEBUFFER, probeFbo
                )
                android.opengl.GLES30.glBlitFramebuffer(
                    0, 0, width, height, 0, 0, 64, 36,
                    GLES20.GL_COLOR_BUFFER_BIT, GLES20.GL_LINEAR
                )
                android.opengl.GLES30.glBindFramebuffer(
                    android.opengl.GLES30.GL_READ_FRAMEBUFFER, probeFbo
                )
                GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1)
                buf.position(0)
                GLES20.glReadPixels(0, 0, 64, 36, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                android.opengl.GLES30.glBindFramebuffer(
                    android.opengl.GLES30.GL_READ_FRAMEBUFFER, 0
                )
                android.opengl.GLES30.glBindFramebuffer(
                    android.opengl.GLES30.GL_DRAW_FRAMEBUFFER, 0
                )
                buf.position(0)
                val out = ByteArray(64 * 36 * 4)
                buf.get(out)
                out
            }.onFailure { Log.w(TAG, "phase probe thumb failed", it) }.getOrNull()
        }

        private fun probeThumbDiff(a: ByteArray?, b: ByteArray?): Float {
            if (a == null || b == null) return 0f
            val n = minOf(a.size, b.size)
            if (n < 4) return 0f
            var sum = 0L
            var count = 0
            var i = 0
            while (i + 2 < n) {
                sum += kotlin.math.abs((a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF))
                sum += kotlin.math.abs((a[i + 1].toInt() and 0xFF) - (b[i + 1].toInt() and 0xFF))
                sum += kotlin.math.abs((a[i + 2].toInt() and 0xFF) - (b[i + 2].toInt() and 0xFF))
                count += 3
                i += 4
            }
            return if (count == 0) 0f else sum.toFloat() / count
        }

        /** 在离屏 pbuffer 渲染某一时刻并取 64×36 缩略图；不提交到系统壁纸表面 */
        private fun renderSceneProbe(time: Float): ByteArray? {
            return runCatching {
                if (!EGL14.eglMakeCurrent(display, pbufferSurface, pbufferSurface, context)) {
                    return@runCatching null
                }
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(0, 0, width, height)
                sceneTime = time
                sceneTimeFrom = time
                sceneTimeTarget = time
                sceneTimeAnimStart = 0L
                if (loadedCarNight || loadedCarTime) applySceneBridge()
                lib.draw()
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                if (textureId == 0) createCompositeTexture(width, height)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
                GLES20.glCopyTexSubImage2D(
                    GLES20.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height
                )
                captureProbeThumb(textureId)
            }.getOrNull()
        }

        private fun updateTransitionAlpha() {
            val nowElapsed = android.os.SystemClock.elapsedRealtime()
            if (timeCrossActive) {
                val elapsed = nowElapsed - timeCrossStartElapsed
                val total = timeCrossSegMs * timeCrossKeys.size
                if (elapsed >= total) {
                    val finalTime = timeCrossKeys.last()
                    timeCrossActive = false
                    timeCrossKeys = FloatArray(0)
                    timeCrossIndex = 0
                    sceneTime = finalTime
                    sceneTimeFrom = finalTime
                    sceneTimeTarget = finalTime
                    sceneTimeAnimStart = 0L
                    transStartElapsed = 0L
                    transAlpha = 1f
                    releaseTransitionOldMedia()
                    Log.i(TAG, "scene bridge time seq done %.4f".format(finalTime))
                    return
                }
                val seg = (elapsed / timeCrossSegMs).toInt()
                    .coerceIn(0, timeCrossKeys.lastIndex)
                if (seg != timeCrossIndex) {
                    timeCrossIndex = seg
                    val keyTime = timeCrossKeys[seg]
                    // 上一段结束帧已完整呈现上一相，把它存为下一段的旧画面；
                    // 当前 pbuffer 里正是刚画完的上一相，可直接 GPU 拷贝。
                    val ok = captureSceneForTimeCrossfade()
                    if (!ok) {
                        val finalTime = timeCrossKeys.last()
                        timeCrossActive = false
                        timeCrossKeys = FloatArray(0)
                        timeCrossIndex = 0
                        sceneTime = finalTime
                        sceneTimeFrom = finalTime
                        sceneTimeTarget = finalTime
                        sceneTimeAnimStart = 0L
                        transStartElapsed = 0L
                        transAlpha = 1f
                        releaseTransitionOldMedia()
                        Log.i(TAG, "scene bridge time seq aborted, jump %.4f".format(finalTime))
                        return
                    }
                    sceneTime = keyTime
                    sceneTimeFrom = keyTime
                    sceneTimeTarget = keyTime
                    sceneTimeAnimStart = 0L
                    transAlpha = 0f
                    Log.i(
                        TAG,
                        "scene bridge time seq stage %d/%d -> %.4f".format(
                            seg, timeCrossKeys.size, keyTime
                        )
                    )
                }
                val segmentStart = timeCrossStartElapsed + seg * timeCrossSegMs
                val localT = ((nowElapsed - segmentStart).toFloat() / timeCrossSegMs)
                    .coerceIn(0f, 1f)
                transAlpha = transEase.getInterpolation(localT)
                transStartElapsed = timeCrossStartElapsed
                return
            }
            if (transStartElapsed <= 0L) {
                transAlpha = 1f
                return
            }
            val t = ((nowElapsed - transStartElapsed) / DAY_NIGHT_MS)
                .coerceIn(0f, 1f)
            if (t >= 1f) {
                transStartElapsed = 0L
                transAlpha = 1f
                releaseTransitionOldMedia()
            } else {
                transAlpha = transEase.getInterpolation(t)
            }
        }

        /** 结束过渡：释放为了保持动态效果而临时留存的旧视频/旧场景 */
        private fun releaseTransitionOldMedia() {
            if (transOldVideo) {
                transOldVideo = false
                releaseVideoEngine()
            }
            if (transOldScene) {
                transOldScene = false
                runCatching {
                    EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                    if (lib.ready) lib.release()
                }
            }
        }

        /** 旧视频→新场景：旧视频播放器仍在解码，逐帧把新帧重画进过渡贴图 */
        private fun updateLiveOldVideoTransitionTexture() {
            if (!transOldVideo || transStartElapsed <= 0L) return
            if (!EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)) return
            if (!prepareVideoFrame()) return
            ensureTransitionTexture()
            if (transFbo == 0) {
                val fbo = IntArray(1)
                GLES20.glGenFramebuffers(1, fbo, 0)
                transFbo = fbo[0]
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, transFbo)
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, transFromTex, 0
            )
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) !=
                GLES20.GL_FRAMEBUFFER_COMPLETE
            ) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                return
            }
            GLES20.glViewport(0, 0, width, height)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glColorMask(true, true, true, true)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            drawVideoOes(graded = true, flipY = false, g = transOldVideoGrade)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        /** 旧场景→新视频：旧场景尚未 shutdown，逐帧渲染并拷入过渡贴图 */
        private fun refreshOldSceneTransitionTexture() {
            if (!transOldScene || transStartElapsed <= 0L || !lib.ready) return
            if (EGL14.eglMakeCurrent(display, pbufferSurface, pbufferSurface, context)) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(0, 0, width, height)
                lib.draw()
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                ensureTransitionTexture()
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, transFromTex)
                GLES20.glCopyTexSubImage2D(
                    GLES20.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height
                )
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            }
            EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)
        }

        private fun compileShader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) {
                Log.e(TAG, "shader compile failed: ${GLES20.glGetShaderInfoLog(s)}")
                GLES20.glDeleteShader(s)
                return 0
            }
            return s
        }

        private var brokenScene: String? = null
        private var brokenStamp: Pair<Long,Long>? = null

        private fun loadScene(file: File) {
            // 退出视频壁纸时先立刻静音旧视频，避免过渡期残留音轨
            runCatching { videoPlayer?.setVolume(0f, 0f) }
            videoAppliedGain = 0f
            // 旧视频→新场景过渡期间保留旧视频播放器，等过渡结束再释放
            if (!transOldVideo) releaseVideoEngine()
            loadedVideo = false
            loadedCarNight = false
            loadedCarTime = false
            loadedAudioReactive = false
            WallpaperAudioSpectrum.setOwnerActive("service", applicationContext, false)
            try {
                genericFrameReady = false
                genericDrawnDirect = false
                // 场景渲染器 的 GL 调用作用于当前 EGL 上下文，切场景前必须切回场景上下文，
                // 不能停留在合成上下文里初始化新场景
                EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                if (pbufW != width || pbufH != height) {
                    recreateTarget(width, height)
                    EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                }
                releaseLake()
                lib.load(file)
                lib.resize(width, height)
                loadedPath = file.absolutePath
                loadedStamp = file.lastModified() to file.length()
                loadedLandscape = false
                if (!engine.isPreview) WallpaperPerfMonitor.onEngineLoaded("scene")
                val caps = SceneCapabilities.capabilities(file)
                loadedCarNight = caps.supportsCarNight
                loadedCarTime = caps.supportsCarTimeOfDay
                loadedAudioReactive = caps.audioReactive
                WallpaperAudioSpectrum.setOwnerActive("service", applicationContext, loadedAudioReactive)
                if (loadedAudioReactive) Log.i(TAG, "audio-reactive scene enabled: ${file.name}")
                sceneNightReady = false
                sceneNightAnimStart = 0L
                sceneTimeAnimStart = 0L
                sceneNightLastPoll = 0L
                sceneNightApplied = Float.NaN
                sceneTimeApplied = Float.NaN
                if (loadedCarNight || loadedCarTime) {
                    val now = System.currentTimeMillis()
                    val base = runCatching { SceneStore.currentKey(applicationContext) }.getOrNull()
                        ?: file.absolutePath
                    val semanticNight = runCatching {
                        DayNight.nativeNightFor(applicationContext, base, now)
                    }.getOrDefault(0f)
                    val targetNight = if (loadedCarNight) semanticNight else 0f
                    val targetTime = if (loadedCarTime) runCatching {
                        DayNight.nativeTimeFor(applicationContext, base, now)
                    }.getOrDefault(0.5f) else 0.5f
                    sceneDayNightTarget = semanticNight
                    sceneNight = targetNight
                    sceneNightFrom = targetNight
                    sceneNightTarget = targetNight
                    sceneTime = targetTime
                    sceneTimeFrom = targetTime
                    sceneTimeTarget = targetTime
                    sceneNightReady = true
                    applySceneBridge()
                    Log.i(TAG, "scene bridge initial -> night=%.3f time=%.4f (carNight=%s carTime=%s)".format(
                        targetNight, targetTime, loadedCarNight, loadedCarTime
                    ))
                }
                Log.i(TAG, "scene loaded: ${file.absolutePath} (${file.length()} bytes)")
                if (ownsMusic()) {
                    WallpaperMusic.onSceneLoaded(applicationContext, file, visible, musicTitle(applicationContext))
                }
            } catch (t: Throwable) {
                if (t is InterruptedException || !running) return
                Log.e(TAG, "Scene initialization failed, using local fallback", t)
                if (ownsMusic()) WallpaperMusic.detach()
                brokenScene = file.absolutePath
                brokenStamp = file.lastModified() to file.length()
                val app = applicationContext
                loadLandscape(app, SceneStore.DEFAULT_SCENE)
            }
        }

        private fun musicTitle(appCtx: Context): String {
            val active = runCatching {
                DayNight.resolveActive(appCtx, System.currentTimeMillis())
            }.getOrNull()
            if (active != null && active.path.isNotBlank()) {
                return DayNight.titleFor(appCtx, active.path)
            }
            return runCatching { SceneStore.currentTitle(appCtx) }.getOrElse { "" }
        }

        /** 壁纸开关重新打开后，按当前已加载的壁纸重新挂接音乐状态 */
        private fun attachMusicForLoaded(appCtx: Context) {
            if (!ownsMusic()) return
            val title = musicTitle(appCtx)
            when {
                loadedLandscape -> WallpaperMusic.onNoMusicLoaded(appCtx, visible, title)
                loadedVideo -> WallpaperMusic.onVideoLoaded(appCtx, videoHasAudioTrack, visible, title)
                loadedPath != null -> {
                    val f = File(loadedPath!!)
                    if (f.isFile) WallpaperMusic.onSceneLoaded(appCtx, f, visible, title)
                    else WallpaperMusic.onNoMusicLoaded(appCtx, visible, title)
                }
            }
        }

        /** 把 car_night / car_time_of_day 当前值合并成一次属性下发（仅在变化时调用） */
        private fun applySceneBridge(): Boolean {
            if (!lib.ready || (!loadedCarNight && !loadedCarTime)) return false
            val nightV = sceneNight.coerceIn(0f, 1f)
            val timeV = ((sceneTime % 1f) + 1f) % 1f
            val nightChanged = loadedCarNight &&
                (sceneNightApplied.isNaN() || kotlin.math.abs(sceneNightApplied - nightV) >= 0.0005f)
            val timeChanged = loadedCarTime &&
                (sceneTimeApplied.isNaN() || kotlin.math.abs(sceneTimeApplied - timeV) >= 0.00005f)
            if (!nightChanged && !timeChanged) return true
            val parts = ArrayList<String>(2)
            if (loadedCarNight) {
                parts.add(String.format(java.util.Locale.US, "\"car_night\":{\"value\":%.4f}", nightV))
            }
            if (loadedCarTime) {
                parts.add(String.format(java.util.Locale.US, "\"car_time_of_day\":{\"value\":%.5f}", timeV))
            }
            // 原生属性表要求每项保留 {"value": ...} 结构；直接传裸数字会让脚本侧读取属性时崩溃
            val json = "{" + parts.joinToString(",") + "}"
            return try {
                lib.properties(json)
                if (loadedCarTime && (sceneTimeApplied.isNaN() || kotlin.math.abs(sceneTimeApplied - timeV) >= 0.05f)) {
                    Log.i(TAG, "scene bridge apply time=%.4f night=%.4f".format(timeV, nightV))
                }
                if (loadedCarNight) sceneNightApplied = nightV
                if (loadedCarTime) sceneTimeApplied = timeV
                true
            } catch (t: Throwable) {
                Log.w(TAG, "applySceneProperties failed: $json", t)
                false
            }
        }

        /** 周期读取系统日夜状态；切换时与桌面图标/卡片共用同一套过渡时长 */
        private fun updateSceneNightState(appCtx: Context, now: Long) {
            if ((!loadedCarNight && !loadedCarTime) || !lib.ready || !sceneNightReady) return
            if (!timeCrossActive && now - sceneNightLastPoll >= 200L) {
                sceneNightLastPoll = now
                val base = runCatching { SceneStore.currentKey(appCtx) }.getOrNull() ?: return
                val semanticNight = runCatching {
                    DayNight.nativeNightFor(appCtx, base, now)
                }.getOrDefault(sceneDayNightTarget)
                val crossesDayNight =
                    (sceneDayNightTarget >= 0.5f) != (semanticNight >= 0.5f)
                if (loadedCarNight) {
                    val target = semanticNight
                    if (kotlin.math.abs(target - sceneNightTarget) > 0.002f) {
                        sceneNightFrom = sceneNight
                        sceneNightTarget = target
                        sceneNightAnimStart = now
                    }
                }
                if (loadedCarTime) {
                    val target = runCatching {
                        DayNight.nativeTimeFor(appCtx, base, now)
                    }.getOrDefault(sceneTimeTarget)
                    var diff = target - sceneTimeTarget
                    diff -= kotlin.math.floor(diff + 0.5f) // 环形最短差 -0.5..0.5
                    if (kotlin.math.abs(diff) > 0.0005f) {
                        val targetNorm = ((target % 1f) + 1f) % 1f
                        // 只有真的跨了日/夜（或强制日夜切换）才走正向快进过中间相。
                        // 自动→日间在白天本来就是同一时段，只是把时钟对齐到日间的固定时刻；
                        // 以前这里只看 |diff|>0.08，下午两点(auto≈0.59)切到日间(0.5)
                        // 会按正向模差算成绕 24 小时一圈，视觉上把整套日夜循环完整放一遍。
                        if (kotlin.math.abs(diff) > 0.08f && crossesDayNight) {
                            // 强制日/夜切换会让时间跨过多个原生相位（如 room 的白天→黄昏→夜晚）。
                            // 保留“快进时间”的方向，但把跳变沿 24 小时正向拆成两段：
                            // 先交叉淡化到时间轴中点对应的中间相（如黄昏），再过渡到目标时刻，
                            // 让日→黄昏→夜（反向则经清晨/午夜相）都能平滑看到，而不是直接日夜互淡。
                            val fromTime = sceneTime
                            val forward = ((targetNorm - fromTime) % 1f + 1f) % 1f
                            val midTime = ((fromTime + forward * 0.5f) % 1f + 1f) % 1f
                            val nowElapsed = android.os.SystemClock.elapsedRealtime()
                            val canSeq = transStartElapsed <= 0L && !transOldScene && !transOldVideo
                            if (canSeq && captureSceneForTimeCrossfade()) {
                                if (!TransitionConfig.autoMultiStage(appCtx)) {
                                    // 关闭自动探测：不做中间相采样，整段 1.5s 交叉淡化到目标时刻
                                    sceneTime = targetNorm
                                    sceneTimeFrom = targetNorm
                                    sceneTimeTarget = targetNorm
                                    sceneTimeAnimStart = 0L
                                    transStartElapsed = nowElapsed
                                    transAlpha = 0f
                                    Log.i(TAG, "scene bridge time crossfade %.4f -> %.4f (auto multi-stage off, theme=%s)".format(
                                        fromTime, targetNorm, SceneClock.themeMode(appCtx)
                                    ))
                                } else {
                                    // 先探测时间轴中点是不是独立中间相：只有日/夜两相的壁纸，
                                    // 中点画面会与起点或终点几乎一样，此时不能硬拆两段（会半程白等/空放），
                                    // 应回退到整段 1.5s 的单次交叉淡化；只有确实存在独立黄昏等中间相时才两段快进。
                                    val startThumb = captureProbeThumb(transFromTex)
                                    val midThumb = renderSceneProbe(midTime)
                                    val targetThumb = renderSceneProbe(targetNorm)
                                    val midVsStart = probeThumbDiff(startThumb, midThumb)
                                    val midVsTarget = probeThumbDiff(midThumb, targetThumb)
                                    val hasMidPhase = startThumb != null && midThumb != null &&
                                        targetThumb != null &&
                                        midVsStart >= phaseThumbDiffThreshold &&
                                        midVsTarget >= phaseThumbDiffThreshold
                                    Log.i(TAG, "scene bridge time probe %.4f diffStart=%.2f diffTarget=%.2f hasMid=%s".format(
                                        midTime, midVsStart, midVsTarget, hasMidPhase
                                    ))
                                    if (hasMidPhase) {
                                        val keys = floatArrayOf(midTime, targetNorm)
                                        timeCrossActive = true
                                        timeCrossKeys = keys
                                        timeCrossIndex = 0
                                        timeCrossStartElapsed = nowElapsed
                                        timeCrossSegMs = (DAY_NIGHT_MS / keys.size).toLong().coerceAtLeast(1L)
                                        sceneTime = midTime
                                        sceneTimeFrom = midTime
                                        sceneTimeTarget = midTime
                                        sceneTimeAnimStart = 0L
                                        transStartElapsed = nowElapsed
                                        transAlpha = 0f
                                        Log.i(TAG, "scene bridge time seq %.4f -> %.4f -> %.4f (theme=%s)".format(
                                            fromTime, midTime, targetNorm, SceneClock.themeMode(appCtx)
                                        ))
                                    } else {
                                        sceneTime = targetNorm
                                        sceneTimeFrom = targetNorm
                                        sceneTimeTarget = targetNorm
                                        sceneTimeAnimStart = 0L
                                        transStartElapsed = nowElapsed
                                        transAlpha = 0f
                                        Log.i(TAG, "scene bridge time crossfade %.4f -> %.4f (no mid phase, theme=%s)".format(
                                            fromTime, targetNorm, SceneClock.themeMode(appCtx)
                                        ))
                                    }
                                }
                            } else {
                                sceneTime = targetNorm
                                sceneTimeFrom = targetNorm
                                sceneTimeTarget = targetNorm
                                sceneTimeAnimStart = 0L
                                Log.i(TAG, "scene bridge time jump %.4f -> %.4f (theme=%s)".format(
                                    fromTime, targetNorm, SceneClock.themeMode(appCtx)
                                ))
                            }
                        } else {
                            sceneTimeFrom = sceneTime
                            sceneTimeTarget = targetNorm
                            sceneTimeAnimStart = now
                            Log.i(TAG, "scene bridge time target %.4f (from %.4f, theme=%s, crossDayNight=%s)".format(
                                sceneTimeTarget, sceneTimeFrom, SceneClock.themeMode(appCtx), crossesDayNight
                            ))
                        }
                    }
                }
                sceneDayNightTarget = semanticNight
            }
            if (sceneNightAnimStart > 0L) {
                val t = ((now - sceneNightAnimStart) / DAY_NIGHT_MS).coerceIn(0f, 1f)
                if (t < 1f) {
                    val e = gradeEase.getInterpolation(t)
                    sceneNight = sceneNightFrom + (sceneNightTarget - sceneNightFrom) * e
                } else {
                    sceneNight = sceneNightTarget
                    sceneNightAnimStart = 0L
                }
            }
            if (sceneTimeAnimStart > 0L && !timeCrossActive) {
                val t = ((now - sceneTimeAnimStart) / DAY_NIGHT_MS).coerceIn(0f, 1f)
                if (t < 1f) {
                    val e = gradeEase.getInterpolation(t)
                    // 按环形最短有符号差插值：小幅调早时平滑回拨，不能按正向模差绕一整天
                    var delta = sceneTimeTarget - sceneTimeFrom
                    delta -= kotlin.math.floor(delta + 0.5f)
                    sceneTime = ((sceneTimeFrom + delta * e) % 1f + 1f) % 1f
                } else {
                    sceneTime = sceneTimeTarget
                    sceneTimeAnimStart = 0L
                }
            }
        }

        private fun initVideoGl(): Boolean {
            if (videoProgram != 0 && videoGradedProgram != 0 && videoOesTex != 0 && videoSurfaceTexture != null) return true
            // 视频纹理和 SurfaceTexture 在 compContext 里创建，之后 updateTexImage
            // 也一直在 compContext 中调用（不再切回场景上下文）
            EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)
            if (videoProgram == 0) {
                val vs = "#version 100\n" +
                    "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv;\n" +
                    "void main(){ gl_Position=vec4(aPos,0.0,1.0); vUv=aUv; }"
                val fs = "#version 100\n" +
                    "#extension GL_OES_EGL_image_external : require\n" +
                    "precision mediump float; varying vec2 vUv;\n" +
                    "uniform samplerExternalOES uTex; uniform mat4 uTexMtx;\n" +
                    "uniform vec2 uUvScale; uniform vec2 uUvOffset;\n" +
                    "void main(){\n" +
                    "  vec2 uv = vUv * uUvScale + uUvOffset;\n" +
                    "  vec4 st = uTexMtx * vec4(uv, 0.0, 1.0);\n" +
                    "  gl_FragColor = vec4(texture2D(uTex, st.xy).rgb, 1.0);\n" +
                    "}"
                val vsh = compileShader(GLES20.GL_VERTEX_SHADER, vs)
                val fsh = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
                if (vsh == 0 || fsh == 0) return false
                val prog = GLES20.glCreateProgram()
                GLES20.glAttachShader(prog, vsh)
                GLES20.glAttachShader(prog, fsh)
                GLES20.glLinkProgram(prog)
                val link = IntArray(1)
                GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, link, 0)
                GLES20.glDeleteShader(vsh)
                GLES20.glDeleteShader(fsh)
                if (link[0] == 0) {
                    Log.e(TAG, "video program link failed: ${GLES20.glGetProgramInfoLog(prog)}")
                    GLES20.glDeleteProgram(prog)
                    return false
                }
                videoProgram = prog
                videoAPos = GLES20.glGetAttribLocation(prog, "aPos")
                videoAUv = GLES20.glGetAttribLocation(prog, "aUv")
                videoUTex = GLES20.glGetUniformLocation(prog, "uTex")
                videoUTexMatrix = GLES20.glGetUniformLocation(prog, "uTexMtx")
                videoUUvScale = GLES20.glGetUniformLocation(prog, "uUvScale")
                videoUUvOffset = GLES20.glGetUniformLocation(prog, "uUvOffset")
                val inter = floatArrayOf(
                    -1f, -1f, 0f, 0f,
                    1f, -1f, 1f, 0f,
                    -1f, 1f, 0f, 1f,
                    1f, 1f, 1f, 1f
                )
                val quad = ByteBuffer.allocateDirect(inter.size * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer()
                quad.put(inter).position(0)
                val vbo = IntArray(1)
                GLES20.glGenBuffers(1, vbo, 0)
                videoQuadVbo = vbo[0]
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, videoQuadVbo)
                GLES20.glBufferData(
                    GLES20.GL_ARRAY_BUFFER, inter.size * 4, quad, GLES20.GL_STATIC_DRAW
                )
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
                Log.i(TAG, "video GL program ready")
            }
            if (videoGradedProgram == 0) {
                val vs = "#version 100\n" +
                    "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv;\n" +
                    "void main(){ gl_Position=vec4(aPos,0.0,1.0); vUv=aUv; }"
                val fs = "#version 100\n" +
                    "#extension GL_OES_EGL_image_external : require\n" +
                    "precision mediump float; varying vec2 vUv;\n" +
                    "uniform samplerExternalOES uTex; uniform mat4 uTexMtx;\n" +
                    "uniform vec2 uUvScale; uniform vec2 uUvOffset;\n" +
                    "uniform float uFlipY; uniform float uBright; uniform vec3 uTint; uniform float uSat;\n" +
                    "void main(){\n" +
                    "  vec2 b = vUv; if (uFlipY > 0.5) b.y = 1.0 - b.y;\n" +
                    "  vec2 uv = b * uUvScale + uUvOffset;\n" +
                    "  vec4 st = uTexMtx * vec4(uv, 0.0, 1.0);\n" +
                    "  vec3 c = texture2D(uTex, st.xy).rgb;\n" +
                    "  float l = dot(c, vec3(0.299,0.587,0.114));\n" +
                    "  c = mix(vec3(l), c, uSat);\n" +
                    "  c = c * uTint * uBright;\n" +
                    "  gl_FragColor = vec4(c, 1.0);\n" +
                    "}"
                val vsh = compileShader(GLES20.GL_VERTEX_SHADER, vs)
                val fsh = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
                if (vsh == 0 || fsh == 0) return false
                val prog = GLES20.glCreateProgram()
                GLES20.glAttachShader(prog, vsh)
                GLES20.glAttachShader(prog, fsh)
                GLES20.glLinkProgram(prog)
                val link = IntArray(1)
                GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, link, 0)
                GLES20.glDeleteShader(vsh)
                GLES20.glDeleteShader(fsh)
                if (link[0] == 0) {
                    Log.e(TAG, "video graded program link failed: ${GLES20.glGetProgramInfoLog(prog)}")
                    GLES20.glDeleteProgram(prog)
                    return false
                }
                videoGradedProgram = prog
                vgAPos = GLES20.glGetAttribLocation(prog, "aPos")
                vgAUv = GLES20.glGetAttribLocation(prog, "aUv")
                vgUTex = GLES20.glGetUniformLocation(prog, "uTex")
                vgUTexMatrix = GLES20.glGetUniformLocation(prog, "uTexMtx")
                vgUUvScale = GLES20.glGetUniformLocation(prog, "uUvScale")
                vgUUvOffset = GLES20.glGetUniformLocation(prog, "uUvOffset")
                vgUFlip = GLES20.glGetUniformLocation(prog, "uFlipY")
                vgUBright = GLES20.glGetUniformLocation(prog, "uBright")
                vgUTint = GLES20.glGetUniformLocation(prog, "uTint")
                vgUSat = GLES20.glGetUniformLocation(prog, "uSat")
                Log.i(TAG, "video graded GL program ready")
            }
            if (videoOesTex == 0) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                videoOesTex = ids[0]
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoOesTex)
                GLES20.glTexParameteri(
                    GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR
                )
                GLES20.glTexParameteri(
                    GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR
                )
                GLES20.glTexParameteri(
                    GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE
                )
                GLES20.glTexParameteri(
                    GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE
                )
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
            }
            if (videoSurfaceTexture == null) {
                val st = SurfaceTexture(videoOesTex)
                videoSurfaceTexture = st
                videoInputSurface = Surface(st)
            }
            return true
        }

        private fun loadVideo(file: File) {
            try {
                genericFrameReady = false
                loadedLandscape = false
                loadedVideo = false
                loadedCarNight = false
                loadedCarTime = false
                loadedAudioReactive = false
                WallpaperAudioSpectrum.clearOwner("service")
                videoHasFrame = false
                videoLastFrameTs = 0L
                // 每次进入视频壁纸都重建 SurfaceTexture / OES 纹理 / 播放器。
                // 复用上一轮的 SurfaceTexture 时，MediaPlayer 虽然会回报 first frame rendered，
                // 但 SurfaceTexture 收不到帧（validate 链路失效），画面一直黑屏。
                releaseVideoEngine()
                EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                releaseLake()
                // 旧场景→新视频过渡期间保留旧场景资源，等过渡结束再 shutdown
                if (lib.ready && !transOldScene) runCatching { lib.release() }
                if (!initVideoGl()) {
                    Log.e(TAG, "loadVideo GL init failed")
                    loadedPath = null
                    if (ownsMusic()) WallpaperMusic.detach()
                    return
                }
                val mp = MediaPlayer()
                videoPlayer = mp
                // 音轨走系统音乐通道，让车机自带的导航/音乐混音逻辑统一处理
                mp.setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                VideoWallpaper.setSource(mp, file.absolutePath)
                mp.setSurface(videoInputSurface)
                mp.setLooping(true)
                mp.setVolume(0f, 0f)
                videoAppliedGain = 0f
                mp.setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "video player error what=$what extra=$extra")
                    true
                }
                mp.setOnInfoListener { _, what, extra ->
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        Log.i(TAG, "video first frame rendered")
                    }
                    false
                }
                mp.prepare()
                videoHasAudioTrack = runCatching {
                    mp.trackInfo?.any { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO } == true
                }.getOrDefault(false)
                videoWidth = mp.videoWidth.coerceAtLeast(1)
                videoHeight = mp.videoHeight.coerceAtLeast(1)
                videoPausedHidden = false
                if (visible) mp.start() else videoPausedHidden = true
                loadedPath = file.absolutePath
                loadedStamp = file.lastModified() to file.length()
                loadedVideo = true
                if (!engine.isPreview) WallpaperPerfMonitor.onEngineLoaded("video")
                if (ownsMusic()) {
                    WallpaperMusic.onVideoLoaded(
                        applicationContext, videoHasAudioTrack, visible, musicTitle(applicationContext)
                    )
                }
                Log.i(
                    TAG,
                    "video loaded: ${file.absolutePath} ${videoWidth}x${videoHeight} dur=${mp.duration}ms hasAudio=$videoHasAudioTrack"
                )
            } catch (t: Throwable) {
                Log.e(TAG, "loadVideo failed: ${file.absolutePath}", t)
                releaseVideoPlayer()
                loadedVideo = false
                loadedPath = null
                loadedStamp = null
                if (ownsMusic()) WallpaperMusic.detach()
            }
        }

        // 每帧主动 updateTexImage 而不是依赖 onFrameAvailable 回调：
        // 该车机 ROM 上回调播放十几秒后会停止触发，MediaPlayer 仍在推进但画面会卡住。
        // 无新帧时 updateTexImage 保持上一帧不变，通过 timestamp 判断是否真的有新帧。
        private fun prepareVideoFrame(): Boolean {
            val st = videoSurfaceTexture ?: return false
            runCatching {
                st.updateTexImage()
            }.onFailure { Log.w(TAG, "updateTexImage failed: $it") }
            val ts = st.timestamp
            if (ts != 0L && ts != videoLastFrameTs) {
                // 只有真正来了新帧才拉取纹理矩阵，避免无新帧时每帧多一次 JNI + native 拷贝
                runCatching { st.getTransformMatrix(videoMtx) }
                    .onFailure { Log.w(TAG, "getTransformMatrix failed: $it") }
                videoLastFrameTs = ts
                videoHasFrame = true
            }
            if (!videoHasFrame) return false
            val vw = videoWidth.coerceAtLeast(1)
            val vh = videoHeight.coerceAtLeast(1)
            val screenAspect = width.toFloat() / height.coerceAtLeast(1)
            val videoAspect = vw.toFloat() / vh
            var sx = 1f
            var sy = 1f
            var ox = 0f
            var oy = 0f
            if (videoAspect > screenAspect) {
                // 视频更宽：裁左右
                sx = screenAspect / videoAspect
                ox = (1f - sx) * 0.5f
            } else if (videoAspect < screenAspect) {
                // 视频更高：裁上下
                sy = videoAspect / screenAspect
                oy = (1f - sy) * 0.5f
            }
            videoSx = sx
            videoSy = sy
            videoOx = ox
            videoOy = oy
            return true
        }

        /** 用 OES 纹理画满当前 viewport；graded=true 时同时完成调色，flipY 用于镜像帧直接得到可读回的朝向 */
        private fun drawVideoOes(graded: Boolean, flipY: Boolean, g: FloatArray) {
            val prog = if (graded) videoGradedProgram else videoProgram
            if (prog == 0 || videoOesTex == 0) return
            val ap = if (graded) vgAPos else videoAPos
            val auv = if (graded) vgAUv else videoAUv
            GLES20.glUseProgram(prog)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoOesTex)
            GLES20.glUniform1i(if (graded) vgUTex else videoUTex, 0)
            GLES20.glUniformMatrix4fv(
                if (graded) vgUTexMatrix else videoUTexMatrix, 1, false, videoMtx, 0
            )
            GLES20.glUniform2f(if (graded) vgUUvScale else videoUUvScale, videoSx, videoSy)
            GLES20.glUniform2f(if (graded) vgUUvOffset else videoUUvOffset, videoOx, videoOy)
            if (graded) {
                GLES20.glUniform1f(vgUFlip, if (flipY) 1f else 0f)
                GLES20.glUniform1f(vgUBright, g[0])
                GLES20.glUniform3f(vgUTint, g[1], g[2], g[3])
                GLES20.glUniform1f(vgUSat, g[4])
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, videoQuadVbo)
            GLES20.glEnableVertexAttribArray(ap)
            GLES20.glVertexAttribPointer(ap, 2, GLES20.GL_FLOAT, false, 16, 0)
            GLES20.glEnableVertexAttribArray(auv)
            GLES20.glVertexAttribPointer(auv, 2, GLES20.GL_FLOAT, false, 16, 8)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(ap)
            GLES20.glDisableVertexAttribArray(auv)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        }

        /** 正常播放：OES 直接采样 + 调色写入窗口一个 pass 完成，不经过 FBO/中间贴图 */
        private fun drawVideoGradedDirect(g: FloatArray) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glColorMask(true, true, true, true)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            drawVideoOes(graded = true, flipY = false, g = g)
        }

        /** 过渡混合期间：把视频原始帧画进 textureId 的 FBO，交给通用合成 shader 与旧帧混合 */
        private fun drawVideoToFbo() {
            if (textureId == 0) createCompositeTexture(width, height)
            if (videoFbo == 0) {
                val fbo = IntArray(1)
                GLES20.glGenFramebuffers(1, fbo, 0)
                videoFbo = fbo[0]
                videoFboTex = 0
                videoFboW = 0
                videoFboH = 0
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, videoFbo)
            if (videoFboTex != textureId || videoFboW != width || videoFboH != height) {
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                    GLES20.GL_TEXTURE_2D, textureId, 0
                )
                val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                    Log.e(TAG, "video FBO incomplete status=$status")
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    return
                }
                videoFboTex = textureId
                videoFboW = width
                videoFboH = height
                Log.i(TAG, "video FBO ready tex=$textureId ${width}x$height")
            }
            GLES20.glViewport(0, 0, width, height)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glColorMask(true, true, true, true)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            if (videoHasFrame) {
                drawVideoOes(graded = false, flipY = false, g = grade)
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        private fun syncVideoPlayback(shouldPlay: Boolean) {
            if (!loadedVideo) return
            val mp = videoPlayer ?: return
            if (shouldPlay == !videoPausedHidden) return
            runCatching {
                if (shouldPlay) {
                    if (!mp.isPlaying) mp.start()
                } else {
                    if (mp.isPlaying) mp.pause()
                }
                videoPausedHidden = !shouldPlay
            }.onFailure { Log.w(TAG, "video sync playback failed: $it") }
        }

        /** 视频壁纸音轨：按壁纸音乐状态控制静音 / 导航闪避 / 正常音量（走系统音乐通道） */
        private fun syncVideoAudio() {
            if (!loadedVideo) return
            val mp = videoPlayer ?: return
            if (!videoHasAudioTrack) return
            val gain = WallpaperMusic.videoAudioGain()
            if (kotlin.math.abs(gain - videoAppliedGain) < 0.005f) return
            runCatching { mp.setVolume(gain, gain) }
                .onSuccess { videoAppliedGain = gain }
                .onFailure { Log.w(TAG, "video audio volume failed: $it") }
        }

        private fun releaseVideoPlayer() {
            videoPausedHidden = false
            videoHasAudioTrack = false
            videoAppliedGain = 0f
            val mp = videoPlayer
            videoPlayer = null
            if (mp != null) {
                runCatching { if (mp.isPlaying) mp.pause() }
                runCatching { mp.setSurface(null) }
                runCatching { mp.release() }
            }
            videoHasFrame = false
            videoLastFrameTs = 0L
            videoWidth = 0
            videoHeight = 0
        }

        /** 退出视频壁纸时连 GL 资源与 SurfaceTexture 一起释放，避免下次复用已失效的帧通路 */
        private fun releaseVideoEngine() {
            if (videoPlayer == null && videoSurfaceTexture == null &&
                videoProgram == 0 && videoGradedProgram == 0 &&
                videoOesTex == 0 && videoQuadVbo == 0
            ) return
            if (display != EGL14.EGL_NO_DISPLAY && compContext != EGL14.EGL_NO_CONTEXT) {
                runCatching {
                    EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)
                }
            }
            releaseVideoGl()
        }

        private fun releaseVideoGl() {
            releaseVideoPlayer()
            runCatching {
                videoSurfaceTexture?.release()
                videoSurfaceTexture = null
                videoInputSurface?.release()
                videoInputSurface = null
                if (videoProgram != 0) {
                    GLES20.glDeleteProgram(videoProgram)
                    videoProgram = 0
                }
                if (videoGradedProgram != 0) {
                    GLES20.glDeleteProgram(videoGradedProgram)
                    videoGradedProgram = 0
                }
                if (videoQuadVbo != 0) {
                    GLES20.glDeleteBuffers(1, intArrayOf(videoQuadVbo), 0)
                    videoQuadVbo = 0
                }
                if (videoOesTex != 0) {
                    GLES20.glDeleteTextures(1, intArrayOf(videoOesTex), 0)
                    videoOesTex = 0
                }
            }
        }

        private fun loadLandscape(appCtx: Context, key: String) {
            releaseVideoEngine()
            loadedVideo = false
            loadedCarNight = false
            loadedCarTime = false
            loadedAudioReactive = false
            WallpaperAudioSpectrum.clearOwner("service")
            try {
                // 从其他壁纸切过来时保留 captureTransitionFromCurrent 已启动的过渡；
                // 首次加载时这两个字段本来就是 0L / 1f，无需重置。
                genericFrameReady = false
                EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
                if (lib.ready) {
                    runCatching { lib.release() }
                }
                if (key == LakeScene.PATH) {
                    val renderer = LakeRenderer(appCtx).apply {
                        init()
                        update(System.currentTimeMillis())
                    }
                    releaseLake()
                    lake = renderer
                } else {
                    if (mtProgram == 0) initMtFujiGl()
                    if (mtStarProgram == 0 || mtBirdProgram == 0) initMtFujiEffectsGl()
                    if (mtDayTex == 0) uploadMtFujiTextures(appCtx)
                    if (mtProgram == 0 || mtStarProgram == 0 || mtBirdProgram == 0 || mtDayTex == 0) {
                        Log.e(TAG, "MtFuji resources unavailable")
                        return
                    }
                    val target = MtFujiScene.weightsFor(MtFujiScene.phaseFor(appCtx, System.currentTimeMillis()))
                    mtWeights = target.copyOf()
                    mtFrom = target.copyOf()
                    mtTarget = target.copyOf()
                    mtAnimStart = 0L
                    mtLastPoll = 0L
                    mtDirty = true
                    releaseLake()
                }
                loadedPath = key
                loadedStamp = null
                loadedLandscape = true
                if (!engine.isPreview) WallpaperPerfMonitor.onEngineLoaded(landscapeTag)
                if (ownsMusic()) {
                    WallpaperMusic.onNoMusicLoaded(applicationContext, visible, musicTitle(appCtx))
                }
                Log.i(TAG, "landscape loaded: $key")
            } catch (t: Throwable) {
                Log.e(TAG, "loadLandscape failed: $key", t)
                if (ownsMusic()) WallpaperMusic.detach()
                if (key == LakeScene.PATH) {
                    lakeFallback = true
                    throw t
                }
            }
        }

        private fun initMtFujiGl() {
            val vs = "#version 100\n" +
                "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv;\n" +
                "void main(){ gl_Position=vec4(aPos,0.0,1.0); vUv=aUv; }"
            val fs = "#version 100\n" +
                "precision mediump float; varying vec2 vUv;\n" +
                "uniform sampler2D uDay; uniform sampler2D uSunset; uniform sampler2D uNight;\n" +
                "uniform vec3 uWeights;\n" +
                // 整次绘制共用一个权重向量，稳定日景/黄昏/夜景时仅采样所需纹理。
                "void main(){ vec3 c=vec3(0.0);" +
                "if(uWeights.x>0.0)c+=texture2D(uDay,vUv).rgb*uWeights.x;" +
                "if(uWeights.y>0.0)c+=texture2D(uSunset,vUv).rgb*uWeights.y;" +
                "if(uWeights.z>0.0)c+=texture2D(uNight,vUv).rgb*uWeights.z;" +
                "gl_FragColor=vec4(c,1.0); }"
            val vsh = compileShader(GLES20.GL_VERTEX_SHADER, vs)
            val fsh = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
            if (vsh == 0 || fsh == 0) return
            val prog = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog, vsh)
            GLES20.glAttachShader(prog, fsh)
            GLES20.glLinkProgram(prog)
            val link = IntArray(1)
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, link, 0)
            GLES20.glDeleteShader(vsh)
            GLES20.glDeleteShader(fsh)
            if (link[0] == 0) {
                Log.e(TAG, "MtFuji program link failed: ${GLES20.glGetProgramInfoLog(prog)}")
                return
            }
            mtProgram = prog
            mtUDay = GLES20.glGetUniformLocation(prog, "uDay")
            mtUSunset = GLES20.glGetUniformLocation(prog, "uSunset")
            mtUNight = GLES20.glGetUniformLocation(prog, "uNight")
            mtUWeights = GLES20.glGetUniformLocation(prog, "uWeights")
            mtAPos = GLES20.glGetAttribLocation(prog, "aPos")
            mtAUv = GLES20.glGetAttribLocation(prog, "aUv")
            // Bitmap 第 0 行在纹理 v=0（顶部），这里把 UV 上下翻转让画面正向显示
            val inter = floatArrayOf(
                -1f, -1f, 0f, 1f,
                1f, -1f, 1f, 1f,
                -1f, 1f, 0f, 0f,
                1f, 1f, 1f, 0f,
            )
            val quad = ByteBuffer.allocateDirect(inter.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            quad.put(inter).position(0)
            val vbo = IntArray(1)
            GLES20.glGenBuffers(1, vbo, 0)
            mtQuadVbo = vbo[0]
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mtQuadVbo)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, inter.size * 4, quad, GLES20.GL_STATIC_DRAW)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            Log.i(TAG, "MtFuji GL program ready")
        }

        private fun initMtFujiEffectsGl() {
            // 星星点精灵：按 gl_PointCoord 生成柔和光点，加色混合叠加在夜空上
            val starVs = "#version 100\n" +
                "attribute vec2 aPos; attribute float aSize; attribute float aAlpha;\n" +
                "varying float vAlpha;\n" +
                "void main(){ gl_Position=vec4(aPos,0.0,1.0); gl_PointSize=aSize; vAlpha=aAlpha; }"
            val starFs = "#version 100\n" +
                "precision mediump float; varying float vAlpha;\n" +
                "void main(){ float d=distance(gl_PointCoord, vec2(0.5));\n" +
                "float a=smoothstep(0.5,0.0,d); a=a*a;\n" +
                "gl_FragColor=vec4(1.0,0.96,0.86,a*vAlpha); }"
            val svs = compileShader(GLES20.GL_VERTEX_SHADER, starVs)
            val sfs = compileShader(GLES20.GL_FRAGMENT_SHADER, starFs)
            if (svs == 0 || sfs == 0) return
            val sprog = GLES20.glCreateProgram()
            GLES20.glAttachShader(sprog, svs)
            GLES20.glAttachShader(sprog, sfs)
            GLES20.glLinkProgram(sprog)
            val slink = IntArray(1)
            GLES20.glGetProgramiv(sprog, GLES20.GL_LINK_STATUS, slink, 0)
            GLES20.glDeleteShader(svs)
            GLES20.glDeleteShader(sfs)
            if (slink[0] == 0) {
                Log.e(TAG, "MtFuji star program link failed: ${GLES20.glGetProgramInfoLog(sprog)}")
                return
            }
            mtStarProgram = sprog
            mtStarAPos = GLES20.glGetAttribLocation(sprog, "aPos")
            mtStarASize = GLES20.glGetAttribLocation(sprog, "aSize")
            mtStarAAlpha = GLES20.glGetAttribLocation(sprog, "aAlpha")

            // 飞鸟序列帧：每只鸟一个四边形，从 1024x241 图集里取 8x2 的 128x120 帧
            val birdVs = "#version 100\n" +
                "attribute vec2 aPos; attribute vec2 aUv; attribute float aAlpha;\n" +
                "varying vec2 vUv; varying float vAlpha;\n" +
                "void main(){ gl_Position=vec4(aPos,0.0,1.0); vUv=aUv; vAlpha=aAlpha; }"
            val birdFs = "#version 100\n" +
                "precision mediump float; varying vec2 vUv; varying float vAlpha;\n" +
                "uniform sampler2D uTex; uniform vec3 uColor;\n" +
                "void main(){ float a=texture2D(uTex,vUv).a * vAlpha;\n" +
                "gl_FragColor=vec4(uColor, a); }"
            val bvs = compileShader(GLES20.GL_VERTEX_SHADER, birdVs)
            val bfs = compileShader(GLES20.GL_FRAGMENT_SHADER, birdFs)
            if (bvs == 0 || bfs == 0) return
            val bprog = GLES20.glCreateProgram()
            GLES20.glAttachShader(bprog, bvs)
            GLES20.glAttachShader(bprog, bfs)
            GLES20.glLinkProgram(bprog)
            val blink = IntArray(1)
            GLES20.glGetProgramiv(bprog, GLES20.GL_LINK_STATUS, blink, 0)
            GLES20.glDeleteShader(bvs)
            GLES20.glDeleteShader(bfs)
            if (blink[0] == 0) {
                Log.e(TAG, "MtFuji bird program link failed: ${GLES20.glGetProgramInfoLog(bprog)}")
                return
            }
            mtBirdProgram = bprog
            mtBirdAPos = GLES20.glGetAttribLocation(bprog, "aPos")
            mtBirdAUv = GLES20.glGetAttribLocation(bprog, "aUv")
            mtBirdAAlpha = GLES20.glGetAttribLocation(bprog, "aAlpha")
            mtBirdUTex = GLES20.glGetUniformLocation(bprog, "uTex")
            mtBirdUColor = GLES20.glGetUniformLocation(bprog, "uColor")

            val bufs = IntArray(2)
            GLES20.glGenBuffers(2, bufs, 0)
            mtStarVbo = bufs[0]
            mtBirdVbo = bufs[1]
            Log.i(TAG, "MtFuji effects GL ready stars=${MtFujiEffects.STAR_COUNT} birds=${MtFujiEffects.birds.size}")
        }

        private fun uploadMtFujiTextures(appCtx: Context) {
            val assets = arrayOf(
                MtFujiScene.Phase.DAY.asset,
                MtFujiScene.Phase.SUNSET.asset,
                MtFujiScene.Phase.NIGHT.asset,
            )
            val ids = IntArray(3)
            GLES20.glGenTextures(3, ids, 0)
            for (i in 0 until 3) {
                val bmp = MtFujiScene.decodeBitmap(appCtx, assets[i], 1)
                    ?: throw IllegalStateException("missing asset ${assets[i]}")
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[i])
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                bmp.recycle()
                Log.i(TAG, "MtFuji texture[$i] uploaded ${assets[i]} err=${GLES20.glGetError()}")
            }
            mtDayTex = ids[0]
            mtSunsetTex = ids[1]
            mtNightTex = ids[2]
            runCatching {
                val bird = MtFujiScene.decodeBitmap(appCtx, MtFujiEffects.BIRD_ASSET, 1)
                    ?: throw IllegalStateException("missing asset ${MtFujiEffects.BIRD_ASSET}")
                val bid = IntArray(1)
                GLES20.glGenTextures(1, bid, 0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bid[0])
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bird, 0)
                bird.recycle()
                mtBirdTex = bid[0]
                Log.i(TAG, "MtFuji bird texture uploaded err=${GLES20.glGetError()}")
            }.onFailure { Log.e(TAG, "MtFuji bird texture failed", it) }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }

        private fun updateMtFujiState(appCtx: Context, now: Long) {
            if (now - mtLastPoll >= 200L) {
                mtLastPoll = now
                val target = MtFujiScene.weightsFor(MtFujiScene.phaseFor(appCtx, now))
                if (!weightsEqual(target, mtTarget)) {
                    Log.i(TAG, "MtFuji phase -> ${target.joinToString()}")
                    mtFrom = mtWeights.copyOf()
                    mtTarget = target
                    mtAnimStart = now
                    mtDirty = true
                }
            }
            if (mtAnimStart > 0L) {
                val t = ((now - mtAnimStart) / DAY_NIGHT_MS).coerceIn(0f, 1f)
                if (t < 1f) {
                    val e = mtEase.getInterpolation(t)
                    for (i in 0 until 3) mtWeights[i] = mtFrom[i] + (mtTarget[i] - mtFrom[i]) * e
                    mtDirty = true
                } else {
                    for (i in 0 until 3) mtWeights[i] = mtTarget[i]
                    mtAnimStart = 0L
                    mtDirty = true
                }
            }
        }

        private fun weightsEqual(a: FloatArray, b: FloatArray): Boolean {
            for (i in 0 until 3) if (kotlin.math.abs(a[i] - b[i]) > 0.001f) return false
            return true
        }

        /** 绑定内置风景过渡用 FBO 到指定共享纹理；纹理变化时重新挂接 */
        private fun bindLandscapeFbo(tex: Int): Boolean {
            if (tex == 0) return false
            if (mtFbo == 0) {
                val ids = IntArray(1)
                GLES20.glGenFramebuffers(1, ids, 0)
                mtFbo = ids[0]
                if (mtFbo == 0) return false
                mtFboTex = 0
            }
            if (mtFboTex != tex) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, mtFbo)
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                    GLES20.GL_TEXTURE_2D, tex, 0
                )
                val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                    Log.w(TAG, "MtFuji transition fbo incomplete: $status")
                    return false
                }
                mtFboTex = tex
            }
            return true
        }

        /** 只负责画 Mt.Fuji 场景本身；调用方已绑定目标帧缓冲并设好上下文 */
        private fun renderLandscape(now: Long, vw: Int = width, vh: Int = height) {
            lake?.let {
                it.draw(vw, vh, width.toFloat() / height)
                return
            }
            GLES20.glViewport(0, 0, vw, vh)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glColorMask(true, true, true, true)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(mtProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mtDayTex)
            GLES20.glUniform1i(mtUDay, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mtSunsetTex)
            GLES20.glUniform1i(mtUSunset, 1)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mtNightTex)
            GLES20.glUniform1i(mtUNight, 2)
            GLES20.glUniform3f(mtUWeights, mtWeights[0], mtWeights[1], mtWeights[2])
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mtQuadVbo)
            GLES20.glEnableVertexAttribArray(mtAPos)
            GLES20.glVertexAttribPointer(mtAPos, 2, GLES20.GL_FLOAT, false, 16, 0)
            GLES20.glEnableVertexAttribArray(mtAUv)
            GLES20.glVertexAttribPointer(mtAUv, 2, GLES20.GL_FLOAT, false, 16, 8)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(mtAPos)
            GLES20.glDisableVertexAttribArray(mtAUv)
            drawMtFujiEffects(now, vw, vh)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }

        /** 内置风景已画进 textureId 后，在 compContext 里与过渡贴图的旧画面交叉淡化 */
        private fun compositeLandscapeToWindow() {
            if (!EGL14.eglMakeCurrent(display, windowSurface, windowSurface, compContext)) return
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glColorMask(true, true, true, true)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)
            android.opengl.GLES30.glBindSampler(0, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glUniform1i(uTex, 0)
            // Mt.Fuji 自带日夜层，不叠调色
            GLES20.glUniform1f(uBright, 1f)
            GLES20.glUniform3f(uTint, 1f, 1f, 1f)
            GLES20.glUniform1f(uSat, 1f)
            GLES20.glUniform1f(uFlip, 0f)
            ensureTransitionTexture()
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, transFromTex)
            GLES20.glUniform1i(uOldTex, 1)
            GLES20.glUniform1f(uTrans, transAlpha)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, 0)
            GLES20.glEnableVertexAttribArray(aUv)
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, 8)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aUv)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            EGL14.eglSwapBuffers(display, windowSurface)
        }

        private fun drawLandscape(now: Long) {
            val blending = transStartElapsed > 0L && transAlpha < 0.999f && transFromTex != 0
            EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)
            if (blending) {
                if (textureId == 0) createCompositeTexture(width, height)
                if (textureId != 0 && bindLandscapeFbo(textureId)) {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, mtFbo)
                    renderLandscape(now)
                    GLES20.glFlush()
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    compositeLandscapeToWindow()
                    return
                }
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            renderLandscape(now)
            if (!EGL14.eglSwapBuffers(display, windowSurface) && lake != null) {
                lakeFallback = true
                error("Lake swap failed")
            }
        }

        /** 在背景之上叠加飞鸟与夜间闪烁星星 */
        private fun drawMtFujiEffects(now: Long, vw: Int = width, vh: Int = height) {
            val tSec = MtFujiEffects.timeSec(now)

            // 1) 飞鸟：按时间更新每只鸟的位置与振翅帧
            if (mtBirdProgram != 0 && mtBirdTex != 0) {
                val aspect = MtFujiEffects.BIRD_TILE_W / MtFujiEffects.BIRD_TILE_H
                val sheetW = MtFujiEffects.BIRD_SHEET_W
                val sheetH = MtFujiEffects.BIRD_SHEET_H
                val tileW = MtFujiEffects.BIRD_TILE_W
                val tileH = MtFujiEffects.BIRD_TILE_H
                var o = 0
                for (b in MtFujiEffects.birds) {
                    val bx = MtFujiEffects.birdX(b, tSec)
                    val by = MtFujiEffects.birdY(b, tSec)
                    val frame = MtFujiEffects.birdFrame(b, tSec)
                    val col = frame % MtFujiEffects.BIRD_COLS
                    val row = frame / MtFujiEffects.BIRD_COLS
                    val u0 = col * tileW / sheetW
                    val u1 = (col + 1) * tileW / sheetW
                    val v0 = row * tileH / sheetH
                    val v1 = (row + 1) * tileH / sheetH
                    val hpx = b.sizePx * vh / 720f
                    val wpx = hpx * aspect
                    val hw = wpx / vw
                    val hh = hpx / vh
                    val cx = bx * 2f - 1f
                    val cy = 1f - by * 2f
                    val a = b.alpha.coerceIn(0f, 1f)
                    // 左上、左下、右上 / 右上、左下、右下
                    mtBirdVerts[o++] = cx - hw; mtBirdVerts[o++] = cy + hh
                    mtBirdVerts[o++] = u0; mtBirdVerts[o++] = v0; mtBirdVerts[o++] = a
                    mtBirdVerts[o++] = cx - hw; mtBirdVerts[o++] = cy - hh
                    mtBirdVerts[o++] = u0; mtBirdVerts[o++] = v1; mtBirdVerts[o++] = a
                    mtBirdVerts[o++] = cx + hw; mtBirdVerts[o++] = cy + hh
                    mtBirdVerts[o++] = u1; mtBirdVerts[o++] = v0; mtBirdVerts[o++] = a
                    mtBirdVerts[o++] = cx + hw; mtBirdVerts[o++] = cy + hh
                    mtBirdVerts[o++] = u1; mtBirdVerts[o++] = v0; mtBirdVerts[o++] = a
                    mtBirdVerts[o++] = cx - hw; mtBirdVerts[o++] = cy - hh
                    mtBirdVerts[o++] = u0; mtBirdVerts[o++] = v1; mtBirdVerts[o++] = a
                    mtBirdVerts[o++] = cx + hw; mtBirdVerts[o++] = cy - hh
                    mtBirdVerts[o++] = u1; mtBirdVerts[o++] = v1; mtBirdVerts[o++] = a
                }
                mtEffectBuf.clear()
                mtEffectBuf.put(mtBirdVerts).position(0)
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glUseProgram(mtBirdProgram)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mtBirdTex)
                GLES20.glUniform1i(mtBirdUTex, 0)
                GLES20.glUniform3f(mtBirdUColor, 0.02f, 0.03f, 0.05f)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mtBirdVbo)
                GLES20.glBufferData(
                    GLES20.GL_ARRAY_BUFFER, mtBirdVerts.size * 4, mtEffectBuf, GLES20.GL_DYNAMIC_DRAW
                )
                GLES20.glEnableVertexAttribArray(mtBirdAPos)
                GLES20.glVertexAttribPointer(mtBirdAPos, 2, GLES20.GL_FLOAT, false, 20, 0)
                GLES20.glEnableVertexAttribArray(mtBirdAUv)
                GLES20.glVertexAttribPointer(mtBirdAUv, 2, GLES20.GL_FLOAT, false, 20, 8)
                GLES20.glEnableVertexAttribArray(mtBirdAAlpha)
                GLES20.glVertexAttribPointer(mtBirdAAlpha, 1, GLES20.GL_FLOAT, false, 20, 16)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, MtFujiEffects.birds.size * 6)
                GLES20.glDisableVertexAttribArray(mtBirdAPos)
                GLES20.glDisableVertexAttribArray(mtBirdAUv)
                GLES20.glDisableVertexAttribArray(mtBirdAAlpha)
            }

            // 2) 夜间星星：只在夜间权重 > 0 时绘制，随 Night 层一起淡入淡出
            val night = mtWeights[2]
            if (mtStarProgram != 0 && night > 0.004f) {
                val scale = vh / 720f
                var o = 0
                for (s in MtFujiEffects.stars) {
                    val a = (MtFujiEffects.starAlpha(s, tSec) * night).coerceIn(0f, 1f)
                    mtStarVerts[o++] = s.x * 2f - 1f
                    mtStarVerts[o++] = 1f - s.y * 2f
                    mtStarVerts[o++] = (s.sizePx * scale).coerceAtLeast(1.2f)
                    mtStarVerts[o++] = a
                }
                mtEffectBuf.clear()
                mtEffectBuf.put(mtStarVerts).position(0)
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
                GLES20.glUseProgram(mtStarProgram)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mtStarVbo)
                GLES20.glBufferData(
                    GLES20.GL_ARRAY_BUFFER, mtStarVerts.size * 4, mtEffectBuf, GLES20.GL_DYNAMIC_DRAW
                )
                GLES20.glEnableVertexAttribArray(mtStarAPos)
                GLES20.glVertexAttribPointer(mtStarAPos, 2, GLES20.GL_FLOAT, false, 16, 0)
                GLES20.glEnableVertexAttribArray(mtStarASize)
                GLES20.glVertexAttribPointer(mtStarASize, 1, GLES20.GL_FLOAT, false, 16, 8)
                GLES20.glEnableVertexAttribArray(mtStarAAlpha)
                GLES20.glVertexAttribPointer(mtStarAAlpha, 1, GLES20.GL_FLOAT, false, 16, 12)
                GLES20.glDrawArrays(GLES20.GL_POINTS, 0, MtFujiEffects.STAR_COUNT)
                GLES20.glDisableVertexAttribArray(mtStarAPos)
                GLES20.glDisableVertexAttribArray(mtStarASize)
                GLES20.glDisableVertexAttribArray(mtStarAAlpha)
            }
            GLES20.glDisable(GLES20.GL_BLEND)
        }

        private fun checkSceneChange(appCtx: Context, now: Long) {
            if (!SceneStore.isEnabled(appCtx)) return
            val resolved = try {
                DayNight.resolveActive(appCtx, now)
            } catch (t: Throwable) {
                return
            } ?: return
            val key = resolved.path
            if (key == brokenScene) {
                val f = File(key)
                if (brokenStamp == (f.lastModified() to f.length())) return
            }
            brokenScene = null
            brokenStamp = null
            if (key == loadedPath) {
                // 场景包/视频在磁盘上被替换（如内置包升级/云端重新下载）时原地重载
                if (!loadedLandscape) {
                    val f = File(key)
                    val stamp = f.lastModified() to f.length()
                    if (loadedStamp != null && stamp != loadedStamp) {
                        Log.i(TAG, "scene file replaced -> $key")
                        if (VideoWallpaper.isVideoFile(f)) loadVideo(f) else loadScene(f)
                    }
                }
                return
            }
            Log.i(TAG, "scene changed -> $key (mode=${resolved.mode.key}, slot=${resolved.slot?.key ?: "-"})")
            if (LakeScene.isLandscape(key)) {
                captureTransitionFromCurrent(now)
                loadLandscape(appCtx, key)
            } else if (VideoWallpaper.isVideoPath(key)) {
                val wasScene = !loadedVideo && !loadedLandscape
                captureTransitionFromCurrent(now)
                transOldScene = transStartElapsed > 0L && wasScene && lib.ready
                loadVideo(File(key))
            } else {
                val wasVideo = loadedVideo
                captureTransitionFromCurrent(now)
                transOldVideo = transStartElapsed > 0L && wasVideo
                loadScene(File(key))
            }
        }

        /**
         * 按当前壁纸的日夜方案计算调色参数：
         * 只有「光照调色」方案且开启跟随系统时才做太阳高度角调色；
         * 自带日夜 / 指定日/夜壁纸方案直接显示壁纸本身，不再叠色。
         */
        private fun computeGrade(ctx: android.content.Context, nowMs: Long): FloatArray {
            val active = runCatching { DayNight.resolveActive(ctx, nowMs) }.getOrNull()
            if (active != null) {
                return try {
                    DayNight.gradeForActive(ctx, active, nowMs)
                } catch (t: Throwable) {
                    floatArrayOf(1f, 1f, 1f, 1f, 1f)
                }
            }
            val base = runCatching { SceneStore.currentKey(ctx) }.getOrNull()
                ?: return floatArrayOf(1f, 1f, 1f, 1f, 1f)
            return try {
                DayNight.gradeFor(ctx, base, nowMs)
            } catch (t: Throwable) {
                floatArrayOf(1f, 1f, 1f, 1f, 1f)
            }
        }

        /** 昼夜过渡统一时长：调色、场景交叉淡化、Mt.Fuji 分层淡入都读共享配置 */
        private val DAY_NIGHT_MS = DayNightTransition.DURATION_MS.toFloat()
        /** 内置风景动态层帧间隔（约 30fps） */
        private val MT_FRAME_MS = 33L
        /** 给桌面磨砂卡片的镜像帧发布间隔，由 FrostConfigStore.mirrorFps 控制 */
        private fun gradeDiffers(a: FloatArray, b: FloatArray): Boolean {
            for (i in 0 until 5) if (kotlin.math.abs(a[i] - b[i]) > 0.0015f) return true
            return false
        }

        /** 调色是否为中性（直出窗口不需要合成 shader 做调色） */
        private fun isNeutralGrade(g: FloatArray): Boolean {
            for (i in 0 until 5) if (kotlin.math.abs(g[i] - 1f) > 0.002f) return false
            return true
        }

        /** 当前帧是否到了发布磨砂镜像的时间（不修改 lastMirrorAt） */
        private fun mirrorPublishDue(): Boolean {
            val surf = mirrorSurface
            if (surf == EGL14.EGL_NO_SURFACE || mirrorPixelBuf == null) return false
            return android.os.SystemClock.elapsedRealtime() - lastMirrorAt >= mirrorIntervalMs
        }

        private fun lerpGrade(a: FloatArray, b: FloatArray, t: Float): FloatArray {
            val out = FloatArray(5)
            for (i in 0 until 5) out[i] = a[i] + (b[i] - a[i]) * t
            return out
        }

        private fun canPublishMirror(): Boolean {
            val surf = mirrorSurface
            if (surf == EGL14.EGL_NO_SURFACE || mirrorPixelBuf == null) return false
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastMirrorAt < mirrorIntervalMs) return false
            lastMirrorAt = now
            return true
        }

        /** 场景上下文内：把窗口后缓冲直接缩放到镜像尺寸纹理（无全屏拷贝） */
        private fun blitWindowToMirrorTarget(): Boolean {
            if (mirrorW <= 0 || mirrorH <= 0) return false
            return runCatching {
                if (mirrorBlitFbo == 0) {
                    val ids = IntArray(1)
                    GLES20.glGenFramebuffers(1, ids, 0)
                    mirrorBlitFbo = ids[0]
                    if (mirrorBlitFbo == 0) return@runCatching false
                }
                if (mirrorBlitTex == 0) {
                    val ids = IntArray(1)
                    GLES20.glGenTextures(1, ids, 0)
                    mirrorBlitTex = ids[0]
                    if (mirrorBlitTex == 0) return@runCatching false
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mirrorBlitTex)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                    mirrorBlitW = 0
                    mirrorBlitH = 0
                }
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, mirrorBlitFbo)
                if (mirrorBlitW != mirrorW || mirrorBlitH != mirrorH) {
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mirrorBlitTex)
                    GLES20.glTexImage2D(
                        GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, mirrorW, mirrorH, 0,
                        GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
                    )
                    GLES20.glFramebufferTexture2D(
                        GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                        GLES20.GL_TEXTURE_2D, mirrorBlitTex, 0
                    )
                    val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                        Log.w(TAG, "mirror blit FBO incomplete status=$status")
                        return@runCatching false
                    }
                    mirrorBlitW = mirrorW
                    mirrorBlitH = mirrorH
                    Log.i(TAG, "mirror blit target ready ${mirrorW}x$mirrorH tex=$mirrorBlitTex")
                } else {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                }
                // 先清掉 GL 错误，再确认这次 blit 没有失败
                while (GLES20.glGetError() != GLES20.GL_NO_ERROR) { /* drain */ }
                GLES20.glBindFramebuffer(android.opengl.GLES30.GL_READ_FRAMEBUFFER, 0)
                GLES20.glBindFramebuffer(android.opengl.GLES30.GL_DRAW_FRAMEBUFFER, mirrorBlitFbo)
                android.opengl.GLES30.glBlitFramebuffer(
                    0, 0, width, height,
                    0, 0, mirrorW, mirrorH,
                    GLES20.GL_COLOR_BUFFER_BIT, GLES20.GL_LINEAR
                )
                val err = GLES20.glGetError()
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                if (err != GLES20.GL_NO_ERROR) {
                    Log.w(TAG, "mirror blit failed err=$err")
                    return@runCatching false
                }
                GLES20.glFlush()
                true
            }.getOrDefault(false)
        }

        /** 直出帧的磨砂镜像：源图已由 blit 缩放到 mirrorBlitTex，直接模糊并读回 */
        private fun maybePublishBlitMirror() {
            if (!canPublishMirror()) return
            val surf = mirrorSurface
            if (!EGL14.eglMakeCurrent(display, surf, surf, compContext)) return
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            val preblurred = applyMirrorBlur(mirrorBlitTex)
            queueMirrorReadback(preblurred, topDown = false)
        }

        /** 普通场景包：把已经完成昼夜调色的合成画面按低分辨率再画一遍并读回 */
        private fun maybePublishCompositeMirror(g: FloatArray) {
            if (!canPublishMirror()) return
            val surf = mirrorSurface
            if (!EGL14.eglMakeCurrent(display, surf, surf, compContext)) return
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, mirrorW, mirrorH)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glColorMask(true, true, true, true)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glUniform1i(uTex, 0)
            GLES20.glUniform1f(uBright, g[0])
            GLES20.glUniform3f(uTint, g[1], g[2], g[3])
            GLES20.glUniform1f(uSat, g[4])
            // 镜像直接上下翻转渲染，glReadPixels 读出的行序就是 Bitmap 需要的顶行优先
            GLES20.glUniform1f(uFlip, 1f)
            ensureTransitionTexture()
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, transFromTex)
            GLES20.glUniform1i(uOldTex, 1)
            GLES20.glUniform1f(uTrans, transAlpha)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, 0)
            GLES20.glEnableVertexAttribArray(aUv)
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, 8)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aUv)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            val preblurred = applyMirrorBlur()
            queueMirrorReadback(preblurred, topDown = true)
        }

        /** 视频直出模式下的镜像：OES 直接带调色画到镜像 pbuffer，自下而上读回即为顶行优先 */
        private fun maybePublishVideoMirrorDirect(g: FloatArray) {
            if (!canPublishMirror()) return
            val surf = mirrorSurface
            if (videoGradedProgram == 0 || videoOesTex == 0) return
            if (!EGL14.eglMakeCurrent(display, surf, surf, compContext)) return
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, mirrorW, mirrorH)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glColorMask(true, true, true, true)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            drawVideoOes(graded = true, flipY = true, g = g)
            val preblurred = applyMirrorBlur()
            queueMirrorReadback(preblurred, topDown = true)
        }

        /** 内置风景：用同一组贴图和当前昼夜权重，在低分辨率 pbuffer 上再画一次背景 */
        private fun maybePublishLandscapeMirror(now: Long) {
            if (!canPublishMirror()) return
            val surf = mirrorSurface
            if (!landscapeReady) return
            // 统一用 compContext：模糊 FBO 属于创建它的上下文，和普通场景镜像共享
            if (!EGL14.eglMakeCurrent(display, surf, surf, compContext)) return
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            // 与窗口共用当前帧的取景、光照和动画，卡片边缘不会错位。
            renderLandscape(now, mirrorW, mirrorH)
            val preblurred = applyMirrorBlur()
            queueMirrorReadback(preblurred, topDown = false)
        }

        private fun releaseMirrorBlurTextures() {
            if (mirrorBlurTex[0] != 0 || mirrorBlurTex[1] != 0) {
                GLES20.glDeleteTextures(2, mirrorBlurTex, 0)
                mirrorBlurTex[0] = 0
                mirrorBlurTex[1] = 0
            }
            if (mirrorBlurFbo != 0) {
                GLES20.glDeleteFramebuffers(1, intArrayOf(mirrorBlurFbo), 0)
                mirrorBlurFbo = 0
            }
            mirrorBlurW = 0
            mirrorBlurH = 0
        }

        private fun releaseMirrorBlur() {
            releaseMirrorBlurTextures()
            if (mirrorBlurProgram != 0) {
                GLES20.glDeleteProgram(mirrorBlurProgram)
                mirrorBlurProgram = 0
            }
        }

        /** 创建 GPU 模糊着色器与两张 320x180 级别的中间贴图/FBO（compContext 内调用） */
        private fun ensureMirrorBlurResources(): Boolean {
            if (mirrorW <= 0 || mirrorH <= 0) return false
            if (mirrorBlurW != mirrorW || mirrorBlurH != mirrorH) {
                releaseMirrorBlurTextures()
                mirrorBlurW = mirrorW
                mirrorBlurH = mirrorH
            }
            if (mirrorBlurProgram == 0) {
                val vs = "#version 300 es\n" +
                    "in vec2 aPos; in vec2 aUv; out vec2 vUv;\n" +
                    "void main(){ gl_Position=vec4(aPos,0.0,1.0); vUv=aUv; }"
                val fs = "#version 300 es\n" +
                    "precision highp float; in vec2 vUv; out vec4 outColor;\n" +
                    "uniform sampler2D uTex; uniform vec2 uStep; uniform float uRadius;\n" +
                    "void main(){ vec3 sum=vec3(0.0); int r=int(uRadius+0.5); float n=0.0;\n" +
                    "  for (int i=-12; i<=12; i++) {\n" +
                    "    if (i < -r || i > r) continue;\n" +
                    "    sum += texture(uTex, vUv + uStep*float(i)).rgb; n += 1.0;\n" +
                    "  }\n" +
                    "  outColor = vec4(sum / max(n, 1.0), 1.0);\n" +
                    "}"
                val vsh = compileShader(GLES20.GL_VERTEX_SHADER, vs)
                val fsh = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
                if (vsh == 0 || fsh == 0) return false
                val prog = GLES20.glCreateProgram()
                GLES20.glAttachShader(prog, vsh)
                GLES20.glAttachShader(prog, fsh)
                GLES20.glLinkProgram(prog)
                val link = IntArray(1)
                GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, link, 0)
                GLES20.glDeleteShader(vsh)
                GLES20.glDeleteShader(fsh)
                if (link[0] == 0) {
                    Log.e(TAG, "mirror blur link failed: ${GLES20.glGetProgramInfoLog(prog)}")
                    GLES20.glDeleteProgram(prog)
                    return false
                }
                mirrorBlurProgram = prog
                mirrorBlurAPos = GLES20.glGetAttribLocation(prog, "aPos")
                mirrorBlurAUv = GLES20.glGetAttribLocation(prog, "aUv")
                mirrorBlurUTex = GLES20.glGetUniformLocation(prog, "uTex")
                mirrorBlurUStep = GLES20.glGetUniformLocation(prog, "uStep")
                mirrorBlurURadius = GLES20.glGetUniformLocation(prog, "uRadius")
                Log.i(TAG, "mirror GPU blur program ready")
            }
            if (mirrorBlurTex[0] == 0) {
                GLES20.glGenTextures(2, mirrorBlurTex, 0)
                for (i in 0 until 2) {
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mirrorBlurTex[i])
                    GLES20.glTexImage2D(
                        GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, mirrorW, mirrorH, 0,
                        GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
                    )
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                }
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
                val fbo = IntArray(1)
                GLES20.glGenFramebuffers(1, fbo, 0)
                mirrorBlurFbo = fbo[0]
            }
            return true
        }

        /**
         * 在壁纸进程 GPU 上对镜像帧做 2 遍可分离盒式模糊，结果写回镜像 pbuffer。
         * 之前在同一位置是桌面进程 CPU 逐像素模糊（约 15% 单核占用），挪到 GPU 后
         * 桌面直接拿已模糊帧上传纹理即可。返回 true 表示当前帧已预模糊。
         */
        private fun applyMirrorBlur(sourceTexture: Int = 0): Boolean {
            if (mirrorBlurRadius <= 0) return false
            if (mirrorW <= 0 || mirrorH <= 0) return false
            if (!ensureMirrorBlurResources()) return false
            val w = mirrorW
            val h = mirrorH
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glColorMask(true, true, true, true)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            val startTex: Int
            if (sourceTexture != 0) {
                // 直出帧已经通过 blit 把窗口画面缩放进了该纹理，跳过 pbuffer 拷贝
                startTex = sourceTexture
            } else {
                // 1) 把刚画好的镜像 pbuffer 拷进中间贴图 tex0
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mirrorBlurTex[0])
                GLES20.glCopyTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h)
                startTex = mirrorBlurTex[0]
            }
            // 2) 4 遍 1D 盒式模糊（H/V × 2 遍），与桌面原来的 2 遍可分离算法一致
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(mirrorBlurProgram)
            GLES20.glUniform1i(mirrorBlurUTex, 0)
            GLES20.glUniform1f(mirrorBlurURadius, mirrorBlurRadius.toFloat())
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
            GLES20.glEnableVertexAttribArray(mirrorBlurAPos)
            GLES20.glVertexAttribPointer(mirrorBlurAPos, 2, GLES20.GL_FLOAT, false, 16, 0)
            GLES20.glEnableVertexAttribArray(mirrorBlurAUv)
            GLES20.glVertexAttribPointer(mirrorBlurAUv, 2, GLES20.GL_FLOAT, false, 16, 8)
            fun pass(srcTex: Int, dstTex: Int, horizontal: Boolean) {
                if (dstTex == 0) {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                } else {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, mirrorBlurFbo)
                    GLES20.glFramebufferTexture2D(
                        GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                        GLES20.GL_TEXTURE_2D, dstTex, 0
                    )
                }
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
                GLES20.glUniform2f(
                    mirrorBlurUStep,
                    if (horizontal) 1f / w else 0f,
                    if (horizontal) 0f else 1f / h
                )
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            }
            val tex0 = mirrorBlurTex[0]
            val tex1 = mirrorBlurTex[1]
            pass(startTex, tex1, true)
            pass(tex1, tex0, false)
            pass(tex0, tex1, true)
            pass(tex1, 0, false)
            GLES20.glDisableVertexAttribArray(mirrorBlurAPos)
            GLES20.glDisableVertexAttribArray(mirrorBlurAUv)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return true
        }

        private fun ensureMirrorPbo(w: Int, h: Int): Boolean {
            val size = w * h * 4
            if (w <= 0 || h <= 0 || size <= 0 || mirrorPboFallback) return false
            if (mirrorPbo[0] != 0 && mirrorPbo[1] != 0 && mirrorPboSize == size) return true
            return runCatching {
                if (mirrorPbo[0] == 0) {
                    val ids = IntArray(2)
                    GLES20.glGenBuffers(2, ids, 0)
                    if (ids[0] == 0 || ids[1] == 0) {
                        Log.w(TAG, "mirror PBO gen failed")
                        mirrorPboFallback = true
                        return@runCatching false
                    }
                    mirrorPbo[0] = ids[0]
                    mirrorPbo[1] = ids[1]
                }
                while (GLES20.glGetError() != GLES20.GL_NO_ERROR) { /* drain */ }
                for (i in 0 until 2) {
                    GLES20.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, mirrorPbo[i])
                    GLES20.glBufferData(
                        GLES30.GL_PIXEL_PACK_BUFFER, size, null, GLES20.GL_STREAM_DRAW
                    )
                }
                GLES20.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
                val err = GLES20.glGetError()
                if (err != GLES20.GL_NO_ERROR) {
                    Log.w(TAG, "mirror PBO alloc failed err=$err")
                    mirrorPboFallback = true
                    return@runCatching false
                }
                mirrorPboSize = size
                mirrorPboNextIndex = 0
                Log.i(TAG, "mirror PBO async ready ${w}x$h size=$size")
                true
            }.getOrDefault(false)
        }

        /** 把镜像 pbuffer 的结果排入 PBO 异步回读；GPU 完成后由帧末空闲窗口发布 */
        private fun queueMirrorReadback(preblurred: Boolean, topDown: Boolean) {
            if (!ensureMirrorPbo(mirrorW, mirrorH)) {
                val buf = mirrorPixelBuf ?: return
                readMirrorPixels(buf, preblurred, topDown)
                return
            }
            // 正常情况下上一帧末尾已经取走；极端掉帧时先等一次，避免丢镜像帧
            if (mirrorPboPending && !finishPendingMirrorPbo(200L)) {
                cancelPendingMirrorPbo()
            }
            val w = mirrorW
            val h = mirrorH
            val size = w * h * 4
            if (mirrorPboSize != size) {
                mirrorPboFallback = false
                if (!ensureMirrorPbo(w, h)) {
                    val buf = mirrorPixelBuf ?: return
                    readMirrorPixels(buf, preblurred, topDown)
                    return
                }
            }
            val pboId = mirrorPbo[mirrorPboNextIndex]
            while (GLES20.glGetError() != GLES20.GL_NO_ERROR) { /* drain */ }
            GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1)
            GLES20.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, pboId)
            // GLES30 的带 offset 重载：绑定 PBO 后 offset=0 会写入 PBO 起始位置，
            // 不像 Buffer 重载那样把 Java 缓冲区地址当成 PBO 偏移。
            GLES30.glReadPixels(
                0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, 0
            )
            val sync = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
            GLES20.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            val err = GLES20.glGetError()
            if (err != GLES20.GL_NO_ERROR || sync == 0L) {
                if (sync != 0L) GLES30.glDeleteSync(sync)
                Log.w(TAG, "mirror PBO queue failed err=$err sync=$sync, fallback sync")
                val buf = mirrorPixelBuf ?: return
                readMirrorPixels(buf, preblurred, topDown)
                return
            }
            mirrorPboPending = true
            mirrorPboActiveId = pboId
            mirrorPboActiveTopDown = topDown
            mirrorPboActivePreblurred = preblurred
            mirrorPboFence = sync
            mirrorPboNextIndex = 1 - mirrorPboNextIndex
        }

        /** 等待并取回上一帧排队的 PBO；waitMs=0 表示只探测不阻塞 */
        private fun finishPendingMirrorPbo(waitMs: Long): Boolean {
            if (!mirrorPboPending) return false
            val sync = mirrorPboFence
            if (sync != 0L) {
                val timeoutNs = waitMs.coerceAtLeast(0L) * 1_000_000L
                val res = GLES30.glClientWaitSync(
                    sync, GLES30.GL_SYNC_FLUSH_COMMANDS_BIT, timeoutNs
                )
                if (res == GLES30.GL_TIMEOUT_EXPIRED) return false
                GLES30.glDeleteSync(sync)
                mirrorPboFence = 0L
                if (res == GLES30.GL_WAIT_FAILED) {
                    Log.w(TAG, "mirror PBO fence wait failed")
                    mirrorPboPending = false
                    return false
                }
            }
            val w = mirrorW
            val h = mirrorH
            val size = w * h * 4
            val pboId = mirrorPboActiveId
            val topDown = mirrorPboActiveTopDown
            val preblurred = mirrorPboActivePreblurred
            if (pboId == 0 || w <= 0 || h <= 0 || size <= 0 || mirrorPboSize != size) {
                mirrorPboPending = false
                return false
            }
            GLES20.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, pboId)
            val mapped = GLES30.glMapBufferRange(
                GLES30.GL_PIXEL_PACK_BUFFER, 0, size, GLES30.GL_MAP_READ_BIT
            ) as? ByteBuffer
            GLES20.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            if (mapped == null || mapped.capacity() < size) {
                Log.w(TAG, "mirror PBO map failed err=${GLES20.glGetError()}")
                if (mapped != null) {
                    GLES20.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, pboId)
                    GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
                    GLES20.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
                }
                mirrorPboPending = false
                return false
            }
            val rowBytes = w * 4
            val publishSrc: ByteBuffer?
            if (topDown) {
                val dst = mirrorPixelBuf
                if (dst != null) {
                    mapped.clear()
                    mapped.limit(size)
                    dst.clear()
                    dst.put(mapped)
                    dst.rewind()
                    publishSrc = dst
                } else {
                    publishSrc = null
                }
            } else {
                val flip = mirrorFlipBuf
                if (flip != null) {
                    mapped.clear()
                    mapped.limit(size)
                    flip.clear()
                    for (y in h - 1 downTo 0) {
                        mapped.limit((y + 1) * rowBytes)
                        mapped.position(y * rowBytes)
                        flip.put(mapped)
                    }
                    flip.flip()
                    publishSrc = flip
                } else {
                    publishSrc = null
                }
            }
            GLES20.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, pboId)
            val unmapOk = GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
            GLES20.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            mirrorPboPending = false
            if (!unmapOk) {
                Log.w(TAG, "mirror PBO unmap failed")
                return false
            }
            if (publishSrc != null) publishMirrorBuffer(publishSrc, preblurred)
            return true
        }

        private fun cancelPendingMirrorPbo() {
            val sync = mirrorPboFence
            mirrorPboFence = 0L
            if (sync != 0L) runCatching { GLES30.glDeleteSync(sync) }
            mirrorPboPending = false
            mirrorPboActiveId = 0
        }

        /** 帧末补足目标帧间隔；有异步镜像回读时在空闲窗口里等待 fence 并发布，不推迟下一帧 */
        private fun frameIdleWait(frameStart: Long, targetMs: Long) {
            var remaining = targetMs - (android.os.SystemClock.elapsedRealtime() - frameStart)
            if (mirrorPboPending) {
                if (remaining > 0L) {
                    finishPendingMirrorPbo(remaining)
                    remaining = targetMs - (android.os.SystemClock.elapsedRealtime() - frameStart)
                } else {
                    finishPendingMirrorPbo(0L)
                }
            }
            if (remaining > 0L) Thread.sleep(remaining)
        }

        private fun readMirrorPixels(
            buf: ByteBuffer,
            preblurred: Boolean = false,
            topDown: Boolean = false
        ) {
            buf.clear()
            GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1)
            GLES20.glReadPixels(
                0, 0, mirrorW, mirrorH,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf
            )
            if (topDown) {
                // GPU 已经把镜像上下翻转，回读首行就是图像顶行，直接发布
                buf.rewind()
                publishMirrorBuffer(buf, preblurred)
                return
            }
            // glReadPixels 从底行开始，Bitmap 需要顶行优先。
            // 这里按行整块搬移翻转，交给 copyPixelsFromBuffer 直接按 RGBA 字节拷贝。
            val flip = mirrorFlipBuf ?: return
            val rowBytes = mirrorW * 4
            flip.clear()
            for (y in mirrorH - 1 downTo 0) {
                buf.limit((y + 1) * rowBytes)
                buf.position(y * rowBytes)
                flip.put(buf)
            }
            buf.clear()
            flip.flip()
            publishMirrorBuffer(flip, preblurred)
        }

        private fun publishMirrorBuffer(source: ByteBuffer, preblurred: Boolean) {
            // 首选共享内存通道：只写像素，不再经过 Binder Parcel 拷贝和桌面进程 Bitmap 反序列化
            if (MirrorShm.available && MirrorShm.width == mirrorW && MirrorShm.height == mirrorH) {
                if (MirrorShm.publish(source, preblurred)) {
                    source.clear()
                    return
                }
            }
            runCatching {
                val pool = mirrorBitmaps
                val idx = if (pool.isEmpty()) 0 else mirrorBitmapIndex % pool.size
                if (pool.isEmpty()) {
                    val bmp = Bitmap.createBitmap(mirrorW, mirrorH, Bitmap.Config.ARGB_8888)
                    bmp.copyPixelsFromBuffer(source)
                    source.clear()
                    FrameHub.publish(bmp, preblurred)
                } else {
                    val bmp = pool[idx]
                    if (bmp != null && !bmp.isRecycled &&
                        bmp.width == mirrorW && bmp.height == mirrorH
                    ) {
                        bmp.copyPixelsFromBuffer(source)
                        source.clear()
                        mirrorBitmapIndex = (idx + 1) % pool.size
                        FrameHub.publish(bmp, preblurred)
                    }
                }
            }
        }

        private fun releaseScene() {
            loadedAudioReactive = false
            WallpaperAudioSpectrum.clearOwner("service")
            runCatching { lib.release() }
        }

        private fun releaseGl() {
            if (program != 0) { GLES20.glDeleteProgram(program); program = 0 }
            if (textureId != 0) { GLES20.glDeleteTextures(1, intArrayOf(textureId), 0); textureId = 0; mtFboTex = 0 }
            if (transFromTex != 0) { GLES20.glDeleteTextures(1, intArrayOf(transFromTex), 0); transFromTex = 0; transTexW = 0; transTexH = 0 }
            if (quadVbo != 0) { GLES20.glDeleteBuffers(1, intArrayOf(quadVbo), 0); quadVbo = 0 }
            cancelPendingMirrorPbo()
            if (mirrorPbo[0] != 0 || mirrorPbo[1] != 0) {
                GLES20.glDeleteBuffers(2, mirrorPbo, 0)
                mirrorPbo[0] = 0
                mirrorPbo[1] = 0
                mirrorPboSize = 0
            }
            mirrorPboFallback = false
            releaseMirrorBlur()
            if (transFbo != 0) { GLES20.glDeleteFramebuffers(1, intArrayOf(transFbo), 0); transFbo = 0 }
            if (videoFbo != 0) { GLES20.glDeleteFramebuffers(1, intArrayOf(videoFbo), 0); videoFbo = 0 }
            videoFboTex = 0
            videoFboW = 0
            videoFboH = 0
        }

        private fun releaseMtFujiGl() {
            if (mtProgram != 0) { GLES20.glDeleteProgram(mtProgram); mtProgram = 0 }
            if (mtDayTex != 0) {
                GLES20.glDeleteTextures(3, intArrayOf(mtDayTex, mtSunsetTex, mtNightTex), 0)
                mtDayTex = 0; mtSunsetTex = 0; mtNightTex = 0
            }
            if (mtQuadVbo != 0) { GLES20.glDeleteBuffers(1, intArrayOf(mtQuadVbo), 0); mtQuadVbo = 0 }
            if (mtStarProgram != 0) { GLES20.glDeleteProgram(mtStarProgram); mtStarProgram = 0 }
            if (mtBirdProgram != 0) { GLES20.glDeleteProgram(mtBirdProgram); mtBirdProgram = 0 }
            if (mtBirdTex != 0) { GLES20.glDeleteTextures(1, intArrayOf(mtBirdTex), 0); mtBirdTex = 0 }
            if (mtStarVbo != 0 || mtBirdVbo != 0) {
                GLES20.glDeleteBuffers(1, intArrayOf(mtStarVbo), 0)
                GLES20.glDeleteBuffers(1, intArrayOf(mtBirdVbo), 0)
                mtStarVbo = 0; mtBirdVbo = 0
            }
            if (mtFbo != 0) {
                GLES20.glDeleteFramebuffers(1, intArrayOf(mtFbo), 0)
                mtFbo = 0
                mtFboTex = 0
            }
        }

        private fun releaseEgl() {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (pbufferSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pbufferSurface)
                if (mirrorSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, mirrorSurface)
                if (windowSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, windowSurface)
                if (compContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, compContext)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
            display = EGL14.EGL_NO_DISPLAY
            context = EGL14.EGL_NO_CONTEXT
            compContext = EGL14.EGL_NO_CONTEXT
            windowSurface = EGL14.EGL_NO_SURFACE
            pbufferSurface = EGL14.EGL_NO_SURFACE
            mirrorSurface = EGL14.EGL_NO_SURFACE
            MirrorShm.release()
        }
    }

    companion object {
        // 两个入口都由主线程管理，同一个进程里只允许一个音乐归属。
        private var instance: ScenePlayback? = null
        fun open(ctx: Context, preview: Boolean): Session {
            val owner = instance ?: ScenePlayback(ctx.applicationContext).also {
                WallpaperPerfMonitor.setContext(ctx.applicationContext)
                instance = it
            }
            return owner.Session(preview)
        }

        const val TAG = "CarWallpaper"

        private val GRADE_STOPS = arrayOf(
            floatArrayOf(16f, 1.00f, 1.00f, 1.00f, 1.00f, 1.00f),
            floatArrayOf(5f, 0.97f, 1.05f, 0.96f, 0.84f, 1.00f),
            floatArrayOf(-1f, 0.90f, 1.16f, 0.82f, 0.60f, 0.94f),
            floatArrayOf(-12f, 0.60f, 0.62f, 0.76f, 1.06f, 0.66f),
            floatArrayOf(-18f, 0.56f, 0.58f, 0.72f, 1.06f, 0.60f),
        )

        /** 太阳高度角 -> [亮度, tintR, tintG, tintB, 饱和度]，关键帧之间平滑插值。 */
        fun gradeForElevation(el: Float): FloatArray {
            if (el >= GRADE_STOPS.first()[0]) return GRADE_STOPS.first().copyOfRange(1, 6)
            if (el <= GRADE_STOPS.last()[0]) return GRADE_STOPS.last().copyOfRange(1, 6)
            var i = 0
            while (i < GRADE_STOPS.size - 2 && el < GRADE_STOPS[i + 1][0]) i++
            val a = GRADE_STOPS[i]
            val b = GRADE_STOPS[i + 1]
            val raw = ((el - a[0]) / (b[0] - a[0])).coerceIn(0f, 1f)
            val t = raw * raw * (3f - 2f * raw)
            val out = FloatArray(5)
            for (k in 1..5) out[k - 1] = a[k] + (b[k] - a[k]) * t
            return out
        }
    }
}
