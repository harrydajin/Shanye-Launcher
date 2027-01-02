package com.example.carlauncher.util

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.example.carlauncher.data.Prefs
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 应用容器的设备能力检测。
 *
 * 容器并不是天然“一定要 Root”：它底层依赖的是虚拟屏、跨屏启动和触摸注入这些系统能力。
 * 在 Android 10 等系统上，这些 API 对应 signature 级权限，普通应用拿不到，所以过去
 * 用 Root 作为提权手段；如果某台 ROM/系统版本本身就放行、或者本应用以系统权限运行，
 * 不用 Root 也能起容器。因此这里的原则是：
 *
 *   1. 先做无 Root 能力检测（真正尝试建一块最小的虚拟屏，并核对跨屏启动/注入权限）；
 *   2. 检测通过 -> 容器直接可用，不出现任何“需要 Root”的文案，也不触发 su；
 *   3. 检测不通过 -> 才能确定“当前系统无 Root 不支持容器”，这时才提示需要 Root，
 *      并且只在用户明确点「授权并启用」时申请授权。
 *
 * 检测结果会连同系统指纹保存，系统升级/换 ROM 后自动失效重测。
 */
object ContainerProbe {

    private const val TAG = "ContainerProbe"

    const val STATE_UNKNOWN = "unknown"
    const val STATE_STANDARD = "standard"
    const val STATE_ROOT_REQUIRED = "root_required"
    const val STATE_ROOT_READY = "root_ready"

    /**
     * 首页容器卡片使用的状态。
     *
     * CHECKING   = 尚未完成无 Root 能力检测，还不能下“需要 Root”的结论
     * READY      = 可以用容器（无 Root 可用，或已授权 Root 后确认可用）
     * NEEDS_ROOT = 无 Root 能力检测已失败，确实需要 Root 才能启动容器
     */
    enum class UiState { CHECKING, READY, NEEDS_ROOT, DISABLED }

    private const val PERM_INTERNAL_SYSTEM_WINDOW = "android.permission.INTERNAL_SYSTEM_WINDOW"
    private const val PERM_INJECT_EVENTS = "android.permission.INJECT_EVENTS"

    /** 与 VirtualPane.create 首选档一致：PUBLIC + OWN_DISPLAY_GROUP + SUPPORTS_TOUCH */
    private const val PROBE_FLAGS =
        DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or (1 shl 11) or (1 shl 6)

    private fun fingerprint(): String =
        "${Build.FINGERPRINT}|${Build.VERSION.SDK_INT}|${Build.MANUFACTURER}|${Build.MODEL}"

    /** 读缓存；系统指纹变了就当作未检测 */
    fun rawState(ctx: Context): String {
        val app = ctx.applicationContext
        val saved = Prefs.containerCapability(app)
        if (saved.isEmpty()) return STATE_UNKNOWN
        if (Prefs.containerCapabilityFingerprint(app) != fingerprint()) return STATE_UNKNOWN
        return saved
    }

    fun uiState(ctx: Context): UiState = when (rawState(ctx)) {
        STATE_UNKNOWN -> UiState.CHECKING
        STATE_STANDARD, STATE_ROOT_READY -> when {
            !Prefs.isContainerMode(ctx) -> UiState.DISABLED
            !isStandard(ctx) && !RootShell.isKnownRooted() -> UiState.NEEDS_ROOT
            else -> UiState.READY
        }
        else -> UiState.NEEDS_ROOT
    }

    /** 无 Root 即可使用当前容器实现（只有真正检测过才会返回 true） */
    fun isStandard(ctx: Context): Boolean = rawState(ctx) == STATE_STANDARD

    fun isRootReady(ctx: Context): Boolean = rawState(ctx) == STATE_ROOT_READY

