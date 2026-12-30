package com.example.carlauncher.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.example.carshared.RootAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.TimeUnit

/**
 * root 命令执行器。
 *
 * 分屏这件事普通应用做不了：AMS 只认携带 MANAGE_ACTIVITY_STACKS 的调用方，
 * 也就是系统自己。车机上拿到 root 之后就能借用 shell 身份走 `am`，
 * 这条路在 Android 10 上实测是通的（windowingMode 会被正常接受）。
 *
 * su 的路径各家 ROM 不一样（Magisk 在 /debug_ramdisk 或 /sbin，老机型在
 * /system/xbin），所以挨个试，第一个能跑通就缓存下来。
 */
object RootShell {

    private val SU_CANDIDATES = listOf(
        "su",
        "/system/xbin/su",
        "/system/bin/su",
        "/sbin/su",
        "/su/bin/su",
        "/debug_ramdisk/su",
        "/data/adb/magisk/su"
    )

    @Volatile
    private var rootedCache: Boolean? = null

    @Volatile
    private var rootedCheckedAt = 0L

    /**
     * 刚确认过"拿不到 root"的时刻。冷却期内不再挨个 fork su 等超时。
     *
     * 这是卡死的止血带：没授权的机器上（比如 TS10 原厂系统、或者 Magisk
     * 里没给桌面放行），一次 exec 要依次试 7 个 su 路径 × 2 种语法，每条都
     * 等到超时。后台线程会被这些僵尸进程占满，界面表现为"整个桌面卡死、
     * 只能重启"。有了冷却，第一次探完就收手，后面一律走应用自己的身份。
     */
    @Volatile
    private var deniedUntil = 0L

    /** 已经证明可用的那条 su，后续所有 exec 先走它 */
    @Volatile
    private var fastSu: String? = null

    private val _stateVersion = MutableStateFlow(0L)
    val stateVersion: StateFlow<Long> = _stateVersion

    private fun bumpVersion() {
        _stateVersion.value = _stateVersion.value + 1
    }

    /** 已探测或已申请得到的状态；从未探测过返回 null，不触发 su。 */
    fun knownRootState(): Boolean? = rootedCache

    /**
     * 是否拿到了 root。
     *
     * 结果要缓存，**包括 false**。以前只在成功时缓存，没授权的情况下
     * 每点一次应用图标都要 fork 一次 su 等超时（最长 20 秒），车机上表现
     * 为"点哪个应用都没反应"。false 只缓存 30 秒，用户去授权完很快能生效。
     */
    fun isRooted(ctx: Context): Boolean {
        rootedCache?.let {
            if (it || System.currentTimeMillis() - rootedCheckedAt < 30_000L) return it
        }
        // 冷却期内不再探：结果一定是 false，探一次要多等好几秒
        if (System.currentTimeMillis() < deniedUntil) return false
        // 4 秒足够：su 要么立刻放行，要么立刻拒绝；真弹授权框也就等这么久。
        // 以前给 20 秒，没授权的机器上点一下应用就先卡 20 秒。
        val ok = exec("id", 4)?.contains("uid=0") == true
        rootedCache = ok
        rootedCheckedAt = System.currentTimeMillis()
        if (!ok) deniedUntil = System.currentTimeMillis() + 60_000
        return ok
    }

    /**
     * 主动申请 root。Magisk 第一次会给这个包弹授权框，
     * 得留够时间让用户去屏幕上点"允许"，所以超时给得很长。
     */
    @Volatile
    var lastGrantError: String? = null
        private set

    fun grant(timeoutSec: Long = 45): Boolean {
        val res = RootAccess.request(timeoutSec)
        lastGrantError = res.message
        rootedCheckedAt = System.currentTimeMillis()
        if (res.granted) {
            rootedCache = true
            // 之前探测失败留下的冷却期要清掉，否则刚授权完的 60 秒内
            // exec() 还会绕过 su 走普通权限。
            deniedUntil = 0L
        } else {
            rootedCache = false
            // 没授权时别让后台轮询继续每十几秒去 fork su
            deniedUntil = System.currentTimeMillis() + 60_000L
        }
        bumpVersion()
        return res.granted
    }

