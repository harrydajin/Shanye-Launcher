package com.example.carlauncher.scene

import android.os.SystemClock
import androidx.compose.runtime.*
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.plugin.BuiltinPlugin
import com.example.carlauncher.plugin.VehicleDataBridge
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal object SceneSensors {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private val motion = SceneMotion()
    fun screen(on: Boolean, resumed: Boolean) {
        if (!on || resumed) motion.interrupted(newSession = resumed)
    }
    var phase by mutableStateOf(MotionPhase.UNKNOWN)
        private set
    var source by mutableStateOf(MotionSource.NONE)
        private set
    var engine by mutableStateOf("转速未知")
        private set

    private fun sample(): SceneSample {
        val obd = BuiltinPlugin.sceneObd.value
        val nav = NavStateRepo.state.value
        return SceneSample(obd?.speedKph, obd?.speedAtMs ?: 0L, obd?.rpm?.takeUnless { obd.isEvOnly },
            obd?.lastAt(VehicleDataBridge.Kind.RPM) ?: 0L, if (nav.active || nav.cruising) nav.curSpeed else -1,
            nav.measurementAt, nav.active, nav.demo)
    }

    /** One live read, even when no driving automation is enabled. Unknown speed never grants a pop-up. */
    fun stationaryNow(): Boolean {
        val frame = sample()
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        val reading = frame.read(now, wall)
        if (frame.demo || reading.speed != 0f) return false
        return frame.mapSpeed <= 0 || !com.shanoye.uikit.DrivingSamples.fresh(frame.mapAt, wall,
            com.shanoye.uikit.DrivingSamples.SPEED_MS)
    }

    fun movingNow(): Boolean {
        val frame = sample()
        val wall = System.currentTimeMillis()
        return frame.demo || (frame.read(SystemClock.elapsedRealtime(), wall).speed ?: 0f) > 0f ||
            frame.mapSpeed > 0 && com.shanoye.uikit.DrivingSamples.fresh(frame.mapAt, wall,
                com.shanoye.uikit.DrivingSamples.SPEED_MS)
    }

    fun stillValid(event: SceneEvent): Boolean {
        if (!event.isMotion) return true
        val reading = sample().read(SystemClock.elapsedRealtime(), System.currentTimeMillis())
        return if (event == SceneEvent.DEPART) phase == MotionPhase.MOVING && (reading.speed ?: 0f) >= 5f
            else phase == MotionPhase.ENDED && reading.stopped
    }

    /** Watch only while a motion rule or its diagnostics need data. A timer expires stale fields once. */
    fun watch(enabled: Boolean, screenOn: Boolean) {
        if (!enabled) {
            if (screenOn) motion.interrupted(newSession = true)
            watcher?.cancel()
            watcher = null
            phase = MotionPhase.UNKNOWN
            source = MotionSource.NONE
            engine = "转速未知"
            return
        }
        if (watcher?.isActive == true) return
        watcher = scope.launch {
            combine(BuiltinPlugin.sceneObd, NavStateRepo.state) { _, _ -> sample() }
                .distinctUntilChanged().collectLatest { frame ->
                    while (true) {
                        val now = SystemClock.elapsedRealtime()
                        val reading = frame.read(now, System.currentTimeMillis())
                        val edge = motion.accept(reading, now)
                        phase = motion.phase
                        source = reading.source
                        engine = when (reading.rpm) {
                            null -> "转速未知"
                            0 -> "转速为零"
                            else -> "发动机运转"
                        }
                        SceneAssistant.motionChanged(edge)
                        if (reading.expires == Long.MAX_VALUE) break
                        delay((reading.expires - now).coerceAtLeast(1L))
                    }
                }
        }
    }
}
