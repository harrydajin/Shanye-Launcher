package com.example.carlauncher.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.net.CommunityReleases
import com.example.carlauncher.net.InstallAccess
import com.example.carlauncher.scene.SceneSensors
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.ui.home.LayoutEdit
import com.example.carlauncher.ui.home.PageLayouts
import com.example.carlauncher.util.ContainerProbe
import com.example.carlauncher.util.ContainerSetup
import com.example.carlauncher.util.ContainerSetup.Patch
import com.example.carlauncher.util.ContainerSetup.Step
import com.example.carlauncher.util.PaneInject
import com.example.carlauncher.util.RootShell
import com.example.carshared.RootAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Source(val title: String, val url: String, val help: String) {
    MAGISK("Magisk", "https://github.com/topjohnwu/Magisk/releases",
        "用于管理已有的 Root 授权。仅安装管理器不能让普通车机获得 Root，请先向车机厂商确认支持情况。"),
    LSPOSED("LSPosed", "https://github.com/LSPosed/LSPosed/releases",
        "仅兼容补丁需要。先核对 Android 版本与框架要求。若已有框架，可从通知或管理器进入，无需重复下载。"),
    HELP("容器图文指南", CommunityReleases.WEBSITE + "container.html",
        "按现象排查首页没有容器、权限被拒、应用跳回全屏和触摸无响应。可用手机扫码对照车机操作。")
}

@Composable
private fun GuideKey(text: String, primary: Boolean = false, enabled: Boolean = true, click: () -> Unit) {
    val t = LocalTokens.current
    val shape = RoundedCornerShape(13.dp)
    val bg = if (primary && enabled) t.accent else t.accentSoft
    val fg = if (!enabled) t.textTertiary else if (primary) t.onAccent else t.accent
    Box(Modifier.clip(shape).background(bg).clickable(enabled = enabled, onClick = click)
        .heightIn(min = 46.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center) {
        Text(text, color = fg, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ResourcePanel(source: Source, message: (String) -> Unit) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    val qr by produceState<android.graphics.Bitmap?>(null, source) {
        value = null
        value = withContext(Dispatchers.Default) { runCatching { linkQrBitmap(source.url) }.getOrNull() }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(if (source == Source.HELP) "应用容器与补丁" else source.title + " 官方发布页", color = t.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(source.help, color = t.textSecondary, fontSize = 15.sp, lineHeight = 22.sp)
            Text(source.url, color = t.textTertiary, fontSize = 13.sp)
        }
        qr?.let {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Image(it.asImageBitmap(), "手机扫码打开官方发布页", Modifier.size(142.dp), filterQuality = FilterQuality.None)
                Text("手机扫码查看", color = t.textSecondary, fontSize = 13.sp)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        GuideKey(if (source == Source.HELP) "打开帮助中心" else "打开官方发布页", true) {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.url))) }
                .onFailure { message("车机没有可用的浏览器，可用手机扫码或复制链接。") }
        }
        GuideKey("复制链接") {
            val ok = runCatching {
                requireNotNull(ctx.getSystemService(ClipboardManager::class.java))
                    .setPrimaryClip(ClipData.newPlainText(source.title, source.url))
            }.isSuccess
            message(if (ok) "已复制官方链接" else "复制失败，请用手机扫码")
        }
    }
}

