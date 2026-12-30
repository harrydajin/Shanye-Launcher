package com.example.carlauncher.nav

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.example.carlauncher.util.RootShell
import java.io.File

/** 由导航后台任务串行调用。只读观察，不拉起地图、不请求授权、不记录行程。 */
internal class AmapHealth(ctx: Context) {
    private val activity = ctx.getSystemService(ActivityManager::class.java)
    private val power = ctx.getSystemService(PowerManager::class.java)
    private val record = File(ctx.noBackupFilesDir, "amap-memory.csv")
    private var nextSample = SystemClock.elapsedRealtime() + 25_000L
    private var pressure = MapPressure.NORMAL
    private var lastSample = -1L
    val interactive get() = power?.isInteractive == true

    fun conserve(elapsed: Long) = pressure >= MapPressure.REDUCE &&
        lastSample >= 0 && elapsed - lastSample in 0L..240_000L

    /** 只用已知包名。不能确定进程还在时退回被动接收，避免显式广播冷启动地图。 */
    private fun pid(pkg: String): Int? {
        if (pkg !in NavApp.AMAP_AUTO.pkgs) return null
        val live = runCatching {
            activity?.runningAppProcesses?.firstOrNull { it.processName == pkg }?.pid
        }.getOrNull()
        if (live != null && live > 0) return live
        if (!RootShell.isKnownRooted()) return null
        // Android 10 普通应用通常只能看到自己，此处只复用已获授权的通道。
        return RootShell.execFast("/system/bin/pidof $pkg", 800)
            ?.trim()?.substringBefore(' ')?.toIntOrNull()?.takeIf { it > 0 }
    }

    fun running(pkg: String) = pid(pkg) != null

    fun sample(pkg: String, elapsed: Long, sent: Long) {
        if (elapsed < nextSample || !interactive) return
        nextSample = elapsed + 180_000L
        val info = ActivityManager.MemoryInfo()
        activity?.getMemoryInfo(info) ?: return
        val id = pid(pkg)
        val map = if (id != null && RootShell.isKnownRooted()) {
            val text = RootShell.execFast("/system/bin/dumpsys meminfo $id", 1_800).orEmpty()
            AmapMemory.parse(text, pkg)?.takeIf { it.pid == id }
        } else null
        val low = info.lowMemory || info.availMem < maxOf(info.threshold, info.totalMem / 8)
        val previous = pressure
        pressure = MapPressure.classify(map?.totalKiB, low)
        lastSample = elapsed
        if (pressure >= MapPressure.WATCH) nextSample = elapsed + 60_000L
        val line = listOf(System.currentTimeMillis(), elapsed, id ?: "", map?.totalKiB ?: "",
            map?.swapKiB ?: "", info.availMem / 1024, pressure, sent).joinToString(",")
        if (pressure != previous || pressure >= MapPressure.HIGH) {
            Log.i("AmapHealth", "pressure=$pressure totalKiB=${map?.totalKiB} availKiB=${info.availMem / 1024}")
        }
        // 两个 128 KiB 文件滚动。设备上没有进程读取权限时留空，不将未知当作 0。
        if (record.length() >= 128 * 1024) {
            if (!record.renameTo(File(record.parentFile, "amap-memory.prev.csv"))) return
        }
        if (record.length() == 0L)
            record.writeText("timeMs,elapsedMs,pid,totalKiB,swapKiB,availableKiB,pressure,queries\n")
        record.appendText(line + "\n")
    }
}
