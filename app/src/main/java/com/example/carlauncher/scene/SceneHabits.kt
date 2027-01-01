package com.example.carlauncher.scene

import android.content.Context
import androidx.compose.runtime.*
import com.example.carlauncher.nav.NavStateRepo
import java.time.LocalDateTime
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal enum class Learning(val label: String) { OFF("关闭"), LOCAL("仅学习"), SUGGEST("学习并建议") }
internal enum class Commute(val title: String, val command: String, val action: SceneAction) {
    HOME("回家", "导航回家", SceneAction.HOME_HINT), WORK("去公司", "去公司", SceneAction.WORK_HINT)
}

internal data class Habit(val target: Commute, val time: SceneTime, val days: Int) {
    val key get() = target.name + ":" + time.encode()
    fun rule() = SceneRule(true, setOf(target.action), outsideNavigation = true, time = time)
}

/** A bounded set of local days and coarse bins, never a destination, route, transcript or exact time. */
internal data class HabitSample(val date: Long, val hour: Int, val target: Commute) {
    fun encode() = "$date/$hour/${target.name}"
    companion object {
        fun of(at: LocalDateTime, target: Commute) = HabitSample(at.toLocalDate().toEpochDay(), at.hour / 3 * 3, target)
        fun decode(raw: String) = runCatching {
            val parts = raw.split('/')
            val hour = parts[1].toInt()
            require(hour in 0..21 && hour % 3 == 0)
            HabitSample(parts[0].toLong(), hour, Commute.valueOf(parts[2]))
        }.getOrNull()
    }
}

internal object HabitModel {
    fun recent(samples: Collection<HabitSample>, today: LocalDate): Set<HabitSample> =
        samples.filterTo(mutableSetOf()) { it.date in today.toEpochDay() - 27..today.toEpochDay() }

    fun patterns(samples: Collection<HabitSample>, today: LocalDate): List<Habit> =
        recent(samples, today).groupBy {
            val days = if (LocalDate.ofEpochDay(it.date).dayOfWeek.value <= 5) SceneDays.WEEK else SceneDays.WEEKEND
            SceneTime(days, it.hour * 60, (it.hour + 3) * 60)
        }.mapNotNull { (time, rows) ->
            val counts = rows.groupingBy { it.target }.eachCount()
            val best = counts.maxByOrNull { it.value } ?: return@mapNotNull null
            // Ambiguous routines (including opposite trips in the same window) need more evidence.
            if (best.value < 3 || best.value * 4 < rows.size * 3) null else Habit(best.key, time, best.value)
        }.sortedByDescending { it.days }
}

/** The user must request a favorite and guidance must start soon afterwards. No sampling in the background. */
internal object SceneHabits {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pending: Job? = null
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("scene_habits", Context.MODE_PRIVATE)
    var mode by mutableStateOf(Learning.OFF)
        private set
    var samples by mutableStateOf(emptySet<HabitSample>())
        private set
    private var ignored by mutableStateOf(emptySet<String>())
    private var lastOffer by mutableLongStateOf(Long.MIN_VALUE)
    var offered by mutableStateOf<Habit?>(null)
        private set

    fun init(context: Context) {
        app = context.applicationContext
        mode = Learning.values().find { it.name == prefs.getString("mode", null) } ?: Learning.OFF
        ignored = prefs.getStringSet("ignored", null).orEmpty().toSet()
        lastOffer = prefs.getLong("last", Long.MIN_VALUE)
        val saved = prefs.getStringSet("days", null).orEmpty().mapNotNull(HabitSample::decode)
        samples = saved.toSet()
        prune()
    }

    fun setLearning(value: Learning) {
        cancel()
        mode = value
        prefs.edit().putString("mode", value.name).apply()
    }

    fun cancel() {
        pending?.cancel()
        pending = null
        offered = null
    }

    fun clear() {
        cancel()
        samples = emptySet()
        ignored = emptySet()
        lastOffer = Long.MIN_VALUE
        prefs.edit().remove("days").remove("ignored").remove("last").apply()
    }

    private fun persist(data: Set<HabitSample>) {
        if (data == samples) return
        samples = data
        prefs.edit().putStringSet("days", data.mapTo(mutableSetOf()) { it.encode() }).apply()
    }

    fun prune() = persist(HabitModel.recent(samples, LocalDate.now()))

    fun requested(home: Boolean) {
        if (mode == Learning.OFF || SceneAssistant.isPaused()) return
        cancel()
        if (NavStateRepo.state.value.let { it.demo || it.active }) return
        val item = HabitSample.of(LocalDateTime.now(), if (home) Commute.HOME else Commute.WORK)
        pending = scope.launch {
            val guided = withTimeoutOrNull(90_000L) {
                NavStateRepo.state.first { it.demo || it.active }
            } ?: return@launch
            if (guided.demo) return@launch
            delay(2000)
            if (mode != Learning.OFF && !SceneAssistant.isPaused() && NavStateRepo.state.value.let { it.active && !it.demo })
                persist(HabitModel.recent(samples + item, LocalDate.now()))
        }
    }

    fun patterns(): List<Habit> = if (mode == Learning.OFF) emptyList()
        else HabitModel.patterns(samples, LocalDate.now()).filterNot { it.key in ignored }

    fun ignore(habit: Habit) {
        ignored = ignored + habit.key
        offered = null
        prefs.edit().putStringSet("ignored", ignored).apply()
    }

    fun offer(now: LocalDateTime): Habit? {
        if (mode != Learning.SUGGEST || lastOffer == now.toLocalDate().toEpochDay()) return null
        prune()
        val suggestion = patterns().find { it.time.includes(now) } ?: return null
        lastOffer = now.toLocalDate().toEpochDay()
        prefs.edit().putLong("last", lastOffer).apply()
        offered = suggestion
        return suggestion
    }
}