    /** 检测无 Root 路径；若之前未检测会真正跑一轮探针，可安全在后台线程调用 */
    @Synchronized
    fun probe(ctx: Context, force: Boolean = false): String {
        val app = ctx.applicationContext
        val cached = rawState(app)
        if (!force && cached != STATE_UNKNOWN) return cached
        val standard = runCatching { nonRootProbe(app) }.getOrDefault(false)
        val next = when {
            standard -> STATE_STANDARD
            RootShell.isKnownRooted() -> STATE_ROOT_READY
            else -> STATE_ROOT_REQUIRED
        }
        save(app, next)
        // 只有确认需要 Root 且 Root 已经可用（不是仅“待授权”）时，才同步 system_server 补丁开关文件
        if (next == STATE_ROOT_READY && RootShell.isKnownRooted()) {
            runCatching { Prefs.syncPaneInjectFile(app) }
        }
        Log.i(
            TAG,
            "容器能力检测：无Root可用=$standard -> $next" +
                " (sdk=${Build.VERSION.SDK_INT}, fp=${Build.FINGERPRINT})"
        )
        return next
    }

    /** 用户明确授权 Root 并成功之后调用（只用于非 STANDARD 的设备） */
    fun markRootGranted(ctx: Context) {
        val app = ctx.applicationContext
        if (rawState(app) == STATE_STANDARD) return
        save(app, STATE_ROOT_READY)
        runCatching { Prefs.syncPaneInjectFile(app) }
    }

    /** 用户明确授权 Root 但失败之后调用 */
    fun markRootFailed(ctx: Context) {
        val app = ctx.applicationContext
        if (rawState(app) == STATE_STANDARD) return
        save(app, STATE_ROOT_REQUIRED)
    }

    /** 诊断/重置用：清掉缓存，下次会重新检测 */
    fun reset(ctx: Context) {
        Prefs.setContainerCapability(ctx.applicationContext, STATE_UNKNOWN, "")
    }

    private fun save(app: Context, state: String) {
        Prefs.setContainerCapability(app, state, fingerprint())
    }

    /**
     * 真做一次无 Root 能力探针：
     *   - 用 Public + 独立显示组 + 触屏 标志实际创建一块 32×32 的虚拟屏，随即释放；
     *   - 同时核对跨屏启动和输入注入权限（当前 Android 10 上是 signature 级）。
     * 全部通过才说明不需要 Root；任何一步不行，才标记为需要 Root 的检测结论。
     */
    private fun nonRootProbe(ctx: Context): Boolean {
        val canLaunchCrossDisplay =
            ctx.checkSelfPermission(PERM_INTERNAL_SYSTEM_WINDOW) == PackageManager.PERMISSION_GRANTED
        val canInject =
            ctx.checkSelfPermission(PERM_INJECT_EVENTS) == PackageManager.PERMISSION_GRANTED
        val canCreateDisplay = canCreateVirtualDisplay(ctx)
        Log.i(
            TAG,
            "无Root探针：建虚拟屏=$canCreateDisplay " +
                "INTERNAL_SYSTEM_WINDOW=$canLaunchCrossDisplay INJECT_EVENTS=$canInject"
        )
        return canCreateDisplay && canLaunchCrossDisplay && canInject
    }

    @android.annotation.SuppressLint("WrongConstant") // Optional system flags match VirtualPane. Rejection fails the probe.
    private fun canCreateVirtualDisplay(ctx: Context): Boolean {
        val thread = HandlerThread("container-probe")
        thread.start()
        val latch = CountDownLatch(1)
        var ok = false
        try {
            Handler(thread.looper).post {
                var reader: ImageReader? = null
                try {
                    reader = ImageReader.newInstance(32, 32, PixelFormat.RGBA_8888, 1)
                    val dm = ctx.getSystemService(DisplayManager::class.java)
                    if (dm != null) {
                        val dpi = ctx.resources.displayMetrics.densityDpi
                        val vd = dm.createVirtualDisplay(
                            "CarPaneProbe", 32, 32, dpi, reader.surface,
                            PROBE_FLAGS, null, null
                        )
                        if (vd != null) {
                            ok = true
                            runCatching { vd.release() }
                        }
                    }
                } catch (t: Throwable) {
                    Log.i(TAG, "无Root建屏不可用：${t.javaClass.simpleName}: ${t.message}")
                } finally {
                    runCatching { reader?.close() }
                    latch.countDown()
                    thread.quitSafely()
                }
            }
            latch.await(3, TimeUnit.SECONDS)
        } catch (_: Throwable) {
            runCatching { thread.quitSafely() }
        }
        return ok
    }
}
