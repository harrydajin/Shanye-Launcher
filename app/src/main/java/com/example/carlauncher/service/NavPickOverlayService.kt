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
import com.example.carlauncher.nav.NavPick
import com.example.carlauncher.nav.NavPickCard

/** 非模态窗口，只占左侧卡片本身的面积。 */
class NavPickOverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner {

    companion object {
        private const val TAG = "NavPickWm"

        fun start(ctx: Context): Boolean {
            if (!Settings.canDrawOverlays(ctx)) {
                Log.w(TAG, "没有悬浮窗权限，跳过候选浮层")
                return false
            }
            return runCatching {
                ctx.startService(Intent(ctx, NavPickOverlayService::class.java)) != null
            }.onFailure { Log.w(TAG, "拉起候选浮层失败", it) }.getOrDefault(false)
        }
    }

    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF && NavPick.visible) {
                com.example.carlauncher.voice.VoiceLinkHub.cancel(context, "屏幕关闭")
            }
        }
    }

    private lateinit var wm: WindowManager
    private var root: ComposeView? = null

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        registerReceiver(screenOff, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF))
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        Log.i(TAG, "候选浮层已创建")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 已经弹着的时候再 show 一次，Compose 会跟着 NavPick 状态自动刷新，
        // 这里不用重建窗口
        if (!NavPick.visible) stopSelf(startId) else if (root == null) show()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        NavPick.pause()
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        Log.i(TAG, "候选浮层已移除")
        super.onDestroy()
    }

    private fun show() {
        if (root != null) return
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@NavPickOverlayService)
            setViewTreeSavedStateRegistryOwner(this@NavPickOverlayService)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {

                LaunchedEffect(NavPick.visible) {
                    if (!NavPick.visible) stopSelf()
                }
                NavPickCard()
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.LEFT or Gravity.BOTTOM
            x = (16 * resources.displayMetrics.density).toInt()
            y = (18 * resources.displayMetrics.density).toInt()
        }
        view.setOnTouchListener { _, event ->
            if (event.actionMasked == android.view.MotionEvent.ACTION_OUTSIDE) {
                NavPick.pause("outside_touch")
                com.example.carlauncher.nav.AmapRoutePreview.markManual()
            }
            false
        }
        runCatching { wm.addView(view, lp) }
            .onSuccess { root = view }
            .onFailure {
                Log.w(TAG, "添加候选浮层失败", it)
                if (NavPick.visible) NavPick.fallback()
                stopSelf()
            }
    }
}
