package com.example.carlauncher.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

internal object VoiceResponse {
    // 只按完整句子分成两段，数字、小数、地名、引号内的内容不强拆。
    fun split(text: String): Pair<String, String>? {
        if (text.length !in 52..120) return null
        var quoted = false
        for (i in 0..minOf(39, text.length - 13)) {
            when (text[i]) {
                '“','「','《','（' -> quoted = true
                '”','」','》','）' -> quoted = false
                '。','！','？' -> if (i >= 9 && !quoted)
                    return text.take(i + 1) to text.drop(i + 1)
            }
        }
        return null
    }

    // 一批中同一设备只保留明确的一次操作，互相冲突时整批先澄清。
    fun coherent(types: List<String>): Boolean {
        if ("open_music" in types && types.any { it.startsWith("media_") }) return false
        val groups = types.map {
            when {
                it.startsWith("media_") -> "player"
                it.startsWith("volume_") || it == "mute" || it == "unmute" -> "volume"
                it == "time" -> "time"
                else -> "screen"
            }
        }
        return groups.distinct().size == groups.size
    }

    fun summary(notes: List<String>, playing: Boolean?, expected: Boolean?, volume: String?): String {
        val media = when {
            expected == null -> null
            playing == null -> "播放状态未确认"
            expected != playing -> if (expected) "音乐未开始播放" else "音乐未暂停"
            playing -> "音乐已播放"
            else -> "音乐已暂停"
        }
        return (listOfNotNull(media, volume) + notes).distinct().joinToString("，")
    }
}

/** 在同一时间窗内分别读回两个设备，后到的结果不能覆盖新一轮的选点。 */
class VoiceBatch(
    private val media: VoiceIntent.MediaCheck?,
    private val volume: VoiceIntent.Reply?,
    private val notes: List<String> = emptyList(),
    private val outcomes: List<VoiceIntent.Reply> = emptyList()
) {
    fun withNote(note: String) = VoiceBatch(media, volume, notes + note, outcomes)

    fun verify(ctx: Context, current: () -> Boolean, complete: (String) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val deadline = SystemClock.elapsedRealtime() + maxOf(media?.waitMs ?: 1100L,
            outcomes.maxOfOrNull { it.pending?.waitMs ?: 0L } ?: 0L)
        val feedback = outcomes.map { if (it.pending == null) it.text else null }.toMutableList()
        val check = volume?.volumeCheck
        var level = if (check == null) volume?.text else null
        fun poll() {
            if (!current()) return
            outcomes.forEachIndexed { index, reply ->
                val pending = reply.pending
                if (feedback[index] == null && pending != null) feedback[index] = when (pending.check()) {
                    true -> reply.text
                    false -> pending.unconfirmed
                    null -> null
                }
            }
            val playing = media?.observe(ctx)
            if (check != null && level == null) level = VoiceVolume.read(ctx, check)?.text
            if (SystemClock.elapsedRealtime() < deadline &&
                (feedback.any { it == null } || (media != null && playing != media.play) || (check != null && level == null))) {
                main.postDelayed({ poll() }, 100L)
                return
            }
            val volumeText = level ?: if (check != null) "音量变化未确认" else null
            val messages = feedback.mapIndexed { i, text -> text ?: outcomes[i].pending!!.unconfirmed }
            complete(VoiceResponse.summary(notes + messages, playing, media?.play, volumeText))
        }
        poll()
    }
}
