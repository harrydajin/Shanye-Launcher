package com.example.carlauncher.window

import org.junit.Assert.*
import org.junit.Test

class WindowEngineTest {
    private val screen = WindowSpace(1280, 720, 1f)
    private val left = WindowApp("com.autonavi.amapauto", "com.autonavi.auto.remote.fill.UsbFillActivity")
    private val right = WindowApp("com.tencent.qqmusiccar", "com.tencent.qqmusiccar.app.activity.AppStarterActivity")
    private val request = PairRequest(left, right, SplitRatio.TWO_ONE)

    private fun bench(name: String): WindowState {
        val raw = javaClass.getResourceAsStream("/windows/fyt-1280.txt")!!.bufferedReader().use { it.readText() }
        return WindowState.parse(raw.substringAfter("----" + name).substringBefore("----"))
    }

    @Test fun recordedHotStartIgnoresTheUnderlyingSettingsTask() {
        val warm = bench("44-hot-done")
        assertEquals(16, warm.primary!!.id)
        assertEquals(18, warm.pair()!!.right.id)
        assertNull(warm.pair()!!.sizes.ratio) // Older 60/40 capture remains readable.
        assertFalse(warm.byId(20)!!.shown)
        assertTrue(bench("07-two-one").pair()!!.matches(screen, SplitRatio.TWO_ONE))
    }

    @Test fun recordedHomeMinimizesInsteadOfExiting() {
        val home = bench("45-split-home")
        assertEquals(140, home.primary!!.stackRect.w)
        assertEquals(762, home.primary!!.rect.w)
        assertNull(home.pair())
        assertFalse(home.full("com.example.carlauncher", screen))
        val done = bench("47-finish")
        assertNull(done.primary)
        assertTrue(done.full("com.example.carlauncher", screen))
    }

    @Test fun recordedOccludedMapIsNotConfirmedAsAnOpenMiniWindow() {
        val front = bench("25-mini-map").byId(7)!!
        val behind = bench("26-mini-rear").byId(7)!!
        assertEquals(front.rect, behind.rect)
        assertTrue(front.shown && behind.visible)
        assertFalse(behind.shown)
    }

    // Reduced from the 1280 x 720 FYT bench. The real home stack is minimized and marked secondary.
    private fun dump(w: Int = 635, minimized: Boolean = false, rightVisible: Boolean = true) = """
        Stack id=17 bounds=[${w + 10},0][1280,720] displayId=0 userId=0
         configuration={1.25 winConfig={ mWindowingMode=split-screen-secondary mDisplayWindowingMode=fullscreen }}
          taskId=18: ${right.pkg}/${right.cls} bounds=[${w + 10},0][1280,720] userId=0 visible=$rightVisible topActivity=ComponentInfo{${right.pkg}/.Player}
        Stack id=19 bounds=[0,0][${if (minimized) 140 else w},720] displayId=0 userId=0
         configuration={1.25 winConfig={ mWindowingMode=split-screen-primary mDisplayWindowingMode=fullscreen }}
          taskId=16: ${left.pkg}/${left.cls} bounds=[0,0][$w,720] userId=0 visible=true topActivity=ComponentInfo{${left.pkg}/.MainMapActivity}
        Stack id=0 bounds=[150,0][1280,720] displayId=0 userId=0
         configuration={1.25 winConfig={ mWindowingMode=split-screen-secondary mDisplayWindowingMode=fullscreen }}
          taskId=2: launcher/.Home bounds=[150,0][1280,720] userId=0 visible=$minimized topActivity=ComponentInfo{launcher/.Home}
    """.trimIndent()
    private fun state(w: Int = 635) = WindowState.parse(dump(w))
    private fun WindowState.pair() = pair(left.pkg, right.pkg, screen)
    private fun WindowState.fullscreen() = WindowState(tasks.map {
        val r = WindowRect(0, 0, 1280, 720)
        it.copy(mode = WindowTask.FULL, rect = r, stackRect = r, visible = it.id == 16)
    })

