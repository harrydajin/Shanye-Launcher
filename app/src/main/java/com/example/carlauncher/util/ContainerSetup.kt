package com.example.carlauncher.util

/** 基础能力与可选兼容补丁分开判断。模块存在不表示当前系统已加载。 */
internal object ContainerSetup {
    const val PATCH_MIN_SDK = 29

    enum class Step { CHECK, LAYOUT, AUTHORIZE, ENABLE, READY }
    enum class Patch { CHECK, UNSUPPORTED, UNNECESSARY, AUTHORIZE, ENABLE, CONFLICT,
        DISABLED, INSTALL, ACTIVATE, VERIFY, READY }

    data class Status(
        val sdk: Int,
        val layout: Boolean,
        val enabled: Boolean,
        val capability: String = ContainerProbe.STATE_UNKNOWN,
        val granted: Boolean = false,
        val module: Int = PaneInject.NO_MODULE,
        val switch: Boolean = true
    ) {
        val standard get() = capability == ContainerProbe.STATE_STANDARD
        val step get() = when {
            !layout -> Step.LAYOUT
            capability == ContainerProbe.STATE_UNKNOWN -> Step.CHECK
            !standard && !granted -> Step.AUTHORIZE
            !enabled -> Step.ENABLE
            else -> Step.READY
        }

        val patch get() = when {
            sdk < PATCH_MIN_SDK -> Patch.UNSUPPORTED
            capability == ContainerProbe.STATE_UNKNOWN -> Patch.CHECK
            standard -> Patch.UNNECESSARY
            !layout -> Patch.ENABLE
            !granted -> Patch.AUTHORIZE
            !enabled -> Patch.ENABLE
            module == PaneInject.CONFLICT -> Patch.CONFLICT
            module == PaneInject.DISABLED -> Patch.DISABLED
            module == PaneInject.NO_MODULE -> Patch.INSTALL
            !switch -> Patch.ACTIVATE
            module == PaneInject.READY -> Patch.READY
            else -> Patch.VERIFY
        }
    }
}
