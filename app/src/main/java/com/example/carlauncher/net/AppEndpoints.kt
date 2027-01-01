package com.example.carlauncher.net

import android.content.Context
import com.example.carshared.ServiceConfigWire
import java.net.URI

/**
 * 服务端接入配置与能力端点。
 *
 * 以前所有能力都从一个 `serverBase` 派生：语音、内容、地理查询、更新/工具源绑在一起，
 * 换一个部署环境只能整体改地址。现在按能力分组：
 * - voiceBase：/voice/understand、/voice/tts、/asr、/voice/ping
 * - contentBase：/car/wallpapers、/car/models
 * - geoBase：/geo
 * - releaseBase：/car/version.json、/car/channels/...、/car/tools（更新与工具源）
 *
 * 三种模式：
 * - 账号服务（official）：四项都使用构建期内置的账号服务入口（为空则全部停用），登录后统一授权
 * - 自建服务（custom）：四项各自配置，留空表示该能力停用，可共用同一登录会话
 * - 仅本地（offline）：全部云端能力停用，仅使用本地能力
 *
 * 账户通过“用户名 + 密码”或手机扫码登录，服务端每次登录签发独立设备会话令牌，
 * 经 Android Keystore 加密保存在本机（沿用 `voiceToken` 协议字段以兼容独立应用）。
 * 退出登录会撤销当前会话并清除本机令牌；不内置任何账号凭证。服务地址本身不在设置界面展示。
 */
object AppEndpoints {

    private const val SP = "car_launcher_prefs"
    private const val KEY_LEGACY_SERVER_BASE = "server_base_url"
    private const val KEY_MODE = "svc_mode"
    private const val KEY_CUSTOM_VOICE = "svc_custom_voice"
    private const val KEY_CUSTOM_CONTENT = "svc_custom_content"
    private const val KEY_CUSTOM_GEO = "svc_custom_geo"
    private const val KEY_CUSTOM_RELEASE = "svc_custom_release"
    private const val KEY_UPDATED_AT = "svc_updated_at"
    private const val KEY_ONBOARDING_DONE = "svc_onboarding_done"
    private const val KEY_UPDATE_CHANNEL = "update_channel"
    const val CHANNEL_STABLE = "stable"
    const val CHANNEL_BETA = "beta"

    @Volatile
    private var appCtx: Context? = null

