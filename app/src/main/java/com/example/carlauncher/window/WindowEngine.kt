package com.example.carlauncher.window

/** Only launcher activities resolved by the package manager may be started. */
internal data class WindowApp(val pkg: String, val cls: String, val minimum: WindowMinimum = WindowMinimum()) {
    init {
        require(pkg.matches(Regex("""[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)*""")))
        require(cls.matches(Regex("""[a-zA-Z_.][a-zA-Z0-9_.$]*""")))
    }
    fun start(mode: Int) = "am start --windowingMode $mode -a android.intent.action.MAIN " +
        "-c android.intent.category.LAUNCHER -n '$pkg/$cls'"
}

internal data class PairRequest(val left: WindowApp, val right: WindowApp, val ratio: SplitRatio) {
    init { require(left.pkg != right.pkg) }
    fun swap() = copy(left = right, right = left)
    fun fits(size: PaneSizes?) = size?.fits(left.minimum, right.minimum) == true
    fun canUse(space: WindowSpace, gap: Int, layout: SplitRatio = ratio) = fits(space.sizes(layout, gap))
}

internal class WindowFailure(message: String, val retained: WindowSession? = null) : Exception(message)

internal data class WindowSession(val request: PairRequest, val pair: WindowPair, val incoming: DockSide = DockSide.RIGHT) {
    fun appAt(side: DockSide) = if (side == pair.primarySide) request.left else request.right
    fun choosing(chooser: WindowApp) = appAt(incoming) == chooser
    fun taskAt(side: DockSide) = if (side == pair.primarySide) pair.left else pair.right
}

/** The only privileged transport. No stop, stack removal, global settings writes or simulated gestures. */
internal interface WindowPort {
    fun snapshot(): WindowState
    fun execute(command: String)
    fun openSecondary(app: WindowApp) = execute(app.start(4))
    fun dismissChooser() {}
    fun seed(mode: Int): Int
    fun releaseSeed()
    fun waitForChange()
}

internal class WindowEngine(private val port: WindowPort, private val space: WindowSpace) {
    private fun fail(reason: String): Nothing = throw WindowFailure(reason)

    private fun await(tries: Int = 10, accepts: (WindowState) -> Boolean): WindowState? {
        repeat(tries) {
            port.waitForChange()
            val state = port.snapshot()
            if (accepts(state)) return state
        }
        return null
    }

    private fun move(from: WindowTask, target: Int, rootMode: String? = null) {
        val current = port.snapshot()
        val live = current.byId(from.id)
        if (live?.pkg != from.pkg || live.stack != from.stack ||
            (if (rootMode != null) current.splitRoots[rootMode] != target else current.tasks.none { it.stack == target }) ||
            live.mode == "pinned" ||
            live.mode.isBlank() || !live.front) {
            fail("应用窗口已变化，请重试")
        }
        if (target != live.stack) port.execute("am stack move-task ${live.id} $target true")
    }

    private fun moveIntoNewStack(from: WindowTask, mode: Int) {
        try {
            val target = port.seed(mode)
            if (target == from.stack) fail("系统没有创建独立窗口")
            move(from, target)
            if (await { it.byId(from.id)?.let { t -> t.stack == target && t.pkg == from.pkg } == true } == null)
                fail("未能移动当前应用，已保留原任务")
        } finally {
            port.releaseSeed()
        }
    }

    private fun openLeft(app: WindowApp, state: WindowState, exact: Boolean) {
        val current = state.task(app.pkg)?.takeIf { !exact || it.cls == app.cls }
        if (current == null) port.execute(app.start(3))
        else {
            val root = state.splitRoots[WindowTask.PRIMARY]
            if (root != null) move(current, root, WindowTask.PRIMARY)
            else moveIntoNewStack(current, 3)
        }
    }

    private fun hasLeft(state: WindowState, pkg: String) = state.tasks.any {
        it.mode == WindowTask.PRIMARY && it.pkg == pkg && it.front
    }

    /** Reuse a running task: starting it again with mode 3 returns OK but leaves it fullscreen on FYT. */
    fun split(request: PairRequest, foregroundId: Int? = null, keepSize: Boolean = false,
              chooserPrimary: Boolean = false): WindowPair {
        val (left, right) = request
        if (space.primary(SplitRatio.HALF, 0) == null) fail("屏幕空间不足，无法分屏")
        if (!keepSize && !request.canUse(space, 0)) fail("应用最小窗口超过所选布局")
        val before = port.snapshot()
        if (foregroundId != null && (before.primary != null ||
                before.foreground()?.let { it.id == foregroundId &&
                    it.pkg == (if (chooserPrimary) right.pkg else left.pkg) } != true))
            fail("当前应用已切换，请重新滑动")
        if (before.primary != null && !hasLeft(before, left.pkg)) fail("请先退出已有分屏")
        if (before.primary == null) openLeft(left, before, chooserPrimary)
        val primary = await(18) { hasLeft(it, left.pkg) &&
            (foregroundId == null || if (chooserPrimary) it.primary?.cls == left.cls else it.primary?.id == foregroundId) }
            ?: fail("左侧应用未进入分屏，系统可能只允许全屏")
        if (keepSize && foregroundId == null) {
            val live = primary.primary ?: fail("左侧应用已变化")
            val other = primary.tasks.lastOrNull { it.mode == WindowTask.SECONDARY && it.shown }
                ?: fail("右侧窗口已变化")
            if (!request.fits(WindowPair(live, other).sizes)) fail("当前宽度放不下该应用，请调整分隔条")
        }
        // On the default launcher, Home may already be visible on the right. Wait for the
        // chooser task itself, not another activity under the same package name.
        fun resolved(state: WindowState) = state.pair(left.pkg, right.pkg, space)?.takeIf {
            foregroundId == null || if (chooserPrimary) it.left.cls == left.cls && it.right.id == foregroundId
                else it.left.id == foregroundId && it.right.cls == right.cls
        }
        var pair = resolved(primary)
        if (pair == null) try {
            port.openSecondary(right)
            pair = await(24) { resolved(it) != null }?.let { resolved(it) }
                ?: fail("右侧应用未进入分屏，请换一个应用或使用音乐画中画")
        } catch (e: WindowFailure) {
            if (foregroundId != null && !chooserPrimary) port.dismissChooser()
            // Never undo an existing user split on a failed attempt to change the right app.
            if (before.primary == null && runCatching { collapse(left.pkg, primary.primary?.id) }.isFailure)
                fail("未能恢复原窗口，请将系统分隔条拖到边缘退出分屏")
            if (chooserPrimary) port.dismissChooser()
            throw e
        }
        return if (keepSize) pair else resize(request, pair)
    }

