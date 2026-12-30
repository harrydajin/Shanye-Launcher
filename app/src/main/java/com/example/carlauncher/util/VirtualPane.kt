package com.example.carlauncher.util

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.util.Log
import android.view.Surface

/**
 * 用「虚拟屏」做应用内分屏 —— 不碰系统 split-screen。
 *
 * 背景：这台车机（鼎微 TS10 / Android 10）的 am stack 里从来没有 split 栈，
 * `am start --windowingMode 3|4` 一律被降回 fullscreen。也就是说系统层面
 * 分屏能力是关的（config_supportsSplitScreenMultiWindow = false），
 * 再怎么调 am/AMS 都没用 —— 之前几版全卡在这里。
 *
 * 换一条路，也是同类产品（氢桌面 / 野菜桌面）的实际做法：
 *   1. `createVirtualDisplay` 造一块属于本进程的私有 display；
 *   2. `ActivityOptions.setLaunchDisplayId` 把目标应用启动到那块屏上；
 *   3. 那块屏的输出面就是我们自己的 TextureView，画面上直接看到对方在跑；
 *   4. 触摸用 root 的 `input -d <displayId>` 反向注入回去。
 *
 * 关键点在于 display 是 PRIVATE 的（不给 PUBLIC 标志），owner 就是本进程，
 * 所以「往自己的私有屏里启动别人的 Activity」是允许的，不需要任何系统签名。
 * 而系统 split 需要的 MANAGE_ACTIVITY_STACKS 反而是拿不到的。
 */
object VirtualPane {

    private const val TAG = "VirtualPane"

    class Session internal constructor(
        val display: android.view.Display,
        private val vd: VirtualDisplay
    ) {
        val id: Int get() = display.displayId

        /**
         * 屏上有没有内容。
         *
         * 由 [VirtualDisplay.Callback] 维护：屏上没有任何窗口往上画的时候，
         * 系统会把这块虚拟屏"暂停"（onPaused），有人画了再 onResumed。
         * 这是判断"容器黑了"最便宜的信号 —— 不 spawn 进程、不 dumpsys，
         * 只是一个系统回调。
         *
         * 注意它和"进程死没死"是两件事：进程还在、窗口被别人搬走/清掉，
         * 屏一样会空，这正是以前那块点不动的黑块。
         */
        @Volatile
        var noContent: Boolean = false

        fun resize(w: Int, h: Int, dpi: Int) {
            runCatching { vd.resize(w, h, dpi) }
                .onFailure { Log.w(TAG, "resize 失败", it) }
        }

        /**
         * 换输出面。全屏切换时 SurfaceView 尺寸归零、surface 被销毁，
         * 但屏里的应用不该跟着死：这里只把输出面摘掉 / 接回，display 与
         * 任务都保留，回来时画面直接续上。
         */
        fun setSurface(s: Surface?) {
            runCatching { vd.surface = s }
                .onFailure { Log.w(TAG, "setSurface 失败", it) }
        }

        fun release() {
            runCatching { vd.release() }
                .onFailure { Log.w(TAG, "release 失败", it) }
        }
    }

    /**
     * 这块屏是以什么身份建出来的，给界面诊断用。
     * "PUBLIC" = 系统把它当外接显示器，应用能被真正启动进来；
     * "PRIVATE" = 兜底，应用会被系统重定向回主屏，等于没进容器。
     */
    @Volatile
    var createFlags: String = ""

    /** 上一次启动失败时，root 进程那一路给的原因 */
    @Volatile
    var lastDaemonErr: String = ""

    /**
     * DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP。
     * API 29 起系统里就有这个标志，但直到 API 33 才在 SDK 里导出，
     * 所以这里直接写位值（1 shl 11 = 2048）。
     */
    private const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11

    /**
     * DisplayManager.VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH（1 shl 6）。
     *
     * 同样没在 android.jar 里导出，只能写位值。
     *
     * 这个标志决定虚拟屏在 DisplayDeviceInfo 里声明的触摸能力：
     * 不设它，VirtualDisplayAdapter 就给这块屏填 touch = TOUCH_NONE
     * （dumpsys display 里那行 "touch NONE" 就是它），输入系统于是
     * 不把这块屏当作可以接收触摸的目标 —— 往它上面注入的点击会被
     * 当成"无处可去"丢掉，而且不报错。
     * 设上之后屏会声明成 TOUCH_FINGER，注入才有落点。
     */
    private const val FLAG_SUPPORTS_TOUCH = 1 shl 6

    /**
     * 建屏。
     *
     * 关键是 PUBLIC：
     * ActivityStackSupervisor.getValidLaunchDisplayId() 里有一句
     *   if (displayContent.isPrivate()) return DEFAULT_DISPLAY;
     * 私有屏的启动请求会被原样改回主屏。只给 OWN_CONTENT_ONLY 建出来的屏，
     * 系统按"没有 PUBLIC 就是私有"处理（DisplayDeviceInfo.FLAG_PRIVATE），
     * 于是 am start --display N 回显成功、任务却落在 displayId=0。
     * 真机上实测到的 "没进容器（落在 displayId=0）" 就是这一句造成的。
     *
     * 补上 PUBLIC 之后系统把这块屏当外接显示器，启动请求才会落上去。
     * 万一某台 ROM 因为权限不放行，退回原来的私有屏，至少还能跑（只是进不去）。
     */
    fun create(
        ctx: Context,
        w: Int,
        h: Int,
        dpi: Int,
        surface: Surface,
        name: String = "CarPane"
    ): Session? {
        if (w <= 0 || h <= 0) return null
        PaneShell.init(ctx)
        val dm = ctx.getSystemService(DisplayManager::class.java) ?: return null

        // 三档，从最理想往下退：
        //
        //   PUBLIC + OWN_DISPLAY_GROUP —— 公开屏会被系统当成"外接显示器"，
        //     启动请求才不会像私有屏那样被 getValidLaunchDisplayId 改投主屏。
        //     而 OWN_DISPLAY_GROUP 是必须的：不加它，所有公开虚拟屏都归进
        //     default display group，同一个组里只有一块能拿到 focus，第二块
        //     （右边的格子）上的 task 就会被挤回 displayId=0 —— 左边进得去、
        //     右边进不去，差的正是这一条。
        //
        //   PUBLIC —— 拿不到独立分组时的退路，只用一块屏时没问题。
        //   OWN_CONTENT_ONLY —— 最次，应用会被启动回主屏，界面上会明说。
        val variants = intArrayOf(
            // 首档刻意不带 OWN_CONTENT_ONLY。这个标志的语义是"只显示屏主自己的内容"，
            // 系统在栈焦点变化时会把不属于屏主的 task 整块 reparent 回默认屏 ——
            // 高德每翻一个新页就被搬到主屏、整屏闪一下，正是它干的。
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                FLAG_OWN_DISPLAY_GROUP or
                FLAG_SUPPORTS_TOUCH,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                FLAG_OWN_DISPLAY_GROUP or
                FLAG_SUPPORTS_TOUCH,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                FLAG_SUPPORTS_TOUCH,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                FLAG_OWN_DISPLAY_GROUP,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        )
        // 屏"有没有内容"的系统回调。建屏时就要挂上：它只在这块屏被暂停/恢复时回调，
        // 平时一次开销都没有，是判"容器黑了"最便宜的信号。
        var ref: Session? = null
        val cb = object : VirtualDisplay.Callback() {
            override fun onPaused() {
                ref?.noContent = true
                Log.i(TAG, "虚拟屏无内容（paused）$name")
            }

            override fun onResumed() {
                ref?.noContent = false
                Log.i(TAG, "虚拟屏有内容（resumed）$name")
            }
        }
        for (f in variants) {
            val vd = runCatching {
                dm.createVirtualDisplay(name, w, h, dpi, surface, f, cb, null)
            }.onFailure { Log.w(TAG, "createVirtualDisplay flags=0x${f.toString(16)} 失败", it) }
                .getOrNull() ?: continue
            val pub = f and DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC != 0
            val grp = f and FLAG_OWN_DISPLAY_GROUP != 0
            val tch = f and FLAG_SUPPORTS_TOUCH != 0
            createFlags = when {
                pub && grp && tch -> "PUBLIC+组+触"
                pub && grp -> "PUBLIC+组"
                pub && tch -> "PUBLIC+触"
                pub -> "PUBLIC"
                else -> "PRIVATE"
            }
            Log.i(TAG, "虚拟屏就绪 $name id=${vd.display.displayId} $createFlags ${w}x$h@$dpi")
            // 有容器虚拟屏了：后台跑一轮真实跨屏启动探针，确认当前 ROM 的普通
            // startActivity(launchDisplayId) 能不能把页面送到这块屏，而不是只凭权限猜
            runCatching {
                com.example.carlauncher.nav.NavDeliveryProbe.ensureVerified(
                    ctx, vd.display.displayId
                )
            }
            return Session(vd.display, vd).also { s -> ref = s }
        }
        return null
    }

    /**
     * 把某个包启动到虚拟屏。
     *
     * 顺序是反的 —— 先走 root 的 `am start --display`：
     * AMS 的 SafeActivityOptions.checkPermissions 会校验 INTERNAL_SYSTEM_WINDOW，
     * 普通应用调 ActivityOptions.setLaunchDisplayId 直接抛 SecurityException
     * （模拟器实测：Caused by RemoteException at SafeActivityOptions.checkPermissions）。
     * shell(u0) 持有该权限，所以 root 这条路才是主力。
     * 拿不到 root 时再试公开 API，个别 ROM 会放行。
     */
    fun launchTo(
        ctx: Context,
        pkg: String,
        cls: String?,
        displayId: Int,
        bounds: android.graphics.Rect? = null
    ): Boolean {
        if (displayId < 0) return false
        PaneShell.init(ctx)
        val state = ContainerProbe.rawState(ctx)
        val standard = state == ContainerProbe.STATE_STANDARD
        val unknown = state == ContainerProbe.STATE_UNKNOWN
        // 能力检测证明当前 ROM 无需 Root 也能起容器时，先走标准跨屏启动，绝不先碰 su；
        // 尚未检测完成时同样先试标准路径，只有检测结论确认需要 Root 才走 Root
        if (!standard && !unknown && launchViaRoot(ctx, pkg, cls, displayId, bounds)) return true
        if (!standard && unknown && RootShell.isKnownRooted() &&
            launchViaRoot(ctx, pkg, cls, displayId, bounds)
        ) return true

        val target = cls ?: resolveEntry(ctx, pkg) ?: return false
        // 标准容器同样先确认多窗口开关（进程内读 Settings，无 Root；写失败不会触发 su）
        runCatching { ensureResizable() }
        if (startComponentOnDisplay(ctx, pkg, target, displayId, bounds)) {
            lastLaunchError = ""
            return true
        }
        lastLaunchError = "系统未允许启动到容器屏"
        // 标准路径失败时，仅当 Root 已确认可用才兜底，不做主动 su 探测
        return standard && RootShell.isKnownRooted() &&
            launchViaRoot(ctx, pkg, cls, displayId, bounds)
    }

    /** 用普通应用身份把 Activity 直接启动到指定 display（ActivityOptions.setLaunchDisplayId）。 */
    private fun startComponentOnDisplay(
        ctx: Context,
        pkg: String,
        cls: String,
        displayId: Int,
        bounds: android.graphics.Rect? = null
    ): Boolean {
        val intent = Intent().apply {
            setClassName(pkg, cls)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }
        val opts = android.app.ActivityOptions.makeBasic()
        return runCatching {
            opts.setLaunchDisplayId(displayId)
            if (bounds != null) runCatching { opts.setLaunchBounds(bounds) }
            ctx.startActivity(intent, opts.toBundle())
            true
        }.getOrDefault(false)
    }

    /** 最近一次往容器里启动应用的失败回显，界面上直接显示，别让人对着黑屏猜 */
    @Volatile
    var lastLaunchError: String = ""
        private set