    @Test fun readsRealStackIdsAndRejectsHomeOrPartialResults() {
        assertEquals(19, state().primary!!.stack)
        assertEquals(10, state().pair()!!.gap)
        assertEquals("launcher.Home", state().task("launcher")!!.cls)
        assertTrue(state(847).pair()!!.matches(screen, SplitRatio.TWO_ONE))
        assertFalse(state(635).pair()!!.matches(screen, SplitRatio.TWO_ONE))
        assertNull(WindowState.parse(dump(minimized = true)).pair())
        assertNull(WindowState.parse(dump(rightVisible = false)).pair())
        assertNull(WindowState.parse(dump().replace("displayId=0", "displayId=2")).pair())
        assertNull(WindowState.parse(dump().replace("userId=0", "userId=10")).pair())
        assertNull(WindowState.parse(dump().replace("topActivity=ComponentInfo{${left.pkg}", "topActivity=ComponentInfo{other.app")).pair())
        assertNull(WindowState.parse("Status: ok\nPermission Denial").pair())
        assertNull(state().fullscreen().pair())
    }

    @Test fun compactDumpWithModesAtEndWorksToo() {
        val t = dump().lines().filterNot { "configuration" in it }.joinToString("\r\n") +
            "\n  Stack #19: type=standard mode=split-screen-primary\n  Stack #17: type=standard mode=split-screen-secondary"
        assertNotNull(WindowState.parse(t).pair())
    }

    @Test fun sizesRespectDensityAndRealGap() {
        assertEquals(listOf("2:1", "1:1", "1:2"), SplitRatio.entries.map { it.label })
        assertEquals(635, screen.primary(SplitRatio.HALF, 10)?.w)
        assertEquals(847, screen.primary(SplitRatio.TWO_ONE, 10)?.w)
        for (s in listOf(WindowSpace(800,480,1f),WindowSpace(1024,600,1f),screen,WindowSpace(1920,1080,1.5f))) {
            for (ratio in SplitRatio.entries) {
                val r = s.primary(ratio, 10)!!
                assertTrue(r.w < s.width && r.h == s.height)
            }
            val pip = s.small()!!
            assertTrue(pip.l > 0 && pip.t >= 60 && pip.r < s.width && pip.b < s.height)
        }
        assertNull(WindowSpace(480,800,1f).primary(SplitRatio.HALF,10))
        assertNull(WindowSpace(800,480,2f).small())
        assertEquals(SplitRatio.HALF, SplitRatio.from("WIDE"))
    }

    @Test fun shellPrimaryOnRightUsesPhysicalCoordinates() {
        val recorded = state(847).pair()!!
        fun flipped(task: WindowTask): WindowTask {
            val box = task.rect.copy(l = 1280 - task.rect.r, r = 1280 - task.rect.l)
            return task.copy(rect = box, stackRect = box)
        }
        val pair = WindowPair(flipped(recorded.left), flipped(recorded.right))
        assertTrue(pair.matches(screen))
        assertFalse(pair.copy(left = pair.left.copy(stackRect = pair.right.rect)).matches(screen))
        assertEquals(428, pair.center)
        assertEquals(DockSide.RIGHT, pair.primarySide)
        val session = WindowSession(request, pair, DockSide.LEFT)
        assertEquals(left, session.appAt(DockSide.RIGHT))
        assertEquals(18, session.taskAt(DockSide.LEFT).id)
        assertEquals(SplitRatio.ONE_TWO, pair.physical(pair.sizes.stop))
    }

    @Test fun rejectsDuplicateAppsAndInvalidComponents() {
        assertThrows(IllegalArgumentException::class.java) { request.copy(right = left) }
        for (bad in listOf("", "app;id", "a b", "a\nb", "'abc'", "../a")) {
            assertThrows(IllegalArgumentException::class.java) { WindowApp(bad, "A") }
            assertThrows(IllegalArgumentException::class.java) { WindowApp("a.b", bad) }
        }
    }

    private class Fake(var state: WindowState) : WindowPort {
        val calls = mutableListOf<String>()
        var command: (String) -> Unit = {}
        var afterSeed: (Int) -> Unit = {}
        override fun snapshot() = state
        override fun execute(command: String) { calls += command; this.command(command) }
        override fun waitForChange() {}
        override fun seed(mode: Int): Int {
            calls += "seed $mode"
            val r = WindowRect(0,0,1280,720)
            state = WindowState(state.tasks + WindowTask(88, 87, when (mode) {
                3 -> WindowTask.PRIMARY
                4 -> WindowTask.SECONDARY
                else -> WindowTask.FREE
            }, "launcher", "Seed", r, r, false, true))
            afterSeed(mode)
            return 87
        }
        override fun releaseSeed() {
            calls += "release"
            state = WindowState(state.tasks.filterNot { it.id == 88 })
        }
    }

