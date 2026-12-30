package com.example.carlauncher.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import com.example.carlauncher.MainActivity
import com.example.carlauncher.data.Prefs
import java.util.concurrent.Executors

/**
 * 默认桌面控制器。
 *
 * 车机桌面被安装/系统升级后，默认 HOME 可能又落回原厂桌面：系统不会主动把
 * 第三方桌面提成 HOME，BOOT_COMPLETED 里只拉起本应用的广播接收器，界面始终
 * 不会出现。这里在开机广播时用 root 把本应用设回默认 HOME 并拉到前台。
 *
 * 如果用户在本应用设置里明确选过别的桌面，尊重选择，不自动覆盖。
 */
object HomeController {

    private const val TAG = "HomeControl"
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "default-home").apply { isDaemon = true }
    }

    fun currentHomePkg(ctx: Context): String = runCatching {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        ctx.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName.orEmpty()
    }.getOrDefault("")

    fun isSelfHome(ctx: Context): Boolean = currentHomePkg(ctx) == ctx.packageName

    /** 用户从本应用跳到系统「默认桌面」设置前调用，记录待同步标记 */
    fun noteHomeSettingsOpened(ctx: Context) {
        Prefs.setHomeSettingsPending(ctx.applicationContext, true)
    }

    /**
     * 把用户在系统默认应用设置里的选择同步成自己的偏好。
     * 只有在用户从设置页点开系统桌面设置后才生效，避免把系统 OTA 重置误当成用户选择。
     * @return 同步到的其他桌面包名；没有变化/未固定时返回 null
     */
    fun syncUserChoiceFromSystem(ctx: Context): String? {
        val app = ctx.applicationContext
        if (!Prefs.homeSettingsPending(app)) return null
        val home = currentHomePkg(app)
        if (home.isBlank()) return null
        Prefs.setHomeSettingsPending(app, false)
        if (home == app.packageName) {
            // 用户在系统设置里仍然选了本桌面：清掉旧的其他桌面偏好，允许后续自动恢复
            if (Prefs.homeUserPin(app).isNotBlank()) Prefs.setHomeUserPin(app, "")
            return null
        }
        Prefs.setHomeUserPin(app, home)
        Log.i(TAG, "已同步系统默认桌面选择：$home")
        return home
    }

    internal fun shouldSkipAutoRestore(pinnedPkg: String, selfPkg: String): Boolean =
        pinnedPkg.isNotBlank() && pinnedPkg != selfPkg

    /** 必须在后台线程调用：会通过 root 执行系统命令并等待结果 */
    fun ensureDefaultHomeBlocking(ctx: Context, reason: String): Boolean {
        val app = ctx.applicationContext
        // 先同步用户刚才在系统设置里的明确选择，再决定要不要自动恢复
        syncUserChoiceFromSystem(app)
        if (isSelfHome(app)) return true
        val pinned = Prefs.homeUserPin(app)
        if (shouldSkipAutoRestore(pinned, app.packageName)) {
            Log.i(TAG, "[$reason] 用户已固定默认桌面 $pinned，跳过自动切换")
            return false
        }
        val component = ComponentName(app, MainActivity::class.java).flattenToString()
        val out = RootShell.exec("cmd package set-home-activity $component", 12).orEmpty()
        Log.i(TAG, "[$reason] set-home-activity 返回：${out.trim().take(120)}")
        var ok = false
        // PackageManager 的默认桌面解析可能稍晚于命令返回，轮询一下再判断
        for (i in 0 until 12) {
            if (isSelfHome(app)) {
                ok = true
                break
            }
            Thread.sleep(150L)
        }
        if (!ok && out.contains("Success", ignoreCase = true)) {
            ok = true
        }
        if (ok) {
            // 默认桌面切换后还要把桌面拉到前台，否则眼前仍是原厂桌面/全屏音乐
            RootShell.exec(
                "am start -n $component -a android.intent.action.MAIN -c android.intent.category.LAUNCHER",
                8
            )
            Thread.sleep(500L)
            RootShell.exec("input keyevent 3", 6)
            Log.i(TAG, "[$reason] 已切回默认桌面并拉到前台")
        } else {
            Log.w(TAG, "[$reason] 未能设为默认桌面（root 不可用或系统拒绝）")
        }
        return ok
    }

    fun ensureDefaultHomeAsync(ctx: Context, reason: String) {
        val app = ctx.applicationContext
        executor.execute {
            runCatching { ensureDefaultHomeBlocking(app, reason) }
                .onFailure { Log.w(TAG, "[$reason] 默认桌面检查失败", it) }
        }
    }
}