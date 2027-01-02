package com.example.carlauncher.window

import kotlin.math.abs

/** Coordinates in dp, measured against the display even after leaving the narrow touch region. */
internal class EdgeSwipe(private val reverse: Boolean, private val either: Boolean = false) {
    var direction = DockSide.LEFT
        private set
    private var active = false
    private var x = 0f
    private var y = 0f

    fun down(px: Float, py: Float) {
        x = px
        y = py
        active = true
    }

    fun cancel() { active = false }

    fun move(px: Float, py: Float) {
        val dx = if (either) abs(px - x) else if (reverse) px - x else x - px
        val dy = abs(py - y)
        // Ignore initial hand jitter. A deliberate vertical scroll must never become a split.
        if (dx < -16f || (dy > 30f && dy > dx * 1.2f)) cancel()
    }

    fun up(px: Float, py: Float): Boolean {
        move(px, py)
        direction = if (px < x) DockSide.LEFT else DockSide.RIGHT
        val distance = if (either) abs(px - x) else if (reverse) px - x else x - px
        val accept = active && distance >= 38f && abs(py - y) <= distance * .85f
        cancel()
        return accept
    }
}
