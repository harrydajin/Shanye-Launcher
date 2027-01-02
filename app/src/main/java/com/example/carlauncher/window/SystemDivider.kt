package com.example.carlauncher.window

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Only actions advertised on the system divider. Never search application views or synthesize drags. */
internal object SystemDivider {
    @Suppress("DEPRECATION")
    fun controls(service: AccessibilityService, request: SplitRatio? = null): Set<SplitRatio> {
        val available = mutableSetOf<SplitRatio>()
        val system = "com.android.systemui"
        val resources = runCatching { service.packageManager.getResourcesForApplication(system) }
            .getOrNull() ?: return emptySet()
        var remaining = 16
        fun inspect(node: AccessibilityNodeInfo?, depth: Int): Boolean {
            if (node == null) return false
            try {
                if (--remaining < 0 || depth > 4) return false
                if (node.packageName?.toString() == system) for (action in node.actionList) {
                    // Resource ids differ between ROMs, and the labels are localized. No full-screen
                    // or dismissal actions may be invoked, even when their labels mention a ratio.
                    val name = runCatching { resources.getResourceName(action.id) }.getOrNull()
                    val ratio = when (name) {
                        "com.android.systemui:id/action_move_tl_50" -> SplitRatio.HALF
                        "com.android.systemui:id/action_move_tl_70" -> SplitRatio.TWO_ONE
                        "com.android.systemui:id/action_move_tl_30" -> SplitRatio.ONE_TWO
                        else -> continue
                    }
                    if (request == null) available += ratio
                    else if (request == ratio) {
                        if (node.performAction(action.id)) available += ratio
                        return true
                    }
                }
                for (i in 0 until minOf(node.childCount, remaining)) {
                    if (inspect(node.getChild(i), depth + 1)) return true
                }
                return false
            } finally {
                node.recycle()
            }
        }
        val windows = service.windows.orEmpty()
        try {
            val divider = windows.singleOrNull { it.type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER }
            inspect(divider?.root, 0)
        } finally {
            windows.forEach { it.recycle() }
        }
        return available
    }
}
