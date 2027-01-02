package com.example.carlauncher.window

import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class SplitRatio(val label: String, val fraction: Float) {
    TWO_ONE("2:1", 2f / 3f), HALF("1:1", .5f), ONE_TWO("1:2", 1f / 3f);
    fun mirror() = entries[entries.lastIndex - ordinal]
    companion object {
        fun from(value: String?) = entries.find { it.name == value } ?: HALF
    }
}

/** ActivityInfo.WindowLayout minima and actual task bounds are both in pixels. */
internal data class WindowMinimum(val width: Int = 0, val height: Int = 0) {
    fun fits(w: Int, h: Int) = w > 0 && h > 0 && w >= width && h >= height
}

internal data class PaneSizes(val left: Int, val right: Int, val height: Int) {
    val band get() = when {
        left > 1.28 * right -> 1
        right > 1.28 * left -> -1
        else -> 0
    }
    val stop get() = when (band) {
        1 -> SplitRatio.TWO_ONE
        -1 -> SplitRatio.ONE_TWO
        else -> SplitRatio.HALF
    }
    fun width(side: DockSide) = if (side == DockSide.LEFT) left else right
    fun fits(first: WindowMinimum, second: WindowMinimum) =
        first.fits(left, height) && second.fits(right, height)

    // The system's wide snap point is inset-dependent. Never relabel a 60/40 split.
    val ratio get() = SplitRatio.entries.firstOrNull {
        left > 0 && right > 0 && abs(left.toFloat() / (left + right) - it.fraction) <= .035f
    }
}

internal data class WindowRect(val l: Int, val t: Int, val r: Int, val b: Int) {
    val w get() = r - l
    val h get() = b - t
    fun args() = "$l $t $r $b"
    fun near(other: WindowRect, tolerance: Int = 8) = abs(l - other.l) <= tolerance &&
        abs(r - other.r) <= tolerance && abs(t - other.t) <= tolerance && abs(b - other.b) <= tolerance
}

/** Always use the physical display. Resources on a minimized launcher can report only 1130 / 1280 px. */
internal data class WindowSpace(val width: Int, val height: Int, val density: Float) {
    private fun dp(n: Int) = (n * density).roundToInt()
    fun sizes(ratio: SplitRatio, gap: Int): PaneSizes? {
        val first = primary(ratio, gap) ?: return null
        return PaneSizes(first.w, width - gap - first.w, height)
    }
    fun canDock(first: WindowMinimum) = SplitRatio.entries.any { ratio ->
        sizes(ratio, 0)?.let { first.fits(it.left, it.height) } == true
    }
    fun primary(ratio: SplitRatio, gap: Int): WindowRect? {
        if (width <= height || gap !in 0..(width / 10)) return null
        val w = ((width - gap) * ratio.fraction).roundToInt()
        if (minOf(w, width - gap - w) < dp(240) || height < dp(240)) return null
        return WindowRect(0, 0, w, height)
    }

    fun small(): WindowRect? {
        val right = width - dp(16)
        val bottom = height - dp(84)
        val w = (width * .42f).roundToInt().coerceAtLeast(dp(360))
        val h = (height * .55f).roundToInt().coerceAtLeast(dp(280))
        if (w > width * .68 || bottom - h < dp(60)) return null
        return WindowRect(right - w, bottom - h, right, bottom)
    }
}

internal data class WindowTask(
    val id: Int, val stack: Int, val mode: String, val pkg: String, val cls: String,
    val rect: WindowRect, val stackRect: WindowRect, val visible: Boolean, val front: Boolean,
    val organized: Boolean = false
) {
    val shown get() = visible && front
    val split get() = mode == PRIMARY || mode == SECONDARY
    companion object {
        const val PRIMARY = "split-screen-primary"
        const val SECONDARY = "split-screen-secondary"
        const val FREE = "freeform"
        const val FULL = "fullscreen"
    }
}

internal data class WindowPair(val left: WindowTask, val right: WindowTask) {
    // Shell stack order is primary/secondary. On rotated dashboards the primary is on the right.
    val mirrored get() = left.rect.l > right.rect.l
    val primarySide get() = if (mirrored) DockSide.RIGHT else DockSide.LEFT
    val center get() = if (mirrored) right.rect.r + gap / 2 else left.rect.r + gap / 2
    fun physical(ratio: SplitRatio) = if (mirrored) ratio.mirror() else ratio
    val sizes get() = PaneSizes(left.rect.w, right.rect.w, minOf(left.rect.h, right.rect.h))
    val gap get() = if (mirrored) left.rect.l - right.rect.r else right.rect.l - left.rect.r
    fun matches(space: WindowSpace, ratio: SplitRatio? = null): Boolean {
        if (!left.shown || !right.shown || left.pkg == right.pkg || left.stack == right.stack) return false
        if (left.mode != WindowTask.PRIMARY || right.mode != WindowTask.SECONDARY) return false
        val a = if (mirrored) right.rect else left.rect
        val b = if (mirrored) left.rect else right.rect
        if (!left.stackRect.near(left.rect) || !right.stackRect.near(right.rect)) return false
        if (gap !in 0..(space.width / 10) || minOf(a.w, b.w) < space.width / 6) return false
        if (abs(a.l) > 12 || abs(b.r - space.width) > 12 || abs(a.t - b.t) > 12 ||
            abs(a.b - b.b) > 12 || a.h < space.height * .7) return false
        return ratio == null || abs(left.rect.w - (space.width - gap) * ratio.fraction) <= 12
    }
}

