package com.shanoye.voice

import java.util.concurrent.atomic.AtomicInteger

/** Service destruction and recorder / recognizer shutdown can arrive in either order. */
internal class ListenHandoff(private val onIdle: () -> Unit) {
    private val owners = AtomicInteger()
    val busy get() = owners.get() != 0

    fun acquire() { owners.incrementAndGet() }

    fun release() {
        if (owners.decrementAndGet() == 0) onIdle()
    }

    // Reserve before scheduling. Even a cancelled worker that never opened the mic must release.
    fun launch(name: String, work: () -> Unit) {
        acquire()
        try {
            Thread({
                try { work() } finally { release() }
            }, name).apply { isDaemon = true }.start()
        } catch (e: Throwable) {
            release()
            throw e
        }
    }
}
