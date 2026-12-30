package com.example.carlauncher.util

import java.util.concurrent.LinkedBlockingQueue

/**
 * 触摸投递队列。
 *
 * 为什么必须有这一层：注入的每一条路都可能阻塞，而且阻塞时间不可控 ——
 *   - 往 root 守护进程的管道 write，对方一旦卡住、管道写满，write 就挂住；
 *   - RootShell.inject 要拿一把锁，而"启动注入器"那一段会长时间占着它；
 *   - 常驻 shell 没起来时会退化成同步 exec，一次就是几百毫秒。
 *
 * 这些以前全发生在 onTouchEvent 里，也就是主线程。所以用户看到的不是
 * "掉帧"，是"手指一碰，整个界面冻住几秒" —— ANR 级别的卡。
 *
 * 现在主线程只做一次 offer（绝不会阻塞），真正往外写在一条独立线程上。
 * 积压时丢弃旧的 MOVE：拖动要的是"跟上手指现在在哪"，不是把中间轨迹
 * 一条不落地补完，补完反而会拖出一串延迟的抖动。
 */
object TouchQueue {

    /** 协议和 InputDaemon 一致：D/M/U/T 按下/移动/抬起/点击，K 按键，S 滑动 */
    private val q = LinkedBlockingQueue<String>(512)

    @Volatile
    private var started = false

    fun offer(line: String) {
        ensure()
        if (!q.offer(line)) {
            q.poll()
            q.offer(line)
        }
    }

    /** 队列里还有多少条没投出去，界面拿它判断"注入通道是不是堵了" */
    val backlog: Int get() = q.size

    private fun ensure() {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
            Thread({
                while (true) {
                    val line = try {
                        q.take()
                    } catch (e: InterruptedException) {
                        continue
                    }
                    if (line.startsWith("M ") && q.size > 3) continue
                    runCatching { dispatch(line) }
                }
            }, "touch-queue").apply { isDaemon = true }.start()
        }
    }

    private fun dispatch(line: String) {
        // 顺序是实测定的，不是猜的。
        //
        // 这台 ROM 上 `app_process + injectInputEvent` 那条路会**返回 true 但事件不落地**：
        // 手写注入器单独在 adb shell 里跑能点出登录框，由 App 经 su 拉起后却完全没反应，
        // 两种身份 uid 都是 2000、SELinux 还是 Permissive，差别在 su 域的进程上下文。
        // 而 `su -c 'input -d N tap x y'` 是逐次验证过能点出结果的。
        // 所以直接用 input 命令，别让"假成功"的注入器抢在最前面。
        val p = line.split(" ")
        val op = p.getOrNull(0) ?: return

        // 标准容器路径（已检测为无需 Root、且系统授予 INJECT_EVENTS）：直接在应用进程内注入，
        // 不碰 su、不起 root 进程；不可用时才回退到下面的 RootShell.input 通道。
        if (DirectTouchInjector.injectLegacyLine(line)) {
            android.util.Log.i("TouchQueue", "via direct($op)")
            return
        }
        if (DirectTouchInjector.isStandardWithoutRoot() && !RootShell.isKnownRooted()) {
            // 能力检测已确认无需 Root：注入器还在初始化/初始化失败时宁可丢这一下，
            // 也不要在后台偷偷走 su，破坏“标准容器不申请 Root”的约定
            android.util.Log.w("TouchQueue", "standard injector unavailable, drop: $line")
            return
        }

        if (op == "K") {
            val d = p.getOrNull(1) ?: return
            val k = p.getOrNull(2) ?: return
            val ok = RootShell.fire("input -d $d keyevent $k")
            android.util.Log.i("TouchQueue", "via fire($ok): K $d $k")
            return
        }
        if (op == "S") {
            if (p.size < 7) return
            val ok = RootShell.fire("input -d ${p[1]} swipe ${p[2]} ${p[3]} ${p[4]} ${p[5]} ${p[6]}")
            android.util.Log.i("TouchQueue", "via fire($ok): S")
            return
        }
        if (p.size < 4) return

        val d = p[1]
        val x = p[2]
        val y = p[3]

        // 三档：input 命令，每次 fork，慢但一定在
        //
        // 注意是 `event`，不是 `motionevent`：这台车机的 Android 10 上
        // `input` 的子命令只有 text/keyevent/tap/swipe/draganddrop/press/roll/event，
        // 写 `motionevent` 会被当成未知子命令直接失败，而且不回显错误 —— 
        // 表现就是"点了完全没反应"。
        val cmd = when (op) {
            "D" -> "input -d $d event DOWN $x $y"
            "M" -> "input -d $d event MOVE $x $y"
            "U" -> "input -d $d event UP $x $y"
            "T" -> "input -d $d tap $x $y"
            else -> return
        }
        val fired = RootShell.fire(cmd)
        android.util.Log.i("TouchQueue", "via fire($fired): $cmd")
    }
}
