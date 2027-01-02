package com.example.carlauncher.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.carlauncher.data.Wallpaper
import com.example.carlauncher.music.LyricAccess
import com.example.carlauncher.net.ToolInstaller
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.util.DeviceProfile
import com.example.carlauncher.util.NotifAccess

@Composable
internal fun LyricConsent() {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(LyricAccess.enabled(ctx)) }
    var ask by rememberSaveable { mutableStateOf(false) }
    fun set(value: Boolean) {
        LyricAccess.set(ctx, value)
        enabled = value
        ask = false
    }
    SettingRow("在线歌词补全", "优先用播放器和本地歌词。缺少时可联网查询，无需登录。",
        if (enabled) "已开启" else "未开启", enabled, toggle = true) {
        if (enabled) set(false) else ask = true
    }
    if (ask) LyricPermissionDialog(onAllow = { set(true) }, onCancel = { ask = false })
}

@Composable
internal fun LyricPermissionDialog(onAllow: () -> Unit, onCancel: () -> Unit) {
    val t = LocalTokens.current
    AlertDialog(onDismissRequest = onCancel, containerColor = t.surface,
        title = { Text("允许联网补全歌词？", color = t.textPrimary) },
        text = { Text("缺少歌词时，桌面会把歌名、歌手和时长直接发给网易云音乐或酷狗，结果可能缓存在本机。关闭后不再发起新查询，已缓存的歌词仍可显示。",color=t.textSecondary) },
        confirmButton = { TextButton(onClick = onAllow) { Text("允许查询", color=t.accent) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("暂不开启", color=t.textSecondary) } })
}

