package com.example.carlauncher.scene

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.*
import com.example.carlauncher.MainActivity
import com.example.carlauncher.Page
import com.example.carlauncher.data.AppRepository
import com.example.carlauncher.data.CarBt
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.data.SystemLiveWallpaper
import com.example.carlauncher.music.MusicEngine
import com.example.carlauncher.music.NavGuard
import com.example.carlauncher.music.UsbPlayer
import com.example.carlauncher.nav.NavEngine
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.plugin.IslandBridge
import com.example.carlauncher.voice.VoiceLinkHub
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.LocalDateTime
import android.widget.Toast

/** Main process only. Off by default, no new services, alarms or polling. */
internal object SceneAssistant {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cooldown = SceneCooldown()
    private val wake = SceneWake()
    private val recall = SceneRecall()
    private var trip: SceneTrip? = null
    private var audioWatch: Job? = null
    var quietLyricsSince by mutableLongStateOf(0L)
        private set
    private val rules = mutableStateMapOf<SceneEvent, SceneRule>()
    private val slots = mutableStateMapOf<SceneEvent, List<SceneRule>>()
    private var diagnostics = false
    private var suggestJob: Job? = null
    private var home = WeakReference<MainActivity>(null)
    private var boardingJob: Job? = null
    private var interaction = 0L
    private var bootInteraction: Long? = null
    private var mutedDay by mutableLongStateOf(Long.MIN_VALUE)
    var quietNight by mutableStateOf(false)
        private set
    var revision by mutableLongStateOf(0)
        private set
    private data class Task(val job: Job, val manual: Boolean, val dueAt: Long?)
    private val jobs = mutableStateMapOf<SceneEvent, Task>()
    private var phoneWatcher: Job? = null
    private var navWatcher: Job? = null
    private var firstHome = true
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("driving_scenes", Context.MODE_PRIVATE)
    var paused by mutableStateOf(false)
        private set
    var history by mutableStateOf(emptyList<SceneRecord>())
        private set
    fun rule(event: SceneEvent) = rules[event] ?: SceneRule(false, event.suggested)
    fun variants(event: SceneEvent) = slots[event].orEmpty()
    fun all(event: SceneEvent) = listOf(rule(event)) + variants(event)
    fun enabled(event: SceneEvent) = rule(event).enabled || variants(event).any { it.enabled }
    fun selected(event: SceneEvent, now: LocalDateTime = LocalDateTime.now()) =
        selectedScene(rule(event), variants(event), now)
    fun isPaused() = paused || mutedDay == LocalDate.now().toEpochDay()
    fun editorFor(goal: SceneGoal): SceneEvent {
        val event = requireNotNull(goal.event)
        if (goal.state(rule(event), variants(event)) != GoalState.OFF) return event
        return when (event) {
            SceneEvent.WAKE -> SceneEvent.BOARD
            SceneEvent.NAV_START -> SceneEvent.NAV_END
            else -> event
        }
    }

    fun goalState(goal: SceneGoal): GoalState {
        val event = goal.event ?: return if (quietNight) GoalState.ON else GoalState.OFF
        val state = goal.state(rule(event), variants(event))
        if (state == GoalState.CUSTOM) return state
        // Don't enable a shortcut that would silently suppress a configured action on another event.
        val other = when (event) {
            SceneEvent.WAKE -> SceneEvent.BOARD
            SceneEvent.NAV_START -> SceneEvent.NAV_END
            else -> null
        }
        return if (other != null && all(other).any { r -> r.enabled && r.actions.any { it.group == goal.action?.group } })
            GoalState.CUSTOM else state
    }