    @Test fun resizeUsesBothBoundsAndRequiresActualResize() {
        val f = Fake(state())
        val failure = assertThrows(WindowFailure::class.java) { WindowEngine(f, screen).resize(request, state().pair()!!) }
        assertEquals(SplitRatio.HALF, failure.retained!!.request.ratio)
        assertEquals(listOf("am stack resize-docked-stack 0 0 847 720 0 0 847 720"), f.calls)
        f.command = { f.state = state(847) }
        assertEquals(847, WindowEngine(f,screen).resize(request, state().pair()!!).left.rect.w)
        f.calls.clear()
        WindowEngine(f,screen).resize(request, state(847).pair()!!)
        assertTrue(f.calls.isEmpty())
    }

    @Test fun presetsRespectBothAppsAndTheRealDivider() {
        val restricted = request.copy(right = right.copy(minimum = WindowMinimum(500, 280)))
        assertTrue(restricted.canUse(screen, 10, SplitRatio.HALF))
        assertFalse(restricted.canUse(screen, 10, SplitRatio.TWO_ONE))
        assertTrue(restricted.swap().canUse(screen, 10, SplitRatio.TWO_ONE))
        assertFalse(restricted.fits(PaneSizes(838, 432, 720)))
        assertTrue(restricted.fits(PaneSizes(635, 635, 720)))
        assertFalse(restricted.fits(PaneSizes(635, 635, 275)))
        assertFalse(screen.canDock(WindowMinimum(890, 300)))
        assertTrue(screen.canDock(WindowMinimum(800, 300)))
        assertEquals(SplitRatio.TWO_ONE, PaneSizes(838,432,720).ratio)
        assertNull(PaneSizes(762,508,720).ratio)
        assertEquals(SplitRatio.HALF, PaneSizes(635,635,720).ratio)
        val f = Fake(state())
        assertThrows(WindowFailure::class.java) { WindowEngine(f, screen).resize(restricted, state().pair()!!) }
        assertTrue(f.calls.isEmpty())
    }

    @Test fun narrowRightPaneRejectsChangedMinimumBeforeLaunching() {
        val primary = state(847)
        val chooser = WindowState(primary.tasks.map { if (it.id == 18) it.copy(pkg = "picker") else it })
        val f = Fake(chooser)
        val narrow = request.copy(right = right.copy(minimum = WindowMinimum(424, 200)))
        assertThrows(WindowFailure::class.java) { WindowEngine(f, screen).split(narrow, keepSize = true) }
        assertTrue(f.calls.isEmpty())
    }

    @Test fun coldStartRequiresBothRealAppsAndRatio() {
        val f = Fake(WindowState(state().tasks.filter { it.id == 2 }))
        f.command = {
            f.state = when {
                "--windowingMode 3" in it -> WindowState(state().tasks.filterNot { t -> t.id == 18 })
                "--windowingMode 4" in it -> state()
                else -> state(847)
            }
        }
        val result = WindowEngine(f,screen).split(request)
        assertEquals(16, result.left.id)
        assertEquals(18, result.right.id)
        assertEquals(3, f.calls.size)
    }

    @Test fun runningMapIsMovedAndNeverRelaunched() {
        val f = Fake(state().fullscreen())
        f.command = {
            assertEquals("am stack move-task 16 87 true", it)
            f.state = WindowState(state(847).tasks.map { t -> if (t.id == 16) t.copy(stack = 87) else t })
        }
        assertEquals(87, WindowEngine(f,screen).split(request).left.stack)
        assertEquals(listOf("seed 3", "am stack move-task 16 87 true", "release"), f.calls)
    }

    @Test fun secondaryLaunchFailureAndStaleTaskCannotReportSuccess() {
        val f = Fake(WindowState.parse(dump(minimized = true, rightVisible = false)))
        assertThrows(WindowFailure::class.java) { WindowEngine(f,screen).split(request) }
        f.state = state().fullscreen()
        f.calls.clear()
        f.afterSeed = { f.state = WindowState(f.state.tasks.filter { it.id != 16 }) }
        assertThrows(WindowFailure::class.java) { WindowEngine(f,screen).split(request) }
        assertEquals(listOf("seed 3","release"), f.calls)
    }

