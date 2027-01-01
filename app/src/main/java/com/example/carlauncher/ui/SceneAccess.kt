package com.example.carlauncher.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.plugin.IslandBridge
import com.example.carlauncher.scene.*
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.util.DeviceProfile
import com.example.carlauncher.util.NotifAccess
import kotlinx.coroutines.delay

private fun bluetoothMissing(ctx: Context) = Build.VERSION.SDK_INT >= 31 &&
    !DeviceProfile.hasPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT)

internal fun sceneNeeds(ctx: Context, event: SceneEvent?, actions: Set<SceneAction>, phone: Boolean): List<String> {
    val hints = mutableListOf<String>()
    if ((phone || event?.isPhone == true) && bluetoothMissing(ctx)) hints += "手机连接需要附近设备权限"
    if ((event?.isNavigation == true || actions.any { it.group == "media" }) && !NotifAccess.isGranted(ctx))
        hints += "导航通知与第三方音乐控制需要通知使用权"
    if (actions.any { it.group == "island" || it.group == "lyrics" } && !IslandBridge.isIslandAlive())
        hints += if (IslandBridge.isIslandInstalled(ctx)) "请启动灵动岛并允许悬浮窗" else "请安装山野灵动岛"
    if (actions.any { it.group == "wall" })
        hints += "请在山野壁纸开启幻灯片并选中至少两张壁纸"
    if (event == SceneEvent.TRIP_END) hints += "需要车况桥连续提供车速和发动机转速"
    if (event == SceneEvent.DEPART) hints += "需要车况桥或高德提供实时车速"
    return hints
}

@Composable
internal fun SceneAccessGuide() {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    var open by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(open) {
        while (open) { delay(2500); refresh++ }
    }
    val missing = remember(refresh,open) { bluetoothMissing(ctx) to !NotifAccess.isGranted(ctx) }
    val needs = listOfNotNull(if (missing.first) "附近设备" else null, if (missing.second) "通知使用权" else null)
    TextButton(onClick = { open = !open }, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Text(if (open) "收起授权与联动说明" else if (needs.isEmpty()) "授权与联动说明  ›"
             else "部分联动待授权 · " + needs.joinToString("、") + "  ›", color = t.accent, fontSize = 14.sp)
    }
    if (!open) return
    fun settings(action: String, pkg: String? = null) {
        val target = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg != null) target.data = Uri.parse("package:$pkg")
        runCatching { ctx.startActivity(target) }.onFailure {
            Toast.makeText(ctx,"请在系统设置中手动开启该权限",Toast.LENGTH_LONG).show()
        }
    }
    Section("按需开启，未授权只影响对应联动") {
        SettingRow("通知使用权","读取音乐和导航通知，用于暂停、恢复播放及导航联动。",
            if (missing.second) "去开启" else "已开启",!missing.second) { NotifAccess.openSettings(ctx) }
        if (Build.VERSION.SDK_INT >= 31) SettingRow("附近设备","读取手机的蓝牙连接状态。",
            if (missing.first) "去授权" else "已授权",!missing.first) {
            settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,ctx.packageName)
        }
        val home = remember(refresh) { DeviceProfile.isDefaultHome(ctx) }
        SettingRow("开机与亮屏","设为默认桌面，并在车机自启动管理里允许山野桌面运行。", if (home) "已默认" else "去设置",home) {
            settings(Settings.ACTION_HOME_SETTINGS)
        }
        if (IslandBridge.isIslandInstalled(ctx)) SettingRow("灵动岛联动","收起和歌词控制需要灵动岛运行并有悬浮窗权限。",
            if (IslandBridge.isIslandAlive()) "已连接" else "检查权限", IslandBridge.isIslandAlive()) {
            settings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,"com.shanoye.island")
        }
        Text("在「山野工具」安装所需应用。麦克风请授权给山野语音。导航选点和备用语音面板需要山野桌面的悬浮窗权限。车况桥扫描需要附近设备，旧系统需位置权限。行驶和停车联动要有实时数据。壁纸切换需开启幻灯片。",
            color=t.textSecondary,fontSize=14.sp,lineHeight=21.sp,modifier=Modifier.padding(12.dp))
    }
}
