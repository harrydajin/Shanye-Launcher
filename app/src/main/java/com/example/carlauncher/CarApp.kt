package com.example.carlauncher

import android.app.Application
import com.example.carlauncher.theme.ThemeAurora
import com.example.carlauncher.theme.ThemePrefs
import com.example.carlauncher.theme.ThemeStore
import com.example.carlauncher.util.InputDaemon

/**
 * 桌面进程的入口。
 *
 * 这里只做一件事：进程一起来就把常驻 root 进程拉起来。
 *
 * 那个进程现在身兼两职：
 *   1. 往虚拟屏注入触摸（早期就有）；
 *   2. 用 binder 直调 AMS 把 task 搬进/搬出全屏窗口（新加）。
 *
 * 第 2 件事以前走 `am stack move-task`，每次 fork 一个 JVM，1.2–1.5 秒，
 * 全屏切换的"慢"基本都耗在它身上；改走常驻进程后一次只要几十毫秒。
 * 但它必须"已经在了"才能走快路，所以启动时机要尽可能早 ——
 * 放在 Application 里比 Activity.onResume 更早，用户点开容器应用时
 * 它通常早就握手完成了。
 */
class CarApp : Application() {
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (com.example.carlauncher.util.ProcessIdentity.guard) return
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            com.example.carlauncher.data.WallpaperLibrary.trimPreviews()
        }
    }

    override fun onCreate() {
        super.onCreate()
        com.example.carlauncher.net.AppEndpoints.init(this)
        val guardProc = com.example.carlauncher.util.ProcessIdentity.guard
        if (!guardProc) com.example.carlauncher.net.DesktopRollback.recordLaunch(this)
        if (!guardProc) {
            // 已勾选“记住密码”时，启动后自动换取新的设备会话；主动退出登录会清除记住的密码。
            com.example.carlauncher.net.AccountAutoLogin.launchOnStartup(this)
        }
        // 桌面自身的前后台计数：语音桥在 Android 12+ 需要据此决定能否从后台拉起前台服务
        if (!guardProc) {
            registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: android.app.Activity) {
                    com.example.carlauncher.util.AppForeground.onActivityStarted()
                }

                override fun onActivityStopped(activity: android.app.Activity) {
                    com.example.carlauncher.util.AppForeground.onActivityStopped()
                }

                override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) = Unit
                override fun onActivityResumed(activity: android.app.Activity) = Unit
                override fun onActivityPaused(activity: android.app.Activity) = Unit
                override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
                override fun onActivityDestroyed(activity: android.app.Activity) = Unit
            })
        }

        // 配置 schema 迁移：必须在任何业务读 Prefs/版式/主题之前跑完；
        // 迁移前会先留一份快照，损坏的版式原文归档后回退默认。
        // 首次启动也会写入 schema，必须在迁移前区分已有桌面和全新安装。
        val existingInstall = !guardProc && com.example.carlauncher.data.Prefs.configSchemaVersion(this) > 0
        if (!guardProc) com.example.carlauncher.data.ConfigMigrations.migrateIfNeeded(this)

        // 容器命令统一调度层：保存应用上下文，供后续非 Root 优先/Root 兜底判断
        com.example.carlauncher.util.PaneShell.init(this)
        // 主题包加载：assets/themes/*.json（内置色板）+ /sdcard/CarLauncher/themes/*.json（用户放的）。
        // 必须在任何 ThemeStore/AppThemes 读取之前，否则第一帧会先落到兜底色板再变一次。
        if (!guardProc) {
            ThemeStore.init(this)
            ThemeStore.register(ThemeAurora)
            ThemePrefs.initializeDesktop(this, existingInstall)
        }

        // 应用列表预热 + 包变化监听：枚举应用和解析图标接近 1 秒，
        // 放到进程启动后台做掉，用户点开应用面板时直接读内存。
        if (!guardProc) com.example.carlauncher.data.AppRepository.start(this)

        // 收件：`/sdcard/CarLauncher/themes/` 下丢着的 .cltheme 开机自动装一遍。
        // 车机上没有系统文件选择器（DocumentsUI 被裁掉）时，这是唯一的导入通道，
        // 所以放在后台线程做 —— 解压 + 校验图片尺寸，别卡第一帧。
        if (!guardProc) {
            Thread {
                runCatching {
                    val list = com.example.carlauncher.theme.ThemePackage.autoImport(this)
                    if (list.isNotEmpty()) {
                        android.util.Log.i("CarApp", "开机自动装上 ${list.size} 套主题包：" + list.joinToString { it.id })
                    }
                }.onFailure { android.util.Log.w("CarApp", "自动导入主题包失败", it) }
                // 主题日/夜壁纸导出到 /sdcard/CarLauncher/wallpapers/，供更换壁纸时直接选
                runCatching { com.example.carlauncher.data.Wallpaper.ensureThemeWallpapers(this) }
                    .onFailure { android.util.Log.w("CarApp", "导出主题壁纸失败", it) }
            }.apply { isDaemon = true; name = "theme-autoload" }.start()
        }

        // 主进程复活时的自检：上次是不是"桌面在前台"的状态下被杀掉的。
        // 是的话就把界面拉回来 —— 系统重启只是把进程拽起来了，Activity 不会自己回来，
        // 用户眼前还是那屏高德（这台机器上 vold 卸载 U 盘时会 SIGTERM 掉正在放歌的进程）。
        if (!guardProc &&
            com.example.carlauncher.util.DeviceProfile.isDefaultHome(this) &&
            com.example.carlauncher.util.Heartbeat.uiWasForeground(this)
        ) {
            com.example.carlauncher.util.Heartbeat.markUi(this, false)
            android.util.Log.w("CarApp", "上次是前台状态下被杀，主动把桌面拉回来")
            val component = android.content.ComponentName(this, MainActivity::class.java)
                .flattenToString()
            Thread {
                runCatching {
                    Thread.sleep(1200)
                    com.example.carlauncher.util.RootShell.exec(
                        "am start -n $component " +
                            "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER",
                        8
                    )
                    Thread.sleep(900)
                    // 容器里的应用可能还占着主屏的全屏栈，按一次 HOME 把桌面提上来
                    com.example.carlauncher.util.RootShell.exec("input keyevent 3", 6)
                }
            }.apply { isDaemon = true; name = "restore-home" }.start()
        }

        // 标准容器路径（无需 Root）：提前在后台准备进程内触摸注入器。
        // 只有系统确实授予 INJECT_EVENTS 时才会就绪，否则直接保持不可用，不碰 su。
        if (!guardProc) {
            com.example.carlauncher.util.DirectTouchInjector.init(this)
            Thread {
                runCatching { com.example.carlauncher.util.DirectTouchInjector.prepare(this) }
            }.apply { isDaemon = true; name = "direct-touch-prepare" }.start()
            if (com.example.carlauncher.data.Prefs.isContainerMode(this)) {
                Thread {
                    runCatching { com.example.carlauncher.util.PaneShell.warmUp(this) }
                }.apply { isDaemon = true; name = "pane-shell-warm" }.start()
            }
        }

        // 常驻 root 注入进程只在用户启用容器模式且系统确实需要 Root 时启动；
        // 已检测为无需 Root 的标准容器不主动触发 su。
        if (!guardProc && com.example.carlauncher.data.Prefs.isContainerMode(this) &&
            !com.example.carlauncher.util.ContainerProbe.isStandard(this)
        ) {
            InputDaemon.warmUp(this)
        }

        // 把容器屏注入的开/关状态同步给 system_server 里那份补丁。
        // 没有启用容器时不写 /data/system 文件，避免普通用户首次启动被 root 授权拦住。
        if (!guardProc && com.example.carlauncher.data.Prefs.isContainerMode(this)) {
            com.example.carlauncher.data.Prefs.syncPaneInjectFile(this)
        }

        // 语音广播进程级接收器：只在主进程注册一次，:guard 进程跳过，避免重复收广播
        if (!guardProc) {
            com.example.carlauncher.voice.VoiceLinkHub.init(this)
            // 动态壁纸组件变化（崩溃/被系统停掉/升级替换/恢复）时，让桌面及时在
            // 系统动态壁纸与主题自带壁纸之间切换，避免停在透明窗口透出系统默认粉色底图
            registerWallpaperModeWatch()
            // 状态栏蓝牙图标：订阅车机蓝牙 App 的真实手机连接状态
            com.example.carlauncher.data.CarBt.start(this)
            com.example.carlauncher.scene.SceneAssistant.init(this)
            // 插件卡片：第三方 APK 通过广播声明卡片、推数据，桌面统一渲染
            com.example.carlauncher.plugin.CardPlugins.init(this)
            // 亮屏才常驻监听唤醒词，灭屏停止释放麦克风
            registerScreenWake()
            // 装了就一直在：系统回收、安装更新把语音进程掐掉之后，自己补拉回来
            keepVoiceAlive()
        }

        // 主进程心跳：守护进程靠它判断"桌面还在不在"
        com.example.carlauncher.util.Heartbeat.start(this)

        // U 盘插拔要第一时间知道：拔盘时播放器得先松手，否则 vold 卸载公共卷
        // 时会把还开着文件的进程 SIGTERM 掉（整台桌面会死，然后高德顶到前台）
        com.example.carlauncher.data.UsbStorage.watch(this)

        // 独立进程的守护：主进程真被打死时把桌面拉回来
        com.example.carlauncher.service.LauncherGuardService.start(this)

        // 预装应用自愈：OTA / 恢复出厂会把 disable-user 还原，开机自查一次
        com.example.carlauncher.util.BloatControl.start(this)

        // 长帧抓栈：主线程卡超过 250ms 就把当时的调用栈打到 logcat（tag=FrameWatch）。
        // 只在主进程开，:guard 进程没有界面，开了纯属浪费。
        if (!guardProc) com.example.carlauncher.util.FrameWatch.start()
    }

    /**
     * 监听系统壁纸组件变化：动态壁纸进程崩溃/被停掉/升级时会回退到系统默认 ImageWallpaper，
     * 此时偏好里的动态壁纸开关仍是 true。收到变化或低频巡检发现组件状态变了，就通知
     * Compose / MainActivity 重新应用窗口与壁纸层，自动回落到主题自带壁纸（或恢复后切回动态壁纸）。
     */
    private fun registerWallpaperModeWatch() {
        val wallpaper = com.example.carlauncher.data.Wallpaper
        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, intent: android.content.Intent?) {
                if (intent?.action == android.content.Intent.ACTION_WALLPAPER_CHANGED) {
                    wallpaper.onSystemWallpaperChanged()
                }
            }
        }
        runCatching {
            registerReceiver(rx, android.content.IntentFilter(android.content.Intent.ACTION_WALLPAPER_CHANGED))
        }
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val tick = object : Runnable {
            private var lastLive: Boolean? = null
            override fun run() {
                runCatching {
                    // 息屏或桌面退到后台时不巡检：动态壁纸组件变化有系统广播兜底，
                    // 回到前台后下一次巡检会重新对齐，不必在后台持续跨系统查询。
                    val pm = getSystemService(android.content.Context.POWER_SERVICE)
                        as android.os.PowerManager
                    if (!pm.isInteractive ||
                        !com.example.carlauncher.util.AppForeground.isVisible
                    ) {
                        handler.postDelayed(this, 15_000)
                        return
                    }
                    val pref = wallpaper.hasSystemLivePref(this@CarApp)
                    val live = pref && wallpaper.isSystemLive(this@CarApp)
                    val prev = lastLive
                    lastLive = live
                    if (prev != null && prev != live) {
                        android.util.Log.i("CarApp", "系统动态壁纸状态变化: $prev -> $live，刷新桌面壁纸模式")
                        wallpaper.onSystemWallpaperChanged()
                    }
                }
                handler.postDelayed(this, 5_000)
            }
        }
        handler.postDelayed(tick, 2_000)
    }

    /**
     * 监听屏幕亮灭：亮屏通知语音 APK 开始常驻唤醒监听，灭屏停止。
     * 用静态广播 ACTION_SCREEN_ON/OFF，必须动态注册（Manifest 收不到这两条）。
     *
     * 不在 Application.onCreate 里直接 startWakeListen：此时桌面还没有可见 Activity，
     * 本机车机 ROM 会把前台服务请求挂成 app=null 的 ServiceRecord，后续再拉也起不来。
     * 老系统先让语音自检，其余交给 MainActivity.onResume，桌面可见后才发起。
     */
    private fun registerScreenWake() {
        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, i: android.content.Intent?) {
                com.example.carlauncher.nav.AmapStatus.screenChanged()
                com.example.carlauncher.scene.SceneAssistant.onScreen(i?.action == android.content.Intent.ACTION_SCREEN_ON)
                when (i?.action) {
                    android.content.Intent.ACTION_SCREEN_ON ->
                        com.example.carlauncher.voice.VoiceBridge.startWakeListen(ctx ?: this@CarApp)
                    android.content.Intent.ACTION_SCREEN_OFF -> {
                        com.example.carlauncher.data.WallpaperLibrary.trimPreviews()
                        com.example.carlauncher.voice.VoiceBridge.stopWakeListen(ctx ?: this@CarApp)
                    }
                }
            }
        }
        val f = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_SCREEN_ON)
            addAction(android.content.Intent.ACTION_SCREEN_OFF)
        }
        registerReceiver(rx, f)
    }

    /**
     * 语音保活：只要语音 APK 装着且用户开启“开机自动启动”，就应当随时叫得醒。
     *
     * 之前的拉起只有两个时机 —— 桌面进程启动、亮屏广播。系统按内存压力清掉语音进程、
     * 或者装新版 APK 把进程杀了之后，这两个时机都不会再来，于是"语音用不了"，
     * 必须手动开一次才恢复。这里每 30 秒看一眼：开着自动启动就发一次唤醒监听
     * （服务已在跑时这条命令幂等，唤醒引擎会直接返回），关掉就不自动拉，没装则清理残留图标。
     *
     * 只在亮屏且桌面可见时补：灭屏是明确要释放麦克风的，别把监听又拉起来；
     * 桌面不可见时启动会被系统限制或卡住，等回到桌面由 onResume 补启。
     */
    private fun keepVoiceAlive() {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() {
                runCatching {
                    val pm = getSystemService(android.content.Context.POWER_SERVICE)
                        as android.os.PowerManager
                    if (pm.isInteractive && com.example.carlauncher.util.AppForeground.isVisible &&
                        com.example.carlauncher.voice.VoiceBridge.isInstalled(this@CarApp)
                    ) {
                        com.example.carlauncher.voice.VoiceBridge.startWakeListen(this@CarApp)
                    }
                }.onFailure { android.util.Log.w("CarApp", "语音保活检查失败", it) }
                handler.postDelayed(this, 30_000)
            }
        }
        // 首次巡检要快：刚开机/刚装完包时那次立即拉起常被系统丢掉
        //（包还在 stopped 状态），实测要过一会儿才拉得起来，3 秒后补一刀
        handler.postDelayed(tick, 3_000)
    }
}
