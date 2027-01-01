package com.shanoye.island

/** 主窗可显示且透明代理也能接收触摸，才向宿主报到。 */
internal object PanelPolicy {
    fun ready(visual: Boolean, touch: Boolean) = visual && touch
    fun retryMs(attempt: Int) = when (attempt) {
        0 -> 350L
        1 -> 1200L
        2 -> 3500L
        else -> null
    }

    fun clockMs(on: Boolean, playing: Boolean, expanded: Boolean, progress: Boolean, lyrics: Boolean): Long =
        when {
            !on || !playing -> 0L
            expanded && progress -> 100L
            !expanded && lyrics -> 260L
            else -> 0L
        }
}