    /**
     * 把 am / binder 的原始报错压成一句人话。
     *
     * 底层抛出来的是几十行 Java 堆栈（`at com.android.server.am...`），
     * 铺在格子的红条上既看不清也看不懂，用户只会觉得"又坏了"。
     * 判定规则只留几种真正会遇到的，其余截短；日志里仍然保留原文。
     */
    fun humanError(raw: String): String {
        if (raw.isBlank()) return ""
        val one = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty()
        return when {
            raw.contains("INTERACT_ACROSS_USERS") ||
                raw.contains("Permission Denial") ||
                raw.contains("SecurityException") ||
                raw.contains("Security exception") ->
                "系统不允许把它放进这一格（通常是没给 root 权限）。" +
                    "到 Magisk → 超级用户给「山野桌面」打开后重试，或者用全屏打开"
            raw.contains("does not exist") || raw.contains("Unable to find") ->
                "未安装这个应用"
            raw.contains("锁定") || raw.contains("resizeable") ->
                raw
            else -> one.take(60)
        }
    }

    @Volatile
    private var resizableOn = false

    @Volatile
    private var resizableTriedAt = 0L

    /**
     * 打开系统里那几个"允许不可缩放应用进多窗口"的开关。
     *
     * 车机应用（QQ 音乐车机版就是典型）在清单里写死
     * `resizeableActivity="false"`，系统据此认定它不能出现在非默认屏上，
     * 直接拒绝并弹「应用不支持在辅助显示屏上启动」。这是 ATMS 的固定检查，
     * 由谁发起都一样 —— 氢桌面走同一条路，同样被拒。
     *
     * 三个开关缺一不可：
     *   force_resizable_activities       把 isResizeable() 对所有包强制置真；
     *   enable_non_resizable_multi_window 专门放行"不可缩放应用进多窗口"这条，
     *                                    v7 只设了上一个，所以还是被拒；
     *   enable_freeform_support          给 --windowingMode 5 那条备用路兜底，
     *                                    这个要重启一次系统才生效。
     * ATMS 里挂了 SettingsObserver，前两个改完立即生效，不用重启。
     */
    fun ensureResizable() {
        if (resizableOn) return
        // 失败也歇一会儿：su 还没授权时这里会一路等到超时，每次都跑一遍
        // 会让"打开应用"从 1 秒变成好几分钟
        if (System.currentTimeMillis() - resizableTriedAt < 60_000L) return
        resizableTriedAt = System.currentTimeMillis()
        val ctx = PaneShell.context()
        val cr = ctx?.contentResolver
        fun flag(k: String): Int = runCatching {
            android.provider.Settings.Global.getInt(cr, k, 0)
        }.getOrDefault(0)
        val keys = listOf(
            "development_settings_enabled",
            "force_resizable_activities",
            "enable_non_resizable_multi_window",
            "enable_freeform_support"
        )
        if (keys.all { flag(it) == 1 }) {
            resizableOn = true
            return
        }
        // 先尝试进程内直接写 Settings.Global（系统授予 WRITE_SECURE_SETTINGS 时可用，完全不碰 shell）
        if (cr != null) {
            for (k in keys) {
                if (flag(k) == 1) continue
                runCatching { android.provider.Settings.Global.putInt(cr, k, 1) }
            }
        }
        if (keys.all { flag(it) == 1 }) {
            resizableOn = true
            Log.i(TAG, "多窗口开关（进程内）-> 已开启")
            return
        }
        // 其次走普通 shell（标准容器 / 有 WRITE_SECURE_SETTINGS 的 ROM）；非标准设备由 PaneShell 走 Root
        val script = "settings put global development_settings_enabled 1; " +
            "settings put global force_resizable_activities 1; " +
            "settings put global enable_non_resizable_multi_window 1; " +
            "settings put global enable_freeform_support 1; " +
            "echo \"fr=$(settings get global force_resizable_activities)" +
            " nw=$(settings get global enable_non_resizable_multi_window)" +
            " ff=$(settings get global enable_freeform_support)\""
        val after = PaneShell.execWrite(script, 12)?.trim()
        resizableOn = keys.all { flag(it) == 1 } ||
            (after?.contains("fr=1") == true && after.contains("nw=1"))
        Log.i(TAG, "多窗口开关 -> $after")
    }

    /**
     * 启动前预判：这个应用能不能被放进虚拟屏。
     *
     * 判不行的**不要启动**。因为系统对这类应用的处理不是"启动失败"，
     * 而是"照常启动，然后把它扔回主屏" —— 表现就是点一下绑定，应用
     * 立刻全屏弹出来把容器页盖住，用户以为界面崩了。
     *
     * 声明了可缩放的直接放行；声明不可缩放的，只有那两个多窗口开关真
     * 打开过才可能被系统强制放行。
     */
    /**
     * 不再用清单里的可缩放标记做静态拦截。
     *
     * 那个字段是清单原始值，未声明时恒为 false，而系统对 targetSdk>=24 的应用
     * 默认允许分屏 —— 用它拦截会把本来能进格子的应用直接挡在门外，比不拦更糟。
     * 现在改成"先启动，再看实际落在哪"：真的被系统弹回主屏的，记进 Prefs，
     * 下次在应用列表里标出来（见 Prefs.splitBad）。
     *
     * 这里保留成恒 true，只是为了让调用点不用改。
     */
    fun canEnterVirtualDisplay(ctx: Context, pkg: String, cls: String?): Boolean = true

    /** 当前开关状态，失败时显示在界面上，省得反复猜 */
    fun multiWindowFlags(): String {
        val ctx = PaneShell.context()
        val cr = ctx?.contentResolver
        if (cr != null) {
            val fr = runCatching {
                android.provider.Settings.Global.getInt(cr, "force_resizable_activities", 0)
            }.getOrDefault(0)
            val nw = runCatching {
                android.provider.Settings.Global.getInt(cr, "enable_non_resizable_multi_window", 0)
            }.getOrDefault(0)
            return "fr=$fr nw=$nw"
        }
        return PaneShell.execRead(
            "settings get global force_resizable_activities; settings get global enable_non_resizable_multi_window",
            6
        ).trim()
    }

    /**
     * 这个包的任务现在挂在哪些 display 上，返回去重后的 id 列表，比如 "22" 或 "0,22"。
     *
     * 以前用 `grep -B1 pkg | grep displayId | head -1`，只要这个包在主屏和虚拟屏
     * 各留过一个 task，就会把主屏那条先取到，于是明明已经在容器里，却报"落在
     * displayId=0"。这里把 am stack list 整个读回来自己配对：Stack 行记 displayId，
     * 段内任何一行出现包名就归到该 display，多出来的 id 全部保留。
     */
    /**
     * `am stack list` 的输出缓存。
     *
     * 这条命令要 fork 一个 app_process 去跑 Am，车机上 250–400ms。而"这个包
     * 在哪个屏上""它的 taskId 是多少"一次点击流程里要问两三遍，每次都重新
     * 跑就是白白多等一秒多 —— 用户能直接感觉到"点完应用要愣一下"。
     *
     * 给个几百毫秒的窗口：一次流程里只有第一次真去跑，后面的复用同一份快照。
     * `am start` 这种会改变状态的命令之后必须调 [invalidateStack]，
     * 否则后面读到的还是启动前的旧状态，会把"没进去"判成"进去了"。
     */
    @Volatile
    private var stackOut: String = ""

    @Volatile
    private var stackAt: Long = 0L

    fun invalidateStack() {
        stackAt = 0L
    }

    private fun stackList(ttlMs: Long): String {
        val now = System.currentTimeMillis()
        if (ttlMs > 0 && stackOut.isNotBlank() && now - stackAt < ttlMs) return stackOut
        var out = activityStacks()
        // dumpsys 这条读不出来时退回 am：格式旧，但至少有东西可用
        if (out.isBlank()) {
            out = PaneShell.execRead("am stack list 2>/dev/null", 10, fallbackOnEmpty = true)
        }
        if (out.isNotBlank()) {
            stackOut = out
            stackAt = now
        }
        return out
    }

    /**
     * 从 `dumpsys activity activities` 拼一份"栈 → 屏 → 里面的 task"清单，
     * 行格式照抄 `am stack list`，所有老解析器不用改。
     *
     * 为什么不直接读 `am stack list`：两者的 displayId 其实是一致的（实测
     * 容器屏的栈报 displayId=21、主屏的栈报 0，与这里的 Display # 分组逐条对得上），
     * 但 dumpsys 还额外给出"这块屏存在、只是上面没有栈"这个信息 ——
     * 容器的应用被侧拉走时，`am stack list` 里只剩下一排 displayId=0，看不出
     * 那块虚拟屏还在不在。判断"要不要补锚点"时需要这个区别。
     */
    private fun activityStacks(): String {
        val raw = PaneShell.execRead(
            "dumpsys activity activities 2>/dev/null | grep -E 'Display #|Stack #|TaskRecord\\{|keysPaused='",
            15,
            fallbackOnEmpty = true
        )
        if (raw.isBlank()) return ""
        val stackDisplay = LinkedHashMap<Int, Int>()
        val tasks = LinkedHashMap<Int, Array<Any>>() // tid -> [pkg, stackId, visible]
        var disp = -1
        var curTask = -1
        val reDisplay = Regex("""Display #(\d+)""")
        val reStack = Regex("""Stack #(\d+)""")
        val reTask = Regex("""\* TaskRecord\{[0-9a-f]+ #(\d+) A=(\S+).*StackId=(\d+) sz=(\d+)""")
        for (l in raw.lineSequence()) {
            val line = l.trim()
            if (line.startsWith("Display #")) {
                disp = reDisplay.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                curTask = -1
                continue
            }
            if (line.startsWith("Stack #")) {
                val sid = reStack.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                if (sid >= 0) stackDisplay[sid] = disp
                curTask = -1
                continue
            }
            if (line.startsWith("* TaskRecord{")) {
                val m = reTask.find(line)
                if (m == null) {
                    curTask = -1
                    continue
                }
                val tid = m.groupValues[1].toIntOrNull() ?: -1
                val pkg = m.groupValues[2]
                val sid = m.groupValues[3].toIntOrNull() ?: -1
                val sz = m.groupValues[4].toIntOrNull() ?: -1
                // sz=0 是历史空壳：进程早就没了，栈里只留个名字。
                // 按包名找 task 时挑中它，搬过去得到的是"搬成功但屏上还是黑"。
                if (tid > 0 && sz != 0) tasks[tid] = arrayOf(pkg, sid, false)
                curTask = if (sz == 0) -1 else tid
                continue
            }
            if (curTask > 0 && line.startsWith("keysPaused=")) {
                if (line.contains("visible=true")) {
                    tasks[curTask]?.set(2, true)
                }
            }
        }
        if (stackDisplay.isEmpty()) return ""
        val sb = StringBuilder()
        for ((sid, d) in stackDisplay) {
            sb.append("Stack id=").append(sid).append(" displayId=").append(d).append('\n')
            for ((tid, t) in tasks) {
                if ((t[1] as Int) != sid) continue
                val pkg = t[0] as String
                // 老解析器靠 "FreeformAnchor" 这个串认锚点栈，这里把类名补回去
                val comp = if (pkg.endsWith(".ffanchor")) "$pkg/.FreeformAnchor" else "$pkg/.Main"
                sb.append("  taskId=").append(tid).append(": ").append(comp)
                    .append(" visible=").append(t[2] as Boolean)
                    // **必须补这一截**：paneShows / verifyLanding 判"画的是不是它"看的是
                    // `topActivity=ComponentInfo{包名/`。这份清单是从 dumpsys 拼的，
                    // 本来只有 `taskId=NN: 包名/.Main`，没有 topActivity —— 于是那些判据
                    // 在正常态下永远"读不到"，一律落到兜底分支（老兜底返回 true，
                    // 也就是永远说"还在"，黑屏无人管）。这里按 task 自己的包名合成一行，
                    // 两条数据源（dumpsys 拼的 / am 原始输出）的格式就一致了。
                    .append(" topActivity=ComponentInfo{").append(pkg).append('/')
                    .append(comp).append("}\n")
            }
        }
        return sb.toString()
    }

