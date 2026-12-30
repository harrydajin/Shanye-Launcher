package com.example.carlauncher.util

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 容器链路的统一命令执行层。
 *
 * 原则：能在应用进程内 / 普通应用身份完成的，一律不碰 Root；只有确认当前
 * 设备或这条调用本身离不开 Root 时，才回退到 [RootShell]。
 *
 * 具体分三类：
 *   1. 读查询（dumpsys / am stack list / pidof 等）：先以应用自身身份执行，
 *      如果系统拒绝（Permission Denial / SecurityException 等），并且设备不是
 *      已判定为“标准无 Root 容器”，才回退 Root；
 *   2. 写操作（force-stop / task resize / settings put 等）：标准容器先走
 *      非 Root；传统需要 Root 的设备沿用 Root 优先。RootShell.exec 自己在 su
 *      不可用时也会降级到普通 sh；
 *   3. 搬栈（am stack move-task）：先在后台探测应用身份有没有
 *      MANAGE_ACTIVITY_STACKS 权限，有就全程走非 Root am；没有才让 Root
 *      守护进程 / Root am 接手。标准容器即使探测未完成，也不会主动触发 su。
 */
object PaneShell {

    private const val TAG = "PaneShell"

    @Volatile
    private var appCtx: Context? = null

    /** null = 尚未探测；true/false = 应用身份能否执行搬栈/读查询 */
    @Volatile
    private var nonRootMoveOk: Boolean? = null

    @Volatile
    private var nonRootDumpsysOk: Boolean? = null

    @Volatile
    private var nonRootAmOk: Boolean? = null

    @Volatile
    private var probeStarted = false