@Composable
internal fun ContainerRows(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var page by rememberSaveable { mutableIntStateOf(-1) }
    var tick by remember { mutableIntStateOf(0) }
    val root by RootShell.stateVersion.collectAsState()
    val status by produceState<ContainerSetup.Status?>(null, tick, root) {
        val layout = PageLayouts.homeHasPane(ctx)
        value = withContext(Dispatchers.IO) {
            val cap = ContainerProbe.probe(ctx)
            ContainerSetup.Status(Build.VERSION.SDK_INT, layout, Prefs.isContainerMode(ctx), cap,
                RootShell.isKnownRooted(), switch = Prefs.isPaneInject(ctx))
        }
    }
    val s = status
    SettingRow("应用容器", when (s?.step) {
        Step.LAYOUT -> "当前首页没有容器位置，点此编辑布局"
        Step.AUTHORIZE -> "这台车机需要 Root。点此检查授权，也可继续用全屏"
        Step.ENABLE -> "设备检测通过，开启后可在首页显示指定应用"
        Step.READY -> "已开启。在首页打开指定应用，点此复检或关闭"
        else -> "正在检查首页布局和设备支持情况"
    }, when (s?.step) {
        Step.LAYOUT -> "去添加"
        Step.AUTHORIZE -> "去设置"
        Step.ENABLE -> "去开启"
        Step.READY -> "已开启"
        else -> "检测中"
    }, s?.step == Step.READY) { page = 0 }
    Spacer(Modifier.height(8.dp))
    SettingRow("容器补丁", when (s?.patch) {
        Patch.UNSUPPORTED -> "补丁需要 Android 10 以上，基础容器可单独检测"
        Patch.UNNECESSARY -> "已通过标准容器检测，无需安装补丁"
        else -> "仅当容器内应用反复跳回全屏时使用。补丁已内置，可在这里检查安装和启用情况"
    }, when (s?.patch) {
        Patch.UNSUPPORTED -> "不适用"
        Patch.UNNECESSARY -> "无需安装"
        else -> "检查与安装"
    }, false) { page = 1 }
    if (page >= 0) ContainerGuide(page, onClose = { page = -1; tick++ }, onHome = onBack)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ContainerGuide(initial: Int, onClose: () -> Unit, onHome: () -> Unit,
                            onFull: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val t = LocalTokens.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(initial) }
    var tick by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<ContainerSetup.Status?>(null) }
    var waiting by rememberSaveable { mutableStateOf(false) }
    var permissionPending by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var manager by remember { mutableStateOf(false) }
    var installedResult by remember { mutableStateOf(false) }
    var rechecking by remember { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf(if (initial == 1) Source.LSPOSED else Source.MAGISK) }
    var choose by remember { mutableStateOf(false) }
    var launchInstall by remember { mutableStateOf(false) }
    fun refresh() { PaneInject.refresh(); tick++ }
    fun go(index: Int) {
        note = ""
        tab = index
        if (index < 2) refresh()
    }
    fun open(intent: Intent, failure: String) {
        runCatching { ctx.startActivity(intent) }.onFailure { note = failure }
    }
    fun request(manual: Boolean = false) {
        if (busy) return
        if (SceneSensors.movingNow()) { note = "请停车后再操作授权。"; return }
        busy = true
        note = if (manual) "正在复检授权…" else "请在管理器的授权弹窗中确认。"
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                RootShell.reset()
                val granted = runCatching { RootShell.grant(if (manual) 10 else 45) }.getOrDefault(false)
                if (granted) ContainerProbe.markRootGranted(ctx) else ContainerProbe.markRootFailed(ctx)
                granted
            }
            if (ok) Prefs.setContainerMode(ctx, true)
            note = when {
                ok -> "已获得授权，已开启应用容器。"
                RootShell.lastGrantError?.contains("未找到") == true ->
                    "未找到可用的 Root 服务。仅安装管理器或补丁不能开启容器，可继续全屏使用。"
                else -> RootShell.lastGrantError ?: "未获授权。可在管理器中允许山野桌面后重试。"
            }
            busy = false
            refresh()
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh()
                if (waiting) { waiting = false; request(true) }
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        busy = false
        installedResult = true
        refresh()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (permissionPending) {
            permissionPending = false
            if (runCatching { ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(false)) {
                launchInstall = true
            } else note = "未允许安装应用，已保留当前设置。需要时可再次授权。"
        }
        refresh()
    }
    LaunchedEffect(tick, tab, choose) {
        if (tab == 2) return@LaunchedEffect
        val layout = PageLayouts.homeHasPane(ctx)
        val result = withContext(Dispatchers.IO) {
            val cap = ContainerProbe.probe(ctx, force = rechecking)
            val granted = RootShell.isKnownRooted()
            val state = ContainerSetup.Status(Build.VERSION.SDK_INT, layout, Prefs.isContainerMode(ctx),
                cap, granted, switch = Prefs.isPaneInject(ctx))
            val inspect = tab == 1 && state.patch == Patch.INSTALL
            state.copy(module = if (inspect) PaneInject.inspect(ctx) else PaneInject.NO_MODULE) to
                runCatching { RootAccess.hasRootManager(ctx) }.getOrDefault(false)
        }
        status = result.first
        manager = result.second
        if (rechecking) {
            rechecking = false
            note = "复检完成"
        }
        if (installedResult && tab == 1) {
            installedResult = false
            note = when (result.first.patch) {
                Patch.INSTALL -> "未完成安装。检查系统安装提示，或重新点安装。"
                Patch.ACTIVATE, Patch.VERIFY, Patch.READY -> "系统已安装补丁。可在系统设置中收回安装应用权限。"
                else -> ""
            }
        }
    }
    Dialog(onDismissRequest = { if (!busy) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val view = LocalView.current
        fun pauseReason() = InstallAccess.pauseReason(SceneSensors.movingNow(), NavStateRepo.state.value.active,
            view.hasWindowFocus() && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        LaunchedEffect(launchInstall) {
            if (!launchInstall) return@LaunchedEffect
            launchInstall = false
            busy = true
            try {
                // 设置页返回时对话框可能尚未重新获得焦点。
                for (i in 1..15) {
                    if (view.hasWindowFocus() && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) break
                    kotlinx.coroutines.delay(50)
                }
                pauseReason()?.let { note = it; return@LaunchedEffect }
                if (!ctx.packageManager.canRequestPackageInstalls()) {
                    permissionPending = true
                    note = "仅允许山野桌面安装应用，返回后将打开系统安装器。"
                    permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)))
                } else {
                    val intent = withContext(Dispatchers.IO) { PaneInject.installer(ctx) }
                    pauseReason()?.let { note = it; return@LaunchedEffect }
                    installer.launch(intent)
                }
            } catch (e: IllegalStateException) {
                note = e.message ?: "补丁验证失败"
            } catch (_: Exception) {
                permissionPending = false
                note = "系统未提供安装入口。请在安全设置里检查「安装未知应用」权限和系统安装器。"
            } finally { busy = false }
        }
        Surface(Modifier.padding(14.dp).widthIn(max = 742.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp), color = t.surface.copy(alpha = 1f)) {
            Column(Modifier.padding(horizontal = 22.dp, vertical = 15.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("应用容器", color = t.textPrimary, fontWeight = FontWeight.Bold, fontSize = 22.sp,
                        modifier = Modifier.weight(1f))
                    TextButton(enabled = !busy, onClick = { onClose() }) { Text("关闭", color = t.textSecondary) }
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.accentSoft).padding(4.dp)) {
                    listOf("基础设置", "可选补丁", "软件下载").forEachIndexed { i, label ->
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                            .then(if (tab == i) Modifier.background(t.surface.copy(alpha = 1f)) else Modifier)
                            .clickable(enabled = !busy) { go(i) }.heightIn(min = 44.dp),
                            contentAlignment = Alignment.Center) {
                            Text(label, color = if (tab == i) t.accent else t.textSecondary, fontSize = 16.sp,
                                fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
                val s = status
                key(tab) {
                    Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (tab == 2) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Source.values().forEach { site ->
                                    GuideKey(site.title, source == site) { source = site; note = "" }
                                }
                            }
                            key(source) { ResourcePanel(source) { note = it } }
                        } else if (s == null) {
                            Text("正在检查设备能力…", color = t.textSecondary)
                        } else {
                            val description = if (tab == 0) basicText(s) else patchText(s.patch)
                            Text(description.first, color = t.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text(description.second, color = t.textSecondary, fontSize = 16.sp, lineHeight = 23.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (tab == 0) {
                                    when (s.step) {
                                        Step.LAYOUT -> GuideKey("编辑首页布局", true) {
                                            onClose(); LayoutEdit.request(); onHome()
                                        }
                                        Step.AUTHORIZE -> {
                                            GuideKey(if (busy) "等待授权…" else "申请 Root 授权", true, !busy) { request() }
                                            if (manager) GuideKey("打开权限管理", enabled = !busy) {
                                                waiting = true
                                                if (!runCatching { RootAccess.openManagerSuperuser(ctx) }.getOrDefault(false)) {
                                                    waiting = false
                                                    note = "请手动打开 Root 管理器，授权山野桌面后再点申请。"
                                                }
                                            }
                                            GuideKey("管理器下载", enabled = !busy) { source = Source.MAGISK; go(2) }
                                        }
                                        Step.ENABLE -> GuideKey("开启容器", true, !busy) {
                                            Prefs.setContainerMode(ctx, true)
                                            if (!s.standard) ContainerProbe.markRootGranted(ctx)
                                            refresh()
                                        }
                                        Step.READY -> {
                                            GuideKey("回首页使用", true, !busy) { onClose(); onHome() }
                                            GuideKey("选择默认应用", enabled = !busy) { choose = true }
                                        }
                                        Step.CHECK -> Unit
                                    }
                                    if (s.enabled) GuideKey("关闭容器", enabled = !busy) {
                                        Prefs.setContainerMode(ctx, false)
                                        note = "已关闭容器，后续不再自动恢复容器应用。"
                                        refresh()
                                    }
                                    if (onFull != null && s.step != Step.READY)
                                        GuideKey("全屏导航", enabled = !busy) { onClose(); onFull() }
                                } else when (s.patch) {
                                    Patch.ENABLE, Patch.AUTHORIZE, Patch.UNNECESSARY, Patch.UNSUPPORTED ->
                                        GuideKey("基础设置", true) { go(0) }
                                    Patch.INSTALL -> {
                                        GuideKey("安装内置补丁", true, !busy) { launchInstall = true }
                                        GuideKey("查看 LSPosed") { source = Source.LSPOSED; go(2) }
                                    }
                                    Patch.ACTIVATE -> GuideKey("启用补丁开关", true) {
                                        Prefs.setPaneInject(ctx, true)
                                        refresh()
                                    }
                                    Patch.VERIFY -> {
                                        GuideKey("打开 LSPosed", true) {
                                            if (!PaneInject.openLsposed(ctx)) {
                                                source = Source.LSPOSED
                                                go(2)
                                                note = "没有找到独立入口。已装框架时，请先查看通知栏或桌面快捷方式。"
                                            }
                                        }
                                        GuideKey("查看官方发布页") { source = Source.LSPOSED; go(2) }
                                    }
                                    Patch.CONFLICT, Patch.DISABLED -> GuideKey("查看补丁信息") {
                                        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + PaneInject.MODULE_PKG)),
                                            "请到系统设置的应用列表查看容器屏补丁。")
                                    }
                                    Patch.READY -> GuideKey("回首页使用", true) { onClose(); onHome() }
                                    Patch.CHECK -> Unit
                                }
                                if (tab == 1 && s.switch && (s.patch == Patch.VERIFY || s.patch == Patch.READY))
                                    GuideKey("停用补丁") { Prefs.setPaneInject(ctx, false); refresh() }
                            }
                        }
                        if (note.isNotEmpty()) Text(note, color = t.accent, fontSize = 15.sp, lineHeight = 22.sp)
                    }
                }
                HorizontalDivider(color = t.hairline)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Android " + Build.VERSION.RELEASE + "   ·   " +
                        if (tab == 2) "仅链接官方来源" else "返回后自动复检",
                        color = t.textTertiary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (tab != 2) TextButton(enabled = !busy, onClick = {
                        source = Source.HELP
                        go(2)
                    }) { Text("扫码帮助", color = t.accent, fontSize = 16.sp) }
                    if (tab != 2) TextButton(enabled = !busy, onClick = {
                        note = "正在复检…"
                        status = null
                        rechecking = true
                        refresh()
                    }) { Text("重新检测", color = t.accent, fontSize = 16.sp) }
                }
            }
        }
    }
    if (choose) ContainerAppDialog { choose = false }
}