    /**
     * 把系统的窗口焦点"撞"到这块虚拟屏上。
     *
     * 为什么需要：Android 10 的窗口焦点是**全局单份**的（WMS 的
     * `mTopFocusedDisplayId` 只有一个值），主屏的桌面 Activity 一直占着它，
     * 虚拟屏里应用的窗口 `hasFocus` 永远是 false。InputDispatcher 碰到这种
     * "目标窗口没焦点、但该应用有启动记录"的触摸，会挂起事件等它拿到焦点，
     * 十秒后按 ANR 丢弃 —— 表现就是画面完全正常、怎么点都没反应。
     *
     * 实测：注入一次事件并让它超时丢弃，系统会自己把焦点修过去
     * （logcat 里会出现 `WindowManager: Set focused app ... moveFocusNow=true
     * displayId=N`），之后所有注入立即生效、点击立刻跟手。
     *
     * 所以这里在应用进容器后主动撞一次，把那十秒耗在启动阶段，而不是耗在
     * 用户第一次点击上。只能撞一次：系统修好之后没必要再撞。
     */
    /**
     * 这个包的应用进程还在不在。
     *
     * 用途：复用常驻虚拟屏之前先确认应用没被系统回收。进程没了但 WindowState
     * 还挂在屏上时，界面是一片黑、而且注入会卡在
     * "the touched window's input channel is not registered"，
     * 看上去和最初的"点不动"一模一样，很容易误判。
     */
    fun isRunning(pkg: String): Boolean {
        if (!SAFE.matches(pkg)) return false
        // 第一优先：应用自身身份读 /proc（普通应用通常也能看到各进程 pid）
        val pid = PaneShell.execNoRoot("pidof $pkg 2>/dev/null", 4)
        if (!PaneShell.isPermissionDenied(pid)) {
            val txt = pid.orEmpty().trim()
            if (txt.split(Regex("\\s+")).any { it.toIntOrNull() != null }) return true
            if (txt.isNotEmpty()) return false
            // pidof 可能是部分精简 ROM 没有编进去，退回 ps（仍是非 Root）
            val ps = PaneShell.execNoRoot(
                "ps -A -o NAME 2>/dev/null | grep -c '^$pkg$'", 5
            )
            if (!PaneShell.isPermissionDenied(ps)) {
                val n = ps.orEmpty().trim().toIntOrNull()
                if (n != null) return n > 0
            }
        }
        // 只有应用身份确实被拒绝、且当前环境允许 Root 时才回退
        if (!PaneShell.rootFallbackAllowed()) return false
        val out = RootShell.exec("pidof $pkg 2>/dev/null", 4).orEmpty().trim()
        if (out.isNotEmpty()) return true
        val ps = RootShell.exec(
            "ps -A -o NAME 2>/dev/null | grep -c '^$pkg$'", 5
        ).orEmpty().trim()
        return ps.toIntOrNull()?.let { it > 0 } == true
    }

    fun warmFocus(displayId: Int) {
        if (displayId < 0) return
        Thread {
            // 屏刚建好那一刻，system_server 还没把它注册进输入系统，这时候撞是空撞
            // （实测会让"第一次点击"照样丢一次）。等一秒半再撞，命中率高得多。
            android.os.SystemClock.sleep(1500)
            if (DirectTouchInjector.isUsable()) {
                DirectTouchInjector.tap(displayId, 1, 1)
                Log.i("VirtualPane", "warmFocus display=$displayId -> direct")
                return@Thread
            }
            // 标准容器（无需 Root）且 Root 未授权时，不能用 su 兜底
            if (!PaneShell.rootFallbackAllowed()) {
                Log.i("VirtualPane", "warmFocus display=$displayId -> skip（标准模式无直注）")
                return@Thread
            }
            var out = RootShell.exec("input -d $displayId tap 1 1 2>&1", 14).orEmpty()
            // 撞失败（应用还在起、或屏刚就绪）就再撞一次，两次都没成也不纠缠：
            // 用户真点的时候系统那条超时自愈路径还在。
            if (out.contains("Exception") || out.contains("failed")) {
                android.os.SystemClock.sleep(800)
                out = RootShell.exec("input -d $displayId tap 1 1 2>&1", 14).orEmpty()
            }
            Log.i("VirtualPane", "warmFocus display=$displayId -> ${if (out.isBlank()) "ok" else "retry"}")
        }.apply { isDaemon = true }.start()
    }

    /** 停手多久之后把按键焦点还给主屏 */
    private const val KEY_BACK_DELAY_MS = 800L

    private val keyBackHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val keyBackJob = Runnable {
        // 只有"真的点到了主屏"才能把按键焦点拉回来：
        // `input -d 0 keyevent 0` 实测不管用（焦点还在虚拟屏上），必须是一次触摸。
        // 落点选 (1,1)——桌面左上角状态栏左侧的留白，没有任何可点目标，
        // 点它等于把手指在空白处按一下，不会误开东西。
        Thread {
            runCatching {
                if (DirectTouchInjector.isUsable()) {
                    DirectTouchInjector.tap(0, 1, 1)
                } else if (PaneShell.rootFallbackAllowed()) {
                    RootShell.exec("input -d 0 tap 1 1", 6)
                } else {
                    // 标准容器无直注且未授权 Root：跳过，不触发 su
                }
            }
            Log.i("VirtualPane", "按键焦点还给主屏")
        }.apply { isDaemon = true }.start()
    }

    /**
     * 手势结束后把**按键焦点**还给主屏。
     *
     * 为什么要还：容器里的应用能点得动，靠的是把触摸注入到虚拟屏；注入之后
     * 那块屏的窗口就成了"当前焦点窗口"，系统随后会把**返回键**也投给它。
     * 于是用户在桌面上按返回，实际是让高德自己返回（退搜索页 → 退主界面 →
     * 容器空掉），桌面那层"主页吞掉返回"根本没机会执行。
     *
     * 这里是 debounce 的：拖动地图时会连着来一串事件，只在真正停手 800ms 后
     * 才回抢一次，不会每个 MOVE 都去 fork 一个 input。
     */
    fun scheduleKeyFocusBack() {
        keyBackHandler.removeCallbacks(keyBackJob)
        keyBackHandler.postDelayed(keyBackJob, KEY_BACK_DELAY_MS)
    }

    fun whereIs(pkg: String): String {
        if (!SAFE.matches(pkg)) return ""
        val raw = stackList(600)
        if (raw.isBlank()) return ""
        val stackLine = Regex("""Stack id=\d+.*displayId=(\d+)""")
        val ids = LinkedHashSet<Int>()
        var cur = -1
        for (line in raw.lineSequence()) {
            val m = stackLine.find(line)
            if (m != null) {
                cur = m.groupValues[1].toIntOrNull() ?: -1
                continue
            }
            if (cur >= 0 && line.contains(pkg)) ids.add(cur)
        }
        return ids.joinToString(",")
    }

    /** where 是 whereIs 的返回，判断它是否包含某个 displayId */
    fun isOn(where: String, displayId: Int): Boolean =
        where.split(',').any { it.trim() == displayId.toString() }

    /**
     * 这块屏上**真的**画着这个应用吗。
     *
     * whereIs 只回答"这个包有没有 task 挂在这块屏上"，回答不了"画的是不是它"。
     * 容器屏上常年挂着一个我们自己的锚点界面（FreeformAnchor），系统把应用
     * 窗口搬到别处之后，task 还在、包名也匹配，但栈顶只剩那个空壳 ——
     * 画面一片黑，而 whereIs 看起来一切正常。
     *
     * 所以这里要看到 topActivity 的包名。
     *
     * 两个兜底的区别很要紧（这正是"容器黑了二十分钟、看门狗一直说没事"的原因）：
     *
     * - `stack list` 整份读空（shell 抖动、还没起）：返回 true，宁可不动。
     * - 这块屏在栈表里**出现过**，但没有任何一行是"我的界面在栈顶"：返回 false。
     *   实测最常见的一种死法就是这种形状 —— 应用被 force-stop 之后，容器屏的栈里
     *   只剩我们自己的锚点空壳，而且那一行**连 `topActivity=` 字段都没有**
     *   （`taskId=66: com.example.carlauncher/.FreeformAnchor ... visible=true`）。
     *   老的老实现在"没见过 topActivity 就当没事"，于是空壳被当成正常，
     *   看门狗永远不下判，黑块就一直黑着，连"已退出"都不给。
     * - 这块屏压根没出现在栈表里：返回 true（建屏/销毁的瞬间会这样，别乱判）。
     */
    fun paneShows(pkg: String, displayId: Int): Boolean {
        if (!SAFE.matches(pkg) || displayId < 0) return true
        // 用和 whereIs 同一份快照：判"在不在位"和"画的是不是它"永远是相邻两句，
        // 各查一次就是白多 0.6–1 秒。ttl=0 是上一版为了"绝不吃旧状态"，
        // 但回程路径上这两句紧挨着，同一份快照反而更准。
        val raw = stackList(600)
        if (raw.isBlank()) return true
        val stackLine = Regex("""Stack id=\d+.*displayId=(-?\d+)""")
        var cur = Int.MIN_VALUE
        var haveDisplay = false
        for (line in raw.lineSequence()) {
            val m = stackLine.find(line)
            if (m != null) {
                cur = m.groupValues[1].toIntOrNull() ?: Int.MIN_VALUE
                // 记录这块屏在不在栈表里：有屏但屏里没有我的窗口 = 黑屏，要报 false；
                // 连屏都不在表里 = 查不到，不能下判断。
                if (cur == displayId) haveDisplay = true
                continue
            }
            if (cur != displayId) continue
            if (!line.contains("topActivity=")) continue
            if (line.contains("ComponentInfo{$pkg/")) return true
        }
        return !haveDisplay
    }

    /**
     * 清掉应用在其他屏上的残留实例，保证容器屏上起来的是"活的那一个"。
     *
     * 为什么必须清：这个包如果已经在主屏留着窗口（典型场景是桌面进程重启后，
     * 系统把原虚拟屏上的 task 迁回了主屏），`am start --display N` **不会**
     * 把它搬过来，而是直接复用主屏那个 task —— 容器屏上什么也没起，TextureView
     * 停在上一帧的旧画面。用户看到的就是"容器里一个高德、全屏另一个高德"，
     * 其实是同一份窗口的两张皮：一张是真的，一张是残留。
     *
     * 先销毁旧窗口再在容器屏重起，虽然会重开一次界面，但容器里显示的一定是真的。
     */
    fun evictElsewhere(pkg: String, keepDisplayId: Int): Boolean {
        if (keepDisplayId < 0) return false
        // 进程都不在，也没有窗口可清。先探一眼（pidof 几十毫秒），
        // 比无条件 am force-stop 划算得多 —— 后者在这台 ROM 上要 5 秒，
        // 而冷启动时应用本来就还没起，这 5 秒纯属白等。
        if (!isRunning(pkg)) return false
        val where = whereIs(pkg)
        if (where.isBlank()) return false
        if (isOn(where, keepDisplayId)) return false
        Log.i(TAG, "清掉其他屏上的残留 $pkg（display=$where），准备在 $keepDisplayId 重起")
        PaneShell.forceStop(PaneShell.context(), pkg)
        runCatching { Thread.sleep(400) }
        invalidateStack()
        return true
    }

    /**
     * 在指定屏上给"接住 task"的空栈占个位，返回那个 stack id。
     *
     * 为什么需要：`am stack move-task` 只能搬进**已经存在的** stack。容器里的
     * 应用被搬去主屏之后，虚拟屏上那个 stack 就空了、被系统销毁，于是回桌面
     * 时没有栈可以搬回来 —— 只能杀掉应用重开（状态全丢）。
     *
     * 先用一个透明、不接收触摸的占位 Activity 把栈建出来（窗口模式指定 fullscreen，
     * 免得在这台 ROM 上以 freeform 小窗出生），搬完它自己 1.5 秒后退出。
     */
    /** displayId -> 锚点 stack id。查过一次就记住，来回切换不必再查表 */
    private val anchorCache = HashMap<Int, Int>()

