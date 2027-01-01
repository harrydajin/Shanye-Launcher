package com.shanoye.voice

import android.content.*
import android.content.pm.PackageManager
import android.os.*
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

/** Package replacement may stop the same service twice. Allow both phases, then back off. */
internal fun wakeRetryDelay(disconnected: Boolean, previousFailures: Int): Long = when {
    disconnected && previousFailures == 0 -> 3_000L
    disconnected && previousFailures == 1 -> 5_000L
    previousFailures < 2 -> 30_000L
    previousFailures < 4 -> 60_000L
    else -> 300_000L
}

/** A fixed, separately installed and explicitly enabled keyword service. Never loads external code. */
internal object WakeProvider {
    private const val PKG = "com.shanoye.extension.wake"
    private const val PERMISSION = "com.example.carlauncher.permission.ECOSYSTEM_IPC"
    private val component = ComponentName(PKG, "$PKG.Detector")
    private val next = AtomicInteger()
    // Opening a heavy settings screen must not delay acknowledgements or wake events.
    // This thread is created only on a device that actually enables the local service.
    private val link by lazy { Handler(HandlerThread("wake-link").apply { start() }.looper) }
    @Volatile private var active: Channel? = null
    @Volatile private var reason = ""
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("voice_prefs", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("use_local_detector", false)
    fun select(ctx: Context, use: Boolean) {
        prefs(ctx).edit().putBoolean("use_local_detector", use).apply()
        if (!use) stop()
    }
    fun label(ctx: Context): String? = runCatching {
        val pm = ctx.packageManager
        val service = pm.getServiceInfo(component, 0)
        if (!service.enabled || !service.applicationInfo.enabled || !service.exported ||
            service.permission != PERMISSION || service.packageName != PKG ||
            pm.checkSignatures(ctx.packageName, PKG) != PackageManager.SIGNATURE_MATCH) return null
        service.loadLabel(pm).toString().take(32)
    }.getOrNull()
    fun connecting() = active != null
    fun ready() = active?.ready == true
    fun status() = active?.let {
        if (it.ready) it.name else (if (SherpaWake.fallbackReady()) "Sherpa · " else "") + reason.ifBlank { "正在连接" }
    } ?: if (SherpaWake.fallbackReady()) "Sherpa" else "暂未监听"
    fun start(ctx: Context, word: String) {
        stop()
        if (!enabled(ctx)) return
        val name = label(ctx) ?: return
        reason = "正在准备 $name"
        val channel = Channel(ctx.applicationContext,word,name)
        active = channel
        link.post { channel.connect() }
    }
    fun stop() {
        val old = active ?: return
        active = null
        link.post { old.close() }
    }
    fun feed(samples: FloatArray): Int = active?.send(samples) ?: FALLBACK
    const val FALLBACK = 0
    const val LISTENING = 1
    const val HIT = 2

    private class Channel(val ctx: Context, val word: String, val name: String) : ServiceConnection {
        @Volatile var ready = false
        @Volatile var hit = false
        @Volatile var remote: Messenger? = null
        private var bound = false
        private var retryPending = false
        private var failures = 0
        private var uid = -1
        @Volatile var id = 0
        private val pending = AtomicInteger()
        private val retry = Runnable {
            retryPending = false
            if (active === this) connect()
        }
        private val stable = Runnable { if (active === this && ready) failures = 0 }
        private val timeout = Runnable { if (!ready) fail("连接超时") }
        private val responses = Messenger(Handler(link.looper) { m ->
            if (active === this && m.sendingUid == uid && m.arg1 == id && remote != null) {
                when (m.what) {
                    10 -> {
                        link.removeCallbacks(timeout)
                        ready = true
                        link.removeCallbacks(stable)
                        link.postDelayed(stable, 10_000L)
                        Log.i("WakeProvider","local keyword service ready")
                    }
                    11 -> if (ready) hit = true
                    12 -> pending.decrementAndGet()
                    13 -> fail(if (m.arg2 == 18006) "请检查系统时间" else "服务不可用（${m.arg2}）")
                }
            }
            true
        })
        fun connect() {
            if (active !== this || bound) return
            try {
                if (label(ctx) == null) return fail("未找到服务")
                uid = ctx.packageManager.getApplicationInfo(PKG,0).uid
                bound = ctx.bindService(Intent().setComponent(component), this, Context.BIND_AUTO_CREATE)
                if (!bound) return fail("无法连接")
                link.postDelayed(timeout, 15500L)
            } catch (_: Exception) { fail("暂时无法连接") }
        }
        private fun message(type: Int) = Message.obtain(null,type,id,0).apply { replyTo = responses }
        override fun onServiceConnected(component: ComponentName, service: IBinder) {
            link.post {
                if (active !== this || !bound) return@post
                id = next.incrementAndGet()
                remote = Messenger(service)
                try { remote?.send(message(1).apply { data = Bundle().apply { putString("word",word) } }) }
                catch (_: Exception) { fail("连接中断", disconnected = true) }
            }
        }
        override fun onServiceDisconnected(component: ComponentName) {
            link.post { fail("正在重连", disconnected = true) }
        }
        override fun onBindingDied(component: ComponentName) {
            link.post { fail("服务已更新，正在重连", disconnected = true) }
        }
        override fun onNullBinding(component: ComponentName) {
            link.post { fail("服务不可用") }
        }
        fun send(samples: FloatArray): Int {
            if (!ready || active !== this) return FALLBACK
            if (hit) return HIT
            val target = remote ?: return FALLBACK
            // Keep at most about one second of 37.5–40 ms frames in flight, including catch-up
            // bursts after Android pauses the host. A stalled detector cannot grow the Binder queue.
            if (pending.incrementAndGet() > 24) {
                ready = false
                link.post { fail("响应超时", disconnected = true) }
                return FALLBACK
            }
            val bytes = ByteArray(samples.size*2)
            for (i in samples.indices) {
                val v = (samples[i]*32768).toInt().coerceIn(-32768,32767)
                bytes[2*i] = v.toByte()
                bytes[2*i+1] = (v shr 8).toByte()
            }
            return try {
                target.send(message(2).apply { data = Bundle().apply { putByteArray("pcm",bytes) } })
                LISTENING
            } catch (_: Exception) {
                ready = false
                link.post { fail("连接中断", disconnected = true) }
                FALLBACK
            }
        }
        private fun fail(cause: String, disconnected: Boolean = false) {
            // Android can deliver disconnect, binding death and null binding for a single upgrade.
            if (active !== this || retryPending) return
            retryPending = true
            reason = cause
            Log.w("WakeProvider","$cause，使用 Sherpa")
            close()
            link.postDelayed(retry, wakeRetryDelay(disconnected, failures++))
        }
        fun close() {
            link.removeCallbacks(stable)
            link.removeCallbacks(retry)
            link.removeCallbacks(timeout)
            ready = false
            hit = false
            runCatching { remote?.send(message(3)) }
            remote = null
            pending.set(0)
            if (bound) runCatching { ctx.unbindService(this) }
            bound = false
        }
    }
}