    fun setGoal(goal: SceneGoal, enable: Boolean): String {
        val state = goalState(goal)
        if (state == GoalState.CUSTOM) return "已有自定义设置，请在自定义里调整"
        if (enable == (state == GoalState.ON)) return goal.title + if (enable) "已开启" else "已关闭"
        val event = goal.event
        if (event == null) night(enable) else {
            if (running(event) || event == SceneEvent.NAV_START && trip != null)
                return "场景正在执行，请在结束后调整"
            val next = goal.change(rule(event), variants(event), enable) ?: return "设置已变化，请重试"
            save(event, next)
        }
        return when {
            !enable -> "已关闭「" + goal.title + "」"
            isPaused() -> "已开启，恢复自动执行后生效"
            goal == SceneGoal.LYRICS && !IslandBridge.supportsTripLyrics() -> "已开启，需连接支持导航歌词的灵动岛"
            goal == SceneGoal.DRIVE && !IslandBridge.isIslandOnline() -> "已开启，需连接灵动岛和有效车速"
            else -> "已开启「" + goal.title + "」，下次生效"
        }
    }
    fun adopt(habit: Habit): String {
        if (habit !in SceneHabits.patterns()) return "这条建议已失效"
        val event = SceneEvent.BOARD
        if (all(event).any { it.enabled && it.time.overlaps(habit.time) }) return "时段内已有上车规则，请在原规则中添加提醒"
        val index = all(event).size
        if (index > SceneSlots.MAX) return "上车时段已满，请先整理规则"
        save(event, habit.rule(), index)
        SceneHabits.ignore(habit)
        return "已添加上车提醒，不会自动发起导航"
    }
    fun running(event: SceneEvent) = jobs.containsKey(event)
    fun deadline(event: SceneEvent) = jobs[event]?.dueAt

    fun reloadSettings(ctx: Context) {
        stopAutomatic()
        init(ctx)
    }

    fun init(context: Context) {
        app = context.applicationContext
        val saved = prefs
        paused = saved.getBoolean("paused", false)
        mutedDay = saved.getLong("muted_day", Long.MIN_VALUE)
        quietNight = saved.getBoolean("quiet_night", false)
        SceneHabits.init(app)
        SceneTips.init(app)
        history = SceneRecord.decode(saved.getString("history", null))
        for (event in SceneEvent.values()) {
            val key = event.name
            slots[event] = SceneSlots.decode(event, saved.getString(key + "_slots", null))
            val time = SceneTime.decode(saved.getString(key + "_time", null))
            rules[event] = event.normalize(SceneRule(
                enabled = time != null && saved.getBoolean(key + "_on", false),
                time = time ?: SceneTime.ALL,
                actions = event.decode(saved.getString(key, null)),
                delaySeconds = saved.getInt(key + "_delay", 0),
                requirePhone = saved.getBoolean(key + "_phone", false),
                outsideNavigation = saved.getBoolean(key + "_outside_nav", false),
                restoreTrip = saved.getBoolean(key + "_restore_trip", !saved.contains(key))
            ))
        }
        watch()
    }

    fun save(event: SceneEvent, draft: SceneRule, index: Int = 0) {
        val next = event.normalize(draft)
        if (index != 0) {
            val list = variants(event).toMutableList()
            if (index !in 1..minOf(list.size + 1, SceneSlots.MAX)) return
            if (index > list.size) list.add(next) else list[index - 1] = next
            saveSlots(event, list)
            return
        }
        if (rule(event) == next) return
        val key = event.name
        prefs.edit().putBoolean(key + "_on", next.enabled)
            .putString(key, next.actions.joinToString(",") { it.name })
            .putInt(key + "_delay", next.delaySeconds)
            .putBoolean(key + "_phone", next.requirePhone)
            .putBoolean(key + "_outside_nav", next.outsideNavigation)
            .putString(key + "_time", next.time.encode())
            .putBoolean(key + "_restore_trip", next.restoreTrip).apply()
        rules[event] = next
        changed(event)
    }

    fun remove(event: SceneEvent, index: Int) {
        if (index == 0) save(event, SceneRule(false, emptySet()))
        else if (index in 1..variants(event).size) saveSlots(event, variants(event).toMutableList().apply { removeAt(index - 1) })
    }

    private fun saveSlots(event: SceneEvent, list: List<SceneRule>) {
        if (variants(event) == list) return
        prefs.edit().putString(event.name + "_slots", SceneSlots.encode(list)).apply()
        slots[event] = list
        changed(event)
    }

