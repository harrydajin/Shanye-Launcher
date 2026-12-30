package com.example.carwallpaper

import android.graphics.Bitmap

/**
 * 当前动态壁纸的最新低分辨率镜像帧。
 *
 * 供桌面通过 [SceneStateProvider] 的 `get_frame` 读取，用来给磨砂卡片取背景。
 * 这里只保存最近一帧（不重绘、不改写），由壁纸渲染线程周期性发布。
 */
object FrameHub {
    @Volatile
    var latest: Bitmap? = null
        private set

    @Volatile
    var version: Long = 0L
        private set

    /** 当前帧是否已经在壁纸进程 GPU 上模糊过（新桌面据此跳过 CPU 模糊） */
    @Volatile
    var blurred: Boolean = false
        private set

    fun publish(frame: Bitmap, preblurred: Boolean = false) {
        latest = frame
        blurred = preblurred
        version++
    }

    fun clear() {
        latest = null
        blurred = false
        version++
    }
}