    /**
     * 容器那块屏现在的栈号，没建过返回 -1。
     *
     * 投递深度链接时要带上它：系统会在这个栈里找目标实例、走 onNewIntent，
     * 不会先把 task 切到主屏前台再处理（那一下就是"整屏被地图顶掉"）。
     *
     * 必须现查：缓存里记的栈很可能已经被系统回收、号码被别的栈复用。
     * 指错栈的后果不是"没跳页"，而是系统把那个栈连同里面的应用一起搬到主屏 ——
     * 用户看到的就是整块屏幕变成地图。查询结果有 1.5 秒复用窗口，一次点击只查一次。
     */
    fun paneStack(displayId: Int): Int {
        if (displayId <= 0) return -1
        val dump = stackList(1500)
        if (dump.isNotBlank()) {
            val live = stackOfAnchor(dump, displayId).takeIf { it > 0 }
                ?: firstStackOn(dump, displayId)
            if (live > 0) {
                anchorCache[displayId] = live
                return live
            }
        }
        return anchorCache[displayId] ?: -1
    }

    /** 某块屏上第一个非 home 栈（没有就 -1） */
    private fun firstStackOn(dump: String, displayId: Int): Int {
        if (dump.isBlank() || displayId < 0) return -1
        for (line in dump.lineSequence()) {
            val s = Regex("""^Stack id=(\d+) displayId=(-?\d+)""").find(line.trim()) ?: continue
            val sid = s.groupValues[1].toIntOrNull() ?: -1
            val disp = s.groupValues[2].toIntOrNull() ?: -1
            if (sid > 0 && disp == displayId) return sid
        }
        return -1
    }

    fun anchorStack(displayId: Int, timeoutMs: Long = 4000): Int {
        if (displayId < 0) return -1
        // 已经有常驻锚点就直接用它：栈一直是活的，搬 task 进来不会触发重建。
        anchorStackOf(displayId)?.let { anchorCache[displayId] = it; return it }
        startAnchor(displayId)
        val until = android.os.SystemClock.elapsedRealtime() + timeoutMs
        // 开机后的头几秒，虚拟屏还在 ATMS 注册过程中，`am start --display`
        // 会被当成"目标屏不存在"直接吞掉（回显也可能是 Starting，但任务掉了）。
        // 以前只发一次，被吞就干等到超时、然后判定"容器屏建不出栈"——
        // 断电重启后高德放不进容器，大半是从这一步开始的。现在每隔一段时间
        // 补发一次，最多补两次。
        var retries = 0
        var nextRetry = android.os.SystemClock.elapsedRealtime() + 900
        while (android.os.SystemClock.elapsedRealtime() < until) {
            android.os.SystemClock.sleep(260)
            anchorStackOf(displayId)?.let { anchorCache[displayId] = it; return it }
            if (retries < 2 && android.os.SystemClock.elapsedRealtime() >= nextRetry) {
                Log.i(TAG, "锚点栈还没出来，补发一次 start display=$displayId [#${retries + 1}]")
                startAnchor(displayId)
                retries++
                nextRetry = android.os.SystemClock.elapsedRealtime() + 1200
            }
        }
        return -1
    }

    private fun startAnchor(displayId: Int) {
        val ctx = PaneShell.context()
        // 标准容器：直接进程内 startActivity(launchDisplayId)，不经过 su / am
        if (PaneShell.isStandard() && ctx != null) {
            if (startComponentOnDisplay(
                    ctx,
                    "com.example.carlauncher",
                    "com.example.carlauncher.FreeformAnchor",
                    displayId
                )
            ) {
                Log.i(TAG, "锚点(标准直启) display=$displayId")
                return
            }
        }
        // 标准容器直启失败时，如果系统允许应用身份执行 am，也可以走一条普通 sh；
        // 不主动触发 su；只有此前已授权 Root 才允许兜底
        if (PaneShell.isStandard()) {
            val out = PaneShell.execNoRoot(
                "am start --display $displayId --windowingMode 1 " +
                    "-n com.example.carlauncher/.FreeformAnchor 2>&1", 10
            )
            if (out != null && out.contains("Starting:") && !PaneShell.isPermissionDenied(out)) {
                Log.i(TAG, "锚点(非Root am) display=$displayId")
                return
            }
            if (!RootShell.isKnownRooted()) {
                Log.w(TAG, "标准容器无法起锚点 display=$displayId，且未授权 Root")
                return
            }
        }
        RootShell.exec(
            "am start --display $displayId --windowingMode 1 " +
                "-n com.example.carlauncher/.FreeformAnchor",
            10
        )
    }

    /**
     * 提前给某块屏建好锚点栈（后台做）。
     *
     * 从全屏回容器时要有这么一个空栈兜住 task。等用户按 HOME 那一刻才建，
     * 起锚点、等栈就绪要走一秒多；屏一建好就先备着，回程就只剩一次搬移。
     *
     * 顺带把**主屏**的锚点栈也备出来：主屏平时只有 home 栈（id=0，不能当
     * 搬迁目标），第一次切全屏时宿主手里没有主屏栈号，只能靠守护进程临时
     * 起锚点撑一个。提前备好，之后来回切两边都有现成栈号，谁都不用兜底。
     */
    fun prewarmPaneStack(displayId: Int) {
        if (displayId < 0) return
        Thread {
            android.os.SystemClock.sleep(600)
            anchorStack(displayId)
            prewarmMainStack()
        }.apply { isDaemon = true; name = "pane-prewarm" }.start()
    }

    /** 主屏（display 0）的锚点栈，没备好就备一个。失败不影响任何现有路径 */
    private fun prewarmMainStack() {
        if ((anchorCache[0] ?: -1) > 0) return
        runCatching {
            stackOfAnchor(freshDump(), 0)?.takeIf { it > 0 }?.let {
                anchorCache[0] = it
                Log.i(TAG, "主屏锚点栈预热 stack=$it")
                return
            }
            val st = anchorStack(0, 3000)
            if (st > 0) Log.i(TAG, "主屏锚点栈新建 stack=$st")
            else Log.i(TAG, "主屏锚点栈没建出来，切全屏时交给守护进程")
        }
    }

    /** 某块屏上锚点所在的 stack id（没有就 null） */    fun anchorStackOf(displayId: Int): Int? {
        if (displayId < 0) return null
        // 给个短 TTL：等栈就绪时是 260ms 一轮的轮询，每轮都 fork 一次 `am`
        // 会在开机最忙的那几秒堆出十几个 app_process。350ms 的窗口不影响
        // "刚建好的栈立刻被看到"，但把开销砍掉一半。
        val raw = stackList(350)
        var cur = -1
        var disp = -1
        for (line in raw.lineSequence()) {
            val s = Regex("""Stack id=(\d+).*displayId=(\d+)""").find(line)
            if (s != null) {
                cur = s.groupValues[1].toIntOrNull() ?: -1
                disp = s.groupValues[2].toIntOrNull() ?: -1
                continue
            }
            if (cur > 0 && disp == displayId && line.contains("FreeformAnchor")) return cur
        }
        return null
    }

    /** 把 task 搬进指定 stack（同一台设备内跨屏搬，系统允许；home stack 除外） */
    fun moveTask(
        taskId: Int,
        stackId: Int,
        allowAmFallback: Boolean = true,
        toTop: Boolean = true
    ): Boolean {
        if (taskId <= 0 || stackId <= 0) return false
        // 1) 非 Root：应用身份直接 am stack move-task（需要 MANAGE_ACTIVITY_STACKS；
        //    系统授予该能力时全程不碰 su / root 守护进程）
        if (PaneShell.nonRootMoveSupported()) {
            val out = PaneShell.execNoRoot(
                "am stack move-task $taskId $stackId $toTop 2>&1", 10
            )
            val ok = out != null && !PaneShell.isPermissionDenied(out) &&
                !out.contains("Exception") && !out.contains("Error")
            if (ok) {
                invalidateStack()
                Log.i(TAG, "moveTask(no-root am) $taskId -> stack $stackId")
                return true
            }
            PaneShell.markNonRootMoveFailed(out)
            Log.w(
                TAG,
                "moveTask(no-root am) 失败 $taskId -> stack $stackId: " +
                    out.orEmpty().lineSequence().firstOrNull().orEmpty().take(100)
            )
        }
        // 2) Root 快路：常驻守护进程 binder 直调（只在需要 Root 的设备上启用）
        if (!PaneShell.isStandard() && InputDaemon.ready &&
            InputDaemon.moveToStack(taskId, stackId)
        ) {
            invalidateStack()
            Log.i(TAG, "moveTask(binder) $taskId -> stack $stackId")
            return true
        }
        if (!allowAmFallback) {
            // 快路用的 stackId 来自内存缓存，栈被系统回收时会秒拒
            // （"No stack for stackId=NN"）。这时候再拿 am 去撞同一个 id，
            // 只是白等 1.2–1.5 秒——直接认输，让调用方重新查表拿新栈。
            Log.i(TAG, "moveTask 快路栈已失效 $taskId -> stack $stackId，直接查表")
            invalidateStack()
            return false
        }
        // 3) Root am 兜底：仅标准容器已授权 Root 或非标准设备允许时执行
        if (!PaneShell.rootFallbackAllowed()) {
            Log.i(TAG, "moveTask 无可用搬运通道（非Root权限不足且未授权Root）")
            return false
        }
        val out = RootShell.exec(
            "am stack move-task $taskId $stackId $toTop 2>&1", 12
        ).orEmpty()
        invalidateStack()
        val ok = !PaneShell.isPermissionDenied(out) &&
            !out.contains("Exception") && !out.contains("Error")
        Log.i(TAG, "moveTask(am) $taskId -> stack $stackId ok=$ok ${out.take(120)}")
        return ok
    }

    /** 某个包在某块屏上的 task id；不在那块屏上返回 -1 */
    fun taskIdOn(pkg: String, displayId: Int): Int {
        if (!SAFE.matches(pkg) || displayId < 0) return -1
        val raw = stackList(0)
        if (raw.isBlank()) return -1
        var disp = -1
        for (line in raw.lineSequence()) {
            val s = Regex("""Stack id=(\d+).*displayId=(\d+)""").find(line)
            if (s != null) {
                disp = s.groupValues[2].toIntOrNull() ?: -1
                continue
            }
            if (disp != displayId) continue
            val t = Regex("""taskId=(\d+): (\S+)""").find(line) ?: continue
            // 行格式是 "taskId=935: com.xx.yy/com.xx.yy.MainActivity"，取斜杠前那段才是包名
            if (t.groupValues[2].substringBefore('/') == pkg) return t.groupValues[1].toIntOrNull() ?: -1
        }
        return -1
    }

    /**
     * 把容器里那个应用搬到主屏，变成真正的全屏窗口。
     *
     * 这不是"再启动一个"：搬的是同一个 task，进程、界面状态、导航进度全都留着。
     * 主屏是全屏栈，所以窗口会从 762×608 变成 1280×720 —— 用户要的"全屏更流畅"
     * 就是原生窗口这份流畅，而不是把虚拟屏的画面放大。
     */
    /**
     * 上一次"搬到主屏全屏"成功搬过去的 taskId。
     *
     * 回程必须搬**同一个** task。回到桌面时容器应用被桌面挡在后面，
     * 它的 task 是 visible=false，而这一台机器上还常留着一个历史僵尸 task
     * （同名包、display 0、也不可见），按"包名找 task"会挑错，搬错就多出一份。
     */
    @Volatile
    private var lastMovedTask = 0

    /** 容器里那个应用当前的 taskId（启动/落位时记下），去程用它直接搬，省一次查表 */
    @Volatile
    private var lastPaneTask = 0

    /**
     * 拉一次最新的栈快照，并写进缓存，让同一次操作里的几处解析共用。
     *
     * 这台机器上 `am stack list` 一次就要 0.6–1 秒（am 是 JVM，启动为主）。
     * 以前"去程/回程"每一步各查一次，来回四五次，光是查表就三四秒。
     * 现在一次查完，在内存里解析完再动手。
     */
    private fun freshDump(): String {
        val out = stackList(0)
        if (out.isNotBlank()) {
            stackOut = out
            stackAt = System.currentTimeMillis()
        }
        return out
    }

