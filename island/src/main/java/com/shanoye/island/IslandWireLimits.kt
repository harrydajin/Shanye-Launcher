package com.shanoye.island

/**
 * 灵动岛接收侧的所有硬上限。数值按当前车机 1280×720 与正常车载状态包实测留足余量，
 * 目的是挡住异常/畸形广播拖慢服务或耗尽内存，而不是限制正常功能。
 */
object IslandWireLimits {
    const val MAX_STATE_JSON_CHARS = 128 * 1024
    const val MAX_EVENT_JSON_CHARS = 16 * 1024
    const val MAX_VOICE_JSON_CHARS = 8 * 1024
    const val MAX_NAV_PICK_JSON_CHARS = 32 * 1024
    const val MAX_BUBBLE_JSON_CHARS = 8 * 1024
    const val MAX_LYRIC_JSON_CHARS = 256 * 1024

    const val MAX_PLUGIN_PACKS = 24
    const val MAX_CARDS_PER_PACK = 24
    const val MAX_BUTTONS_PER_CARD = 8
    const val MAX_PINNED_PER_PACK = 16
    const val MAX_SOURCES = 24
    const val MAX_LYRIC_WINDOW = 12
    const val MAX_LYRIC_LINES = 3000
    const val MAX_NAV_ITEMS = 12
    const val MAX_BUBBLE_QUEUE = 4
    const val MAX_BUBBLE_TITLE_CHARS = 40
    const val MAX_BUBBLE_MESSAGE_CHARS = 160

    const val MAX_SHORT_TEXT = 128
    const val MAX_MEDIUM_TEXT = 512
    const val MAX_LONG_TEXT = 2048

    // 封面/应用图标是随状态广播的位图，先看字节数再看解码头尺寸，最后才真正解码
    const val MAX_ART_BYTES = 256 * 1024
    const val MAX_ART_SIDE = 1024
    const val MAX_ART_PIXELS = 1024 * 1024
    const val MAX_ICON_BYTES = 128 * 1024
    const val MAX_ICON_SIDE = 256
    const val MAX_ICON_PIXELS = 256 * 256

    // 整屏模糊底图（旧版宿主 4K 屏幕会到 960×540；新版宿主限制到 360 边长内）
    const val MAX_BACKDROP_BYTES = 768 * 1024
    const val MAX_BACKDROP_SIDE = 1024
    const val MAX_BACKDROP_PIXELS = 1_000_000
    const val MAX_SCREEN_SIDE = 8192
}

/** 图片尺寸限制的纯逻辑，供解码前检查与 JVM 单测直接覆盖。 */
object IslandImageLimitPolicy {
    fun validDimensions(width: Int, height: Int, maxSide: Int, maxPixels: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        if (width > maxSide || height > maxSide) return false
        return width.toLong() * height.toLong() <= maxPixels.toLong()
    }
}