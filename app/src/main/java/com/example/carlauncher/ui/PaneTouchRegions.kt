package com.example.carlauncher.ui

import android.graphics.RectF

/**
 * 当前可见的应用容器在窗口坐标系里的矩形区域。
 *
 * 桌面中间层挂着一个页面级双指缩放手势（Initial 阶段会消费多指事件）。
 * 容器里的应用（高德等）需要完整拿到多指触摸，所以手势入口先查这里：
 * 手指落在任一容器矩形内时，这轮手势完全交给容器，桌面不参与缩放/编辑。
 *
 * 用窗口坐标而不是 root 坐标：容器会被分屏、拖拽、翻页平移，也会受状态栏/
 * 页面内边距影响；统一换算到窗口坐标后，两边比的是同一套位置。
 */
object PaneTouchRegions {
    private val rects = HashMap<Any, RectF>()

    @Synchronized
    fun update(key: Any, rect: RectF) {
        val cached = rects[key]
        if (cached != null) cached.set(rect) else rects[key] = RectF(rect)
    }

    @Synchronized
    fun remove(key: Any) {
        rects.remove(key)
    }

    @Synchronized
    fun contains(x: Float, y: Float): Boolean {
        for (r in rects.values) {
            if (x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) return true
        }
        return false
    }

    @Synchronized
    fun clear() {
        rects.clear()
    }
}