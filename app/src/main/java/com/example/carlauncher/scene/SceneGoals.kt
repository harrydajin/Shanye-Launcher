package com.example.carlauncher.scene

/** Shortcuts are views of the real rules. Never maintain a separate "on" bit for a preset. */
internal enum class GoalState { OFF, ON, CUSTOM }

internal enum class SceneGoal(
    val title: String, val detail: String, val voice: String, val event: SceneEvent?, val action: SceneAction?
) {
    WAKE("亮屏接着听", "息屏前在播放，亮屏后才续播", "亮屏续播", SceneEvent.WAKE, SceneAction.RESTORE),
    NAV_MUSIC("导航时暂停音乐", "导航结束后，按原状态续播", "导航暂停音乐", SceneEvent.NAV_START, SceneAction.PAUSE),
    LYRICS("导航时隐藏歌词", "结束后恢复灵动岛的歌词设置", "导航隐藏歌词", SceneEvent.NAV_START, SceneAction.LYRICS_OFF),
    PHONE("手机断开就暂停", "蓝牙断开 3 秒后暂停音乐", "断连暂停", SceneEvent.DISCONNECT, SceneAction.PAUSE),
    NIGHT("晚上不自动播歌", "18:00 至次日 06:00 不自动续播", "夜间不续播", null, null),
    DRIVE("起步收起灵动岛", "车速达到 5 km/h 持续 3 秒后收起", "起步收岛", SceneEvent.DEPART, SceneAction.COLLAPSE);

    val isNav get() = event == SceneEvent.NAV_START

    /** The only shared preset is a pair of reversible navigation actions. */
    fun state(base: SceneRule, variants: List<SceneRule>): GoalState {
        val trigger = requireNotNull(event)
        if (variants.isNotEmpty() || base.delaySeconds != 0 || base.requirePhone ||
            base.outsideNavigation || base.time != SceneTime.ALL) return GoalState.CUSTOM
        if (!base.enabled && (base.actions.isEmpty() || base.actions == trigger.suggested)) return GoalState.OFF
        if (isNav) {
            if (!base.restoreTrip || base.actions.any { it != SceneAction.PAUSE && it != SceneAction.LYRICS_OFF })
                return GoalState.CUSTOM
            if (!base.enabled && base.actions != setOf(action)) return GoalState.CUSTOM
        } else if (base.actions != setOf(action)) return GoalState.CUSTOM
        return if (base.enabled && action in base.actions) GoalState.ON else GoalState.OFF
    }

    fun change(base: SceneRule, variants: List<SceneRule>, enable: Boolean): SceneRule? {
        val state = state(base, variants)
        if (state == GoalState.CUSTOM || (state == GoalState.ON) == enable) return null
        val control = requireNotNull(action)
        val active = if (base.enabled) base.actions else emptySet()
        val actions = if (enable) active + control else active - control
        return SceneRule(actions.isNotEmpty(), actions.ifEmpty { requireNotNull(event).suggested }, restoreTrip = isNav)
    }
}
