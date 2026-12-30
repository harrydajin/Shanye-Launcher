package com.example.carlauncher.util

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 常驻注入进程的客户端。
 *
 * 进程本体是 assets 里的 inputdaemon.dex，用 root 的 app_process 起一次，
 * 之后所有触摸只往它的 stdin 写一行文本。
 *
 * 为什么用管道而不是本地端口：
 *   root 进程开的 tcp 端口，普通 app 连过去会被 SELinux 拦掉（模拟器实测连不上，
 *   日志里只有一句"起不来"）。管道是宿主自己 fork 出来的子进程 fd，跨进程权限
 *   问题不存在，而且比 socket 还省一次系统调用。
 *
 * 每个事件从"fork 一个 su + 起一个 JVM"的 100~300ms，降到一次 write。
 */
object InputDaemon {

    private const val TAG = "InputDaemon"
    private const val DIR = "/data/local/tmp/carlauncher"
    private const val DEX = "$DIR/inputdaemon.dex"

    private var proc: Process? = null
    private var out: OutputStream? = null

    @Volatile
    var ready: Boolean = false
        private set

    @Volatile
    private var starting = false

    /** 上次失败时间。失败之后一段时间内不再重试，否则每次启动应用都白等一轮 */
    @Volatile
    private var failedAt = 0L

    @Volatile
    private var warming = false

    /** 心跳线程重拉进程时要有 context，warmUp 时顺手存一份 */
    @Volatile
    private var appCtx: Context? = null

    @Volatile
    private var watchStarted = false

    /** 已部署到 /data/local/tmp 的那份 dex 的标识（长度）。dex 一更新就重新 cp */
    @Volatile
    private var deployedStamp: String = ""

    /**
     * 守护进程回过来的行。
     *
     * 触摸指令是"发完就不管"，所以正常情况下这里是空的；只有启动指令（S）
     * 需要应答，宿主必须知道这次到底启没启起来、失败原因是什么。
     */
    private val replies = java.util.concurrent.LinkedBlockingQueue<String>()

    /** 上次握手时守护进程顺带报的告警（比如拿不到 AMS） */
    @Volatile
    var lastWarn: String = ""

    /**
     * 最近一次搬移时守护进程实际用的 taskId。
     *
     * 应用重启后 taskId 会换号，守护进程按包名从内存栈快照里现查现用，
     * 这里把它记下来，宿主下次就能直接用对的号 —— 不用自己再 fork dumpsys。
     */
    @Volatile
    var lastMovedTaskId: Int = 0
        private set

    /**
     * 后台拉起来，带节流。
     *
     * 以前是每次 launch 都 `Thread { ensure() }.start()`：ensure 里要跑 root
     * 命令、还要等最多 15 秒握手，失败一次就再等一次，反复启动几次之后后台
     * 堆一堆在等 su 的线程，su 自己也会被挤爆。
     */
    fun warmUp(ctx: Context) {
        // 只在主进程起。Application 每个进程都会跑一遍 onCreate，守进进程（:guard）
        // 也跑同一份 CarApp —— 它只用 `am start` / `input keyevent`（走 RootShell），
        // 根本不做触摸注入，却会为此白拉一份 app_process：实测多占 PSS 约 26MB、
        // RSS 约 90MB，够顶栏那三个读数全白算。跟 Heartbeat / UsbStorage 一样在这里挡掉。
        if (com.example.carlauncher.util.ProcessIdentity.guard) return
        // 标准容器不需要 Root 注入进程：不预热、不启动 watchdog，避免任何 su 探测
        if (ContainerProbe.isStandard(ctx) && !RootShell.isKnownRooted()) return
        appCtx = ctx.applicationContext
        startWatch()
        // ready 不能单独当"还活着"：系统把进程清掉之后这个标志仍然是 true，
        // 以前就在这里直接 return，于是进程死了再也没人拉起来，
        // 表现是"用着用着点击突然变慢"，直到 App 进程重启才恢复。
        if ((ready && proc?.isAlive == true) || warming) return
        if (System.currentTimeMillis() - failedAt < 60_000L) return
        synchronized(this) {
            if ((ready && proc?.isAlive == true) || warming || starting) return
            warming = true
        }
        Thread {
            try {
                ensure(ctx)
            } finally {
                warming = false
                if (!ready) failedAt = System.currentTimeMillis()
            }
        }.apply { isDaemon = true; name = "daemon-warm" }.start()
    }

