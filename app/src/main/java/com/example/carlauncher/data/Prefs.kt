package com.example.carlauncher.data

import android.content.Context

/** 桌面自己的轻量偏好（用 SharedPreferences，不引 DataStore，省内存） */
object Prefs {

    private const val FILE = "car_launcher_prefs"
    private const val KEY_NAV_APP = "nav_app_id"

    /** 首页容器绑定的应用包名，见 [containerApp] */
    private const val KEY_CONTAINER_APP = "container_app_pkg"
    private const val KEY_NOTIF_PROMPTED = "notif_prompted"

    /** 导航播报时压低音乐（见 [com.example.carlauncher.music.NavGuard]），默认开 */
    private const val KEY_NAV_DUCK = "nav_duck_on"

    /**
     * 压低兜底：播报时把别的音源直接暂停（有些 App 根本不理系统的压低通知）。
     * 默认关 —— 暂停比压低粗暴，用户要听 3 秒的播报就得断一次歌，得他自己点。
     */
    private const val KEY_NAV_PAUSE = "nav_pause_on"

    /**
     * 通道回切：播报结束后该有声音却没声音时，复位音频通路。
     * 对应嘟嘟桌面的"导航声道修复"，默认开 —— 它只在真出问题时才动手。
     */
    private const val KEY_NAV_ROUTE_FIX = "nav_route_fix_on"
    private const val KEY_MUSIC_PANEL = "music_panel_on"
    private const val KEY_MUSIC_PANEL_Y = "music_panel_y"
    private const val KEY_STATUS_ALPHA = "status_alpha"
    private const val KEY_DOCK_ALPHA = "dock_alpha"

    /** 顶栏负载读数的三个显隐开关，见 [showCpu] / [showMem] / [showGpu] */
    private const val KEY_SHOW_CPU = "status_show_cpu"
    private const val KEY_SHOW_MEM = "status_show_mem"
    private const val KEY_SHOW_GPU = "status_show_gpu"

    /** 顶栏时间右边那枚"运行中的应用"入口，见 [showRunning] */
    private const val KEY_SHOW_RUNNING = "status_show_running"
    private const val KEY_MUSIC_APP = "music_app_pkg"
    private const val KEY_SPLIT_LEFT = "split_left_pkg"
    private const val KEY_SPLIT_RIGHT = "split_right_pkg"
    private const val KEY_SPLIT_RATIO = "split_ratio"
    private const val KEY_SPLIT_BAD = "split_bad_pkgs"
    private const val KEY_SPLIT_USED = "split_used_pkgs"
    private const val KEY_CONTAINER_PANES = "container_panes"
    private const val KEY_CONTAINER = "container_mode"
    private const val KEY_PANE_INJECT = "pane_inject_enabled"
    private const val KEY_BOOT_GUARD = "boot_guard_enabled"
    private const val KEY_DEVICE_CLEANUP = "device_cleanup_enabled"
    private const val KEY_CORE_PERM_PROMPTED = "core_permissions_prompted"
    private const val KEY_ROOT_NOTICE_SHOWN = "root_notice_shown"
    private const val KEY_CONTAINER_CAP = "container_capability"
    private const val KEY_CONTAINER_CAP_FP = "container_capability_fp"
    private const val KEY_NAV_DELIVERY_MODE = "nav_delivery_mode"
    private const val KEY_NAV_DELIVERY_FP = "nav_delivery_fp"

    /** 容器注入开关落盘位置，与 PaneHook 里的 CONF_PATH 保持一致 */
    private const val PANE_INJECT_CONF = "/data/system/carlauncher_pane_inject.conf"
    private const val KEY_LAUNCH_MODES = "launch_modes"

    /** 实测吃不下自由窗口的包，见 [noFreeform] */
    private const val KEY_NO_FREEFORM = "no_freeform_pkgs"

    /** 单个应用的启动方式：虚拟屏 / 自由窗口 / 全屏。auto = 听桌面的 */
    const val MODE_AUTO = "auto"
    const val MODE_VIRT = "virt"
    const val MODE_FREE = "free"
    const val MODE_FULL = "full"

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /**
     * 旧版桌面唤醒词配置：目前只用于升级后首次迁移给语音 App。
     * 新版唤醒词由语音 App 自己保存与下发，桌面不再修改或持续覆盖。
     */
    private const val KEY_WAKE_WORD = "wake_word"
    private const val KEY_WAKE_WORD_MIGRATED = "wake_word_migrated"
    const val DEFAULT_WAKE_WORD = "你好小野"

    fun wakeWord(ctx: Context): String =
        sp(ctx).getString(KEY_WAKE_WORD, DEFAULT_WAKE_WORD)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_WAKE_WORD

    fun wakeWordMigrated(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_WAKE_WORD_MIGRATED, false)

    fun setWakeWordMigrated(ctx: Context) {
        sp(ctx).edit().putBoolean(KEY_WAKE_WORD_MIGRATED, true).apply()
    }