    @Test fun exitMustActuallyCollapseAndNeverInjectHome() {
        val f = Fake(state())
        assertThrows(WindowFailure::class.java) { WindowEngine(f,screen).exit(request) }
        assertTrue(f.calls.none { "keyevent" in it || "force-stop" in it || "stack remove" in it })
        f.state = state()
        f.command = { f.state = WindowState(state().fullscreen().tasks.map { t -> if (t.id == 16) t.copy(stack = 87) else t }) }
        WindowEngine(f,screen).exit(request)
        assertTrue(f.state.full(left.pkg, screen))
    }

    @Test fun leftAppIsNeverMovedOutOfAForeignSplit() {
        val f = Fake(state())
        assertThrows(WindowFailure::class.java) { WindowEngine(f,screen).split(request.swap()) }
        assertThrows(WindowFailure::class.java) { WindowEngine(f,screen).exit(request.swap()) }
        assertTrue(f.calls.isEmpty())
    }

    @Test fun freeformMustBeVisibleAndMatchTheRequestedSize() {
        val f = Fake(state().fullscreen())
        val want = screen.small()!!
        f.command = { cmd -> f.state = WindowState(f.state.tasks.map { t ->
            if (t.id != 16) t else t.copy(mode=WindowTask.FREE,stack=87,
                rect=if ("task resize" in cmd) want else t.rect)
        }) }
        WindowEngine(f,screen).small(left)
        assertTrue("am task resize 16 " + want.args() in f.calls)
        f.state = state().fullscreen()
        f.command = {}
        assertThrows(WindowFailure::class.java) { WindowEngine(f,screen).small(left) }
    }

    @Test fun rejectedRightLaunchRestoresOnlyTheNewPrimary() {
        val f = Fake(WindowState(state().tasks.filter { it.id == 2 }))
        f.command = { cmd ->
            when {
                "--windowingMode 3" in cmd -> f.state = WindowState(state().tasks.filterNot { it.id == 18 })
                "--windowingMode 4" in cmd -> throw WindowFailure("right failed")
                "move-task" in cmd -> f.state = WindowState(state().fullscreen().tasks.map { t ->
                    if (t.id == 16) t.copy(stack = 87) else t
                })
            }
        }
        val error = assertThrows(WindowFailure::class.java) { WindowEngine(f,screen).split(request) }
        assertEquals("right failed", error.message)
        assertTrue(f.state.full(left.pkg, screen))
        assertEquals("release", f.calls.last())
    }

    @Test fun doNotCollapseForeignTasksBehindAMap() {
        val f = Fake(bench("44-hot-done"))
        assertThrows(WindowFailure::class.java) { WindowEngine(f,screen).exit(request) }
        assertTrue(f.calls.isEmpty())
    }

    @Test fun minimizedDesktopMustBeRestoredBeforeFinishing() {
        val initial = state(847)
        val session = WindowSession(request, initial.pair()!!)
        val f = Fake(WindowState.parse(dump(847, minimized = true, rightVisible = false)))
        val home = WindowApp("com.example.carlauncher", "com.example.carlauncher.MainActivity")
        f.command = { cmd ->
            f.state = if ("move-task" in cmd) WindowState(initial.fullscreen().tasks.map { t ->
                if (t.id == 16) t.copy(stack = 87) else t
            }) else bench("47-finish")
        }
        WindowEngine(f, screen).toDesktop(session, home)
        assertTrue(f.state.full(home.pkg, screen))
        assertEquals("seed 4", f.calls.first())
        assertEquals(home.start(1), f.calls.last())
    }

    @Test fun obsoleteSessionCannotMoveANewMapTask() {
        val old = WindowSession(request, state(847).pair()!!)
        val f = Fake(bench("07-two-one"))
        assertThrows(WindowFailure::class.java) {
            WindowEngine(f, screen).toDesktop(old, WindowApp("launcher", "launcher.Home"))
        }
        assertTrue(f.calls.isEmpty())
    }
}