    /** 从快照里取某块屏上锚点所在的 stack */
    private fun stackOfAnchor(dump: String, displayId: Int): Int {
        if (displayId < 0 || dump.isBlank()) return -1
        var cur = -1
        var disp = -1
        for (line in dump.lineSequence()) {
            val s = Regex("""Stack id=(\d+).*displayId=(\d+)""").find(line)
            if (s != null) {
                cur = s.groupValues[1].toIntOrNull() ?: -1
                disp = s.groupValues[2].toIntOrNull() ?: -1
                continue
            }
            if (cur > 0 && disp == displayId && line.contains("FreeformAnchor")) return cur
        }
        return -1
    }

    /** 从快照里取某块屏上某包的 task */
    private fun taskOf(dump: String, pkg: String, displayId: Int): Int {
        if (dump.isBlank() || displayId < 0) return -1
        var disp = -1
        for (line in dump.lineSequence()) {
            val s = Regex("""Stack id=(\d+).*displayId=(\d+)""").find(line)
            if (s != null) {
                disp = s.groupValues[2].toIntOrNull() ?: -1
                continue
            }
            if (disp != displayId) continue
            val t = Regex("""taskId=(\d+): (\S+)""").find(line) ?: continue
            if (t.groupValues[2].substringBefore('/') == pkg) {
                return t.groupValues[1].toIntOrNull() ?: -1
            }
        }
        return -1
    }

    /** 从快照里取某包可见的那个 task（任意屏），没有可见的就取最后一个 */
    private fun taskVisible(dump: String, pkg: String): Int {
        if (dump.isBlank()) return -1
        var any = -1
        var visible = -1
        for (line in dump.lineSequence()) {
            val l = line.trim()
            if (!l.startsWith("taskId=")) continue
            val t = Regex("""taskId=(\d+): (\S+)""").find(l) ?: continue
            if (t.groupValues[2].substringBefore('/') != pkg) continue
            val id = t.groupValues[1].toIntOrNull() ?: continue
            any = id
            if (l.contains("visible=true")) visible = id
        }
        return if (visible > 0) visible else any
    }

    /** 从守护进程的回包 "OK 1237 t=1 ms=19" 里取出 taskId（没有就给 0） */
    private fun taskIdOfReply(r: String?): Int {
        if (r.isNullOrBlank()) return 0
        val m = Regex("""^\s*OK\s+(\d+)""").find(r) ?: return 0
        return m.groupValues[1].toIntOrNull() ?: 0
    }

    fun toMainScreen(pkg: String, fromDisplayId: Int): Boolean {
        if (fromDisplayId < 0) return false
        // 用户要的是全屏：先撤掉落点守护，否则守护线程会在 0.8 秒内把它拽回容器。
        // 搬失败再把守护恢复，别让应用漂在主屏上没人管。
        val guard = pkg.isNotBlank() && InputDaemon.ready && !PaneShell.isStandard()
        if (guard) InputDaemon.guardOn(pkg, -1)
        fun bail(msg: String): Boolean {
            if (guard) InputDaemon.guardOn(pkg, fromDisplayId)
            Log.i(TAG, msg)
            return false
        }
        // 主路：不认栈号，让守护进程按"屏"搬。
        //
        // 为什么不再先用栈号快路：实测这块 ROM 每搬一次，源栈就空、被系统回收，
        // 目标屏的锚点栈也跟着重建 —— 主屏栈实测 20 → 21 → 22、容器屏 15 → 21 → 23，
        // 一轮一变。于是"记住栈号"这条路永远慢一步：先拿旧号撞一次
        // `No stack for stackId`，再退回守护进程。撞的那一下白花 20–40ms，
        // 而且缓存永远是废的。守护进程的 B 命令只需要"task + 屏"，
        // 自己读内存栈快照、没有栈就先撑一个，实测 23–45ms 稳定搬完。
        // 缓存可能过期（应用重启后 task 换号）。校正不在这里做：把包名一起交给
        // 守护进程，它读的是现成的内存栈快照，顺手就把 taskId 换成真的并发回来。
        // 宿主自己查一次要 fork dumpsys，实测多花 300ms 上下。
        val fastTid = lastPaneTask
        if (InputDaemon.ready && !PaneShell.isStandard()) {
            moving = true
            val sid = InputDaemon.bringToDisplaySid(fastTid, 0, pkg, fromDisplayId)
            releaseMovingLater()
            if (sid != 0) {
                if (sid > 0) anchorCache[0] = sid
                // 顺手更新记忆：应用重启换了号，下一次直接用新的
                val real = InputDaemon.lastMovedTaskId
                if (real > 0) {
                    if (real != lastPaneTask) {
                        Log.i(TAG, "taskId 已变：$lastPaneTask -> $real（守护进程按包名校正）")
                    }
                    lastPaneTask = real
                    lastMovedTask = real
                } else {
                    lastMovedTask = fastTid
                }
                Log.i(TAG, "toMainScreen(daemon) $pkg task ${InputDaemon.lastMovedTaskId} -> display 0 stack $sid")
                return true
            }
            Log.i(TAG, "toMainScreen daemon 没搬动，试栈号快路 $pkg")
        }
        // 守护进程不在时才有意义的快路：栈号缓存命中就直接搬一条。
        val fastStack = anchorCache[0] ?: -1
        if (fastTid > 0 && fastStack > 0) {
            moving = true
            val ok = moveTask(fastTid, fastStack, allowAmFallback = false)
            releaseMovingLater()
            if (ok) {
                lastMovedTask = fastTid
                Log.i(TAG, "toMainScreen(快路) $pkg task $fastTid -> stack $fastStack")
                return true
            }
            Log.i(TAG, "toMainScreen 快路失败，回退查表 $pkg")
            anchorCache.remove(0)
        }
        var dump = freshDump()
        var tid = taskOf(dump, pkg, fromDisplayId)
        // 容器里刚起来的应用可能还在落位，给它一小段重试机会；查到就立刻搬，
        // 不再固定干等 1.3 秒。
        val until = android.os.SystemClock.elapsedRealtime() + 1500
        while (tid <= 0 && android.os.SystemClock.elapsedRealtime() < until) {
            android.os.SystemClock.sleep(200)
            dump = freshDump()
            tid = taskOf(dump, pkg, fromDisplayId)
        }
        if (tid <= 0) {
            return bail("toMainScreen：$pkg 不在 display=$fromDisplayId 上，跳过")
        }
        val st = stackOfAnchor(dump, 0).takeIf { it > 0 }?.also { anchorCache[0] = it }
            ?: anchorStack(0)
        if (st <= 0) {
            return bail("toMainScreen：主屏建不出栈，跳过")
        }
        moving = true
        val ok = moveTask(tid, st)
        releaseMovingLater()
        if (ok) {
            lastMovedTask = tid
            // 别忘了记 taskId：下一次去程的快路就靠它。只记 lastMovedTask 的话，
            // 回程一成功就把 lastMovedTask 清零，下一轮又变成"没缓存、查表"。
            lastPaneTask = tid
        } else if (guard) {
            InputDaemon.guardOn(pkg, fromDisplayId)
        }
        return ok
    }

    /**
     * 搬完以后后台把 [moving] 放回去。
     *
     * 以前是在调用线程里 sleep 几百毫秒再放开，等于把这段时间加到用户的
     * 等待上；其实用户要的画面早就过去了，只有 keepOn 需要知道
     * "这段时间别插手"。
     */
    private fun releaseMovingLater(ms: Long = 1200) {
        Thread {
            android.os.SystemClock.sleep(ms)
            moving = false
        }.apply { isDaemon = true; name = "move-release" }.start()
    }

    /** 把它从主屏搬回容器屏（同一个 task，画面接着上一帧继续，不是重启） */
    fun backToPane(pkg: String, paneDisplayId: Int): Boolean {
        if (paneDisplayId < 0) return false
        // 快路：去程搬过去的 task 和容器屏的锚点栈都还记着，直接搬，
        // 省掉一次 0.8–1 秒的 `am stack list` 查表。
        val rememberedFast = lastMovedTask
        val cachedStack = anchorCache[paneDisplayId] ?: -1
        // 回容器成功后把落点守护登记回去（去程时撤掉过），防止它又被弹到主屏
        fun landed(): Boolean {
            if (pkg.isNotBlank() && InputDaemon.ready && !PaneShell.isStandard()) {
                InputDaemon.guardOn(pkg, paneDisplayId, lastPaneTask)
            }
            // 搬过去不等于搬对了。这台机器上容器屏常驻一个我们自己的锚点空壳
            // （同名包、sz=0），按包名找 task 很容易挑到它：binder 回话说搬成功，
            // 屏上却还是一块黑。所以这里必须再确认一次"真有窗口画在这块屏上"，
            // 不是就返回失败，让上层继续走"正经启动"那条路。
            return runCatching { paneShows(pkg, paneDisplayId) }.getOrDefault(true)
        }
        // 主路：先用 dumpsys 的"屏 → 栈"清单定好落点，再走 binder 把 task 搬进去。
        //
        // 为什么不再让守护进程"按屏搬"：它读的是 StackInfo.displayId，而这台 ROM
        // 上虚拟屏的栈一律读成 0，于是它挑中的是主屏的栈 —— 高德被搬进主屏，
        // 用户看到的就是"点一下按钮，整块屏幕变成地图"。屏→栈的映射只有
        // `dumpsys activity activities` 的 `Display #N` 分组是准的。
        val paneDump = stackList(1200)
        val paneStackNow = (stackOfAnchor(paneDump, paneDisplayId).takeIf { it > 0 }
            ?: firstStackOn(paneDump, paneDisplayId).takeIf { it > 0 }) ?: -1
        if (paneStackNow > 0) {
            anchorCache[paneDisplayId] = paneStackNow
            val guessTid = if (rememberedFast > 0) rememberedFast else lastPaneTask
            if (guessTid > 0) {
                moving = true
                val ok = moveTask(guessTid, paneStackNow, allowAmFallback = false)
                releaseMovingLater()
                if (ok) {
                    lastMovedTask = 0
                    lastPaneTask = guessTid
                    Log.i(TAG, "backToPane(栈快路) $pkg task $guessTid -> display $paneDisplayId stack $paneStackNow")
                    return landed()
                }
            }
        } else {
            // 容器屏上一个栈都没有：没人接得住它，先把锚点撑出来
            Log.i(TAG, "backToPane：容器屏没有栈，补建锚点 display=$paneDisplayId")
            anchorStack(paneDisplayId, 4000)
        }
        // 守护进程不在时才走：记住的栈号还有效就直接一条 binder 搬完
        if (rememberedFast > 0 && cachedStack > 0) {
            moving = true
            val ok = moveTask(rememberedFast, cachedStack, allowAmFallback = false)
            releaseMovingLater()
            if (ok) {
                lastMovedTask = 0
                lastPaneTask = rememberedFast
                Log.i(TAG, "backToPane(快路) $pkg task $rememberedFast -> stack $cachedStack")
                return landed()
            }
            Log.i(TAG, "backToPane 快路失败，回退查表 $pkg")
            anchorCache.remove(paneDisplayId)
        }
        // 一次查表拿全：是否已在容器屏、该搬哪个 task、容器屏的锚点栈。
        // 以前这里分四五次查，每次 0.6–1 秒，回程大半时间花在查表上。
        val dump = freshDump()
        if (taskOf(dump, pkg, paneDisplayId) > 0) return landed()
        val remembered = lastMovedTask
        var tid = if (remembered > 0 && dump.contains("taskId=$remembered:")) {
            remembered
        } else {
            taskVisible(dump, pkg)
        }
        if (tid <= 0) {
            Log.i(TAG, "backToPane：找不到 $pkg 的 task，跳过")
            return false
        }
        val st = stackOfAnchor(dump, paneDisplayId).takeIf { it > 0 }?.also {
            anchorCache[paneDisplayId] = it
        } ?: anchorStack(paneDisplayId)
        if (st <= 0) {
            Log.i(TAG, "backToPane：容器屏建不出栈，跳过")
            return false
        }
        moving = true
        val ok = moveTask(tid, st)
        // 搬完别立刻放开 keepOn：它 400ms 一轮，正好会在搬迁余波里
        // 看见 task 还在主屏，再搬一次，又拉出第二份 task。
        releaseMovingLater()
        if (ok) {
            lastMovedTask = 0
            lastPaneTask = tid
        }
        Log.i(TAG, "backToPane $pkg task $tid -> stack $st ok=$ok")
        return if (ok) landed() else false
    }

