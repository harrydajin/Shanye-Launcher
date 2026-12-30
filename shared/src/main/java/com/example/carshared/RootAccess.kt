package com.example.carshared

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.widget.Toast
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 各 APK 共用的 Root 权限申请与命令执行入口。
 *
 * 需要 Root 的功能不要自己去拼 `su`：统一走这里，第一次申请时会触发系统
 * Root 管理器（Magisk / SuperSU / KernelSU 等）的授权框，并等待用户点允许。
 *
 * 约定：
 *   - [request] 是唯一会主动弹授权框的入口，调用方必须放在后台线程；
 *   - [exec] 用于已授权后的常规命令，兼容 `su -c` 与 `su 0 sh -c` 两种语法；
 *   - 授权被拒或超时后不要立刻换别的 su 路径重试，否则会连续弹多个授权框。
 */
object RootAccess {

    data class Result(val granted: Boolean, val message: String? = null)

    data class ExecResult(
        val code: Int,
        val output: String,
        val timedOut: Boolean = false
    ) {
        val ok: Boolean get() = code == 0 && !timedOut
    }

    private val FALLBACK_BINARIES = listOf(
        "/system/xbin/su",
        "/system/bin/su",
        "/sbin/su",
        "/su/bin/su",
        "/debug_ramdisk/su",
        "/data/adb/magisk/su"
    )

    @Volatile
    private var knownBinary: String? = null

    private fun candidates(): List<String> {
        val list = ArrayList<String>()
        knownBinary?.let { list += it }
        list += "su"
        for (path in FALLBACK_BINARIES) {
            if (File(path).canExecute()) list += path
        }
        return list.distinct()
    }

    /**
     * 主动申请 Root 权限。
     *
     * 第一次调用时 `su` 会触发 Root 管理器的授权弹窗，所以超时给得比较长
     * （默认 45 秒），确保用户有时间在屏幕上点「允许」。
     */
    fun request(timeoutSec: Long = 45): Result {
        val r = exec("id", timeoutSec)
        val granted = r.ok && r.output.contains("uid=0")
        if (granted) return Result(true)
        val msg = when {
            r.code == NO_SU_CODE || r.output.contains("No such file", ignoreCase = true) ->
                "未找到可用的 su，请先安装并启用 Root 管理器"
            r.timedOut ->
                "等待 Root 授权超时，请在弹窗中点「允许」后重试"
            r.output.contains("rejected", ignoreCase = true) ||
                r.output.contains("denied", ignoreCase = true) ||
                r.output.contains("not allowed", ignoreCase = true) ->
                "Root 授权被拒绝，请在 Root 管理器中允许本应用后重试"
            else -> "未获得 Root 权限，请在 Root 管理器中允许本应用后重试"
        }
        return Result(false, msg)
    }

    /**
     * 以 root 执行一段命令。
     *
     * 优先 `su -c`，遇到 toybox 等只认 `su 0 sh -c` 的 su 时自动换第二种语法；
     * 一旦某个 su 真正执行了（不是语法错误/不存在），就立刻返回它的结果，
     * 不继续遍历其它候选，避免重复弹授权框。
     */
    fun exec(command: String, timeoutSec: Long = 8): ExecResult {
        var sawSyntaxError = false
        for (bin in candidates()) {
            if (bin != "su" && !File(bin).canExecute()) continue
            val first = run(arrayOf(bin, "-c", command), timeoutSec)
            if (first != null && !looksLikeSyntaxError(first.output)) {
                if (looksLikeSuccess(first)) knownBinary = bin
                return first
            }
            if (first != null) sawSyntaxError = true

            val second = run(
                arrayOf(bin, "0", "/system/bin/sh", "-c", command),
                timeoutSec
            )
            if (second != null && !looksLikeSyntaxError(second.output)) {
                if (looksLikeSuccess(second)) knownBinary = bin
                return second
            }
            if (second != null) sawSyntaxError = true
        }
        val msg = if (sawSyntaxError) "su 语法不兼容，无法执行命令" else "su 不可用"
        return ExecResult(NO_SU_CODE, msg)
    }

    /** 请求可能不弹出界面？这里统一由调用方决定，本方法只执行一次 `id`。 */
    fun check(timeoutSec: Long = 6): ExecResult = exec("id", timeoutSec)

    private fun looksLikeSuccess(r: ExecResult): Boolean =
        r.ok || r.output.contains("uid=0")

    private fun looksLikeSyntaxError(s: String): Boolean =
        s.contains("invalid uid/gid") ||
            s.contains("invalid option") ||
            s.contains("unknown option") ||
            s.contains("Usage: su")

