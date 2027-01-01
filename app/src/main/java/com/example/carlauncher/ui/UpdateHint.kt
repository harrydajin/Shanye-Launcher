package com.example.carlauncher.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.MainActivity
import com.example.carlauncher.net.*
import com.example.carlauncher.net.Updater
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.scene.SceneSensors
import com.example.carlauncher.theme.LocalTokens
import kotlinx.coroutines.delay

internal object UpdateSchedule {
    const val HOUR = 3600000L
    fun due(now: Long, last: Long, success: Boolean) =
        last == 0L || now < last || now - last >= (if (success) 24 else 1) * HOUR

    fun identity(name: String, code: Long) = if (code > 0) "$name#$code" else name
    fun newer(value: String, local: String, code: Long): Boolean =
        value.substringAfter('#',"").toLongOrNull()?.let { it > code }
            ?: CommunityReleases.newer(value,local)

    fun fresh(items: Map<String, String>, previous: (String) -> String) =
        items.filter { (id, version) -> version.isNotBlank() && version != previous(id) }
}

private var unreadRevision by mutableIntStateOf(0)

@Composable
internal fun unreadUpdates(desktop: Boolean): Boolean {
    val ctx = LocalContext.current
    return remember(unreadRevision, desktop) {
        val p = settings(ctx)
        val ids = if (desktop) listOf("app") else ToolInstaller.tools.map { it.id }
        ids.any { id ->
            val version = p.getString("unread_$id", null) ?: return@any false
            val pkg = ToolInstaller.tool(id)?.pkg ?: ctx.packageName
            val code = ToolInstaller.installedCode(ctx,pkg)
            code > 0 && UpdateSchedule.newer(version,ToolInstaller.installedName(ctx,pkg),code)
        }
    }
}

@Composable
internal fun ViewedUpdates(desktop: Boolean) {
    val ctx = LocalContext.current
    LaunchedEffect(desktop) {
        val editor = settings(ctx).edit()
        if (desktop) editor.remove("unread_app")
        else ToolInstaller.tools.forEach { editor.remove("unread_" + it.id) }
        editor.apply()
        unreadRevision++
    }
}

private fun settings(ctx: Context) = ctx.getSharedPreferences("update_hints", Context.MODE_PRIVATE)

@Composable
internal fun UpdateHintSetting() {
    val context = LocalContext.current
    val prefs = remember { settings(context) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("enabled", false)) }
    SettingRow("新版本提醒", "空闲时每天检查一次，失败后最早一小时重试。优先云端，其次 CNB、GitHub，不自动下载。",
        if (enabled) "已开启" else "已关闭", enabled, toggle = true) {
        enabled = !enabled
        prefs.edit().putBoolean("enabled",enabled).remove("last").apply()
    }
}

