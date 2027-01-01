package com.shanoye.voice

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.widget.Toast

/** 应用图标只启动本次监听，不更改桌面的开机自启偏好。 */
class VoiceLaunchActivity : Activity() {
    private var requesting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requesting = savedInstanceState?.getBoolean("requesting") == true
        if (!requesting) startOrRequest()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("requesting", requesting)
        super.onSaveInstanceState(outState)
    }

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    private fun startOrRequest() {
        val active = WakeService.isAlive() && WakeService.currentUi().phase != WakeService.WakePhase.AUTH_FAILED
        val manual = intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        when (VoiceBootPolicy.entry(manual, hasMic(), active)) {
            VoiceBootPolicy.Entry.AUTO -> requestBootWake(applicationContext)
            VoiceBootPolicy.Entry.REQUEST_MIC -> {
                requesting = true
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
                return
            }
            VoiceBootPolicy.Entry.START -> {
                runCatching {
                    startForegroundService(Intent(this, WakeService::class.java)
                        .setAction(VoiceBridge.ACTION_SCREEN_ON))
                    Log.i("WakeBoot", "应用图标已请求后台待命")
                }.onFailure {
                    Log.w("WakeBoot", "启动语音失败 ${it.javaClass.simpleName}")
                    Toast.makeText(this, "未能启动语音，请检查麦克风权限和后台限制", Toast.LENGTH_LONG).show()
                }
            }
            VoiceBootPolicy.Entry.ALREADY_STARTED -> {
                PluginReport.republish(applicationContext)
                Log.i("WakeBoot", "应用图标复用现有语音服务")
            }
        }
        closeEntry()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != 101) return
        requesting = false
        if (hasMic()) startOrRequest() else {
            Toast.makeText(this, "未开启语音，请在系统应用权限中允许麦克风", Toast.LENGTH_LONG).show()
            closeEntry()
        }
    }
}

/** 与灵动岛相同的短暂启动入口。仅同签名桌面能调用，开机不弹任何权限框。 */
class WakeBootActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestBootWake(applicationContext)
        closeEntry()
    }
}

private fun Activity.closeEntry() {
    finish()
    overridePendingTransition(0, 0)
}

private fun requestBootWake(app: Context) {
    Thread({
        runCatching { ensureWake(app, "home") }
            .onFailure { Log.w("WakeBoot", "等待桌面补启 ${it.javaClass.simpleName}") }
    }, "voice-home-boot").start()
}
