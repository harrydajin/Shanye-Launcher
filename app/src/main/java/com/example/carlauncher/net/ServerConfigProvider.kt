package com.example.carlauncher.net

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.compose.ui.graphics.toArgb
import com.example.carlauncher.theme.currentNight
import com.example.carlauncher.theme.currentTokens
import com.example.carshared.ServiceConfigWire

/**
 * 只读共享服务配置给同套生态里的独立 APK（壁纸、语音等）。
 *
 * - `content://.../server_base`：兼容旧版的单一服务地址；返回当前启用的首个根地址
 * - `content://.../config`：按能力分组的 JSON（模式、voiceBase/contentBase/geoBase/releaseBase、
 *   语音令牌、updatedAt），由 [ServiceConfigWire] 编解码
 * - `content://.../theme`：桌面当前主题状态（night / accent / on_accent），供语音等独立 APK
 *   的「跟随桌面」配色同步日夜与强调色
 *
 * 该 Provider 在 Manifest 里由同签名权限 `com.example.carlauncher.permission.ECOSYSTEM_IPC`
 * 保护，只有同套生态 APK 能读取；语音和壁纸通过它自动跟随桌面设置，无需重新编译。
 */
class ServerConfigProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        context?.let { AppEndpoints.init(it) }
        return true
    }

    /** Optional wallpaper widget. No artwork, lyrics, package name, account or network fields. */
    override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle? {
        if (method == "voice_wake_on_boot") {
            val ctx = context ?: return null
            if (callingPackage != "com.shanoye.voice" ||
                ctx.packageManager.checkSignatures(android.os.Process.myUid(), android.os.Binder.getCallingUid()) !=
                android.content.pm.PackageManager.SIGNATURE_MATCH) throw SecurityException("仅允许同签名语音访问")
            return android.os.Bundle().apply {
                putBoolean("enabled", com.example.carlauncher.data.Prefs.voiceAutoStart(ctx) &&
                    com.example.carlauncher.util.DeviceProfile.isDefaultHome(ctx))
            }
        }
        if (method != "wallpaper_media_v1") return super.call(method,arg,extras)
        val ctx = context ?: return null
        if (callingPackage != "com.example.carwallpaper" ||
            ctx.packageManager.checkSignatures(android.os.Process.myUid(),android.os.Binder.getCallingUid()) !=
            android.content.pm.PackageManager.SIGNATURE_MATCH) throw SecurityException("仅允许同签名壁纸访问")
        val state = com.example.carlauncher.data.MediaRepo.state.value
        if (!state.available || state.denied || !state.isPlaying || state.title.isBlank()) return null
        fun clean(text: String) = text.take(128).filterNot { it.isISOControl() }.trim()
        return android.os.Bundle().apply {
            putString("title",clean(state.title))
            putString("artist",clean(state.artist))
            putLong("position",state.positionMs)
            putLong("duration",state.durationMs)
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val ctx = context
        if (ctx == null || ctx.packageManager.checkSignatures(android.os.Process.myUid(), android.os.Binder.getCallingUid())
            != android.content.pm.PackageManager.SIGNATURE_MATCH) throw SecurityException("仅允许同签名应用读取")
        AppEndpoints.init(ctx)
        val wantsConfig = uri.lastPathSegment == PATH_CONFIG
        val wantsTheme = uri.lastPathSegment == PATH_THEME
        val cols = projection?.takeIf { it.isNotEmpty() } ?: when {
            wantsTheme -> arrayOf(COL_NIGHT, COL_ACCENT, COL_ON_ACCENT)
            else -> arrayOf(COL_VALUE)
        }
        val snapshot = if (wantsConfig) AppEndpoints.wireSnapshot(ctx) else null
        val configJson = if (wantsConfig && snapshot != null) ServiceConfigWire.encode(snapshot) else null
        val themeNight = if (wantsTheme && ctx != null) currentNight(ctx) else null
        val themeTokens = if (wantsTheme && ctx != null) runCatching { currentTokens(ctx) }.getOrNull() else null
        val accent = themeTokens?.let { it.accent.toArgb().toLong() and 0xFFFFFFFFL }?.toString()
        val onAccent = themeTokens?.let { it.onAccent.toArgb().toLong() and 0xFFFFFFFFL }?.toString()
        val version = runCatching {
            ctx?.packageManager?.getPackageInfo(ctx.packageName, 0)?.versionName
        }.getOrNull().orEmpty()
        val values = cols.map { col ->
            when (col) {
                COL_CONFIG -> configJson
                COL_MODE -> snapshot?.mode
                COL_VOICE_BASE -> snapshot?.voiceBase
                COL_CONTENT_BASE -> snapshot?.contentBase
                COL_GEO_BASE -> snapshot?.geoBase
                COL_RELEASE_BASE -> snapshot?.releaseBase
                COL_VOICE_TOKEN -> snapshot?.voiceToken
                COL_UPDATED_AT -> snapshot?.updatedAt?.toString()
                COL_NIGHT -> themeNight?.let { if (it) "1" else "0" }
                COL_ACCENT -> accent
                COL_ON_ACCENT -> onAccent
                COL_VALUE -> when {
                    wantsConfig -> configJson
                    wantsTheme -> if (themeNight == null) null else if (themeNight) "night" else "day"
                    else -> AppEndpoints.legacyServerBase(ctx)
                }
                COL_SERVER_BASE -> AppEndpoints.legacyServerBase(ctx)
                COL_VERSION -> version
                else -> null
            }
        }.toTypedArray()
        return MatrixCursor(cols).apply { addRow(values) }
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.${context?.packageName}.serverconfig"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        const val AUTHORITY = "com.example.carlauncher.serverconfig"
        const val PATH = "server_base"
        const val PATH_CONFIG = "config"
        const val PATH_THEME = "theme"
        const val COL_VALUE = "value"
        const val COL_CONFIG = "config"
        const val COL_SERVER_BASE = "server_base"
        const val COL_MODE = "mode"
        const val COL_VOICE_BASE = "voice_base"
        const val COL_CONTENT_BASE = "content_base"
        const val COL_GEO_BASE = "geo_base"
        const val COL_RELEASE_BASE = "release_base"
        const val COL_VOICE_TOKEN = "voice_token"
        const val COL_UPDATED_AT = "updated_at"
        const val COL_NIGHT = "night"
        const val COL_ACCENT = "accent"
        const val COL_ON_ACCENT = "on_accent"
        const val COL_VERSION = "version"
    }
}
