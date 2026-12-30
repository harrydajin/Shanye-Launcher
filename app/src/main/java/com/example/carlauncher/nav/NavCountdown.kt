package com.example.carlauncher.nav

import com.example.carshared.SpokenControls
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** 每秒检查一次当前目标和地图，到点后再核对一次。具体动作由各自的页面决定。 */
internal object NavCountdown {
    const val SECONDS = 5

    // LEVEL 是给声纹 UI 用的瞬时值，续听开麦时的底噪也会越线。只有自动出发保留这个保守门槛。
    fun stopOnLevel(departureSeconds: Int, level: Float) = departureSeconds > 0 && level > 0.30f

    private val filler = Regex("[嗯呃唔啊哦额]{1,3}")
    fun ignoreNoise(routeSeconds: Int, text: String): Boolean {
        if (routeSeconds <= 0) return false
        val cleaned = SpokenControls.clean(text)
        return cleaned.isEmpty() || filler.matches(cleaned)
    }

    fun keepOnBegin(session: Boolean, routeSeconds: Int, resumingDeparture: Boolean) =
        session && (routeSeconds > 0 || resumingDeparture)

    suspend fun await(
        now: () -> Long,
        valid: suspend () -> Boolean,
        tick: (Int) -> Unit,
        sleep: suspend (Long) -> Unit = { delay(it) }
    ): Boolean {
        val start = now()
        for (left in SECONDS downTo 1) {
            currentCoroutineContext().ensureActive()
            tick(left)
            if (!valid()) return false
            // 前台探测占用的时间计入本秒。卡顿超过一秒时不追赶跳秒。
            val wait = start + (SECONDS - left + 1) * 1000L - now()
            if (wait !in 1L..1000L) return false
            sleep(wait)
        }
        if (!valid()) return false
        currentCoroutineContext().ensureActive()
        return now() - start in SECONDS * 1000L until (SECONDS + 1) * 1000L
    }
}
