package com.example.carlauncher.scene

/** A short-lived proof of playback. Never persisted, reported or put in scene history. */
internal data class SceneAudio(
    val session: Any?, val source: String, val track: String, val playing: Boolean?, val revision: Long
) {
    val identified get() = source.isNotBlank() && session != null
    fun matches(other: SceneAudio) = identified && source == other.source &&
        session == other.session && track == other.track && revision == other.revision
}

internal data class SceneTrigger(
    val rule: SceneRule, val audio: SceneAudio, val startedNanos: Long
)

internal data class SceneTrip(val music: Boolean, val lyrics: Boolean) {
    /** Don't let a legacy "show lyrics" or "play" undo a manual change at the end of this trip. */
    fun protects(action: SceneAction) = (music && action == SceneAction.RESUME) ||
        (lyrics && action == SceneAction.LYRICS_ON)

    companion object {
        fun start(rule: SceneRule): SceneTrip? {
            if (!rule.enabled || !rule.restoreTrip || !rule.reversible) return null
            return SceneTrip(SceneAction.PAUSE in rule.actions, SceneAction.LYRICS_OFF in rule.actions)
        }
    }
}

/** Each interruption has one matching exit. A cancelled timer cannot leave credit for the next trip. */
internal class SceneRecall {
    private data class Ticket(val before: SceneAudio, val time: Long)
    private val tickets = mutableMapOf<SceneEvent, Ticket>()

    fun forget(event: SceneEvent) { tickets.remove(event) }
    fun clear() = tickets.clear()
    fun has(event: SceneEvent) = event in tickets

    fun remember(event: SceneEvent, audio: SceneAudio, now: Long) {
        forget(event)
        if (event !in listOf(SceneEvent.WAKE, SceneEvent.CONNECT, SceneEvent.NAV_END)) return
        if (audio.playing == true && audio.identified) tickets[event] = Ticket(audio, now)
    }

    fun observe(audio: SceneAudio) {
        // User controls outside the launcher may not increment its revision.
        tickets.entries.removeAll { (event, ticket) ->
            event != SceneEvent.WAKE && (!ticket.before.matches(audio) || audio.playing == true)
        }
    }

    fun consume(event: SceneEvent, current: SceneAudio, now: Long): String? {
        val ticket = tickets.remove(event) ?: return when (event) {
            SceneEvent.WAKE -> "息屏前未确认在播放，不续播"
            SceneEvent.CONNECT -> "断开时未由助手暂停，不续播"
            else -> "没有需要恢复的播放"
        }
        val ttl = when (event) {
            SceneEvent.CONNECT -> 15 * 60_000L
            SceneEvent.WAKE -> 12 * 60 * 60_000L
            else -> 8 * 60 * 60_000L
        }
        return when {
            now - ticket.time !in 0L..ttl -> "间隔过久，不续播"
            !ticket.before.matches(current) -> "已切歌、切源或手动操作，不续播"
            current.playing == true -> "音乐已在播放"
            current.playing == null -> "播放状态不明，不续播"
            else -> null
        }
    }
}
