package com.example.carlauncher.voice

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import com.example.carlauncher.util.SyuAudio
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 不把主机缓存、排队目标或 setIndex 的返回值当作回读。 */
object VoiceVolume {
    data class Check(val original: SyuAudio.Reading?, val initial: Int?, val target: Int?,
                     val max: Int, val stream: Boolean, val sound: String, val undoing: Boolean)
    private data class Undo(val from: Int, val to: Int, val max: Int, val stream: Boolean, val until: Long)
    private var undo: Undo? = null
    private const val MUSIC = AudioManager.STREAM_MUSIC
    private fun audio(ctx: Context) = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private fun percent(index: Int, max: Int) = (index * 100f / max).roundToInt()

    fun dispatch(ctx: Context, command: String, value: Int? = null): VoiceIntent.Reply {
        return runCatching { start(ctx.applicationContext, command, value) }
            .getOrElse { VoiceIntent.Reply("未能调整音量", "reply_fail") }
    }

    private fun start(ctx: Context, command: String, value: Int?): VoiceIntent.Reply {
        val prefs = ctx.getSharedPreferences("voice_audio_command", Context.MODE_PRIVATE)
        SyuAudio.ensure(ctx)
        val sample = SyuAudio.confirmed
        val saved = undo?.takeIf { SystemClock.elapsedRealtime() < it.until }
        val undoing = command == "undo"
        val stream = !SyuAudio.hasBackend()
        val am = audio(ctx)
        val max = if (stream) am.getStreamMaxVolume(MUSIC).coerceAtLeast(1) else SyuAudio.maxVolume
        val before = if (stream) am.getStreamVolume(MUSIC) else sample?.index
        if (undoing && (saved == null || saved.stream != stream || saved.max != max || before != saved.to)) {
            return VoiceIntent.Reply("没有可撤销的音量调整", "query_fail")
        }
        val restoreKey = if (stream) "restore_stream_index" else "restore_volume_index"
        val restore = prefs.getInt(restoreKey, (max * .35f).roundToInt()).coerceIn(1, max)
        val step = ceil(max * .10f).toInt().coerceAtLeast(1)
        val target = when (command) {
            "mute" -> 0
            "unmute" -> if (before != null && before > 0) before else restore
            "undo" -> requireNotNull(saved).from
            "volume_set" -> if (value == 0) 0 else (requireNotNull(value) * max / 100f).roundToInt().coerceIn(1, max)
            "volume_up" -> before?.let { (it + step).coerceAtMost(max) }
            "volume_down" -> before?.let { (it - step).coerceAtLeast(0) }
            else -> error("unknown volume command")
        }
        if (before != null && target == before) {
            val text = when {
                before == 0 -> "当前已静音"
                before == max -> "音量已达上限"
                else -> "当前音量 ${percent(before, max)}%"
            }
            return VoiceIntent.Reply(text, "ok", display = com.shanoye.uikit.VoiceDisplay.BRIEF)
        }
        if (target == 0 && before != null && before > 0) prefs.edit().putInt(restoreKey, before).apply()
        val accepted = when {
            stream -> { am.setStreamVolume(MUSIC, requireNotNull(target), AudioManager.FLAG_SHOW_UI); true }
            target != null -> SyuAudio.setIndex(ctx, target)
            else -> SyuAudio.adjustByPercent(ctx, if (command == "volume_up") 10 else -10)
        }
        undo = null
        if (!accepted) return VoiceIntent.Reply("未能调整音量", "reply_fail")
        val sound = when {
            target == 0 -> "mute"
            command == "volume_up" -> "vol_up"
            command == "volume_down" -> "vol_down"
            command == "unmute" -> "unmute"
            else -> "ok"
        }
        return VoiceIntent.Reply("正在调节音量", volumeCheck = Check(sample, before, target, max, stream, sound, undoing))
    }

    fun read(ctx: Context, check: Check): VoiceIntent.Reply? {
        val current = if (check.stream) runCatching { audio(ctx).getStreamVolume(MUSIC) }.getOrNull()
            else SyuAudio.confirmed?.takeIf { it !== check.original && it.max == check.max }?.index
        if (current == null || (check.target != null && current != check.target)) return null
        if (check.target == null) return VoiceIntent.Reply("当前音量 ${percent(current, check.max)}%", "ok", display = com.shanoye.uikit.VoiceDisplay.BRIEF)
        if (check.initial != current) com.example.carlauncher.scene.ManualHabits.volume(!check.stream)
        if (!check.undoing && check.initial != null) {
            undo = Undo(check.initial, current, check.max, check.stream, SystemClock.elapsedRealtime() + 60_000L)
        }
        ctx.getSharedPreferences("voice_audio_command", Context.MODE_PRIVATE).edit().putBoolean("is_muted", current == 0).apply()
        val prefix = check.initial?.let { "${percent(it, check.max)}% → " }.orEmpty()
        val label = if (current == 0) "已静音" else if (check.undoing) "已恢复音量" else "音量"
        return VoiceIntent.Reply("$label  $prefix${percent(current, check.max)}%", check.sound, display = com.shanoye.uikit.VoiceDisplay.BRIEF)
    }

    internal fun confirmedPercent(): Int? = SyuAudio.confirmed?.takeIf {
        SyuAudio.hasBackend() && it.max > 0 && it.index in 0..it.max
    }?.let { percent(it.index, it.max) }

    fun query(ctx: Context): VoiceIntent.Reply {
        SyuAudio.ensure(ctx.applicationContext)
        val current = if (SyuAudio.hasBackend()) SyuAudio.confirmed?.let { percent(it.index, it.max) }
            else runCatching { percent(audio(ctx).getStreamVolume(MUSIC), audio(ctx).getStreamMaxVolume(MUSIC).coerceAtLeast(1)) }.getOrNull()
        if (current == null) return VoiceIntent.Reply("暂时读取不到当前音量", "query_fail")
        val said = if (current == 0) "当前已静音" else "当前音量$current%"
        return VoiceIntent.Reply(said, "status_on_screen", speakText = said, display = com.shanoye.uikit.VoiceDisplay.BRIEF)
    }
}
