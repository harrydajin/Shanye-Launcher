package com.example.carshared

import org.json.JSONObject
import java.net.URI

/**
 * 桌面与独立模块（语音、壁纸等）之间共享的服务配置协议。
 *
 * 桌面通过同签名 ContentProvider（`content://com.example.carlauncher.serverconfig/config`）
 * 返回如下 JSON，语音和壁纸不再只依赖一个全局 serverBase，而是按能力读取自己的根地址：
 *
 * ```json
 * {
 *   "version": 1,
 *   "mode": "official",              // official / custom / offline
 *   "voiceBase": "https://...",      // 留空表示该能力停用
 *   "contentBase": "https://...",    // 壁纸云库、离线语音模型等静态内容
 *   "geoBase": "https://...",        // 地理查询
 *   "releaseBase": "https://...",    // 桌面更新、工具安装清单
 *   "voiceToken": "",                // 仅供同签名生态读取；空表示未配置
 *   "updatedAt": 0
 * }
 * ```
 *
 * 该文件只做纯 Kotlin/org.json 的编解码与地址规范化，方便 App、语音、壁纸复用，
 * 也方便 JVM 单元测试直接覆盖。
 */
object ServiceConfigWire {

    const val VERSION = 1
    const val MODE_OFFICIAL = "official"
    const val MODE_CUSTOM = "custom"
    const val MODE_OFFLINE = "offline"

    const val KEY_VERSION = "version"
    const val KEY_MODE = "mode"
    const val KEY_VOICE_BASE = "voiceBase"
    const val KEY_CONTENT_BASE = "contentBase"
    const val KEY_GEO_BASE = "geoBase"
    const val KEY_RELEASE_BASE = "releaseBase"
    const val KEY_VOICE_TOKEN = "voiceToken"
    const val KEY_UPDATED_AT = "updatedAt"

    const val SETUP_REQUIRED = "请先在桌面「设置 → 云端服务」填写服务地址"
    const val LOGIN_OR_SELF_HOSTED = "服务器要求登录，请前往桌面「设置 → 云端服务」"
    const val ACCESS_DENIED = "服务器拒绝访问，请检查服务权限"
    fun rejection(code: Int) = if (code == 401) LOGIN_OR_SELF_HOSTED else ACCESS_DENIED

    data class Resolved(
        val version: Int = VERSION,
        val mode: String = MODE_OFFICIAL,
        val voiceBase: String = "",
        val contentBase: String = "",
        val geoBase: String = "",
        val releaseBase: String = "",
        val voiceToken: String = "",
        val updatedAt: Long = 0L
    )

    fun encode(config: Resolved): String = JSONObject().apply {
        put(KEY_VERSION, VERSION)
        put(KEY_MODE, normalizeMode(config.mode))
        put(KEY_VOICE_BASE, normalizeBase(config.voiceBase))
        put(KEY_CONTENT_BASE, normalizeBase(config.contentBase))
        put(KEY_GEO_BASE, normalizeBase(config.geoBase))
        put(KEY_RELEASE_BASE, normalizeBase(config.releaseBase))
        put(KEY_VOICE_TOKEN, config.voiceToken.trim())
        put(KEY_UPDATED_AT, config.updatedAt)
    }.toString()