private fun basicText(s: ContainerSetup.Status) = when (s.step) {
    Step.CHECK -> "正在检查设备" to "先检查能否直接使用容器，不会主动申请 Root。"
    Step.LAYOUT -> "首页还没有容器位置" to "点「添加元素 → 应用容器」，调好大小和位置后点「完成」。再点首页的「设置容器」，无需先安装补丁。"
    Step.AUTHORIZE -> "当前系统需要 Root 授权" to "允许山野桌面使用系统级权限后会自动开启容器。若没有弹窗，请到已有管理器的「超级用户」中检查。没有 Root 也可用全屏导航。"
    Step.ENABLE -> (if (s.standard) "可直接使用，无需 Root" else "已获得 Root 授权") to
        "开启后，在首页容器选择应用。先试用，只有应用反复跳回全屏时才需要检查补丁。"
    Step.READY -> "容器已开启" to "可以在首页打开默认应用。若只有某个应用无法显示，先尝试其他应用。反复跳回全屏时查看「可选补丁」。"
}

private fun patchText(patch: Patch) = when (patch) {
    Patch.CHECK -> "正在检查" to "请稍候。"
    Patch.UNSUPPORTED -> "本机不适用此补丁" to "内置补丁要求 Android 10 或更高版本。可在基础设置检查容器能力，或使用全屏。"
    Patch.UNNECESSARY -> "当前系统无需安装" to "标准容器检测已通过，可直接开启容器。"
    Patch.AUTHORIZE -> "先完成基础授权" to "补丁不能授予 Root 权限。请先在基础设置完成授权，确认容器能够打开。"
    Patch.ENABLE -> "先配置首页容器" to "完成首页布局和容器开启后，若应用反复跳回全屏，再使用兼容补丁。"
    Patch.CONFLICT -> "无法确认已装补丁的签名" to "已保留现有应用。请核对安装来源，不要直接卸载或覆盖。"
    Patch.DISABLED -> "容器屏补丁已停用" to "在系统应用信息中启用补丁后返回，桌面会重新检查。"
    Patch.INSTALL -> "容器屏补丁已内置" to "仅用于应用反复跳回全屏。需已具备兼容的 LSPosed 环境。停车并结束导航，按提示允许山野桌面安装应用，再确认系统安装。"
    Patch.ACTIVATE -> "已安装，补丁开关已关闭" to "打开后将继续检查框架加载状态。无需重复安装。"
    Patch.VERIFY -> "已安装，尚未确认生效" to "在 LSPosed 的模块列表找到「容器屏补丁」，检查模块与「系统框架」作用域。若刚更改，请停车后正常重启车机，再来此页复检。"
    Patch.READY -> "补丁已生效" to "已核对当前系统的运行状态。若应用仍无法显示，请检查应用自身是否支持多窗口。"
}
