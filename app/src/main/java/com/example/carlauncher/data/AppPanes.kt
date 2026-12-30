package com.example.carlauncher.data

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import com.example.carlauncher.MainActivity

/**
 * 桌面内嵌容器的全局状态。
 *
 * 为什么要一个全局单例：打开应用的入口散落在好几个地方（桌面 Dock、应用列表、
 * 导航引擎、卡片），以前它们是各自 `startActivity(VirtualSplitActivity)`。
 * 现在应用画面是嵌进桌面里的，不是另起一个页面，所以必须先有一个"当前要放
 * 什么"的共享状态，桌面那边才能据此把应用层画出来。
 *
 * 状态为空 = 应用层不存在，user 看到的是普通桌面。
 */
object AppPanes {

    /**
     * 一块常驻的虚拟屏。
     *
     * 为什么必须放在进程级单例、而不是跟着 [ui.PaneState]（Compose 的 remember）：
     * 桌面 Activity 一销毁，remember 的东西全没了，虚拟屏会被 release。而这块
     * ROM 在虚拟屏 release 后**不会回收上面的应用窗口**，它们变成挂在已销毁
     * displayId 上的僵尸 WindowState，继续占着窗口焦点；实测能堆十几个，
     * `am force-stop`、`kill -9`、`am stack move-task` 都清不掉，只有重启系统
     * 才干净。之后进容器的应用分不到焦点，InputDispatcher 把触摸挂起十秒后
     * 丢弃 —— 用户看到的就是"画面正常、怎么点都没反应"。
     *
     * 存在这里，屏就跟着进程活；下次进容器只要包名没变，直接把输出面接回去，
     * 秒开且不产生任何残留。
     */
    class Screen(
        val pkg: String,
        val session: com.example.carlauncher.util.VirtualPane.Session,
        val displayId: Int
    )

    @Volatile
    var leftScreen: Screen? = null

    @Volatile
    var rightScreen: Screen? = null

    fun screenOf(left: Boolean): Screen? = if (left) leftScreen else rightScreen

    fun putScreen(left: Boolean, s: Screen?) {
        if (left) leftScreen = s else rightScreen = s
    }

    /**
     * 桌面此刻是不是可见（onResume 之间）。
     *
     * 用途只有一个：桌面已经在前台时，[open] 不要再 startActivity 一次。
     * 从桌面自己的 Dock 点应用就是这种情况 —— 每点一次都重新走一遍
     * Activity 启动流程（Intent 解析、栈重排、可能还有 onNewIntent），
     * 纯属白花 100–200ms，还可能让首帧闪一下。
     */
    @Volatile
    var desktopVisible: Boolean = false

    /**
     * 这个进程里有没有试过"自动恢复容器"。
     *
     * Activity 重建（换主题、改分辨率）会再走一遍 onCreate，没有这个标记
     * 就会在容器正跑着的时候再拉一次应用。
     */
    @Volatile
    var restoreTried: Boolean = false

    /** 主应用（单格时就是它，双格时是左格） */
    val primary = mutableStateOf<String?>(null)

    /** 副应用（双格时是右格），null 表示单格 */
    val secondary = mutableStateOf<String?>(null)

    /**
     * 小部件槽位。
     *
     * -1 = 这一格放的是应用；>= 0 时这个值是 AppWidget 的 id，格子改画 widget。
     *
     * 为什么用两个独立字段而不是搞一个 sealed class：Compose 的状态跟踪是按
     * 字段读的，把"内容源"塞进一个对象里，改 widget 会连带触发应用分支重组，
     * 虚拟屏那边被重建一次，应用就被踢回主屏。分开存，两条路互不打扰。
     */
    val primaryWidget = mutableStateOf(-1)
    val secondaryWidget = mutableStateOf(-1)

    /** 1 = 单格全宽，2 = 左右分屏 */
    val paneCount = mutableStateOf(1)