    /**
     * 用户去了 Magisk 手动授权并回到桌面后调用：复检一次并通知界面。
     * 不再次弹出导引框，避免用户在 Magisk 里还没点完就被反复打扰。
     */
    fun verifyAfterManualGrant(
        ctx: Context,
        timeoutSec: Long = 10,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        val app = ctx.applicationContext
        Thread({
            // 手动授权过的话 su 会立即返回；没有授权时 Magisk 也会很快拒绝
            val ok = grant(timeoutSec)
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    Toast.makeText(
                        app,
                        if (ok) "已获得 Root 权限" else "尚未在 Magisk 中授权本应用",
                        Toast.LENGTH_LONG
                    ).show()
                }
                onResult?.invoke(ok)
            }
        }, "root-verify").apply { isDaemon = true }.start()
    }

    /**
     * 需要 root 的功能入口统一走这一句：
     * 没 root 就在主线程提示并主动发起授权申请，调用方直接 return，别往下跑。
     *
     * 不先做短超时的 isRooted() 探测（那会在未授权时弹出一个很快超时的框）；
     * 直接走 [requestRootAsync]，已授权时 su 会立即返回，不会打扰用户。
     */
    fun requireRoot(ctx: Context, feature: String = ""): Boolean {
        if (isKnownRooted()) return true
        requestRootAsync(ctx, feature)
        return false
    }

    /**
     * 后台主动申请 root 权限，完成后回调结果（主线程）。
     * 页面需要“点一下授权，授权成功后自动继续”时直接用这个。
     */
    fun requestRootAsync(
        ctx: Context,
        feature: String = "",
        timeoutSec: Long = 45,
        onGuideDismissed: (() -> Unit)? = null,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        val app = ctx.applicationContext
        val prefix = if (feature.isBlank()) "该功能需要 Root 权限" else "「$feature」需要 Root 权限"
        runCatching {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    app,
                    "$prefix，正在申请 Root 权限…",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        Thread({
            reset()
            val ok = grant(timeoutSec)
            Handler(Looper.getMainLooper()).post {
                if (ok) {
                    runCatching {
                        Toast.makeText(app, "已获得 Root 权限", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    RootAccess.showManualGrantGuide(
                        ctx,
                        appLabel = "山野桌面",
                        detail = lastGrantError,
                        onDismissed = onGuideDismissed
                    )
                }
                onResult?.invoke(ok)
            }
        }, "root-request").apply { isDaemon = true }.start()
    }

    /**
     * 当前进程里是否已经确认拿到 root（不主动调用 su，不会触发授权弹窗）。
     * 供后台轮询类功能判断能否走 root 采样；用户没有授权过的普通设备直接略过。
     */
    fun isKnownRooted(): Boolean = rootedCache == true || fastSu != null

    /** 清除缓存，设置页点"重新检测"时用 */
    fun reset() {
        rootedCache = null
        rootedCheckedAt = 0L
        fastSu = null
        deniedUntil = 0L
        lastGrantError = null
    }

    /**
     * 以 root 执行一段 sh 脚本，返回合并后的 stdout。
     * 任何一个 su 候选跑成功就返回；全失败返回 null。
     *
     * 两种语法都要试：Magisk / SuperSU 认 `su -c '<脚本>'`，而 toybox 版的 su
     * （AOSP 模拟器、部分精简 ROM）不认 -c，只认 `su 0 sh -c '<脚本>'`。
     * 只写前一种的话，在那类机器上会拿到一行 "su: invalid uid/gid '-c'"，
     * 然后被当成"没 root"，整条容器链路直接哑掉。
     */
    fun exec(script: String, timeoutSec: Long = 15): String? {
        // 冷却期：刚确认没 root，直接用应用自己的身份跑一次，不再挨个试 su。
        // 这一步是防卡死的关键 —— 没授权时遍历候选要几十秒，而且每条 shell
        // 都是 fork 一个进程，攒起来会把整台机器拖死。
        if (System.currentTimeMillis() < deniedUntil) {
            return runCatching { run(arrayOf("sh", "-c", script), timeoutSec) }.getOrNull()
        }
        // 已经跑通过的那条 su 先试，省掉反复遍历 7 个路径 × 2 种语法的开销。
        // 这一步很关键：没授权时每个候选都要等到超时，一次 exec 能拖几分钟。
        fastSu?.let { su ->
            runCatching { run(arrayOf(su, "-c", script), timeoutSec) }.getOrNull()
                ?.takeIf { !looksLikeSuSyntaxError(it) }
                ?.let { return it }
            runCatching { run(arrayOf(su, "0", "/system/bin/sh", "-c", script), timeoutSec) }.getOrNull()
                ?.takeIf { !looksLikeSuSyntaxError(it) }
                ?.let { return it }
        }

        // 还没验过 su 可用：探测阶段最多给 1.5 秒一条，别让一条卡住的 su
        // 把后面的候选全拖成几十秒
        val probeSec = if (timeoutSec > 3) 2L else timeoutSec
        for (su in SU_CANDIDATES) {
            // 必须用 /system/bin/sh 绝对路径：部分 Magisk 环境下 su 重置 PATH 后找不到 sh，
            // `su 0 sh` 会直接报 "sh: No such file or directory" 退出，常驻通道永远拿不到结果。
            val a = runCatching { run(arrayOf(su, "-c", script), probeSec) }.getOrNull()
            if (a != null && !looksLikeSuSyntaxError(a)) {
                fastSu = su
                rootedCache = true
                rootedCheckedAt = System.currentTimeMillis()
                return a
            }

            val b = runCatching {
                run(arrayOf(su, "0", "/system/bin/sh", "-c", script), probeSec)
            }.getOrNull()
            if (b != null && !looksLikeSuSyntaxError(b)) {
                fastSu = su
                rootedCache = true
                rootedCheckedAt = System.currentTimeMillis()
                return b
            }
        }
        // 全部候选都没成：记一笔冷却，60 秒内不再折腾 su
        deniedUntil = System.currentTimeMillis() + 60_000
        // su 全不可用（没弹授权框、被 SELinux 挡、或某些环境根本没有 su）时，
        // 退回用应用自己的身份执行一次。settings put / am force-stop 这类要 root
        // 的会失败，但 am start / am task resize / input / dumpsys 走的是 binder，
        // 普通应用也能发出去 —— 等于多留一条活路，而不是整条链路直接哑掉。
        return runCatching { run(arrayOf("sh", "-c", script), timeoutSec) }.getOrNull()
    }

    private fun looksLikeSuSyntaxError(s: String): Boolean =
        s.contains("invalid uid/gid") || s.contains("su: invalid option") ||
            s.contains("unknown option") || s.contains("Usage: su")

    /**
     * 读子进程输出用的小线程池。
     *
     * 读 stdout 必须放到别的线程上，原因见 [run]：进程卡住时主线程会一起卡死。
     * 用缓存池而不是每次 new，避免"执行一条命令建一个线程"的额外开销 ——
     * 这条路径每次点应用要跑三四趟。
     */
    private val ioPool = java.util.concurrent.Executors.newCachedThreadPool { r ->
        Thread(r, "rootshell-io").apply { isDaemon = true }
    }

    private fun run(cmd: Array<String>, timeoutSec: Long): String? {
        val p = ProcessBuilder(*cmd)
            .redirectErrorStream(true)
            .start()
        p.outputStream.close()

        // 这里原来是"先 readText() 再 waitFor()"，超时是假的：
        // readText 会一直阻塞到 EOF，而 EOF 要等进程退出。su 在弹授权框、
        // 或者 am 因为系统忙卡住的时候，进程永远不退出 → readText 永不返回
        // → waitFor 那段超时根本走不到。现场表现是"点了应用没反应，等半天"。
        //
        // 改成把读放进带超时的 future：超时就杀进程、返回 null，调用方
        // 按"这条命令失败"处理，不会把 UI 线程一起拖死。
        val future = ioPool.submit<String> {
            p.inputStream.bufferedReader().use { it.readText() }
        }
        val text = try {
            future.get(timeoutSec, TimeUnit.SECONDS)
        } catch (e: Exception) {
            runCatching { p.destroyForcibly() }
            future.cancel(true)
            return null
        }

        // 输出读完说明管道已关，进程通常紧接着就退；给一点余量即可，不必再等满超时
        runCatching { p.waitFor(300, TimeUnit.MILLISECONDS) }
        runCatching { p.destroy() }

        // su 被拒时有些实现会退 0 但输出报错，这里挡一下
        if (text.contains("Permission denied") && !text.contains("uid=0")) return null
        return text
    }

    // ---------------- 常驻 shell ----------------

    /**
     * 常驻 root shell。
     *
     * 分屏里拖动地图时，每个 MOVE 都要注入一次 `input`。走 exec() 的话
     * 每次都是 fork 一个 su 再 fork 一个 input，光是进程创建就 80–150ms，
     * 手指划过去画面跟不上。
     *
     * 这里改成：整页只 su 一次，之后把命令写进它的 stdin 就行。注入变成
     * "往管道里写一行"（微秒级），input 进程在后台排队执行，顺序不乱。
     * 输出不读回来 —— 注入不需要结果，另起一个线程持续抽走 stdout，
     * 免得管道写满把 shell 卡死。
     */
    @Volatile
    private var shell: Process? = null

    private var shellIn: java.io.OutputStreamWriter? = null

    private val shellLock = Any()

    private val shellReady: Boolean
        get() = shell?.isAlive == true

    private fun ensureShell(): Boolean {
        if (shellReady) return true
        closeShell()
        for (su in SU_CANDIDATES) {
            val p = runCatching {
                ProcessBuilder(su)
                    .redirectErrorStream(true)
                    .start()
            }.getOrNull() ?: continue
            val writer = runCatching {
                java.io.OutputStreamWriter(p.outputStream, Charsets.UTF_8)
            }.getOrNull()
            if (writer == null) {
                runCatching { p.destroy() }
                continue
            }

            // 抽干 stdout，防止管道写满
            runCatching {
                Thread {
                    runCatching {
                        p.inputStream.bufferedReader().use { r ->
                            while (r.readLine() != null) { /* 丢弃 */ }
                        }
                    }
                }.apply { isDaemon = true; name = "rootshell-drain" }.start()
            }
            shell = p
            shellIn = writer
            return true
        }
        return false
    }

    fun closeShell() {
        synchronized(shellLock) {
            runCatching { shellIn?.close() }
            runCatching { shell?.destroy() }
            shellIn = null
            shell = null
        }
    }

    /**
     * 发一条命令，不等结果。拿不到常驻 shell 时退化成同步 exec。
     * 只有"注入输入"这种不关心返回值的场景适合用。
     */
    fun fire(script: String): Boolean = synchronized(shellLock) {
        if (!ensureShell()) {
            // 常驻 shell 起不来（少数 ROM 只认 su -c），退回老路
            runCatching { exec(script, 8) }
            return false
        }
        return try {
            shellIn!!.write(script)
            shellIn!!.write("\n")
            shellIn!!.flush()
            true
        } catch (e: Exception) {
            closeShell()
            false
        }
    }

    // ---------------- 常驻 shell：带返回值的版本 ----------------

    /**
     * 带返回值的常驻命令通道。
     *
     * `exec()` 每调一次要 fork 一个 su 再 fork 一个 sh，实测 100~200ms 的纯进程开销；
     * `NavGuard` 每 1.5 秒就要问一次"现在有没有别人在出声"，一天下来光起进程就是
     * 几十万次 fork。车机本来就吃紧，这些开销全落在和其它线程抢 CPU 上。
     *
     * 这里单独开一个常驻 `su 0 sh`（**不能复用上面那个**：上面那个只写不读，
     * stdout 被丢弃线程抽走了，拿不回结果；混用会让两边的输出互相插进对方的结果里）。
     * 每条命令尾部补一个哨兵行，读线程按哨兵切分，据此判断"这条跑完了"。
     *
     * 串行执行：整段「发命令 → 等哨兵」都在同一把锁里，所以不会串台。
     */
    @Volatile
    private var shell2: Process? = null

    private var shell2In: java.io.BufferedWriter? = null

    private val shell2Lock = Any()

    /**
     * 读线程把一条命令的完整输出放进来，等待方从里面取。
     *
     * 必须用**有界外的阻塞队列**而不是 SynchronousQueue：SynchronousQueue 的 offer
     * 只在已经有人在 poll 时才成功，而读线程常常比 wait 方先跑完（dumpsys 只要 30ms），
     * 那一下 offer 就会静默失败、结果丢掉，调用方白等一次超时。
     * 串行执行保证队列里最多只有一条结果，发命令前 clear 一次即可。
     */
    private val shell2Sink = java.util.concurrent.LinkedBlockingQueue<String>()

    /** 当前正在收集哪条命令（哨兵 token），null 表示空闲 */
    @Volatile
    private var shell2Token: String? = null

    private val shell2Buf = StringBuilder()

    @Volatile
    private var shell2Seq = 0

    private fun closeShell2() {
        synchronized(shell2Lock) {
            shell2Token = null
            runCatching { shell2In?.close() }
            runCatching { shell2?.destroy() }
            shell2In = null
            shell2 = null
            shell2Buf.setLength(0)
        }
    }

    /** 起一个常驻 su shell 并挂好读线程；失败返回 false */
    private fun ensureShell2Locked(): Boolean {
        if (shell2?.isAlive == true && shell2In != null) return true
        closeShell2()
        for (su in (listOfNotNull(fastSu) + SU_CANDIDATES).distinct()) {
            // 必须用绝对路径 /system/bin/sh：su 0 会重置 PATH，直接传 "sh" 会找不到。
            val p = runCatching {
                ProcessBuilder(su, "0", "/system/bin/sh").redirectErrorStream(true).start()
            }.getOrNull() ?: runCatching {
                ProcessBuilder(su).redirectErrorStream(true).start()
            }.getOrNull() ?: continue

            val w = runCatching { p.outputStream.bufferedWriter() }.getOrNull()
            val r = runCatching { p.inputStream.bufferedReader() }.getOrNull()
            if (w == null || r == null) {
                runCatching { p.destroy() }
                continue
            }
            shell2 = p
            shell2In = w
            Thread({
                runCatching {
                    while (true) {
                        val line = r.readLine() ?: break
                        val tok = shell2Token
                        if (tok != null && line.trim() == "__RC_${tok}__") {
                            val body = shell2Buf.toString()
                            shell2Buf.setLength(0)
                            shell2Token = null
                            runCatching { shell2Sink.offer(body) }
                        } else if (tok != null) {
                            shell2Buf.append(line).append('\n')
                        }
                        // tok 为空时是 shell 自己的横幅/报错，直接丢
                    }
                }
                // 读线程退出说明 shell 死了，下次调用会重建
            }, "rootshell-read2").apply { isDaemon = true }.start()

            // 先空跑一次把 banner 吃掉，避免第一条命令的结果里混着欢迎语；
            // 同时确认这个 su 语法真的能起 sh（进程立刻退出时不要误当成可用通道）。
            val bootOk = runCatching {
                val t = "boot${System.currentTimeMillis()}"
                shell2Sink.clear()
                shell2Token = t
                w.write("echo __RC_${t}__\n")
                w.flush()
                var got: String? = null
                var waited = 0L
                while (waited < 3000L) {
                    got = shell2Sink.poll(100, TimeUnit.MILLISECONDS)
                    if (got != null) break
                    // su 被拒时进程立刻退出，别傻等满 3 秒
                    if (!p.isAlive) break
                    waited += 100
                }
                shell2Token = null
                shell2Buf.setLength(0)
                got != null && p.isAlive
            }.getOrDefault(false)
            if (!bootOk) {
                runCatching { p.destroy() }
                shell2 = null
                shell2In = null
                continue
            }
            fastSu = su
            return true
        }
        return false
    }

    /**
     * 启动一个长期运行、stdout 需要持续读取的子进程（例如以 UID 1000 运行的
     * 百度 AIDL 桥接 helper）。与 [exec] 不同：不关闭 stdin、不等待退出，
     * 调用方负责读输出和 destroy。
     *
     * 只在后台线程调用，避免 200ms 的存活探测卡住主线程。
     */
    fun startProcess(script: String, uid: Int = 1000): Process? {
        val candidates = (listOfNotNull(fastSu) + SU_CANDIDATES).distinct()
        for (su in candidates) {
            val p = runCatching {
                ProcessBuilder(su, uid.toString(), "-c", script)
                    .redirectErrorStream(true)
                    .start()
            }.getOrNull() ?: continue
            // su 语法不认或授权被拒时会立刻退出；短暂等 200ms 看是否真的跑起来了
            val alive = runCatching {
                p.waitFor(200, TimeUnit.MILLISECONDS)
                p.isAlive
            }.getOrDefault(false)
            if (alive) {
                fastSu = su
                rootedCache = true
                rootedCheckedAt = System.currentTimeMillis()
                return p
            }
            runCatching { p.destroyForcibly() }
        }
        return null
    }

    /**
     * 走常驻通道执行一段 sh，返回 stdout；拿不到就退回 [exec]（保持行为不变）。
     *
     * @param timeoutMs 等结果的时限。超时会重建 shell（说明这条命令把 shell 卡住了），
     *                  返回 null，调用方按"这次没拿到"处理即可。
     */
    fun execFast(script: String, timeoutMs: Long = 1200): String? {
        synchronized(shell2Lock) {
            if (!ensureShell2Locked()) {
                return runCatching { exec(script, 6) }.getOrNull()
            }
            val tok = "r" + (++shell2Seq)
            return try {
                shell2Buf.setLength(0)
                shell2Sink.clear()
                shell2Token = tok
                val w = shell2In!!
                w.write(script)
                if (!script.endsWith("\n")) w.write("\n")
                w.write("echo __RC_${tok}__\n")
                w.flush()
                // 分段等：shell 中途死掉就别傻等到超时（读线程一退出就没人再 offer 了）
                var waited = 0L
                while (waited < timeoutMs) {
                    val got = shell2Sink.poll(100, TimeUnit.MILLISECONDS)
                    if (got != null) return got
                    waited += 100
                    if (shell2?.isAlive != true) break
                }
                null
            } catch (e: Throwable) {
                closeShell2()
                null
            } finally {
                shell2Token = null
            }
        }
    }

}
