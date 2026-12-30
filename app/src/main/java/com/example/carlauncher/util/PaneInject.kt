package com.example.carlauncher.util

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.carlauncher.data.Prefs
import java.io.File

/**
 * 容器屏补丁（PaneHook 模块）的安装与状态判定。
 *
 * 模块本体在 assets 里带一份，设置页点一下就能装；装完还得在 LSPosed 里启用并重启
 * zygote 才真正生效 —— 这两步没法替用户做，只能把状态说清楚、把按钮放到手边。
 *
 * 判"真生效"不看 LSPosed 的配置，看模块自己的心跳：它在 system_server 里挂完钩子
 * 会把 pid 写进 [ALIVE]，这里跟 `pidof system_server` 对一下。模块被停用、作用域
 * 没勾、刚更新过模块但没重启，这三种都会让 pid 对不上。
 */
object PaneInject {

    private const val TAG = "PaneInject"
    const val MODULE_PKG = "com.carlauncher.panehook"
    private const val ALIVE = "/data/system/carlauncher_pane_alive"
    private const val ASSET = "panehook.apk"
    private const val TMP_APK = "/data/local/tmp/panehook.apk"

    const val OFF = 0        // 设置里关着
    const val NO_MODULE = 1  // 开着，但模块没装
    const val STALE = 2      // 装了，但没生效（没启用 / 没勾系统框架 / 装了没重启）
    const val READY = 3      // 真生效

    private const val TTL = 15_000L
    @Volatile private var probeAt = 0L
    @Volatile private var probedInstalled = false
    @Volatile private var probedAlive = false

    private val main = Handler(Looper.getMainLooper())

    fun state(ctx: Context): Int {
        if (!runCatching { Prefs.isPaneInject(ctx) }.getOrDefault(false)) return OFF
        probe(ctx)
        return when {
            !probedInstalled -> NO_MODULE
            !probedAlive -> STALE
            else -> READY
        }
    }

    /** 装了模块没有（不看启用状态，那要看心跳） */
    fun moduleInstalled(ctx: Context): Boolean {
        probe(ctx)
        return probedInstalled
    }

    /** 让下一次 state() 重新探一遍，比如从 LSPosed 界面切回来时 */
    fun refresh() {
        probeAt = 0L
    }

    private fun probe(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - probeAt < TTL) return
        probeAt = now
        probedInstalled = runCatching {
            ctx.packageManager.getPackageInfo(MODULE_PKG, 0)
            true
        }.getOrDefault(false)
        probedAlive = probedInstalled && heartbeatMatches(ctx)
        Log.i(TAG, "模块在位=$probedInstalled 生效=$probedAlive")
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

    /** 把 assets 里的模块装上去。root 装包，回调在主线程。 */
    fun install(ctx: Context, onDone: (Boolean, String) -> Unit) {
        Thread {
            val dest = File(ctx.filesDir, ASSET)
            val bytes = runCatching { ctx.assets.open(ASSET).use { it.readBytes() } }.getOrNull()
            if (bytes == null) {
                post(onDone, false, "安装包没打进 APK")
                return@Thread
            }
            runCatching {
                if (!dest.exists() || dest.length() != bytes.size.toLong()) dest.writeBytes(bytes)
            }
            val r = RootShell.exec(
                "cp '${dest.absolutePath}' $TMP_APK && chmod 644 $TMP_APK && " +
                    "pm install -r -d $TMP_APK",
                120
            ).orEmpty()
            val ok = r.contains("Success")
            if (ok) {
                // 装补丁的人一定是想要容器：顺手把"应用容器"打开，省掉一步
                runCatching { Prefs.setContainerMode(ctx, true) }
                // 刚装的模块还没被 system_server 加载，旧的心跳文件是上一个版本的残影，
                // 不清掉会被误判成"已生效"（卸载/重装都不换 system_server 的 pid）
                RootShell.exec("rm -f $ALIVE", 4)
            }
            refresh()
            Log.i(TAG, "装模块：${r.trim().takeLast(160)}")
            post(
                onDone, ok,
                if (ok) "补丁模块已装好，下一步在 LSPosed 里启用"
                else r.trim().takeLast(120).ifBlank { "装包失败" }
            )
        }.apply { isDaemon = true; name = "pane-install" }.start()
    }

    /** 拉起 LSPosed 管理器：模块的启用开关在那儿 */
    fun openLsposed(ctx: Context): Boolean = runCatching {
        val i = Intent(Intent.ACTION_MAIN).apply {
            setClassName("org.lsposed.manager", "org.lsposed.manager.ui.activity.MainActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (ctx.packageManager.resolveActivity(i, 0) == null) return@runCatching false
        ctx.startActivity(i)
        true
    }.getOrDefault(false)

    /**
     * 重启 zygote 让模块挂上。
     *
     * 这条命令会连我们自己一起杀掉，所以另外甩一个游离的 shell 去等一会儿再把桌面
     * 拉回前台：`setsid` 让它脱离本进程，被 init 收养后不会被一起清掉。
     */
    fun restartZygote() {
        Thread {
            RootShell.exec(
                "setsid sh -c 'sleep 80; am start -a android.intent.action.MAIN " +
                    "-c android.intent.category.HOME' >/dev/null 2>&1 &",
                10
            )
            RootShell.exec("setprop ctl.restart zygote", 10)
        }.apply { isDaemon = true; name = "pane-zygote" }.start()
    }

    private fun post(cb: (Boolean, String) -> Unit, ok: Boolean, msg: String) {
        main.post { runCatching { cb(ok, msg) } }
    }
}
