package com.example.carlauncher.util

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 挂起直到 Lifecycle 至少处于 RESUMED；已经在前台时直接返回。
 *
 * 给 Composable 里的常驻轮询用：不可见时协程停在这里，不再定时醒来；
 * 回到前台后立刻继续执行，首轮会马上刷新一次状态。
 */
suspend fun Lifecycle.awaitResumed() {
    if (currentState.isAtLeast(Lifecycle.State.RESUMED)) return
    suspendCancellableCoroutine { cont ->
        val observer = object : LifecycleEventObserver {
            override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                if (source.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    source.lifecycle.removeObserver(this)
                    if (cont.isActive) cont.resume(Unit)
                } else if (event == Lifecycle.Event.ON_DESTROY) {
                    source.lifecycle.removeObserver(this)
                    cont.cancel()
                }
            }
        }
        addObserver(observer)
        cont.invokeOnCancellation { removeObserver(observer) }
        // addObserver 在非主线程可能不会同步回调，这里再主动确认一次
        if (currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            removeObserver(observer)
            if (cont.isActive) cont.resume(Unit)
        }
    }
}