    private fun changed(event: SceneEvent) {
        revision++
        interacted()
        SceneTips.clear()
        cancel(event, "规则已修改")
        if (event == SceneEvent.NAV_START) clearTrip()
        if (event.isPhone) recall.forget(SceneEvent.CONNECT)
        if (event == SceneEvent.WAKE) recall.forget(event)
        observePlayback()
        watch()
    }

    fun night(value: Boolean) {
        quietNight = value
        SceneTips.clear()
        prefs.edit().putBoolean("quiet_night", value).apply()
        revision++
    }

    fun skipToday() {
        if (paused) return
        mutedDay = LocalDate.now().toEpochDay()
        prefs.edit().putLong("muted_day", mutedDay).apply()
        stopAutomatic()
    }

    private fun stopAutomatic() {
        ManualHabits.stop()
        SceneTips.clear()
        cancelAutomatic("已暂停自动执行")
        recall.clear()
        clearTrip()
        SceneHabits.cancel()
    }

    fun pauseAutomation(value: Boolean) {
        if (value == paused && mutedDay == Long.MIN_VALUE) return
        paused = value
        mutedDay = Long.MIN_VALUE
        prefs.edit().putBoolean("paused", value).remove("muted_day").apply()
        if (value) stopAutomatic()
        watch()
    }

    fun clearHistory() {
        history = emptyList()
        prefs.edit().remove("history").apply()
    }

    private fun record(event: SceneEvent, manual: Boolean, message: String) {
        history = listOf(SceneRecord(event, System.currentTimeMillis(), manual, message)) +
            history.take(SceneRecord.LIMIT - 1)
        prefs.edit().putString("history", SceneRecord.encode(history)).apply()
    }

    private fun cancelAutomatic(reason: String) {
        interacted()
        suggestJob?.cancel()
        jobs.keys.toList().forEach { cancel(it, reason) }
    }

    fun cancel(event: SceneEvent, reason: String = "手动取消") {
        val task = jobs[event] ?: return
        if (task.manual) return
        jobs.remove(event)
        task.job.cancel()
        record(event, false, (if (task.dueAt != null) "已取消" else "已中止后续动作") + " · " + reason)
    }

    private fun interactive() = app.getSystemService(PowerManager::class.java)?.isInteractive == true
    private fun phone(code: Int) = SceneSignal.phone(code, CarBt.isConnected(code))
    private fun navigation() = NavStateRepo.state.value.let { SceneSignal.navigation(it.active, it.demo) }

    private fun audio(): SceneAudio {
        val usb = UsbPlayer.state.value
        val serial = MediaRepo.playbackAction()
        if (usb.active) return SceneAudio(usb.track, UsbPlayer.PKG, usb.track?.path.orEmpty(),
            usb.playing.takeUnless { usb.preparing }, serial)
        val pkg = MediaRepo.sessionPackage().orEmpty()
        val media = MediaRepo.state.value
        val item = if (media.pkg == pkg) media.title + "\u0000" + media.artist else ""
        return SceneAudio(MediaRepo.sessionIdentity(), pkg, item,
            if (pkg.isNotBlank()) MediaRepo.actualPlaying(pkg) else null, serial)
    }

    /** Observe only while the assistant owns a pause. A replay in another app also gives it up. */
    private fun observePlayback() {
        if (!recall.has(SceneEvent.CONNECT) && !recall.has(SceneEvent.NAV_END)) {
            audioWatch?.cancel()
            audioWatch = null
            return
        }
        if (audioWatch?.isActive == true) return
        audioWatch = scope.launch {
            combine(MediaRepo.state.map { Triple(it.pkg, it.title, it.isPlaying) }.distinctUntilChanged(),
                UsbPlayer.state.map { Triple(it.active, it.index, it.playing) }.distinctUntilChanged()
            ) { _, _ -> audio() }.takeWhile { current ->
                recall.observe(current)
                recall.has(SceneEvent.CONNECT) || recall.has(SceneEvent.NAV_END)
            }.collect()
        }
    }

    private fun clearTrip() {
        trip = null
        recall.forget(SceneEvent.NAV_END)
        observePlayback()
        if (quietLyricsSince != 0L) {
            quietLyricsSince = 0L
            IslandBridge.syncNow(app)
        }
    }

