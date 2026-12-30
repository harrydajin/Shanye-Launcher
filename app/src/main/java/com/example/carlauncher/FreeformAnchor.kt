package com.example.carlauncher

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log

/**
 * 自由窗口的"占位窗口"，没有任何界面。
 *
 * 为什么需要它：freeform 栈里只要没有 task，栈就会被系统回收；下一次用
 * `am start --windowingMode 5` 启动应用时，栈是现场新建的，尺寸还是整屏，
 * 于是应用先以全屏窗口出生、几百毫秒后才被 `am task resize` 收进格子 ——
 * 用户看到的就是"自由窗口也要先全屏闪一下"。
 *
 * 所以启动真正的应用之前，先把这个透明窗口丢进 freeform 栈，把栈建出来、
 * 用 `am stack resize` 把栈的尺寸改成格子大小。之后新应用一出生就在容器
 * 位置，不存在全屏那一帧。
 *
 * 它透明、不进最近任务、不持有任何资源，缩在目标应用下面，用户看不到也
 * 摸不到。
 *
 * 另外它还是容器里"发深链"的信道（见 [deliver]）：跨屏启动会被这台 ROM 的
 * launchToSide 把 task 侧拉回主屏，而同屏启动不会。
 */
class FreeformAnchor : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i("FreeformAnchor", "anchor onCreate pkg=${intent?.getStringExtra(EXTRA_PKG)} uri=${intent?.getStringExtra(EXTRA_URI)}")
        // 这个窗口只用来"占住一个栈"，绝对不能接收触摸 —— 它铺在最上层，
        // 一旦能吃事件，底下整个桌面就点不动了（实测过：起完锚点后点哪都没反应）。
        window.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        )
        // 注意：这里**不能**自己退出。
        //
        // 跨屏搬 task 靠"目标屏上得有一个现成的栈"接住它。如果锚点自己撤了，
        // 栈会在 task 还没落稳的时候被系统回收，那个 task 随之销毁重建 ——
        // 表现就是"从全屏退回容器时应用重启了"（实测 taskId 949 → 952）。
        //
        // 所以每块屏常驻一个透明锚点，栈永不销毁，搬来搬去都是同一个 task。
        // 它透明、不可触摸、不进最近任务，缩在目标应用下面，用户看不到也点不到。
        //
        // 例外：这次是来转投深链的（带 dl_uri），转完就撤，免得同一块屏上
        // 越堆越多个锚点实例，把栈里的 task 顺序搅乱。
        val pkg = intent?.getStringExtra(EXTRA_PKG)
        val uri = intent?.getStringExtra(EXTRA_URI)
        if (!pkg.isNullOrBlank() && !uri.isNullOrBlank()) deliver(pkg, uri)
    }

    /**
     * 锚点实例已经在那块屏上常驻时，新的转投请求会以 onNewIntent 落到它身上
     * （实测 `am start` 对同一个透明窗口直接复用，不会再走 onCreate）。
     * 不接这一下，第二次以后的点击就全都静默失败。
     */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        Log.i("FreeformAnchor", "anchor onNewIntent pkg=${intent?.getStringExtra(EXTRA_PKG)}")
        val pkg = intent?.getStringExtra(EXTRA_PKG)
        val uri = intent?.getStringExtra(EXTRA_URI)
        if (!pkg.isNullOrBlank() && !uri.isNullOrBlank()) deliver(pkg, uri)
    }

    /**
     * 由锚点自己把深链交给高德。
     *
     * 关键在**不带 launchDisplayId**：发起者是本 activity，它的窗口就在容器
     * 那块屏上，系统按"同屏启动"处理，不会触发 ROM 的 launchToSide 补刀；
     * 从桌面或 root shell 直接投就一定会被侧拉回主屏 —— 那正是"点一下首页
     * 的加油站，整块屏幕变成地图"的来源。
     */
    private fun deliver(pkg: String, uri: String) {
        Thread {
            val ok = runCatching {
                val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                i.setPackage(pkg)
                i.addCategory(Intent.CATEGORY_DEFAULT)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
                true
            }.getOrDefault(false)
            Log.i("FreeformAnchor", "转投 $pkg ok=$ok uri=$uri")
            // 不 finish：这个实例就是那块屏的"栈撑子"，撤了栈会被回收，
            // 下次搬应用进来又要重建（应用会在中途重启一次）。
        }.apply { isDaemon = true; name = "anchor-deliver" }.start()
    }

    companion object {
        const val EXTRA_PKG = "dl_pkg"
        const val EXTRA_URI = "dl_uri"
    }
}