    /**
     * 用自由窗口跑在容器里的那个应用。
     *
     * 为什么要有这一路：虚拟屏（VirtualDisplay）上的窗口在这台 ROM 上
     * 收不到触摸 —— 画面能出来，点哪都没反应。自由窗口是主屏上的真窗口，
     * 触摸走系统的正常分发，天然可用。
     *
     * 两种形态在界面上是同一个"容器"：虚拟屏那路把画面画进格子里，
     * 这一路发一个位置大小正好等于格子的窗口。用户看不出区别。
     */
    val freeformApp = mutableStateOf<String?>(null)

    /** 上面那个窗口的 task id，用来 resize / 收掉它 */
    @Volatile
    var freeformTask: Int = -1

    fun setFreeform(pkg: String, taskId: Int) {
        primary.value = null
        primaryWidget.value = -1
        freeformApp.value = pkg
        freeformTask = taskId
    }

    fun clearFreeform() {
        freeformApp.value = null
        freeformTask = -1
    }

    /** 容器里此刻有没有东西（虚拟屏或自由窗口） */
    fun hasAnything(): Boolean =
        primary.value != null || primaryWidget.value >= 0 || freeformApp.value != null

    /**
     * 在桌面里打开一个应用。
     *
     * 先写状态再拉桌面：桌面可能不在栈顶（用户是从别的地方点的），
     * 拉起来之后 Compose 才会读到 primary 的变化。顺序反过来的话，
     * 桌面先冒出来还是旧状态，应用要等下一次重组才出现，看着像"点了没反应"。
     */
    fun open(ctx: Context, pkg: String): Boolean {
        if (pkg.isBlank()) return false
        primary.value = pkg
        // 运行栏要能看到它 —— 不登记的话，冷启动自动恢复出来的容器应用
        // 在底栏是"没有正在运行的应用"，用户连点它进全屏的入口都没有。
        RunningApps.note(pkg)
        // 记下来：桌面下次冷启动时把这个应用放回容器，用户不必再点一次
        Prefs.setPaneLastApp(ctx, pkg)
        // 这一格从"小部件"切回"应用"：widget 的 id 必须还回去，
        // 不还的话那个实例会一直挂在系统里，每切一次泄漏一个
        val oldWidget = primaryWidget.value
        primaryWidget.value = -1
        if (oldWidget >= 0) {
            com.example.carlauncher.widget.WidgetHost.delete(ctx, oldWidget)
        }
        // 桌面已经在前台：状态写进去，Compose 下一帧就把它画出来，
        // 不必再走一次 Activity 启动
        if (desktopVisible) return true
        val i = Intent(ctx, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        return runCatching { ctx.startActivity(i) }.isSuccess
    }

    /** 在主格里放一个小部件（appWidgetId 由 WidgetHost.bind 分配） */
    fun openWidget(ctx: Context, appWidgetId: Int): Boolean {
        if (appWidgetId < 0) return false
        primary.value = null
        primaryWidget.value = appWidgetId
        if (desktopVisible) return true
        val i = Intent(ctx, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        return runCatching { ctx.startActivity(i) }.isSuccess
    }

    /** 副格里放一个小部件 */
    fun openSplitWidget(appWidgetId: Int) {
        if (appWidgetId < 0) return
        secondary.value = null
        secondaryWidget.value = appWidgetId
        paneCount.value = 2
    }

    /** 关掉应用层，回到普通桌面 */
    fun close() {
        primary.value = null
        secondary.value = null
        primaryWidget.value = -1
        secondaryWidget.value = -1
        paneCount.value = 1
    }

    /** 分屏：把副应用挂上来 */
    fun openSplit(pkg: String) {
        if (pkg.isBlank()) return
        secondary.value = pkg
        secondaryWidget.value = -1
        paneCount.value = 2
    }

    /** 并回单格，但保留应用继续跑 */
    fun closeSplit() {
        secondary.value = null
        secondaryWidget.value = -1
        paneCount.value = 1
    }

    fun isOpen(): Boolean = primary.value != null || primaryWidget.value >= 0
}