@Composable
internal fun UpdateHint(active: Boolean, modifier: Modifier) {
    if (!active) return
    val ctx = LocalContext.current
    val prefs = remember { settings(ctx) }
    val t = LocalTokens.current
    var ask by remember { mutableStateOf(false) }
    var news by remember { mutableStateOf(emptyMap<String,String>()) }
    val names = mapOf("app" to "桌面", "voice" to "语音", "island" to "灵动岛",
        "obdbridge" to "车况桥", "wallpaper" to "壁纸")
    fun available() = !SceneSensors.movingNow() && !NavStateRepo.state.value.active &&
        (ctx as? MainActivity)?.hasWindowFocus() != false
    fun mark(read: Boolean = true) {
        val edit = prefs.edit()
        news.forEach { (key,value) -> edit.putString("seen_$key",value) }
        if (read) news.keys.forEach { edit.remove("unread_$it") }
        edit.apply()
        unreadRevision++
        news = emptyMap()
    }
    LaunchedEffect(ctx) {
        delay(9000)
        if (!prefs.contains("enabled")) {
            while (!available()) delay(30000)
            ask = true
            while (ask) delay(500)
        }
        while (prefs.getBoolean("enabled",false)) {
            val now = System.currentTimeMillis()
            if (available() && !Updater.state.value.busy && ToolInstaller.state.values.none { it.busy } &&
                UpdateSchedule.due(now, prefs.getLong("last",0L),prefs.getBoolean("success",false))) {
                val base = AppEndpoints.toolsBase(ctx)
                val source = AppEndpoints.updateManifestUrl(ctx)
                val epoch = AppEndpoints.authEpoch
                val catalog = lazy { runCatching { CommunityReleases.fetch() } }
                val items = linkedMapOf<String,String>()
                prefs.edit().putLong("last",now).putBoolean("success", false).apply()
                Updater.check(ctx,catalog)
                val launcher = Updater.state.value
                var complete = launcher.remote != null
                if (launcher.hasUpdate) launcher.remote?.let {
                    items["app"] = UpdateSchedule.identity(it.versionName,it.versionCode.toLong())
                }
                for (tool in ToolInstaller.tools) {
                    if (!ToolInstaller.isInstalled(ctx,tool.pkg) || ToolInstaller.otherSigner(ctx,tool)) continue
                    ToolInstaller.check(ctx,tool,catalog)
                    val current = ToolInstaller.state[tool.id]
                    val info = current?.remote
                    if (info == null) complete = false
                    else if (info.isNewer(current.localCode,current.localName)) items[tool.id] = UpdateSchedule.identity(info.versionName,info.versionCode.toLong())
                }
                if (epoch == AppEndpoints.authEpoch && base == AppEndpoints.toolsBase(ctx) &&
                    source == AppEndpoints.updateManifestUrl(ctx)) {
                    prefs.edit().putBoolean("success",complete).apply()
                    val fresh = UpdateSchedule.fresh(items) { prefs.getString("seen_$it","").orEmpty() }
                    val badges = prefs.edit()
                    fresh.forEach { (id,value) -> if (value != prefs.getString("noticed_$id",null)) {
                        badges.putString("unread_$id",value).putString("noticed_$id",value)
                    } }
                    badges.apply()
                    unreadRevision++
                    prefs.edit().putString("pending",fresh.entries.joinToString(",") { it.key + "=" + it.value }).apply()
                }
            }
            if (available() && news.isEmpty()) {
                news = prefs.getString("pending","").orEmpty().split(",").mapNotNull {
                    val key = it.substringBefore('=')
                    val value = it.substringAfter('=',"")
                    val local = if (key == "app") Updater.localVersionName(ctx)
                        else ToolInstaller.tools.find { it.id == key }?.let { tool -> ToolInstaller.installedName(ctx,tool.pkg) }
                    val pkg = ToolInstaller.tool(key)?.pkg ?: ctx.packageName
                    if (local.isNullOrBlank() || !UpdateSchedule.newer(value,local,ToolInstaller.installedCode(ctx,pkg)) ||
                        prefs.getString("seen_$key","") == value) null else key to value
                }.toMap()
                if (news.isNotEmpty()) {
                    delay(14000)
                    if (news.isNotEmpty()) mark(false)
                }
            }
            delay(60000)
        }
    }
    if (!ask && news.isEmpty()) return
    Row(modifier.padding(horizontal=22.dp,vertical=94.dp).widthIn(max=670.dp)
        .background(t.surface,RoundedCornerShape(18.dp)).padding(horizontal=16.dp,vertical=6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(if (ask) "要提醒你更新吗？每天检查云端或公共源，失败后可重试，不自动下载。"
            else "有新版本  " + news.entries.joinToString("  ") { names[it.key].orEmpty() + " " + it.value.substringBefore('#') },
            Modifier.weight(1f),color=t.textPrimary,fontSize=14.sp)
        TextButton(onClick={
            if (ask) { prefs.edit().putBoolean("enabled",false).apply(); ask=false } else mark()
        }) { Text(if (ask) "暂不开启" else "知道了",color=t.textSecondary) }
        TextButton(onClick={
            if (ask) { prefs.edit().putBoolean("enabled",true).apply(); ask=false }
            else {
                val app = "app" in news
                mark(false)
                ctx.startActivity(Intent(ctx, MainActivity::class.java).putExtra("page","settings")
                    .putExtra("tab",if (app) 6 else 5).putExtra("sub",if (app) 2 else 0)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }) { Text(if (ask) "开启提醒" else "查看更新",color=t.accent) }
    }
}