internal class WindowState(
    val tasks: List<WindowTask>,
    val splitRoots: Map<String, Int> = emptyMap()
) {
    fun foreground(): WindowTask? = tasks.firstOrNull { it.shown && it.mode == WindowTask.FULL }
    fun task(pkg: String) = tasks.firstOrNull { it.pkg == pkg && it.shown }
        ?: tasks.firstOrNull { it.pkg == pkg }
    fun byId(id: Int) = tasks.firstOrNull { it.id == id }
    val primary get() = tasks.firstOrNull { it.mode == WindowTask.PRIMARY && it.front }
        ?: tasks.firstOrNull { it.mode == WindowTask.PRIMARY }
    fun pair(left: String, right: String, space: WindowSpace, ratio: SplitRatio? = null): WindowPair? {
        val a = tasks.lastOrNull { it.pkg == left && it.shown && it.mode == WindowTask.PRIMARY } ?: return null
        // Home and the chooser belong to the same package but live in different tasks.
        val b = tasks.lastOrNull { it.pkg == right && it.shown && it.mode == WindowTask.SECONDARY &&
            it.rect.near(it.stackRect) } ?: return null
        return WindowPair(a, b).takeIf { it.matches(space, ratio) }
    }
    fun full(pkg: String, space: WindowSpace) = primary == null && task(pkg)?.let {
        it.mode == WindowTask.FULL && it.shown && it.rect.w >= space.width * .95 && it.rect.h >= space.height * .8
    } == true

    companion object {
        private val stack = Regex("""^Stack id=(\d+)\b""")
        private val bounds = Regex("""bounds=\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")
        private val mode = Regex("""\bmWindowingMode=([a-z-]+)""")
        private val summary = Regex("""Stack #(\d+):.*?\bmode=([a-z-]+)""")
        private val task = Regex("""^taskId=(\d+):\s+([\w.]+)/([\w.$]+)""")
        private val top = Regex("""topActivity=ComponentInfo\{([\w.]+)/""")
        private fun rect(line: String): WindowRect? {
            val g = bounds.find(line)?.groupValues ?: return null
            val n = g.drop(1).map { it.toIntOrNull() ?: return null }
            return WindowRect(n[0], n[1], n[2], n[3]).takeIf { it.w > 0 && it.h > 0 }
        }

        // A fully covered freeform task can still be visible=true. For a newly requested window,
        // require it to be the stack's foreground app before reporting success.
        fun parse(output: String): WindowState {
            val tasks = mutableListOf<WindowTask>()
            val roots = mutableMapOf<String, Int>()
            val modes = summary.findAll(output).associate { it.groupValues[1] to it.groupValues[2] }
            var sid = -1
            var area: WindowRect? = null
            var kind = ""
            for (raw in output.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("Stack id=")) {
                    sid = stack.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                    area = rect(line)?.takeIf { "displayId=0 " in "$line " && "userId=0 " in "$line " }
                    kind = modes[sid.toString()].orEmpty()
                } else if ("mWindowingMode=" in line) {
                    kind = mode.find(line)?.groupValues?.get(1) ?: kind
                    // Android 11 keeps two organizer-owned stacks even when both panes are closed.
                    if (sid >= 0 && area != null && "mActivityType=undefined " in line &&
                        (kind == WindowTask.PRIMARY || kind == WindowTask.SECONDARY)) roots[kind] = sid
                } else if (sid >= 0 && area != null && "userId=0 " in "$line ") {
                    val g = task.find(line)?.groupValues ?: continue
                    val pkg = g[2]
                    val topPkg = top.find(line)?.groupValues?.get(1)
                    // Empty organizer roots can retain the last component as a phantom invisible task.
                    if (roots[kind] == sid && g[1].toIntOrNull() == sid && topPkg == null &&
                        "visible=false" in line) continue
                    val cls = if (g[3].startsWith(".")) pkg + g[3] else g[3]
                    tasks += WindowTask(g[1].toIntOrNull() ?: continue, sid, kind, pkg, cls,
                        rect(line) ?: continue, area, "visible=true " in "$line ",
                        topPkg == null || topPkg == pkg, organized = roots[kind] == sid)
                }
            }
            return WindowState(tasks, roots)
        }
    }
}
