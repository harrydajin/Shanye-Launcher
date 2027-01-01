package com.example.carlauncher.scene

/** 只对助手确实调低、至今仍在原档位的音量负责。 */
internal data class TripVolume(val from: Int, val to: Int, val max: Int, val car: Boolean) {
    enum class Action { RESTORE, WAIT, DROP }

    fun decision(index: Int?, limit: Int?, blocked: Boolean, elapsedMs: Long): Action = when {
        elapsedMs !in 0L..120_000L -> Action.DROP
        index != null && index != to || limit != null && limit != max -> Action.DROP
        blocked || index == null || limit == null -> Action.WAIT
        else -> Action.RESTORE
    }
}
