package com.example.carlauncher.util

import android.content.Context
import android.util.Log

/**
 * freeform 自由窗口：让应用跑在**主屏**上的指定矩形里。
 *
 * 这是替代虚拟屏的正解，原因要说清楚：
 *
 * 虚拟屏（VirtualDisplay）里的图层，SurfaceFlinger 只能用 GPU 逐层混合成一张
 * 图，再贴回主屏 —— HWC 硬件合成器根本不参与。主屏上跑高德时 HWC 能帮它把
 * 地图底图/路况/路径/POI/UI 十几层分别直接扫描出去，几乎不花 GPU；一进虚拟屏
 * 全部退回 GPU 软合成，Mali-G52 MP2 这种弱 GPU 立刻掉帧。
 *
 * freeform 不是这样：应用是**真实的主屏窗口**，只是尺寸不是全屏。合成路径和
 * 全屏完全一样，HWC 全程硬件加速。而且因为它是真窗口，触摸事件直接送到应用，
 * 不需要 root 注入 input —— 少一跳，手感也是原生的。
 *
 * 三个前提，都靠 root 就能满足，不需要系统签名：
 *   1. settings put global enable_freeform_support 1
 *   2. settings put global force_resizable_activities 1（应用没声明 resizeable 也能调）
 *   3. am start --windowingMode 5 启动，am task resize 定位
 */
object FreeformLauncher {

    private const val TAG = "Freeform"
    const val MODE_FREEFORM = 5

    private val SAFE = Regex("^[A-Za-z0-9_.$.]+$")

    @Volatile
    private var enabledCache: Boolean? = null

    /** 缓存一个 application context，读全局开关要用 contentResolver */
    @Volatile
    private var appCtx: Context? = null

