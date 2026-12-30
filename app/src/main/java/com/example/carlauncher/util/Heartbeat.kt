package com.example.carlauncher.util

import android.app.Application
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * 主进程心跳。
 *
 * 守护进程（`:guard`）要判断"主进程还在不在"，用 `getRunningAppProcesses()`
 * 在这台车机上不可靠：主进程被 SIGKILL 之后，系统里还留着一个
 * `<pre-forked-com.example.carlauncher>` 的预 fork 进程，`pidof` 也会命中它，
 * 看上去"还活着"，于是守护永远不动手（实测就是这么卡住的）。
 *
 * 改成最笨也最准的办法：主进程每 2 秒往私有目录写一次时间戳，守护读它，
 * 超过 8 秒没更新就认为主进程死了。同 app 的两个进程共用 `filesDir`，
 * 不需要任何跨进程通信。
 */
object Heartbeat {

    private const val FILE = "main_beat"
    private const val TAG = "Heartbeat"

    /** 多久写一次 */
    private const val BEAT_MS = 2000L

    /** 超过这个时间没更新就算死 */
    const val TIMEOUT_MS = 8000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 主进程调用：开始打点。守护进程不写，免得自己给自己续命 */
    fun start(ctx: Context) {
        if (com.example.carlauncher.util.ProcessIdentity.guard) return
        val app = ctx.applicationContext
        scope.launch {
            while (true) {
                write(app)
                delay(BEAT_MS)
            }
        }
        Log.i(TAG, "心跳开始")
    }

    fun write(ctx: Context, at: Long = System.currentTimeMillis()) {
        runCatching { File(ctx.filesDir, FILE).writeText(at.toString()) }
    }

    fun read(ctx: Context): Long = runCatching {
        File(ctx.filesDir, FILE).readText().trim().toLong()
    }.getOrDefault(0L)

    // ---------------- 前台标记 ----------------
    //
    // 光有"进程心跳"不够：这台机器上主进程被 SIGKILL 之后，系统会在一秒内把
    // NavNotificationListener 重新拉起来 —— 进程又活了、心跳又跳了，守护进程
    // 于是认为"没事"，可桌面的 Activity 根本没起来，用户还停在高德那一屏上。
    //
    // 所以再记一个"桌面在不在前台"：onResume 写 R，onPause 写 P。进程下次启动时
    // 如果读到 R，说明上次是"前台状态下被杀死"的，那就自己把界面拉回来。

    private const val FILE_UI = "ui_fore"

    fun markUi(ctx: Context, foreground: Boolean) {
        runCatching { File(ctx.filesDir, FILE_UI).writeText(if (foreground) "R" else "P") }
    }

    /** 上次退出时桌面是不是在前台 */
    fun uiWasForeground(ctx: Context): Boolean = runCatching {
        File(ctx.filesDir, FILE_UI).readText().trim() == "R"
    }.getOrDefault(false)
}
