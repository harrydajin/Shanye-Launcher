package com.example.carlauncher.util

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 顶栏三读数（CPU / RAM / GPU）的唯一采样者。
 *
 * 采用引用计数：只有可见的顶栏真正需要某项读数时才启动采样协程，
 * 顶栏隐藏 / 桌面退到后台 / 没有人订阅时立刻停止，不再常驻空转。
 *
 * 整机仍只有一个协程在采，结果放进 StateFlow，所有顶栏读同一份，
 * 切页面不清零、偶发失败保留上一轮好值（见 merge）。
 */
object SysLoadHub {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(SysLoad.Sample.EMPTY)
    val state: StateFlow<SysLoad.Sample> = _state.asStateFlow()

    private var job: Job? = null
    private var subscribers = 0
    @Volatile
    private var gpuSubscribers = 0
    private var stoppedAt = 0L
    private val lock = Any()

    /**
     * 订阅负载读数。必须与 [release] 成对调用（放在 try/finally 里）。
     * [wantGpu] 为 false 时只采 CPU / 内存，不读取 GPU 节点也不走 su。
     */
    fun acquire(ctx: Context, wantGpu: Boolean = true) {
        synchronized(lock) {
            subscribers++
            if (wantGpu) gpuSubscribers++
            if (job?.isActive == true) return
            val app = ctx.applicationContext
            // 长时间没有订阅者后重新开始采样：旧读数可能已经过时，清空重采
            if (stoppedAt != 0L &&
                System.currentTimeMillis() - stoppedAt > STALE_AFTER_MS
            ) {
                _state.value = SysLoad.Sample.EMPTY
            }
            stoppedAt = 0L
            job = scope.launch {
                // 第一轮 CPU 只是建基准（返回 -1），别等满 2 秒才补第二帧
                _state.value = merge(_state.value, SysLoad.sample(app, gpuSubscribers > 0))
                delay(500L)
                while (isActive) {
                    val wantGpuNow = gpuSubscribers > 0
                    val s = SysLoad.sample(app, wantGpuNow)
                    _state.value = merge(_state.value, s)
                    // 某一项这轮没读到就快点再试一次，别把 "—" 挂满两秒
                    val missing = s.cpu < 0 || s.mem < 0 || (wantGpuNow && s.gpu < 0)
                    delay(if (missing) 1200L else 2000L)
                }
            }
        }
    }

    /** 取消一次订阅；最后一个订阅者离开时停止采样协程 */
    fun release(wantGpu: Boolean = true) {
        synchronized(lock) {
            subscribers = (subscribers - 1).coerceAtLeast(0)
            if (wantGpu) gpuSubscribers = (gpuSubscribers - 1).coerceAtLeast(0)
            if (subscribers == 0) {
                job?.cancel()
                job = null
                stoppedAt = System.currentTimeMillis()
            }
        }
    }

    /** 新的好值覆盖旧值；这轮读不到的那一项沿用上一轮，不擦成 -1 */
    private fun merge(old: SysLoad.Sample, new: SysLoad.Sample) = SysLoad.Sample(
        cpu = if (new.cpu >= 0) new.cpu else old.cpu,
        mem = if (new.mem >= 0) new.mem else old.mem,
        gpu = if (new.gpu >= 0) new.gpu else old.gpu
    )

    private const val STALE_AFTER_MS = 30_000L
}