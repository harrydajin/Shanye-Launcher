package com.example.carlauncher.voice

/**
 * 语音会话与音乐压低的生命周期判定。
 *
 * 一轮语音包含唤醒应答/收音/AI 理解/回复播报，收音阶段的 STATE_END 不等于整轮结束：
 * - 手动麦克风路径：文字回传后 ListenService 会立刻发 END，但桌面还要等 AI/TTS；
 * - 语音播报路径：连续对话里播完还可能自动续麦，不能刚播完就恢复后又压；
 * - 灵动岛看门狗/异常兜底：只有确实不在处理中、也不在播报/连续会话里才恢复。
 */
internal object VoiceSessionPolicy {
    fun shouldRestoreDuck(
        inDialogSession: Boolean,
        awaitingSpeech: Boolean,
        phase: String
    ): Boolean = !inDialogSession && !awaitingSpeech &&
        phase != "processing" && phase != "preparing" &&
        phase != "speaking" && phase != "wake_pre"
}