    /**
     * 存活心跳：每 2 秒看一眼注入进程还在不在，不在就重新拉。
     *
     * 为什么要常驻盯：su 拉起来的 app_process 对系统来说就是个普通后台进程，
     * 低内存、清后台、装机覆盖 APK 都会把它干掉，而 App 侧完全收不到通知。
     * 触摸流那边只能看见"写不进去"，如果不主动复位 ready 并重拉，就会一直
     * 退回 fork `input` 命令的慢路径 —— 用户只感觉"卡了"，看不出任何异常。
     *
     * 重拉是带节流的：失败后至少隔 15 秒，避免 su 弹授权框时被反复请求。
     */
    private fun startWatch() {
        if (watchStarted) return
        synchronized(this) {
            if (watchStarted) return
            watchStarted = true
            Thread({
                while (true) {
                    try {
                        Thread.sleep(2000L)
                    } catch (e: InterruptedException) {
                        continue
                    }
                    val p = proc
                    if (ready && (p == null || !p.isAlive)) {
                        Log.w(TAG, "注入进程已退出，复位后准备重拉")
                        ready = false
                        out = null
                        proc = null
                    }
                    if (ready || warming || starting) continue
                    val ctx = appCtx ?: continue
                    val go = synchronized(this) {
                        if (ready || warming || starting) {
                            false
                        } else if (System.currentTimeMillis() - failedAt < 15_000L) {
                            false
                        } else {
                            warming = true
                            true
                        }
                    }
                    if (!go) continue
                    Thread {
                        try {
                            ensure(ctx)
                        } finally {
                            warming = false
                            if (!ready) failedAt = System.currentTimeMillis()
                        }
                    }.apply { isDaemon = true; name = "daemon-relaunch" }.start()
                }
            }, "daemon-watch").apply { isDaemon = true }.start()
        }
    }

    /**
     * 确保注入进程在跑并已握手。会阻塞（执行 root 命令 + 等 READY），
     * 只允许在后台线程调。
     */
    fun ensure(ctx: Context): Boolean {
        if (ready && proc?.isAlive == true) return true
        // 标准容器绝不主动触发 su；只有 Root 已被用户明确授予时才允许兜底
        if (ContainerProbe.isStandard(ctx) && !RootShell.isKnownRooted()) return false
        // 后台 warmUp 可能正在起。这里**不能持锁等**，否则会把它锁死在
        // synchronized 上，两边互等 15 秒然后一起超时。
        if (starting) {
            val t0 = System.currentTimeMillis()
            while (starting && System.currentTimeMillis() - t0 < 12_000L) {
                Thread.sleep(50)
            }
            if (ready && proc?.isAlive == true) return true
        }
        synchronized(this) {
            if (ready && proc?.isAlive == true) return true
            if (starting) return false
            starting = true
            try {
                val local = File(ctx.filesDir, "inputdaemon.dex")
                // 按长度比对，版本不一致就覆盖：只判断"文件不存在"的话，
                // 老版本 dex 会一直留在设备上，新加的指令（比如搬 task）
                // 宿主发过去对方根本不认识。
                val asset = runCatching { ctx.assets.open("inputdaemon.dex").use { it.readBytes() } }
                    .getOrNull()
                if (asset != null && (!local.exists() || local.length() != asset.size.toLong())) {
                    local.writeBytes(asset)
                }
                // 放到 /data/local/tmp 再跑：应用私有目录在部分 ROM 上 root 也读不了。
                // 部署成功一次就够，不用每次都 cp 一遍再等一轮 su
                val stamp = local.length().toString()
                if (deployedStamp != stamp) {
                    val r = RootShell.exec(
                        "mkdir -p $DIR && cp '${local.absolutePath}' '$DEX' && chmod 644 '$DEX'", 20
                    )
                    val ok = r != null && !r.contains("denied") && !r.contains("No such")
                    if (ok) deployedStamp = stamp else Log.w(TAG, "部署 dex 失败：$r")
                }

                // 启动注入进程：su 的调用形式两家 ROM 不一样，必须两种都能跑。
                //
                //   - 方易通这台（Magisk 31）：`su 0 sh -c "..."` 会被 su 重新拼参，
                //     实际交给 sh 的东西解析不了 —— stderr 只有
                //     "sh: No such file or directory" / "syntax error"，
                //     必须写 `su -c "<整条命令>"`。
                //   - 鼎微 TS10：一直是 `su 0 sh -c "..."` 能跑，不能为了这台把它删掉。
                //
                // 所以按顺序逐个试，谁先回 READY 就用谁，并把成功的那种记进
                // SharedPreferences：下次启动直接先试它，不用每次白等几轮。这一步
                // 失败代价很大 —— 守护进程起不来，触摸会退回每次 fork 一个
                // `input` 命令，用户感觉就是"按下去几秒才动"。
                // app_process 一律用绝对路径：su 的 PATH 和 App 的不是一回事。
                val shellCmd = "CLASSPATH='$DEX' exec /system/bin/app_process /system/bin " +
                    "com.carlauncher.daemon.InputDaemon --stdio"
                val forms = listOf(
                    listOf("su", "-c", shellCmd),
                    listOf("su", "0", "/system/bin/sh", "-c", shellCmd),
                    listOf("su", "0", "sh", "-c", shellCmd)
                )
                val prefs = ctx.getSharedPreferences("input_daemon", Context.MODE_PRIVATE)
                val remembered = prefs.getInt("su_form", -1)
                val order = listOfNotNull(forms.getOrNull(remembered)) +
                    forms.filterIndexed { i, _ -> i != remembered }

                var started: Process? = null
                for ((idx, form) in order.withIndex()) {
                    val cand = runCatching {
                        ProcessBuilder(form).redirectErrorStream(false).start()
                    }.getOrNull() ?: continue
                    // 第一次可能要等 su 弹框授权，多给点时间；换写法时不用等那么久
                    if (startWithHandshake(cand, if (idx == 0) 15L else 8L)) {
                        started = cand
                        runCatching { prefs.edit().putInt("su_form", forms.indexOf(form)).apply() }
                        break
                    }
                    runCatching { cand.destroy() }
                }
                if (started == null) {
                    Log.w(TAG, "su 各种调用形式都没起来 最近提示=${lastWarn.ifBlank { "（无）" }}")
                    return false
                }

                proc = started
                out = started.outputStream
                ready = true
                Log.i(TAG, "注入进程就绪")
                return true


            } catch (t: Throwable) {
                Log.w(TAG, "启动异常", t)
            } finally {
                starting = false
            }
            return false
        }
    }

