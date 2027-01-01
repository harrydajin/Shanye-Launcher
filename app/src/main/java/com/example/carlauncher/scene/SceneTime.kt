package com.example.carlauncher.scene

import java.time.LocalDateTime
import java.util.Locale

internal enum class SceneDays(val title: String) {
    DAILY("每天"), WEEK("周一至周五"), WEEKEND("周六日");

    fun includes(day: Int) = when (this) {
        DAILY -> true
        WEEK -> day <= 5
        WEEKEND -> day > 5
    }
}

/** Half-open wall-clock interval. After midnight a wrapping interval belongs to its starting day. */
internal data class SceneTime(val days: SceneDays = SceneDays.DAILY, val start: Int = 0, val end: Int = 1440) {
    init { require(start in 0..1439 && end in 1..1440 && start != end) }
    fun overlaps(other: SceneTime): Boolean {
        // Intersections start at one of the two left boundaries, including Sunday into Monday.
        val monday = LocalDateTime.of(2024, 1, 1, 0, 0)
        return (0L..6L).any { day ->
            val d = monday.plusDays(day)
            days.includes(d.dayOfWeek.value) && other.includes(d.plusMinutes(start.toLong())) ||
                other.days.includes(d.dayOfWeek.value) && includes(d.plusMinutes(other.start.toLong()))
        }
    }
    fun includes(at: LocalDateTime): Boolean {
        val minute = at.hour * 60 + at.minute
        val nextDay = end < start && minute < end
        val day = if (nextDay) at.minusDays(1) else at
        return days.includes(day.dayOfWeek.value) &&
            (if (start < end) minute in start until end else minute >= start || nextDay)
    }
    val allDay get() = start == 0 && end == 1440
    val label get() = if (allDay) days.title else days.title + " " + clock(start) + "–" + clock(end) + if (end < start) " 次日" else ""
    fun encode() = "${days.name},$start,$end"
    companion object {
        val ALL = SceneTime()
        val morning = SceneTime(start = 360, end = 720)
        val night = SceneTime(start = 1080, end = 360)
        fun clock(minutes: Int) = String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)
        fun decode(raw: String?): SceneTime? {
            if (raw == null) return ALL
            return runCatching {
                val parts = raw.split(',')
                require(parts.size == 3)
                SceneTime(SceneDays.valueOf(parts[0]), parts[1].toInt(), parts[2].toInt())
            }.getOrNull()
        }
    }
}

/** Extra time slots override the original rule, never stack multiple controls for one event. */
internal fun selectedScene(base: SceneRule, slots: List<SceneRule>, now: LocalDateTime): SceneRule? =
    slots.firstOrNull { it.enabled && it.time.includes(now) }
        ?: base.takeIf { it.enabled && it.time.includes(now) }
