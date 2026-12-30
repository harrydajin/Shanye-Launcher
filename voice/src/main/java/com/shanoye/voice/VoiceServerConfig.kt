package com.shanoye.voice

import android.content.Context
import android.net.Uri
import com.example.carshared.ServiceConfigWire

/** 唯一配置源是同签名桌面。未安装、退出登录或配置不可用时不回落到任何远端。 */
object VoiceServerConfig {
    private const val PROVIDER = "content://com.example.carlauncher.serverconfig/config"

    private fun sharedConfig(ctx: Context?): ServiceConfigWire.Resolved? = runCatching {
        if (ctx == null || !com.example.carshared.ServiceHost.trusted(ctx)) return@runCatching null
        ctx.contentResolver.query(Uri.parse(PROVIDER), arrayOf("config"), null, null, null)?.use {
            if (it.moveToFirst()) ServiceConfigWire.selfHosted(ServiceConfigWire.parse(it.getString(0))) else null
        }
    }.getOrNull()

    fun loginBlockedMessage(ctx: Context?): String? {
        val config = sharedConfig(ctx)
        if (config == null || config.voiceToken.isBlank()) return ServiceConfigWire.LOGIN_OR_SELF_HOSTED
        return null
    }

    fun serverBase(ctx: Context?) = sharedConfig(ctx)?.takeIf { it.voiceToken.isNotBlank() }?.voiceBase.orEmpty()
    fun contentBase(ctx: Context?) = sharedConfig(ctx)?.takeIf { it.voiceToken.isNotBlank() }?.contentBase.orEmpty()

    fun modelUrl(ctx: Context?, zipName: String = "vosk-model-small-cn-0.22.zip"): String {
        val base = contentBase(ctx)
        return if (base.isBlank()) "" else "$base/car/models/$zipName"
    }

    fun asrUrl(ctx: Context?): String {
        val base = serverBase(ctx)
        return if (base.startsWith("https://")) "wss://" + base.removePrefix("https://") + "/asr" else ""
    }

    fun tokenFor(ctx: Context?, url: String, content: Boolean = false) =
        ServiceConfigWire.tokenFor(sharedConfig(ctx), url, content)
}
