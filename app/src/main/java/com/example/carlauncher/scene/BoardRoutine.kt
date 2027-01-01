package com.example.carlauncher.scene

import java.time.LocalDate
import java.time.LocalDateTime

/** Only a validated launcher package or a known slideshow step. No intents, filenames or free text. */
internal data class BoardRoutine(val time: SceneTime, val target: String) {
    val key get() = time.encode() + "/" + target
    val slide get() = target == NEXT || target == PREVIOUS
    companion object {
        const val NEXT = "@next"
        const val PREVIOUS = "@previous"
        private val pkg = Regex("[a-zA-Z][a-zA-Z0-9_]*(?:[.][a-zA-Z][a-zA-Z0-9_]*)+")
        fun valid(value: String) = value == NEXT || value == PREVIOUS ||
            value.length in 3..220 && pkg.matches(value)
        fun decode(key: String): BoardRoutine? {
            val time = SceneTime.decode(key.substringBefore('/')) ?: return null
            val target = key.substringAfter('/', "")
            if (time.days == SceneDays.DAILY || time.start % 180 != 0 || time.end != time.start + 180 ||
                !valid(target)) return null
            return BoardRoutine(time, target)
        }
    }
}

/** One vote per day and time band. A day without a matching action counts in the denominator. */
internal data class BoardDay(val date: Long, val hour: Int, val target: String = "") {
    val time get() = SceneTime(
        if (LocalDate.ofEpochDay(date).dayOfWeek.value <= 5) SceneDays.WEEK else SceneDays.WEEKEND,
        hour * 60, (hour + 3) * 60)
    fun encode() = "$date/$hour/$target"
    companion object {
        fun at(at: LocalDateTime) = BoardDay(at.toLocalDate().toEpochDay(), at.hour / 3 * 3)
        fun decode(raw: String): BoardDay? = runCatching {
            val parts = raw.split('/')
            require(parts.size == 3)
            val day = LocalDate.ofEpochDay(parts[0].toLong()).toEpochDay()
            val hour = parts[1].toInt()
            require(hour in 0..21 && hour % 3 == 0)
            require(parts[2].isEmpty() || BoardRoutine.valid(parts[2]))
            BoardDay(day, hour, parts[2])
        }.getOrNull()
    }
}

internal data class RoutineMatch(val routine: BoardRoutine, val days: Int, val total: Int)

/** BOOT or a qualified WAKE starts a brief observation. Returning to HOME never reopens it. */
internal class BoardingWindow {
    private var current: BoardDay? = null
    private var start = 0L
    fun begin(day: BoardDay, elapsed: Long, previous: Collection<BoardDay>): Boolean {
        // Two reports for the same boarding must neither drop nor extend the first window.
        if (day == current && elapsed - start in 0L until 180_000L) return false
        clear()
        if (previous.any { it.date == day.date && it.hour == day.hour }) return false
        current = day
        start = elapsed
        return true
    }
    fun clear() { current = null }
    fun take(elapsed: Long): BoardDay? {
        val day = current
        clear()
        return day?.takeIf { elapsed - start in 0L until 180_000L }
    }
}

internal object RoutineModel {
    fun recent(data: Collection<BoardDay>, today: LocalDate) = data.filter {
        it.date in today.toEpochDay() - 27..today.toEpochDay()
    }.groupBy { it.date to it.hour }.values.mapTo(mutableSetOf()) { rows ->
        val distinct = rows.distinct()
        if (distinct.size == 1) distinct.first() else distinct.first().copy(target = "")
    }

    fun matches(data: Collection<BoardDay>, today: LocalDate): List<RoutineMatch> =
        progress(data, today).filter { it.days >= 3 && it.days * 4 >= it.total * 3 }

    fun progress(data: Collection<BoardDay>, today: LocalDate): List<RoutineMatch> =
        recent(data, today).groupBy { it.time }.mapNotNull { (time, rows) ->
            val best = rows.filter { it.target.isNotEmpty() }.groupingBy { it.target }.eachCount()
                .maxByOrNull { it.value } ?: return@mapNotNull null
            RoutineMatch(BoardRoutine(time, best.key), best.value, rows.size)
        }.sortedByDescending { it.days }

    fun allowed(today: Long, last: Long?, same: Long?) =
        (last == null || today > last) && (same == null || today - same >= 7)

    fun conflicts(routine: BoardRoutine, rules: List<SceneRule>) = rules.any { rule ->
        rule.enabled && rule.time.overlaps(routine.time) && rule.actions.any {
            if (routine.slide) it.group == "wall" else it.group == "launch" || it.group == "hint"
        }
    }
}
