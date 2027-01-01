package com.example.carlauncher.scene

import java.time.LocalDate

internal enum class PatternKind { DIM, VOLUME, MAP }
internal data class ManualPattern(val kind: PatternKind, val time: SceneTime, val value: String) {
    val key get() = kind.name + "/" + time.encode() + "/" + value
    val slot get() = kind to time
    val number get() = value.substringAfter(':').toIntOrNull() ?: -1
    companion object {
        fun parse(raw: String): ManualPattern? {
            val fields = raw.split('/')
            if (fields.size != 3) return null
            val kind = PatternKind.values().find { it.name == fields[0] } ?: return null
            val time = SceneTime.decode(fields[1]) ?: return null
            if (time.days == SceneDays.DAILY || time.start % 180 != 0 || time.end != time.start + 180) return null
            val pair = ManualPattern(kind, time, fields[2])
            val valid = when (kind) {
                PatternKind.DIM -> pair.number in 15..65 && pair.number.toString() == pair.value &&
                    (time.start >= 1080 || time.start < 360)
                PatternKind.VOLUME -> pair.number in 10..70 &&
                    pair.value in listOf("system:" + pair.number, "car:" + pair.number)
                PatternKind.MAP -> pair.value.split('>').let { it.size == 2 && it.first() != it.last() &&
                    it.all { pkg -> !pkg.startsWith("@") && BoardRoutine.valid(pkg) } }
            }
            return pair.takeIf { valid && it.key == raw }
        }
    }
}

/** Exactly one final adjustment of each kind per day and three-hour window. */
internal data class ManualSample(val day: Long, val pattern: ManualPattern, val override: Boolean) {
    val key get() = "$day/" + (if (override) "1/" else "0/") + pattern.key
    companion object {
        fun decode(raw: String, today: Long): ManualSample? {
            val day = raw.substringBefore('/').toLongOrNull()?.takeIf { it in today-27..today } ?: return null
            val rest = raw.substringAfter('/')
            val p = ManualPattern.parse(rest.substringAfter('/')) ?: return null
            if (!p.time.days.includes(LocalDate.ofEpochDay(day).dayOfWeek.value)) return null
            return ManualSample(day, p, rest.startsWith("1/")).takeIf { it.key == raw }
        }
        fun put(rows: Set<ManualSample>, next: ManualSample): Set<ManualSample> {
            val old = rows.filter { it.day == next.day && it.pattern.slot == next.pattern.slot }
            return rows.filterTo(mutableSetOf()) { it.day in next.day-27..next.day && it !in old } +
                next.copy(override = next.override || old.any { it.override })
        }
        fun suggestions(rows: Set<ManualSample>, today: Long): Map<ManualPattern,Int> =
            rows.filter { it.day in today-27..today }.groupBy { it.pattern.slot }.values.mapNotNull { group ->
                val byDay = group.distinctBy { it.day }
                val best = byDay.groupingBy { it.pattern }.eachCount().maxByOrNull { it.value }
                    ?: return@mapNotNull null
                if (best.value >= 3 && best.value * 4 >= byDay.size * 3) best.key to best.value else null
            }.toMap()
    }
}
