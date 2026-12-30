package com.example.carlauncher.theme

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import com.example.carlauncher.util.RootShell
import java.util.concurrent.Executors

/**
 * 把桌面当前的日间/夜间状态同步给整个 Android 系统。
 *
 * 车机上「谁是系统」其实就是桌面：用户看到的日夜是桌面在管，但系统自己的
 * `uiMode` 一直停在出厂状态，于是百度地图这类带「日夜跟随系统」开关的应用
 * 永远等不到那个信号 —— 桌面黑了，地图还是白的。
 *
 * 这里在桌面每次真正换板时把 `UiModeManager` / `cmd uimode night` 一起改掉，
 * 其它应用收到的就是标准的 Configuration.uiMode 变化，不用各自适配桌面。
 *
 * 权限：`MODIFY_DAY_NIGHT_MODE` 是 signature|privileged，普通安装拿不到。
 * 所以先试系统接口（以后装成系统应用就直接生效），失败再走 root 的
 * `cmd uimode`。两条都不通就安静放弃：桌面自己的配色不受影响，只是别的
 * 应用不会跟着变。
 */
object SystemDayNight {

    private const val SP = "car_theme"
    private const val K_APPLIED = "sys_night_applied"

    /** 串行执行：连点三档主题时只按最后一次的目标落地，不排队起一串 su */
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sys-day-night").apply { isDaemon = true }
    }

    /** 系统当前是不是夜间 */
    fun systemNight(ctx: Context): Boolean {
        val mode = ctx.applicationContext.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    /**
     * 请求系统切到 [night]。已经一致就什么都不做。
     *
     * 每次都拿系统真实状态比对（不是只比上次写过的值）：车机重启后系统会回到
     * 出厂日间，桌面却是夜间，只比缓存的话这一整晚都不会纠正。
     */
    fun sync(ctx: Context, night: Boolean) {
        val app = ctx.applicationContext
        if (systemNight(app) == night) {
            app.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .putBoolean(K_APPLIED, night).apply()
            return
        }
        worker.execute {
            if (systemNight(app) == night) return@execute
            if (apply(app, night)) {
                app.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                    .putBoolean(K_APPLIED, night).apply()
            }
        }
    }

    private fun apply(ctx: Context, night: Boolean): Boolean {
        // 1) 有权限的 ROM（系统应用/定制签名）直接走标准接口，不起 root
        runCatching {
            val um = ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            if (um != null) {
                um.setNightMode(
                    if (night) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO
                )
                if (systemNight(ctx) == night) return true
            }
        }
        // 2) 普通安装 + root：和 adb `cmd uimode night yes|no` 同一条路
        if (!RootShell.isRooted(ctx)) return false
        val cmd = if (night) "cmd uimode night yes" else "cmd uimode night no"
        val out = RootShell.exec(cmd, 12) ?: return false
        val bad = out.contains("Exception", true) ||
            out.contains("denied", true) ||
            out.contains("Unknown", true) ||
            out.contains("not found", true)
        return !bad
    }
}