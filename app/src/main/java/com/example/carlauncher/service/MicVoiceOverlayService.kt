package com.example.carlauncher.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.carlauncher.util.RootShell
import com.example.carlauncher.voice.VoiceFallbackPanel
import com.example.carlauncher.voice.VoiceFallbackUi

/**
 * 桌面自带的语音备用面板宿主。
 *
 * 原来桌面只有 MicOverlay（挂在 Activity 里，离开桌面就看不到），后来语音面板
 * 整体迁到灵动岛。现在灵动岛没安装、被停用或拉起失败时，用这套自己的
 * TYPE_APPLICATION_OVERLAY 悬浮窗面板兜底，保证任何界面之上都能看到语音状态。
 */
class MicVoiceOverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner {

    companion object {
        private const val TAG = "MicOverlayWm"

        @Volatile
        var running: Boolean = false
            private set

        fun canShow(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

        fun start(ctx: Context) {
            val app = ctx.applicationContext
            if (running) return
            if (!canShow(app)) {
                Log.w(TAG, "没有悬浮窗权限，无法显示桌面语音备用面板")
                return
            }
            val ok = runCatching {
                app.startService(Intent(app, MicVoiceOverlayService::class.java))
                true
            }.onFailure { Log.w(TAG, "拉起桌面语音备用面板失败", it) }.getOrDefault(false)
            if (!ok && RootShell.isKnownRooted()) {
                val rootOk = RootShell.fire(
                    "/system/bin/am startservice -n com.example.carlauncher/.service.MicVoiceOverlayService"
                )
                Log.i(TAG, "root 兜底拉起桌面语音备用面板 ok=$rootOk")
            }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, MicVoiceOverlayService::class.java)) }
        }
    }

    private lateinit var wm: WindowManager
    private var root: ComposeView? = null

    // ComposeView 在 attach 时会向上找 ViewTreeLifecycleOwner，找不到就崩
    // （ViewTreeLifecycleOwner not found）。Service 不是 Activity，得自己当 Owner。
    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    // Compose 还要求保存状态宿主，否则 "doesn't propagateViewTreeSavedStateRegistryOwner"
    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        if (VoiceFallbackUi.state.phase == "idle") {
            stopSelf()
            return
        }
        show()
        Log.i(TAG, "桌面语音备用面板已创建 phase=${VoiceFallbackUi.state.phase}")
    }

    override fun onDestroy() {
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        running = false
        Log.i(TAG, "桌面语音备用面板已移除")
        super.onDestroy()
    }

    private fun show() {
        if (root != null) return
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@MicVoiceOverlayService)
            setViewTreeSavedStateRegistryOwner(this@MicVoiceOverlayService)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                LaunchedEffect(VoiceFallbackUi.state.phase) {
                    if (VoiceFallbackUi.state.phase == "idle") {
                        stopSelf()
                    }
                }
                VoiceFallbackPanel(floating = true)
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        runCatching { wm.addView(view, lp) }
            .onSuccess { root = view }
            .onFailure { Log.w(TAG, "添加桌面语音备用面板失败", it) }
    }
}