package com.example.carlauncher.window

import org.junit.Assert.*
import org.junit.Test

class EdgeSplitTest {
    @Test fun shortFlicksAdvanceAndLongDragsCanCrossMultipleStops() {
        val center = EdgeSwipe(reverse = false, either = true)
        for (edge in DockSide.entries) {
            val dx = if (edge == DockSide.RIGHT) -63 else 63
            val initialRatio = entryRatio(if (edge == DockSide.RIGHT) .93f else .07f)
            val stops = listOf(initialRatio, SplitRatio.HALF, initialRatio.mirror())
            for ((index, ratio) in stops.withIndex()) {
                val bounds = screen.sizes(ratio, 10)!!
                center.down(640f, 300f)
                assertTrue(center.up(640f + dx, 301f))
                assertFalse(center.up(640f + dx, 301f))
                assertEquals(edge.other, center.direction)
                assertEquals(stops.getOrNull(index + 1), bounds.step(center.direction, ratio.fraction + dx / 1280f))
                assertEquals(stops.getOrNull(index - 1), bounds.step(edge, ratio.fraction - dx / 1280f))
                assertNull(bounds.step(center.direction, if (edge == DockSide.RIGHT) .04f else .97f))
            }
            val initial = screen.sizes(initialRatio, 10)!!
            assertEquals(initialRatio.mirror(), initial.step(edge.other, initialRatio.mirror().fraction))
            assertEquals(SplitRatio.HALF, entryRatio(.52f))
        }
    }
    @Test fun swipesAreDirectionalAndSingleShot() {
        val enter = EdgeSwipe(false)
        enter.down(1278f, 350f)
        assertTrue(enter.up(1060f, 364f))
        assertFalse(enter.up(1060f, 364f))
        val leave = EdgeSwipe(true)
        leave.down(4f, 352f)
        assertTrue(leave.up(147f, 347f))
        leave.down(350f, 352f)
        assertFalse(leave.up(39f, 352f))
    }

    @Test fun tapsShortMovesVerticalAndMultitouchNeverTrigger() {
        val swipe = EdgeSwipe(false)
        swipe.down(1270f, 360f)
        assertFalse(swipe.up(1268f, 360f))
        swipe.down(1270f, 360f)
        assertFalse(swipe.up(1235f, 360f))
        swipe.down(1270f, 360f)
        swipe.move(1268f, 400f)
        assertFalse(swipe.up(932f, 400f))
        swipe.down(1270f, 360f)
        swipe.cancel()
        assertFalse(swipe.up(835f, 340f))
    }

    @Test fun shortInwardSwipeCanStartAtAnAngle() {
        for (reverse in listOf(true, false)) {
            val swipe = EdgeSwipe(reverse)
            val direction = if (reverse) 1 else -1
            swipe.down(50f, 130f)
            swipe.move(50f + direction * 10, 152f)
            assertTrue(swipe.up(50f + direction * 42, 158f))
            swipe.down(50f, 530f)
            assertFalse(swipe.up(50f + direction * 46, 575f))
        }
    }

    @Test fun entryTakesPrecedenceOverApplicationAndLegacyDefaults() {
        assertTrue(SplitSupport.eligible(true, false, 23))
        assertFalse(SplitSupport.eligible(false, true, 34))
        assertFalse(SplitSupport.eligible(null, false, 30))
        assertTrue(SplitSupport.eligible(null, true, 21))
        assertTrue(SplitSupport.eligible(null, null, 24))
        assertFalse(SplitSupport.eligible(null, null, 23))
    }