    /** 在 Application.onCreate 里尽早调用一次，让没有 Context 的调用方也能读到用户配置 */
    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        // 触发一次旧版 server_base_url 到新配置的迁移
        runCatching { serviceSettings(appCtx) }
    }

    internal fun appContext(): Context? = appCtx

    /** 此发行版没有账号服务器。首次安装或从其他发行版迁移时需主动配置。 */
    fun defaultServerBase(): String = ""

    @Synchronized
    private fun ensureMigrated(ctx: Context) {
        val sp = ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)
        if (sp.getBoolean("svc_self_hosted_v1", false)) return
        sp.edit().putBoolean("svc_self_hosted_v1", true)
            .putString(KEY_MODE, ServiceMode.OFFLINE.wire)
            .remove(KEY_CUSTOM_VOICE).remove(KEY_CUSTOM_CONTENT)
            .remove(KEY_CUSTOM_GEO).remove(KEY_CUSTOM_RELEASE)
            .remove(KEY_LEGACY_SERVER_BASE).remove(KEY_ONBOARDING_DONE).apply()
    }

    fun serviceSettings(ctx: Context? = appCtx): ServiceSettings {
        val c = ctx ?: appCtx ?: return ServiceSettings()
        ensureMigrated(c)
        val sp = c.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)
        return ServiceSettings(
            mode = ServiceMode.fromWire(sp.getString(KEY_MODE, ServiceConfigWire.MODE_OFFLINE)),
            customVoiceBase = sp.getString(KEY_CUSTOM_VOICE, "").orEmpty(),
            customContentBase = sp.getString(KEY_CUSTOM_CONTENT, "").orEmpty(),
            customGeoBase = sp.getString(KEY_CUSTOM_GEO, "").orEmpty(),
            customReleaseBase = sp.getString(KEY_CUSTOM_RELEASE, "").orEmpty(),
            updatedAt = sp.getLong(KEY_UPDATED_AT, 0L)
        )
    }

    /**
     * 保存服务模式与四项自定义地址；返回 false 表示任一地址格式不合法（不写入任何字段）。
     */
    // 每次切换服务、登录、退出均废弃旧请求。令牌和密码还要与服务配置一起持久化校验。
    @Volatile var authEpoch = 0L
        private set

    fun credentialScope(ctx: Context): String {
        val r = resolvedServices(ctx)
        return listOf(r.mode.wire, r.voiceBase, r.contentBase, r.geoBase, r.releaseBase)
            .joinToString("") { "${it.length}:$it" }
    }

    @Synchronized
    fun saveServiceSettings(
        ctx: Context,
        mode: ServiceMode,
        customVoice: String,
        customContent: String,
        customGeo: String,
        customRelease: String
    ): Boolean {
        if (mode == ServiceMode.OFFICIAL) return false
        if (mode == ServiceMode.CUSTOM && listOf(customVoice, customContent, customGeo, customRelease).all { it.isBlank() }) return false
        if (!ServiceConfigRules.validateDrafts(customVoice, customContent, customGeo, customRelease)) {
            return false
        }
        val sp = ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)
        val before = credentialScope(ctx)
        val saved = sp.edit()
            .putString(KEY_MODE, mode.wire)
            .putString(KEY_CUSTOM_VOICE, ServiceConfigWire.normalizeBase(customVoice))
            .putString(KEY_CUSTOM_CONTENT, ServiceConfigWire.normalizeBase(customContent))
            .putString(KEY_CUSTOM_GEO, ServiceConfigWire.normalizeBase(customGeo))
            .putString(KEY_CUSTOM_RELEASE, ServiceConfigWire.normalizeBase(customRelease))
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .putBoolean(KEY_ONBOARDING_DONE, true)
            .commit()
        if (before != credentialScope(ctx)) {
            clearAccountToken(ctx)
            ServiceSecretStore.clearRememberedPassword(ctx)
        }
        return saved
    }

    /** 只切换模式，保留已填写的自定义地址。 */
    fun setServiceMode(ctx: Context, mode: ServiceMode): Boolean {
        val cur = serviceSettings(ctx)
        return saveServiceSettings(
            ctx,
            mode,
            cur.customVoiceBase,
            cur.customContentBase,
            cur.customGeoBase,
            cur.customReleaseBase
        )
    }

    fun resetServiceSettings(ctx: Context): Boolean =
        saveServiceSettings(ctx, ServiceMode.OFFLINE, "", "", "", "")

    fun resolvedServices(ctx: Context? = appCtx): ResolvedServices =
        ServiceConfigRules.resolve(serviceSettings(ctx))

    fun serviceMode(ctx: Context? = appCtx): ServiceMode = resolvedServices(ctx).mode

    // ---------------------------------------------------------------- 首次启动服务向导

    /** 用户是否已处理过服务接入向导（配置、仅本地或主动关闭都会标记） */
    fun serviceOnboardingDone(ctx: Context): Boolean {
        val sp = ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)
        return sp.getBoolean(KEY_ONBOARDING_DONE, false)
    }

    fun markServiceOnboardingDone(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ONBOARDING_DONE, true).apply()
    }

    fun shouldShowServiceOnboarding(ctx: Context): Boolean =
        ServiceConfigRules.shouldShowServiceOnboarding(
            serviceSettings(ctx),
            serviceOnboardingDone(ctx)
        )

    // ---------------------------------------------------------------- 各能力根地址

    fun voiceBase(ctx: Context? = appCtx): String = resolvedServices(ctx).voiceBase
    fun contentBase(ctx: Context? = appCtx): String = resolvedServices(ctx).contentBase
    fun geoBase(ctx: Context? = appCtx): String {
        val root = resolvedServices(ctx).geoBase
        return if (root.isBlank()) "" else "$root/geo"
    }

    fun releaseBase(ctx: Context? = appCtx): String = ServiceConfigRules.releaseRoot(resolvedServices(ctx))

    /** 桌面更新与工具安装的 /car 根；未配置更新源时为空串 */
    fun carBase(ctx: Context? = appCtx): String {
        val root = releaseBase(ctx)
        return if (root.isBlank()) "" else "$root/car"
    }

    fun updateEnabled(ctx: Context? = appCtx): Boolean = carBase(ctx).isNotBlank()

    fun toolsBase(ctx: Context? = appCtx): String = ServiceConfigRules.toolsBase(resolvedServices(ctx))

    @Synchronized
    fun toolToken(ctx: Context, target: String): String {
        if (!ServiceConfigRules.toolTokenAllowed(toolsBase(ctx), target)) return ""
        return accountToken(ctx)
    }

    fun wallpapersBase(ctx: Context? = appCtx): String {
        val root = contentBase(ctx)
        return if (root.isBlank()) "" else "$root/car/wallpapers"
    }

    fun modelsBase(ctx: Context? = appCtx): String {
        val root = contentBase(ctx)
        return if (root.isBlank()) "" else "$root/car/models"
    }

    /**
     * 兼容旧调用方的单一地址：按 语音 → 内容 → 地理 → 发布源 的顺序取第一个启用的根地址。
     * 新代码应直接使用上面的分组方法。
     */
    fun legacyServerBase(ctx: Context? = appCtx): String {
        val r = resolvedServices(ctx)
        return listOf(r.voiceBase, r.contentBase, r.geoBase, r.releaseBase).firstOrNull { it.isNotBlank() }.orEmpty()
    }

    @Deprecated("按能力使用 voiceBase/contentBase/geoBase/releaseBase")
    fun serverBase(ctx: Context? = appCtx): String = legacyServerBase(ctx)

    // ---------------------------------------------------------------- 登录会话令牌（兼容 voiceToken 命名）

    /** 只返回本机登录成功后加密保存的设备会话令牌；不存在任何构建期内置凭证。 */
    fun voiceApiToken(ctx: Context? = appCtx): String {
        val c = ctx ?: appCtx ?: return ""
        return ServiceSecretStore.readToken(c)
    }

    /** 统一账号令牌：语音、内容资源、地理查询、更新与工具都携带同一个凭证。 */
    fun accountToken(ctx: Context? = appCtx): String = voiceApiToken(ctx)

    fun hasRuntimeVoiceToken(ctx: Context? = appCtx): Boolean {
        val c = ctx ?: appCtx ?: return false
        return ServiceSecretStore.hasStoredToken(c)
    }

    fun hasRuntimeAccountToken(ctx: Context? = appCtx): Boolean = hasRuntimeVoiceToken(ctx)

    /** 当前是否持有可用于云端服务的账号令牌（仅本地模式不算）。 */
    fun hasAccountCredential(ctx: Context? = appCtx): Boolean {
        val c = ctx ?: appCtx ?: return false
        if (serviceMode(c) == ServiceMode.OFFLINE) return false
        return accountToken(c).isNotBlank()
    }

    @Synchronized
    fun setVoiceApiToken(ctx: Context, raw: String): Boolean {
        authEpoch++
        return ServiceSecretStore.saveToken(ctx, raw)
    }

    @Synchronized
    fun completeLogin(ctx: Context, epoch: Long, base: String, token: String): Boolean {
        if (epoch != authEpoch || base.trimEnd('/') != AccountClient.loginBase(ctx).trimEnd('/')) return false
        if (base.isBlank() || serviceMode(ctx) != ServiceMode.CUSTOM) return false
        return setAccountToken(ctx, token)
    }

    @Synchronized
    fun releaseToken(ctx: Context, target: String): String {
        if (!ServiceConfigRules.sameHttpsOrigin(releaseBase(ctx), target)) return ""
        return accountToken(ctx)
    }

    fun setAccountToken(ctx: Context, raw: String): Boolean = setVoiceApiToken(ctx, raw)

    @Synchronized
    fun clearVoiceApiToken(ctx: Context) {
        authEpoch++
        ServiceSecretStore.clearToken(ctx)
    }

    fun clearAccountToken(ctx: Context) = clearVoiceApiToken(ctx)

    /** 提供给同签名生态（语音/壁纸）的共享配置快照 */
    @Synchronized
    fun wireSnapshot(ctx: Context? = appCtx): ServiceConfigWire.Resolved {
        val c = ctx ?: appCtx
        val s = serviceSettings(c)
        val r = resolvedServices(c)
        return ServiceConfigWire.Resolved(
            version = ServiceConfigWire.VERSION,
            mode = r.mode.wire,
            voiceBase = r.voiceBase,
            contentBase = r.contentBase,
            geoBase = r.geoBase,
            releaseBase = ServiceConfigRules.releaseRoot(r),
            voiceToken = if (r.mode == ServiceMode.CUSTOM) voiceApiToken(c) else "",
            updatedAt = s.updatedAt
        )
    }

    // ---------------------------------------------------------------- 更新通道与 URL 解析

    /** 更新通道：stable 用传统 /car/version.json；beta 等通道用 /car/channels/<name>/version.json */
    fun updateChannel(ctx: Context? = appCtx): String {
        val c = ctx ?: appCtx
        val saved = c?.getSharedPreferences(SP, Context.MODE_PRIVATE)
            ?.getString(KEY_UPDATE_CHANNEL, null)
            ?.trim()
            ?.lowercase()
            .orEmpty()
        return if (saved.matches(Regex("^[a-z0-9_-]{1,24}$"))) saved else CHANNEL_STABLE
    }

    fun setUpdateChannel(ctx: Context, channel: String) {
        val ch = channel.trim().lowercase()
        val p = ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)
        if (ch == CHANNEL_STABLE || !ch.matches(Regex("^[a-z0-9_-]{1,24}$"))) {
            p.edit().remove(KEY_UPDATE_CHANNEL).apply()
        } else {
            p.edit().putString(KEY_UPDATE_CHANNEL, ch).apply()
        }
    }

    fun updateManifestUrl(ctx: Context? = appCtx): String {
        val car = carBase(ctx)
        if (car.isBlank()) return ""
        val ch = updateChannel(ctx)
        return if (ch == CHANNEL_STABLE) "$car/version.json"
        else "$car/channels/$ch/version.json"
    }

    /**
     * 把清单里的相对/绝对地址补全到当前发布源，避免切换服务端后仍去旧 IP 下载。
     * - 相对路径拼到 [base] 后
     * - 以 / 开头的路径拼到 [base] 所在 origin
     * - 清单里的绝对 http 地址若与 [base] 同主机，则跟随当前发布源协议升级
     */
    fun resolve(base: String, rawUrl: String): String {
        val url = rawUrl.trim()
        if (base.isBlank()) return ""
        val b = runCatching { URI(base) }.getOrNull() ?: return url
        val origin = if (b.rawAuthority != null && b.scheme != null) "${b.scheme}://${b.rawAuthority}" else base
        if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
            val u = runCatching { URI(url) }.getOrNull()
            if (u?.host != null && b.host != null && u.host.equals(b.host, ignoreCase = true) &&
                !u.scheme.equals(b.scheme, true)
            ) {
                return "$origin${u.rawPath ?: ""}" + (u.rawQuery?.let { "?$it" } ?: "")
            }
            return url
        }
        if (url.isBlank()) return base
        if (url.startsWith("/")) return "$origin$url"
        return "$base/$url"
    }

    fun normalize(raw: String): String = ServiceConfigWire.normalizeBase(raw)
}