    /**
     * 等一次握手：子进程读到 READY 才算真的起来了。
     *
     * 期间必须把 stdout / stderr 都读掉：
     *   - stdout 前半段是启动日志（WARN / READY），READY 之后才是指令回包；
     *   - stderr 上是 su 的拒绝原因（"Permission denied"、
     *     "sh: No such file or directory"、"syntax error"）。
     * 以前不读 stderr，出问题只剩一句笼统的"握手失败"，看不出是没授权、
     * 还是 su 不认这种调用形式 —— 而用户看到的现象是"按下去几秒才动"，
     * 因为守护进程没起来，触摸全退回了 fork `input` 的慢路径。
     */
    private fun startWithHandshake(p: Process, timeoutSec: Long): Boolean {
        val handshake = java.util.concurrent.atomic.AtomicBoolean(false)
        val latch = CountDownLatch(1)

        Thread {
            runCatching {
                BufferedReader(InputStreamReader(p.errorStream, "UTF-8")).forEachLine { line ->
                    if (line.isNotBlank()) {
                        lastWarn = line
                        Log.w(TAG, "su stderr: $line")
                    }
                }
            }
        }.apply { isDaemon = true; name = "daemon-err" }.start()

        Thread {
            var greeted = false
            runCatching {
                val reader = BufferedReader(InputStreamReader(p.inputStream, "UTF-8"))
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!greeted) {
                        // READY 之前可能先来一行 WARN（比如 AMS 拿不到）
                        if (line == "READY") {
                            greeted = true
                            handshake.set(true)
                            latch.countDown()
                        } else if (line.isNotBlank()) {
                            lastWarn = line
                        }
                    } else if (line.isNotBlank()) {
                        replies.offer(line)
                    }
                }
            }
            latch.countDown()
        }.apply { isDaemon = true; name = "daemon-drain" }.start()

        val got = runCatching { latch.await(timeoutSec, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!got || !handshake.get()) {
            val code = runCatching { p.exitValue() }.getOrNull()
            Log.w(TAG, "握手失败 退出码=$code 提示=${lastWarn.ifBlank { "（无）" }}")
            return false
        }
        return true
    }
    fun send(cmd: String): Boolean {
        // 触摸流是每帧一条，和 request() 的指令共用一条管道：不加锁时
        // 两边各写半行，daemon 会读到一条拼坏的指令，整段手势就废了。
        synchronized(this) {
            val w = out ?: return false
            return try {
                w.write((cmd + "\n").toByteArray(Charsets.UTF_8))
                w.flush()
                true
            } catch (t: Throwable) {
                ready = false
                runCatching { proc?.destroy() }
                proc = null
                out = null
                false
            }
        }
    }

    // ───────── 触摸流：独立队列 + MOVE 合并 ─────────
    //
    // 为什么不让 UI 线程直接写管道：
    //   手指事件是在 onTouchEvent 里来的，也就是主线程。以前这里直接
    //   synchronized(this) + write + flush：只要守护进程那边慢一拍（它在用反射
    //   注入 MotionEvent，一次几毫秒，一来一回就积压），管道写就可能阻塞，
    //   被阻塞的正是主线程 —— 用户看到的是"拖地图时整个桌面一起发涩"。
    //   而且这把锁和 request()（搬 task、启动应用，最长等 9 秒）共用，
    //   任何一次启动都会把触摸流堵在里面。
    //
    // 现在主线程只做一次入队（同一条手势、同样手指数时直接顶掉上一帧
    //   MOVE），真正写管道在一条常驻线程上。拖动要的是"手指现在在哪"，
    //   补旧帧只会拖出一串延迟的抖动，所以积压时丢的是旧 MOVE，不是新坐标。

    private class StreamLine(val line: String, val move: Boolean, val pointers: Int)

    private val streamLock = Object()
    private val streamQueue = java.util.ArrayDeque<StreamLine>()
    private var streamPump: Thread? = null

    /** 队列积压条数（调试用：卡的时候看这个就知道是注入通道堵了还是画面本身慢） */
    @Volatile
    var streamBacklog: Int = 0
        private set

    private fun enqueueStream(line: String, move: Boolean, pointers: Int) {
        synchronized(streamLock) {
            if (move) {
                val tail = streamQueue.peekLast()
                // 上一帧 MOVE 还没被发出去 → 直接被这一帧取代
                if (tail != null && tail.move && tail.pointers == pointers) streamQueue.pollLast()
            }
            streamQueue.addLast(StreamLine(line, move, pointers))
            // 上限保护：守护进程真卡住时宁可丢帧，也不要让队列无限涨
            while (streamQueue.size > 64) streamQueue.pollFirst()
            streamBacklog = streamQueue.size
            if (streamPump?.isAlive != true) {
                streamPump = Thread({ pumpStream() }, "input-stream").apply {
                    isDaemon = true
                    start()
                }
            }
            streamLock.notifyAll()
        }
    }

    private fun pumpStream() {
        while (true) {
            val item = synchronized(streamLock) {
                while (streamQueue.isEmpty()) {
                    try {
                        streamLock.wait(1000)
                    } catch (e: InterruptedException) {
                        return
                    }
                }
                val v = streamQueue.pollFirst()
                streamBacklog = streamQueue.size
                v
            } ?: continue
            writeLine(item.line)
        }
    }

    /** 写一行并 flush。失败就复位，交给心跳线程重拉。 */
    private fun writeLine(line: String): Boolean {
        synchronized(this) {
            val w = out ?: return false
            return try {
                w.write((line + "\n").toByteArray(Charsets.UTF_8))
                w.flush()
                true
            } catch (t: Throwable) {
                ready = false
                runCatching { proc?.destroy() }
                proc = null
                out = null
                false
            }
        }
    }

    fun down(displayId: Int, x: Int, y: Int) = send("D $displayId $x $y")
    fun move(displayId: Int, x: Int, y: Int) = send("M $displayId $x $y")
    fun up(displayId: Int, x: Int, y: Int) = send("U $displayId $x $y")
    fun tap(displayId: Int, x: Int, y: Int) = send("T $displayId $x $y")

    /**
     * 一整帧多点触摸。
     *
     * 一条手势的每个 MotionEvent 都原样搬过去：action 保留 pointer index 位、
     * 时间戳用宿主的 uptimeMillis、坐标是虚拟屏坐标系。多指（捏合缩放）
     * 也靠它——daemon 会按 pointer 数组重建事件，应用收到的是真实的多点流。
     */
    fun pointerStream(
        displayId: Int,
        action: Int,
        downTime: Long,
        eventTime: Long,
        ids: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ): Boolean {
        if (!ready) return false
        val p = proc
        if (p == null || !p.isAlive) {
            // 顺手复位，心跳线程下一轮就会把它拉起来；不复位的话
            // warmUp / 心跳都会以为"还就绪"，永远不重试。
            ready = false
            return false
        }
        val sb = StringBuilder(48 + ids.size * 16)
        sb.append("P ").append(displayId).append(' ').append(action).append(' ')
            .append(downTime).append(' ').append(eventTime).append(' ').append(ids.size)
        for (i in ids.indices) {
            sb.append(' ').append(ids[i]).append(' ')
                .append(xs[i].toInt()).append(' ').append(ys[i].toInt())
        }
        // 入队即返回：主线程不再为一条触摸付管道写的代价
        val isMove = (action and android.view.MotionEvent.ACTION_MASK) ==
            android.view.MotionEvent.ACTION_MOVE
        enqueueStream(sb.toString(), isMove, ids.size)
        return true
    }

    /**
     * 发一条要应答的指令并等回包。
     *
     * 用同步块把"清队列 → 写 → 等"包住：触摸线程可能同时在往管道里写，
     * 不锁的话两条指令的行会交错，回包也就对不上号了。
     */
    private fun request(cmd: String, timeoutMs: Long = 6000): String? {
        val w = out ?: return null
        synchronized(this) {
            replies.clear()
            return try {
                w.write((cmd + "\n").toByteArray(Charsets.UTF_8))
                w.flush()
                replies.poll(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (t: Throwable) {
                ready = false
                runCatching { proc?.destroy() }
                proc = null
                out = null
                null
            }
        }
    }

    /**
     * 让 root 进程直接把应用启动到指定屏。
     *
     * 这是替代 `am start --display` 的正路：uid=0 直接 binder 调 AMS，
     * Bundle 里带 launchDisplayId，不经过 am 的命令行解析，也不用每回
     * fork 一个 JVM（那几百毫秒正是"打开很慢"的来源之一）。
     *
     * 返回 "OK n" 表示 AMS 接受了这次启动；"ERR ..." 是失败原因。
     */
    /**
     * 把一条 VIEW 深度链接直接投到某块屏（回家 / 公司 / 加油站 / 目的地走这里）。
     *
     * 为什么不让 NavEngine 自己 startActivity：带 launchDisplayId 从普通 App 发，
     * 这台 ROM 会静默改投主屏；退回 `am start --display` 又要 fork 一个 JVM，
     * 0.6~1.2 秒 —— 用户点完"回家"要等这么久高德才动。uid=0 没有这条限制，
     * 走这个常驻进程来回十几毫秒。
     *
     * 返回 "OK 0" 表示 AMS 收下了；"ERR ..." 是失败原因（宿主据此退回 am）。
     *
     * [stackId] 是容器那块屏上的栈号。带上它以后，系统会在那个栈里找实例、
     * 直接走 onNewIntent；只给 displayId 时它会先把 task 切到主屏前台再处理，
     * 用户看到的就是"点一下按钮，整屏被地图顶掉一下"。
     */
    fun startUri(pkg: String, uri: String, displayId: Int, stackId: Int = -1): String? {
        if (pkg.isBlank() || uri.isBlank()) return null
        return request("W $displayId $stackId $pkg $uri", 4000)
    }

    /**
     * 让守护进程直接把应用启动到指定 display。
     *
     * [bounds] 是容器在屏幕上的位置。带上它以后，即便系统把 launchDisplayId
     * 忽略、把应用投回主屏，窗口也是按容器尺寸摆在容器位置上，不是铺满全屏 ——
     * 用户看到的就不是"先全屏再缩进格子"。
     */
    fun start(pkg: String, cls: String, displayId: Int, bounds: android.graphics.Rect? = null): String? {
        val cmd = if (bounds != null)
            "S $displayId $pkg $cls ${bounds.left} ${bounds.top} ${bounds.right} ${bounds.bottom}"
        else
            "S $displayId $pkg $cls"
        return request(cmd, 8000)
    }

    /**
     * 启动 + 立刻搬进容器的栈（守护进程内部完成，出窗口之前就搬走）。
     *
     * 为什么要这一步：带 launchBounds 起在主屏上的窗口，也要几十到几百毫秒才
     * 真正贴上去，那段时间它就是"单独占着屏幕"，所以用户还能看到闪一下。
     * 交给守护进程处理之后，"启动 → 认出 task → 搬进虚拟屏"全部在同一进程里
     * 十几毫秒一步，窗口还没绘制就已经在容器里了。
     *
     * 返回 "OK <taskId> t=<搬运次数>" 表示已经在容器里；失败返回 "ERR ..."。
     */
    fun startInStack(
        pkg: String,
        cls: String,
        displayId: Int,
        stackId: Int,
        bounds: android.graphics.Rect? = null
    ): String? {
        if (stackId <= 0) return start(pkg, cls, displayId, bounds)
        val cmd = if (bounds != null)
            "Y $displayId $stackId $pkg $cls ${bounds.left} ${bounds.top} ${bounds.right} ${bounds.bottom}"
        else
            "Y $displayId $stackId $pkg $cls"
        return request(cmd, 9000)
    }

    /**
     * 把 task 搬到指定栈。
     *
     * 走常驻 root 进程 binder 直调 AMS.moveTaskToStack，几十毫秒；
     * `am stack move-task` 每次都要 fork 一个 JVM，实测 1.2–1.5 秒 ——
     * 全屏/回容器的"慢"基本都花在它身上。
     */
    fun moveToStack(taskId: Int, stackId: Int): Boolean {
        if (taskId <= 0 || stackId <= 0) return false
        val r = request("V $taskId $stackId", 6000) ?: return false
        if (!r.startsWith("OK")) Log.w(TAG, "moveToStack 被拒 $taskId -> $stackId: $r")
        return r.startsWith("OK")
    }

    /**
     * 把 task 搬到某块屏，**不需要宿主知道那块屏上的栈号**。
     *
     * 为什么要单开一条：虚拟屏上的栈是系统造的，task 一搬走、栈空了就被回收，
     * 下次再搬栈号已经换了一个。宿主只能 `am stack list` 重查（0.6–1.4 秒），
     * 于是每次进出容器都要付一次查表的钱，而且缓存十有八九是失效的 ——
     * 这正是"切屏时快时慢、动不动快两秒"的来源。
     *
     * 守护进程在 root 进程里直接读整栈快照，找不到栈就顺手把锚点启上去撑出来，
     * 再把 task 搬进去，全程几十到几百毫秒。
     *
     * @return 成功时返回守护进程实际搬进的栈号（>0）；搬成功了但回包没带栈号返回 -1；
     *         失败返回 0。**栈号要带回去写进宿主的锚点缓存** —— 否则宿主手里那个
     *         老栈号一直是废的，每回都要先撞一次「No stack for stackId」再兜底。
     */
    fun bringToDisplaySid(taskId: Int, displayId: Int, pkg: String? = null, fromDisplay: Int = -1): Int {
        if (taskId <= 0 && pkg.isNullOrBlank()) return 0
        if (displayId < 0) return 0
        val cmd = if (pkg.isNullOrBlank()) "B $taskId $displayId"
        else "B $taskId $displayId $pkg $fromDisplay"
        val r = request(cmd, 6000) ?: return 0
        if (!r.startsWith("OK")) {
            Log.w(TAG, "bringToDisplay 被拒 $taskId -> $displayId: $r")
            return 0
        }
        // 守护进程可能按包名把旧 taskId 校正过，把它真正搬的那号记下来，宿主据此更新记忆
        Regex("""tid=(\d+)""").find(r)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { if (it > 0) lastMovedTaskId = it }
        return Regex("""sid=(\d+)""").find(r)?.groupValues?.get(1)?.toIntOrNull() ?: -1
    }

    fun bringToDisplay(taskId: Int, displayId: Int): Boolean =
        bringToDisplaySid(taskId, displayId) != 0

    /**
     * 让守护进程"盯住"这个应用：一旦它被系统弹到别的屏，就搬回 [displayId]。
     * [displayId] < 0 表示撤销登记。
     *
     * 这台 ROM 的虚拟屏栈由系统创建，栈被回收时里面的 task 会被 ATMS 整体
     * 弹回主屏 —— 时间点在启动后一两秒到十几秒，一次性的落点校验抓不住。
     * 断电重启后"高德最后落在主屏、容器空着"就是这么来的。
     */
    fun guardOn(pkg: String, displayId: Int, taskId: Int = 0): Boolean {
        if (pkg.isBlank()) return false
        val cmd = if (taskId > 0) "G $displayId $pkg $taskId" else "G $displayId $pkg"
        val r = request(cmd, 3000) ?: return false
        if (!r.startsWith("OK")) Log.w(TAG, "guard 被拒 $pkg -> $displayId: $r")
        return r.startsWith("OK")
    }
}
