package com.shanoye.island

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

object PluginActions {
    const val ACTION_BOOT = "com.example.carlauncher.PLUGIN_BOOT"
    const val ACTION_CONFIG = "com.example.carlauncher.PLUGIN_CONFIG"
    const val ACTION_SETTING = "com.example.carlauncher.PLUGIN_SETTING"
    const val EXTRA_KEY = "key"
    const val EXTRA_VALUE = "value"
    const val KEY_AUTOSTART = "autostart"
}

/**
 * 把灵动岛接到桌面的插件协议 v3 上：桌面「设置 → 组件 → 插件」里能看到它，
 * 首页也能添加一张「灵动岛」状态卡；卡片带「设置」按钮与深链，点开进入本插件设置。
 */
object PluginReport {
    private const val TAG = "IslandPluginReport"
    private const val ACTION = "com.example.carlauncher.PLUGIN"
    private const val CARD_ID = "island"

    fun register(ctx: Context) {
        val cards = JSONArray().put(
            JSONObject().apply {
                put("id", CARD_ID)
                put("title", "灵动岛")
                put("hint", "顶部胶囊与实时活动设置")
                put("w", 3)
                put("h", 2)
                put("ttl", 120)
                put("deepLink", true)
                put("buttons", JSONArray().put(JSONObject().apply {
                    put("id", "open")
                    put("label", "设置")
                }))
            }
        )
        val manifest = JSONObject().apply {
            put("protocol", 3)
            put("name", "灵动岛")
            put("version", BuildConfig.VERSION_NAME)
            put("autostart", true)
            // 桌面宿主可用同签名权限直接拉起这个前台服务（清单广播在部分车机上开机时不可靠）
            put("bootService", "com.shanoye.island.DynamicIslandService")
            // 透明代理界面：广播/服务直启被车机后台策略拦住时，由桌面拉起它把进程带起来
            put("bootActivity", "com.shanoye.island.BootProxyActivity")
            put("cards", cards)
        }
        send(
            ctx,
            mapOf(
                "op" to "register",
                "pkg" to ctx.packageName,
                "manifest" to manifest.toString()
            )
        )
        Log.i(TAG, "已上报灵动岛插件清单")
    }

    fun republish(ctx: Context) {
        register(ctx)
        push(ctx)
    }

    /** 按当前权限/开关/服务状态刷新状态卡 */
    fun push(ctx: Context) {
        val enabled = Prefs.enabled(ctx)
        val canDraw = runCatching { Settings.canDrawOverlays(ctx) }.getOrDefault(false)
        val value: String
        val subtitle: String
        when {
            !enabled -> {
                value = "未开启"
                subtitle = "点此进入灵动岛设置"
            }
            !canDraw -> {
                value = "待授权"
                subtitle = "点此允许显示在其他应用上层"
            }
            else -> {
                value = "运行中"
                subtitle = "顶部胶囊 · 歌词与组件动态"
            }
        }
        val card = JSONObject().apply {
            put("id", CARD_ID)
            put("value", value)
            put("subtitle", subtitle)
            put("badge", if (enabled && canDraw) "开" else "待")
            put("link", "shanoye://island/settings")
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

    /** 把插件内「开机自启」开关的变化同步回桌面插件管理页 */
    fun syncAutostart(ctx: Context, on: Boolean) {
        runCatching {
            val i = Intent(PluginActions.ACTION_SETTING)
                .setPackage(HostBridge.LAUNCHER_PKG)
                .putExtra("pkg", ctx.packageName)
                .putExtra(PluginActions.EXTRA_KEY, PluginActions.KEY_AUTOSTART)
                .putExtra(PluginActions.EXTRA_VALUE, on)
            ctx.applicationContext.sendBroadcast(i)
        }.onFailure { Log.w(TAG, "同步开机自启设置失败", it) }
    }

    private fun send(ctx: Context, extras: Map<String, String>) {
        runCatching {
            val i = Intent(ACTION).setPackage(HostBridge.LAUNCHER_PKG)
            extras.forEach { (k, v) -> i.putExtra(k, v) }
            ctx.applicationContext.sendBroadcast(i)
        }.onFailure { Log.w(TAG, "插件广播失败", it) }
    }
}

/** 桌面扫描插件时回话：补报清单和状态。是否拉起常驻服务由桌面「开机自启」开关与系统开机广播决定 */
class PluginQueryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != "com.example.carlauncher.PLUGIN_QUERY") return
        val ctx = context?.applicationContext ?: return
        PluginReport.republish(ctx)
    }
}

/** 桌面在开机/恢复插件时发来的自启指令（仅对开启「开机自启」的插件发送） */
class PluginBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != PluginActions.ACTION_BOOT) return
        val ctx = context?.applicationContext ?: return
        if (!Prefs.bootStart(ctx)) return
        DynamicIslandService.sync(ctx)
        PluginReport.push(ctx)
    }
}

/** 桌面插件管理页修改「开机自启」时同步到插件自身偏好，保证系统开机广播与桌面指令一致 */
class PluginConfigReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != PluginActions.ACTION_CONFIG) return
        if (intent.getStringExtra(PluginActions.EXTRA_KEY) != PluginActions.KEY_AUTOSTART) return
        val ctx = context?.applicationContext ?: return
        Prefs.setBootStart(ctx, intent.getBooleanExtra(PluginActions.EXTRA_VALUE, true))
    }
}

/**
 * 桌面把"用户点了卡片/入口"发回来。打开本插件的设置界面。
 * 兼容卡片 id = island（新协议）与 status（旧状态入口）。
 */
class PluginClickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != "com.example.carlauncher.PLUGIN_CLICK") return
        val ctx = context?.applicationContext ?: return
        // v2：按钮 action / 深链 URI 都可选；灵动岛卡片只打开设置页，忽略多余字段即可
        val action = intent.getStringExtra("action")
        if (action != null && action != "open" && action != "settings") return
        runCatching {
            ctx.startActivity(
                Intent(ctx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }.onFailure { Log.w("IslandPluginReport", "打开灵动岛设置失败", it) }
    }
}

/** 开机/应用更新后恢复灵动岛（需要已开启、已授权悬浮窗，且未关闭开机自启） */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        val ok = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        if (!ok) return
        val ctx = context?.applicationContext ?: return
        if (!Prefs.bootStart(ctx)) return
        DynamicIslandService.sync(ctx)
        PluginReport.push(ctx)
    }
}