    private fun run(cmd: Array<String>, timeoutSec: Long): ExecResult? {
        val p = runCatching {
            ProcessBuilder(*cmd)
                .redirectErrorStream(true)
                .start()
        }.getOrNull() ?: return null
        runCatching { p.outputStream.close() }

        val buf = StringBuilder()
        val reader = Thread {
            runCatching {
                p.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (buf.length < 8192) buf.appendLine(line)
                    }
                }
            }
        }.apply {
            isDaemon = true
            name = "root-access-read"
            start()
        }

        val finished = runCatching {
            p.waitFor(timeoutSec, TimeUnit.SECONDS)
        }.getOrDefault(false)
        if (!finished) {
            runCatching { p.destroy() }
            runCatching { p.waitFor(150, TimeUnit.MILLISECONDS) }
            runCatching { p.destroyForcibly() }
            reader.join(200)
            return ExecResult(-1, buf.toString(), timedOut = true)
        }
        reader.join(400)
        val code = runCatching { p.exitValue() }.getOrDefault(-1)
        return ExecResult(code, buf.toString())
    }

    const val NO_SU_CODE = -2

    @Volatile
    private var awaitingManualGrantReturn = false

    /** 标记用户已经去 Magisk 手动授权，回到本应用 onResume 时自动复检。 */
    fun markAwaitingManualGrant() {
        awaitingManualGrantReturn = true
    }

    fun consumeAwaitingManualGrantReturn(): Boolean {
        if (!awaitingManualGrantReturn) return false
        awaitingManualGrantReturn = false
        return true
    }

    /**
     * 部分车机的 Magisk 版本不会弹系统授权框，陌生 UID 的 su 会被直接拒绝，
     * 必须在 Magisk App 的「超级用户」页点 + 手动添加本应用。
     * Magisk 31.x 的 MainActivity 支持 `section=superuser` 直接落到超级用户页。
     */
    fun openManagerSuperuser(ctx: Context): Boolean {
        val pm = ctx.packageManager
        val magiskPackages = listOf(
            "com.topjohnwu.magisk",
            "com.topjohnwu.magisk.debug",
            "io.github.huskydg.magisk"
        )
        for (pkg in magiskPackages) {
            val intent = if (pkg == "com.topjohnwu.magisk" || pkg == "com.topjohnwu.magisk.debug") {
                Intent().apply {
                    component = ComponentName(pkg, "com.topjohnwu.magisk.ui.MainActivity")
                    putExtra("section", "superuser")
                }
            } else {
                pm.getLaunchIntentForPackage(pkg) ?: continue
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching {
                    ctx.startActivity(intent)
                    true
                }.getOrDefault(false)
            ) return true
        }
        for (pkg in listOf("eu.chainfire.supersu", "com.kingroot.kinguser")) {
            val intent = pm.getLaunchIntentForPackage(pkg) ?: continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching {
                    ctx.startActivity(intent)
                    true
                }.getOrDefault(false)
            ) return true
        }
        return false
    }

    /** 设备上是否装了 Magisk / 常见 Root 管理器。只查包，不触发 su。 */
    fun hasRootManager(ctx: Context): Boolean {
        val pm = ctx.packageManager
        val packages = listOf(
            "com.topjohnwu.magisk",
            "com.topjohnwu.magisk.debug",
            "io.github.huskydg.magisk",
            "eu.chainfire.supersu",
            "com.kingroot.kinguser"
        )
        return packages.any { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0); true }.getOrDefault(false)
        }
    }

    /**
     * 授权失败时给出明确的人工授权路径，并可直接打开 Magisk 的超级用户页。
     * 在 Root 管理器能直接弹框的机型上不会走到这里；车机这种不弹框的机型走这里。
     * 如果设备既没有 Root 也没有装任何 Root 管理器，则给出最终兜底说明：
     * 应用保持无 Root 正常运行，涉及 Root 的增强功能不可用，不再反复尝试 su。
     */
    fun showManualGrantGuide(
        ctx: Context,
        appLabel: String,
        detail: String? = null,
        onDismissed: (() -> Unit)? = null
    ) {
        val activity = findActivity(ctx)
        val hasManager = hasRootManager(ctx)
        if (activity == null) {
            val hint = if (hasManager) {
                "请在 Magisk → 超级用户中勾选「$appLabel」(${ctx.packageName})"
            } else {
                "未检测到 Magisk 或其他 Root 管理器，无法申请 Root；本应用会以无 Root 状态继续运行"
            }
            runCatching {
                Toast.makeText(ctx.applicationContext, hint, Toast.LENGTH_LONG).show()
            }
            onDismissed?.invoke()
            return
        }
        val title: String
        val message: String
        val positiveText: String
        if (hasManager) {
            title = "需要从 Magisk 授权 Root"
            positiveText = "打开 Magisk"
            message = buildString {
                if (!detail.isNullOrBlank()) {
                    append(detail.trimEnd('。', ' ')).append("。\n\n")
                }
                append("本机的 Root 权限需要在 Magisk 中手动授予：\n")
                append("1. 点「打开 Magisk」进入「超级用户」页\n")
                append("2. 点左上角「+」打开应用列表，勾选「$appLabel」；若已在列表里直接勾选\n")
                append("3. 返回本应用自动复检\n\n")
                append("应用包名：${ctx.packageName}\n")
                append("如果打开后不是超级用户相关页面，请点左侧「超级用户」。")
            }
        } else {
            title = "当前设备没有可用 Root"
            positiveText = "知道了"
            message = buildString {
                if (!detail.isNullOrBlank()) {
                    append(detail.trimEnd('。', ' ')).append("。\n\n")
                }
                append("未检测到 Magisk 或其他 Root 管理器，无法在本机完成 Root 授权申请。\n\n")
                append("本应用会保持无 Root 状态继续运行：\n")
                append("• 涉及 Root 的增强功能（如容器、系统小部件、系统语音管理等）不可用\n")
                append("• 其他普通功能不受影响，也不会再反复尝试 su\n\n")
                append("如果以后需要这些功能，请先安装/刷入 Magisk，在「超级用户」页勾选「$appLabel」（${ctx.packageName}），再回到本应用点击「重新检测」。")
            }
        }
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            val builder = AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setOnDismissListener { onDismissed?.invoke() }
            if (hasManager) {
                builder
                    .setPositiveButton(positiveText) { _, _ ->
                        if (openManagerSuperuser(activity)) {
                            markAwaitingManualGrant()
                        } else {
                            Toast.makeText(
                                activity,
                                "未能打开 Root 管理器，请手动打开 Magisk → 超级用户勾选本应用",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    .setNegativeButton("取消", null)
            } else {
                builder.setPositiveButton(positiveText, null)
            }
            builder.show()
        }
    }

    private fun findActivity(ctx: Context): Activity? {
        var c: Context? = ctx
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return c as? Activity
    }
}