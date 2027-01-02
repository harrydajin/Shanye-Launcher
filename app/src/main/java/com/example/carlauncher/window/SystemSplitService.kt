package com.example.carlauncher.window

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import com.example.carlauncher.util.UserLaunch
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.lang.ref.WeakReference

/**
 * User-enabled native path. No shell, app view traversal, simulated taps, or system settings writes.
 * Window event packages live only in memory. Read window types and bounds to verify a toggle:
 * some ROMs return true even when there is no visible divider.
 */
class SystemSplitService : AccessibilityService() {
    companion object {
        private var instance: WeakReference<SystemSplitService>? = null
        internal val current get() = instance?.get()
        internal val connected = MutableStateFlow(false)
        internal val choosing = MutableStateFlow<String?>(null)
        internal val ratios = MutableStateFlow<Set<SplitRatio>>(emptySet())
        internal val changing = MutableStateFlow(false)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val packages = linkedMapOf<Int, String>()
    private var action: Job? = null
    private var reconcile: Job? = null
    private var original: String? = null
    private var first: WindowApp? = null
    private var second: WindowApp? = null
    internal var incoming = DockSide.RIGHT
        private set
    internal var dividerCenter: Int? = null
        private set
    private var primarySide: DockSide? = null
    private var homeCheck: Job? = null
    internal val inSplit get() = original != null
    private fun hint(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = WeakReference(this)
        connected.value = true
        // Enabling the native path is an explicit choice. Do not reactivate su on disconnect.
        EdgeHandle.set(this, false)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (current === this) {
            primarySide = null
            EdgeHandle.sync(applicationContext)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        if (current === this) {
            instance = null
            connected.value = false
            clearSession()
        }
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || current !== this) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.windowId >= 0) {
            val pkg = event.packageName?.toString() ?: return
            if (packages.size >= 24 && event.windowId !in packages) packages.remove(packages.keys.first())
            packages[event.windowId] = pkg
        }
        if (!inSplit || action?.isActive == true || reconcile?.isActive == true) return
        reconcile = scope.launch {
            delay(500)
            if (action?.isActive == true || !inSplit) return@launch
            val panes = snapshot() ?: return@launch
            if (panes.fullscreen) {
                delay(320)
                if (action?.isActive != true && snapshot()?.fullscreen == true) clearSession()
            } else if (panes.center != null && panes.center != dividerCenter) {
                dividerCenter = panes.center
                EdgeHandle.sync(applicationContext)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun snapshot(identifyFocused: Boolean = false): NativePanes? = runCatching {
        val size = windowSpace()
        val visible = windows.orEmpty()
        try {
            val layers = visible.mapNotNull { w ->
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION &&
                    w.type != AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) return@mapNotNull null
                val box = Rect()
                w.getBoundsInScreen(box)
                // A service enabled while an activity is already visible has missed that
                // activity's event. Only on a user swipe, read the focused root's package name.
                if (identifyFocused && w.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    (w.isFocused || inSplit) && packages[w.id] == null) {
                    val node = w.root
                    try {
                        node?.packageName?.toString()?.let { packages[w.id] = it }
                    } finally {
                        node?.recycle()
                    }
                }
                NativeLayer(box.left, box.right, box.height(), packages[w.id], w.isFocused,
                    w.type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER)
            }
            NativePanes(size.width, size.height, layers)
        } finally {
            visible.forEach { it.recycle() }
        }
    }.getOrNull()

    private suspend fun await(attempts: Int = 18, check: (NativePanes) -> Boolean): Boolean {
        repeat(attempts) {
            delay(100)
            if (snapshot()?.let(check) == true) return true
        }
        return false
    }

    private fun clearSession() {
        original = null
        dividerCenter = null
        first = null
        second = null
        ratios.value = emptySet()
        changing.value = false
        if (choosing.value != null) SplitChooserActivity.close()
        choosing.value = null
        EdgeHandle.sync(applicationContext)
    }

    private fun perform(block: suspend () -> Unit) {
        if (action?.isActive == true || WindowActions.busy.value || current !== this) return
        action = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                hint("系统未完成操作，可使用系统分隔条或最近任务")
                if (snapshot()?.split != true) clearSession()
            } finally {
                changing.value = false
                if (inSplit) {
                    dividerCenter = snapshot()?.center
                    if (WindowActions.onDesktop) launcherResumed()
                }
                EdgeHandle.sync(applicationContext)
            }
        }
    }

    private val chooser get() = SplitChooserActivity.entry(this)