@Composable
internal fun SetupGuide(expanded: Boolean, expand: (Boolean) -> Unit, chooseMusic: () -> Unit,
                        navigate: (Int, Int, String) -> Unit) {
    val ctx = LocalContext.current
    SettingRow("首次设置与权限", "默认桌面、通知、悬浮窗和设备支持情况。只开启需要的功能。",
        if (expanded) "收起" else "查看", false) { expand(!expanded) }
    if (!expanded) return
    val owner = LocalLifecycleOwner.current
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _,e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val check = remember(tick) { SetupState(ctx) }
    fun launch(action: String, pkg: String = ctx.packageName) {
        val intent = Intent(action, Uri.parse("package:$pkg"))
        runCatching { ctx.startActivity(intent) }.onFailure {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,intent.data)) }
                .onFailure { Toast.makeText(ctx,"请在系统应用管理里手动授权",Toast.LENGTH_LONG).show() }
        }
    }
    Spacer(Modifier.height(8.dp))
    Section("1  常用应用") {
        SettingRow("默认桌面","先确认能切回原厂桌面。默认桌面可随时在系统中更改。",
            if(check.home) "已默认" else "去选择",check.home) { openHomeSettings(ctx) }
        val hasMusic = com.example.carlauncher.music.MusicEngine.hasAny(ctx)
        SettingRow("音乐应用","底栏音乐键使用的播放器。",com.example.carlauncher.music.MusicEngine.label(ctx), hasMusic) {
            if (hasMusic) chooseMusic() else Toast.makeText(ctx,"请先安装音乐应用",Toast.LENGTH_SHORT).show()
        }
        var pick by remember { mutableStateOf(false) }
        val maps = com.example.carlauncher.nav.NavEngine.installed(ctx)
        SettingRow("导航应用","语音导航和导航卡片使用的地图。",com.example.carlauncher.nav.NavEngine.label(ctx), maps.isNotEmpty()) {
            if (maps.isNotEmpty()) pick = true else Toast.makeText(ctx, "请先安装支持的地图应用", Toast.LENGTH_SHORT).show()
        }
        if (pick) AlertDialog(onDismissRequest = { pick = false },
            title = { Text("选择导航应用") }, text = { Column {
                maps.forEach { map ->
                    TextButton(onClick = { com.example.carlauncher.nav.NavEngine.setCurrent(ctx, map); pick = false }) {
                        Text(map.label)
                    }
                }
            } }, confirmButton = { TextButton(onClick = { pick = false }) { Text("取消") } })
    }
    Section("2  按需安装工具") {
        ToolInstaller.tools.forEach { tool ->
            val title = tool.displayTitle()
            val installed = remember(tick, tool) { ToolInstaller.isInstalled(ctx, tool.pkg) }
            val problem = remember(tick, tool) { ToolInstaller.unsupported(ctx, tool) }
            val usage = when (tool.id) {
                "voice" -> "离线唤醒和语音指令，需要麦克风"
                "wallpaper" -> "导入图片、视频和动态场景。打开山野壁纸，选中场景后点「使用」"
                "island" -> "显示导航和音乐，需要悬浮窗"
                else -> "读取车况，需要蓝牙 OBD 适配器"
            }
            SettingRow(title, problem ?: usage, when {
                problem != null -> "查看原因"
                installed -> "已安装"
                else -> "去安装"
            }, installed) { navigate(5, 0, title) }
        }
    }
    Section("3  只授权需要的功能") {
        SettingRow("应用容器","检查首页布局、系统权限和可选补丁。只用全屏导航可跳过。",
            "去设置", false) { navigate(3, 0, "应用容器") }
        SettingRow("音乐与导航通知","授予山野桌面通知使用权，以获取媒体状态并控制播放。",
            if(check.notifications) "已授权" else "去授权",check.notifications) { NotifAccess.openSettings(ctx) }
        SettingRow("山野桌面悬浮窗","语音选点和备用语音面板需要此权限。候选列表还需地理服务。",
            if(check.overlay) "已授权" else "去授权",check.overlay) { launch(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) }
        SettingRow("灵动岛悬浮窗","安装后打开灵动岛并允许显示在其他应用上层。开关在灵动岛设置中。",
            if(check.island) "去检查" else "去安装",false) {
            if(check.island) launch(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,"com.shanoye.island") else navigate(5,0,"")
        }
        SettingRow("语音麦克风","语音图标用于启动待命。需要设置时点桌面顶栏的麦克风。",
            when { !check.voice -> "去安装"; check.mic -> "已授权"; else -> "去授权" },check.mic) {
            if(check.voice) launch(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,"com.shanoye.voice") else navigate(5,0,"")
        }
        if (ToolInstaller.isInstalled(ctx, "com.shanoye.obdbridge")) {
            val tool = ToolInstaller.tool("obdbridge")!!
            val reason = tool.permissionHint(ctx)
            SettingRow("车况桥蓝牙", reason ?: "蓝牙扫描权限已授予，连接适配器后查看数据",
                if (reason == null) "已授权" else "去设置", reason == null) {
                launch(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, tool.pkg)
            }
        }
        LyricConsent()
    }
    Section("4  联网服务（可跳过）") {
        SettingRow("联网功能","天气可在天气卡片授权。在线歌词单独开启，AI 问答和山野选点需要云端服务。",
            "云端服务",false) { navigate(0,0,"") }
        WeatherAccessRow()
        SettingRow("完成设置","以后可随时回到这里修改。","完成",true) { expand(false) }
    }
    Section("本机能力") {
        InfoLine("系统和架构", "API ${Build.VERSION.SDK_INT} · 系统标称 Android ${Build.VERSION.RELEASE} · ${Build.SUPPORTED_ABIS.firstOrNull() ?: "未知"}")
        InfoLine("可用功能", when (Build.VERSION.SDK_INT) {
            26 -> "Android 8.0 接口 · 桌面、语音、灵动岛和车况桥，磨砂背景用位图"
            27 -> "Android 8.1 接口 · 支持共享内存传递磨砂背景"
            28 -> "Android 9 接口 · 支持蜂窝信号格和异形屏适配"
            29 -> "Android 10 接口 · 支持场景字体与视频适配，实际能力以 API 为准"
            30 -> "Android 11 接口 · 语音开机后请先进入桌面"
            else -> "蓝牙感知需附近设备权限，语音开机后请先进入桌面"
        })
        val direct = remember(check, Wallpaper.version.value) { Wallpaper.isDesktopLive(ctx) }
        InfoLine("山野动态壁纸", if (direct) "已启用山野桌面直放" else check.wall)
        InfoLine("车况桥蓝牙 LE",if (check.ble) "系统声明支持，仍需适配器和扫描权限" else "系统未声明 BLE 支持")
        SettingRow("设备适配与诊断","检查分屏、后台管理和系统权限。基础桌面无需 Root。",
            "查看",false) { navigate(6,1,"") }
        SettingRow("安装与帮助","在山野官网查看桌面预览和下载入口，也可以用手机扫码打开。",
            "山野官网",false) { navigate(6,0,"") }
    }
}

