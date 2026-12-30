package com.example.carlauncher.ui.anim

import java.util.concurrent.atomic.AtomicInteger

/**
 * 全局过渡闸门：主题换板这类整屏过渡进行时，让音频频谱等高频刷新先停一下，
 * 把一帧的主线程/GPU 预算让给过渡本身。卡片磨砂镜像不在此列——它必须跟着
 * 壁纸昼夜进度继续更新，停掉会导致过渡结束后才突然跳到新帧。
 *
 * 用原子计数而不是 Compose State：只给协程/绘制回调里的 `isActive()` 读，
 * 值变化不需要触发任何重组；嵌套/连续过渡结束也不会把状态误清掉。
 */
object UiTransition {
    private val activeCount = AtomicInteger(0)

    val isActive: Boolean
        get() = activeCount.get() > 0

    fun begin() {
        activeCount.incrementAndGet()
    }

    fun end() {
        while (true) {
            val cur = activeCount.get()
            if (cur <= 0) return
            if (activeCount.compareAndSet(cur, cur - 1)) return
        }
    }
}