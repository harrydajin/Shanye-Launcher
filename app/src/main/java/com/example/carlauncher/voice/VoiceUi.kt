package com.example.carlauncher.voice

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * 语音助手“正在收音”状态（灵动岛/备用面板共用）。
 *
 * 语音面板已经整体迁到灵动岛/桌面备用面板，这里只保留底栏图标需要的 busy 标记：
 * 收音开始置 true，收到 END 或取消后清掉；另配 18 秒超时兜底，防止语音端被系统
 * 杀掉、END 没发出来时图标一直转圈。
 */
object VoiceUi {

    var busy by mutableStateOf(false)
        private set

    private const val BUSY_TIMEOUT_MS = 18_000L
    private val handler = Handler(Looper.getMainLooper())
    private var busyGen = 0

    /** 开始收音（每次 BEGIN/TEXT 都会续期） */
    fun busyStart() {
        busy = true
        val gen = ++busyGen
        handler.postDelayed({
            if (gen == busyGen) busy = false
        }, BUSY_TIMEOUT_MS)
    }

    /** 收音结束（END），或者启动失败 */
    fun busyEnd() {
        busyGen++
        busy = false
    }
}