internal fun ToolInstaller.Tool.displayTitle() = when (id) {
    "voice" -> "语音助手"
    "wallpaper" -> "山野壁纸"
    "island" -> "灵动岛"
    else -> "山野车况桥"
}

internal fun ToolInstaller.Tool.permissionHint(ctx: Context): String? {
    fun denied(key: String) = ctx.packageManager.checkPermission(key, pkg) != PackageManager.PERMISSION_GRANTED
    return when {
        id == "voice" && denied(android.Manifest.permission.RECORD_AUDIO) -> "待授权 · 麦克风"
        id == "obdbridge" && Build.VERSION.SDK_INT >= 31 &&
            (denied(android.Manifest.permission.BLUETOOTH_CONNECT) || denied(android.Manifest.permission.BLUETOOTH_SCAN)) ->
                "待授权 · 附近设备"
        id == "obdbridge" && Build.VERSION.SDK_INT < 31 && denied(android.Manifest.permission.ACCESS_FINE_LOCATION) ->
                "扫描 BLE 设备需位置权限"
        else -> null
    }
}

private class SetupState(ctx: Context) {
    val home = DeviceProfile.isDefaultHome(ctx)
    val notifications = NotifAccess.isGranted(ctx)
    val overlay = Settings.canDrawOverlays(ctx)
    val island = ToolInstaller.isInstalled(ctx, "com.shanoye.island")
    val voice = ToolInstaller.isInstalled(ctx,"com.shanoye.voice")
    val mic = voice && ctx.packageManager.checkPermission(android.Manifest.permission.RECORD_AUDIO,
        "com.shanoye.voice") == PackageManager.PERMISSION_GRANTED
    val ble = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
    private val gl = ctx.getSystemService(android.app.ActivityManager::class.java)
        ?.deviceConfigurationInfo?.reqGlEsVersion ?: 0
    val wall = when {
        gl in 1 until 0x20000 -> "图形能力有限，可使用栖湖静态日夜背景"
        !ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LIVE_WALLPAPER) -> "缺少系统选择器时，壁纸 0.2.95 起可尝试桌面直放。不可用时可选栖湖静态日夜背景"
        gl in 0x20000 until 0x30000 -> "栖湖可自动适配为兼容动态或静态背景"
        Build.VERSION.SDK_INT < 29 -> "建议使用壁纸 0.2.95 或更新版本。使用系统字体，视频需能直接解码"
        else -> "系统满足基本要求，效果取决于场景"
    }
}

@Composable
internal fun DownloadHelp() {
    var open by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var remaining by remember { mutableStateOf(ctx.filesDir.usableSpace / 1048576) }
    DisposableEffect(owner, open) {
        remaining = ctx.filesDir.usableSpace / 1048576
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) remaining = ctx.filesDir.usableSpace / 1048576
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    SettingRow("手机扫码下载", "车机网络不通时，可用手机或电脑下载后通过 U 盘安装。本机可用 ${remaining} MB。",
        if(open) "收起" else "显示二维码", false) { open = !open }
    if (open) {
        ProjectAbout(com.example.carlauncher.BuildConfig.VERSION_NAME, initial = ProjectLink.RELEASE)
        Text("语音请选择完整包，不确定架构时选 universal。首次使用预留约 600 MB。仅更新程序的 Voice-update 包不用于首次安装。",
            color=LocalTokens.current.textSecondary,fontSize=14.sp, modifier=Modifier.padding(10.dp))
    }
}
