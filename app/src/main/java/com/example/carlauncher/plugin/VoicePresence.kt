package com.example.carlauncher.plugin

import android.os.Handler
import android.os.IBinder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Main-thread only. A saved plugin manifest or a running settings process is not a live service. */
internal class VoicePresence(private val main: Handler, private val checkOldService: () -> Unit) {
    var running by mutableStateOf(false)
        private set
    private var token: IBinder? = null
    private var death: IBinder.DeathRecipient? = null
    private val expire = Runnable { clear() }
    private val verify = Runnable {
        main.postDelayed(expire, 6_000)
        checkOldService()
    }

    fun report(started: Boolean, handle: IBinder?) {
        if (!started) return clear()
        if (handle != null && token === handle) return
        detach()
        if (handle != null) {
            val listener = IBinder.DeathRecipient {
                main.post { if (token === handle) clear() }
            }
            if (runCatching { handle.linkToDeath(listener, 0) }.isFailure) {
                running = false
                return
            }
            token = handle
            death = listener
        } else {
            // 1.0.79 reports the service flag without a token. Only ask again after a quiet interval.
            main.postDelayed(verify, 15_000)
        }
        running = true
    }

    fun clear() {
        detach()
        running = false
    }

    private fun detach() {
        main.removeCallbacks(verify)
        main.removeCallbacks(expire)
        death?.let { runCatching { token?.unlinkToDeath(it, 0) } }
        death = null
        token = null
    }
}
