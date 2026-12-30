package com.example.carlauncher.plugin

/**
 * 桌面宿主发送灵动岛状态包时的数组上限，数值与灵动岛接收侧 `IslandWireLimits`
 * 保持一致（由 `CrossApkProtocolContractTest` 做契约比对）。
 *
 * 发送端这里先截断，保证即使插件/音源数量异常增长也不会让整个状态包超过接收上限，
 * 导致媒体、天气、导航等核心状态一起失效。
 */
object IslandStateLimits {
    const val MAX_PLUGIN_PACKS = 24
    const val MAX_CARDS_PER_PACK = 24
    const val MAX_BUTTONS_PER_CARD = 8
    const val MAX_PINNED_PER_PACK = 16
    const val MAX_SOURCES = 24
    const val MAX_LYRIC_WINDOW = 12
}