    /**
     * 解析桌面共享配置。返回 null 表示内容不可识别（调用方应按“共享配置不可用”回退到
     * 构建默认值，而不是把它当成“全部能力已关闭”）。
     */
    fun parse(raw: String?): Resolved? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val version = obj.optInt(KEY_VERSION, 0)
        if (version !in 1..VERSION) return null
        val mode = normalizeMode(obj.optString(KEY_MODE, MODE_OFFICIAL))
        return Resolved(
            version = version,
            mode = mode,
            voiceBase = normalizeBase(obj.optString(KEY_VOICE_BASE, "")),
            contentBase = normalizeBase(obj.optString(KEY_CONTENT_BASE, "")),
            geoBase = normalizeBase(obj.optString(KEY_GEO_BASE, "")),
            releaseBase = normalizeBase(obj.optString(KEY_RELEASE_BASE, "")),
            voiceToken = obj.optString(KEY_VOICE_TOKEN, "").trim(),
            updatedAt = obj.optLong(KEY_UPDATED_AT, 0L)
        )
    }

    fun normalizeMode(raw: String?): String = when (raw?.trim()?.lowercase()) {
        MODE_CUSTOM -> MODE_CUSTOM
        MODE_OFFLINE -> MODE_OFFLINE
        else -> MODE_OFFICIAL
    }

    /**
     * 把用户输入或配置值规范化为 `http(s)://host[:port][/path]`。
     * - 空串返回空串（表示该能力停用）
     * - 缺少协议时沿用旧版习惯补 `http://`，便于兼容局域网地址
     * - 不允许用户信息、查询串、片段和 `..` 路径
     * - 无法规范化时返回空串
     */
    fun normalizeBase(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else if (trimmed.contains("://")) {
            // 自带其他协议（ftp://、ws:// 等）时不猜测补全，直接判为无效
            return ""
        } else {
            "http://$trimmed"
        }
        if (withScheme.any { it.isWhitespace() }) return ""
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return ""
        val scheme = uri.scheme?.lowercase() ?: return ""
        if (scheme != "http" && scheme != "https") return ""
        val host = uri.host
        if (host.isNullOrBlank()) return ""
        if (uri.rawUserInfo != null) return ""
        if (uri.rawQuery != null || uri.rawFragment != null) return ""
        val path = uri.rawPath.orEmpty().trimEnd('/')
        if (path.contains("..")) return ""
        val authority = uri.rawAuthority?.trimEnd('/') ?: return ""
        if (authority.isBlank()) return ""
        return "$scheme://$authority$path"
    }

    /** 只做“是否是一个有效服务根地址”的判断；空串视为合法（停用）。 */
    fun isValidBaseOrBlank(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return true
        return normalizeBase(trimmed).isNotBlank()
    }

    fun sameHttpsOrigin(base: String, target: String): Boolean = runCatching {
        val a = URI(base)
        val b = URI(target)
        fun port(u: URI) = if (u.port == -1) 443 else u.port
        a.scheme.equals("https", true) && b.scheme.equals("https", true) &&
            a.host != null && a.host.equals(b.host, true) && port(a) == port(b) &&
            a.rawUserInfo == null && b.rawUserInfo == null
    }.getOrDefault(false)

    /** 只向配置快照中的相应 HTTPS 服务发出会话令牌。语音的 WSS 按同一 HTTPS 端口检查。 */
    fun tokenFor(config: Resolved?, target: String, content: Boolean = false): String {
        if (config == null || config.mode == MODE_OFFLINE) return ""
        val base = if (content) config.contentBase else config.voiceBase
        val url = if (!content && target.startsWith("wss://", true)) "https://" + target.drop(6) else target
        return if (sameHttpsOrigin(base, url)) config.voiceToken.trim() else ""
    }

    fun sameHost(a: String, b: String): Boolean = runCatching {
        val ua = URI(normalizeBase(a))
        val ub = URI(normalizeBase(b))
        ua.host != null && ub.host != null && ua.host.equals(ub.host, ignoreCase = true)
    }.getOrDefault(false)

    /**
     * 云端能力是否因未登录而被拦截：
     * - offline：停用全部云端能力，提示登录或改用自建服务
     * - official 且没有账号令牌：提示登录或改用自建服务
     * - custom：属于用户自己的服务，不拦截，由服务端决定是否要求令牌
     */
    fun loginBlockedMessage(config: Resolved?): String? {
        if (config == null || config.mode == MODE_OFFLINE) return SETUP_REQUIRED
        if (config.mode == MODE_OFFICIAL && config.voiceToken.isBlank()) return LOGIN_OR_SELF_HOSTED
        return null
    }

    /** 一个登录会话只属于一个 HTTPS 来源。允许同一来源下的独立路径，空项代表关闭。 */
    fun validSelfHostedRoots(vararg roots: String): Boolean {
        val values = roots.map { it.trim() }.filter { it.isNotEmpty() }
        val first = values.firstOrNull() ?: return true
        return values.all { raw ->
            val normalized = normalizeBase(raw)
            val uri = runCatching { URI(normalized) }.getOrNull() ?: return@all false
            normalized.startsWith("https://") && sameHttpsOrigin(first, normalized) &&
                (uri.port == -1 || uri.port in 1..65535) &&
                !uri.rawAuthority.endsWith(":") && '%' !in uri.rawPath
        }
    }

    /** 仅信任用户明确配置的自建地址，拒绝仅本地、旧内置服务及部分损坏的快照。 */
    fun selfHosted(config: Resolved?): Resolved? {
        if (config?.mode != MODE_CUSTOM) return null
        val roots = arrayOf(config.voiceBase, config.contentBase, config.geoBase, config.releaseBase)
        return config.takeIf { roots.any { it.isNotBlank() } && validSelfHostedRoots(*roots) }
    }
}
