package com.example.carlauncher.voice

/**
 * 语音麦克风前台服务启动策略（纯逻辑，便于单测）。
 *
 * 桌面只在自身 Activity 可见时启动语音服务：
 *  - Android 12（API 31）起，targetSdk 31+ 的应用在后台默认不能启动前台服务；
 *  - 实测本机 Android 10 车机在开机早期由 Application.onCreate 直接调
 *    startForegroundService 时，系统会把请求留在 app=null 的 ServiceRecord 里，
 *    之后即使桌面回到前台再拉起，也只会复用这条记录而不会真正启动语音进程，
 *    造成开机后唤醒监听一直不工作。因此所有受支持版本都要求桌面可见再启动，
 *    后台期间暂缓，由 MainActivity.onResume 调用 resumeWakeIfNeeded 补启。
 *
 * Android 14（API 34）起，targetSdk 34+ 的应用在后台还不能创建 microphone 类型的
 * 前台服务；桌面可见时也改用 PendingIntent 发起，走系统允许的例外路径。
 */
internal object VoiceStartPolicy {
    const val ANDROID_14_API = 34

    /** 每次相对于上次检查的间隔，开机约 1.2、5.8、12.4 秒各一次，收到实际服务应答即结束。 */
    fun bootCheckDelay(sdk: Int, elapsedMs: Long, attempt: Int, confirmed: Boolean): Long? {
        if (confirmed || sdk !in 26..29 || elapsedMs !in 0L..120_000L) return null
        return when (attempt) {
            0 -> 1_200L
            1 -> 4_600L
            2 -> 6_600L
            else -> null
        }
    }

    /** 只在老车机开机期间使用同签名入口。Android 11+ 保持原有可见桌面流程。 */
    fun allowBootEntry(sdk: Int, elapsedMs: Long, enabled: Boolean, defaultHome: Boolean,
                       screenOn: Boolean, granted: Boolean): Boolean =
        sdk in 26..29 && elapsedMs in 0L..120_000L && enabled && defaultHome && screenOn && granted

    /** 所有受支持版本都要求桌面可见后再拉起语音前台服务，避免后台/开机早期请求被卡住。 */
    fun requiresVisibleUi(sdkInt: Int): Boolean = true

    fun canStartMicrophoneFgs(sdkInt: Int, desktopVisible: Boolean): Boolean =
        desktopVisible

    /** API 34+ 的 microphone FGS 需要由可见应用发送 PendingIntent 来触发。 */
    fun shouldUsePendingIntent(sdkInt: Int): Boolean = sdkInt >= ANDROID_14_API
}
