package com.example.carlauncher.util

import android.app.Application
import android.content.Context
import android.util.Log
import java.io.File

/**
 * 关掉车机上用不着的预装应用。
 *
 * 为什么要在代码里做：这类改动是 `pm disable-user`，属于用户级开关，
 * 系统 OTA / 恢复出厂会把它还原。到时候不会有任何提示，那个应用又开始
 * 后台跑，只能靠人肉发现"怎么又占内存了"。所以让桌面每次开机自己检查一次。
 *
 * 目前只有一条：
 *   com.dofun.dofunweather.main —— 预装天气（/system/priv-app/DoFunWeather），
 *   内含 Google Mobile Ads，每 5 分钟写一次 SharedPreferences 失败再重试，
 *   后台定位被 appops 拒了仍反复调 getAllCellInfo。实测 PSS 31MB。
 *   我们的天气卡走 open-meteo，不依赖它。
 *
 * 要恢复某个应用，从这里去掉，再 `su 0 pm enable <包名>` 即可。
 */
object BloatControl {

    private const val TAG = "BloatControl"

    /** 上次检查的时间戳，避免主进程被反复拉起时每次都对 pm 发一次命令 */
    private const val MARK = "bloat_check"

    /** 两次检查的最小间隔：一次开机只跑一次，进程中途重启不重复跑 */
    private const val PERIOD_MS = 10 * 60 * 1000L

    private val DISABLE = listOf(
        "com.dofun.dofunweather.main"
    )

    /**
     * 主进程调用。延迟几秒再动，别跟首帧抢 CPU；
     * `pm` 是一次 app_process 启动，本身要几百毫秒，不能放在 onCreate 里同步做。
     */
    fun start(ctx: Context) {
        if (com.example.carlauncher.util.ProcessIdentity.guard) return
        val app = ctx.applicationContext
        // 默认不替用户改任何系统应用；只有设置页明确开启“停用预装天气”才执行
        if (!com.example.carlauncher.data.Prefs.deviceCleanupEnabled(app)) return
        Thread {
            runCatching {
                Thread.sleep(6000)
                val now = System.currentTimeMillis()
                if (now - lastAt(app) < PERIOD_MS) return@runCatching
                markAt(app, now)
                DISABLE.filter { DeviceProfile.isPackageInstalled(app, it) }
                    .forEach { disable(it) }
            }
        }.apply { isDaemon = true; name = "bloat-control" }.start()
    }

    /** 撤销本应用之前的停用操作，恢复厂商预装应用 */
    fun restore(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            runCatching {
                DISABLE.filter { DeviceProfile.isPackageInstalled(app, it) }
                    .forEach { pkg ->
                        RootShell.exec("pm enable $pkg", 12)
                        Log.i(TAG, "已恢复 $pkg")
                    }
            }
        }.apply { isDaemon = true; name = "bloat-restore" }.start()
    }

    private fun disable(pkg: String) {
        // 已经关了就不必再发命令：pm list packages -d 比再跑一次 disable 便宜，
        // 但两者都是一次进程启动，差别不大；这里只判一次，输出还能留证。
        val disabled = RootShell.exec("pm list packages -d | grep -F $pkg", 10)
            ?.contains(pkg) == true
        if (disabled) {
            Log.i(TAG, "$pkg 已是禁用状态")
            return
        }
        val out = RootShell.exec("pm disable-user --user 0 $pkg", 15)
        Log.i(TAG, "禁用 $pkg -> ${out?.trim()?.replace("\n", " ")}")
    }

    private fun lastAt(ctx: Context): Long = runCatching {
        File(ctx.filesDir, MARK).readText().trim().toLong()
    }.getOrDefault(0L)

    private fun markAt(ctx: Context, at: Long) {
        runCatching { File(ctx.filesDir, MARK).writeText(at.toString()) }
    }
}