    // Home can be exposed briefly by SystemUI between docking and launching the other task.
    // Only collapse a stable Home owned by this session, never a user-created split.
    internal fun launcherResumed() {
        homeCheck?.cancel()
        if (!inSplit) return
        homeCheck = scope.launch {
            delay(380)
            if (!WindowActions.onDesktop || !inSplit || action?.isActive == true) return@launch
            val state = snapshot() ?: return@launch
            if (state.fullscreen) clearSession()
            else if (state.split && state.focusedPackage == packageName && !SplitChooserActivity.focused()) {
                perform {
                    if (!WindowActions.onDesktop) return@perform
                    if (collapse()) {
                        clearSession()
                        if (!WindowActions.onDesktop) performGlobalAction(GLOBAL_ACTION_HOME)
                    } else hint("请将系统分隔条拖到边缘，恢复桌面全屏")
                }
            }
        }
    }

    private fun show(app: WindowApp) {
        val intent = if (app == chooser) Intent(this, SplitChooserActivity::class.java)
            else Intent.makeMainActivity(android.content.ComponentName(app.pkg, app.cls))
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    private suspend fun focus(app: WindowApp): Boolean {
        fun ready(state: NativePanes) = state.foreground == app.pkg &&
            (app != chooser || SplitChooserActivity.fullFocus())
        if (snapshot(true)?.let { ready(it) } == true) return true
        show(app)
        return await { ready(it) }
    }

    private suspend fun collapse(): Boolean {
        val state = snapshot() ?: return false
        if (!state.split) return state.fullscreen
        // On Android 11 a non-central divider can be restored off screen by SystemUI.
        if (Build.VERSION.SDK_INT == 30 && state.sizes?.band?.let { it != 0 } == true &&
            fits(SplitRatio.HALF, state.sizes) &&
            SplitRatio.HALF in SystemDivider.controls(this, SplitRatio.HALF)) {
            await(6) { it.fullscreen || it.sizes?.band == 0 }
        }
        val before = snapshot() ?: return false
        if (!before.split) return before.fullscreen
        if (!performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)) return false
        return await(23) { it.fullscreen }
    }

    private suspend fun finishWith(keep: WindowApp) {
        if (!collapse()) {
            hint("系统未退出分屏，请使用系统分隔条")
            return
        }
        clearSession()
        if (!focus(keep)) hint("已退出分屏，请重新打开应用")
    }

    private fun fits(ratio: SplitRatio, now: PaneSizes): Boolean {
        val space = windowSpace()
        val target = space.sizes(ratio, (space.width - now.left - now.right).coerceAtLeast(0)) ?: return false
        return first?.minimum?.fits(target.width(incoming.other), target.height) == true &&
            second?.minimum?.fits(target.width(incoming), target.height) != false
    }

    private suspend fun resize(ratio: SplitRatio, quiet: Boolean = false): Boolean {
        val now = sizes() ?: return false
        if (!fits(ratio, now)) return false
        if (now.stop == ratio && snapshot()?.staleWideDivider != true) return true
        val ok = ratio in SystemDivider.controls(this, ratio) && await(10) {
            it.sizes?.stop == ratio && !it.staleWideDivider
        }
        if (!ok && !quiet) hint("系统未提供此档位，已保留当前比例")
        if (ok) delay(120)
        return ok
    }

