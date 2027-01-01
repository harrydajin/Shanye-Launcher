package com.shanoye.uikit

/** Use the clock that produced the sample. Road names and unrelated OBD fields cannot renew it. */
object DrivingSamples {
    const val SPEED_MS = 3_000L
    const val ROAD_MS = 6_000L
    fun fresh(at: Long, now: Long, lifetime: Long): Boolean =
        at > 0L && now >= at && now - at < lifetime
}
