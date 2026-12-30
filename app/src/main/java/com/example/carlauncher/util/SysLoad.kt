package com.example.carlauncher.util

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * 顶栏上那三个负载读数：CPU / 内存 / GPU。
 *
 * 三者的取数方式不一样，也都不是"调一个 API 就完事"：
 *
 * - CPU 只能从 `/proc/stat` 的两帧差值算，单帧拿到的是开机以来的平均值，
 *   放在顶栏上永远动不了。所以第一次采样只建立基准，返回 -1。
 * - 内存走 `ActivityManager.MemoryInfo`，不用 `/proc/meminfo` —— 后者在
 *   Android 8 之后对普通应用只返回本进程视角的数字，画出来会低得离谱。
 * - GPU 用的是这颗展锐 Mali 的 debugfs 节点 `gpu_utilisation`，值是百分比整数。
 *   它权限是 444，理论上谁都能读，但 SELinux 有可能拦；拦了就退回 su 读一次，
 *   还读不到就把这一项标记成不可用，界面画 "—"，不再反复 fork 进程。
 *
 * 读不到就返回 -1，**绝不编一个数字出来**。顶栏是给人判断"现在是不是真的忙"
 * 用的，报个假的 50% 比空着更糟。
 */
object SysLoad {

    /** 三个值都是 0..100，-1 = 这一项读不到 */
    data class Sample(val cpu: Int, val mem: Int, val gpu: Int) {
        companion object {
            val EMPTY = Sample(-1, -1, -1)
        }
    }

    private const val GPU_NODE = "/sys/kernel/debug/mali0/gpu_utilisation"

    /** GPU 值缓存多久 */
    private const val GPU_TTL_MS = 4000L

    /** su 兜底的限速：成功拿到数后下一轮还能继续读，但不必每 4 秒 fork 一次 su */
    private const val GPU_ROOT_RETRY_MS = 10_000L

    /** 直读 debugfs 节点被 SELinux 拦下后，隔久一点再试，避免持续刷 AVC 日志 */
    private const val GPU_NODE_RETRY_MS = 300_000L

    /** /proc/stat 读失败（部分 ROM 的 SELinux 策略会拦）后降低重试频率 */
    private const val CPU_FAIL_BACKOFF_MS = 60_000L

    private var lastTotal = -1L
    private var lastIdle = -1L

    /** 上一次算出来的好值。两帧间隔太短（dTotal==0）时拿它顶上，不要报成"读不到" */
    private var lastPct = -1

    private var cpuFailAt = 0L
    private var gpuCachedAt = 0L
    private var gpuCached = -1
    private var gpuRootTriedAt = 0L
    private var gpuNodeFailedAt = 0L

    /**
     * 采一帧负载。
     *
     * [includeGpu] 为 false 时不碰 GPU 节点，也不触发 su 兜底 ——
     * 顶栏没开 GPU 读数时没必要承担这部分开销。
     */
    fun sample(ctx: Context, includeGpu: Boolean = true): Sample = Sample(
        cpu = cpuPercent(),
        mem = memPercent(ctx),
        gpu = if (includeGpu) gpuPercent() else -1
    )

    /**
     * 整机 CPU 占用 0..100。
     *
     * 第一栏 `cpu` 是全部核心的汇总，后面是 user/nice/system/idle/iowait/irq/softirq。
     * idle 要把 iowait 也算进去，否则一块正在写盘的盘会让 CPU 读数虚高 ——
     * 而车机上"卡"经常正是 IO 引起的那种。
     */
    @Synchronized
    fun cpuPercent(): Int {
        val now = System.currentTimeMillis()
        if (cpuFailAt != 0L && now - cpuFailAt < CPU_FAIL_BACKOFF_MS) return -1
        val parts = runCatching {
            File("/proc/stat").readLines()
                .firstOrNull { it.startsWith("cpu ") }
                ?.trim()
                ?.split(Regex("\\s+"))
        }.getOrNull()
        if (parts == null || parts.size < 5) {
            cpuFailAt = now
            lastTotal = -1L
            lastIdle = -1L
            return -1
        }
        cpuFailAt = 0L

        var total = 0L
        for (i in 1 until parts.size) total += parts[i].toLongOrNull() ?: 0L
        val idle = (parts[4].toLongOrNull() ?: 0L) + (parts.getOrNull(5)?.toLongOrNull() ?: 0L)

        val hadBase = lastTotal >= 0
        val dTotal = total - lastTotal
        val dIdle = idle - lastIdle
        lastTotal = total
        lastIdle = idle

        if (!hadBase) return -1
        // 两帧之间几乎没有走过时钟（同一个 tick 里被采了两次），算出来没有意义，
        // 这时候报"读不到"会让顶栏闪一下"—"，直接把上一次的好值给它
        if (dTotal <= 0) return lastPct
        return (((dTotal - dIdle).toDouble() / dTotal) * 100).toInt().coerceIn(0, 100)
            .also { lastPct = it }
    }

    /** 系统内存占用 0..100 */
    fun memPercent(ctx: Context): Int = runCatching {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        if (mi.totalMem <= 0L) {
            -1
        } else {
            (((mi.totalMem - mi.availMem).toDouble() / mi.totalMem) * 100)
                .toInt().coerceIn(0, 100)
        }
    }.getOrDefault(-1)

    /**
     * GPU 占用 0..100，读不到 -1。
     *
     * 这台车的 `gpu_utilisation` 权限是 444，但 SELinux 把普通应用挡在外面
     * （logcat 里能看到 `avc: denied { open } ... gpu_utilisation`），所以每次
     * 真正拿到数都得走 su。原来的写法是"su 失败一次就 30 秒不再试"，
     * 于是顶栏就是一会儿有数、一会儿"—"；现在改成：成功之后照样按 4 秒
     * 节流继续用 su 读，失败也不锁死那么久。
     */
    @Synchronized
    fun gpuPercent(): Int {
        val now = System.currentTimeMillis()
        if (gpuCached >= 0 && now - gpuCachedAt < GPU_TTL_MS) return gpuCached

        var v = -1
        // 直读被 SELinux 拦下后不要每轮都去碰节点：每次 open 都会在 logcat 留下一条 avc denied
        if (gpuNodeFailedAt == 0L || now - gpuNodeFailedAt >= GPU_NODE_RETRY_MS) {
            v = readGpuNode()
            if (v >= 0) gpuNodeFailedAt = 0L else gpuNodeFailedAt = now
        }
        // 不在后台轮询里主动触发 su；只有用户已在本进程确认过 root 才尝试提权读取
        if (v < 0 && RootShell.isKnownRooted() && now - gpuRootTriedAt >= GPU_ROOT_RETRY_MS) {
            gpuRootTriedAt = now
            v = readGpuByRoot()
        }
        if (v >= 0) {
            gpuCachedAt = now
            gpuCached = v
        }
        return v
    }

    /** 给设置页"立即刷新一次"用：清掉缓存，下次采样重新读 */
    fun invalidateGpu() {
        gpuCachedAt = 0L
        gpuCached = -1
        gpuRootTriedAt = 0L
        gpuNodeFailedAt = 0L
    }

    private fun readGpuNode(): Int = runCatching {
        File(GPU_NODE).readText().trim().toIntOrNull()?.coerceIn(0, 100) ?: -1
    }.getOrDefault(-1)

    private fun readGpuByRoot(): Int = runCatching {
        RootShell.exec("cat $GPU_NODE", 8)
            ?.trim()?.toIntOrNull()?.coerceIn(0, 100) ?: -1
    }.getOrDefault(-1)
}
