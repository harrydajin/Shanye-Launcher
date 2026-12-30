package com.example.carlauncher.nav

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.ui.CrossDisplayProbeActivity
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 导航卡片投递方式检测。
 *
 * 导航卡片在主屏上的底座只是普通 Intent / 广播，本来不需要 Root —— TS10 等 ROM 上即使
 * 已经有 Root，也不应该因为"有 Root"就走 Root 通道。真正需要 Root 的只有一种情况：
 * 要把深链投到容器虚拟屏，而当前 ROM 对普通应用限制跨屏启动。
 *
 * 检测分两层：
 *   1. 权限门槛：Android 10 的 SafeActivityOptions.checkPermissions 会对带
 *      launchDisplayId 的启动校验 INTERNAL_SYSTEM_WINDOW。没有这个签名权限时，
 *      普通 startActivity 跨屏很可能会被拒绝或被系统改投主屏。
 *   2. 真实探针（有容器虚拟屏时）：向目标虚拟屏启动一个透明的
 *      [CrossDisplayProbeActivity]，它在自己的 onCreate 里读取 WindowManager 实际
 *      分到的 displayId 并回传。实际落点 == 目标屏 -> 判定 standard；落在主屏/别的
 *      屏 -> 判定 cross_display_needs_root；启动直接抛 SecurityException 也判定需要 Root。
 *
 * 只有真实探针（或权限门槛+启动异常）的结论才会按系统指纹持久化；没有容器屏时
 * 只返回暂定值，不写缓存，等真的有虚拟屏再验证。
 */
object NavDeliveryProbe {

    private const val TAG = "NavDeliveryProbe"
    private const val PERM_INTERNAL_SYSTEM_WINDOW = "android.permission.INTERNAL_SYSTEM_WINDOW"

    /** 跨屏投递不需要 Root（实测普通 startActivity 能把探针 Activity 落到目标虚拟屏） */
    const val MODE_STANDARD = "standard"
    /** 跨屏投递需要 Root（普通启动被拒绝/改投主屏） */
    const val MODE_CROSS_DISPLAY_NEEDS_ROOT = "cross_display_needs_root"
    const val MODE_UNKNOWN = "unknown"

    const val EXTRA_TOKEN = "nav_delivery_probe_token"

    private val probing = AtomicBoolean(false)

    @Volatile
    private var lastAttemptAt = 0L

    @Volatile
    private var pendingToken: String? = null

    @Volatile
    private var pendingLatch: CountDownLatch? = null

    @Volatile
    private var pendingActualDisplay: Int = -1

    private fun fingerprint(): String =
        "v2|${Build.FINGERPRINT}|${Build.VERSION.SDK_INT}|${Build.MANUFACTURER}|${Build.MODEL}"

    fun rawMode(ctx: Context): String {
        val app = ctx.applicationContext
        val saved = Prefs.navDeliveryMode(app)
        if (saved.isEmpty()) return MODE_UNKNOWN
        if (Prefs.navDeliveryFingerprint(app) != fingerprint()) return MODE_UNKNOWN
        return saved
    }

    private fun hasInternalSystemWindow(ctx: Context): Boolean =
        ctx.applicationContext.checkSelfPermission(PERM_INTERNAL_SYSTEM_WINDOW) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * 没有容器屏可测时的暂定结论（只反映系统权限门槛，不落盘、不声称是实测结果）。
     */
    fun detect(ctx: Context): String {
        val cached = rawMode(ctx)
        if (cached != MODE_UNKNOWN) return cached
        return if (hasInternalSystemWindow(ctx)) MODE_STANDARD
        else MODE_CROSS_DISPLAY_NEEDS_ROOT
    }

