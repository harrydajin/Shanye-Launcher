package com.example.carlauncher.scene

import com.shanoye.uikit.DrivingSamples

/** Only real measurements carry a timestamp. Map frames use wall time, OBD uses elapsed time. */
internal data class SceneSample(
    val speed: Float? = null, val speedAt: Long = 0, val rpm: Int? = null, val rpmAt: Long = 0,
    val mapSpeed: Int = -1, val mapAt: Long = 0, val navigating: Boolean = false, val demo: Boolean = false
) {
    fun read(now: Long, wall: Long): MotionReading {
        val car = speed?.takeIf { it in 0f..300f && DrivingSamples.fresh(speedAt, now, DrivingSamples.SPEED_MS) }
        val map = mapSpeed.takeIf { !demo && it in 0..300 && DrivingSamples.fresh(mapAt, wall, DrivingSamples.SPEED_MS) }
        val engine = rpm?.takeIf { it in 0..15000 && DrivingSamples.fresh(rpmAt, now, RPM_MS) }
        val expires = minOf(
            if (car != null) speedAt + DrivingSamples.SPEED_MS else Long.MAX_VALUE,
            if (map != null) now + (mapAt - wall) + DrivingSamples.SPEED_MS else Long.MAX_VALUE,
            if (engine != null) rpmAt + RPM_MS else Long.MAX_VALUE
        )
        val source = when {
            car != null -> MotionSource.OBD
            map != null -> MotionSource.MAP
            else -> MotionSource.NONE
        }
        return MotionReading(source, car ?: map?.toFloat(), engine, if (car != null) speedAt else now - (wall - mapAt),
            rpmAt, expires, !demo && !navigating && car == 0f && engine == 0 && (map == null || map < 5))
    }
    companion object { const val RPM_MS = 6000L }
}

internal enum class MotionSource(val label: String) { NONE("无有效车速"), OBD("车况桥"), MAP("高德") }
internal data class MotionReading(val source: MotionSource, val speed: Float?, val rpm: Int?,
    val at: Long, val rpmAt: Long, val expires: Long, val stopped: Boolean)
internal enum class MotionPhase(val label: String) {
    UNKNOWN("状态未知"), STILL("静止"), STARTING("确认起步中"), MOVING("行驶中"), WAITING("短暂停留"),
    ENDING("持续静止中"), ENDED("行驶后长停")
}

/** Losing telemetry never proves parking. A stopped car alone is insufficient, even after a long wait. */
internal class SceneMotion {
    var phase = MotionPhase.UNKNOWN
        private set
    private var underway = false
    private var last: MotionReading? = null
    private var since: Long? = null
    /** A brief display blank is not a new trip. Never count suspended time toward any threshold. */
    fun interrupted(newSession: Boolean) {
        if (newSession) underway = false
        phase = MotionPhase.UNKNOWN
        last = null
        since = null
    }
    fun accept(sample: MotionReading, now: Long): SceneEvent? {
        val prev = last
        last = sample
        val continuous = prev != null && sample.source == prev.source && sample.at >= prev.at &&
            sample.at - prev.at < DrivingSamples.SPEED_MS && now - prev.at in 0L until DrivingSamples.SPEED_MS
        if (!continuous) since = null
        if (sample.speed == null) {
            phase = MotionPhase.UNKNOWN
            since = null
        } else if (underway && sample.stopped) {
            if (prev?.stopped != true || sample.rpmAt < prev.rpmAt || sample.rpmAt - prev.rpmAt >= SceneSample.RPM_MS ||
                now - prev.rpmAt >= SceneSample.RPM_MS) since = null
            // Both timestamps have to progress. Replaying one packet cannot finish a trip.
            val at = minOf(sample.at, sample.rpmAt)
            val start = since ?: maxOf(sample.at, sample.rpmAt).also { since = it }
            phase = MotionPhase.ENDING
            if (at - start >= 90_000) {
                phase = MotionPhase.ENDED
                underway = false
                since = null
                return SceneEvent.TRIP_END
            }
        } else if (!underway && sample.speed >= 5f) {
            val start = since ?: sample.at.also { since = it }
            phase = MotionPhase.STARTING
            if (sample.at - start >= 3000) {
                phase = MotionPhase.MOVING
                underway = true
                since = null
                return SceneEvent.DEPART
            }
        } else {
            since = null
            phase = when {
                underway && sample.speed > 0 -> MotionPhase.MOVING
                underway -> MotionPhase.WAITING
                sample.stopped && phase == MotionPhase.ENDED -> MotionPhase.ENDED
                sample.speed > 0 -> MotionPhase.STARTING
                else -> MotionPhase.STILL
            }
        }
        return null
    }
}