    /**
     * 语音会话（唤醒/识别/播报）期间是否暂停山野壁纸音乐。
     * 开关由语音 App 持有，这里只缓存最新值供桌面压低/恢复流程使用。
     */
    private const val KEY_VOICE_WALLPAPER_LINK = "voice_wallpaper_link"

    fun voiceWallpaperLink(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_VOICE_WALLPAPER_LINK, true)

    fun setVoiceWallpaperLink(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_VOICE_WALLPAPER_LINK, on).apply()
    }

    /**
     * 语音助手开机/亮屏自动启动。开关与配置由桌面统一持有，语音 APK 只负责按需拉起。
     * 关闭后只停掉自动唤醒监听，仍可在语音助手里查看状态、测试收音或重新开启。
     */
    private const val KEY_VOICE_AUTO_START = "voice_auto_start"

    fun voiceAutoStart(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_VOICE_AUTO_START, true)

    fun setVoiceAutoStart(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_VOICE_AUTO_START, on).apply()
    }

    /**
     * 用户在「默认桌面」里手动选过的主屏幕包名。
     * 空串表示没有手动固定过：开机时若默认桌面不是本应用，可以自动设回来；
     * 选了其他桌面则记录包名，开机不再强行覆盖用户的选择。
     */
    private const val KEY_HOME_USER_PIN = "home_user_pin"

    fun homeUserPin(ctx: Context): String =
        sp(ctx).getString(KEY_HOME_USER_PIN, "").orEmpty()

    fun setHomeUserPin(ctx: Context, pkg: String) {
        sp(ctx).edit().putString(KEY_HOME_USER_PIN, pkg.trim()).apply()
    }

    /**
     * 用户点了「打开系统默认应用设置」后置位，直到下次桌面回到前台或开机检查时
     * 读取系统当前默认桌面并同步回 [homeUserPin]。这样在系统设置里换回原厂桌面
     * 也会被认作明确选择，不被开机逻辑重新抢回。
     */
    private const val KEY_HOME_SETTINGS_PENDING = "home_settings_pending"

    fun homeSettingsPending(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_HOME_SETTINGS_PENDING, false)

    fun setHomeSettingsPending(ctx: Context, pending: Boolean) {
        sp(ctx).edit().putBoolean(KEY_HOME_SETTINGS_PENDING, pending).apply()
    }

    /** 分屏左半放哪个应用 */
    fun splitLeft(ctx: Context): String? = sp(ctx).getString(KEY_SPLIT_LEFT, null)

    /**
     * 导航播报时压低音乐。
     *
     * 默认**关**：方易通这类车机的 MCU 本身就带"GPS 混音"，播报时系统自己会把
     * 音乐压下去，我们再插一脚属于重复劳动，还多一条 1.5 秒一次的 dumpsys 轮询。
     * 只有换了不带混音的车机、或者系统混音没效果时，才需要用户自己打开。
     */
    fun navDuck(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_NAV_DUCK, false)

    fun setNavDuck(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_NAV_DUCK, on).apply()
    }

    /** 播报时暂停别的音源（压低不管用时的兜底）。默认关 */
    fun navPause(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_NAV_PAUSE, false)

    fun setNavPause(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_NAV_PAUSE, on).apply()
    }

    /** 播报结束后把音频通路切回媒体。默认开 */
    fun navRouteFix(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_NAV_ROUTE_FIX, true)

    fun setNavRouteFix(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_NAV_ROUTE_FIX, on).apply()
    }

    fun setSplitLeft(ctx: Context, pkg: String?) {
        sp(ctx).edit().putString(KEY_SPLIT_LEFT, pkg).apply()
    }

    /** 分屏右半放哪个应用 */
    fun splitRight(ctx: Context): String? = sp(ctx).getString(KEY_SPLIT_RIGHT, null)

    fun setSplitRight(ctx: Context, pkg: String?) {
        sp(ctx).edit().putString(KEY_SPLIT_RIGHT, pkg).apply()
    }

    /**
     * 实测进不了容器的包名集合。
     *
     * 不用清单里的 resizeableActivity 静态判断 —— 那是原始值，未声明时恒为 false，
     * 而系统对 targetSdk>=24 的应用默认是允许分屏的，静态判断会误伤。
     * 干脆按实际结果记：启动后落在主屏的，就记进来，下次在列表里直接标出来。
     */
    fun splitBad(ctx: Context): Set<String> =
        runCatching { sp(ctx).getStringSet(KEY_SPLIT_BAD, emptySet()) ?: emptySet() }
            .getOrDefault(emptySet())

    fun markSplitBad(ctx: Context, pkg: String, bad: Boolean) {
        val cur = splitBad(ctx).toMutableSet()
        val changed = if (bad) cur.add(pkg) else cur.remove(pkg)
        if (changed) sp(ctx).edit().putStringSet(KEY_SPLIT_BAD, cur).apply()
    }

    /**
     * 实测吃不下自由窗口的包名集合（QQ 音乐车机版这类 targetSdk 23 的老包）。
     *
     * 它不是"会不会分屏"的问题，而是 `--windowingMode 5` 被直接忽略、任务
     * 一律落在 fullscreen 栈。这次尝试要花一秒多，记下来下次就不用再等，
     * 免得用户每次点它都先愣一下再变全屏。
     */
    fun noFreeform(ctx: Context): Set<String> =
        runCatching { sp(ctx).getStringSet(KEY_NO_FREEFORM, emptySet()) ?: emptySet() }
            .getOrDefault(emptySet())

    fun markNoFreeform(ctx: Context, pkg: String, bad: Boolean) {
        val cur = noFreeform(ctx).toMutableSet()
        val changed = if (bad) cur.add(pkg) else cur.remove(pkg)
        if (changed) sp(ctx).edit().putStringSet(KEY_NO_FREEFORM, cur).apply()
    }

    /**
     * 单个应用的启动方式，取值 [MODE_AUTO] / [MODE_VIRT] / [MODE_FREE] / [MODE_FULL]。
     *
     * 为什么需要它：有一部分车机应用（酷狗车机版就是）在清单里锁死了
     * `resizeableActivity=false`，系统不允许把它直接投到虚拟屏，只能
     * "先主屏起来再搬"，那一下必然闪一帧全屏。与其替用户猜，不如让他
     * 在设置里直接指定：要虚拟屏（认那一帧），还是要自由窗口，还是全屏。
     */
    fun launchMode(ctx: Context, pkg: String): String = runCatching {
        sp(ctx).getStringSet(KEY_LAUNCH_MODES, emptySet())
            ?.firstOrNull { it.startsWith("$pkg=") }
            ?.substringAfter('=')
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: MODE_AUTO

    fun setLaunchMode(ctx: Context, pkg: String, mode: String) {
        val cur = runCatching { sp(ctx).getStringSet(KEY_LAUNCH_MODES, emptySet()) }
            .getOrNull()?.toMutableSet() ?: mutableSetOf()
        cur.removeAll { it.startsWith("$pkg=") }
        if (mode != MODE_AUTO) cur.add("$pkg=$mode")
        sp(ctx).edit().putStringSet(KEY_LAUNCH_MODES, cur).apply()
        if (mode == MODE_VIRT) markSplitBad(ctx, pkg, false)
    }

    /**
     * 进过容器格子的包名集合。
     *
     * 只有一个用途：全屏启动前判断这个包的 task 有没有可能还带着格子的
     * bounds 和 resizeable 属性。集合里没有就直接起，不白跑一次
     * `am stack list` —— 车机上每多一次 shell 往返就是几百毫秒，用户
     * 能直接感觉到"点了没反应"。
     *
     * 注意它和 [splitBad] 是两件事：splitBad 是"进不去"，这个是"进去过"。
     */
    fun splitUsed(ctx: Context): Set<String> =
        runCatching { sp(ctx).getStringSet(KEY_SPLIT_USED, emptySet()) ?: emptySet() }
            .getOrDefault(emptySet())

    fun markSplitUsed(ctx: Context, pkg: String) {
        if (pkg.isBlank()) return
        val cur = splitUsed(ctx).toMutableSet()
        if (cur.add(pkg)) sp(ctx).edit().putStringSet(KEY_SPLIT_USED, cur).apply()
    }

    fun unmarkSplitUsed(ctx: Context, pkg: String) {
        if (pkg.isBlank()) return
        val cur = splitUsed(ctx).toMutableSet()
        if (cur.remove(pkg)) sp(ctx).edit().putStringSet(KEY_SPLIT_USED, cur).apply()
    }

        fun splitRatio(ctx: Context): Float = sp(ctx).getFloat(KEY_SPLIT_RATIO, 0.70f)

    fun setSplitRatio(ctx: Context, r: Float) {
        sp(ctx).edit().putFloat(KEY_SPLIT_RATIO, r.coerceIn(0.25f, 0.85f)).apply()
    }

    /**
     * 应用容器模式：点应用不直接起，而是放进一块 1280×664 的虚拟屏，
     * 底栏画在下面 56px。比亚迪那种"应用永远在底栏上方"的效果就靠它。
     * 默认关闭 —— 它需要 root，而且改的是全局启动路径。
     */
    fun isContainerMode(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_CONTAINER, false)

    fun setContainerMode(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_CONTAINER, on).apply()
    }

    /**
     * 容器屏的系统注入（PaneHook 在 system_server 里那套改动）。
     *
     * 有些 ROM 会把"复用实例在非主屏"的启动当成"该回主屏"，直接搬栈并把
     * intent 丢掉，需要补丁纠正；另一些 ROM 本来就没这毛病，开着只是白改
     * 系统行为。默认开启（模块装上就是为这类机器准备的），设置页里可关。
     */
    fun isPaneInject(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_PANE_INJECT, true)

    fun setPaneInject(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_PANE_INJECT, on).apply()
        writePaneInjectFile(ctx, on)
    }

    /** 桌面重新起来时把开关和补丁读到的值对齐（换机、重装后可能不一致） */
    fun syncPaneInjectFile(ctx: Context) {
        writePaneInjectFile(ctx, isPaneInject(ctx))
    }

    /**
     * 补丁在 system_server 里，读不了应用自己的 SharedPreferences，
     * 所以开关要落一份它读得到的小文件。只有需要 Root 的容器环境才写；
     * 标准无 Root 容器没有这个补丁，不触发 su。
     */
    private fun writePaneInjectFile(ctx: Context, on: Boolean) {
        val st = com.example.carlauncher.util.ContainerProbe.rawState(ctx)
        // 标准容器不写这个 Root 补丁文件；尚未检测完成或用户未授权 Root 时不主动触发 su
        if (st == com.example.carlauncher.util.ContainerProbe.STATE_STANDARD ||
            st == com.example.carlauncher.util.ContainerProbe.STATE_UNKNOWN
        ) return
        if (st != com.example.carlauncher.util.ContainerProbe.STATE_ROOT_READY &&
            !com.example.carlauncher.util.RootShell.isKnownRooted()
        ) return
        Thread {
            runCatching {
                com.example.carlauncher.util.RootShell.exec(
                    "echo ${if (on) 1 else 0} > $PANE_INJECT_CONF", 6
                )
            }
        }.apply { isDaemon = true; name = "pane-inject-conf" }.start()
    }

    /**
     * 容器页开几格：1 = 单应用占满工作区，2 = 左右分屏。默认 2。
     *
     * 为什么要存：用户把分屏合起来（点底栏「合」）是在表达"我现在只想看
     * 一个应用"。如果下次从桌面点图标又自动摊开成两格，等于没记住他的选择，
     * 每次都要再合一次。合起来之后就该一直是单格，直到他自己再点开分屏。
     */
    fun containerPanes(ctx: Context): Int = sp(ctx).getInt(KEY_CONTAINER_PANES, 2).coerceIn(1, 2)

    fun setContainerPanes(ctx: Context, n: Int) {
        sp(ctx).edit().putInt(KEY_CONTAINER_PANES, n.coerceIn(1, 2)).apply()
    }

    /** 用户指定的音乐 App 包名，null 表示自动挑 */
    fun getMusicApp(ctx: Context): String? = sp(ctx).getString(KEY_MUSIC_APP, null)

    fun setMusicApp(ctx: Context, pkg: String?) {
        sp(ctx).edit().putString(KEY_MUSIC_APP, pkg).apply()
    }

    /** 用户指定的导航引擎 id（NavApp.id），null 表示自动挑 */
    fun getNavApp(ctx: Context): String? = sp(ctx).getString(KEY_NAV_APP, null)

    fun setNavApp(ctx: Context, id: String?) {
        sp(ctx).edit().putString(KEY_NAV_APP, id).apply()
    }

    /**
     * 首页容器绑定的应用。null = 没单独绑定，就按导航引擎走。
     * 绑定的这个会常驻在容器里，切页也不退。
     */
    fun containerApp(ctx: Context): String? = sp(ctx).getString(KEY_CONTAINER_APP, null)

    fun setContainerApp(ctx: Context, pkg: String?) {
        sp(ctx).edit().putString(KEY_CONTAINER_APP, pkg).apply()
    }

    /**
     * 上一次放在主格里的应用。
     *
     * 和 [containerApp] 不是一回事：那个是"用户显式指定容器绑哪个应用"，
     * 这个只是"上次这个格子里跑的是什么"。桌面冷启动时靠它把容器恢复回来，
     * 省得每次开机都要再点一次"启动导航"。
     */
    fun paneLastApp(ctx: Context): String? = sp(ctx).getString("pane_last_app", null)

    fun setPaneLastApp(ctx: Context, pkg: String?) {
        sp(ctx).edit().putString("pane_last_app", pkg).apply()
    }

    /** 开机/桌面重启后是否自动把上次的容器应用放回去 */
    fun paneAutoRestore(ctx: Context): Boolean = sp(ctx).getBoolean("pane_auto_restore", true)

    /**
     * 首页右上导航卡用哪种样式。
     *
     * "a" = 路线卡式：小标题 + 绿色胶囊主按钮 + 大箭头 + 三行信息 + 底部三图标；
     * "b" = 通勤卡式：搜索条入口 + 回家/公司两个大块 + 底部途中入口。
     * 默认 b（后做的这套，信息更多），用户可以在设置页随时切。
     */
    const val NAV_CARD_A = "a"
    const val NAV_CARD_B = "b"
    const val NAV_CARD_C = "c"

    fun navCardStyle(ctx: Context): String =
        sp(ctx).getString("nav_card_style", NAV_CARD_B) ?: NAV_CARD_B

    fun setNavCardStyle(ctx: Context, style: String) {
        sp(ctx).edit().putString("nav_card_style", style).apply()
    }

    /** 是否已经为"通知使用权"跳过一次系统设置，避免每次开机都弹 */
    fun isNotifPrompted(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_NOTIF_PROMPTED, false)

    fun setNotifPrompted(ctx: Context) {
        sp(ctx).edit().putBoolean(KEY_NOTIF_PROMPTED, true).apply()
    }

        fun isMusicPanelEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_MUSIC_PANEL, false)

    fun setMusicPanelEnabled(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_MUSIC_PANEL, on).apply()
    }

    /** 浮窗在屏幕上的纵向位置（px），-1 表示还没摆过 */
    fun musicPanelY(ctx: Context): Int = sp(ctx).getInt(KEY_MUSIC_PANEL_Y, -1)

    fun setMusicPanelY(ctx: Context, y: Int) {
        sp(ctx).edit().putInt(KEY_MUSIC_PANEL_Y, y).apply()
    }

    // ---- 顶栏 / 底栏底色的不透明度：0 = 完全透明，100 = 纯黑 ----
    fun statusBarAlpha(ctx: Context): Int = sp(ctx).getInt(KEY_STATUS_ALPHA, 25)

    fun setStatusBarAlpha(ctx: Context, v: Int) {
        sp(ctx).edit().putInt(KEY_STATUS_ALPHA, v.coerceIn(0, 100)).apply()
    }

    fun dockBarAlpha(ctx: Context): Int = sp(ctx).getInt(KEY_DOCK_ALPHA, 55)

    fun setDockBarAlpha(ctx: Context, v: Int) {
        sp(ctx).edit().putInt(KEY_DOCK_ALPHA, v.coerceIn(0, 100)).apply()
    }

    // ---- 顶栏负载读数：CPU / 内存 / GPU 三档显隐 ----
    // 默认三项都开：这台车机就爱卡，先把读数摆出来，用户自己看着不爽再去关。
    fun showCpu(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_SHOW_CPU, false)

    fun setShowCpu(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_SHOW_CPU, on).apply()
    }

    fun showMem(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_SHOW_MEM, false)

    fun setShowMem(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_SHOW_MEM, on).apply()
    }

    fun showGpu(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_SHOW_GPU, false)

    fun setShowGpu(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_SHOW_GPU, on).apply()
    }

    /**
     * 顶栏时间右边那枚"运行中的应用"（图层）键。
     *
     * 默认开：这是桌面自己的应用切换入口，跟主题无关 —— 以前只在比亚迪那套
     * 版式里画，换成山野就没有了，等于功能被主题绑住。现在所有主题都挂，
     * 但允许关：顶栏只想留时间和状态图标的人可以关掉它，多一枚图标都不占。
     */
    fun showRunning(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_SHOW_RUNNING, true)

    fun setShowRunning(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(KEY_SHOW_RUNNING, on).apply()
    }

    fun appIconDp(ctx: Context): Int =
        AppIconSize.normalized(sp(ctx).getInt("app_icon_dp", AppIconSize.DEFAULT).toFloat())

    fun setAppIconDp(ctx: Context, dp: Int) {
        sp(ctx).edit().putInt("app_icon_dp", AppIconSize.normalized(dp.toFloat())).apply()
    }

    /**
     * 左侧小部件页放了哪些 widget（按 appWidgetId 记录，顺序即显示顺序）。
     *
     * 存 id 而不是 provider：id 是系统分配的实例标识，重启后依然有效，
     * 能直接 getAppWidgetInfo(id) 把视图重建出来；存 provider 的话
     * 每次开机都等于"再新建一个实例"，系统里的实例会越堆越多。
     */
    fun homeWidgets(ctx: Context): List<Int> =
        sp(ctx).getString("home_widgets", "")?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()

    fun setHomeWidgets(ctx: Context, list: List<Int>) {
        sp(ctx).edit().putString("home_widgets", list.joinToString(",")).apply()
    }

    // ---------------- 底栏常用应用 ----------------

    /**
     * 底栏左侧那排常用应用（包名，按显示顺序）。
     *
     * 上一版这里是"运行栏"：显示正在跑的应用、点一下切过去、长按杀掉。
     * 车机上这东西没什么意义 —— 应用基本都是全屏，想回去按 Home 键更顺手；
     * 反而更常见的需求是"我常用的就那两三个，摆出来一键直达"。
     */
    fun dockFavorites(ctx: Context): List<String> =
        sp(ctx).getString("dock_favs", "").orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    fun setDockFavorites(ctx: Context, list: List<String>) {
        sp(ctx).edit().putString("dock_favs", list.distinct().joinToString(",")).apply()
    }

    /**
     * 底栏那条格子表（整条布局：应用、常驻页、工具、各自在哪个段）。
     *
     * 这里是原始串，解析和语义都在 [DockLayout] 里；保留原始读写是为了让
     * 布局的格式只在那一处定义，Prefs 不掺和业务。
     */
    fun dockLayoutRaw(ctx: Context): String = sp(ctx).getString("dock_layout", "").orEmpty()

    fun setDockLayoutRaw(ctx: Context, value: String) {
        // 换主题后桌面进程会重启，底栏必须在重启前落盘。
        sp(ctx).edit().putString("dock_layout", value).commit()
    }

    /**
     * 底栏三段的左右次序（`LEAD,CENTER,TRAIL` 这种串）。
     *
     * 段本身是排版规则，不是槽位归属，所以单独存一行：调换两段只动这一行，
     * 每个格子还留在自己那一段里。
     */
    fun dockZoneOrderRaw(ctx: Context): String =
        sp(ctx).getString("dock_zone_order", "").orEmpty()

    fun setDockZoneOrderRaw(ctx: Context, value: String) {
        sp(ctx).edit().putString("dock_zone_order", value).apply()
    }

    /**
     * 首页自由版式（用户自己在桌面上拖出来的那套）。
     *
     * 空串 = 没改过，页面仍按主题给的版式渲染。格式由
     * [com.example.carlauncher.ui.home.FreeLayouts] 一处定义。
     *
     * 版式按 UI 主题分开存：山野和比亚迪的首屏结构完全不同，共用一份会让
     * 山野首页套上比亚迪的"大时钟 + 横排卡片"，反过来又该恢复哪一份？
     * 老版本只有全局 `home_free_layout`；现在这条只作为比亚迪的旧自定义回退，
     * 山野不会再读到它，所以山野会回到"左容器 + 右三卡"的主题默认版式。
     */
    private fun homeLayoutKey(ctx: Context): String =
        "home_free_layout_${com.example.carlauncher.theme.ThemePrefs.uiTheme(ctx)}"

    fun homeFreeLayoutRaw(ctx: Context): String {
        val p = sp(ctx)
        val key = homeLayoutKey(ctx)
        if (p.contains(key)) return p.getString(key, "").orEmpty()
        if (com.example.carlauncher.theme.ThemePrefs.uiTheme(ctx) == "byd") {
            return p.getString("home_free_layout", "").orEmpty()
        }
        return ""
    }

    fun setHomeFreeLayoutRaw(ctx: Context, value: String) {
        sp(ctx).edit().putString(homeLayoutKey(ctx), value).apply()
    }

    /**
     * 任意一页的版式草稿：`home_free_layout` / `music_free_layout` …
     *
     * 首页沿用老键名，别的页按 `page_free_layout` 加一条 —— 页面是数据，
     * 以后多一页不用再改 Prefs。
     */
    fun pageLayoutRaw(ctx: Context, page: String): String =
        if (page == "home") homeFreeLayoutRaw(ctx)
        else sp(ctx).getString("${page}_free_layout", "").orEmpty()

    fun setPageLayoutRaw(ctx: Context, page: String, value: String) {
        if (page == "home") setHomeFreeLayoutRaw(ctx, value)
        else sp(ctx).edit().putString("${page}_free_layout", value).apply()
    }

    /**
     * 音乐页封面样式。
     *
     * - `vinyl` 唱片：黑胶盘 + 播放时匀速转（稿子里的 .disc）
     * - `film`  胶片：封面图配 35mm 齿孔边，带一点褪色颗粒
     * - `photo` 纯图：整张封面铺满，最省事也最"相册"
     */
    fun coverStyle(ctx: Context): String =
        sp(ctx).getString("music_cover_style", "vinyl")?.takeIf { it in COVER_STYLES } ?: "vinyl"

    fun setCoverStyle(ctx: Context, style: String) {
        sp(ctx).edit().putString("music_cover_style", if (style in COVER_STYLES) style else "vinyl").apply()
    }

    // 用户说的"胶片"就是圆形唱片，相机胶卷那版已经去掉
    private val COVER_STYLES = setOf("vinyl", "photo")

    /** U 盘的播放顺序：0 顺序 / 1 单曲循环 / 2 随机 */
    fun usbOrder(ctx: Context): Int = sp(ctx).getInt("usb_order", 0).coerceIn(0, 2)

    fun setUsbOrder(ctx: Context, order: Int) {
        sp(ctx).edit().putInt("usb_order", order.coerceIn(0, 2)).apply()
    }

    /**
     * 唱臂是否跟着播放进度往盘心走。
     *
     * 默认关：针落在外圈起播位就停在那儿。真唱片的针会一路走到内圈，
     * 但在 720p 的屏上这点位移只有 9°，一首歌听下来几乎看不出来，反而
     * 让唱臂所在的 Canvas 每帧都要跟着 progress 重画 —— 固定住更稳。
     */
    fun armFollow(ctx: Context): Boolean = sp(ctx).getBoolean("tonearm_follow", false)

    fun setArmFollow(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean("tonearm_follow", on).apply()
    }

    /** 歌词字号：0 小 / 1 标准 / 2 大 */
    fun lyricScale(ctx: Context): Float = when (sp(ctx).getInt("lyric_scale", 1)) {
        0 -> 0.88f
        2 -> 1.16f
        else -> 1f
    }

    fun setLyricScale(ctx: Context, level: Int) {
        sp(ctx).edit().putInt("lyric_scale", level.coerceIn(0, 2)).apply()
    }

    fun lyricScaleLevel(ctx: Context): Int = sp(ctx).getInt("lyric_scale", 1).coerceIn(0, 2)

    /**
     * 全桌面字号：0 标准 / 1 偏大 / 2 特大。
     *
     * 只乘在 fontScale 上，不动 dp —— 图标、卡片、留白都不会跟着变，
     * 所以"字大了"而不是"整个界面被放大一圈"。上限压在 1.12：
     * 720p 的卡片高度是算好的，再往上标题就会顶到边框。
     */
    fun fontScale(ctx: Context): Float = when (sp(ctx).getInt("font_scale", 0)) {
        1 -> 1.06f
        2 -> 1.12f
        else -> 1f
    }

    fun setFontScale(ctx: Context, level: Int) {
        sp(ctx).edit().putInt("font_scale", level.coerceIn(0, 2)).apply()
    }

    fun fontScaleLevel(ctx: Context): Int = sp(ctx).getInt("font_scale", 0).coerceIn(0, 2)

    // ---------------- U 盘续播 ----------------

    /** 上次放到哪一首（用路径记，插拔同一支盘、目录顺序变了也能对上） */
    fun usbLastPath(ctx: Context): String? =
        sp(ctx).getString("usb_last_path", null)?.takeIf { it.isNotBlank() }

    fun usbLastPos(ctx: Context): Long = sp(ctx).getLong("usb_last_pos", 0L)

    fun setUsbLast(ctx: Context, path: String?, posMs: Long) {
        sp(ctx).edit()
            .putString("usb_last_path", path)
            .putLong("usb_last_pos", posMs.coerceAtLeast(0L))
            .apply()
    }

    // ---------------- 歌词校准 ----------------

    /**
     * 歌词相对音频的偏移，毫秒。
     *
     * 正数 = 歌词提前（LRC 比伴奏唱得晚时往正调），负数 = 推后。
     * 各家 LRC 的轴都不一样，同一首歌换个词源能差半秒，所以要让用户自己拧。
     */
    fun lyricOffsetMs(ctx: Context): Int =
        sp(ctx).getInt("lyric_offset_ms", 0).coerceIn(-2000, 2000)

    fun setLyricOffsetMs(ctx: Context, ms: Int) {
        sp(ctx).edit().putInt("lyric_offset_ms", ms.coerceIn(-2000, 2000)).apply()
    }

    // ---------------- 普适化开关（默认关闭，需用户显式开启） ----------------

    /** 开机后用 root 把自启应用按回后台；只在用户明确开启且本应用是默认桌面时生效 */
    fun bootGuardEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_BOOT_GUARD, false)

    fun setBootGuardEnabled(ctx: Context, on: Boolean) =
        sp(ctx).edit().putBoolean(KEY_BOOT_GUARD, on).apply()

    /** 停用厂商预装臃肿应用（目前仅 TS10 天气包）；默认关闭，需单独授权 */
    fun deviceCleanupEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_DEVICE_CLEANUP, false)

    fun setDeviceCleanupEnabled(ctx: Context, on: Boolean) =
        sp(ctx).edit().putBoolean(KEY_DEVICE_CLEANUP, on).apply()

    /** 首启运行时权限只自动询问一次，之后由设置页“设备适配”继续引导 */
    fun corePermissionsPrompted(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_CORE_PERM_PROMPTED, false)

    fun setCorePermissionsPrompted(ctx: Context) =
        sp(ctx).edit().putBoolean(KEY_CORE_PERM_PROMPTED, true).apply()

    /** 首次安装的“Root 属于可选增强”说明只弹一次 */
    fun rootNoticeShown(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_ROOT_NOTICE_SHOWN, false)

    fun markRootNoticeShown(ctx: Context) =
        sp(ctx).edit().putBoolean(KEY_ROOT_NOTICE_SHOWN, true).apply()

    // ---------------- 设备能力检测结果 ----------------

    fun containerCapability(ctx: Context): String =
        sp(ctx).getString(KEY_CONTAINER_CAP, "") ?: ""

    fun containerCapabilityFingerprint(ctx: Context): String =
        sp(ctx).getString(KEY_CONTAINER_CAP_FP, "") ?: ""

    fun setContainerCapability(ctx: Context, value: String, fingerprint: String) {
        sp(ctx).edit()
            .putString(KEY_CONTAINER_CAP, value)
            .putString(KEY_CONTAINER_CAP_FP, fingerprint)
            .apply()
    }

    fun navDeliveryMode(ctx: Context): String =
        sp(ctx).getString(KEY_NAV_DELIVERY_MODE, "") ?: ""

    fun navDeliveryFingerprint(ctx: Context): String =
        sp(ctx).getString(KEY_NAV_DELIVERY_FP, "") ?: ""

    fun setNavDeliveryMode(ctx: Context, mode: String, fingerprint: String) {
        sp(ctx).edit()
            .putString(KEY_NAV_DELIVERY_MODE, mode)
            .putString(KEY_NAV_DELIVERY_FP, fingerprint)
            .apply()
    }

    // ---------------- 配置 schema / 备份 / 恢复 ----------------

    private const val KEY_CONFIG_SCHEMA = "_config_schema"

    // 备份和诊断包都不能携带账号、加密凭据或其服务地址。导入旧备份也不能覆盖当前登录环境。
    private fun localOnly(key: String, theme: Boolean) = if (theme) {
        key == "lat" || key == "lon"
    } else key.startsWith("svc_") || key == "server_base_url" || key == KEY_CONFIG_SCHEMA ||
        key == KEY_CORE_PERM_PROMPTED || key == KEY_NOTIF_PROMPTED || key == KEY_ROOT_NOTICE_SHOWN ||
        key == KEY_HOME_SETTINGS_PENDING
    private const val THEME_PREFS = "car_theme"
    private const val THEME_PREFIX = "theme:"

    fun configSchemaVersion(ctx: Context): Int = sp(ctx).getInt(KEY_CONFIG_SCHEMA, 0)

    fun setConfigSchemaVersion(ctx: Context, version: Int) {
        sp(ctx).edit().putInt(KEY_CONFIG_SCHEMA, version).commit()
    }

    internal fun rawKeys(ctx: Context): Set<String> = sp(ctx).all.keys

    internal fun rawString(ctx: Context, key: String): String? =
        runCatching { sp(ctx).getString(key, null) }.getOrNull()

    internal fun putRawString(ctx: Context, key: String, value: String) {
        sp(ctx).edit().putString(key, value).apply()
    }

    /**
     * 整份偏好导成一行行 key=value（值按类型带前缀，导入时照着还原）。
     *
     * 主题偏好存在单独的 `car_theme` 文件里，这里用 `theme:` 前缀一并导出，
     * 换机/回滚时主题、配色、日夜模式才不会丢。
     */
    fun exportAll(ctx: Context): Map<String, String> {
        val app = ctx.applicationContext
        val out = LinkedHashMap<String, String>()
        fun dump(p: android.content.SharedPreferences, prefix: String) {
            for ((k, v) in p.all) {
                if (localOnly(k,prefix.isNotEmpty())) continue
                ConfigCodec.encodeValue(v)?.let { out[prefix + k] = it }
            }
        }
        dump(sp(app), "")
        dump(app.getSharedPreferences(THEME_PREFS, Context.MODE_PRIVATE), THEME_PREFIX)
        return out
    }

    /** 导入：只写认识的那几种类型，写不进去的跳过，不当场崩 */
    fun importAll(ctx: Context, data: Map<String, String>): Int {
        val app = ctx.applicationContext
        val main = sp(app).edit()
        val theme = app.getSharedPreferences(THEME_PREFS, Context.MODE_PRIVATE).edit()
        var n = 0
        for ((rawKey, raw) in data) {
            val isTheme = rawKey.startsWith(THEME_PREFIX)
            val key = if (isTheme) rawKey.removePrefix(THEME_PREFIX) else rawKey
            if (key.isBlank() || localOnly(key,isTheme)) continue
            val v = ConfigCodec.decodeValue(raw) ?: continue
            val e = if (isTheme) theme else main
            when (v) {
                is String -> e.putString(key, v)
                is Int -> e.putInt(key, v)
                is Long -> e.putLong(key, v)
                is Float -> e.putFloat(key, v)
                is Boolean -> e.putBoolean(key, v)
                is Set<*> -> e.putStringSet(key, v.filterIsInstance<String>().toSet())
                else -> continue
            }
            n++
        }
        val okMain = main.commit()
        val okTheme = theme.commit()
        return if (okMain && okTheme) n else 0
    }

    /**
     * 恢复默认外观：主题/配色/透明度/字号/封面/图标/导航卡/歌词，全回到出厂那一套。
     *
     * 只动"看着像什么样"的键，不动容器、绑定应用、默认桌面这些要重新配的东西 ——
     * 用户点"恢复默认"是想把界面弄干净，不是想把车机恢复出厂。
     */
    fun resetLook(ctx: Context) {
        ConfigSnapshots.capture(ctx, "before_reset_look")
        sp(ctx).edit()
            .remove("status_alpha")
            .remove("dock_alpha")
            .remove("music_cover_style")
            .remove("app_icon_dp")
            .remove("nav_card_style")
            .remove("font_scale")
            .remove("lyric_scale")
            .remove("lyric_offset_ms")
            .remove("dock_favs")
            .remove("dock_layout")
            .commit()
    }
}
