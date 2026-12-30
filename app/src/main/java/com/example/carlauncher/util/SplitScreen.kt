package com.example.carlauncher.util

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.content.Context
import android.content.ContextWrapper

/**
 * 系统级分屏封装。
 *
 * 应用自己不能"请求分屏"——平台只把窗口模式当成 ActivityOptions 的一部分交给系统。
 * 这里不去调隐藏方法（targetSdk 高了会被 hiddenapi 拦），而是直接往 options bundle
 * 里放窗口模式那个键：ActivityOptions 内部本来就是用它序列化的，系统解析时认同一个键。
 *
 * 效果：把高德塞进左半边，本应用被系统自动挤到右半边，两边都是真窗口、都能操作。
 */
object SplitScreen {

    private const val MODE_FULLSCREEN = 1
    private const val MODE_SPLIT_PRIMARY = 3
    private const val MODE_SPLIT_SECONDARY = 4

    private const val KEY_WINDOWING_MODE = "android:activity.windowingMode"

    /** 目标应用进分屏左半边，本应用会被挤到右半边 */
    fun launchPrimary(activity: Activity, intent: Intent): Boolean =
        launchIn(activity, intent, MODE_SPLIT_PRIMARY)

    /** 目标应用进分屏右半边 */
    fun launchSecondary(activity: Activity, intent: Intent): Boolean =
        launchIn(activity, intent, MODE_SPLIT_SECONDARY)

    /**
     * 退出分屏。
     *
     * 不能用 startActivity 把自己以全屏模式重新拉起来 —— 当前实例还在任务栈里，
     * singleTask 会走 onNewIntent，窗口模式参数直接被丢掉，人还卡在右半边。
     * 结束自己最干净：secondary 清空后系统会拆掉分屏，并把桌面重新拉起成全屏。
     */
    fun exit(activity: Activity) {
        activity.finish()
    }

    private fun launchIn(activity: Activity, intent: Intent, mode: Int): Boolean =
        runCatching {
            val opts = ActivityOptions.makeBasic().toBundle()
            opts.putInt(KEY_WINDOWING_MODE, mode)
            activity.startActivity(intent, opts)
            true
        }.getOrElse { false }
}

/** Compose 里拿 Activity：LocalContext 不一定是 Activity，要顺着 ContextWrapper 往上剥 */
fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
