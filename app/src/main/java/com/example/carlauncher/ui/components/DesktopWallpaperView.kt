package com.example.carlauncher.ui.components

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.PatternMatcher
import android.os.PowerManager
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.carshared.DesktopWallpaperContract as Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** The wallpaper process renders into this Surface. The static fallback stays underneath. */
@Composable
internal fun DesktopWallpaperView(modifier: Modifier = Modifier) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    key(lifecycle) {
        AndroidView(
            factory = { DesktopTexture(it, lifecycle) },
            modifier = modifier.fillMaxSize(),
            onReset = null,
            onRelease = { it.dispose() },
            update = {}
        )
    }
}

private class DesktopTexture(context: Context, private val lifecycle: Lifecycle) :
    TextureView(context), TextureView.SurfaceTextureListener {
    private val app = context.applicationContext
    private val component = ComponentName(Protocol.WALLPAPER, Protocol.SERVICE)
    private val scope = MainScope()
    private val transparent = Paint().apply { alpha = 0 }
    private val delays = longArrayOf(500, 1500, 4000, 12000)
    private var retries = 0
    private var link: Link? = null
    private var pending: Job? = null
    private var timeout: Job? = null
    private var release: Job? = null
    private var attached = false
    private var interactive = false
    private var active = false
    private var disposed = false
    private var texture: SurfaceTexture? = null
    private var frameWidth = 0
    private var frameHeight = 0
    private val observer = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_DESTROY) dispose() else refresh()
    }
    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!attached) return
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> interactive = true
                Intent.ACTION_SCREEN_OFF -> interactive = false
                else -> {
                    if (intent.data?.schemeSpecificPart != Protocol.WALLPAPER) return
                    disconnect()
                    retries = 0
                    if (intent.action == Intent.ACTION_PACKAGE_REMOVED) return
                }
            }
            refresh()
        }
    }

    init {
        // View.alpha=0 or INVISIBLE can suppress the very draw that latches the first buffer.
        isOpaque = false
        setLayerType(View.LAYER_TYPE_HARDWARE, transparent)
        surfaceTextureListener = this
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (disposed) return
        attached = true
        interactive = app.getSystemService(PowerManager::class.java)?.isInteractive != false
        val screen = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        val packages = IntentFilter(Intent.ACTION_PACKAGE_REPLACED).apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
            addDataSchemeSpecificPart(Protocol.WALLPAPER, PatternMatcher.PATTERN_LITERAL)
        }
        for (filter in listOf(screen, packages)) runCatching {
            ContextCompat.registerReceiver(app, events, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        lifecycle.addObserver(observer)
        refresh()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (attached) refresh()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (attached) refresh()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    private fun stop() {
        if (!attached) return
        attached = false
        lifecycle.removeObserver(observer)
        runCatching { app.unregisterReceiver(events) }
        active = false
        disconnect()
        texture = null
    }

    fun dispose() {
        disposed = true
        stop()
        scope.cancel()
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        if (disposed) return
        if (texture !== st) disconnect()
        texture = st
        onSurfaceTextureSizeChanged(st, width, height)
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        if (st !== texture) return
        frameWidth = width
        frameHeight = height
        // TextureView sets the default buffer size before calling this listener.
        refresh()
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        if (st === texture) {
            texture = null
            active = false
            disconnect()
        }
        return true // TextureView owns and releases the SurfaceTexture.
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
        val current = link ?: return
        if (st !== texture || !current.sent || current.firstFrame != 0L) return
        // A resize or an old queued buffer can invalidate the layer before ATTACH takes effect.
        if (st.timestamp == current.previousTimestamp) return
        current.firstFrame = SystemClock.uptimeMillis()
        timeout?.cancel()
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }

    private fun refresh() {
        val wanted = attached && interactive && isShown && windowVisibility == View.VISIBLE &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            texture != null && frameWidth > 0 && frameHeight > 0
        if (!wanted) {
            if (!active) return
            active = false
            pending?.cancel()
            pending = null
            timeout?.cancel()
            val current = link
            if (current == null || !current.sent || !current.visibility(false)) {
                disconnect()
                return
            }
            // A short app switch can reuse the last texture without restarting the renderer.
            release = scope.launch { delay(5000); disconnect() }
            return
        }
        if (!active) {
            retries = 0
            release?.cancel()
        }
        active = true
        val current = link
        if (current == null) {
            if (pending == null) connect()
        } else if (current.sent) {
            if (!current.resize() || !current.visibility(true)) failed(current)
            else if (current.firstFrame == 0L && timeout?.isActive != true) armTimeout(current)
        }
    }

    private fun connect(wait: Long = 0L) {
        pending = scope.launch {
            if (wait > 0) delay(wait)
            val trusted = withContext(Dispatchers.IO) {
                runCatching {
                    app.packageManager.checkSignatures(app.packageName, Protocol.WALLPAPER) ==
                        PackageManager.SIGNATURE_MATCH
                }.getOrDefault(false)
            }
            pending = null
            if (!active || !trusted) return@launch
            val current = Link()
            link = current
            val bound = runCatching {
                app.bindService(Intent().setComponent(component), current, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            if (bound) armTimeout(current) else failed(current)
        }
    }

    private fun armTimeout(current: Link) {
        timeout?.cancel()
        timeout = scope.launch {
            delay(12000)
            if (current.firstFrame == 0L) failed(current)
        }
    }

    private fun failed(current: Link) {
        if (link !== current) return
        if (current.firstFrame > 0L && SystemClock.uptimeMillis() - current.firstFrame > 10000) retries = 0
        disconnect()
        if (active && retries < delays.size) connect(delays[retries++])
    }

    private fun disconnect() {
        pending?.cancel()
        pending = null
        timeout?.cancel()
        release?.cancel()
        val old = link ?: return
        link = null
        setLayerType(View.LAYER_TYPE_HARDWARE, transparent)
        if (old.sent) old.send(Protocol.DETACH)
        runCatching { app.unbindService(old) }
    }

    private inner class Link : ServiceConnection {
        private val id = Random.nextLong().let { if (it == 0L) 1L else it }
        private var remote: Messenger? = null
        var sent = false
        var firstFrame = 0L
        var previousTimestamp = 0L
        private var visible = false
        private var w = 0
        private var h = 0

        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (link !== this) return
            val st = texture
            if (name != component || !active || st == null || sent) return failed(this)
            val success = runCatching {
                remote = Messenger(binder)
                previousTimestamp = st.timestamp
                w = frameWidth
                h = frameHeight
                val surface = Surface(st)
                try {
                    sent = surface.isValid && send(Protocol.ATTACH, w, h, surface)
                } finally {
                    // The remote Messenger already has its own parcelled reference.
                    surface.release()
                }
                sent && visibility(true)
            }.getOrDefault(false)
            if (!success) failed(this)
        }

        fun send(what: Int, a: Int = 0, b: Int = 0, surface: Surface? = null): Boolean {
            val target = remote ?: return false
            return runCatching {
                val message = Message.obtain(null, what, a, b)
                message.data.putLong("id", id)
                if (surface != null) message.data.putParcelable("surface", surface)
                target.send(message)
                true
            }.getOrDefault(false)
        }

        fun visibility(show: Boolean): Boolean {
            if (visible == show) return true
            if (!send(Protocol.VISIBILITY, if (show) 1 else 0)) return false
            visible = show
            return true
        }

        fun resize(): Boolean {
            if (w == frameWidth && h == frameHeight) return true
            w = frameWidth
            h = frameHeight
            return send(Protocol.RESIZE, w, h)
        }

        override fun onServiceDisconnected(name: ComponentName) = failed(this)
        override fun onBindingDied(name: ComponentName) = failed(this)
        override fun onNullBinding(name: ComponentName) = failed(this)
    }
}