    private val ioPool = Executors.newCachedThreadPool { r ->
        Thread(r, "pane-shell-io").apply { isDaemon = true }
    }

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
    }

    fun context(): Context? = appCtx

    /** 当前是否已检测为“无需 Root 的标准容器” */
    fun isStandard(): Boolean =
        appCtx?.let { ContainerProbe.isStandard(it) } == true

    private fun rawState(): String =
        appCtx?.let { ContainerProbe.rawState(it) } ?: ContainerProbe.STATE_UNKNOWN

    private fun preferNoRootFirst(): Boolean {
        if (RootShell.isKnownRooted()) return false
        val st = rawState()
        return st == ContainerProbe.STATE_STANDARD || st == ContainerProbe.STATE_UNKNOWN
    }

    /**
     * 是否允许调用 Root 通道。
     *
     * 标准容器/尚未完成检测时绝不为了碰运气去请求 su；只有检测结论是
     * “需要 Root”（root_required / root_ready）或者用户此前已经明确授予过
     * Root（isKnownRooted，不会触发弹窗）时才允许。
     */
    fun rootFallbackAllowed(): Boolean {
        if (RootShell.isKnownRooted()) return true
        val st = rawState()
        return st == ContainerProbe.STATE_ROOT_REQUIRED ||
            st == ContainerProbe.STATE_ROOT_READY
    }

    fun isPermissionDenied(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return text.contains("Permission Denial", ignoreCase = true) ||
            text.contains("Permission denial", ignoreCase = true) ||
            text.contains("SecurityException", ignoreCase = true) ||
            text.contains("requires android.permission", ignoreCase = true) ||
            text.contains("permission denied", ignoreCase = true) ||
            text.contains("not permitted", ignoreCase = true) ||
            text.contains("Operation not permitted", ignoreCase = true)
    }

    /** 以当前应用身份执行 sh 脚本（不经过 su）。返回 null 表示启动/超时失败。 */
    fun execNoRoot(script: String, timeoutSec: Long = 10): String? {
        for (sh in arrayOf("/system/bin/sh", "sh")) {
            val out = run(arrayOf(sh, "-c", script), timeoutSec)
            if (out != null) return out
        }
        return null
    }

    /**
     * 只读查询：尽量走应用自身身份，权限不够时再回退 Root。
     *
     * @param fallbackOnEmpty 非 Root 返回空串时是否也用 Root 再试一次（dumpsys
     *        这类命令权限不足时个别 ROM 只返回空串，不打印 SecurityException）
     */
    fun execRead(
        script: String,
        timeoutSec: Long = 10,
        fallbackOnEmpty: Boolean = false
    ): String {
        val kind = when {
            script.contains("dumpsys activity") -> 1
            script.contains("am stack") -> 2
            else -> 0
        }
        val known = when (kind) {
            1 -> nonRootDumpsysOk
            2 -> nonRootAmOk
            else -> null
        }
        if (known != false) {
            val out = execNoRoot(script, timeoutSec)
            val denied = isPermissionDenied(out)
            val emptyBlocked = fallbackOnEmpty && out != null && out.isBlank()
            if (denied || emptyBlocked) {
                when (kind) {
                    1 -> nonRootDumpsysOk = false
                    2 -> nonRootAmOk = false
                }
                Log.i(TAG, "应用身份执行读命令被拒，后续改走可用通道：${firstLine(out)}")
            } else if (out != null) {
                when (kind) {
                    1 -> nonRootDumpsysOk = true
                    2 -> nonRootAmOk = true
                }
                return out
            }
        }
        if (rootFallbackAllowed()) {
            val root = RootShell.exec(script, timeoutSec)
            if (!isPermissionDenied(root)) return root.orEmpty()
        }
        return ""
    }

    /**
     * 写操作：标准容器优先非 Root，失败且此前已授权 Root 才兜底；非标准设备
     * 沿用 Root 优先（内部失败会自动降级普通 sh）。
     */
    fun execWrite(script: String, timeoutSec: Long = 15): String? {
        if (preferNoRootFirst()) {
            val out = execNoRoot(script, timeoutSec)
            if (out != null && !isPermissionDenied(out)) return out
            if (RootShell.isKnownRooted()) return RootShell.exec(script, timeoutSec)
            return out
        }
        return RootShell.exec(script, timeoutSec)
    }

    /**
     * 应用身份有没有 MANAGE_ACTIVITY_STACKS 能力（决定 am stack move-task 能不能
     * 脱离 Root 执行）。首次调用会做一次无副作用的探测：往不存在的 task/stack
     * 搬一下，权限不足会立刻抛 SecurityException；有权限时命令静默返回。
     */
    fun nonRootMoveSupported(): Boolean {
        nonRootMoveOk?.let { return it }
        synchronized(this) {
            nonRootMoveOk?.let { return it }
            val out = execNoRoot("am stack move-task 999999 999999 true 2>&1", 8)
            val ok = out != null && !isPermissionDenied(out)
            nonRootMoveOk = ok
            Log.i(TAG, "非Root搬栈能力=$ok ${firstLine(out)}")
            return ok
        }
    }

    fun markNonRootMoveFailed(out: String?) {
        if (isPermissionDenied(out)) nonRootMoveOk = false
    }

    /** 启动时后台预探测，避免第一次全屏/回容器切换撞上探测耗时 */
    fun warmUp(ctx: Context) {
        init(ctx)
        if (probeStarted) return
        synchronized(this) {
            if (probeStarted) return
            probeStarted = true
        }
        Thread {
            // 先探一次只读命令：标准/非标准 ROM 上提前知道应用身份能不能读栈表
            runCatching {
                val out = execNoRoot("dumpsys activity activities 2>/dev/null | head -1", 6)
                nonRootDumpsysOk = !out.isNullOrBlank() && !isPermissionDenied(out)
            }
            runCatching { nonRootMoveSupported() }
        }.apply { isDaemon = true; name = "pane-shell-probe" }.start()
    }

    /** 测试/重置用 */
    fun invalidate() {
        nonRootMoveOk = null
        nonRootDumpsysOk = null
        nonRootAmOk = null
        probeStarted = false
    }

    /**
     * 彻底停止某个应用：先用命令通道（标准容器非 Root 优先），失败时再用
     * 普通应用可用的 killBackgroundProcesses 做一次无害兜底。
     */
    fun forceStop(ctx: Context?, pkg: String): Boolean {
        if (!pkg.matches(Regex("^[A-Za-z0-9_.$]+$"))) return false
        ctx?.let { init(it) }
        val out = execWrite("am force-stop $pkg 2>&1", 8)
        val ok = out != null && !isPermissionDenied(out) &&
            !out.contains("Exception") && !out.contains("Error")
        if (ok) return true
        // 普通应用没有 FORCE_STOP_PACKAGES 时，退而求其次杀后台进程；
        // 它清不掉 task，但能解决多数“进程还活着占着窗口”的残留。
        val c = ctx ?: appCtx
        if (c != null) {
            runCatching {
                val am = c.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                am?.killBackgroundProcesses(pkg)
            }
        }
        return false
    }

    private fun firstLine(s: String?): String =
        s.orEmpty().lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty().take(140)

    private fun run(cmd: Array<String>, timeoutSec: Long): String? {
        val p = runCatching {
            ProcessBuilder(*cmd).redirectErrorStream(true).start()
        }.getOrNull() ?: return null
        runCatching { p.outputStream.close() }
        val future = ioPool.submit<String> {
            p.inputStream.bufferedReader().use { it.readText() }
        }
        val text = try {
            future.get(timeoutSec, TimeUnit.SECONDS)
        } catch (e: Exception) {
            runCatching { p.destroyForcibly() }
            future.cancel(true)
            return null
        }
        runCatching { p.waitFor(250, TimeUnit.MILLISECONDS) }
        runCatching { p.destroy() }
        return text
    }
}