    private fun blockedPlayback() = when {
        CarBt.state.value in 3..5 -> "通话中"
        VoiceLinkHub.holdsPlayback() -> "语音交互中"
        NavGuard.status.value.let { it.speaking || it.ducked } -> "导航播报中"
        else -> null
    }

    private fun nightBlocked() = quietNight && SceneTime.night.includes(LocalDateTime.now())

    private fun resume(event: SceneEvent): String {
        val current = audio()
        val skip = recall.consume(event, current, SystemClock.elapsedRealtime())
        observePlayback()
        if (skip != null) return skip
        if (nightBlocked()) return "夜间不自动续播"
        blockedPlayback()?.let { return "$it，保持暂停" }
        if (event != SceneEvent.NAV_END && trip?.music == true) return "导航期间保持暂停"
        return if (MediaRepo.play(app)) "已请求恢复原音源" else "原音源未响应"
    }

    private fun finishTrip(end: SceneRule?): SceneTrip? {
        val previous = trip ?: return null
        val notes = mutableListOf<String>()
        if (quietLyricsSince > 0L) notes += "歌词恢复为个人设置"
        if (previous.music) {
            notes += when {
                end != null && SceneAction.PAUSE in end.actions -> "结束规则要求暂停，保持暂停"
                !recall.has(SceneEvent.NAV_END) -> "未接管播放或已手动调整，不续播"
                else -> resume(SceneEvent.NAV_END)
            }
        }
        clearTrip()
        if (notes.isNotEmpty()) record(SceneEvent.NAV_END, false, notes.joinToString(" · "))
        return previous
    }

    fun refreshWatch() = watch()

    private fun watch(screenOn: Boolean = interactive()) {
        val enabled = screenOn && !paused
        val phoneNeeded = enabled && (enabled(SceneEvent.CONNECT) || enabled(SceneEvent.DISCONNECT))
        val navNeeded = enabled && (enabled(SceneEvent.NAV_START) || enabled(SceneEvent.NAV_END) ||
            ManualHabits.saved.any { it.kind == PatternKind.VOLUME })
        SceneSensors.watch(screenOn && (diagnostics || enabled && (enabled(SceneEvent.DEPART) || enabled(SceneEvent.TRIP_END))), screenOn)
        if (!phoneNeeded) {
            phoneWatcher?.cancel()
            phoneWatcher = null
        } else if (phoneWatcher?.isActive != true) {
            phoneWatcher = scope.launch {
                monitor(CarBt.state.map { phone(it) }.onEach {
                    if (it == SceneSignal.UNKNOWN) {
                        recall.forget(SceneEvent.CONNECT)
                        observePlayback()
                    }
                }, SceneEvent.CONNECT, SceneEvent.DISCONNECT, 3000L)
            }
        }
        if (!navNeeded) {
            navWatcher?.cancel()
            navWatcher = null
        } else if (navWatcher?.isActive != true) {
            navWatcher = scope.launch {
                monitor(NavStateRepo.state.map { SceneSignal.navigation(it.active, it.demo) }.onEach {
                    if (it == SceneSignal.UNKNOWN && trip != null) clearTrip()
                },
                    SceneEvent.NAV_START, SceneEvent.NAV_END, 6000L)
            }
        }
    }

    private suspend fun monitor(states: Flow<SceneSignal>,
        up: SceneEvent, down: SceneEvent, offDelay: Long) {
        observeSceneEdges(states, up, down, offDelay,
            invalidate = { cancel(it, "触发状态已改变") },
            capture = { event -> SceneTrigger(selected(event) ?: SceneRule(false, emptySet()), audio(), SystemClock.elapsedRealtimeNanos()) }
        ) { event, trigger ->
            cooldown.stable(event)
            if (isPaused() || !interactive()) return@observeSceneEdges
            if (event == SceneEvent.DISCONNECT) {
                recall.forget(SceneEvent.CONNECT)
                observePlayback()
            }
            if (event == SceneEvent.NAV_START && blockedPlayback() == null) ManualHabits.navigate()
            if (event == SceneEvent.NAV_END) ManualHabits.endTrip()
            val previous = if (event == SceneEvent.NAV_END) finishTrip(selected(event)) else null
            val initial = trigger.rule
            if (initial.enabled && initial === selected(event) &&
                cooldown.allow(event, SystemClock.elapsedRealtime())) {
                execute(event, initial, trigger = trigger, previous = previous)
            }
        }
    }