    /** 先用一次就够了，之后 ensureEnabled 不再依赖调用方传 ctx */
    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
    }

    /**
     * 按桌面容器那块区域开一个自由窗口。
     *
     * 设置里把某个应用指定成"自由窗口"时走这条：它不占虚拟屏，直接是主屏上
     * 一个可缩放窗口，所以对清单里锁死 `resizeableActivity` 的应用同样成立 ——
     * 不需要系统允许它投到副屏，也就没有"先全屏闪一下"。
     */
    fun launchFreeform(ctx: Context, pkg: String): Boolean {
        val dm = ctx.resources.displayMetrics
        val w = if (dm.widthPixels > 0) dm.widthPixels else 1280
        val h = if (dm.heightPixels > 0) dm.heightPixels else 720
        val l = (w * 0.03f).toInt()
        val t = (h * 0.13f).toInt()
        val r = w - (w * 0.03f).toInt()
        val b = h - (h * 0.11f).toInt()
        return launch(ctx, pkg, null, l, t, r, b) >= 0
    }

    private fun flagOn(ctx: Context, key: String): Boolean = runCatching {
        android.provider.Settings.Global.getInt(ctx.contentResolver, key, 0) == 1
    }.getOrDefault(false)

    /**
     * 确认 freeform 两个开关是开的。
     *
     * 读走 contentResolver —— 应用本身就有读 global settings 的权限，不用为此
     * fork 一个 su 再等它授权（以前在没 root 的环境里会直接误判成"不支持"）。
     * 只有确实没开的时候才借 root 去写。
     */
    fun ensureEnabled(): Boolean {
        enabledCache?.let { if (it) return true }

        val c = appCtx
        if (c != null && flagOn(c, "enable_freeform_support")) {
            enabledCache = true
            return true
        }

        RootShell.exec("settings put global enable_freeform_support 1", 10)
        RootShell.exec("settings put global force_resizable_activities 1", 10)

        val ok = if (c != null) {
            flagOn(c, "enable_freeform_support")
        } else {
            RootShell.exec("settings get global enable_freeform_support", 8)?.trim() == "1"
        }
        enabledCache = ok
        Log.i(TAG, "freeform 开关=$ok")
        return ok
    }

    fun reset() {
        enabledCache = null
    }

    /**
     * 这个应用的启动 Activity 在清单里是不是可缩放。
     *
     * `resizeMode` 是 ActivityInfo 的隐藏字段，公开 SDK 读不到，反射拿。
     * 0 = RESIZE_MODE_UNRESIZEABLE，正是"投到副屏会被系统拒绝、只能搬屏"
     * 的那一类（酷狗车机版、QQ 音乐车机版）。
     * 读失败一律按可缩放处理 —— 猜错成"不可缩放"会让正常应用白走自由窗口。
     */
    fun isResizeable(ctx: Context, pkg: String): Boolean = runCatching {
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return true
        val comp = intent.component ?: return true
        val ai = ctx.packageManager.getActivityInfo(comp, 0)
        ai.javaClass.getField("resizeMode").getInt(ai) != 0
    }.getOrDefault(true)

    /**
     * 当前有哪些 freeform 栈（Android 10 里一个 freeform 栈通常只放一个 task，id 可复用）。
     *
     * 解析 `am stack list`：每段以 `Stack id=NN` 开头，紧跟的 configuration 行里
     * 带 `mWindowingMode=freeform`。以前用 dumpsys 里 `Stack #N: ... mode=freeform`
     * 那行去 grep，这台 ROM 上根本打不出这种格式，结果永远是空集 —— 于是每次
     * 都误判成"没有自由窗口栈"，白白重建一遍。
     */
    fun freeformStacks(): Set<Int> {
        val out = RootShell.exec("am stack list 2>/dev/null", 15) ?: return emptySet()
        val result = HashSet<Int>()
        var cur = -1
        out.lineSequence().forEach { line ->
            Regex("^Stack id=(\\d+)").find(line)?.let {
                cur = it.groupValues[1].toInt()
            }
            if (cur >= 0 && line.contains("mWindowingMode=freeform")) result.add(cur)
        }
        return result
    }

    private data class TaskSlot(val taskId: Int, val bounds: List<Int>, val stackId: Int)

    /**
     * 取某个包在主屏上的所有 task，含各自当前 bounds 和所在栈。
     *
     * 用 `am stack list` 而不是 dumpsys：新版 ROM 的 dumpsys 里 Stack 段和 Task 段
     * 是分开的，grep 窗口很容易串到别的栈上；`am stack list` 每行就是
     * `taskId=635: pkg/cls bounds=[l,t][r,b]`，栈头是 `Stack id=NN`，顺序往下
     * 扫一遍就同时拿到两个层级，最省事也最稳。
     */
    private fun tasksOf(pkg: String): List<TaskSlot> {
        val out = RootShell.exec("am stack list 2>/dev/null", 15) ?: return emptyList()
        val stackRe = Regex("^(?:  )?Stack id=(\\d+)", RegexOption.MULTILINE)
        val taskRe = Regex(
            "taskId=(\\d+): (\\S+?)/(\\S*) bounds=\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]"
        )
        val result = ArrayList<TaskSlot>()
        var curStack = -1
        var pos = 0
        // 按出现顺序同时推进两个正则，谁先命中谁往下一步
        while (pos < out.length) {
            val sHead = stackRe.find(out, pos)
            val tHead = taskRe.find(out, pos)
            val next = listOfNotNull(sHead, tHead).minByOrNull { it.range.first } ?: break
            if (next === sHead) {
                curStack = sHead!!.groupValues[1].toInt()
                pos = sHead.range.last + 1
            } else {
                val v = tHead!!.groupValues
                if (v[2] == pkg) {
                    result.add(
                        TaskSlot(
                            v[1].toInt(),
                            listOf(v[4].toInt(), v[5].toInt(), v[6].toInt(), v[7].toInt()),
                            curStack
                        )
                    )
                }
                pos = tHead.range.last + 1
            }
        }
        return result
    }

    /**
     * 把一个应用以 freeform 方式放到指定矩形。
     *
     * 两个关键点，都踩过坑：
     *
     * 1. **必须带 `-S`。** 不带的话，应用若在主屏已有全屏 task，AMS 会把
     *    "启动"降级成"把那个 task 提到前台"，windowingMode 直接被忽略，
     *    结果还是全屏 —— 车机上酷狗第一次这样"自由窗口"失败了就是这个原因。
     *    `-S` 先杀进程再新建 task，windowingMode 才真正生效。
     * 2. **栈 id 不等于 task id。** 老实现拿 `Stack #N` 的 N 去 `am task resize`，
     *    对不上号，窗口永远停在级联默认位置（还会越出屏幕底边）。
     *    这里改成按包名找到真实 taskId 再 resize。
     *
     * 例外：应用**已经**在自由窗口里时不再 `-S`，只把它提到前台。
     * 音乐类应用被反复杀掉重启，播放会断，用户能立刻听出来。
     *
     * @return 成功返回该 task 的 id，失败返回 -1
     */
    /**
     * 确认 freeform 栈已经存在，且尺寸就是容器那块矩形。
     *
     * 这一步是"自由窗口别先全屏"的关键：栈没有尺寸时，新 task 会以整屏出生，
     * 等我们 `am task resize` 才收进来，中间那几百毫秒就是用户看到的全屏闪。
     * 先拿透明锚点把栈建出来、`am stack resize` 定好位，后启动的应用一出生
     * 就在格子里。
     */
    private fun ensureStack(l: Int, t: Int, r: Int, b: Int) {
        val have = freeformStacks()
        if (have.isNotEmpty()) {
            have.forEach { RootShell.exec("am stack resize $it $l $t $r $b", 8) }
            Log.i(TAG, "freeform 栈已存在 ${have}，尺寸校正到 $l,$t,$r,$b")
            return
        }
        RootShell.exec(
            "am start --windowingMode $MODE_FREEFORM -n 'com.example.carlauncher/.FreeformAnchor'",
            12
        )
        var waited = 0
        while (waited < 1600) {
            val s = freeformStacks()
            if (s.isNotEmpty()) {
                s.forEach { RootShell.exec("am stack resize $it $l $t $r $b", 8) }
                Log.i(TAG, "freeform 栈已建好 ${s}，尺寸 $l,$t,$r,$b")
                return
            }
            Thread.sleep(120)
            waited += 120
        }
        Log.w(TAG, "freeform 栈没建起来，退回先起后调")
    }
    fun launch(
        ctx: Context, pkg: String, cls: String?,
        l: Int, t: Int, r: Int, b: Int
    ): Int {
        appCtx = ctx.applicationContext
        if (!ensureEnabled()) {
            Log.w(TAG, "freeform 不可用，放弃")
            return -1
        }
        if (!SAFE.matches(pkg)) return -1
        val entry = (cls?.takeIf { SAFE.matches(it) })
            ?: ctx.packageManager.getLaunchIntentForPackage(pkg)?.component?.className
            ?: return -1
        if (!SAFE.matches(entry)) return -1

        val ffStacks = freeformStacks()
        val alive = tasksOf(pkg).firstOrNull { it.stackId in ffStacks }
        if (alive != null) {
            // 已经在自由窗口里跑着：只提前台 + 校正尺寸，别重启进程
            RootShell.exec("am start -n '$pkg/$entry' 2>&1 | tail -2", 12)
            Thread.sleep(200)
            resize(alive.taskId, l, t, r, b)
            Log.i(TAG, "复用在跑的自由窗口 $pkg task=${alive.taskId}")
            return alive.taskId
        }

        // 先把栈的尺寸摆好，再启动应用 —— 顺序反了就是"先全屏再收进来"
        runCatching { ensureStack(l, t, r, b) }

        val before = tasksOf(pkg).map { it.taskId }.toSet()
        // 只有这个应用已经开着一个全屏 task 时才需要 `-S`（先杀再建），否则
        // "启动"会被 AMS 降级成"把那个全屏 task 提到前台"，windowingMode 白写。
        // 没有全屏 task 时就不用杀 —— 车机高德 -S 之后要 20 秒才起得来，
        // 用户体感就是"点了半天没反应"。
        val needKill = tasksOf(pkg).any { it.stackId !in ffStacks }
        val startCmd = if (needKill)
            "am start -S --windowingMode $MODE_FREEFORM -f 0x08000000 -n '$pkg/$entry' 2>&1 | tail -3"
        else
            "am start --windowingMode $MODE_FREEFORM -f 0x08000000 -n '$pkg/$entry' 2>&1 | tail -3"
        val startOut = RootShell.exec(startCmd, 25)
        Log.i(TAG, "am start: $startOut")

        // 等新 task 出现。带 -S 时是冷启动，慢一点，最多等 8 秒。
        //
        // 判定不能只认"新 id"：应用自己是多 Activity 的（高德先起
        // UsbFillActivity 再跳 MainMapActivity），中间那一下 task 可能被复用、
        // 也可能瞬间换 id。所以同时接受"这个包当前 id 最大的 task"，
        // 只要它的 bounds 不是全屏，就说明 windowingMode 吃进去了。
        // 判定标准是**所在栈的模式**，不是 bounds。
        //
        // 网易云车机版就是反例：它老老实实接受 windowingMode=5，任务进了
        // freeform 栈，但窗口自己先铺满整屏（bounds=0,0,1280,720），要等我们
        // `am task resize` 才收进格子里。按 bounds 判会把它误判成"不吃
        // windowingMode"直接放弃 —— 而它其实是三个音乐应用里唯一能零闪进
        // 容器的那个。
        //
        // 反过来 QQ 音乐车机版（targetSdk 23）即使带 -S + windowingMode 5，
        // 也一律落在 fullscreen 栈，这种 1.5 秒内就能看出来，不必空等 8 秒。
        var tid = -1
        var waited = 0
        var sawFull = false
        // 车机高德这类冷启动要 10 秒以上，6 秒根本等不到新 task
        while (waited < 12000) {
            val slots = tasksOf(pkg)
            val fresh = slots.filter { it.taskId !in before }
            val cand = fresh.maxByOrNull { it.taskId } ?: slots.maxByOrNull { it.taskId }
            if (cand != null) {
                if (cand.stackId in freeformStacks()) {
                    tid = cand.taskId
                    break
                }
                sawFull = true
                if (waited >= 1500) break
            }
            Thread.sleep(400)
            waited += 400
        }
        if (tid < 0) {
            Log.w(TAG, if (sawFull) "任务落在全屏栈，$pkg 不吃 windowingMode" else "没等到新 task")
            // -2：还没看到 task，但也不是"落在全屏栈"。车机高德冷启动要 20 秒以上，
            // 这类应用交给调用方继续轮询（见 findFreeformTask），别一上来就判死。
            return if (sawFull) -1 else -2
        }

        resize(tid, l, t, r, b)
        Log.i(TAG, "freeform 就绪 $pkg task=$tid 目标=${l},${t},${r},${b} 实际=${boundsOf(tid)}")
        return tid
    }

    private fun scrW(ctx: Context): Int = ctx.resources.displayMetrics.widthPixels.takeIf { it > 0 } ?: 1280
    private fun scrH(ctx: Context): Int = ctx.resources.displayMetrics.heightPixels.takeIf { it > 0 } ?: 720

    /**
     * 调整某个 task 的位置和大小。
     *
     * `am task resize` 要求 task 已经完成布局，冷启动时第一次调常常被忽略，
     * 所以重试几次并读回实际 bounds 确认，别只看命令有没有报错。
     */
    fun resize(taskId: Int, l: Int, t: Int, r: Int, b: Int): Boolean {
        if (taskId < 0) return false
        val want = listOf(l, t, r, b)
        for (i in 0 until 4) {
            RootShell.exec("am task resize $taskId $l $t $r $b 2>&1", 10)
            Thread.sleep(220)
            if (boundsOf(taskId) == want) return true
        }
        Log.w(TAG, "resize 未生效 task=$taskId 目标=$want 实际=${boundsOf(taskId)}")
        return false
    }

    /** 读回该 task 当前的 bounds，格式 [l, t, r, b]；读不到返回 null */
    fun boundsOf(taskId: Int): List<Int>? {
        val out = RootShell.exec("am stack list 2>/dev/null | grep -o 'taskId=$taskId: [^ ]* bounds=\\[[^]]*\\]\\[[^]]*\\]'", 10)
            ?: return null
        val m = Regex("bounds=\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]").find(out) ?: return null
        return m.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
    }

    /** 这个包此刻有没有能收进容器的 task（在 freeform 栈里），没有返回 -1 */
    fun findFreeformTask(pkg: String): Int {
        if (!SAFE.matches(pkg)) return -1
        val stacks = freeformStacks()
        return tasksOf(pkg).filter { it.stackId in stacks }.maxByOrNull { it.taskId }?.taskId ?: -1
    }

    /**
     * 把自由窗口退到后台：只把 home 栈提到最前，不碰应用本身。
     *
     * 为什么不用"挪栈"：Android 10 的 ATMS 拒绝把 freeform task 移进 home 栈，
     * `am stack move-task <tid> 0 false` 一律抛
     * `IllegalArgumentException: Attempt to move task N to stack 0`；
     * 缩到 1×1、挪出屏幕也不行，系统会把 bounds 打回去、窗口照样占着屏。
     *
     * 发一次 HOME 键就够：home 栈被提到最上，freeform 栈整体让位，那个 task
     * 的 `visible` 变成 false —— 屏幕上看不到了，但进程、Activity、媒体会话
     * 全部还在，音乐照放。回来时 [bringToFront] 一次，窗口原地复现。
     */
    fun hideToBack(): Boolean {
        val out = RootShell.exec("input keyevent 3 2>&1", 8) ?: return false
        Log.i(TAG, "hideToBack: ${out.trim()}")
        return !out.contains("Exception")
    }

    /** 把已在后台的自由窗口应用重新提到前面（不重启进程，bounds 保持容器那块） */
    fun bringToFront(
        ctx: Context, pkg: String,
        l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0
    ): Boolean {
        if (!SAFE.matches(pkg)) return false
        val entry = ctx.packageManager.getLaunchIntentForPackage(pkg)?.component?.className
            ?: return false
        if (!SAFE.matches(entry)) return false

        RootShell.exec("am start -n '$pkg/$entry' 2>&1 | tail -2", 12)
        Thread.sleep(260)
        var slot = tasksOf(pkg).firstOrNull()
        // 不带 windowingMode 的 am start 有时会把 task 拽回全屏栈（高德实测如此），
        // 这时窗口就"先全屏一下"。判出来就用自由窗口方式重提一次。
        val blewUp = slot == null || (slot.bounds.size == 4 &&
            slot.bounds[0] <= 0 && slot.bounds[1] <= 0 &&
            slot.bounds[2] >= 1200 && slot.bounds[3] >= 700)
        if (blewUp) {
            Log.w(TAG, "bringToFront 被拉到全屏，改用自由窗口重提 $pkg")
            RootShell.exec(
                "am start --windowingMode $MODE_FREEFORM -f 0x08000000 -n '$pkg/$entry' 2>&1 | tail -2",
                12
            )
            Thread.sleep(340)
            slot = tasksOf(pkg).firstOrNull()
        }
        if (slot != null && r > l && b > t) resize(slot.taskId, l, t, r, b)
        Log.i(TAG, "bringToFront $pkg 完成 bounds=${slot?.bounds}")
        return slot != null
    }

    /**
     * 关掉某个 freeform 里的应用。
     *
     * 这台 ROM 的 `am` 没有 `task remove` 子命令（实测报
     * `Error: unknown command 'remove'`），v86 之前"长按运行栏关闭"其实只把
     * 图标抹掉、窗口还挂在屏上。改成按包名 force-stop：进程一停，task 和窗口
     * 都跟着没。
     */
    fun close(taskId: Int, pkg: String? = null): Boolean {
        var ok = false
        if (!pkg.isNullOrBlank() && SAFE.matches(pkg)) {
            RootShell.exec("am force-stop $pkg 2>&1", 8)
            ok = true
        }
        if (taskId > 0) {
            RootShell.exec("am stack remove-task $taskId 2>&1", 6)
        }
        return ok
    }
}
