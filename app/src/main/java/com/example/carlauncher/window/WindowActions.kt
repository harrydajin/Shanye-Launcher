package com.example.carlauncher.window

import android.app.Activity
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import com.example.carlauncher.MainActivity
import com.example.carlauncher.util.RootShell
import com.example.carlauncher.util.UserLaunch
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Activity recreation or a pager change must not cancel a partially applied window transition. */
internal object WindowActions {
    const val PREFS = "desktop_windows"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val busy = MutableStateFlow(false)
    val opened = MutableStateFlow<WindowSession?>(null)
    private var monitor: Job? = null
    private var desktop: java.lang.ref.WeakReference<Activity>? = null
    internal val onDesktop get() = desktop?.get() != null

    fun launcherPaused(activity: Activity) {
        if (desktop?.get() !== activity) return
        desktop = null
        EdgeHandle.sync(activity.applicationContext)
    }

    private fun say(ctx: Context, text: String) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()

    fun startSmall(ctx: Context, pkg: String) {
        if (busy.value) return
        val app = ctx.applicationContext
        fun proceed() = work(app) { port, engine ->
            port.check(split = false)
            engine.small(port.resolve(pkg))
            null
        }
        if (RootShell.isKnownRooted()) proceed()
        else {
            busy.value = true
            RootShell.requestRootAsync(ctx, "应用小窗") { ok ->
                busy.value = false
                if (ok && (ctx !is Activity || !ctx.isFinishing && !ctx.isDestroyed)) proceed()
            }
        }
    }

    fun step(app: Context, direction: DockSide, release: Float) {
        val session = opened.value ?: return
        val pair = session.pair
        val ratio = pair.sizes.step(if (pair.mirrored) direction.other else direction,
            if (pair.mirrored) 1f - release else release)
        if (ratio == null || !session.request.canUse(app.windowSpace(), pair.gap, ratio) || pair.left.organized) {
            val keep = if (session.choosing(SplitChooserActivity.entry(app))) session.incoming.other else direction.other
            exit(app, session, keep == DockSide.RIGHT)
        } else adjust(app, session, pair.physical(ratio))
    }

    fun enter(app: Context, edge: DockSide, navLeft: Boolean, target: SplitRatio) {
        if (busy.value || opened.value != null || onDesktop) return
        work(app) { port, engine ->
            port.check(split = true)
            val state = port.snapshot()
            if (state.primary != null) throw WindowFailure("已有系统分屏，请先退出")
            val front = state.foreground()
            if (front == null || front.pkg == app.packageName) throw WindowFailure("请先打开要分屏的应用")
            val first = port.resolve(front.pkg)
            if (!app.windowSpace().canDock(first.minimum)) throw WindowFailure("该应用需要更宽的窗口，请使用全屏")
            val chooser = SplitChooserActivity.entry(app)
            val primaryRight = navLeft && android.os.Build.VERSION.SDK_INT >= 29
            var dockChooser = (edge == DockSide.LEFT) != primaryRight
            fun open(): WindowSession {
                val base = PairRequest(first, chooser, SplitRatio.HALF)
                val request = if (dockChooser) base.swap() else base
                val pair = engine.split(request, foregroundId = front.id, keepSize = true, chooserPrimary = dockChooser)
                return WindowSession(request, pair, edge)
            }
            var session = open()
            if (!session.choosing(chooser)) {
                engine.exit(session.request, dockChooser, session.pair.left.id)
                port.dismissChooser()
                dockChooser = !dockChooser
                session = open()
                if (!session.choosing(chooser)) {
                    engine.exit(session.request, dockChooser, session.pair.left.id)
                    throw WindowFailure("系统未采用指定的分屏方向")
                }
            }
            val desired = session.pair.physical(target)
            if (session.pair.left.organized || !session.request.canUse(app.windowSpace(), session.pair.gap, desired))
                session
            else {
                val req = session.request.copy(ratio = desired)
                try {
                    WindowSession(req, engine.resize(req, session.pair), edge)
                } catch (e: WindowFailure) {
                    e.retained?.copy(incoming = edge) ?: throw e
                }
            }
        }
    }

    fun choose(ctx: Context, pkg: String) {
        val app = ctx.applicationContext
        val current = opened.value ?: return
        if (!current.choosing(SplitChooserActivity.entry(app)) || pkg == current.appAt(current.incoming.other).pkg) return
        work(app) { port, engine ->
            val target = port.resolve(pkg)
            verify(port, current)
            val old = current.request
            val layout = port.snapshot().pair(old.left.pkg, old.right.pkg, app.windowSpace())
                ?: throw WindowFailure("当前分屏已变化，请重新选择")
            val primary = layout.primarySide == current.incoming
            val request = if (primary) old.copy(left = target, ratio = layout.sizes.stop)
                else old.copy(right = target, ratio = layout.sizes.stop)
            if (!request.fits(layout.sizes)) throw WindowFailure("窗口尺寸已变化，请调整分隔条")
            if (primary) {
                engine.exit(old, true, current.pair.left.id)
                port.dismissChooser()
            }
            val pair = engine.split(request, keepSize = !primary)
            val next = WindowSession(request, pair, current.incoming)
            val keep = current.incoming.other
            if (next.taskAt(keep).id != current.taskAt(keep).id || next.appAt(current.incoming) != target)
                throw WindowFailure("原应用已切换，请检查分屏")
            next
        }
    }

    fun adjust(ctx: Context, session: WindowSession, ratio: SplitRatio) {
        work(ctx.applicationContext) { _, engine ->
            val next = session.request.copy(ratio = session.pair.physical(ratio))
            WindowSession(next, engine.resize(next, session.pair), session.incoming)
        }
    }

