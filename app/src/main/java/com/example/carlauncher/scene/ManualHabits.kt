package com.example.carlauncher.scene

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.Window
import androidx.compose.runtime.*
import com.example.carlauncher.MainActivity
import com.example.carlauncher.Page
import com.example.carlauncher.data.AppFolder
import com.example.carlauncher.data.AppRepository
import com.example.carlauncher.data.CarBt
import com.example.carlauncher.data.SoundLight
import com.example.carlauncher.music.NavGuard
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.util.SyuAudio
import kotlinx.coroutines.*
import java.lang.ref.WeakReference
import java.time.LocalDateTime
import kotlin.math.roundToInt

internal object ManualHabits {
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("scene_tips",0)
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val today get() = java.time.LocalDate.now().toEpochDay()
    private var lightJob: Job? = null
    private var soundJob: Job? = null
    private var pair: Pair<String,Long>? = null
    private var dimmed: Pair<WeakReference<Window>,Float>? = null
    private data class Change(val from: Int, val to: Int, val max: Int, val car: Boolean)
    private var changed: Change? = null
    private var adjustedLight = false
    private var adjustedVolume = false
    private var ignored by mutableStateOf(emptySet<String>())
    var shortcut by mutableStateOf<ManualPattern?>(null)
        private set
    var samples by mutableStateOf(emptySet<ManualSample>())
        private set
    var saved by mutableStateOf(emptySet<ManualPattern>())
        private set
    private fun allowed() = ::app.isInitialized && SceneTips.learning && !SceneAssistant.isPaused()
    private fun activeNav() = NavStateRepo.state.value.let { it.active && !it.demo }
    private fun nowSlot() = BoardDay.at(LocalDateTime.now()).time
    private fun current(kind:PatternKind) = saved.singleOrNull { it.kind == kind && it.time.includes(LocalDateTime.now()) }
    fun init(ctx:Context) {
        app = ctx.applicationContext
        saved = prefs.getStringSet("patterns",null).orEmpty().mapNotNull(ManualPattern::parse)
            .groupBy { it.slot }.values.mapNotNull { it.singleOrNull() }.toSet()
        ignored = prefs.getStringSet("pattern_ignored",null).orEmpty().toSet()
        val day = today
        samples = prefs.getStringSet("observed",null).orEmpty().mapNotNull { ManualSample.decode(it,day) }.toSet()
        persist()
    }
    private fun persist() {
        prefs.edit().putStringSet("observed",samples.mapTo(mutableSetOf()) { it.key }).apply()
    }
    fun cancelLearning() {
        adjustedLight = false
        adjustedVolume = false
        lightJob?.cancel()
        soundJob?.cancel()
        pair = null
        shortcut = null
    }
    fun clear() {
        cancelLearning()
        samples = emptySet()
        ignored = emptySet()
        prefs.edit().remove("observed").remove("pattern_ignored").apply()
    }
    fun ignoredAny() = ignored.isNotEmpty()
    fun suggestions() = if (!allowed()) emptyMap() else ManualSample.suggestions(samples,today)
        .filterKeys { p -> p.key !in ignored && saved.none { it.slot == p.slot } && describe(p) != null }
    fun reconsider(p:ManualPattern) = allowed() && p in saved &&
        samples.filter { it.override && it.day in today-27..today && it.pattern.slot == p.slot }.distinctBy { it.day }.size >= 2
    fun dismiss(p: ManualPattern) {
        ignored = ignored + p.key
        prefs.edit().putStringSet("pattern_ignored",ignored).apply()
    }
    fun change(p: ManualPattern, enable:Boolean) {
        if (enable && p !in suggestions()) return
        if (!enable) {
            dismiss(p)
            if (p.kind == PatternKind.VOLUME) endTrip()
            if (p.kind == PatternKind.DIM) restoreLight()
            if (shortcut == p) shortcut = null
        }
        saved = if (enable) saved + p else saved - p
        prefs.edit().putStringSet("patterns",saved.mapTo(mutableSetOf()) { it.key }).apply()
        SceneAssistant.refreshWatch()
    }
    fun describe(p:ManualPattern): String? = when (p.kind) {
        PatternKind.DIM -> "上车时把桌面窗口亮度调低到 " + p.number + "%"
        PatternKind.VOLUME -> "导航开始时将" + (if (p.value.startsWith("car:")) "车机" else "媒体") +
            "音量降到 " + p.number + "%，结束后恢复"
        PatternKind.MAP -> {
            val music = SceneTips.label(p.value.substringBefore('>'), AppFolder.AUDIO)
            val map = SceneTips.label(p.value.substringAfter('>'), AppFolder.MAP)
            if (music != null && map != null) "打开「$music」后回到桌面，提示一键打开「$map」" else null
        }
    }
    private fun record(kind: PatternKind, raw: String, manualOverride:Boolean = false) {
        if (!allowed()) return
        val p = ManualPattern.parse(ManualPattern(kind,nowSlot(),raw).key) ?: return
        samples = ManualSample.put(samples, ManualSample(today,p,manualOverride))
        persist()
    }