    // Some landscape ROMs always dock the foreground task on the right. Place whichever
    // activity belongs there first, then bring the other one into the free pane.
    private suspend fun arrange(incomingApp: WindowApp, predicted: DockSide, allowAdjacent: Boolean): Boolean {
        val source = first ?: return false
        var primary = predicted
        repeat(2) { attempt ->
            val dock = if (primary == incoming) incomingApp else source
            val other = if (primary == incoming) source else incomingApp
            if (!focus(dock)) return false
            if (attempt != 0 || dock != source) delay(180)
            val docked = performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN) && await { it.split }
            if (!docked) {
                if (!allowAdjacent || Build.VERSION.SDK_INT < 32 || snapshot()?.foreground != source.pkg ||
                    dock != source || incomingApp != chooser) return false
                startActivity(Intent(this, SplitChooserActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
            } else {
                val actual = snapshot(true)?.sideOf(dock.pkg)
                if (actual != null && actual != primary && attempt == 0 && dock != chooser) {
                    if (!collapse()) return false
                    primary = actual
                    return@repeat
                }
                show(other)
            }
            var seen: DockSide? = null
            val placed = await(24) { panes ->
                if (panes.sizes == null) return@await false
                val side = if (incomingApp == chooser) SplitChooserActivity.side()
                    else panes.sideOf(incomingApp.pkg)
                if (side == null) return@await false
                if (panes.sideOf(source.pkg) == side) return@await false
                seen = side
                true
            }
            if (placed && seen == incoming) {
                primarySide = primary
                return true
            }
            if (attempt != 0 || seen != incoming.other || !collapse()) return false
            primary = primary.other
        }
        return false
    }

    private suspend fun updateControls(ratio: SplitRatio) {
        // SystemUI publishes final task bounds before the transition out of the minimized
        // Home preview finishes. A resize during that animation can push a pane offscreen.
        delay(620)
        var controls = SystemDivider.controls(this)
        if (controls.isEmpty()) {
            delay(260)
            controls = SystemDivider.controls(this)
        }
        ratios.value = controls
        if (ratio !in controls || !resize(ratio, quiet = true)) {
            if (SplitRatio.HALF in controls) resize(SplitRatio.HALF, quiet = true)
        }
    }

    internal fun enter(edge: DockSide, navLeft: Boolean, target: SplitRatio) = perform {
        val before = snapshot(true) ?: return@perform
        if (before.split || inSplit || WindowActions.onDesktop) return@perform
        val pkg = before.foreground ?: return@perform
        if (pkg == packageName) return@perform
        val app = withContext(Dispatchers.IO) {
            runCatching { WindowBridge(applicationContext).resolve(pkg) }.getOrNull()
        } ?: return@perform hint("该应用未声明支持多窗口，请使用全屏")
        if (!windowSpace().canDock(app.minimum)) return@perform hint("该应用需要更宽的窗口，请使用全屏")
        if (snapshot()?.foreground != pkg || WindowActions.onDesktop) return@perform
        UserLaunch.mark()
        first = app
        original = pkg
        incoming = edge
        changing.value = true
        choosing.value = pkg
        EdgeHandle.sync(applicationContext)
        val primary = primarySide ?: if (navLeft && Build.VERSION.SDK_INT >= 29) DockSide.RIGHT else DockSide.LEFT
        if (arrange(chooser, primary, true)) {
            updateControls(target)
        } else {
            finishWith(app)
            hint("系统未能按方向放置分屏应用，请使用全屏")
        }
    }

    internal fun sizes() = snapshot()?.sizes

    internal fun cancelPicker() = perform { first?.let { finishWith(it) } }

    internal fun step(direction: DockSide, release: Float) = perform {
        val source = first ?: return@perform
        val panes = snapshot(true) ?: return@perform
        if (panes.fullscreen) return@perform clearSession()
        val now = panes.sizes ?: return@perform hint("请等待分屏稳定后重试")
        val target = now.step(direction, release)
        changing.value = true
        if (target == null || target !in ratios.value || !fits(target, now)) {
            val keep = if (direction.other == incoming) second ?: source else source
            finishWith(keep)
        } else resize(target)
    }

    internal fun adjust(activity: SplitChooserActivity, ratio: SplitRatio) = perform {
        if (choosing.value == null || !activity.isInMultiWindowMode || ratio !in ratios.value) return@perform
        changing.value = true
        if (fits(ratio, sizes() ?: return@perform)) resize(ratio) else hint("当前应用无法使用这个比例")
    }

    internal fun select(activity: SplitChooserActivity, pkg: String) = perform {
        val source = first ?: return@perform
        if (pkg == source.pkg || choosing.value != source.pkg) return@perform
        val target = withContext(Dispatchers.IO) {
            runCatching { WindowBridge(applicationContext).resolve(pkg) }.getOrNull()
        } ?: return@perform hint("该应用不可用，请换一个")
        val layout = sizes() ?: return@perform hint("请等待分屏稳定后重试")
        if (!activity.isInMultiWindowMode || SplitChooserActivity.side() != incoming ||
            !target.minimum.fits(layout.width(incoming), layout.height) ||
            !source.minimum.fits(layout.width(incoming.other), layout.height))
            return@perform hint("窗口尺寸已变化，请调整分隔条")
        UserLaunch.mark()
        changing.value = true
        val primary = primarySide ?: incoming.other
        val placed = if (primary == incoming) {
            // Launching another NEW_TASK from a docked picker would replace the other
            // pane. Dock the chosen app instead, then restore the original task unchanged.
            collapse() && arrange(target, primary, false)
        } else {
            show(target)
            await(21) { it.sizes != null && it.sideOf(pkg) == incoming }
        }
        if (placed) {
            second = target
            choosing.value = null
            SplitChooserActivity.close()
            updateControls(layout.stop)
        } else if (SplitChooserActivity.side() == incoming && snapshot()?.split == true) {
            hint("应用未进入分屏，请换一个")
        } else {
            finishWith(source)
            hint("系统未能按方向放置所选应用")
        }
    }
}