    private val left = WindowApp("com.shanye.test.left", "local.shanye.Check")
    private val picker = WindowApp("com.example.carlauncher", "com.example.carlauncher.window.SplitChooserActivity")
    private val screen = WindowSpace(1280, 720, 1f)
    private val request = PairRequest(left, picker, SplitRatio.HALF)
    private val inactive = WindowState.parse("""
        Stack id=9 bounds=[0,0][1280,720] displayId=0 userId=0
          configuration={ mWindowingMode=fullscreen mActivityType=standard }
          taskId=9: com.shanye.test.left/local.shanye.Check bounds=[0,0][1280,720] userId=0 visible=true topActivity=ComponentInfo{com.shanye.test.left/local.shanye.Check}
        Stack id=5 bounds=[645,0][1280,720] displayId=0 userId=0
          configuration={ mWindowingMode=split-screen-secondary mActivityType=undefined }
          taskId=5: com.shanye.test.left/local.shanye.Check bounds=[645,0][1280,720] userId=0 visible=false
        Stack id=4 bounds=[0,0][635,720] displayId=0 userId=0
          configuration={ mWindowingMode=split-screen-primary mActivityType=undefined }
          taskId=4: com.shanye.test.left/local.shanye.Check bounds=[0,0][635,720] userId=0 visible=false
    """.trimIndent())
    private val active = WindowState.parse("""
        Stack id=5 bounds=[645,0][1280,720] displayId=0 userId=0
          configuration={ mWindowingMode=split-screen-secondary mActivityType=undefined }
          taskId=8: com.example.carlauncher/.MainActivity bounds=[114,0][1280,720] userId=0 visible=true topActivity=ComponentInfo{com.example.carlauncher/.window.SplitChooserActivity}
          taskId=10: com.example.carlauncher/.window.SplitChooserActivity bounds=[645,0][1280,720] userId=0 visible=true topActivity=ComponentInfo{com.example.carlauncher/.window.SplitChooserActivity}
        Stack id=4 bounds=[0,0][635,720] displayId=0 userId=0
          configuration={ mWindowingMode=split-screen-primary mActivityType=undefined }
          taskId=9: com.shanye.test.left/local.shanye.Check bounds=[0,0][635,720] userId=0 visible=true topActivity=ComponentInfo{com.shanye.test.left/local.shanye.Check}
    """.trimIndent())

    private inner class Port : WindowPort {
        var state = inactive
        val commands = mutableListOf<String>()
        override fun snapshot() = state
        override fun execute(command: String) {
            commands += command
            state = when (command) {
                "am stack move-task 9 4 true" -> WindowState(active.tasks.filter { it.id == 9 }, active.splitRoots)
                picker.start(4) -> active
                "am stack move-task 9 5 true" -> inactive
                else -> error("Unexpected command $command")
            }
        }
        override fun seed(mode: Int) = error("The system already owns both split roots")
        override fun releaseSeed() = error("not seeded")
        override fun waitForChange() {}
    }

    @Test fun android11ReusesRootsAndDoesNotConfuseHomeOrGhostsWithTheChooser() {
        assertNull(inactive.primary)
        assertEquals(1, inactive.tasks.size)
        val port = Port()
        val engine = WindowEngine(port, screen)
        repeat(2) {
            val pair = engine.split(request, foregroundId = 9, keepSize = true)
            assertEquals(10, pair.right.id)
            assertEquals(9, pair.left.id)
            engine.exit(request)
            assertTrue(port.state.full(left.pkg, screen))
        }
        assertEquals(6, port.commands.size)
    }

    @Test fun staleForegroundCannotMoveAnotherTask() {
        val port = Port()
        assertThrows(WindowFailure::class.java) { WindowEngine(port, screen).split(request, foregroundId = 13) }
        assertTrue(port.commands.isEmpty())
    }

    @Test fun reverseSwipeNeverReopensOrMovesAReplacedTask() {
        val port = Port()
        val engine = WindowEngine(port, screen)
        assertThrows(WindowFailure::class.java) { engine.exit(request, expectedId = 9) }
        port.state = active
        assertThrows(WindowFailure::class.java) { engine.exit(request, expectedId = 22) }
        assertTrue(port.commands.isEmpty())
        assertTrue(active.primary!!.organized)
    }

    @Test fun launcherHomeWithMatchingBoundsStillNeedsTheActualChooser() {
        val port = object : WindowPort {
            var state = inactive
            var requested = false
            override fun snapshot() = state
            override fun execute(command: String) {
                state = if (command == "am stack move-task 9 4 true") {
                    WindowState(active.tasks.filterNot { it.id == 8 }.map {
                        if (it.id == 10) it.copy(cls = "com.example.carlauncher.MainActivity") else it
                    }, active.splitRoots)
                } else {
                    assertEquals(picker.start(4), command)
                    requested = true
                    active
                }
            }
            override fun seed(mode: Int) = error("not needed")
            override fun releaseSeed() {}
            override fun waitForChange() {}
        }
        val opened = WindowEngine(port, screen).split(request, foregroundId = 9)
        assertTrue(port.requested)
        assertEquals(picker.cls, opened.right.cls)
    }
}
