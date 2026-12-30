package com.shanoye.uikit

/** 语音回执的布局由桌面指定，旧版桌面缺少该字段时交给灵动岛兼容处理。 */
object VoiceDisplay {
    const val BRIEF = "brief"
    const val RECEIPT = "receipt"
    const val PANEL = "panel"
    private val controls = setOf("vol_up","vol_down","mute","unmute","next","prev","play_music","pause_music","resume_music")
    fun forClip(clip: String?) = if (clip in controls) BRIEF else PANEL
}
