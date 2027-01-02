package com.example.carlauncher.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.FileProvider
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.net.ApkVerify
import java.io.File

/** 内置模块只交给系统安装器。装好和实际生效分别检查。 */
object PaneInject {
    const val MODULE_PKG = "com.carlauncher.panehook"
    const val MANAGER = "org.lsposed.manager"
    private const val ALIVE = "/data/system/carlauncher_pane_alive"
    private const val ASSET = "panehook.apk"
    private const val CERT = "8d0b5ed793a22d93b067f2849ca294325beb83df2a1e1d83722c4e45ce66f7e2"
    private const val SHA = "c24963ccebd80ca810f4018e97dd4e1776ed66d4afcf7f59b7a86b66fa8504cc"

    const val OFF = 0
    const val NO_MODULE = 1
    const val STALE = 2
    const val READY = 3
    const val CONFLICT = 4
    const val DISABLED = 5

    @Volatile private var checkedAt = -1L
    @Volatile private var cached = NO_MODULE

    fun refresh() { checkedAt = -1L }

    fun state(ctx: Context): Int {
        if (!Prefs.isPaneInject(ctx) || !RootShell.isKnownRooted() || ContainerProbe.isStandard(ctx)) return OFF
        val last = checkedAt
        if (last >= 0 && SystemClock.elapsedRealtime() - last < 15_000) return cached
        // 同步导航入口不等待后台的模块检查。
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            if (checking.compareAndSet(false, true)) {
                val app = ctx.applicationContext
                kotlin.concurrent.thread(isDaemon = true, name = "pane-status") {
                    try { inspect(app) } finally { checking.set(false) }
                }
            }
            return STALE
        }
        return inspect(ctx)
    }

    private val checking = java.util.concurrent.atomic.AtomicBoolean()

    @Suppress("DEPRECATION")
    private fun flags() = PackageManager.GET_SIGNATURES or
        (if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0)

    @Suppress("DEPRECATION")
    private fun installed(ctx: Context): Int = try {
        val pi = ctx.packageManager.getPackageInfo(MODULE_PKG, flags())
        when {
            pi.packageName != MODULE_PKG || ApkVerify.currentSigner(pi) != CERT -> CONFLICT
            pi.applicationInfo?.enabled != true -> DISABLED
            else -> STALE
        }
    } catch (_: PackageManager.NameNotFoundException) { NO_MODULE }
      catch (_: Exception) { CONFLICT }

    /** 在后台读取。用户未授权时只看包记录，不调用 su。 */
    fun inspect(ctx: Context): Int {
        val module = installed(ctx)
        val result = if (module == STALE && Prefs.isPaneInject(ctx) && RootShell.isKnownRooted() &&
            !ContainerProbe.isStandard(ctx) && heartbeatMatches(ctx)) READY else module
        cached = result
        checkedAt = SystemClock.elapsedRealtime()
        return result
    }

    private fun heartbeatMatches(ctx: Context): Boolean = runCatching {
        val alive = RootShell.exec("cat $ALIVE", 4)
            ?.trim()?.lines()?.lastOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (alive.isEmpty()) return@runCatching false
        val sysPid = RootShell.exec("pidof system_server", 4)
            ?.trim()?.split(Regex("\\s+"))?.firstOrNull { it.isNotBlank() }.orEmpty()
        if (alive != sysPid) return@runCatching false
        // 心跳比模块本身还旧 ⇒ 模块是后来重装的，system_server 里跑的还是上一版
        val aliveAt = RootShell.exec("stat -c %Y $ALIVE", 4)
            ?.trim()?.toLongOrNull() ?: return@runCatching false
        val moduleAt = ctx.packageManager.getPackageInfo(MODULE_PKG, 0).lastUpdateTime / 1000
        aliveAt >= moduleAt
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    internal fun installer(ctx: Context): Intent {
        check(Build.VERSION.SDK_INT >= ContainerSetup.PATCH_MIN_SDK) { "补丁需要 Android 10 或更高版本" }
        check(installed(ctx) == NO_MODULE) { "安装状态已变化，请重新检查" }
        val bytes = ctx.assets.open(ASSET).use { it.readBytes() }
        check(ApkVerify.sha256(bytes) == SHA) { "补丁文件不完整，请更新山野桌面" }
        val file = File(ctx.cacheDir, ASSET)
        file.writeBytes(bytes)
        val meta = ctx.packageManager.getPackageArchiveInfo(file.path, flags())
        check(meta != null && meta.packageName == MODULE_PKG && meta.versionCode == 1 &&
            ApkVerify.currentSigner(meta) == CERT && meta.applicationInfo?.minSdkVersion == ContainerSetup.PATCH_MIN_SDK
        ) { "内置补丁验证失败，请重新安装官方桌面包" }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
        return Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, "application/vnd.android.package-archive")
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun openLsposed(ctx: Context): Boolean {
        val intent = runCatching { ctx.packageManager.getLaunchIntentForPackage(MANAGER) }.getOrNull()
            ?: Intent(Intent.ACTION_MAIN).setClassName(MANAGER, "$MANAGER.ui.activity.MainActivity")
        return runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
}
