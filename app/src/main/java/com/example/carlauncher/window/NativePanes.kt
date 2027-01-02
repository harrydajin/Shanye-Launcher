package com.example.carlauncher.window

internal data class NativeLayer(
    val left: Int, val right: Int, val height: Int, val pkg: String?,
    val focused: Boolean = false, val divider: Boolean = false
)

/** Deliberately leave animations, small dialogs and PiP in an indeterminate state. */
internal class NativePanes(width: Int, height: Int, layers: List<NativeLayer>) {
    private val apps = layers.filter { !it.divider && it.height >= height * .55 }
    private val left = apps.firstOrNull { it.left < width * .12 && it.right in width / 6..width * 5 / 6 }
    private val right = apps.firstOrNull { it.right > width * .88 && it.left in width / 6..width * 5 / 6 }
    private val divider = layers.any { it.divider && it.height > height * .5 && it.right > 0 && it.left < width }
    // Android 11 sometimes opens the recents picker with a narrow primary preview.
    // Its app still reports its normal half-width. The divider touch target is offscreen.
    // A minimized divider can have empty bounds. A modal Home dialog may entirely mask
    // the large Home surface from accessibility while the docked task is still present.
    private val minimized = layers.any { it.divider } && (left != null || right != null) &&
        apps.none { it.focused && it.right - it.left >= width * .97 }
    val split = width > height && (divider || minimized ||
        (left != null && right != null && left.right <= right.left + 12))
    private val full = apps.firstOrNull { it.focused && it.right - it.left >= width * .85 }
    val fullscreen = !split && full != null
    val foreground = full?.pkg?.takeIf { fullscreen }
    val leftPackage = left?.pkg?.takeIf { split }
    val rightPackage = right?.pkg?.takeIf { split }
    val focusedPackage = apps.firstOrNull { it.focused }?.pkg
    fun sideOf(pkg: String): DockSide? = when {
        !split || leftPackage == pkg && rightPackage == pkg -> null
        leftPackage == pkg -> DockSide.LEFT
        rightPackage == pkg -> DockSide.RIGHT
        else -> null
    }
    val sizes = if (split && left != null && right != null && left.right <= right.left)
        PaneSizes(left.right - left.left, right.right - right.left, minOf(left.height, right.height))
        else null
    val center = if (sizes != null && left != null && right != null) (left.right + right.left) / 2 else null
    // On reentry Android 11 can report equal tasks but keep drawing at the previous wide
    // divider position. Ignore normal touch margins and the minimized/off-screen handle.
    val staleWideDivider = sizes?.ratio == SplitRatio.HALF && layers.any {
        it.divider && it.left in (width * .60).toInt()..(width * .74).toInt() &&
            it.right <= width && it.right - it.left in 1..(width / 10)
    }
}

internal enum class DockSide {
    LEFT, RIGHT;
    val other get() = if (this == LEFT) RIGHT else LEFT
}

/** Flicks advance one stop. A longer drag may skip stops, including both fullscreen ends. */
internal fun PaneSizes.step(direction: DockSide, release: Float): SplitRatio? {
    val advance = if (direction == DockSide.LEFT) 1 else -1
    if (release <= 1f / 6 || release >= 5f / 6) return null
    val nearest = SplitRatio.entries.minBy { kotlin.math.abs(it.fraction - release) }
    return if ((nearest.ordinal - stop.ordinal) * advance > 0) nearest
        else SplitRatio.entries.getOrNull(stop.ordinal + advance)
}

internal fun entryRatio(release: Float): SplitRatio =
    SplitRatio.entries.minBy { kotlin.math.abs(it.fraction - release) }
