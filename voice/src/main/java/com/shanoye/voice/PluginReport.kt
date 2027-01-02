package com.shanoye.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * 把语音助手作为"第一个真实插件"接到桌面的插件协议 v1 上。
 *
 * 以前语音只在底栏挂麦克风图标，桌面上看不到它现在在不在听、听成了什么；
 * 底栏麦克风入口已移除，这里继续按 v1 协议报一张状态卡：
 *
 *   桌面 → 语音  com.example.carlauncher.PLUGIN_QUERY   问清单
 *   语音 → 桌面  com.example.carlauncher.PLUGIN          op=register / update
 *
 * 卡片 id 固定 status，数据只有四段：主值（待命/识别中/已识别）、说明、
 * 可选进度和颜色。桌面包没装、没在跑时静默失败，不影响语音自己的功能。
 */
object PluginReport {

    private const val TAG = "PluginReport"
    private const val LAUNCHER_PKG = "com.example.carlauncher"
    private const val ACTION = "com.example.carlauncher.PLUGIN"
    private const val ACTION_QUERY = "com.example.carlauncher.PLUGIN_QUERY"
    private const val CARD_ID = "status"

    private data class State(val value: String, val subtitle: String, val progress: Float?)

    @Volatile
    private var last = State("待命", "等待唤醒", null)

    @Volatile
    private var lastSentAt = 0L

    /** 报一次清单。桌面每次 QUERY 都要重报：它可能刚重启，内存里是空的 */
    fun register(ctx: Context) {
        val cards = JSONArray().put(
            JSONObject().apply {
                put("id", CARD_ID)
                put("title", "语音状态")
                put("hint", "唤醒词与识别状态")
                put("w", 3)
                put("h", 2)
                put("ttl", 120)
            }
        )
        val manifest = JSONObject().apply {
            put("protocol", 1)
            put("name", "语音助手")
            put("version", BuildConfig.VERSION_NAME)
            put("cards", cards)
            statusIcon(ctx)?.let { icon ->
                put("status", JSONObject().apply {
                    put("icon", icon)
                    put("label", "语音")
                })
            }
        }
        send(
            ctx,
            mapOf(
                "op" to "register",
                "pkg" to ctx.packageName,
                "manifest" to manifest.toString()
            )
        )
        Log.i(TAG, "已上报插件清单")
    }

    /** 桌面问过来：先补清单，再把当前状态重发一遍 */
    fun republish(ctx: Context) {
        register(ctx)
        push(ctx, last, force = true)
    }

    fun standby(ctx: Context, wakeWord: String) {
        val ui = WakeService.currentUi()
        when (ui.phase) {
            WakeService.WakePhase.STOPPED ->
                report(ctx, "未启动", "语音服务已停止", null, force = true)
            WakeService.WakePhase.AUTH_FAILED ->
                report(ctx, "唤醒暂不可用", ui.detail.ifBlank { "请检查麦克风权限和唤醒词" }, null, force = true)
            WakeService.WakePhase.STARTING ->
                report(ctx, "唤醒准备中", "正在准备唤醒引擎…", null, force = true)
            else -> {
                report(ctx, "待命", "本地唤醒 · $wakeWord", null, force = true)
            }
        }
    }

    private fun withService(service: String, detail: String): String {
        val label = VoiceBridge.asrServiceLabel(service)
        return if (label.isEmpty()) detail else "$label · $detail"
    }

    fun listening(ctx: Context, service: String = "") =
        report(ctx, "识别中", withService(service, "正在听…"), null, force = true)

    fun wakeHit(ctx: Context) =
        report(ctx, "已唤醒", "正在打开麦克风", null, force = true)

    fun heard(ctx: Context, text: String, service: String = "") =
        report(ctx, "已识别", withService(service, text.ifBlank { "没听清，再说一遍" }), null, force = true)

    /**
     * 中间识别结果来得很快（有的引擎几十毫秒一次），这里按 700ms 节流：
     * 既让桌面能看到"正在听：xxx"，又不至于把广播当水流。
     */
    fun partial(ctx: Context, text: String, service: String = "") {
        if (text.isBlank()) return
        report(ctx, "识别中", withService(service, text), null, force = false)
    }

    fun report(
        ctx: Context,
        value: String,
        subtitle: String,
        progress: Float? = null,
        force: Boolean = false
    ) {
        val s = State(value, subtitle, progress)
        val now = System.currentTimeMillis()
        if (!force && s.value == last.value && now - lastSentAt < 700L) return
        last = s
        push(ctx, s, force)
    }

    private fun push(ctx: Context, s: State, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSentAt < 400L) return
        lastSentAt = now
        val card = JSONObject().apply {
            put("id", CARD_ID)
            put("value", s.value)
            put("subtitle", s.subtitle)
            s.progress?.let { put("progress", it.toDouble()) }
        }
        send(
            ctx,
            mapOf(
                "op" to "update",
                "pkg" to ctx.packageName,
                "card" to card.toString()
            )
        )
    }

    /** 把底栏那颗麦克风图标渲成 64px 白色 PNG，给桌面顶栏当状态图标 */
    private fun statusIcon(ctx: Context): String? = runCatching {
        val d = ctx.getDrawable(R.drawable.ic_dock_mic) ?: return null
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(bmp))
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
        Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }.getOrNull()

    private fun send(ctx: Context, extras: Map<String, String>) {
        runCatching {
            val i = Intent(ACTION).setPackage(LAUNCHER_PKG)
            extras.forEach { (k, v) -> i.putExtra(k, v) }
            // 仅传递生命周期标记，桌面可监听进程死亡，无需查询其他应用的进程表。
            val token = WakeService.token()
            i.putExtra("wake_service_alive", token != null)
            if (token != null) i.putExtras(android.os.Bundle().apply {
                putBinder("wake_service_token", token)
            })
            ctx.sendBroadcast(i)
        }.onFailure { Log.w(TAG, "插件广播失败", it) }
    }
}

/** 桌面启动/巡检时问"谁有插件卡"，这里答应一声 */
class PluginQueryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != "com.example.carlauncher.PLUGIN_QUERY") return
        val ctx = context?.applicationContext ?: return
        PluginReport.republish(ctx)
    }
}

/**
 * 桌面把"用户点了卡片/顶栏状态图标"发回来。
 *
 * 语音只有一个动作：把自己的界面打开。用户点状态卡是想看"它到底在听什么"，
 * 不是想在桌面上完成配置。
 */
class PluginClickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != "com.example.carlauncher.PLUGIN_CLICK") return
        if (intent.getStringExtra("card_id") != "status") return
        val ctx = context?.applicationContext ?: return
        runCatching {
            ctx.startActivity(
                Intent(ctx, VoiceActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { Log.w("PluginReport", "打开语音界面失败", it) }
    }
}