    fun resize(request: PairRequest, previous: WindowPair): WindowPair {
        val (left, right, ratio) = request
        val current = port.snapshot().pair(left.pkg, right.pkg, space)
            ?: fail("两个应用已不在当前分屏中")
        if (current.left.id != previous.left.id || current.right.id != previous.right.id)
            fail("应用任务已变化，请重新选择")
        if (!request.canUse(space, current.gap)) fail("当前应用不适合这个分屏比例")
        if (current.matches(space, ratio)) return current
        val size = space.primary(ratio, current.gap) ?: fail("屏幕过窄，请使用对半分屏")
        val bounds = if (current.mirrored) size.copy(l = space.width - size.w, r = space.width) else size
        // Android 10 requires both the stack bounds and temporary task bounds.
        try {
            port.execute("am stack resize-docked-stack ${bounds.args()} ${bounds.args()}")
            val result = await { it.pair(left.pkg, right.pkg, space, ratio) != null }
                ?.pair(left.pkg, right.pkg, space, ratio)
            if (result != null) return result
        } catch (_: WindowFailure) {
            // Some ROMs accept the split but reject resize. Keep controls for the verified layout.
        }
        val live = port.snapshot().pair(left.pkg, right.pkg, space)
            ?: fail("应用已离开分屏，无法调整比例")
        if (live.left.id != previous.left.id || live.right.id != previous.right.id)
            fail("应用任务已变化，请重新选择")
        val actual = SplitRatio.entries.firstOrNull { live.matches(space, it) }
        val retained = WindowSession(request.copy(ratio = actual ?: ratio), live)
        throw WindowFailure("系统未采用所选比例，已保留当前分屏", retained)
    }

    /** Emptying the primary stack collapses split. HOME by itself only minimizes it. */
    private fun collapse(pkg: String, expectedId: Int? = null) {
        val state = port.snapshot()
        val a = state.primary ?: if (expectedId == null) return else fail("当前分屏已结束")
        if (a.pkg != pkg || (expectedId != null && a.id != expectedId) ||
            !a.front || state.tasks.count { it.stack == a.stack } != 1)
            fail("当前分屏由其他任务占用，请将分隔条拖到边缘退出")
        val target = state.splitRoots[WindowTask.SECONDARY]
        if (target != null) move(a, target, WindowTask.SECONDARY)
        else moveIntoNewStack(a, 4)
        if (await { it.primary == null && it.byId(a.id)?.mode == WindowTask.FULL } == null)
            fail("系统仍在分屏，请将分隔条拖到边缘退出")
    }

    fun exit(request: PairRequest, showRight: Boolean = false, expectedId: Int? = null) {
        collapse(request.left.pkg, expectedId)
        val target = if (showRight) request.right else request.left
        if (!port.snapshot().full(target.pkg, space)) port.execute(target.start(1))
        if (await { it.full(target.pkg, space) } == null) fail("未能确认应用已恢复全屏")
    }

    fun toDesktop(session: WindowSession, launcher: WindowApp) {
        val a = port.snapshot().primary
        if (a == null || a.id != session.pair.left.id || a.pkg != session.request.left.pkg)
            fail("当前分屏已变化，请重新确认")
        collapse(a.pkg)
        port.execute(launcher.start(1))
        if (await { it.full(launcher.pkg, space) } == null)
            fail("未能确认桌面已恢复全屏，请检查系统窗口")
    }

    fun small(app: WindowApp) {
        val want = space.small() ?: fail("屏幕过小，暂不支持自由小窗")
        val state = port.snapshot()
        if (state.primary != null) fail("请先退出已有分屏")
        val previous = state.task(app.pkg)
        if (previous == null || previous.mode == WindowTask.FREE) port.execute(app.start(5))
        else moveIntoNewStack(previous, 5)
        val t = await(20) { it.task(app.pkg)?.mode == WindowTask.FREE }?.task(app.pkg)
            ?: fail("系统未启用自由窗口，应用可能已全屏打开")
        port.execute("am task resize ${t.id} ${want.args()}")
        if (await { stateNow ->
                stateNow.byId(t.id)?.let { live -> live.shown && live.pkg == app.pkg &&
                    live.mode == WindowTask.FREE && live.rect.near(want, 16) } == true
            } == null) fail("系统未采用小窗尺寸，可用窗口标题栏还原")
    }
}
