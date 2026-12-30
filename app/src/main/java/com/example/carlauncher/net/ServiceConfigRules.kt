package com.example.carlauncher.net

import com.example.carshared.ServiceConfigWire

/** 服务接入模式：账号服务 / 自建自定义 / 仅本地。 */
enum class ServiceMode(val wire: String, val label: String) {
    OFFICIAL(ServiceConfigWire.MODE_OFFICIAL, "账号服务"),
    CUSTOM(ServiceConfigWire.MODE_CUSTOM, "自建服务"),
    OFFLINE(ServiceConfigWire.MODE_OFFLINE, "仅本地");

    companion object {
        fun fromWire(raw: String?): ServiceMode = when (ServiceConfigWire.normalizeMode(raw)) {
            ServiceConfigWire.MODE_CUSTOM -> CUSTOM
            ServiceConfigWire.MODE_OFFLINE -> OFFLINE
            else -> OFFLINE
        }
    }
}

/**
 * 持久化的服务配置。
 * custom* 字段在官方/仅本地模式下也会保留，方便用户切换模式时不丢已填的自建地址。
 */
data class ServiceSettings(
    val mode: ServiceMode = ServiceMode.OFFLINE,
    val customVoiceBase: String = "",
    val customContentBase: String = "",
    val customGeoBase: String = "",
    val customReleaseBase: String = "",
    val updatedAt: Long = 0L
)

/** 当前模式解析后的各能力根地址；空串表示该能力未启用/未配置。 */
data class ResolvedServices(
    val mode: ServiceMode = ServiceMode.OFFLINE,
    val voiceBase: String = "",
    val contentBase: String = "",
    val geoBase: String = "",
    val releaseBase: String = ""
)

/**
 * 纯逻辑规则，不依赖 Android，便于 JVM 单测覆盖。
 */
object ServiceConfigRules {


    fun resolve(settings: ServiceSettings): ResolvedServices {
        if (settings.mode != ServiceMode.CUSTOM) return ResolvedServices()
        val roots = listOf(settings.customVoiceBase, settings.customContentBase,
            settings.customGeoBase, settings.customReleaseBase)
        if (roots.all { it.isBlank() } || !ServiceConfigWire.validSelfHostedRoots(*roots.toTypedArray()))
            return ResolvedServices()
        return ResolvedServices(ServiceMode.CUSTOM,
            ServiceConfigWire.normalizeBase(settings.customVoiceBase),
            ServiceConfigWire.normalizeBase(settings.customContentBase),
            ServiceConfigWire.normalizeBase(settings.customGeoBase),
            ServiceConfigWire.normalizeBase(settings.customReleaseBase))
    }

    fun sameHttpsOrigin(base: String, target: String) = ServiceConfigWire.sameHttpsOrigin(base, target)

    fun validateDrafts(voice: String, content: String, geo: String, release: String): Boolean =
        ServiceConfigWire.validSelfHostedRoots(voice, content, geo, release)

    fun shouldShowServiceOnboarding(settings: ServiceSettings, alreadyDone: Boolean): Boolean =
        !alreadyDone && resolve(settings).mode == ServiceMode.OFFLINE

    fun effectiveVoiceToken(runtimeToken: String?): String = runtimeToken?.trim().orEmpty()
}
