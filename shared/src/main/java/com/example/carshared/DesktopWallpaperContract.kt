package com.example.carshared

/** 同签名桌面负责持久化用户的选择。只传递 Surface，不通过 Binder 逐帧传图。 */
object DesktopWallpaperContract {
    const val LAUNCHER = "com.example.carlauncher"
    const val RECEIVER = "com.example.carlauncher.data.LiveWallpaperModeReceiver"
    const val WALLPAPER = "com.example.carwallpaper"
    const val SERVICE = "com.example.carwallpaper.DesktopWallpaperService"
    const val ACTION = "com.example.carlauncher.action.DESKTOP_WALLPAPER"

    // 每次绑定一个新的非零 id，迟到的尺寸、可见性和关闭消息不能影响下一张画布。
    const val ATTACH = 1
    const val RESIZE = 2
    const val DETACH = 3
    const val VISIBILITY = 4
}