    /** 这个 taskId 现在还在栈表里吗 */
    private fun taskAlive(taskId: Int): Boolean {
        val out = stackList(0)
        if (out.isBlank()) return false
        return out.lineSequence().any {
            it.trim().startsWith("taskId=$taskId:")
        }
    }

    /**
     * 把一个 task 强行标成可缩放，再让 am 复用它挪进 displayId。
     *
     * 返回挪过去的 taskId；拿不到 task 或没挪成就返回 -1，由调用方走后面的路。
     */
    private fun bootstrapResizeable(ctx: Context, pkg: String, entry: String, displayId: Int): Int {
        var tid = findTask(pkg)

        // 已经在目标屏上：直接复用，什么都不用做
        if (tid > 0 && isOn(whereIs(pkg), displayId)) return tid

        // 应用在清单里锁死 resizeableActivity=false 时，直投一定被系统弹回主屏
        // （还会先弹一句"不支持在辅助显示屏上启动"）。这个判断走本地的
        // PackageManager，几毫秒；先做掉，就不必白等两轮直投轮询。
        val direct = runCatching {
            val ai = ctx.packageManager.getActivityInfo(
                android.content.ComponentName(pkg, entry), 0
            )
            // resizeMode 在公开 SDK 里是隐藏字段，用反射读；读不到就按"能分屏"处理
            val mode = ai.javaClass.getField("resizeMode").getInt(ai)
            mode != 0 // 0 = RESIZE_MODE_UNRESIZEABLE
        }.getOrDefault(true)

        if (direct) {
            // 一步直投。
            //
            // 关键在 `-S`：它让"停掉旧进程 + 起新任务"在 AMS 里是同一次事务。
            // 不加 -S 时，如果这个应用在主屏已经有 task，`am start --display N`
            // 会先把那个 task 拉到前台（用户看到的就是全屏闪一下），再把它搬进格子。
            // 只试一次：两次的意义在于"命令行参数被吞"这种偶发情况，
            // 但这台机器上每次失败都要等 settledOn 走满（1.2s）+ am 退出的时间，
            // 酷狗这种必然失败的会白等两三秒，用户看到的就是"点了没反应"。
            val pre = if (tid > 0) "am task resizeable $tid 2 >/dev/null 2>&1; " else ""
            PaneShell.execWrite(
                "${pre}am start --display $displayId -S -n '$pkg/$entry' >/dev/null 2>&1",
                12
            )
            invalidateStack()
            if (settledOn(pkg, displayId, 900)) return findTask(pkg)
        }

        // 兜底：先让应用在主屏起来拿到 task，把它标成可缩放，再整体搬进虚拟屏。
        //
        // 两个关键点：
        //   1. 整条链放在**一次** shell 里跑完。Kotlin 每步都调一次
        //      `am stack list`，这台机器上单次就要一秒多，一轮下来能拖二十秒；
        //   2. 搬屏用 `am stack move-task`，不再用第二次 `am start --display`。
        //      后者会再走一遍 ATMS 的"不可缩放应用不放行"检查，等于把已经
        //      拿到手的 task 又送回去被拒一次 —— 之前那 9 秒和那句
        //      「应用不支持在辅助显示屏上启动」都是这么来的。
        PaneShell.execWrite(
            """
            am start -n '$pkg/$entry' >/dev/null 2>&1
            sleep 0.6
            tid=${'$'}(am stack list 2>/dev/null | grep -o "taskId=[0-9]*: $pkg" | head -1 | grep -o "[0-9]*")
            [ -n "${'$'}tid" ] && am task resizeable ${'$'}tid 2 >/dev/null 2>&1
            sid=${'$'}(am stack list 2>/dev/null | grep "displayId=$displayId" | grep -o "Stack id=[0-9]*" | head -1 | grep -o "[0-9]*")
            [ -n "${'$'}tid" ] && [ -n "${'$'}sid" ] && am stack move-task ${'$'}tid ${'$'}sid true >/dev/null 2>&1
            echo "tid=${'$'}tid sid=${'$'}sid"
            """.trimIndent(),
            30
        )
        invalidateStack()

        // 搬屏是毫秒级的，给 900ms 复核足够
        Thread.sleep(900)
        invalidateStack()
        if (isOn(whereIs(pkg), displayId)) return findTask(pkg)
        return -1
    }

    /** 轮询确认应用确实落在目标屏上，并且没有被它自己再跳回主屏 */
    private fun settledOn(pkg: String, displayId: Int, budgetMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + budgetMs
        while (System.currentTimeMillis() < deadline) {
            if (isOn(whereIs(pkg), displayId)) {
                // 入口 Activity 里用 new task 重开的应用会"路过"目标屏再跳回主屏，
                // 所以命中之后隔一小会儿复检一次。
                Thread.sleep(320)
                invalidateStack()
                if (isOn(whereIs(pkg), displayId)) return true
            }
            Thread.sleep(280)
        }
        return false
    }

    /**
     * 彻底离开容器：撤销 root 守护的"拉回容器屏"登记，再把 task 还原成主屏全屏。
     *
     * 容器格被删除、或首页版式不再有容器时必须调用：只清 AppPanes 状态不够，
     * 守护进程还记着这个包要留在旧虚拟屏，下一次全屏拉起会被它立刻拽回那块
     * 已经没人显示的屏，表现就是"点导航没法全屏"。
     * 阻塞调用（会跑 am 查询/搬栈），请放在后台线程。
     */
    /** 只撤销“把应用按在容器屏”的守护登记，不动 task（用于容器格被删后先静默退场） */
    fun releaseContainerGuard(pkg: String) {
        if (pkg.isBlank() || !SAFE.matches(pkg)) return
        runCatching {
            if (InputDaemon.ready && !PaneShell.isStandard()) InputDaemon.guardOn(pkg, -1)
        }
    }

    fun leaveContainer(ctx: Context?, pkg: String, bringToFront: Boolean = false) {
        if (pkg.isBlank() || !SAFE.matches(pkg)) return
        releaseContainerGuard(pkg)
        runCatching { restoreTask(ctx, pkg, bringToFront) }
    }

    /**
     * 把被塞进格子的 task 还原成普通的全屏 task。
     *
     * 必须做，原因有两条：
     *
     * 1. `am task resizeable <id> 2` 是**永久**改属性，改完不会自己回来。
     * 2. 虚拟屏被 release 时，系统会把这个屏上的 task 搬回默认屏，但**保留
     *    它在格子里的 bounds**。于是之后从桌面点这个应用，它一出来就只有
     *    格子那么大 —— 那不是"还在分屏"，是窗口真的只有 886×664。
     *
     * 顺序不能反：先 resize 回全屏，再改回不可缩放。反过来的话，改属性会
     * 让 AMS 按旧的 bounds 再排一次布局，白改。
     *
     * 没 root 或这个包没 task 时安静返回，不抛。
     */
    fun restoreTask(ctx: Context?, pkg: String, bringToFront: Boolean = false): Boolean {
        if (!SAFE.matches(pkg)) return false
        var tid = findTask(pkg)
        if (tid <= 0) return false
        // 顺手把缓存修正过来：这里查到的是真实 task，下次点"全屏"直接用
        if (tid != lastPaneTask) {
            Log.i(TAG, "还原时刷新缓存 taskId：$lastPaneTask -> $tid")
            lastPaneTask = tid
        }

        // ★ 这一步是「反复进出容器之后点不动」的真正解法。
        //
        // 只改 bounds 是不够的：task 依旧挂在马上就要销毁的虚拟屏 displayId 上，
        // 虚拟屏一 release，上面的窗口并不跟着消失 —— 它们变成挂在已销毁
        // displayId 上的僵尸 WindowState，还会继续占着该屏的窗口焦点。
        // 实测能堆到十几个，`am force-stop` 甚至 `kill -9` 都清不掉，只有重启
        // 系统才干净。之后进来的应用窗口分不到焦点，InputDispatcher 就把事件
        // 挂起、十秒后丢弃，表现为"画面正常、怎么点都没反应"。
        //
        // 把 task 搬回主屏的 standard stack（放到底部，不抢前台）之后，窗口会
        // 跟着 task 迁移回 display 0，虚拟屏上不会再留残留。
        //
        // 这台 Android 12 车机上主屏桌面的 home 栈 id=0，但
        // `moveTaskToStack(task, 0)` 会抛 "Attempt to move task to stack 0"，
        // 所以优先走 root 守护进程的 B 命令：它会自己找/补建主屏的非 home 栈
        // 再搬。守护不可用时再退回 am（只往 id>0 的可搬栈里放）。
        var moved = false
        if (InputDaemon.ready && !PaneShell.isStandard()) {
            val sid = runCatching {
                InputDaemon.bringToDisplaySid(tid, 0, pkg, -1)
            }.getOrDefault(0)
            if (sid != 0) {
                moved = true
                InputDaemon.lastMovedTaskId.takeIf { it > 0 }?.let { tid = it }
                Log.i(TAG, "还原 task=$tid $pkg -> display 0 stack $sid (daemon)")
            } else {
                Log.i(TAG, "还原 task=$tid $pkg 守护没搬动，回退非Root/Root am")
            }
        }
        if (!moved) {
            val targetStack = movableMainStack()
            if (targetStack > 0) {
                moved = moveTask(tid, targetStack, allowAmFallback = true, toTop = bringToFront)
                if (moved) Log.i(TAG, "还原 task=$tid $pkg -> 主屏标准栈 $targetStack")
            }
        }

        val w = ctx?.resources?.displayMetrics?.widthPixels?.takeIf { it > 0 } ?: 1280
        val h = ctx?.resources?.displayMetrics?.heightPixels?.takeIf { it > 0 } ?: 720
        // 这两步同样依赖 MANAGE_ACTIVITY_STACKS：标准容器没这个非Root能力时别白跑 sh
        if (!PaneShell.isStandard() || PaneShell.nonRootMoveSupported()) {
            PaneShell.execWrite("am task resize $tid 0 0 $w $h 2>&1", 8)
            PaneShell.execWrite("am task resizeable $tid 0 2>&1", 6)
        }
        Log.i(TAG, "还原 task=$tid $pkg -> ${w}x$h moved=$moved")
        return moved
    }

