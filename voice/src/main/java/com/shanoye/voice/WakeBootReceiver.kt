package com.shanoye.voice

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.util.Log

/** Android 8–10 only. The visible launcher retains the normal foreground path on newer versions. */
class WakeBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) requestWake(context, "boot")
    }
}

private fun BroadcastReceiver.requestWake(context: Context, origin: String) {
    if (Build.VERSION.SDK_INT > 29 || WakeService.isAlive()) return
    val app = context.applicationContext
    val pending = goAsync()
    Thread({
        try {
            ensureWake(app, origin)
        } catch (failure: Exception) {
            Log.w("WakeBoot", "等待桌面正常启动语音服务 ${failure.javaClass.simpleName}")
        } finally {
            pending.finish()
        }
    }, "voice-boot").start()
}

internal fun ensureWake(app: Context, origin: String) {
    if (Build.VERSION.SDK_INT > 29 || WakeService.isAlive()) return
    if (app.packageManager.checkSignatures(app.packageName, "com.example.carlauncher") !=
        PackageManager.SIGNATURE_MATCH) return
    val settings = app.contentResolver.call(Uri.parse("content://com.example.carlauncher.serverconfig"),
        "voice_wake_on_boot", null, null)
    if (!VoiceBootPolicy.allow(Build.VERSION.SDK_INT, settings?.getBoolean("enabled") == true,
            app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            app.getSystemService(PowerManager::class.java)?.isInteractive == true, WakeService.isAlive())) return
    app.startForegroundService(Intent(app, WakeService::class.java).setAction(VoiceBridge.ACTION_SCREEN_ON))
    Log.i("WakeBoot", "唤醒服务已请求 source=$origin")
}

internal object VoiceBootPolicy {
    enum class Entry { AUTO, REQUEST_MIC, START, ALREADY_STARTED }

    fun entry(manual: Boolean, permission: Boolean, active: Boolean) = when {
        !manual -> Entry.AUTO
        !permission -> Entry.REQUEST_MIC
        active -> Entry.ALREADY_STARTED
        else -> Entry.START
    }

    fun allow(sdk: Int, enabled: Boolean, permission: Boolean, interactive: Boolean, running: Boolean) =
        sdk in 26..29 && enabled && permission && interactive && !running
}