    fun swap(ctx: Context, session: WindowSession) {
        work(ctx.applicationContext) { port, engine ->
            verify(port, session)
            val layout = port.snapshot().pair(session.request.left.pkg, session.request.right.pkg, ctx.windowSpace())
                ?: throw WindowFailure("当前分屏已变化，请重新选择")
            val next = session.request.swap().copy(ratio = layout.sizes.ratio ?: SplitRatio.HALF)
            if (!next.canUse(ctx.windowSpace(), layout.gap)) throw WindowFailure("互换后窗口过小，请先恢复对半分屏")
            engine.exit(session.request, expectedId = session.pair.left.id)
            WindowSession(next, engine.split(next))
        }
    }

    fun exit(ctx: Context, session: WindowSession, showRight: Boolean = false) {
        work(ctx.applicationContext) { port, engine ->
            verify(port, session)
            engine.exit(session.request, showRight != session.pair.mirrored, session.pair.left.id)
            null
        }
    }

    fun toDesktop(ctx: Context, session: WindowSession) {
        work(ctx.applicationContext) { _, engine ->
            engine.toDesktop(session, WindowApp(ctx.packageName, MainActivity::class.java.name))
            null
        }
    }

    private fun verify(port: WindowBridge, session: WindowSession) {
        val state = port.snapshot()
        val a = state.primary
        val b = state.byId(session.pair.right.id)
        if (a == null || a.id != session.pair.left.id || a.pkg != session.request.left.pkg ||
            b == null || b.pkg != session.request.right.pkg || !b.shown || b.mode != WindowTask.SECONDARY)
            throw WindowFailure("当前分屏已变化，请重新打开")
    }

    private fun work(app: Context, block: (WindowBridge, WindowEngine) -> WindowSession?) {
        if (busy.value) return
        busy.value = true
        dismiss()
        UserLaunch.mark()
        val previous = opened.value
        scope.launch {
            var next: WindowSession? = null
            val port = WindowBridge(app)
            try {
                next = withContext(Dispatchers.IO) { block(port, WindowEngine(port, app.windowSpace())) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w("ShanyeWindows", "窗口操作失败", e)
                say(app, (e as? WindowFailure)?.message ?: "未能调整窗口，请检查应用和系统权限")
                // Recover controls if the OS retained the previous ratio or minimized the split.
                next = (e as? WindowFailure)?.retained?.copy(incoming = previous?.incoming ?: DockSide.RIGHT)
                if (next == null && previous != null) next = withContext(Dispatchers.IO) {
                    runCatching { previous.takeIf { port.snapshot().primary?.id == it.pair.left.id } }.getOrNull()
                }
            } finally {
                opened.value = next
                busy.value = false
                if (next?.choosing(SplitChooserActivity.entry(app)) != true) SplitChooserActivity.close()
                EdgeHandle.sync(app)
                next?.let { watch(app, it) }
            }
        }
    }

    private fun dismiss() {
        monitor?.cancel()
        monitor = null
    }

    private fun watch(app: Context, session: WindowSession) {
        // Without an overlay there is nothing to reposition. Recheck once on resume instead.
        if (!Settings.canDrawOverlays(app)) return
        monitor = scope.launch {
            val tools = SplitBar(app, session)
            val port = WindowBridge(app)
            val power = app.getSystemService(PowerManager::class.java)
            try {
                val choosing = session.choosing(SplitChooserActivity.entry(app))
                if (!choosing && !onDesktop) tools.show(session.pair)
                var misses = 0
                while (isActive) {
                    delay(3500)
                    if (!power.isInteractive) continue
                    if (!Settings.canDrawOverlays(app)) return@launch
                    val state = withContext(Dispatchers.IO) { runCatching { port.snapshot() }.getOrNull() }
                    if (state == null && ++misses < 2) continue
                    misses = 0
                    val a = state?.primary
                    if (a == null || a.id != session.pair.left.id || a.pkg != session.request.left.pkg) {
                        opened.value = null
                        if (choosing) SplitChooserActivity.close()
                        EdgeHandle.sync(app)
                        return@launch
                    }
                    val pair = state.pair(a.pkg, session.request.right.pkg, app.windowSpace())
                    if (pair == null || pair.right.id != session.pair.right.id) {
                        tools.remove()
                        continue
                    }
                    if (onDesktop) tools.remove()
                    else if (!choosing) tools.show(pair)
                    if (opened.value?.pair?.center != pair.center) {
                        opened.value = session.copy(pair = pair)
                        EdgeHandle.sync(app)
                    }
                }
            } finally {
                tools.remove()
            }
        }
    }

    fun launcherResumed(activity: Activity) {
        desktop = java.lang.ref.WeakReference(activity)
        EdgeHandle.sync(activity.applicationContext)
        SystemSplitService.current?.launcherResumed()
        val current = opened.value ?: return
        if (busy.value) return
        val app = activity.applicationContext
        scope.launch {
            delay(400)
            if (busy.value || opened.value !== current) return@launch
            val state = withContext(Dispatchers.IO) {
                runCatching { WindowBridge(app).snapshot() }.getOrNull()
            } ?: return@launch
            if (busy.value || opened.value !== current) return@launch
            if (state.primary?.id != current.pair.left.id) {
                dismiss()
                opened.value = null
                SplitChooserActivity.close()
                EdgeHandle.sync(app)
            } else if (desktop?.get() === activity && activity.hasWindowFocus() &&
                state.byId(activity.taskId)?.shown == true) {
                toDesktop(app, current)
            }
        }
    }
}