    fun opened(pkg:String, manual:Boolean) {
        if (!::app.isInitialized || SceneAssistant.isPaused() || !SceneAssistant.mayLearn()) return
        val time = SystemClock.elapsedRealtime()
        val first = pair
        pending = null
        pair = null
        shortcut = null
        if (manual && allowed() && first != null && time - first.second in 0L..120000L &&
            SceneTips.label(pkg, AppFolder.MAP) != null) {
            record(PatternKind.MAP,first.first + ">" + pkg)
            return
        }
        val route = current(PatternKind.MAP)
        if (!allowed() && route == null) return
        if (SceneTips.label(pkg, AppFolder.AUDIO) == null) return
        if (manual && allowed()) pair = pkg to time
        if (route != null && route.value.substringBefore('>') == pkg && describe(route) != null) {
            pending = route to time
        }
    }
    private var pending:Pair<ManualPattern,Long>? = null
    fun home(activity: MainActivity) {
        val (route, at) = pending ?: return
        pending = null
        if (route !in saved || SystemClock.elapsedRealtime() - at !in 250L..120000L ||
            SceneAssistant.isPaused() || !SceneAssistant.mayLearn() || SceneSensors.movingNow() ||
            !activity.isPageInFront(Page.HOME) || describe(route) == null) return
        shortcut = route
        scope.launch { delay(8000L); if (shortcut === route) shortcut = null }
    }
    fun choose(activity:MainActivity?, route:ManualPattern) {
        if (shortcut != route) return
        shortcut = null
        if (activity == null || route !in saved || !activity.isPageInFront(Page.HOME) ||
            SceneAssistant.isPaused() || !SceneAssistant.mayLearn() || describe(route) == null) return
        AppRepository.launch(activity,route.value.substringAfter('>'))
    }

    fun light(window:Window?, reset:Boolean = false) {
        adjustedLight = adjustedLight || dimmed != null
        dimmed = null
        lightJob?.cancel()
        if (!allowed() || window == null || reset) return
        lightJob = scope.launch {
            delay(650)
            if (SceneTime.night.includes(LocalDateTime.now()) && SceneAssistant.mayLearn()) {
                val level = window.attributes.screenBrightness
                if (level > 0) record(PatternKind.DIM, ((level * 20).roundToInt() * 5).toString(),adjustedLight)
                adjustedLight = false
            }
        }
    }
    fun board(activity: MainActivity?) {
        val p = current(PatternKind.DIM) ?: return
        if (activity == null || !activity.isPageInFront(Page.HOME) || !SceneAssistant.mayLearn() ||
            SceneAssistant.isPaused() || SceneSensors.movingNow() || lightJob?.isActive == true) return
        val window = activity.window
        if (window.attributes.screenBrightness >= 0) return
        val current = runCatching { android.provider.Settings.System.getInt(app.contentResolver,
            android.provider.Settings.System.SCREEN_BRIGHTNESS) }.getOrNull() ?: return
        val level = p.number / 100f
        if (current !in 1..255 || current / 255f <= level) return
        SoundLight.setBrightness(window,level)
        dimmed = WeakReference(window) to level
        scope.launch {
            val owner = dimmed
            delay(java.time.Duration.between(LocalDateTime.now(), LocalDateTime.now().toLocalDate()
                .atStartOfDay().plusMinutes(p.time.end.toLong())).toMillis().coerceIn(0,10800000))
            if (dimmed === owner) restoreLight()
        }
    }
    private fun restoreLight() {
        val (ref, value) = dimmed ?: return
        dimmed = null
        ref.get()?.takeIf { it.attributes.screenBrightness == value }?.let { SoundLight.resetBrightness(it) }
    }

    private fun read(car:Boolean): SyuAudio.Reading? = runCatching {
        if (car) SyuAudio.confirmed?.takeIf { SyuAudio.isReady() }
        else app.getSystemService(AudioManager::class.java)?.let {
            SyuAudio.Reading(it.getStreamVolume(AudioManager.STREAM_MUSIC),it.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        }
    }.getOrNull()?.takeIf { it.max > 0 && it.index in 0..it.max }
    private fun write(car:Boolean,index:Int) = runCatching {
        if (car) SyuAudio.setIndex(app,index) else {
            val m = app.getSystemService(AudioManager::class.java) ?: return false
            m.setStreamVolume(AudioManager.STREAM_MUSIC,index,0)
            m.getStreamVolume(AudioManager.STREAM_MUSIC) == index
        }
    }.getOrDefault(false)
    fun volume(car:Boolean) {
        scope.launch {
            adjustedVolume = adjustedVolume || changed != null
            changed = null
            soundJob?.cancel()
            if (!allowed() || !activeNav()) return@launch
            soundJob = scope.launch {
                delay(650)
                if (!activeNav() || CarBt.state.value in 3..5 || NavGuard.status.value.ducked) return@launch
                val r = read(car) ?: return@launch
                val level = (r.index * 20f / r.max).roundToInt() * 5
                record(PatternKind.VOLUME, (if (car) "car:" else "system:") + level, adjustedVolume)
                adjustedVolume = false
            }
        }
    }
    private fun blocked() = CarBt.state.value in 3..5 || NavGuard.status.value.let { it.ducked || it.speaking }
    fun navigate() {
        val p = current(PatternKind.VOLUME) ?: return
        if (!activeNav() || blocked() || SceneAssistant.isPaused() || changed != null || soundJob?.isActive == true) return
        val car = p.value.startsWith("car:")
        val r = read(car) ?: return
        val target = (r.max * p.number / 100f).roundToInt()
        if (target in 1 until r.index && write(car,target)) changed = Change(r.index,target,r.max,car)
    }
    fun endTrip() {
        val c = changed ?: return
        changed = null
        val r = read(c.car) ?: return
        if (r.index == c.to && r.max == c.max && !blocked()) write(c.car,c.from)
    }
    fun stop() {
        cancelLearning()
        pending = null
        restoreLight()
        endTrip()
    }
}