    /**
     * 是否有必要把跨容器屏投递交给 Root。
     *
     * 目标屏 <= 0（主屏导航卡片）直接返回 false —— 主屏永远不需要 Root，也不看设备有
     * 没有 Root。目标屏 > 0 时优先用已经完成的实测结论；还没有结论时按权限门槛给暂定
     * 值，并在后台启动真实跨屏探针，下一轮调用就用实际结果覆盖。
     */
    fun crossDisplayNeedsRoot(ctx: Context, displayId: Int): Boolean {
        if (displayId <= 0) return false
        val cached = rawMode(ctx)
        if (cached != MODE_UNKNOWN) return cached == MODE_CROSS_DISPLAY_NEEDS_ROOT
        // 有容器虚拟屏了，安排一次真实跨屏启动探针（每次进程/指纹只做一轮）
        ensureVerified(ctx, displayId)
        return !hasInternalSystemWindow(ctx)
    }

    /** 容器屏建好后主动触发真实探针，尽量在用户第一次点导航前拿到结论 */
    fun ensureVerified(ctx: Context, displayId: Int) {
        if (displayId <= 0 || rawMode(ctx) != MODE_UNKNOWN) return
        val now = SystemClock.elapsedRealtime()
        if (probing.get()) return
        if (now - lastAttemptAt < 15_000L) return
        if (!probing.compareAndSet(false, true)) return
        lastAttemptAt = now
        val app = ctx.applicationContext
        Thread {
            try {
                val result = runProbe(app, displayId)
                if (result != null) {
                    Prefs.setNavDeliveryMode(app, result, fingerprint())
                    Log.i(
                        TAG,
                        "跨屏启动检测落盘：display=$displayId -> $result " +
                            "(INTERNAL_SYSTEM_WINDOW=${hasInternalSystemWindow(app)})"
                    )
                }
            } catch (t: Throwable) {
                Log.w(TAG, "跨屏启动探针异常：${t.javaClass.simpleName}: ${t.message}")
            } finally {
                probing.set(false)
            }
        }.apply { isDaemon = true; name = "nav-display-probe" }.start()
    }

    /**
     * 真实跨屏启动：向目标虚拟屏拉起透明探针 Activity，等它回报实际 displayId。
     * 返回 null 表示探针超时/无回包（结论未知，不写缓存）。
     */
    private fun runProbe(ctx: Context, displayId: Int): String? {
        val token = UUID.randomUUID().toString()
        val latch = CountDownLatch(1)
        pendingActualDisplay = -1
        pendingLatch = latch
        pendingToken = token
        val intent = Intent().apply {
            setClassName(ctx.packageName, CrossDisplayProbeActivity::class.java.name)
            putExtra(EXTRA_TOKEN, token)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK
            )
        }
        val opts = ActivityOptions.makeBasic()
        try {
            opts.setLaunchDisplayId(displayId)
            ctx.startActivity(intent, opts.toBundle())
        } catch (t: Throwable) {
            pendingToken = null
            pendingLatch = null
            Log.i(
                TAG,
                "跨屏探针启动直接失败（判定需要 Root）：" +
                    "${t.javaClass.simpleName}: ${t.message}"
            )
            return MODE_CROSS_DISPLAY_NEEDS_ROOT
        }
        val arrived = latch.await(800, TimeUnit.MILLISECONDS)
        val actual = pendingActualDisplay
        pendingToken = null
        pendingLatch = null
        if (!arrived || actual < 0) {
            Log.i(TAG, "跨屏探针未回包（target=$displayId arrived=$arrived actual=$actual）")
            return null
        }
        Log.i(TAG, "跨屏探针回包：target=$displayId actual=$actual")
        return if (actual == displayId) MODE_STANDARD else MODE_CROSS_DISPLAY_NEEDS_ROOT
    }

    /** 由 [CrossDisplayProbeActivity] 在主线程回调，上报它实际被系统分到的屏幕 */
    fun onProbeResult(token: String, actualDisplayId: Int) {
        if (token.isNotEmpty() && token == pendingToken) {
            pendingActualDisplay = actualDisplayId
            pendingLatch?.countDown()
        }
    }
}