    fun onScreen(on: Boolean) {
        val resumed = wake.screen(on, SystemClock.elapsedRealtime())
        SceneSensors.screen(on, resumed)
        if (!on) {
            ManualHabits.stop()
            SceneHabits.cancel()
            SceneVoice.reset()
            cancelAutomatic("屏幕已关闭")
            recall.clear()
            observePlayback()
            val remember = !isPaused() && all(SceneEvent.WAKE).any { it.enabled && SceneAction.RESTORE in it.actions }
            SceneTips.clear()
            if (remember) recall.remember(SceneEvent.WAKE, audio(), SystemClock.elapsedRealtime())
        } else if (trip != null && navigation() != SceneSignal.ON) clearTrip()
        watch(on)
        if (resumed && !isPaused()) {
            SceneTips.begin(LocalDateTime.now())
            selected(SceneEvent.WAKE)?.let { execute(SceneEvent.WAKE, it, settleMs = 2000L) }
            board(SceneEvent.WAKE, 2000L)
        }
    }

    /** BOOT_COUNT avoids replay on HOME presses, activity recreation, or a launcher process restart. */
    fun onHome(activity: MainActivity) {
        home = WeakReference(activity)
        ManualHabits.home(activity)
        if (SceneTips.current != null && activity.isPageInFront(Page.HOME)) {
            val before = interaction
            activity.window.decorView.postDelayed({
                if (before == interaction && !activity.isDestroyed && activity.isPageInFront(Page.HOME))
                    SceneTips.presentOnHome()
            }, 1200L)
        }
        if (!firstHome) return
        val boot = runCatching {
            Settings.Global.getInt(activity.contentResolver, Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)
        if (boot < 0 || prefs.getInt("last_boot", -1) == boot) {
            firstHome = false
            return
        }
        // Arm before the usual 1.5 s settle time so a quick first tap counts.
        if (bootInteraction == null && activity.isPageInFront(Page.HOME) && interactive()) {
            bootInteraction = interaction
            SceneTips.begin(LocalDateTime.now())
        }
        val trigger = SceneTrigger(selected(SceneEvent.BOOT) ?: SceneRule(false, emptySet()), audio(), SystemClock.elapsedRealtimeNanos())
        activity.window.decorView.postDelayed({
            if (!firstHome || activity.isDestroyed || !activity.isPageInFront(Page.HOME)) return@postDelayed
            firstHome = false
            prefs.edit().putInt("last_boot", boot).apply()
            if (isPaused() || !interactive()) return@postDelayed
            val rule = selected(SceneEvent.BOOT)
            if (rule != null && rule === trigger.rule) {
                execute(SceneEvent.BOOT, rule, trigger = trigger, host = WeakReference(activity))
            }
            board(SceneEvent.BOOT, 0L, trigger, untouched = bootInteraction == interaction)
        }, 1500L)
    }

    fun diagnostics(on: Boolean) {
        diagnostics = on
        if (on) {
            SceneHabits.prune()
            SceneTips.prune()
        }
        watch()
    }

    fun motionChanged(edge: SceneEvent?) {
        for (event in listOf(SceneEvent.DEPART, SceneEvent.TRIP_END)) {
            if (running(event) && !SceneSensors.stillValid(event)) cancel(event, "车辆信号中断或已改变")
        }
        if (edge == null || isPaused() || !interactive()) return
        cooldown.stable(edge)
        selected(edge)?.let { if (cooldown.allow(edge, SystemClock.elapsedRealtime())) execute(edge, it) }
    }

    private fun mayPrompt() = navigation() == SceneSignal.OFF && blockedPlayback() == null &&
        !com.example.carlauncher.nav.NavPick.visible

    fun mayLearn() = interactive() && navigation() == SceneSignal.OFF &&
        !com.example.carlauncher.nav.NavPick.visible && CarBt.state.value !in 3..5

    fun conflicts(routine: BoardRoutine) = RoutineModel.conflicts(routine,
        all(SceneEvent.BOOT) + all(SceneEvent.WAKE) + all(SceneEvent.BOARD))

    fun interacted() {
        interaction++
        boardingJob?.cancel()
        boardingJob = null
        suggestJob?.cancel()
    }

    fun showTip(offer: RoutineOffer): Boolean {
        if (diagnostics || !mayPrompt() || SceneHabits.offered != null || !SceneSensors.stationaryNow() ||
            !IslandBridge.readyForTip()) return false
        IslandBridge.pushBubble(app, "scene:tip", offer.reason, offer.routine.time.label + " 自动执行？说「采纳上车建议」", durationMs = 9000L)
        return true
    }

    private fun runRoutine(routine: BoardRoutine, wait: Long) {
        boardingJob?.cancel()
        val due = SystemClock.elapsedRealtime() + wait
        boardingJob = scope.launch {
            delay(wait)
            val activity = home.get()
            val reason = when {
                routine !in SceneTips.saved || isPaused() -> return@launch
                SystemClock.elapsedRealtime() - due > 3000L || !routine.time.includes(LocalDateTime.now()) -> "时段已过"
                !interactive() || activity?.isPageInFront(Page.HOME) != true -> "已离开首页"
                conflicts(routine) -> "优先执行自定义规则"
                !mayPrompt() || SceneSensors.movingNow() -> "行驶、导航或交互中"
                else -> null
            }
            val message = when {
                reason != null -> "跳过上车习惯 · " + reason
                routine.slide -> withContext(Dispatchers.IO) {
                    SystemLiveWallpaper.stepSlideshow(app, routine.target == BoardRoutine.PREVIOUS).message
                }
                else -> {
                    val pkg = routine.target
                    val action = SceneTips.action(routine)
                    val panes = com.example.carlauncher.data.AppPanes
                    when {
                        action == null -> "已跳过，应用已隐藏或不可用"
                        pkg == panes.primary.value || pkg == panes.screenOf(true)?.pkg ||
                            pkg == com.example.carlauncher.data.Prefs.paneLastApp(app) ||
                            pkg in com.example.carlauncher.data.Prefs.splitUsed(app) -> "已跳过，不移动容器应用"
                        runCatching { AppRepository.launch(requireNotNull(activity), pkg) }.getOrDefault(false) ->
                            ("已请求" + action).also { ManualHabits.opened(pkg,false) }
                        else -> "应用启动请求失败"
                    }
                }
            }
            record(SceneEvent.BOARD, false, message)
        }
    }

    private fun prompt(title: String, message: String) {
        if (IslandBridge.isIslandOnline()) IslandBridge.pushBubble(app, "scene:commute", title, message, durationMs = 7200L)
        else Toast.makeText(app, title + "  " + message, Toast.LENGTH_LONG).show()
    }

    private fun board(source: SceneEvent, settle: Long, boot: SceneTrigger? = null, untouched: Boolean = true) {
        val dedicated = selected(source)?.actions.orEmpty().map { it.group }.toSet()
        val rule = selected(SceneEvent.BOARD)
        if (rule != null && cooldown.allow(SceneEvent.BOARD, SystemClock.elapsedRealtime())) {
            execute(SceneEvent.BOARD, rule, settleMs = settle, excluded = dedicated,
                trigger = boot?.copy(rule = rule) ?: SceneTrigger(rule, audio(), SystemClock.elapsedRealtimeNanos()))
        }
        if (!untouched) return
        val initialGesture = interaction
        if (ManualHabits.saved.any { it.kind == PatternKind.DIM }) scope.launch {
            delay(settle + 600L)
            if (initialGesture == interaction && interactive() && mayPrompt()) ManualHabits.board(home.get())
        }
        val at = LocalDateTime.now()
        SceneTips.saved.singleOrNull { it.time.includes(at) }?.let {
            runRoutine(it, settle + 1800L)
            return
        }
        if ("hint" in dedicated || "launch" in dedicated || rule?.actions?.any { it.group == "hint" } == true) return
        if (SceneHabits.mode != Learning.SUGGEST && !(SceneTips.learning && SceneTips.enabled)) return
        suggestJob?.cancel()
        suggestJob = scope.launch {
            delay(settle + 1200)
            if (!isPaused() && interactive() && mayPrompt()) {
                SceneTips.prepare(BoardDay.at(at).time, showBubble = true)
                if (SceneTips.current != null) return@launch
                val habit = SceneHabits.offer(LocalDateTime.now()) ?: return@launch
                prompt("最近有" + habit.days + "天这时" + habit.target.title, "说「" + habit.target.command + "」或「采纳通勤建议」")
            }
        }
    }

    fun test(ctx: Context, event: SceneEvent, draft: SceneRule = rule(event)) =
        execute(event, draft, manual = true, host = WeakReference(ctx))

    private fun execute(event: SceneEvent, initial: SceneRule, manual: Boolean = false,
                        trigger: SceneTrigger = SceneTrigger(initial, audio(), SystemClock.elapsedRealtimeNanos()),
                        previous: SceneTrip? = null, settleMs: Long = 0L,
                        excluded: Set<String> = emptySet(),
                        host: WeakReference<out Context>? = null) {
        if (initial.actions.isEmpty() || running(event)) return
        val waitMs = if (manual) 0L else settleMs + initial.delaySeconds * 1000L
        val due = SystemClock.elapsedRealtime() + waitMs
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (waitMs > 0) {
                    delay(waitMs)
                    // Some head units suspend without delivering SCREEN_OFF; do not replay yesterday's timer.
                    if (SystemClock.elapsedRealtime() - due > 5000L) {
                        record(event, false, "等待已过期，跳过本次动作")
                        return@launch
                    }
                    jobs[event]?.let { jobs[event] = it.copy(dueAt = null) }
                }
                val notes = mutableListOf<String>()
                for (action in SceneAction.values().filter { it in initial.actions }) {
                    ensureActive()
                    if (!manual) {
                        if (isPaused()) return@launch
                        if (action.group in excluded) {
                            notes += "优先执行开机或亮屏的同类动作"
                            continue
                        }
                        if (initial !== selected(event) || !SceneSensors.stillValid(event)) {
                            notes += "已离开时段或车辆状态已改变"
                            break
                        }
                        if (previous?.protects(action) == true) continue
                        val skip = if (!interactive()) "屏幕已关闭" else initial.skipAtExecution(
                            event, phone(CarBt.state.value), navigation())
                        if (skip != null) {
                            notes += "跳过 · $skip"
                            break
                        }
                        if (event == SceneEvent.NAV_START && trip == null) trip = SceneTrip.start(initial)
                        if (action.group == "media" && trigger.audio.revision != MediaRepo.playbackAction()) {
                            notes += "已操作播放，跳过音乐控制"
                            continue
                        }
                    }
                    notes += try { perform(host?.get(), event, action, manual, trigger) }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { action.title + "暂不可用" }
                }
                ensureActive()
                if (notes.isNotEmpty()) record(event, manual, notes.joinToString(" · "))
            } finally {
                if (jobs[event]?.job === coroutineContext[Job]) jobs.remove(event)
            }
        }
        jobs[event] = Task(job, manual, if (waitMs > 0) due else null)
        job.start()
    }

    private suspend fun perform(host: Context?, event: SceneEvent, action: SceneAction, manual: Boolean,
                                trigger: SceneTrigger): String {
        when (action) {
            SceneAction.HOME_HINT, SceneAction.WORK_HINT -> {
                if (!manual && !mayPrompt()) return "正在导航、通话或语音交互，跳过提醒"
                val target = Commute.values().first { it.action == action }
                prompt("要" + target.title + "吗？", "可以说「" + target.command + "」")
                return "已请求" + action.title
            }
            SceneAction.OPEN_MAP, SceneAction.OPEN_MUSIC -> {
                val ctx = host ?: return "已离开首页，跳过打开应用"
                if (!manual && (ctx as? MainActivity)?.isPageInFront(Page.HOME) != true) return "已离开首页，跳过打开应用"
                if (action == SceneAction.OPEN_MUSIC) {
                    return if (MusicEngine.openNowPlaying(ctx)) "已请求打开播放器" else "未找到播放器"
                }
                val pkg = NavEngine.current(ctx)?.let { NavEngine.pkgOf(ctx, it) }
                return if (pkg != null && AppRepository.launch(ctx, pkg)) "已请求打开地图" else "未找到可用地图"
            }
            SceneAction.RESTORE -> return if (manual) "按需续播仅在真实亮屏或重连时执行" else resume(event)
            SceneAction.RESUME, SceneAction.PAUSE -> {
                val play = action == SceneAction.RESUME
                if (!manual && play && nightBlocked()) return "夜间不自动续播"
                if (!manual && play && trip?.music == true) return "导航期间保持暂停"
                if (manual && trigger.rule.restoreTrip && !play) return "实际导航时才暂停和恢复原音源"
                if (play) blockedPlayback()?.let { return "$it，跳过续播" }
                val before = audio()
                if (before.source.isBlank()) return "没有可控制的音源"
                if (!manual && trigger.audio.identified && !trigger.audio.matches(before)) return "已切源或切歌，跳过音乐控制"
                if (before.playing == play) return if (play) "音乐已在播放" else "音乐已暂停"
                val target = when {
                    manual || play -> null
                    event == SceneEvent.NAV_START && trip?.music == true -> SceneEvent.NAV_END
                    event == SceneEvent.DISCONNECT && all(SceneEvent.CONNECT).any {
                        it.enabled && SceneAction.RESTORE in it.actions } -> SceneEvent.CONNECT
                    else -> null
                }
                if (target != null && (before.playing != true || trigger.audio.playing != true || !trigger.audio.matches(before)))
                    return "未确认原音源在播放，跳过暂停"
                val ok = if (play) MediaRepo.play(app) else MediaRepo.pause(app)
                if (ok && target != null) {
                    val expected = before.copy(revision = MediaRepo.playbackAction())
                    repeat(8) {
                        val actual = audio()
                        if (!expected.matches(actual)) return "已切源或手动操作，取消自动恢复"
                        if (actual.playing == false) {
                            recall.remember(target, expected, SystemClock.elapsedRealtime())
                            observePlayback()
                            return "已暂停，稍后按需恢复"
                        }
                        delay(120)
                    }
                    return "播放器未确认暂停，不自动恢复"
                }
                return if (ok) "已请求" + action.title else "播放器未响应"
            }
            SceneAction.NEXT_WALL, SceneAction.PREV_WALL -> return withContext(Dispatchers.IO) {
                SystemLiveWallpaper.stepSlideshow(app, previous = action == SceneAction.PREV_WALL).message
            }
            else -> {
                if (event == SceneEvent.NAV_START && action == SceneAction.LYRICS_OFF && trigger.rule.restoreTrip) {
                    if (manual) return "临时隐藏仅在实际导航时生效"
                    if (!IslandBridge.isIslandOnline()) return "灵动岛未连接，保留歌词设置"
                    if (!IslandBridge.supportsTripLyrics()) return "请更新灵动岛以支持临时隐藏歌词"
                    quietLyricsSince = trigger.startedNanos
                    IslandBridge.syncNow(app)
                    return "已请求仅在导航期间隐藏歌词"
                }
                val verb = when (action) {
                    SceneAction.COLLAPSE -> IslandBridge.VERB_COLLAPSE
                    SceneAction.LYRICS_ON -> IslandBridge.VERB_LYRICS_ON
                    else -> IslandBridge.VERB_LYRICS_OFF
                }
                val id = IslandBridge.sendHostVerb(app, verb) ?: return when {
                    !IslandBridge.isIslandInstalled(app) -> "请先安装山野灵动岛"
                    !IslandBridge.isIslandUsable(app) -> "请先启用山野灵动岛"
                    else -> "灵动岛未连接，请检查悬浮窗和运行状态"
                }
                repeat(10) {
                    delay(80)
                    IslandBridge.verbResult(id)?.let { return if (it) action.title else "灵动岛未执行" }
                }
                return "已发送，未收到灵动岛确认"
            }
        }
    }
}
