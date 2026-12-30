package com.example.carlauncher.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import com.example.carlauncher.util.RootShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 桌面守护（跑在 `:guard` 独立进程里）。
 *
 * 为什么需要它：这台车机的 vold 在卸载公共卷（拔 U 盘）前，会对"还开着卷上
 * 文件的进程"发 SIGTERM。我们正播着盘里的歌，主进程就正好是那个进程 ——
 * 实测日志：
 *
 * ```
 * Zygote: Process 31361 exited due to signal 15 (Terminated)
 * VirtualDisplayAdapter: Virtual display device released because application token died
 * ActivityManager: Process com.example.carlauncher (pid 31361) has died: fore TOP
 * ```
 *
 * 主进程一死，HOME 就空了，容器虚拟屏跟着销毁，虚拟屏里的高德被系统搬回主屏
 * 并顶到前台 —— 用户看到的就是"拔个 U 盘，怎么跳成全屏高德"。
 *
 * 源头那一半在 [com.example.carlauncher.data.UsbStorage.watch]（收到 EJECT
 * 立刻让播放器松手），但广播和 vold 卸载是赛跑，抢不过的时候需要有人收场：
 * 这个进程不碰 U 盘，SIGTERM 点不到它，它每两秒看一次主进程还在不在，不在就
 * 用 root 把桌面 `am start` 回来。
 *
 * 只在"主进程真的没了"时才动手 —— 用户自己把容器应用放成全屏、或者切去别的
 * 应用时，主进程活着，这里什么都不做。
 */
class LauncherGuardService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "守护进程启动（pid=${android.os.Process.myPid()}）")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 主动重启：换 UI 主题时主进程会在落完偏好后自杀，这里提前接住请求，
        // 等新进程死透再把它拉回来。不等心跳 8 秒超时，否则主题切换会黑屏很久。
        if (intent?.action == ACTION_RESTART_UI) {
            val waitMs = intent.getLongExtra(EXTRA_RESTART_DELAY, 450L).coerceIn(0L, 5000L)
            scope.launch {
                delay(waitMs)
                recover(force = true)
            }
        }
        if (job == null) job = scope.launch { loop() }
        // 被系统回收后自己回来继续看着
        return START_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        job = null
        super.onDestroy()
    }

    private suspend fun loop() {
        val startAt = System.currentTimeMillis()
        var warned = false
        while (true) {
            // 4 秒一次：这个进程唯一的活是看主进程心跳有没有停，
            // 原来 2 秒纯属浪费唤醒。真挂了晚拉 2 秒没人看得出来。
            delay(4000)
            val now = System.currentTimeMillis()
            val beat = com.example.carlauncher.util.Heartbeat.read(this)
            if (beat == 0L) {
                // 还没有心跳文件：可能是刚装好、主进程还没起来，给 10 秒宽限
                if (!warned && now - startAt > 10_000) {
                    warned = true
                    Log.i(TAG, "还没收到主进程心跳（心跳文件空），继续等")
                }
                continue
            }
            if (now - beat > com.example.carlauncher.util.Heartbeat.TIMEOUT_MS) {
                if (!com.example.carlauncher.util.DeviceProfile.isDefaultHome(this)) {
                    // 本应用不是系统默认桌面时，不替用户把界面强行拉回前台
                    com.example.carlauncher.util.Heartbeat.write(this, now)
                    continue
                }
                Log.w(TAG, "主进程心跳停了 ${(now - beat) / 1000}s，把桌面拉回来")
                recover()
                // 重置心跳，给新起来的进程留出打点时间，避免连续拉
                com.example.carlauncher.util.Heartbeat.write(this, System.currentTimeMillis())
            }
        }
    }

    /**
     * 用 root 把桌面拉回前台。桌面是 HOME，它死了系统不会自己补一个。
     *
     * 只 `am start` 不够：容器（虚拟屏）里那个应用可能在主屏的全屏 stack 上，
     * 主进程一死它的窗口还在，新起来的桌面会被压在下面（实测前台仍是高德）。
     * 所以起来之后再按一次 HOME —— 系统会把 HOME 任务置前，容器应用留后台。
     */
    private fun recover(force: Boolean = false) {
        if (!force && !com.example.carlauncher.util.DeviceProfile.isDefaultHome(this)) return
        val component = android.content.ComponentName(this, com.example.carlauncher.MainActivity::class.java)
            .flattenToString()
        val started = if (RootShell.isKnownRooted()) runCatching {
            RootShell.exec(
                "am start -n $component " +
                    "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER",
                8
            ) != null
        }.getOrDefault(false) else false
        if (!started) {
            // 无 root 或尚未授权时退化为普通 startActivity，不主动弹 su
            runCatching {
                startActivity(
                    Intent(this, com.example.carlauncher.MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        if (RootShell.isKnownRooted()) {
            runCatching {
                Thread.sleep(1200)
                RootShell.exec("input keyevent 3", 6)
            }
        }
    }

    companion object {
        private const val TAG = "LauncherGuard"
        private const val ACTION_RESTART_UI = "com.example.carlauncher.action.RESTART_UI"
        private const val EXTRA_RESTART_DELAY = "delay_ms"

        fun start(ctx: android.content.Context) {
            // 只在主进程发起：守进进程里再调一次没有意义
            if (com.example.carlauncher.util.ProcessIdentity.guard) return
            runCatching {
                ctx.applicationContext.startService(Intent(ctx, LauncherGuardService::class.java))
            }
        }

        fun requestRestart(ctx: Context, delayMs: Long = 450L) {
            runCatching {
                ctx.applicationContext.startService(
                    Intent(ctx.applicationContext, LauncherGuardService::class.java).apply {
                        action = ACTION_RESTART_UI
                        putExtra(EXTRA_RESTART_DELAY, delayMs)
                    }
                )
            }
        }
    }
}
