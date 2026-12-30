package com.example.carlauncher.util

/**
 * 记录桌面进程当前是否有可见 Activity。
 *
 * Android 12 起，应用处于后台时默认不能启动前台服务；Android 14 起又对
 * microphone 等“仅在使用时”权限类型的前台服务增加限制。桌面拉起语音 APK 的
 * 麦克风前台服务前需要知道自己是不是在前台；这里由 CarApp 注册
 * ActivityLifecycleCallbacks 维护计数，只反映桌面自身，不把其他应用的可见状态混进来。
 */
object AppForeground {
    @Volatile
    private var startedActivities: Int = 0

    val isVisible: Boolean
        get() = startedActivities > 0

    fun onActivityStarted() {
        startedActivities += 1
    }

    fun onActivityStopped() {
        if (startedActivities > 0) startedActivities -= 1
    }
}