    /**
     * 桌面自己所在的那个 stack（display 0 上的 standard stack）。
     *
     * 为什么不用固定 id：这台车机上它见过 40、54 等好几个值，每次开机都可能变。
     * 唯一稳定的是「里面装着 com.example.carlauncher 的那个」，按这个来找。
     */
    private fun movableMainStack(): Int {
        // 走缓存快照：这里紧跟在 findTask 之后，两者问的是同一份栈表，
        // 再跑一次 am 只是白等 0.6–1 秒。
        val out = stackList(600)
        if (out.isBlank()) return -1
        var cur = -1
        var curDisplay = -1
        var firstStandard = -1
        var desktopStack = -1
        for (raw in out.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("Stack id=")) {
                cur = line.substringAfter("Stack id=").substringBefore(" ").toIntOrNull() ?: -1
                curDisplay = Regex("displayId=(-?\\d+)")
                    .find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                if (cur > 0 && curDisplay == 0 && firstStandard < 0) firstStandard = cur
            } else if (line.startsWith("taskId=") && cur > 0 && curDisplay == 0) {
                // home 栈（id=0）不能作为 move-task 目标，只认 id>0 的标准栈；
                // 桌面包的普通 task 以 "com.example.carlauncher/" 开头，锚点包不会命中。
                if (line.contains("com.example.carlauncher/")) desktopStack = cur
            }
        }
        // 桌面自己所在的非 home 栈优先；否则退而求其次用主屏上任意标准栈
        return if (desktopStack > 0) desktopStack else firstStandard
    }

    /** 从全量 stack 列表里找这个包**真正在画界面**的那个 taskId；找不到返回 -1 */
    private fun findTask(pkg: String): Int {
        val out = stackList(600)
        if (out.isBlank()) return -1
        var tid = -1
        var visibleTid = -1
        var aliveTid = -1
        for (raw in out.lineSequence()) {
            val line = raw.trim()
            if (!line.startsWith("taskId=")) continue
            val id = line.substringAfter("taskId=").substringBefore(":").toIntOrNull() ?: continue
            if (id <= 0 || !line.contains("$pkg/")) continue
            tid = id
            if (line.contains("visible=true")) visibleTid = id
            // 栈顶是这个包的 activity 才算"活的"。容器屏上常年挂着我们自己的
            // FreeformAnchor 空壳：它的 task 也带这个包名、也 visible=true，
            // 但画的是桌面锚点，搬过去就是一块黑。
            if (line.contains("ComponentInfo{$pkg/")) aliveTid = id
        }
        // 优先级：真在画界面的 > visible 的 > 最后一个。
        return when {
            aliveTid > 0 -> aliveTid
            visibleTid > 0 -> visibleTid
            else -> tid
        }
    }

    /** root 身份直接 am start --display；成功与否看 am 自己的回显 */
    private fun launchViaRoot(
        ctx: Context,
        pkg: String,
        cls: String?,
        displayId: Int,
        bounds: android.graphics.Rect? = null
    ): Boolean {
        if (!SAFE.matches(pkg)) {
            lastLaunchError = "包名不合法：$pkg"
            return false
        }
        // 没 root 就别往下试：虚拟屏、把应用塞进格子、触摸注入全靠 root。
        // 硬跑只会在格子里刷出一串 SecurityException 堆栈，用户根本看不懂，
        // 还以为是"桌面坏了"。这里直接给一句人话，调用方照常退回全屏打开。
        if (!RootShell.isRooted(ctx)) {
            lastLaunchError =
                "内嵌这格需要 root 权限。到 Magisk → 超级用户里给「山野桌面」打开，" +
                    "重进桌面就能用；不授权的话请用全屏打开"
            return false
        }
        // 注入进程要 root 才能起，启动本身要几百毫秒，放后台，且失败后一段时间内不再重试；
        // 标准容器不会走到这里（只有已授权 Root 兜底时才来），仍不主动预热 root 守护
        if (!PaneShell.isStandard()) InputDaemon.warmUp(ctx)
        // 先确保系统允许把"不可缩放"的应用放进非默认屏，否则下面一定被拒
        runCatching { ensureResizable() }

        val entry = cls?.takeIf { SAFE.matches(it) } ?: resolveEntry(ctx, pkg) ?: run {
            lastLaunchError = "这个包没有可启动的入口：$pkg"
            return false
        }
        if (!SAFE.matches(entry)) {
            lastLaunchError = "入口类名不合法：$entry"
            return false
        }

        // 预判：跑起来才会被扔回主屏，那时候再救就晚了 —— 它已经把容器页盖住了。
        // 判不行就不启动，直接告诉用户为什么。
        if (!canEnterVirtualDisplay(ctx, pkg, entry)) {
            // 说清楚是谁在拦，别再提那个其实不生效的开关：
            // 拦人的是应用自己在清单里写的 resizeableActivity=false，
            // Android 10 遇到这种应用会把 launchDisplayId 静默改回主屏。
            lastLaunchError = "「$pkg」锁定了全屏，进不了格子。换一个支持分屏的应用"
            return false
        }

        // ---- 第 0 选择：root 的 `am start --display`，一次落到目标屏 ----
        //
        // 实测这条在本 ROM 上最干净：进程从零起来就落在目标屏，不存在"先起在主屏
        // 再搬过去"的窗口。binder 直调虽然省一次 fork，但它在 AMS 上退化成
        // "先启动再搬屏"，碰上冷启动慢的应用（高德 9.5 首启 5–8 秒）就会搬空：
        // 搬的那一刻 task 还没登记，搬不到 → 判定没落位 → 放弃，用户看到的就是
        // "一打开就退出"。先试这条，落位了直接返回；起来了但还没落位也返回，
        // 剩下的交给 keepOn 轮询 —— 绝不在这里重复启动第二份。
        if (RootShell.isRooted(ctx)) {
            val out = runCatching {
                RootShell.exec("am start --display $displayId -n '$pkg/$entry' 2>&1 | tail -3", 20)
            }.getOrNull().orEmpty()
            val started = out.contains("Starting:") || out.contains("Activity not started")
            if (!started) {
                Log.w(TAG, "am --display 没启动起来：${out.lineSequence().firstOrNull()}")
            } else {
                var probe = 0
                while (probe < 4) {
                    // 冷启动要时间，头一拍等长一点，后面补探
                    android.os.SystemClock.sleep(if (probe == 0) 2600L else 1800L)
                    probe++
                    if (runCatching { paneShows(pkg, displayId) }.getOrDefault(false)) {
                        lastLaunchError = ""
                        lastDaemonErr = "OK(am --display)"
                        Log.i(TAG, "am --display 直落成功 $pkg -> display $displayId（第 $probe 探）")
                        if (InputDaemon.ready && !PaneShell.isStandard()) InputDaemon.guardOn(pkg, displayId)
                        return true
                    }
                }
                lastLaunchError = ""
                lastDaemonErr = "OK(am --display，落点待搬)"
                Log.i(TAG, "am --display 已启动但没落位，交给 keepOn $pkg")
                if (InputDaemon.ready && !PaneShell.isStandard()) InputDaemon.guardOn(pkg, displayId)
                return true
            }
        }

        // ---- 第一选择：让常驻 root 进程直接 binder 调 AMS ----
        //
        // 为什么不用 `am start --display`：那是 fork 一个 JVM 去跑 Am 类，
        // 命令行参数在真机 ROM 上被吞过一次又一次（任务反复落回 displayId=0）。
        // 这里 uid=0 直接调 IActivityManager.startActivity，launchDisplayId
        // 写在 ActivityOptions 的 Bundle 里原样送进 AMS —— 系统应用自己启动
        // 应用走的就是这条路，中间没有命令行解析这一层。
        if (!PaneShell.isStandard() && InputDaemon.ensure(ctx)) {
            // 目标栈：优先用预热好的缓存，查不到才现查（现查要跑一次 am，一秒级）
            val sid = anchorCache[displayId]
                ?: runCatching { anchorStack(displayId, 1500) }.getOrDefault(-1)
            // 有栈就让守护进程"启动即搬运"：窗口还没贴上去就已经在容器里了，
            // 主屏上不会出现哪怕一帧。没有栈就退化成纯启动，后面 keepOn 再搬。
            val r = if (sid > 0)
                InputDaemon.startInStack(pkg, entry, displayId, sid, bounds)
            else
                InputDaemon.start(pkg, entry, displayId, bounds)
            // "no-task" 也是启动已经发出去了，只是守护进程没能第一时间认出 taskId——
            // 这时候**不能再走下一条启动路径**，否则等于把应用再拉一次；交给 keepOn 轮询即可。
            if (r != null && (r.startsWith("OK") || r.contains("no-task"))) {
                lastLaunchError = ""
                lastDaemonErr = "OK($r)"
                Log.i(TAG, "binder 直调启动成功 $pkg -> display $displayId [$r]")
                // 让它一直待在容器里：开机早期虚拟屏的栈不稳，栈被回收时系统会把
                // task 整体弹回主屏，一次性校验抓不住（见 InputDaemon.guardOn）
                if (!PaneShell.isStandard()) InputDaemon.guardOn(pkg, displayId, taskIdOfReply(r))
                return true
            }
            lastDaemonErr = r ?: "root 进程无应答"
            Log.w(TAG, "binder 直调失败：$r / ${InputDaemon.lastWarn}")
        } else {
            lastDaemonErr = if (PaneShell.isStandard()) "标准容器跳过 Root 守护，改走非 Root 兜底"
            else "root 进程没起来：" + InputDaemon.lastWarn.ifBlank { "su 未授权或 dex 未部署" }
            Log.w(TAG, lastDaemonErr)
        }

        // ---- 第二选择：把 task 标成可缩放，再让它进副屏 ----
        //
        // 只有守护进程不可用（su 没授权、dex 部署失败）才会走到这里。
        //
        // 注意这条路**会先把应用在主屏拉起来**：`bootstrapResizeable` 内部要么
        // `am start --display`（这台 ROM 上会被吞，落主屏满屏），要么兜底走
        // "先主屏起、再 move-task"。所以必须铺帘子 —— 这是全流程里唯一真的
        // 会让用户看见全屏应用的地方。
        com.example.carlauncher.ui.LoadingCurtain.show(ctx, pkg)
        val tid = bootstrapResizeable(ctx, pkg, entry, displayId)
        if (tid > 0) {
            lastLaunchError = ""
            lastDaemonErr = "OK(task=$tid)"
            Log.i(TAG, "resizeable+move 成功 $pkg -> display $displayId [task=$tid]")
            return true
        }

        fun tryStart(flags: String): String? = RootShell.exec(
            "am start --display $displayId $flags -n '$pkg/$entry' 2>&1 | tail -4",
            15
        )

        // 清理旧 task 交给 am 的 -S（见下面各档），不再在这里单独 force-stop：
        // 分开做的话，中间那几百毫秒里带保活服务的应用会被重新拉起，
        // 等于刚清完又被占回去。

        /**
         * am 的成功回显是 "Starting: Intent {…}"。
         * 但有一句必须单独判掉：**"Activity not started, its current task has been
         * brought to the front"** —— 这句意味着应用被拉到主屏那个已有 task 上了，
         * 根本没进我们这块屏。以前把它当成成功，界面就表现为"点了没进容器、
         * 全屏打开了"，然后用户以为是容器坏了。
         */
        /**
         * am 的"成功"有两种回显，都必须认：
         *
         *   1. `Starting: Intent {…}` —— 新起了一个 task；
         *   2. `Warning: Activity not started, its current task has been brought
         *      to the front` —— 这个应用在主屏已经有 task，系统会把那个 task
         *      **整体搬到 --display 指定的屏上**。
         *
         * 第 2 条实测过（模拟器 API30）：先在主屏开 Settings 得到
         * taskId=879 bounds=[0,0][1280,720]，再 `am start --display 21`，
         * 出来的就是这句警告，而 879 变成了 displayId=21 bounds=[0,0][886,664]。
         * 也就是说它不但成功，还是最理想的情况 —— 应用不重启、状态全保留。
         *
         * 之前这里把第 2 条判成失败，于是走兜底：退回主屏全屏打开。
         * 用户看到的"一点绑定立马强制全屏"，根子在这一行，跟权限无关。
         *
         * 真正要判死的是下面这些：Error / Exception / 包不存在。
         */
        fun ok(out: String?): Boolean = out != null &&
            (out.contains("Starting:") || out.contains("Activity not started")) &&
            !out.contains("Error") &&
            !out.contains("Exception") &&
            !out.contains("does not exist")

        // 走到这里说明前面两条快路（复用 task / 守护进程直调）都没走通，只能用 am
        // 硬起。这台 ROM 的 am 会忽略 --display，应用先满屏出现在主屏上，再被
        // keepOn 搬进容器 —— 这一下用户看得见。铺块帘子挡住，落到容器后由 keepOn 撤。
        com.example.carlauncher.ui.LoadingCurtain.show(ctx, pkg)

        // 一档：-S 让 am 自己先 force-stop 再启动，这两步在 AMS 里是同一个事务，
        // 中间没有"被杀掉又自己活过来"的缝。之前在外面单独 force-stop 再启动，
        // 有保活服务的应用会在那几百毫秒里被重新拉起，等于白清。
        val plain = tryStart("-S")
        if (ok(plain)) {
            lastLaunchError = ""
            Log.i(TAG, "普通启动成功 $pkg -> display $displayId")
            return true
        }

        // 二档：再叠 MULTIPLE_TASK，强制开一个新 task 而不是复用主屏那个
        val multi = tryStart("-S -f 0x08000000")
        if (ok(multi)) {
            lastLaunchError = ""
            Log.i(TAG, "MULTIPLE_TASK 启动成功 $pkg -> display $displayId")
            return true
        }

        // 三档：自由窗口模式，系统对它的多窗口检查宽松一档
        val free = tryStart("-S -f 0x08000000 --windowingMode 5")
        if (ok(free)) {
            lastLaunchError = ""
            Log.i(TAG, "freeform 启动成功 $pkg -> display $displayId")
            return true
        }

        val flags = multiWindowFlags()
        // 把 am 的原始回显整段留在界面上：到底是"被拒绝"、"不支持该 display"，
        // 还是压根没认 --display，只有这行原文能区分。
        lastLaunchError = (listOfNotNull(plain, multi, free)
            .joinToString(" | ")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString(" ")
            .take(140)
            .ifBlank { "am start 没有任何回显" }) +
            " [" + flags + "] root=" + lastDaemonErr.take(60)
        Log.w(TAG, "am start 失败 display=$displayId pkg=$pkg\n[plain]\n$plain\n[multi]\n$multi\n[free]\n$free")
        return false
    }

    /**
     * 守住落点：把「自己跑回主屏」的 task 反复搬回虚拟屏。
     *
     * 为什么要这个：酷狗这类应用启动时先起一个 Splash，再用
     * FLAG_ACTIVITY_NEW_TASK 起真正的首页。后一步在虚拟屏上会被 ATMS 拒掉
     * （应用自己声明了不可缩放），于是它整段跳回主屏 —— 用户看到的就是
     * 「先全屏、还弹一句不支持辅助显示屏，然后才回到容器里」。
     *
     * 关掉这个跳转是不可能的（代码在别人包里），但落点是可改的：
     * task 一旦落到 display 0，就 `am stack move-task` 搬回虚拟屏那个栈，
     * 全程几百毫秒，用户几乎看不到。启动后盯 8 秒足够覆盖这类二次跳转。
     */
    /**
     * 正在"手动搬 task"（进全屏 / 回容器）期间置真。
     *
     * [keepOn] 是启动阶段用来抓"应用自己跳回主屏"的。它一看到同包 task 不在
     * 目标屏就会搬回来 —— 而用户主动点运行栏进全屏时，task 本来就要去主屏，
     * 两者会打架，结果是同一个包被搬出两份 task。这里做一把互斥锁。
     */
    @Volatile
    var moving = false

    /**
     * 桌面刚回来、正在把全屏应用搬回容器的那段时间为真。
     *
     * [moving] 只管到"搬运命令前后"，而回程还要先等桌面 resume、等 TextureView
     * 接上尺寸，这中间有一两秒的空档。容器的落点自愈逻辑恰好在这个空档里跑，
     * 看到应用还在主屏就当作"跑了"去 force-stop 重开 —— 这就是"从全屏退回
     * 容器，应用会重启"的真正来源。搬运全程都置真，自愈逻辑看到就绕开。
     */
    @Volatile
    var paneBusy = false

    /**
     * 容器应用正以主屏原生窗口全屏运行。
     *
     * 这段时间里，容器虚拟屏上本来就没有这个应用的窗口（task 在主屏），
     * 容器的两处落点自愈如果按"不在本屏"处理，就会 force-stop 重开，
     * 表现为"进全屏的一瞬间应用重启了"。全屏态期间一律跳过自愈。
     */
    @Volatile
    var zoomed = false

    /**
     * 正以主屏全屏方式运行的容器应用包名（进程级，不是 Activity 级）。
     *
     * 为什么放进程级：按 HOME 回桌面时，系统有可能把桌面 Activity 重新拉一个
     * 实例出来（实测 task 换了号），Activity 里的 paneZoomState 回到 false，
     * 回程逻辑就再也不触发 —— 应用留在主屏、容器格子黑着。
     * 这个字段跟着进程走，Activity 重建也能读到"有个应用还在全屏态"。
     */
    @Volatile
    var zoomedPkg: String? = null

    fun keepOn(pkg: String, displayId: Int, budgetMs: Long = 15000) {
        if (displayId <= 0 || !SAFE.matches(pkg)) return
        Thread {
            val deadline = System.currentTimeMillis() + budgetMs
            var moves = 0
            var first = true
            var gap = 120L
            // 容器屏上还没有栈的一轮里，补建一次（后台做，别卡住下面的轮询）
            var anchorAsked = false
            while (System.currentTimeMillis() < deadline && moves < 5) {
                // 第一次只等一小下：应用刚被拉起来时，窗口在主屏上是"容器尺寸"
                // 待着的（launchBounds），搬得越快，用户越看不到它。后面几轮
                // 是盯着应用自己跳回主屏，间隔逐轮放大 —— 预算从 8 秒放到 15 秒
                // （开机后冷启动的高德要十几秒才把窗口落稳），但查询次数不能跟着涨。
                android.os.SystemClock.sleep(gap)
                first = false
                gap = (gap + 300).coerceAtMost(1500)
                if (moving || paneBusy || zoomed) continue
                val raw = stackList(0)
                if (raw.isBlank()) continue
                var targetStack = -1
                var curDisplay = -1
                var taskId = -1
                var taskDisplay = -1
                for (l in raw.lineSequence()) {
                    val line = l.trim()
                    if (line.startsWith("Stack id=")) {
                        curDisplay = Regex("displayId=(-?\\d+)")
                            .find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                        if (curDisplay == displayId) {
                            targetStack = line.substringAfter("Stack id=")
                                .substringBefore(" ").toIntOrNull() ?: -1
                        }
                    } else if (line.startsWith("taskId=") && line.contains("$pkg/")) {
                        val id = line.substringAfter("taskId=").substringBefore(":").toIntOrNull() ?: -1
                        if (id > 0) {
                            taskId = id
                            taskDisplay = curDisplay
                        }
                    }
                }
                if (targetStack <= 0 && !anchorAsked) {
                    // 应用就在别的屏上，而容器屏上一个栈都没有 —— 没人接得住它。
                    // 开机那一轮锚点很容易没建起来，这里补一次，下一轮就能搬。
                    anchorAsked = true
                    Log.i(TAG, "keepOn：容器屏没有栈，补建锚点 display=$displayId")
                    Thread {
                        anchorStack(displayId, 5000)
                    }.apply { isDaemon = true; name = "keep-anchor" }.start()
                }
                if (targetStack > 0 && taskId > 0 && taskDisplay != displayId) {
                    moveTask(taskId, targetStack, allowAmFallback = true)
                    moves++
                    invalidateStack()
                    Log.i(TAG, "keepOn 搬回 $pkg task=$taskId display=$taskDisplay -> $displayId [#$moves]")
                }
                // 顺手记下应用在容器屏的 taskId 和锚点栈，供去程走快路
                if (taskId > 0 && taskDisplay == displayId) {
                    lastPaneTask = taskId
                    if (targetStack > 0) anchorCache[displayId] = targetStack
                    // 应用真的落到容器屏了，启动帘子可以撤（没铺过就是空操作）。
                    // 复位放在这里而不是"启动后固定等 N 毫秒"：搬移快慢不定，
                    // 固定延时要么撤早了露出全屏、要么撤晚了白挡一阵。
                    if (com.example.carlauncher.ui.LoadingCurtain.showing) {
                        com.example.carlauncher.ui.LoadingCurtain.hide()
                    }
                    // 落位了就收工。以前这里没有 break，会一路空转到 15 秒预算用完，
                    // 后台每 1.5 秒跑一次 `am stack list` —— 用户这时候切屏，
                    // 就要跟它抢 shell，白白多等一截。
                    break
                }
            }
        }.apply { isDaemon = true; name = "keep-$pkg" }.start()
    }

    private fun resolveEntry(ctx: Context, pkg: String): String? =
        // 有的应用 LAUNCHER 是"壳"，真主界面得显式指定，见 AppRepository.ENTRY_OVERRIDE
        com.example.carlauncher.data.AppRepository.entryOverride(pkg)
            ?: ctx.packageManager.getLaunchIntentForPackage(pkg)?.component?.className

    private val SAFE = Regex("^[A-Za-z0-9_.$]+$")

    /** 该 display 上现在有没有我们的任务（判断是否已经启动过） */
    fun hasTaskOn(displayId: Int): Boolean {
        val out = PaneShell.execRead(
            "dumpsys activity activities 2>/dev/null | grep -c 'displayId=$displayId'",
            8,
            fallbackOnEmpty = true
        )
        return (out.trim().toIntOrNull() ?: 0) > 0
    }

    // ---------------- 触摸注入 ----------------

    /**
     * 往指定 display 注入输入。
     *
     * 走常驻 root shell：只把命令写进管道就返回（微秒级），真正的 `input`
     * 在后台按顺序执行。以前每条都 `exec("su -c input …")`，fork 两个进程
     * 就要 80–150ms，拖动地图时手指和画面之间那一下延迟就是它造成的。
     *
     * 返回值只表示"命令已下发"，不表示对方已经处理完 —— 注入场景本来
     * 也不需要知道结果。
     */
    /**
     * 连续手势：按下 / 移动 / 抬起。
     *
     * 拖动必须走这三个，不能每个 MOVE 都调 swipe —— 那样等于每帧发一次
     * 完整的"点一下再拖走"，应用收到的是断续点击流：拖动不跟手，长按
     * 也永远识别不出来。一条手势只能有一个 DOWN、一个 UP。
     */
    fun down(displayId: Int, x: Int, y: Int): Boolean {
        // 兜底通道：常驻进程不可用时由 TouchQueue 走 `input -d`（慢，但不会失效）。
        // 正常路径是 AppPaneHost 里的实时多点流，不经过这里。
        TouchQueue.offer("D $displayId $x $y")
        return true
    }

    fun move(displayId: Int, x: Int, y: Int): Boolean {
        TouchQueue.offer("M $displayId $x $y")
        return true
    }

    fun up(displayId: Int, x: Int, y: Int): Boolean {
        TouchQueue.offer("U $displayId $x $y")
        return true
    }

    fun tap(displayId: Int, x: Int, y: Int): Boolean {
        TouchQueue.offer("T $displayId $x $y")
        return true
    }

    /**
     * 一整帧多点触摸投给守护进程。
     *
     * 返回 false 表示守护进程没就绪 —— 调用方据此退回"抬手合成 tap/swipe"
     * 的老路，功能不至于完全失效（只是慢）。
     */
    fun touchStream(
        displayId: Int,
        action: Int,
        downTime: Long,
        eventTime: Long,
        ids: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ): Boolean {
        // 无 Root 标准路径：系统已授予 INJECT_EVENTS，直接进程内注入，不经过 su/守护进程
        if (DirectTouchInjector.isUsable()) {
            return DirectTouchInjector.pointerStream(
                displayId, action, downTime, eventTime, ids, xs, ys
            )
        }
        if (!InputDaemon.ready || PaneShell.isStandard()) return false
        return InputDaemon.pointerStream(displayId, action, downTime, eventTime, ids, xs, ys)
    }

    fun swipe(displayId: Int, x1: Int, y1: Int, x2: Int, y2: Int, ms: Int): Boolean {
        val d = ms.coerceIn(40, 3000)
        TouchQueue.offer("S $displayId $x1 $y1 $x2 $y2 $d")
        return true
    }

    fun key(displayId: Int, keyCode: Int): Boolean {
        TouchQueue.offer("K $displayId $keyCode")
        return true
    }

    /** 输入通道自检：给设置页用，一眼看出走的是进程内直注还是 Root input */
    fun diagnoseInput(displayId: Int): String {
        if (DirectTouchInjector.isUsable()) {
            return "进程内直注可用（无需 Root）\ndisplay=$displayId"
        }
        if (PaneShell.isStandard() && !RootShell.isKnownRooted()) {
            return "标准容器：进程内直注未就绪，未触发 su\n" +
                "INJECT_EVENTS 未授予或隐藏 API 初始化失败"
        }
        val out = RootShell.exec(
            "echo '[input]'; input 2>&1 | head -4; echo '[d]'; input -d $displayId tap 1 1 2>&1 | head -3; echo done",
            12
        ) ?: return "命令无返回"
        return out
    }
}
