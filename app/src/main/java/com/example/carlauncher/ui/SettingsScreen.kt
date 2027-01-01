package com.example.carlauncher.ui

import android.Manifest
import androidx.compose.foundation.relocation.bringIntoViewRequester
import com.example.carlauncher.ui.components.SceneClockPreference
import android.app.Activity
import android.content.Context
import com.example.carlauncher.data.PortableSettings
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.example.carlauncher.net.AppEndpoints
import com.example.carlauncher.net.PackageTransfer
import com.example.carlauncher.net.ServiceMode
import com.example.carlauncher.net.ToolInstaller
import com.example.carlauncher.net.Updater
import com.example.carlauncher.net.UpdateCheck
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.carlauncher.ui.components.SkyBackdrop
import com.shanoye.uikit.AppGrid
import com.shanoye.uikit.AppGridItem
import com.shanoye.uikit.AppGridStyle
import com.example.carlauncher.voice.VoiceBridge
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.data.SoundLight
import com.example.carlauncher.data.Wallpaper
import com.example.carlauncher.data.SystemLiveWallpaper
import com.example.carlauncher.music.MusicEngine
import com.example.carlauncher.plugin.BuiltinPlugin
import com.example.carlauncher.plugin.CardPlugins
import com.example.carlauncher.service.MusicPanel
import com.example.carlauncher.theme.AppThemes
import com.example.carlauncher.theme.ColorPolicy
import com.example.carlauncher.theme.ColorThemeIds
import com.example.carlauncher.theme.ThemeByd
import com.example.carlauncher.theme.ThemeSky
import com.example.carlauncher.theme.ThemePackage
import com.example.carlauncher.theme.ThemeRole
import com.example.carlauncher.theme.ThemeStore
import com.example.carlauncher.theme.WallpaperSeed
import com.example.carlauncher.theme.swatch
import com.example.carlauncher.theme.themeById
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.theme.ThemeMode
import com.example.carlauncher.theme.ThemePrefs
import com.example.carlauncher.theme.ThemeSignal
import com.example.carlauncher.theme.isNightNow
import com.example.carlauncher.ui.anim.PressableBox
import com.example.carlauncher.util.BloatControl
import com.example.carlauncher.util.CarSettings
import com.example.carlauncher.util.DeviceProfile
import com.example.carlauncher.util.NotifAccess
import com.example.carlauncher.util.PaneInject
import com.example.carlauncher.util.RootShell
import com.example.carlauncher.util.ContainerProbe
import com.example.carlauncher.util.RootSplit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.example.carlauncher.theme.themeShapes
import com.example.carlauncher.theme.cardStroke
import com.example.carlauncher.theme.themeLayout

/**
 * 设置页。
 *
 * 之前 Dock 上那个齿轮只是"点一下循环切主题"，本质上没有设置可言 ——
 * 车上真正想调的东西（音量、亮度、默认桌面、通知授权）全都摸不到。
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, compact: Boolean = false, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val window = activity?.window

    var searchTerm by remember { mutableStateOf("") }
    var flashSetting by remember { mutableStateOf("") }
    var guideExpanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var aboutLink by remember { mutableStateOf(ProjectLink.WEBSITE) }
    LaunchedEffect(flashSetting) {
        if (flashSetting.isNotBlank()) {
            kotlinx.coroutines.delay(1850)
            flashSetting = ""
        }
    }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.activity.compose.BackHandler(enabled = searchTerm.isNotEmpty()) {
        searchTerm = ""
        focusManager.clearFocus()
    }
    var volume by remember { mutableFloatStateOf(SoundLight.volume(ctx)) }
    var bright by remember { mutableFloatStateOf(SoundLight.brightness(window)) }
    var mode by remember { mutableStateOf(ThemePrefs.getMode(ctx)) }
    var themeId by remember { mutableStateOf(ThemePrefs.uiTheme(ctx)) }
    var updateChannel by remember { mutableStateOf(AppEndpoints.updateChannel(ctx)) }
    var colorId by remember { mutableStateOf(ThemePrefs.colorTheme(ctx)) }
    // 已装主题包列表的重算标记（删一个包之后要重新扫一遍目录）
    var packTick by remember { mutableIntStateOf(0) }
    // 删除是两步的：先点「删除」，再点「确认删掉」，避免手滑把包卸了
    var confirmDel by remember { mutableStateOf<String?>(null) }
    // 从壁纸取色要解一张图 + 落盘，给按钮一个进行中的样子
    var seeding by remember { mutableStateOf(false) }
    // 跟随系统：取色完成后 revision 自增，色点跟着当前壁纸主色刷新
    val followRev = WallpaperSeed.revision.value
    val followNight = isNightNow(ctx)
    val followSwatch = remember(followRev, followNight) {
        WallpaperSeed.followTheme(ctx).swatch(night = followNight)
    }
    // 悬浮球要两个条件：自己开了，且系统给了"显示在其他应用上层"。
    // 授权是跳到系统页去做的，回来不会触发重组，所以这里慢轮询兜一下。
    var overlays by remember { mutableStateOf(MusicPanel.canDraw(ctx)) }
    var panelOn by remember { mutableStateOf(MusicPanel.isOn(ctx)) }
    var musicPicker by remember { mutableStateOf(false) }
    // 壁纸管理弹窗：静态/动态壁纸库 + 相册/U 盘导入（素材复制到应用内部壁纸库）
    var wallManagerOpen by remember { mutableStateOf(false) }
    // 主题包：选一个 .cltheme（zip：theme.json + images/），验过就落到 themes/<id>/ 并直接切过去
    val importScope = rememberCoroutineScope()
    val pickThemePack = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importScope.launch {
                val r = withContext(Dispatchers.IO) { ThemePackage.import(ctx, uri) }
                when (r) {
                    is ThemePackage.Result.Ok -> {
                        themeId = r.theme.id
                        ThemePrefs.setTheme(ctx, r.theme.id)
                        val wall = ThemePackage.applyWallpaper(ctx, r.theme)
                        ThemeSignal.notifyChanged()
                        Toast.makeText(
                            ctx,
                            "已导入「${r.theme.name}」${if (wall) "，主题自带壁纸已换上" else ""}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    is ThemePackage.Result.Rejected ->
                        Toast.makeText(ctx, "这套主题包不能用：${r.reason}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    val musicLabel = remember { MusicEngine.label(ctx) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1500)
            overlays = MusicPanel.canDraw(ctx)
            panelOn = MusicPanel.isOn(ctx)
        }
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { Wallpaper.ensureThemeWallpapers(ctx) }
        }
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { WallpaperSeed.warmFollow(ctx) }
        }
    }
    // 这些是系统状态，每次进页面读一次就够
    var homeTick by remember { mutableIntStateOf(0) }
    val isDefaultHome = remember(homeTick) { isDefaultHomeApp(ctx) }
    val notifOk = remember { NotifAccess.isGranted(ctx) }
    val version = remember { versionName(ctx) }

    // root 检测只在用户明确点击 root 功能时进行，不在进入设置页时主动触发 su。
    var rooted by remember {
        mutableStateOf<Boolean?>(if (RootShell.isKnownRooted()) true else null)
    }
    var rootRequesting by remember { mutableStateOf(false) }
    val rootVersion by RootShell.stateVersion.collectAsState()
    LaunchedEffect(rootVersion) {
        if (!rootRequesting) {
            RootShell.knownRootState()?.let { rooted = it }
        }
    }
    var diagLog by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // 实景底（山野）下，整页透壁纸 + 左栏垫一层薄玻璃：
    // 不垫的话"外观/声音/高级"这几个未选中项正好压在雪山亮面上，字读不出来。
    val skyLook = com.example.carlauncher.theme.LocalTheme.current.backdrop.let {
        it.kind == com.example.carlauncher.theme.BackdropKind.SKY && it.wallDay != 0
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (skyLook) t.bg.copy(alpha = 0.92f) else t.bg)
            .padding(horizontal = 40.dp)
    ) {
        // 顶栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PressableBox(onClick = onBack) {
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(themeShapes().chipCorner))
                        .background(t.textPrimary.copy(alpha = 0.06f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.ArrowBack, null,
                        tint = t.textPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Text(
                text = "设置",
                color = t.textPrimary,
                fontSize = 25.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.weight(1f))
            SettingsSearch(searchTerm) { searchTerm = it }
        }

        // ---- 左侧一级分类 Tab + 右侧二级 Tab + 内容：东西按类分开，不再一长条往下堆 ----
        // `--ei tab 2 --ei sub 1` 可以直接落到某一栏的某个二级页，调试和截图用
        val tabNames = listOf("云端服务", "桌面", "外观", "组件", "高级功能", "工具", "关于桌面", "常用")
        // 每个一级栏目的二级页；分段顺序与下面 when 里的分页顺序一一对应。
        // 只有一段的栏目（账号、工具）不显示二级 Tab，避免多出一行占地方。
        val subTabsByTab = listOf(
            emptyList(),
            listOf("布局", "底栏", "顶栏"),
            listOf("壁纸", "主题", "歌词", "屏幕"),
            listOf("应用容器", "导航卡片", "音乐卡片"),
            listOf("系统", "语音助手", "插件", "场景助手"),
            emptyList(),
            listOf("本机信息", "设备适配", "更新", "配置"),
            emptyList()
        )
        val intentNow = (ctx as? android.app.Activity)?.intent
        var tab by remember {
            mutableStateOf(
                (intentNow?.getIntExtra("tab", SettingsIndex.COMMON) ?: SettingsIndex.COMMON)
                    .coerceIn(0, tabNames.size - 1)
            )
        }
        var subTab by remember {
            mutableIntStateOf((intentNow?.getIntExtra("sub", 0) ?: 0).coerceAtLeast(0))
        }
        val setupRequest = FirstSetupNav.pending
        LaunchedEffect(setupRequest) {
            if (setupRequest) {
                FirstSetupNav.pending = false
                searchTerm = ""
                guideExpanded = true
                tab = SettingsIndex.COMMON
                subTab = 0
            }
        }
        val accessNavReq = ServiceAccessNav.request
        LaunchedEffect(accessNavReq) {
            if (ServiceAccessNav.consume()) {
                searchTerm = ""
                tab = 0
                subTab = 0
            }
        }
        val subNow = if (searchTerm.isBlank()) subTabsByTab.getOrElse(tab) { emptyList() } else emptyList()
        val curSub = subTab.coerceIn(0, (subNow.size - 1).coerceAtLeast(0))
        // 顶栏 / 底栏不透明度，0..100，改完回桌面即时生效
        var statusA by remember { mutableIntStateOf(Prefs.statusBarAlpha(ctx)) }
        var dockA by remember { mutableIntStateOf(Prefs.dockBarAlpha(ctx)) }

        val secSystem: @Composable () -> Unit = {
                Section(null) {
                    SettingRow(
                        title = "车机系统设置",
                        desc = "网络、显示、声音和原车功能",
                        state = "打开",
                        ok = false
                    ) {
                        if (!CarSettings.open(ctx)) {
                            Toast.makeText(ctx, "没有找到系统设置页", Toast.LENGTH_SHORT).show()
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    // 默认桌面：不再是"一键把自己设成默认"，而是弹一份装了的主屏幕列表，
                    // 想让原厂桌面回来就点原厂，想用本桌面就点本桌面。
                    var homePicker by remember { mutableStateOf(false) }
                    val curHome = remember(homeTick) { currentHomeLabel(ctx) }
                    SettingRow(
                        title = "默认桌面",
                        desc = if (isDefaultHome)
                            "现在开机进的是本桌面。点这里可以换回原厂或别的桌面"
                        else
                            "现在开机进的是「$curHome」，点这里换一个",
                        state = if (isDefaultHome) "本桌面" else curHome,
                        ok = isDefaultHome
                    ) {
                        homePicker = true
                    }
                    if (homePicker) {
                        HomePickerDialog(
                            ctx = ctx,
                            currentIsSelf = isDefaultHome,
                            onPick = { choice ->
                                homePicker = false
                                scope.launch {
                                    val done = withContext(Dispatchers.IO) {
                                        setDefaultHome(ctx, choice.pkg, choice.cls)
                                    }
                                    homeTick++
                                    if (done) {
                                        // 用户手动选了其他桌面就记住，开机不再自动抢回默认 HOME；
                                        // 选回本桌面则清掉记录，允许开机自愈继续生效
                                        Prefs.setHomeUserPin(
                                            ctx.applicationContext,
                                            if (choice.pkg == ctx.packageName) "" else choice.pkg
                                        )
                                        val name = if (choice.pkg == ctx.packageName) "本桌面" else choice.label
                                        Toast.makeText(
                                            ctx,
                                            "下次开机进「$name」",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            ctx,
                                            "自动设置没成功，打开系统设置手动选一下",
                                            Toast.LENGTH_LONG
                                        ).show()
                                        openHomeSettings(ctx)
                                    }
                                }
                            },
                            onOpenSystem = {
                                homePicker = false
                                openHomeSettings(ctx)
                            },
                            onDismiss = { homePicker = false }
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    SettingRow(
                        title = "通知使用权",
                        desc = if (notifOk) "已开启，可读取导航进度与正在播放" else "未开启，导航进度和音乐信息都读不到",
                        state = if (notifOk) "已开启" else "去开启",
                        ok = notifOk
                    ) {
                        NotifAccess.openSettings(ctx)
                    }
                }
        }

        val secContainer: @Composable () -> Unit = {
                Section(null) {
                    var containerOn by remember { mutableStateOf(Prefs.isContainerMode(ctx)) }
                    var capUi by remember { mutableStateOf(ContainerProbe.uiState(ctx)) }
                    LaunchedEffect(Unit) {
                        if (capUi == ContainerProbe.UiState.CHECKING) {
                            withContext(Dispatchers.IO) { ContainerProbe.probe(ctx) }
                            capUi = ContainerProbe.uiState(ctx)
                        }
                    }
                    val standard = ContainerProbe.isStandard(ctx)
                    val rootReady = ContainerProbe.isRootReady(ctx)
                    val (cw, ch) = DeviceProfile.containerWorkSize(ctx)
                    SettingRow(
                        title = "应用容器",
                        desc = when {
                            containerOn ->
                                "开：应用跑在 ${cw}×${ch} 的虚拟屏里，底部功能栏不会压到应用画面"
                            capUi == ContainerProbe.UiState.CHECKING ->
                                "正在检测当前系统能否无 Root 启动容器…"
                            standard ->
                                "检测通过：当前系统无需 Root 即可启用容器"
                            rooted != true && !rootReady ->
                                "检测到当前系统需要 Root 才能启动容器；未授权时应用一律全屏打开，桌面其它功能不受影响"
                            else ->
                                "关：应用全屏铺满，底部悬浮栏会盖住画面最下面一条"
                        },
                        state = when {
                            containerOn -> "已开启"
                            capUi == ContainerProbe.UiState.CHECKING -> "检测中"
                            standard -> "未开启（无需 Root）"
                            rooted == true || rootReady -> "未开启"
                            else -> "需 Root"
                        },
                        ok = containerOn
                    ) {
                        // 关闭容器不需要 root；开启时先按无 Root 能力检测结果决定是否申请 su
                        if (containerOn) {
                            containerOn = false
                            Prefs.setContainerMode(ctx, false)
                            Toast.makeText(ctx, "已关闭，应用恢复全屏启动", Toast.LENGTH_SHORT).show()
                        } else if (standard) {
                            containerOn = true
                            Prefs.setContainerMode(ctx, true)
                            Toast.makeText(ctx, "检测通过，当前系统无需 Root，容器已开启", Toast.LENGTH_SHORT).show()
                        } else if (rooted == true || rootReady) {
                            containerOn = true
                            Prefs.setContainerMode(ctx, true)
                            Toast.makeText(ctx, "已开启，回桌面点个应用试试", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(
                                ctx,
                                "检测到当前系统需要 Root，正在申请，屏幕弹授权框就点『允许』",
                                Toast.LENGTH_LONG
                            ).show()
                            scope.launch {
                                rooted = null
                                val standardNow = withContext(Dispatchers.IO) {
                                    ContainerProbe.isStandard(ctx) ||
                                        ContainerProbe.probe(ctx) == ContainerProbe.STATE_STANDARD
                                }
                                val r = if (standardNow) true else withContext(Dispatchers.IO) {
                                    RootShell.reset()
                                    RootShell.grant()
                                }
                                capUi = ContainerProbe.uiState(ctx)
                                rooted = r
                                when {
                                    standardNow -> {
                                        containerOn = true
                                        Prefs.setContainerMode(ctx, true)
                                        Toast.makeText(
                                            ctx,
                                            "检测通过，当前系统无需 Root，容器已开启",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    r -> {
                                        ContainerProbe.markRootGranted(ctx)
                                        capUi = ContainerProbe.uiState(ctx)
                                        containerOn = true
                                        Prefs.setContainerMode(ctx, true)
                                        Toast.makeText(
                                            ctx,
                                            "已拿到 root，容器已开启，回桌面点个应用试试",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    else -> {
                                        ContainerProbe.markRootFailed(ctx)
                                        capUi = ContainerProbe.uiState(ctx)
                                        Toast.makeText(
                                            ctx,
                                            "未授予 root 权限，应用容器暂时用不了；桌面其它功能照常",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    var injState by remember { mutableStateOf(PaneInject.OFF) }
            var probeRevision by remember { mutableIntStateOf(0) }
            LaunchedEffect(probeRevision) {
                injState = withContext(Dispatchers.IO) { PaneInject.state(ctx) }
            }
                    var injectDialog by remember { mutableStateOf(false) }
                    fun recheckInject() {
                        PaneInject.refresh()
                        probeRevision++
                        // 装补丁时会顺带把容器打开，这一行要跟着变
                        containerOn = Prefs.isContainerMode(ctx)
                    }
                    SettingRow(
                        title = "容器系统注入",
                        desc = when (injState) {
                            PaneInject.OFF ->
                                "关：不改系统启动逻辑。ROM 本来就能把应用留在虚拟屏上时用这个"
                            PaneInject.NO_MODULE ->
                                "缺补丁模块：点进去装一下，再去 LSPosed 启用、重启一次"
                            PaneInject.STALE ->
                                "补丁没生效：在 LSPosed 里启用「系统框架」作用域，然后重启一次"
                            else -> if (containerOn) {
                                "已生效：容器里的页面不会再被搬回主屏"
                            } else {
                                "已生效；不过当前没开容器，实际用不上"
                            }
                        },
                        state = when (injState) {
                            PaneInject.OFF -> "已关闭"
                            PaneInject.NO_MODULE -> "缺模块"
                            PaneInject.STALE -> "未生效"
                            else -> "已生效"
                        },
                        ok = injState == PaneInject.READY
                    ) {
                        if (injState == PaneInject.OFF) {
                            Prefs.setPaneInject(ctx, true)
                            recheckInject()
                            Toast.makeText(ctx, "已开启，补丁逻辑马上生效", Toast.LENGTH_SHORT).show()
                        } else {
                            injectDialog = true
                        }
                    }
                    if (injectDialog) {
                        PaneInjectDialog(
                            state = injState,
                            onChanged = { recheckInject() },
                            onDismiss = { injectDialog = false; recheckInject() }
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    var launchPicker by remember { mutableStateOf(false) }
                    val modeCount = remember(launchPicker) {
                        com.example.carlauncher.data.AppRepository.load(ctx)
                            .count { com.example.carlauncher.data.Prefs.launchMode(ctx, it.packageName) != com.example.carlauncher.data.Prefs.MODE_AUTO }
                    }
                    SettingRow(
                        title = "应用启动方式",
                        desc = if (modeCount == 0)
                            "默认按容器打开。某些应用放不进容器时，在这里单独指定"
                        else
                            "已单独指定 $modeCount 个应用",
                        state = "设置",
                        ok = modeCount > 0
                    ) {
                        launchPicker = true
                    }
                    if (launchPicker) {
                        LaunchModeDialog(onDismiss = { launchPicker = false })
                    }
                    Spacer(Modifier.height(10.dp))
                    var containerPicker by remember { mutableStateOf(false) }
                    var containerName by remember { mutableStateOf("读取中…") }
                    // 取应用名要扫一遍安装列表，别在主线程干，否则整页空白一瞬
                    LaunchedEffect(containerPicker) {
                        containerName = withContext(Dispatchers.IO) { containerAppLabel(ctx) }
                    }
                    SettingRow(
                        title = "容器默认应用",
                        desc = "首页容器默认打开的应用，可选百度/高德地图；选地图时同步设为默认导航。切页收起来，回首页原样摆回",
                        state = containerName,
                        ok = true
                    ) {
                        containerPicker = true
                    }
                    if (containerPicker) {
                        ContainerAppDialog(onDismiss = { containerPicker = false })
                    }
                }
        }

        val secTheme: @Composable () -> Unit = {
                Section(null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ModeChip("自动", mode == ThemeMode.AUTO, Modifier.weight(1f)) {
                            mode = ThemeMode.AUTO
                            ThemePrefs.setMode(ctx, ThemeMode.AUTO)
                            ThemeSignal.notifyChanged()
                        }
                        ModeChip("浅色", mode == ThemeMode.LIGHT, Modifier.weight(1f)) {
                            mode = ThemeMode.LIGHT
                            ThemePrefs.setMode(ctx, ThemeMode.LIGHT)
                            ThemeSignal.notifyChanged()
                        }
                        ModeChip("深色", mode == ThemeMode.DARK, Modifier.weight(1f)) {
                            mode = ThemeMode.DARK
                            ThemePrefs.setMode(ctx, ThemeMode.DARK)
                            ThemeSignal.notifyChanged()
                        }
                    }
                    if (mode == ThemeMode.AUTO) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "按当地日出日落自动过渡",
                            color = t.textTertiary,
                            fontSize = 13.sp
                        )
                    }

                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "UI 主题",
                        color = t.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(8.dp))
                    // 两套内置版式（经典桌面 / 旧版桌面）之外，主题包也能声明自己的版式。
                    // 名字和效果图按 id 取，主题包带了 preview 就用它自己的缩略图。
                    // 每行 3 个：装到第 4 套包也不会把卡片挤成一条缝。
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ThemeStore.uiThemes().chunked(3).forEach { chunk ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                chunk.forEach { th ->
                                    val preview = when (th.id) {
                                        ThemeSky.id -> com.example.carlauncher.R.drawable.theme_preview_legacy
                                        ThemeByd.id -> com.example.carlauncher.R.drawable.theme_preview_byd
                                        else -> 0
                                    }
                                    ThemePreviewCard(
                                        name = th.name,
                                        previewId = preview,
                                        previewPath = th.preview,
                                        selected = themeId == th.id,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        themeId = th.id
                                        ThemePrefs.setTheme(ctx, th.id)
                                        // 主题包自带壁纸的话顺手铺上；纯色板主题不碰用户的壁纸
                                        if (ThemePackage.applyWallpaper(ctx, th)) {
                                            Toast.makeText(ctx, "已换上「${th.name}」自带壁纸", Toast.LENGTH_SHORT).show()
                                        }
                                        ThemeSignal.notifyChanged()
                                    }
                                }
                                repeat(3 - chunk.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = when (themeId) {
                            ThemeByd.id -> "左上角显示大时钟，底部横排卡片可左右滑动。"
                            ThemeSky.id -> "左侧放应用，右侧竖排卡片，左右滑动可切换页面。"
                            else -> "主题包版式：容器朝哪边、卡片竖排还是横排、菜单栏是否悬浮，都由主题包声明"
                        },
                        color = t.textTertiary,
                        fontSize = 13.sp
                    )

                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("导入主题包", color = t.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "选一个 .cltheme（zip：theme.json + images/），尺寸、体积、对比度先验一遍，通过就出现在上面这排；没有文件选择器的机器把包放进 /sdcard/CarLauncher/themes/ 重开桌面即可",
                                color = t.textTertiary,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        ModeChip("选文件", false, Modifier) {
                            // 有些车机 ROM 把系统文件选择器裁掉了，这一下会直接抛没 handler
                            runCatching { pickThemePack.launch(arrayOf("*/*")) }.onFailure {
                                Toast.makeText(
                                    ctx,
                                    "本机没有文件选择器：把 .cltheme 放到 /sdcard/CarLauncher/themes/ 下，重开桌面会自动装",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }

                    // 已装的主题包：装得上就要卸得掉，否则用户只能拿文件管理器去删目录
                    val packs = remember(packTick) { ThemePackage.installed() }
                    if (packs.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "已装主题包",
                            color = t.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            packs.forEach { p ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            p.name,
                                            color = t.textPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            "${if (p.role == ThemeRole.UI) "界面主题" else "颜色主题"} · ${sizeText(p.bytes)}" +
                                                (if (p.icons > 0) " · ${p.icons} 个图标" else "") +
                                                " · ${p.id}",
                                            color = t.textTertiary,
                                            fontSize = 12.sp
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    val confirming = confirmDel == p.id
                                    ModeChip(
                                        if (confirming) "确认删掉" else "删除",
                                        confirming,
                                        Modifier.width(112.dp)
                                    ) {
                                        if (!confirming) {
                                            confirmDel = p.id
                                        } else {
                                            confirmDel = null
                                            val hadWall = ThemeStore.all().firstOrNull { it.id == p.id }?.images != null
                                            val ok = ThemePackage.remove(ctx, p.id)
                                            // 删除正在使用的主题包后回到经典桌面。
                                            if (ok && themeId == p.id) {
                                                themeId = ThemeByd.id
                                                ThemePrefs.setTheme(ctx, themeId)
                                                // 包里的壁纸文件跟着包一起删了，uri 留着只会读到空：
                                                // 清掉偏好，回到内置壁纸
                                                if (hadWall) Wallpaper.clear(ctx)
                                            }
                                            if (ThemeStore.colorThemes().none { it.id == colorId }) {
                                                val first = ThemeStore.colorThemes().firstOrNull()?.id ?: "jade"
                                                colorId = first
                                                ThemePrefs.setColorTheme(ctx, first)
                                            }
                                            packTick++
                                            ThemeSignal.notifyChanged()
                                            Toast.makeText(
                                                ctx,
                                                if (ok) "已卸载「${p.name}」" else "删不掉，可能被别的程序占着",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "颜色主题",
                        color = t.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(8.dp))
                    // 颜色主题现在由 assets/themes/*.json 决定，数量不固定，所以按每行 4 个折行，
                    // 最后一行用空 Spacer 补齐，免得两个 chip 被拉成半屏宽。
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeStore.colorThemes().chunked(4).forEach { chunk ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                chunk.forEach { th ->
                                    val isFollow = th.id == WallpaperSeed.FOLLOW_ID
                                    ModeChip(
                                        th.name,
                                        colorId == th.id,
                                        Modifier.weight(1f),
                                        dot = if (isFollow) followSwatch else th.swatch(night = false)
                                    ) {
                                        colorId = th.id
                                        ThemePrefs.setColorTheme(ctx, th.id)
                                        ThemeSignal.notifyChanged()
                                        if (isFollow) {
                                            importScope.launch {
                                                withContext(Dispatchers.IO) {
                                                    runCatching { WallpaperSeed.warmFollow(ctx) }
                                                }
                                            }
                                        }
                                    }
                                }
                                repeat(4 - chunk.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    val uiNow = ThemeStore.uiThemes().firstOrNull { it.id == themeId }
                    val ownColor = uiNow?.colorPolicy == ColorPolicy.OWN
                    val followNow = colorId == WallpaperSeed.FOLLOW_ID
                    Text(
                        text = when {
                            ownColor ->
                                "当前「${uiNow?.name}」自己管配色：主题包里写了 colorPolicy=own，这里选什么都只影响将来换的主题"
                            followNow ->
                                "跟随系统：按当前显示的壁纸主色自动生成日/夜配色，换壁纸、主题自带壁纸或动态壁纸变化后自动更新；版式不动"
                            else ->
                                "只换强调色与底色，版式不动；文字深浅按实际底色亮度自动选择，并按对比度校正（正文 ≥4.5:1，图标/辅助文字 ≥3:1）"
                        },
                        color = if (ownColor || followNow) t.accent else t.textTertiary,
                        fontSize = 13.sp
                    )

                    // 从壁纸取色：一张壁纸给一个种子色，其余交给和手写主题同一套算法。
                    // 生成的是 themes/auto.json，所以它之后就是一个普通颜色主题，能删能改。
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "从壁纸取色",
                                color = t.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "按当前壁纸的主色生成并固定一套配色，落在 themes/auto.json；换壁纸后不会自动变，需要自动跟随时选上面的「跟随系统」",
                                color = t.textTertiary,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        ModeChip(
                            if (seeding) "取色中…" else "取当前壁纸",
                            colorId == WallpaperSeed.ID,
                            Modifier.width(150.dp)
                        ) {
                            if (!seeding) {
                                seeding = true
                                importScope.launch {
                                    val made = withContext(Dispatchers.IO) { WallpaperSeed.generate(ctx) }
                                    seeding = false
                                    if (made == null) {
                                        Toast.makeText(
                                            ctx,
                                            "这张壁纸取不到主色（没设壁纸，或者画面太素）",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        colorId = made.id
                                        ThemePrefs.setColorTheme(ctx, made.id)
                                        packTick++
                                        ThemeSignal.notifyChanged()
                                        Toast.makeText(ctx, "已按壁纸生成「${made.name}」", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    }
                }
        }

        // 与应用页共用离散档位和默认点。
        // 拖动先更新预览，松手再写入偏好并通知其他页面。
        val appIconDp = remember(ctx, AppIconSignal.version.value) { Prefs.appIconDp(ctx) }
        var fontLv by remember { mutableIntStateOf(Prefs.fontScaleLevel(ctx)) }
        var previewIcon by remember(ctx, appIconDp) { mutableIntStateOf(appIconDp) }

        val deskPrefs = remember(ctx) { ctx.getSharedPreferences("home_presentation", 0) }
        var minimal by remember { mutableStateOf(deskPrefs.getBoolean("minimal", false)) }
        val oldIcon = remember { appIconDp }
        val oldFont = remember { fontLv }
        val oldMinimal = remember { minimal }
        val secLayout: @Composable () -> Unit = {
            Section(null) {
                val scene = SceneClockPreference.active(settings = true)
                if (scene != null) {
                    var hidden by remember(scene) { mutableStateOf(SceneClockPreference.hidden(ctx, scene)) }
                    SettingRow("此壁纸显示桌面时钟", "壁纸自带时间时可关闭，只影响当前这张山野动态壁纸",
                        if (hidden) "已关闭" else "已开启", !hidden, toggle = true) {
                        SceneClockPreference.toggle(ctx, scene)
                        hidden = SceneClockPreference.hidden(ctx, scene)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                WeatherAccessRow()
                Spacer(Modifier.height(8.dp))
                SettingRow("极简桌面", "轻点桌面空白处切换卡片，保留时钟和底栏",
                    if (minimal) "已开启" else "已关闭", minimal, toggle = true) {
                    minimal = !minimal
                    deskPrefs.edit().putBoolean("minimal", minimal).apply()
                }
                Spacer(Modifier.height(10.dp))
                DrawerIconSlider(
                    iconDp = previewIcon, ink = t.textPrimary, label = "应用图标",
                    modifier = Modifier.fillMaxWidth().searchTarget("应用图标"),
                    onPreview = { previewIcon = it },
                    onSave = {
                        if (previewIcon != appIconDp) {
                            Prefs.setAppIconDp(ctx, previewIcon)
                            AppIconSignal.bump()
                        }
                    }
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "调整图标大小和每行应用数量",
                    color = t.textTertiary,
                    fontSize = 13.sp
                )

                Spacer(Modifier.height(16.dp))
                Text(
                    text = "字体样式",
                    color = t.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "标准", 1 to "偏大", 2 to "特大").forEach { (lv, label) ->
                        ModeChip(label, fontLv == lv, Modifier.weight(1f)) {
                            fontLv = lv
                            Prefs.setFontScale(ctx, lv)
                            FontSignal.set(lv)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "预览  ·  山野桌面   12:36   星期三",
                    color = t.textSecondary,
                    fontSize = 16.sp
                )
                if (minimal != oldMinimal || oldIcon != appIconDp || oldFont != fontLv) {
                    SettingRow("撤销本次布局调整", "恢复进入设置时的图标、字体和极简模式", "还原", true) {
                        fontLv = oldFont
                        minimal = oldMinimal
                        Prefs.setAppIconDp(ctx, oldIcon)
                        Prefs.setFontScale(ctx, oldFont)
                        deskPrefs.edit().putBoolean("minimal", oldMinimal).apply()
                        AppIconSignal.bump()
                        FontSignal.set(oldFont)
                    }
                }

                // 页面版式：首页 / 音乐页 / 应用页是同一套模型 —— 都是格子上的元素，
                // 只是默认摆法不同。所以设置里只留"进编辑"和"全部复原"两个动作，
                // 不再为每一页各开一套（那是三份一样的按钮，用户还得记哪一页归哪一行）。
                Spacer(Modifier.height(16.dp))
                val P = com.example.carlauncher.ui.home.PageLayouts
                var anyLayout by remember {
                    mutableStateOf(
                        Prefs.pageLayoutRaw(ctx, P.HOME).isNotBlank() ||
                            Prefs.pageLayoutRaw(ctx, P.MUSIC).isNotBlank() ||
                            Prefs.pageLayoutRaw(ctx, P.APPS).isNotBlank()
                    )
                }
                Text(
                    text = "页面版式",
                    color = t.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                SettingRow(
                    title = "编辑页面布局",
                    desc = "拖动卡片和容器、改大小、增删元素；首页从这边进，音乐页和应用页在该页两指张合就能进",
                    state = "编辑",
                    ok = true
                ) {
                    com.example.carlauncher.ui.home.LayoutEdit.request()
                    onBack()
                }
                if (anyLayout) {
                    Spacer(Modifier.height(8.dp))
                    SettingRow(
                        title = "恢复主题版式",
                        desc = "三页一起退回主题默认摆法；只想复原当前这一页，用编辑层里的「本页复原」",
                        state = "重置",
                        ok = false
                    ) {
                        listOf(P.HOME, P.MUSIC, P.APPS).forEach { pg ->
                            P.clear(ctx, pg)
                            com.example.carlauncher.ui.home.PageLayoutsRuntime.reload(ctx, pg)
                        }
                        anyLayout = false
                    }
                }
            }
        }

        // 当前生效的两张壁纸缩略图。Wallpaper.version 在换图/清除时会自增，
        // 所以这里选完图立刻就能看到新缩略图，不用退出重进设置页。
        val wallVer = Wallpaper.version.value
        val dayThumb by produceState<ImageBitmap?>(null, wallVer) {
            value = withContext(Dispatchers.IO) { Wallpaper.thumb(ctx, false)?.asImageBitmap() }
        }
        val nightThumb by produceState<ImageBitmap?>(null, wallVer) {
            value = withContext(Dispatchers.IO) { Wallpaper.thumb(ctx, true)?.asImageBitmap() }
        }

        val secWall: @Composable () -> Unit = {
                Section(null) {
                    val hasDayWall = remember(wallVer) {
                        Wallpaper.hasWallpaper(ctx, false) || !Wallpaper.dynamicPath(ctx, false).isNullOrBlank()
                    }
                    val hasNightWall = remember(wallVer) {
                        Wallpaper.hasWallpaper(ctx, true) || !Wallpaper.dynamicPath(ctx, true).isNullOrBlank()
                    }
                    val liveWall = remember(wallVer) { Wallpaper.isSystemLive(ctx) }
                    val lakeStill = remember(wallVer) { Wallpaper.lakeStill(ctx) }
                    // 日、夜两张分开管；点任意一张都进入壁纸管理，可导入静态/动态壁纸与实况 JPG。
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        WallCard(
                            title = "日间壁纸",
                            sub = "点击管理壁纸",
                            thumb = dayThumb,
                            night = false,
                            modifier = Modifier.weight(1f)
                        ) {
                            wallManagerOpen = true
                        }
                        WallCard(
                            title = "夜间壁纸",
                            sub = "点击管理壁纸",
                            thumb = nightThumb,
                            night = true,
                            modifier = Modifier.weight(1f)
                        ) {
                            wallManagerOpen = true
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    SettingRow(
                        title = "本地壁纸管理",
                        desc = "静态图片、动态视频分库管理；支持相册与 U 盘扫描、实况 JPG 导入、日/夜独立槽位",
                        state = "打开",
                        ok = true
                    ) {
                        wallManagerOpen = true
                    }
                    if (lakeStill) {
                        Spacer(Modifier.height(10.dp))
                        SettingRow(
                            title = "山野 · 栖湖",
                            desc = "静态背景随桌面切换日夜，关闭后恢复之前的壁纸",
                            state = "关闭",
                            ok = true
                        ) { Wallpaper.setLakeStill(ctx, false) }
                    } else if (hasDayWall || hasNightWall || liveWall) {
                        Spacer(Modifier.height(10.dp))
                        SettingRow(
                            title = "恢复默认背景",
                            desc = "清掉自己选的两张，退回主题自带的日/夜壁纸",
                            state = "清除",
                            ok = false
                        ) {
                            Wallpaper.clear(ctx)
                        }
                    }
                }
        }

        // 首页右上导航卡的三套样式：选完回桌面立刻生效，不用重启。
        // 桌面上那张卡顶部的小圆点也能切，两边改的是同一个值。
        var navCardStyle by remember { mutableStateOf(Prefs.navCardStyle(ctx)) }

        val secCard: @Composable () -> Unit = {
                Section(null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ModeChip("路线卡", navCardStyle == Prefs.NAV_CARD_A, Modifier.weight(1f)) {
                            navCardStyle = Prefs.NAV_CARD_A
                            Prefs.setNavCardStyle(ctx, Prefs.NAV_CARD_A)
                        }
                        ModeChip("通勤卡", navCardStyle == Prefs.NAV_CARD_B, Modifier.weight(1f)) {
                            navCardStyle = Prefs.NAV_CARD_B
                            Prefs.setNavCardStyle(ctx, Prefs.NAV_CARD_B)
                        }
                        ModeChip("分区卡", navCardStyle == Prefs.NAV_CARD_C, Modifier.weight(1f)) {
                            navCardStyle = Prefs.NAV_CARD_C
                            Prefs.setNavCardStyle(ctx, Prefs.NAV_CARD_C)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = when (navCardStyle) {
                            Prefs.NAV_CARD_A ->
                                "路线卡：顶部一个设置按钮，中间大箭头配目的地，底部三个图标"
                            Prefs.NAV_CARD_C ->
                                "分区卡：上半浅绿色块放目的地，下半放三个快捷去向"
                            else ->
                                "通勤卡：顶部搜索框，中间回家、公司两块，底部加油站等途中入口"
                        },
                        color = t.textTertiary,
                        fontSize = 13.sp
                    )
                }
        }

        // 底栏：整条 Dock 的布局（有哪些格、怎么排）在桌面上拖，这里只给入口和说明。
        // 之前是"选几个 + 勾应用"的面板，换成了可拖拽的 Dock，进来对着列表猜反而难懂。
        var dockSlots by remember {
            mutableStateOf(com.example.carlauncher.data.DockLayout.load(ctx))
        }
        var dockAddDialog by remember { mutableStateOf(false) }

        val secDock: @Composable () -> Unit = {
            Section(null) {
                SettingRow(
                    title = "Dock 布局",
                    desc = "长按底栏任意图标进入编辑：拖着换位置（可以拖到中间或右侧），× 移除，+ 添加；双击齿轮直接进车机系统设置",
                    state = "${dockSlots.size} 格",
                    ok = dockSlots.any { it.kind == com.example.carlauncher.data.DockKind.APP }
                ) {
                    dockAddDialog = true
                }
                if (dockAddDialog) {
                    DockAddDialog(
                        slots = dockSlots,
                        maxSlots = com.example.carlauncher.data.DockLayout.MAX_SLOTS,
                        onAdd = { pkg ->
                            val next = com.example.carlauncher.data.DockLayout.addApp(dockSlots, pkg)
                            if (next != dockSlots) {
                                dockSlots = next
                                com.example.carlauncher.data.DockLayout.save(ctx, next)
                                DockSignal.bump()
                            }
                        },
                        onAddFunction = { kind ->
                            val next =
                                com.example.carlauncher.data.DockLayout.addFunction(dockSlots, kind)
                            if (next != dockSlots) {
                                dockSlots = next
                                com.example.carlauncher.data.DockLayout.save(ctx, next)
                                DockSignal.bump()
                            }
                        },
                        onDismiss = { dockAddDialog = false }
                    )
                }
                Spacer(Modifier.height(12.dp))
                SliderRow(
                    label = "底栏不透明度",
                    value = dockA / 100f,
                    valueText = "$dockA%",
                    onValue = {
                        dockA = (it * 100).toInt().coerceIn(0, 100)
                        Prefs.setDockBarAlpha(ctx, dockA)
                        BarSignal.bump()
                    }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "磨砂主题下控制底栏深色遮罩的浓度：0% 只保留模糊壁纸，100% 接近纯色底。拖动即时生效",
                    color = t.textTertiary,
                    fontSize = 13.sp
                )
            }
        }

        val secTopBar: @Composable () -> Unit = {
            Section(null) {
                SliderRow(
                    label = "顶栏不透明度",
                    value = statusA / 100f,
                    valueText = "$statusA%",
                    onValue = {
                        statusA = (it * 100).toInt().coerceIn(0, 100)
                        Prefs.setStatusBarAlpha(ctx, statusA)
                        BarSignal.bump()
                    }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "0% 完全透出壁纸，100% 是纯色底。拖动即时生效",
                    color = t.textTertiary,
                    fontSize = 13.sp
                )

                // ---- 顶栏负载读数 ----
                // 三项单独开关：720p 屏上三个都开要吃掉两百来像素，有人只要 CPU、
                // 有人嫌顶栏花，就别替他决定。读数本身是每 2 秒采一次，很轻。
                Spacer(Modifier.height(20.dp))
                var metricTick by remember { mutableIntStateOf(0) }
                val cpuOn = remember(metricTick) { Prefs.showCpu(ctx) }
                val memOn = remember(metricTick) { Prefs.showMem(ctx) }
                val gpuOn = remember(metricTick) { Prefs.showGpu(ctx) }

                SettingRow(
                    title = "显示 CPU 占用",
                    desc = if (cpuOn) {
                        "顶栏中间显示整机 CPU 使用率，70% 变黄、88% 变红"
                    } else {
                        "顶栏不显示 CPU 读数"
                    },
                    state = if (cpuOn) "已显示" else "已隐藏",
                    ok = cpuOn,
                    toggle = true
                ) {
                    Prefs.setShowCpu(ctx, !cpuOn)
                    metricTick++
                    BarSignal.bump()
                }
                Spacer(Modifier.height(10.dp))
                SettingRow(
                    title = "显示内存占用",
                    desc = if (memOn) {
                        "顶栏显示系统内存使用率，口径是「已用 ÷ 总内存」"
                    } else {
                        "顶栏不显示内存读数"
                    },
                    state = if (memOn) "已显示" else "已隐藏",
                    ok = memOn,
                    toggle = true
                ) {
                    Prefs.setShowMem(ctx, !memOn)
                    metricTick++
                    BarSignal.bump()
                }
                Spacer(Modifier.height(10.dp))
                SettingRow(
                    title = "显示 GPU 占用",
                    desc = if (gpuOn) {
                        "读 Mali 的 gpu_utilisation 节点；读不到时顶栏画成「GPU —」，不会瞎报数字"
                    } else {
                        "顶栏不显示 GPU 读数"
                    },
                    state = if (gpuOn) "已显示" else "已隐藏",
                    ok = gpuOn,
                    toggle = true
                ) {
                    Prefs.setShowGpu(ctx, !gpuOn)
                    com.example.carlauncher.util.SysLoad.invalidateGpu()
                    metricTick++
                    BarSignal.bump()
                }
                Spacer(Modifier.height(10.dp))
                Box(Modifier.height(1.dp).fillMaxWidth().background(t.hairline))
                Spacer(Modifier.height(14.dp))
                // ---- 运行中的应用入口 ----
                // 这是桌面自己的能力（点一下切应用、长按结束），跟主题无关：
                // 所有主题都在时间右边挂这枚键。不想多一枚图标的人可以关掉。
                val runOn = remember(metricTick) { Prefs.showRunning(ctx) }
                SettingRow(
                    title = "显示运行中的应用",
                    desc = if (runOn) {
                        "顶栏时间右边挂一枚图层键：点开列出正在跑的应用，点一下切过去、长按结束"
                    } else {
                        "顶栏不显示这枚入口，运行中的应用仍然可以在应用页里找到"
                    },
                    state = if (runOn) "已显示" else "已隐藏",
                    ok = runOn,
                    toggle = true
                ) {
                    Prefs.setShowRunning(ctx, !runOn)
                    metricTick++
                    BarSignal.bump()
                }
            }
        }

        // 歌词样式：字号三档 + 时间轴偏移。外观那一栏管"长什么样"，所以放这里
        var lyricLv by remember { mutableIntStateOf(Prefs.lyricScaleLevel(ctx)) }
        var lyricOff by remember { mutableIntStateOf(Prefs.lyricOffsetMs(ctx)) }
        val secLyric: @Composable () -> Unit = {
            Section(null) {
                LyricConsent()
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "小", 1 to "标准", 2 to "大").forEach { (lv, label) ->
                        ModeChip(label, lyricLv == lv, Modifier.weight(1f)) {
                            lyricLv = lv
                            Prefs.setLyricScale(ctx, lv)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "播放页滚动歌词的字号。行高不变，几档之间不会挤行",
                    color = t.textTertiary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(16.dp))
                // 各家 LRC 的轴不一样，同一首歌换个词源能差半秒；用户自己拧一下最省事
                SliderRow(
                    label = "时间轴偏移",
                    value = (lyricOff + 2000) / 4000f,
                    valueText = when {
                        lyricOff > 0 -> "+${"%.1f".format(lyricOff / 1000f)}s 提前"
                        lyricOff < 0 -> "${"%.1f".format(lyricOff / 1000f)}s 推后"
                        else -> "对齐"
                    },
                    onValue = {
                        // 滑条 0..1 映射到 -2000..+2000ms，按 100ms 取整
                        val ms = (((it * 4000f) - 2000f) / 100f).toInt() * 100
                        lyricOff = ms
                        Prefs.setLyricOffsetMs(ctx, ms)
                        MediaRepo.refreshAsync(ctx)
                    }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "歌词比人声慢就往右拧（提前），快就往左拧（推后）。100ms 一档",
                    color = t.textTertiary,
                    fontSize = 13.sp
                )
            }
        }

        // 插件＝独立安装的应用，通过广播向桌面报"我有哪些卡、现在是什么数据"。
        // 桌面只负责发现、限长、缓存和画卡。这里三件事：重扫、看清单、启停。
        // 停用只作用在桌面侧，不清首页布局：卡留在原位，显示"插件已停用"，
        // 再打开时数据和位置都还在。
        val secPlugin: @Composable () -> Unit = {
            val list = CardPlugins.packs.values.sortedBy { it.name }
            Section(null) {
                SettingRow(
                    title = "重新扫描插件",
                    desc = "向已安装的插件再要一遍清单；装、卸、更新插件时桌面也会自动重扫",
                    state = if (list.isEmpty()) "没有插件" else "${list.size} 个插件",
                    ok = list.isNotEmpty()
                ) {
                    CardPlugins.refresh(ctx)
                    Toast.makeText(ctx, "已向所有插件发出扫描", Toast.LENGTH_SHORT).show()
                }
            }
            if (list.isEmpty()) {
                Section("已安装插件") {
                    Text(
                        text = "还没有插件。安装后可在这里管理，支持桌面卡片的插件会出现在「添加元素」里。",
                        color = LocalTokens.current.textTertiary,
                        fontSize = 14.sp
                    )
                }
            }
            list.forEach { p ->
                val on = CardPlugins.isEnabled(p.pkg)
                Section(p.name) {
                    SettingRow(
                        title = "启用插件",
                        desc = "${p.pkg} · ${p.version.ifBlank { "版本未知" }}" +
                            if (p.pageCards.isEmpty()) "" else " · ${p.pageCards.size} 张桌面卡片",
                        state = if (on) "已启用" else "已停用",
                        ok = on
                    ) {
                        CardPlugins.setEnabled(ctx, p.pkg, !on)
                        Toast.makeText(
                            ctx,
                            if (!on) "已启用「${p.name}」" else "已停用「${p.name}」",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    CardPlugins.healthOf(p.pkg)?.let { h ->
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = "插件健康：${h.summary()}",
                            color = LocalTokens.current.textTertiary,
                            fontSize = 13.sp
                        )
                    }
                    if (p.pkg == "com.example.carlauncher") {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "车况数据桥：${BuiltinPlugin.bridgeStatus.summary()}",
                            color = LocalTokens.current.textTertiary,
                            fontSize = 13.sp
                        )
                        val trafficSnap by com.example.carlauncher.nav.TrafficRepo.state.collectAsState()
                        val navNow = com.example.carlauncher.nav.NavEngine.current(ctx)
                        if (navNow?.id == com.example.carlauncher.nav.NavApp.BAIDU_AUTO.id) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = "百度路况接入：${com.example.carlauncher.nav.BaiduTrafficSource.describe(trafficSnap)}",
                                color = LocalTokens.current.textTertiary,
                                fontSize = 13.sp
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "路况红绿灯：高德免 Root；百度需默认导航为百度地图汽车版、已授予 Root 权限，" +
                                "且仅导航中（含后台导航）提供红绿灯与路况，不支持无目的地巡航。" +
                                "缺少授权或服务不可用时无法获取路况。",
                            color = LocalTokens.current.textTertiary,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        var demoMode by remember { mutableStateOf(com.example.carlauncher.nav.NavDemoInjector.mode) }
                        Text(
                            text = "导航演示注入：直接写入与高德广播同构的模拟数据，不依赖高德/Root。" +
                                "导航演示循环展示转向、次级引导、环岛、到达、车道、红绿灯、限速/电子眼与路况分段；" +
                                "巡航演示展示巡航道路、车速、车道与信号灯。" +
                                if (demoMode != com.example.carlauncher.nav.NavDemoInjector.Mode.OFF)
                                    " 当前：${demoMode.label}" else "",
                            color = LocalTokens.current.textTertiary,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionChip(
                                (if (demoMode == com.example.carlauncher.nav.NavDemoInjector.Mode.NAV) "✓ " else "") +
                                    "导航演示"
                            ) {
                                val target = if (demoMode == com.example.carlauncher.nav.NavDemoInjector.Mode.NAV)
                                    com.example.carlauncher.nav.NavDemoInjector.Mode.OFF
                                else com.example.carlauncher.nav.NavDemoInjector.Mode.NAV
                                com.example.carlauncher.nav.NavDemoInjector.start(ctx, target)
                                demoMode = com.example.carlauncher.nav.NavDemoInjector.mode
                                Toast.makeText(
                                    ctx,
                                    if (demoMode == com.example.carlauncher.nav.NavDemoInjector.Mode.OFF)
                                        "已停止导航演示" else "已开始导航演示",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            ActionChip(
                                (if (demoMode == com.example.carlauncher.nav.NavDemoInjector.Mode.CRUISE) "✓ " else "") +
                                    "巡航演示"
                            ) {
                                val target = if (demoMode == com.example.carlauncher.nav.NavDemoInjector.Mode.CRUISE)
                                    com.example.carlauncher.nav.NavDemoInjector.Mode.OFF
                                else com.example.carlauncher.nav.NavDemoInjector.Mode.CRUISE
                                com.example.carlauncher.nav.NavDemoInjector.start(ctx, target)
                                demoMode = com.example.carlauncher.nav.NavDemoInjector.mode
                                Toast.makeText(
                                    ctx,
                                    if (demoMode == com.example.carlauncher.nav.NavDemoInjector.Mode.OFF)
                                        "已停止巡航演示" else "已开始巡航演示",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            if (demoMode != com.example.carlauncher.nav.NavDemoInjector.Mode.OFF) {
                                ActionChip("停止演示") {
                                    com.example.carlauncher.nav.NavDemoInjector.stop()
                                    demoMode = com.example.carlauncher.nav.NavDemoInjector.mode
                                    Toast.makeText(ctx, "已停止导航演示", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                    if (p.supportsAutostart) {
                        val auto = CardPlugins.isAutostart(p.pkg)
                        Spacer(Modifier.height(6.dp))
                        SettingRow(
                            title = "开机自启",
                            desc = "开机后由桌面自动唤醒该插件，无需先手动打开",
                            state = if (auto) "已开启" else "未开启",
                            ok = auto,
                            toggle = true
                        ) {
                            CardPlugins.setAutostart(ctx, p.pkg, !auto)
                            Toast.makeText(
                                ctx,
                                if (!auto) "已开启「${p.name}」开机自启" else "已关闭「${p.name}」开机自启",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    // v3：插件在清单里声明 settings，这里自动生成表单；修改后持久化并广播 ACTION_CONFIG 回插件
                    val specs = CardPlugins.settingsOf(p.pkg)
                    if (specs.isNotEmpty()) {
                        var settingsTick by remember(p.pkg) { mutableIntStateOf(0) }
                        @Suppress("UNUSED_VARIABLE") val refresh = settingsTick
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "插件设置",
                            color = LocalTokens.current.textTertiary,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        specs.forEach { spec ->
                            val cur = CardPlugins.settingValue(ctx, p.pkg, spec)
                            when (spec.type) {
                                "toggle" -> {
                                    val onValue = cur == "true"
                                    SettingRow(
                                        title = spec.label,
                                        desc = "插件声明设置 · ${spec.key}",
                                        state = if (onValue) "已开启" else "已关闭",
                                        ok = onValue,
                                        toggle = true
                                    ) {
                                        CardPlugins.setSettingValue(ctx, p.pkg, spec, if (onValue) "false" else "true")
                                        settingsTick++
                                    }
                                    Spacer(Modifier.height(4.dp))
                                }
                                "choice" -> {
                                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        Text(spec.label, color = LocalTokens.current.textPrimary, fontSize = 15.sp)
                                        Spacer(Modifier.height(6.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            spec.options.take(6).forEach { opt ->
                                                ActionChip((if (cur == opt) "✓ " else "") + opt) {
                                                    CardPlugins.setSettingValue(ctx, p.pkg, spec, opt)
                                                    settingsTick++
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                }
                                else -> {
                                    var textDraft by remember(p.pkg, spec.key, settingsTick) { mutableStateOf(cur) }
                                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        Text(spec.label, color = LocalTokens.current.textPrimary, fontSize = 15.sp)
                                        Spacer(Modifier.height(6.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Box(
                                                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(10.dp))
                                                    .background(LocalTokens.current.textPrimary.copy(alpha = 0.05f))
                                                    .padding(horizontal = 12.dp),
                                                contentAlignment = Alignment.CenterStart
                                            ) {
                                                if (textDraft.isEmpty()) {
                                                    Text("未设置", color = LocalTokens.current.textTertiary, fontSize = 14.sp)
                                                }
                                                BasicTextField(
                                                    value = textDraft,
                                                    onValueChange = { if (it.length <= 24) textDraft = it },
                                                    singleLine = true,
                                                    textStyle = androidx.compose.ui.text.TextStyle(
                                                        color = LocalTokens.current.textPrimary,
                                                        fontSize = 14.sp
                                                    ),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                            ActionChip("保存") {
                                                CardPlugins.setSettingValue(ctx, p.pkg, spec, textDraft)
                                                settingsTick++
                                                Toast.makeText(ctx, "已保存「${spec.label}」", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    p.pageCards.forEach { c ->
                        Text(
                            text = "· ${c.title}    ${c.w}×${c.h}    数据 ${c.ttlSec} 秒过期",
                            color = LocalTokens.current.textTertiary,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(3.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionChip("打开插件") {
                            if (!CardPlugins.openInPlugin(ctx, p.pkg)) {
                                Toast.makeText(ctx, "这个插件没有可打开的界面", Toast.LENGTH_SHORT).show()
                            }
                        }
                        ActionChip("只重扫这个") {
                            CardPlugins.queryOne(ctx, p.pkg)
                            Toast.makeText(ctx, "已向「${p.name}」发出扫描", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        val secScreen: @Composable () -> Unit = {
                Section(null) {
                    SliderRow(
                        label = "亮度",
                        value = bright,
                        valueText = "${(bright * 100).toInt()}%",
                        onValue = {
                            bright = it
                            SoundLight.setBrightness(window, it)
                            com.example.carlauncher.scene.ManualHabits.light(window)
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionChip("跟随系统亮度") {
                            bright = 0.6f
                            SoundLight.resetBrightness(window)
                            com.example.carlauncher.scene.ManualHabits.light(window, true)
                        }
                    }
                }
        }

        // 组件＝摆在桌面上的那些"块"：容器、导航卡、音乐卡。
        // 音量、音源 App、封面样式都是"音乐卡怎么用"的一部分，所以归在这里，
        // 不再单独占一个"声音"小标题 —— 之前它们散在组件页里，语义是乱的。
        val secMusic: @Composable () -> Unit = {
                Section(null) {
                    SettingRow(
                        title = "音乐应用",
                        desc = if (MusicEngine.hasAny(ctx)) {
                            "点底栏音乐键直接打开它"
                        } else {
                            "没有安装音乐应用，装好后再来选"
                        },
                        state = musicLabel,
                        ok = MusicEngine.hasAny(ctx)
                    ) {
                        musicPicker = true
                    }
                    // 每次进这一栏都读一次偏好，不在内存里另存一份 —— 播放页那边
                    // 是每 1.5 秒轮询同一个值，两处各存一份迟早会对不上
                    var coverTick by remember { mutableStateOf(0) }
                    Spacer(Modifier.height(12.dp))
                    SegmentedRow(
                        title = "封面样式",
                        desc = "播放页和首页音乐卡共用；唱片是圆形黑胶，会跟着音乐转",
                        options = listOf(
                            "vinyl" to "唱片",
                            "photo" to "方块"
                        ),
                        current = remember(coverTick) { Prefs.coverStyle(ctx) }
                    ) { v ->
                        Prefs.setCoverStyle(ctx, v)
                        coverTick++
                    }
                    Spacer(Modifier.height(12.dp))
                    // 唱臂：默认落针后就停在外圈。真唱片的针会一路走到内圈，但整首歌
                    // 也就 9° 的位移，这块屏上看不出来，还得让唱臂那层每帧重画一次
                    var armTick by remember { mutableStateOf(0) }
                    val armFollow = remember(armTick) { Prefs.armFollow(ctx) }
                    SettingRow(
                        title = "唱臂跟随进度",
                        desc = if (armFollow) {
                            "唱针从外圈慢慢挪到内圈，像真唱片；唱臂那层会跟着重画"
                        } else {
                            "落下就停在外圈不动，一首歌听完位置不变，更省一点"
                        },
                        state = if (armFollow) "已开启" else "已关闭",
                        ok = armFollow,
                        toggle = true
                    ) {
                        Prefs.setArmFollow(ctx, !armFollow)
                        armTick++
                    }
                    Spacer(Modifier.height(12.dp))
                    SliderRow(
                        label = "媒体音量",
                        value = volume,
                        valueText = "${(volume * 100).toInt()}%",
                        onValue = {
                            volume = it
                            SoundLight.setVolume(ctx, it)
                            com.example.carlauncher.scene.ManualHabits.volume(false)
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                    // 软件 GPS 混音：这是一个总开关。这台车机的 MCU 本身就带硬件混音，
                    // 播报时系统自己就会把音乐压下去；只有系统混音不生效（换了机器、
                    // 或者固件不认）时才需要桌面接管。总开关没开时，下面几项都没有意义，
                    // 所以整组不显示 —— 免得用户对着三个开关不知道该动哪个。
                    var duckTick by remember { mutableStateOf(0) }
                    val duckOn = remember(duckTick) { Prefs.navDuck(ctx) }
                    val pauseOn = remember(duckTick) { Prefs.navPause(ctx) }
                    val fixOn = remember(duckTick) { Prefs.navRouteFix(ctx) }
                    SettingRow(
                        title = "软件 GPS 混音",
                        desc = if (duckOn) {
                            "由桌面接管：导航播报时自动处理音乐，下面两项决定怎么处理"
                        } else {
                            "多数车机系统自带导航混音，播报时会自动压低音乐，通常不用打开；系统混音不生效时再开启"
                        },
                        state = if (duckOn) "已开启" else "已关闭",
                        ok = duckOn,
                        toggle = true
                    ) {
                        Prefs.setNavDuck(ctx, !duckOn)
                        duckTick++
                        Toast.makeText(
                            ctx,
                            if (!duckOn) "已开启软件 GPS 混音" else "已关闭：交回系统混音",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    if (duckOn) {
                        Spacer(Modifier.height(12.dp))
                        SegmentedRow(
                            title = "播报时怎么处理音乐",
                            desc = "压低：音乐变小继续放；暂停：整首停一下，播报完接着放",
                            options = listOf(
                                "duck" to "压低音乐",
                                "pause" to "暂停音乐"
                            ),
                            current = if (pauseOn) "pause" else "duck"
                        ) { v ->
                            Prefs.setNavPause(ctx, v == "pause")
                            duckTick++
                        }
                        Spacer(Modifier.height(12.dp))
                        SettingRow(
                            title = "播报结束自动切回声音",
                            desc = if (fixOn) {
                                "播报完该有声音却没声音时，自动复位音频通路并继续播放"
                            } else {
                                "关掉后播报结束不主动复位，声音卡住要靠切应用或按暂停"
                            },
                            state = if (fixOn) "已开启" else "已关闭",
                            ok = fixOn,
                            toggle = true
                        ) {
                            Prefs.setNavRouteFix(ctx, !fixOn)
                            duckTick++
                            Toast.makeText(
                                ctx,
                                if (!fixOn) "已开启：播报结束自动切回声音" else "已关闭通道回切",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
        }

        // ---- 工具：可选的小应用，桌面只管下载和打开 ----
        val secTools: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth()) {
                val github = AppEndpoints.toolsBase(ctx).isBlank()
                val busy = ToolInstaller.batching || ToolInstaller.state.values.any { it.busy }
                ViewedUpdates(false)
                // Refresh local packages when returning from Android's installer. This never checks the network.
                val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
                var revision by remember { mutableStateOf(0) }
                androidx.compose.runtime.DisposableEffect(owner) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) revision++
                    }
                    owner.lifecycle.addObserver(observer)
                    onDispose { owner.lifecycle.removeObserver(observer) }
                }
                @Composable
                fun toolRow(
                    tool: ToolInstaller.Tool,
                    icon: Int,
                    title: String,
                    installedHint: String,
                    missingHint: String,
                    missingToast: String,
                ) {
                    val ts = ToolInstaller.state[tool.id] ?: ToolInstaller.UiState()
                    val (local, localName) = remember(tool.id, revision, ts.busy) {
                        ToolInstaller.installedCode(ctx, tool.pkg) to ToolInstaller.installedName(ctx, tool.pkg)
                    }
                    val installed = local > 0L
                    val block = remember(revision, ts.remote, local) {
                        ToolInstaller.unsupported(ctx,tool,ts.remote?.versionName.orEmpty())
                    }
                    val permission = remember(revision, local, tool.id) { if (installed) tool.permissionHint(ctx) else null }
                    val transfer = transferStatus(tool.id)
                    val needUpdate = block == null && ts.remote?.isNewer(local, localName) == true

                    ToolRow(
                        packageName = tool.pkg,
                        installedVersion = local,
                        fallbackIcon = icon,
                        title = title,
                        desc = when {
                            block != null -> block
                            transfer != null && ts.busy -> ts.text.substringBefore(" · ").takeIf { it in listOf("CNB","GitHub") }
                                ?: if (ts.remote?.source?.isNotBlank() == true) "云端" else "正在连接…"
                            ts.busy -> ts.text
                            permission != null && !needUpdate && (!ts.checked || ts.remote != null) -> "已装 $localName · $permission"
                            ts.remote != null && (ts.localCode != local || ts.localName != localName) ->
                                ts.remote.versionMessage(local, localName)
                            ts.checked -> ts.text
                            installed && !needUpdate -> "已装 $localName，$installedHint"
                            else -> missingHint
                        },
                        action = when {
                            transfer != null -> ""
                            ts.busy -> if (ts.progress >= 0) "${ts.progress}%" else "…"
                            installed && needUpdate -> "更新"
                            permission != null -> "去授权"
                            installed -> "打开"
                            block != null || ts.incompatible -> "不兼容"
                            ts.checked && ts.remote == null -> "重试"
                            else -> "安装"
                        },
                        actionOn = !busy && transfer == null && (installed || (block == null && !ts.incompatible)),
                        progress = if (ts.busy && transfer == null) ts.progress else -1
                    ) {
                        scope.launch {
                            if (permission != null && !needUpdate) {
                                runCatching { ctx.startActivity(android.content.Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.parse("package:${tool.pkg}"))) }.onFailure {
                                    Toast.makeText(ctx,"请在系统的应用管理中授权",Toast.LENGTH_LONG).show()
                                }
                                return@launch
                            }
                            if (installed && !needUpdate) {
                                if (!ToolInstaller.openTool(ctx, tool)) {
                                    Toast.makeText(ctx, missingToast, Toast.LENGTH_SHORT).show()
                                }
                                return@launch
                            }
                            if (ToolInstaller.state[tool.id]?.remote == null) ToolInstaller.check(ctx, tool)
                            val s = ToolInstaller.state[tool.id] ?: ToolInstaller.UiState()
                            val cur = ToolInstaller.installedCode(ctx, tool.pkg)
                            val info = s.remote ?: return@launch
                            val need = info.isNewer(cur, ToolInstaller.installedName(ctx, tool.pkg))
                            if (need) {
                                ToolInstaller.downloadAndInstall(ctx, tool)
                            } else if (!ToolInstaller.openTool(ctx, tool)) {
                                Toast.makeText(ctx, missingToast, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    if (transfer != null) TransferPanel(tool.id, transfer, busy, resume = {
                        scope.launch {
                            if (ts.remote == null) ToolInstaller.check(ctx, tool)
                            val latest = ToolInstaller.state[tool.id]?.remote ?: return@launch
                            if (!latest.isNewer(local, localName) || !latest.sha256.equals(transfer.digest, true)) {
                                Toast.makeText(ctx, "安装包已变化，请取消旧下载后重新选择", Toast.LENGTH_LONG).show()
                            } else ToolInstaller.downloadAndInstall(ctx, tool)
                        }
                    }, discarded = { ToolInstaller.state.remove(tool.id) })
                    ToolDetails(tool, title, local, localName, ts.remote, block == null)
                }

                Section("车机工具") {
                    val mixed = remember(revision) { ToolInstaller.tools.any { ToolInstaller.otherSigner(ctx, it) } }
                    if (mixed) {
                        val migration = ToolInstaller.migration
                        val s = ToolInstaller.state[migration.id]
                        val ready = ToolInstaller.isInstalled(ctx, migration.pkg) && !ToolInstaller.otherSigner(ctx, migration)
                        SettingRow(
                            title = "检测到与桌面签名不同的工具",
                            desc = s?.text ?: "请先备份。山野迁移仅处理已知个人版，每次卸载都需要你确认。",
                            state = when {
                                s?.busy == true -> if (s.progress >= 0) "${s.progress}%" else "检查中"
                                ready -> "打开迁移"
                                github -> "安装说明"
                                else -> "获取迁移包"
                            }, ok = ready
                        ) {
                            if (!busy) scope.launch {
                                if (ready && !ToolInstaller.otherSigner(ctx, migration)) {
                                    ToolInstaller.openTool(ctx, migration)
                                } else if (github) {
                                    Toast.makeText(ctx, "请用 U 盘安装独立的「山野迁移」，或先配置云端服务。", Toast.LENGTH_LONG).show()
                                } else {
                                    ToolInstaller.check(ctx, migration)
                                    if (ToolInstaller.state[migration.id]?.remote != null)
                                        ToolInstaller.downloadAndInstall(ctx, migration)
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    val checkedTools = ToolInstaller.state.values.any { it.checked }
                    val toolsStamp = remember(busy, github, checkedTools, revision) { UpdateCheck.stamp(ctx, tools = true) }
                    SettingRow(
                        title = "检查工具更新",
                        desc = listOf(if (github) "优先 CNB，GitHub 备用，无需登录"
                            else "优先云端，缺包或不可用时再查 CNB 和 GitHub", toolsStamp).filter { it.isNotBlank() }.joinToString(" · "),
                        state = if (busy) "进行中" else "检查", ok = !busy
                    ) {
                        if (!busy) scope.launch { ToolInstaller.checkAll(ctx) }
                    }
                    if (!github && checkedTools && !busy && ToolInstaller.state.values.any { !it.remote?.source.isNullOrBlank() }) {
                        SettingRow("核对公开版本", "仅本次比较工具版本，同版本保留云端包。已暂停的下载不受影响。", "核对", true) {
                            scope.launch { ToolInstaller.checkAll(ctx, githubOnly = true) }
                        }
                    }
                    SettingRow("更新全部工具", ToolInstaller.batch.ifBlank { "仅更新已安装且兼容的工具，按顺序确认安装。" },
                        if (ToolInstaller.batching) "停止" else "全部更新", !busy || ToolInstaller.batching) {
                        if (ToolInstaller.batching) ToolInstaller.cancelBatch()
                        else if (!busy) scope.launch { ToolInstaller.updateAll(ctx) }
                    }
                    Spacer(Modifier.height(12.dp))
                    DownloadHelp()
                    Spacer(Modifier.height(10.dp))
                    val voice = ToolInstaller.tool("voice")!!
                    toolRow(
                        tool = voice,
                        icon = com.example.carlauncher.R.drawable.tool_voice,
                        title = "语音助手",
                        installedHint = "点应用图标启动待命，点顶栏麦克风进入设置",
                        missingHint = "内置 Sherpa 中文识别，Vosk 可按需下载。首次使用请预留 600 MB",
                        missingToast = "没找到语音助手，先装一次",
                    )

                    Spacer(Modifier.height(12.dp))
                    val wallpaper = ToolInstaller.tool("wallpaper")!!
                    toolRow(
                        tool = wallpaper,
                        icon = com.example.carlauncher.R.drawable.tool_wallpaper,
                        title = "山野壁纸",
                        installedHint = "打开后可导入图片、视频和 .mpkg。云端壁纸库需自行配置",
                        missingHint = "支持本地图片、视频、.mpkg 和日夜过渡。联网壁纸库需配置云端",
                        missingToast = "没找到山野壁纸，先装一次",
                    )

                    Spacer(Modifier.height(12.dp))
                    val island = ToolInstaller.tool("island")!!
                    toolRow(
                        tool = island,
                        icon = com.example.carlauncher.R.drawable.tool_island,
                        title = "灵动岛",
                        installedHint = "顶部胶囊实时活动，点开可调整主题、毛玻璃与快捷入口",
                        missingHint = "顶部灵动岛胶囊：时间天气、媒体歌词、导航与插件实时活动",
                        missingToast = "没找到灵动岛，先装一次",
                    )

                    Spacer(Modifier.height(12.dp))
                    val obdbridge = ToolInstaller.tool("obdbridge")!!
                    toolRow(
                        tool = obdbridge,
                        icon = com.example.carlauncher.R.drawable.tool_bridge,
                        title = "山野车况桥",
                        installedHint = "支持蓝牙 LE 和经典蓝牙，打开可预览车况概览与趋势",
                        missingHint = "连接 OBD 适配器，将车辆支持的读数同步到桌面和灵动岛",
                        missingToast = "没找到车况桥，先装一次",
                    )

                }

                Section("说明") {
                    Text(
                        text = "工具和桌面分开装、分开更新：改某个工具不用重发整个桌面，" +
                            "平时不想用也可以直接卸掉。",
                        color = t.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp
                    )
                }
            }
        }



        // 账号：账号本人即云端接入令牌，语音、内容、地理、更新与工具统一跟随账号授权
        val secAccount: @Composable () -> Unit = {
            AccountCenterSection()
        }

        // 语音助手：桌面只管是否自动拉起；唤醒词、AEC、压低与壁纸音乐联动都在语音 App 里配置
        val secVoice: @Composable () -> Unit = {
            val installed = VoiceBridge.isInstalled(ctx)
            var autoTick by remember { mutableStateOf(0) }
            val autoOn = remember(autoTick) { Prefs.voiceAutoStart(ctx) }
            Section("桌面语音助手") {
                SettingRow(
                    title = "语音助手",
                    desc = if (installed) "点击启动后台待命，点桌面顶栏语音图标进入设置"
                    else "还未安装，点这里打开工具页",
                    state = if (installed) "已安装" else "未安装",
                    ok = installed
                ) {
                    if (installed) {
                        ToolInstaller.openTool(ctx, ToolInstaller.tool("voice")!!)
                    } else {
                        tab = 5
                        subTab = 0
                        flashSetting = "语音助手"
                    }
                }
                Spacer(Modifier.height(12.dp))
                for ((title, page) in listOf("离线语音模型" to "models", "语音唤醒" to "wake")) {
                    SettingRow(title, if (page == "models") "在语音方案中管理 Sherpa 和 Vosk" else "修改唤醒词或检查待命状态",
                        if (installed) "去设置" else "去安装", installed) {
                        if (!installed) { tab = 5; subTab = 0; flashSetting = "语音助手" }
                        else runCatching {
                            ctx.startActivity(android.content.Intent().setClassName(VoiceBridge.VOICE_PKG,
                                "com.shanoye.voice.VoiceActivity").putExtra("extension_page", page))
                        }.onFailure { Toast.makeText(ctx, "请从顶栏麦克风进入语音设置", Toast.LENGTH_SHORT).show() }
                    }
                }
                SettingRow(
                    title = "开机自动启动",
                    desc = if (autoOn) {
                        "桌面启动或亮屏时自动开启语音唤醒"
                    } else {
                        "已关闭自动拉起；可在语音助手里重新开启，或查看当前状态"
                    },
                    state = if (autoOn) "已开启" else "已关闭",
                    ok = autoOn,
                    toggle = true
                ) {
                    Prefs.setVoiceAutoStart(ctx, !autoOn)
                    autoTick++
                    if (!autoOn) {
                        VoiceBridge.resumeWakeIfNeeded(ctx)
                        Toast.makeText(ctx, "已开启语音自动启动", Toast.LENGTH_SHORT).show()
                    } else {
                        VoiceBridge.stopWakeListen(ctx)
                        Toast.makeText(ctx, "已关闭自动启动，可在语音助手里重新开启", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        val secAboutInfo: @Composable () -> Unit = {
                ProjectAbout(version, aboutLink)
                Section(null) {
                    val snap = DeviceProfile.snapshot(ctx)
                    if (com.example.carlauncher.BuildConfig.MISANS_FONT != 0) {
                        InfoLine("经典桌面字体", "MiSans · 小米")
                    }
                    InfoLine("包名", ctx.packageName)
                    InfoLine(
                        "root 权限",
                        when (rooted) {
                            true -> "已授权"
                            false -> "未授权（可在「关于桌面 → 设备适配」主动获取）"
                            null -> "未申请（可在「关于桌面 → 设备适配」主动获取）"
                        }
                    )
                    InfoLine(
                        "云端服务",
                        when (AppEndpoints.serviceMode(ctx)) {
                            ServiceMode.OFFLINE -> "仅本地（未启用云端服务）"
                            ServiceMode.CUSTOM -> "自建服务"
                            ServiceMode.OFFICIAL -> if (AppEndpoints.hasAccountCredential(ctx)) "账号服务已登录" else "账号服务未登录（需要登录账号，或者使用自己的服务）"
                        }
                    )
                    InfoLine("屏幕", DeviceProfile.screenLabel(ctx))
                    InfoLine("蓝牙适配", snap.bluetoothAdapter)
                    InfoLine("设置入口", snap.settingsTarget)
                    InfoLine("导航应用", snap.navSummary)
                    InfoLine("当前 UI 主题", themeById(themeId).name)
                    InfoLine("当前强调色", themeById(colorId).name)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "壁纸：内置桌面自带的两张实景图随安装包提供，仅用于本机桌面；" +
                            "其余界面元素取自 Material Icons（Apache-2.0）。",
                        color = t.textTertiary,
                        fontSize = 13.sp
                    )
                }
        }

        // ---- 设备适配与诊断 ----
        // 把设备能力、权限、厂商适配器和可配置服务端地址集中在一页，
        // 方便换一台车机后不翻日志就能判断哪些能力可用、哪些需要用户授权。
        val secDevice: @Composable () -> Unit = {
            val snap = DeviceProfile.snapshot(ctx)
            val missingPerms = DeviceProfile.missingCorePermissions(ctx)
            var bootGuard by remember { mutableStateOf(Prefs.bootGuardEnabled(ctx)) }
            var cleanup by remember { mutableStateOf(Prefs.deviceCleanupEnabled(ctx)) }
            val cleanupAvailable = DeviceProfile.hasDoFunWeather(ctx)
            Section("设备能力") {
                InfoLine("设备", "${snap.manufacturer} ${snap.model}".trim())
                InfoLine("系统", "Android ${snap.androidRelease}（API ${snap.sdk}）")
                InfoLine("屏幕", "${snap.widthPx}×${snap.heightPx} · ${snap.orientation} · ${snap.densityDpi}dpi")
                InfoLine("ABI", snap.abis.ifBlank { "—" })
                InfoLine("默认桌面", if (snap.isDefaultHome) "本应用" else "系统/其他桌面")
                InfoLine("蓝牙适配", snap.bluetoothAdapter)
                InfoLine("系统设置入口", snap.settingsTarget)
                InfoLine("导航", snap.navSummary)
                InfoLine("动态壁纸", snap.liveWallpaper)
            }
            Section("权限与系统能力") {
                SettingRow(
                    title = "运行时权限",
                    desc = if (missingPerms.isEmpty()) "电话、蓝牙、通知、媒体、位置均已授权"
                    else com.example.carlauncher.util.DeviceProfile.permissionSummary(ctx) + "。点此打开应用权限设置",
                    state = if (missingPerms.isEmpty()) "已授权" else "去处理",
                    ok = missingPerms.isEmpty()
                ) {
                    runCatching {
                        ctx.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${ctx.packageName}")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
                SettingRow(
                    title = "通知使用权",
                    desc = if (notifOk) "已开启，可读取导航进度与正在播放"
                    else "未开启，导航进度和音乐信息读不到",
                    state = if (notifOk) "已开启" else "去开启",
                    ok = notifOk
                ) { NotifAccess.openSettings(ctx) }
                SettingRow(
                    title = "Root 权限",
                    desc = "容器、分屏、小部件、停用预装应用等增强功能会用到 Root；点击本行主动申请，未弹出授权框时按提示到 Magisk → 超级用户点左上角「+」勾选本应用，返回后自动复检",
                    state = when {
                        rootRequesting -> "申请中"
                        rooted == true -> "已授权"
                        rooted == false -> "重新获取"
                        else -> "获取授权"
                    },
                    ok = rooted == true
                ) {
                    if (!rootRequesting && rooted != true) {
                        rootRequesting = true
                        rooted = null
                        RootShell.requestRootAsync(ctx, "Root 增强功能") { ok ->
                            rootRequesting = false
                            rooted = ok
                        }
                    }
                }
                SettingRow(
                    title = "开机静默自启",
                    desc = if (snap.isDefaultHome)
                        "开机后把抢占前台的自启应用按回后台；仅默认桌面模式可用，默认关闭"
                    else "当前不是默认桌面，开启后也不会执行；先把本应用设为默认桌面",
                    state = if (bootGuard) "已开启" else "已关闭",
                    ok = bootGuard,
                    toggle = true
                ) {
                    bootGuard = !bootGuard
                    Prefs.setBootGuardEnabled(ctx, bootGuard)
                    Toast.makeText(
                        ctx,
                        if (bootGuard) "已开启；需默认桌面权限并在下次开机生效" else "已关闭",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                if (cleanupAvailable) {
                    SettingRow(
                        title = "停用预装天气",
                        desc = "检测到厂商预装天气包，可停用其后台常驻；默认关闭，关闭时会尝试恢复",
                        state = if (cleanup) "已开启" else "已关闭",
                        ok = cleanup
                    ) {
                        if (cleanup) {
                            cleanup = false
                            Prefs.setDeviceCleanupEnabled(ctx, false)
                            BloatControl.restore(ctx)
                            Toast.makeText(ctx, "已关闭，正在恢复预装应用", Toast.LENGTH_SHORT).show()
                        } else if (rooted == true) {
                            cleanup = true
                            Prefs.setDeviceCleanupEnabled(ctx, true)
                            BloatControl.start(ctx)
                        } else {
                            Toast.makeText(ctx, "正在申请 root 权限", Toast.LENGTH_LONG).show()
                            scope.launch {
                                rooted = null
                                val r = withContext(Dispatchers.IO) {
                                    RootShell.reset()
                                    RootShell.grant()
                                }
                                rooted = r
                                if (r) {
                                    cleanup = true
                                    Prefs.setDeviceCleanupEnabled(ctx, true)
                                    BloatControl.start(ctx)
                                } else {
                                    Toast.makeText(ctx, "未授予 root 权限，未修改系统应用", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                } else {
                    InfoLine("停用预装天气", "本机未检测到已知适配项")
                }
            }
            Section("云端服务") {
                val serviceMode = AppEndpoints.serviceMode(ctx)
                val loggedIn = AppEndpoints.hasAccountCredential(ctx)
                val stateText = when {
                    serviceMode == ServiceMode.OFFLINE -> "仅本地（未启用云端服务）"
                    serviceMode == ServiceMode.CUSTOM -> if (loggedIn) "自建服务（已登录）" else "自建服务"
                    loggedIn -> "账号已登录"
                    else -> "需要登录账号，或者使用自己的服务"
                }
                SettingRow(
                    title = "服务地址与访问权限",
                    desc = "配置 HTTPS 地址后即可访问，服务器要求时再登录。",
                    state = stateText,
                    ok = serviceMode == ServiceMode.CUSTOM || loggedIn
                ) {
                    tab = 0
                    subTab = 0
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "同签名的语音、壁纸等应用会自动跟随桌面的服务配置和访问权限。",
                    color = t.textTertiary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }
            Section("运行诊断") {
        var health by remember { mutableStateOf("正在读取运行状态…") }
        var healthTick by remember { mutableIntStateOf(0) }
        LaunchedEffect(healthTick) {
            while (true) {
                health = withContext(Dispatchers.IO) {
                    com.example.carlauncher.plugin.RuntimeDiagnostics.snapshot(ctx)
                }
                kotlinx.coroutines.delay(5000)
            }
        }
        Text(health, color = t.textPrimary, fontSize = 14.sp, lineHeight = 22.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip("刷新状态") { CardPlugins.refresh(ctx); healthTick++ }
            ActionChip("唤起未运行的自启插件") {
                CardPlugins.startAutostart(ctx, staleOnly = true)
                healthTick++
                Toast.makeText(ctx, "已请求启动，稍后检查上报状态", Toast.LENGTH_SHORT).show()
            }
        }
    }
    Section("兼容诊断") {
                ReportButton()
                Text("公开反馈建议使用上方脱敏报告。下方完整诊断包可能包含日志、媒体记录和本机设置，仅供本地排查。",
                    color = t.textSecondary, fontSize = 14.sp)
                val diag = DeviceProfile.diagnostics(ctx, rooted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ActionChip("复制诊断") {
                        runCatching {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE)
                                as? android.content.ClipboardManager
                            cm?.setPrimaryClip(
                                android.content.ClipData.newPlainText("device-diagnostics", diag)
                            )
                            Toast.makeText(ctx, "诊断信息已复制", Toast.LENGTH_SHORT).show()
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    ActionChip("导出诊断包") {
                        android.app.AlertDialog.Builder(ctx)
                            .setTitle("导出本地诊断包？")
                            .setMessage("可能包含设置、媒体信息和近期日志。请勿直接公开上传。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("导出") { _, _ -> scope.launch {
                            val file = withContext(Dispatchers.IO) {
                                com.example.carlauncher.util.DiagPack.export(ctx)
                            }
                            Toast.makeText(
                                ctx,
                                if (file != null) "诊断包已导出：${file.absolutePath}" else "诊断包导出失败",
                                Toast.LENGTH_LONG
                            ).show()
                        } }.show()
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = diag,
                    color = t.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 19.sp
                )
            }
        }

        // ---- 在线更新 ----
        // 服务器只放一个 /car/version.json 和一个 app.apk，发布用 tools/publish_apk.py
        val secUpdate: @Composable () -> Unit = {
                val up = Updater.state.value
                val transfer = transferStatus("app")
                val github = !AppEndpoints.updateEnabled(ctx)
                Section(null) {
                    ViewedUpdates(true)
                    UpdateHintSetting()
                    ChangeLogSetting(up.remote?.takeIf { up.hasUpdate && it.current(ctx) })
                    if (!github) SettingRow(
                        title = "更新通道",
                        desc = if (updateChannel == AppEndpoints.CHANNEL_STABLE)
                            "优先从云端检查更新，缺包时再查 CNB / GitHub"
                        else "测试版：读取 /car/channels/$updateChannel/version.json，服务端需提供对应清单",
                        state = if (updateChannel == AppEndpoints.CHANNEL_STABLE) "稳定版" else "测试版",
                        ok = true
                    ) {
                        updateChannel = if (updateChannel == AppEndpoints.CHANNEL_STABLE) {
                            AppEndpoints.CHANNEL_BETA
                        } else {
                            AppEndpoints.CHANNEL_STABLE
                        }
                        AppEndpoints.setUpdateChannel(ctx, updateChannel)
                        Updater.state.value = Updater.state.value.copy(
                            checked = false,
                            remote = null,
                            hasUpdate = false,
                            text = "更新通道已切换，点一下重新检查"
                        )
                    }
                    val lastCheck = remember(up, github, updateChannel) { UpdateCheck.stamp(ctx) }
                    if (transfer == null) SettingRow(
                        title = "检查更新",
                        desc = listOf(if (github && !up.checked && !up.busy) "从 CNB 检查稳定版，GitHub 备用，无需登录" else up.text,
                            if (up.busy) "" else lastCheck).filter { it.isNotBlank() }.joinToString(" · "),
                        state = when {
                            up.busy && up.progress >= 0 -> "${up.progress}%"
                            up.busy -> "进行中"
                            up.hasUpdate && up.pendingInstall -> "确认安装"
                            up.hasUpdate -> "下载安装"
                            else -> "检查"
                        },
                        ok = !up.busy
                    ) {
                        scope.launch {
                            if (Updater.state.value.hasUpdate) Updater.downloadAndInstall(ctx)
                            else Updater.check(ctx)
                        }
                    }
                    if (transfer == null && !up.busy && !up.pendingInstall && !github &&
                        updateChannel == AppEndpoints.CHANNEL_STABLE && !up.remote?.source.isNullOrBlank()) {
                        SettingRow("核对公开版本", "仅本次比较 CNB 或 GitHub 的稳定版，保留云端优先设置。", "核对", true) {
                            scope.launch { Updater.check(ctx, comparePublic = true) }
                        }
                    }
                    if (transfer != null) TransferPanel("app", transfer, up.busy,
                        caption = listOfNotNull("山野桌面", up.remote?.versionName,
                            if (transfer.paused) up.text.takeIf { up.checked && up.remote == null }
                            else up.text.substringBefore(" · ").takeIf { it == "CNB" || it == "GitHub" } ?: up.remote?.provider
                        ).joinToString(" · "), resume = {
                        scope.launch {
                            if (up.remote == null) Updater.check(ctx)
                            val latest = Updater.state.value
                            val remote = latest.remote ?: return@launch
                            if (!latest.hasUpdate || !remote.sha256.equals(transfer.digest, true)) {
                                Toast.makeText(ctx, "安装包已变化，请取消旧下载后重新检查", Toast.LENGTH_LONG).show()
                            } else Updater.downloadAndInstall(ctx)
                        }
                    }, discarded = { Updater.state.value = Updater.UiState() })
                    DownloadHelp()
                }
        }

        // ---- 配置备份 / 恢复默认 ----
        // 换车机、重装、刷机之后主题和底栏顺序全丢，是用户实打实踩过的坑
        val secConfig: @Composable () -> Unit = {
                var picking by remember { mutableStateOf(false) }
                var parts by remember { mutableStateOf(PortableSettings.Part.values().toSet()) }
                Section(null) {
                    SettingRow(
                        title = "导出配置",
                        desc = "包括主题、分类和场景规则。卸载前请复制到 U 盘，不含登录信息、权限或学习记录",
                        state = "导出",
                        ok = true
                    ) {
                        scope.launch {
                            val path = withContext(Dispatchers.IO) { exportConfig(ctx) }
                            Toast.makeText(
                                ctx,
                                if (path != null) "已导出到 $path" else "导出失败：写不进存储",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (picking) for (part in PortableSettings.Part.values()) {
                        SettingRow(title = part.label,
                            desc = if (part == PortableSettings.Part.SCENES) "导入后暂停自动执行，请核对后手动恢复" else "未勾选的内容保持不变",
                            state = if (part in parts) "✓ 已选" else "未选", ok = part in parts) {
                            parts = if (part in parts) parts - part else parts + part
                        }
                    }
                    SettingRow(
                        title = "导入配置",
                        desc = if (picking) "将先保存本机快照。旧版备份仅包含桌面偏好" else "选择恢复范围，再确认导入",
                        state = if (!picking) "选择" else if (parts.isEmpty()) "取消" else "确认导入",
                        ok = false
                    ) {
                        if (!picking || parts.isEmpty()) { picking = !picking; return@SettingRow }
                        val selected = parts
                        picking = false
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) { importConfig(ctx, selected) }
                            when (outcome) {
                                is ImportOutcome.Ok -> {
                                    DockSignal.bump()
                                    BarSignal.bump()
                                    AppIconSignal.bump()
                                    ThemeSignal.notifyChanged()
                                    Toast.makeText(ctx, "已导入所选配置", Toast.LENGTH_LONG).show()
                                }
                                ImportOutcome.NotFound ->
                                    Toast.makeText(ctx, "没找到配置文件，先导出一次", Toast.LENGTH_LONG).show()
                                ImportOutcome.TooNew ->
                                    Toast.makeText(ctx, "备份来自更新版本的桌面，无法导入", Toast.LENGTH_LONG).show()
                                ImportOutcome.Corrupt ->
                                    Toast.makeText(ctx, "配置文件损坏，无法导入", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    val snapLabel = remember { com.example.carlauncher.data.ConfigSnapshots.latestLabel(ctx) }
                    SettingRow(
                        title = "回滚上次配置",
                        desc = if (snapLabel != null) "恢复 $snapLabel 的自动快照（含主题、布局、分类和规则）"
                        else "还没有自动快照；改动布局、主题或导入前会自动留一份",
                        state = "回滚",
                        ok = false
                    ) {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                com.example.carlauncher.data.ConfigSnapshots.restoreLatest(ctx)
                            }
                            if (ok) {
                                DockSignal.bump()
                                BarSignal.bump()
                                AppIconSignal.bump()
                                ThemeSignal.notifyChanged()
                                Toast.makeText(ctx, "已回滚到上次配置", Toast.LENGTH_LONG).show()
                            } else {
                                Toast.makeText(ctx, "没有可用的快照", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    SettingRow(
                        title = "恢复默认外观",
                        desc = "切回经典桌面，重置配色、透明度、封面、字号和底栏顺序。保留容器和绑定应用。",
                        state = "恢复",
                        ok = false
                    ) {
                        // 先留一份"重置前"快照，再关掉中间步骤的自动快照，免得回滚只能回到半重置状态
                        com.example.carlauncher.data.ConfigSnapshots.capture(ctx, "before_reset_look")
                        com.example.carlauncher.data.ConfigSnapshots.withoutCapture {
                            Prefs.resetLook(ctx)
                            ThemePrefs.setMode(ctx, ThemeMode.AUTO)
                            ThemePrefs.setTheme(ctx, ThemeByd.id)
                            ThemePrefs.setColorTheme(ctx, "jade")
                        }
                        ThemeSignal.notifyChanged()
                        DockSignal.bump()
                        BarSignal.bump()
                        AppIconSignal.bump()
                        Toast.makeText(ctx, "外观已恢复默认", Toast.LENGTH_LONG).show()
                    }
                }
        }

        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .width(if (compact) 156.dp else 208.dp)
                    .verticalScroll(rememberScrollState())
                    .fillMaxHeight()
                    .then(
                        if (skyLook) Modifier
                            .clip(RoundedCornerShape(themeShapes().cardCorner))
                            .background(t.surface.copy(alpha = 0.80f))
                            .padding(horizontal = 8.dp, vertical = 10.dp)
                        else Modifier.padding(top = 6.dp)
                    ),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(SettingsIndex.COMMON, 1, 2, 3, 4, 5, 0, 6).forEach { i ->
                    val name = tabNames[i] + if (i in 5..6 && unreadUpdates(i == 6)) "  ●" else ""
                    val on = tab == i && searchTerm.isBlank()
                    PressableBox(onClick = {
                        searchTerm = ""
                        focusManager.clearFocus()
                        if (tab != i) {
                            aboutLink = ProjectLink.WEBSITE
                            tab = i
                            subTab = 0
                        }
                    }) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(themeShapes().chipCorner))
                                .background(
                                    if (on) t.accentSoft
                                    else androidx.compose.ui.graphics.Color.Transparent
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = name,
                                color = if (on) t.accent
                                else if (skyLook) t.textPrimary.copy(alpha = 0.74f)
                                else t.textSecondary,
                                fontSize = 16.sp,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }

            Spacer(
                Modifier.width(
                    if (subNow.size > 1) (if (compact) 10.dp else 14.dp)
                    else (if (compact) 14.dp else 24.dp)
                )
            )

            // ---- 二级 Tab：一级 Tab 右侧的一列，只在有多段时出现 ----
            if (subNow.size > 1) {
                Column(
                    Modifier
                        .width(if (compact) 92.dp else 118.dp)
                        .fillMaxHeight()
                        .padding(top = if (skyLook) 10.dp else 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    subNow.forEachIndexed { si, sname ->
                        val on = curSub == si
                        PressableBox(onClick = { subTab = si }) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .clip(RoundedCornerShape(themeShapes().chipCorner))
                                    .background(
                                        if (on) t.accentSoft
                                        else if (skyLook) t.surface.copy(alpha = 0.34f)
                                        else t.textPrimary.copy(alpha = 0.05f)
                                    )
                                    .border(
                                        1.dp,
                                        if (on) t.accent.copy(alpha = 0.48f) else t.hairline,
                                        RoundedCornerShape(themeShapes().chipCorner)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = sname,
                                    color = if (on) t.accent else t.textSecondary,
                                    fontSize = 15.sp,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.width(if (compact) 12.dp else 20.dp))
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                val contentScroll = rememberScrollState()
                // 换页时把滚动位置拉回顶部，避免停在上一页的半截位置
                LaunchedEffect(tab, curSub, searchTerm) { contentScroll.scrollTo(0) }
                androidx.compose.runtime.CompositionLocalProvider(LocalSearchTarget provides flashSetting) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(contentScroll)
                        .padding(end = 6.dp)
                ) {
                    if (searchTerm.isNotBlank() || tab == SettingsIndex.COMMON) {
                        if (searchTerm.isBlank()) {
                            Section(null) {
                                SetupGuide(guideExpanded, { guideExpanded = it }, { musicPicker = true }) { dest, sub, target ->
                                    aboutLink = ProjectLink.WEBSITE
                                    flashSetting = target
                                    tab = dest
                                    subTab = sub
                                }
                            }
                        }
                        SettingsShortcuts(searchTerm) { dest, sub, target ->
                            flashSetting = if (searchTerm.isNotBlank()) target else ""
                            if (dest == SettingsIndex.COMMON) guideExpanded = true
                            aboutLink = ProjectLink.entries.firstOrNull { it.label == target } ?: ProjectLink.WEBSITE
                            searchTerm = ""
                            tab = dest
                            subTab = sub
                        }
                    } else when (tab) {
                        0 -> secAccount()
                        1 -> when (curSub) {
                            0 -> secLayout()
                            1 -> secDock()
                            else -> secTopBar()
                        }
                        2 -> when (curSub) {
                            0 -> secWall()
                            1 -> secTheme()
                            2 -> secLyric()
                            else -> secScreen()
                        }
                        3 -> when (curSub) {
                            0 -> secContainer()
                            1 -> secCard()
                            else -> secMusic()
                        }
                        4 -> when (curSub) {
                            0 -> secSystem()
                            1 -> secVoice()
                            2 -> secPlugin()
                            else -> SceneSettings(contentScroll)
                        }
                        5 -> secTools()
                        else -> when (curSub) {
                            0 -> secAboutInfo()
                            1 -> secDevice()
                            2 -> secUpdate()
                            else -> secConfig()
                        }
                    }
                    Spacer(Modifier.height(26.dp))
                }
                }
            }
        }
    }

    diagLog?.let { DiagDialog(it) { diagLog = null } }

    if (musicPicker) {
        val apps = remember(musicPicker) { MusicEngine.installed(ctx) }
        val selected = remember(musicPicker) { Prefs.getMusicApp(ctx) }
        val icons = remember(musicPicker) { pkgIconMap(ctx, apps.map { it.pkg }) }
        androidx.compose.ui.window.Dialog(onDismissRequest = { musicPicker = false }) {
            Column(
                Modifier
                    .width(560.dp)
                    .clip(RoundedCornerShape(themeShapes().cardCorner))
                    .background(t.surface)
                    .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline)
                    .padding(20.dp)
            ) {
                Text(
                    text = "用哪个音乐应用",
                    color = t.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(12.dp))
                if (apps.isEmpty()) {
                    Text(
                        text = "一个都没找到。装个 QQ音乐、网易云或者本地播放器再回来。",
                        color = t.textSecondary,
                        fontSize = 15.sp
                    )
                } else {
                    val style = AppGridStyle(
                        tileBg = t.textPrimary.copy(alpha = 0.045f),
                        selectedBg = t.accent.copy(alpha = 0.14f),
                        textColor = t.textPrimary,
                        selectedTextColor = t.accent,
                        mutedTextColor = t.textTertiary,
                        accent = t.accent,
                        onAccent = t.onAccent,
                        fallbackBg = t.accent.copy(alpha = 0.12f),
                        selectedBorder = t.accent.copy(alpha = 0.55f),
                        tileHeight = 104.dp,
                        iconSize = 42.dp,
                        minTileWidth = 118.dp
                    )
                    AppGrid(
                        items = apps.map { app ->
                            AppGridItem(
                                key = app.pkg,
                                label = app.label,
                                icon = icons[app.pkg],
                                selected = app.pkg == selected
                            )
                        },
                        style = style,
                        modifier = Modifier.fillMaxWidth().height(350.dp),
                        onItemClick = { item ->
                            Prefs.setMusicApp(ctx, item.key)
                            musicPicker = false
                        }
                    )
                }
            }
        }
    }

    if (wallManagerOpen) {
        WallpaperManagerDialog(onClose = { wallManagerOpen = false })
    }
}

/**
 * 应用图标尺寸的变更信号。
 *
 * 应用页一直躺在 pager 里，切走只是滑出视野、组合并没有销毁；
 * 光把新值写进 SharedPreferences，那边不会自己去读。这里用个版本号
 * 把它叫醒，改完设置滑回去就是新尺寸，不用重启桌面。
 */
object AppIconSignal {
    val version = mutableStateOf(0)

    fun bump() {
        version.value = version.value + 1
    }
}

/**
 * 顶栏 / 底栏不透明度的变更信号。
 *
 * 桌面那边只在"切页"时重读一次偏好，滑条拖的同时写进 SharedPreferences
 * 没人看得到，表现成"拖了没反应，回桌面才变"。这里用版本号把它叫醒，
 * 拖动过程中顶栏和底栏就是跟着走的。
 */
object BarSignal {
    val version = mutableStateOf(0)

    fun bump() {
        version.value = version.value + 1
    }
}

/**
 * 底栏常用应用的变更信号。
 *
 * 列表本身存在 MainActivity 的 state 里（要解图标、要跟运行态对齐），
 * 设置页只是改偏好。没有这根线，改完回桌面还是老样子，得重启。
 */
object DockSignal {
    val version = mutableStateOf(0)

    fun bump() {
        version.value = version.value + 1
    }
}

/**
 * 全桌面字号。改的是 CompositionLocal 的 fontScale，
 * 只有字变大，卡片的 dp 尺寸不动，所以不会把版式撑歪。
 */
object FontSignal {
    val scale = mutableStateOf(1f)

    fun set(level: Int) {
        scale.value = when (level) {
            1 -> 1.06f
            2 -> 1.12f
            else -> 1f
        }
    }
}

/**
 * 自检结果：原样显示 root 命令的返回，不做美化 —— 要的就是能照着念的现场。
 */
@Composable
private fun DiagDialog(log: String, onDismiss: () -> Unit) {
    val t = LocalTokens.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier
                .fillMaxWidth(0.9f)
                .clip(RoundedCornerShape(themeShapes().cardCorner))
                .background(t.surface)
                .padding(24.dp)
        ) {
            Column {
                Text("分屏自检", color = t.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "把这段拍给我，能看出是 root 没给到还是 am 命令被阉了",
                    color = t.textTertiary,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(250.dp)
                        .clip(RoundedCornerShape(themeShapes().chipCorner))
                        .background(t.textPrimary.copy(alpha = 0.05f))
                        .padding(12.dp)
                ) {
                    Text(
                        text = log,
                        color = t.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PressableBox(onClick = onDismiss) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(themeShapes().chipCorner))
                                .background(t.accentSoft)
                                .padding(horizontal = 22.dp, vertical = 11.dp)
                        ) {
                            Text("知道了", color = t.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}


/**
 * 分屏适配：全屏左右两栏，窄屏上下堆叠。
 * 设置页内容固定，重复一份两栏布局不如让容器自己决定朝向。
 */@Composable
private fun TwoPane(
    compact: Boolean,
    modifier: Modifier = Modifier,
    left: @Composable () -> Unit,
    right: @Composable () -> Unit
) {
    if (compact) {
        Column(modifier.verticalScroll(rememberScrollState())) {
            left()
            right()
        }
    } else {
        Row(
            modifier = modifier.verticalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Column(Modifier.weight(1f)) { left() }
            Column(Modifier.weight(1f)) { right() }
        }
    }
}

/** 唤醒词候选：都是四音节、声母彼此拉开，离线匹配不容易串词 */
@Composable
internal fun Section(title: String?, content: @Composable () -> Unit) {
    val t = LocalTokens.current
    Column(Modifier.padding(bottom = 22.dp)) {
        // 二级 Tab 页面已经标了当前页名，不再在卡片上方重复一行小标题
        if (!title.isNullOrEmpty()) {
            Text(
                text = title,
                color = t.textTertiary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(8.dp))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(themeShapes().cardCornerCompact))
                .background(t.surface)
                .cardStroke(RoundedCornerShape(themeShapes().cardCornerCompact), t.hairline)
                .padding(18.dp)
        ) {
            content()
        }
    }
}

/** 三选一的小胶囊；`dot` 给了就在文字前面加个色点（颜色主题用） */
@Composable
private fun ModeChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    dot: Color? = null,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(themeShapes().chipCorner))
            .background(if (selected) t.accentSoft else t.textPrimary.copy(alpha = 0.06f))
            .border(
                1.dp,
                if (selected) t.accent.copy(alpha = 0.5f) else t.hairline,
                RoundedCornerShape(themeShapes().chipCorner)
            )
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dot != null) {
                Box(
                    Modifier
                        .size(11.dp)
                        .clip(RoundedCornerShape(50))
                        .background(dot)
                )
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = label,
                color = if (selected) t.accent else t.textSecondary,
                fontSize = 18.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        }
    }
}

/** 主题包体积：KB 以下不值得看，MB 才需要一位小数 */
private fun sizeText(bytes: Long): String = when {
    bytes <= 0L -> "—"
    bytes < 1024 * 1024 -> "${(bytes + 1023) / 1024} KB"
    else -> "%.1f MB".format(bytes / 1048576.0)
}

@Composable
internal fun ActionChip(label: String, onClick: () -> Unit) {
    val t = LocalTokens.current
    Box(
        Modifier
            .height(46.dp)
            .clip(RoundedCornerShape(themeShapes().chipCorner))
            .background(t.textPrimary.copy(alpha = 0.06f))
            .clickable { onClick() }
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = t.textSecondary, fontSize = 15.sp)
    }
}

@Composable
internal fun ServiceAddressField(
    label: String,
    value: String,
    placeholder: String,
    hint: String,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    onChange: (String) -> Unit
) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, color = t.textPrimary, fontSize = 15.sp)
        Spacer(Modifier.height(5.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(t.surface2)
                .cardStroke(RoundedCornerShape(10.dp), t.hairline)
                .padding(horizontal = 14.dp, vertical = 11.dp)
        ) {
            if (value.isEmpty()) {
                Text(placeholder, color = t.textTertiary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                visualTransformation = visualTransformation,
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = t.textPrimary,
                    fontSize = 14.sp
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(t.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (hint.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(hint, color = t.textTertiary, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

/** 一行带滑杆的设置：左标签、右数值、下面一条可拖的轨道 */
@Composable
private fun SliderRow(
    label: String,
    value: Float,
    valueText: String,
    onValue: (Float) -> Unit
) {
    val t = LocalTokens.current
    Column(Modifier.searchTarget(label)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, color = t.textPrimary, fontSize = 18.sp)
            Text(valueText, color = t.textSecondary, fontSize = 16.sp)
        }
        Spacer(Modifier.height(6.dp))
        LevelSlider(value = value, onChange = onValue)
    }
}

/**
 * 自绘滑杆。
 *
 * 不用 Material 的 Slider：它的拇指和轨道在这套色板里显得很"外来"，
 * 而且要单独改一堆颜色。这里就三条线加一个圆点，跟卡片的语言一致。
 */
@Composable
private fun LevelSlider(value: Float, onChange: (Float) -> Unit) {
    val t = LocalTokens.current
    val currentChange by androidx.compose.runtime.rememberUpdatedState(onChange)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .pointerInput(Unit) {
                detectTapGestures { off ->
                    currentChange((off.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    currentChange((change.position.x / size.width).coerceIn(0f, 1f))
                }
            }
    ) {
        val cy = size.height / 2f
        val trackH = 8.dp.toPx()
        val knobR = 9.dp.toPx()
        val w = size.width
        val x = (w * value.coerceIn(0f, 1f))

        drawRoundRect(
            color = t.textPrimary.copy(alpha = 0.10f),
            topLeft = Offset(0f, cy - trackH / 2f),
            size = Size(w, trackH),
            cornerRadius = CornerRadius(trackH / 2f)
        )
        drawRoundRect(
            color = t.accent,
            topLeft = Offset(0f, cy - trackH / 2f),
            size = Size(x, trackH),
            cornerRadius = CornerRadius(trackH / 2f)
        )
        drawCircle(color = t.accent, radius = knobR, center = Offset(x, cy))
        drawCircle(
            color = t.bg,
            radius = knobR * 0.45f,
            center = Offset(x, cy)
        )
    }
}

/** 工具一行：图标 + 名称说明 + 右侧动作按钮，下载时说明下面挂一条进度 */
@Composable
private fun ToolRow(
    packageName: String,
    installedVersion: Long,
    fallbackIcon: Int,
    title: String,
    desc: String,
    action: String,
    actionOn: Boolean,
    progress: Int,
    onClick: () -> Unit
) {
    // 与应用页共用已安装图标和主题覆盖。下载进度变化时不重新读取包资源。
    val context = LocalContext.current
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, packageName, installedVersion) {
        value = if (installedVersion <= 0) null else withContext(Dispatchers.IO) {
            com.example.carlauncher.data.AppRepository.iconOf(context, packageName)?.icon
        }
    }
    val painter = remember(icon) { icon?.let { androidx.compose.ui.graphics.painter.BitmapPainter(it) } }
    val t = LocalTokens.current
    Row(
        modifier = Modifier.fillMaxWidth().searchTarget(title),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painter ?: painterResource(fallbackIcon),
            contentDescription = null,
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(12.dp))
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = t.textPrimary, fontSize = 17.sp)
            Spacer(Modifier.height(3.dp))
            Text(desc, color = t.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
            if (progress >= 0) {
                Spacer(Modifier.height(7.dp))
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier
                        .fillMaxWidth(0.62f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(8.dp)),
                    color = t.accent,
                    trackColor = t.hairline
                )
            }
        }
        if (action.isEmpty()) return@Row
        Spacer(Modifier.width(14.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (actionOn) t.accentSoft else t.textSecondary.copy(alpha = 0.10f))
                .clickable(enabled = actionOn) { onClick() }
                .padding(horizontal = 18.dp, vertical = 15.dp)
        ) {
            Text(
                text = action,
                color = if (actionOn) t.accent else t.textSecondary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

/**
 * 壁纸卡片：日/夜两张并排，缩略图就是这一时段此刻真正铺在桌面上的那张。
 *
 * 没自己选过时直接把主题的实景背景按同一套坐标缩到这里画一遍，
 * 看到的什么就是什么。整张卡都是按钮，点一下进入文件夹选择器换图。
 */
@Composable
private fun WallCard(
    title: String,
    sub: String,
    thumb: ImageBitmap?,
    night: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(t.textPrimary.copy(alpha = 0.05f))
            .clickable { onClick() }
            .padding(8.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(116.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(t.textPrimary.copy(alpha = 0.06f))
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = "更换$title",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                val bd = LocalTheme.current.backdrop
                val res = when {
                    night && bd.wallNight != 0 -> bd.wallNight
                    else -> bd.wallDay
                }
                if (res != 0) {
                    Image(
                        painter = painterResource(res),
                        contentDescription = "更换$title",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    SkyBackdrop(Modifier.fillMaxSize())
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = t.textPrimary, fontSize = 16.sp)
                Spacer(Modifier.height(2.dp))
                Text(sub, color = t.textTertiary, fontSize = 12.sp)
            }
            Text("›", color = t.textTertiary, fontSize = 22.sp)
        }
    }
}

/**
 * 壁纸文件夹选择器：独立于系统文件选择器（这台车机没有 DocumentsUI），
 * 默认打开 /sdcard/CarLauncher/wallpapers/，里面放着当前主题的日/夜壁纸；
 * 也能点“上一级”去别的目录挑图，或者把别的图片丢进这个文件夹。
 */
@Composable
private fun WallpaperPickerDialog(
    ctx: Context,
    night: Boolean,
    onDismiss: () -> Unit,
    onPicked: (Boolean) -> Unit
) {
    val t = LocalTokens.current
    val root = remember { Environment.getExternalStorageDirectory() }
    val defaultDir = remember { Wallpaper.themeWallpaperDir() }
    var dir by remember { mutableStateOf(defaultDir) }
    val entries by produceState<List<PickEntry>>(emptyList(), dir.absolutePath) {
        value = withContext(Dispatchers.IO) {
            if (dir.absolutePath == defaultDir.absolutePath) {
                runCatching { Wallpaper.ensureThemeWallpapers(ctx) }
            }
            val imageExt = setOf("jpg", "jpeg", "png", "webp", "bmp")
            dir.listFiles()?.mapNotNull { f ->
                when {
                    f.isDirectory && !f.name.startsWith(".") -> PickEntry(f, true)
                    f.isFile && f.extension.lowercase() in imageExt -> PickEntry(f, false)
                    else -> null
                }
            }?.sortedWith(compareBy({ !it.isDir }, { it.file.name.lowercase() })) ?: emptyList()
        }
    }
    val shownPath = "内部存储" + dir.absolutePath.removePrefix(root.absolutePath)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.82f)
                .heightIn(max = 620.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(t.surface)
                .cardStroke(RoundedCornerShape(16.dp), t.hairline)
                .padding(18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (night) "更换夜间壁纸" else "更换日间壁纸",
                        color = t.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = shownPath,
                        color = t.textTertiary,
                        fontSize = 12.sp
                    )
                }
                ModeChip("上一级", false, Modifier.width(96.dp)) {
                    val p = dir.parentFile
                    if (p != null && p.absolutePath.startsWith(root.absolutePath)) dir = p
                }
                Spacer(Modifier.width(8.dp))
                ModeChip("关闭", false, Modifier.width(88.dp)) { onDismiss() }
            }
            Spacer(Modifier.height(12.dp))
            if (entries.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                    Text("这个文件夹里没有图片", color = t.textTertiary, fontSize = 14.sp)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 470.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(entries, key = { it.file.absolutePath }) { e ->
                        PickGridItem(e) {
                            if (e.isDir) {
                                dir = e.file
                            } else {
                                val uri = Uri.fromFile(e.file)
                                runCatching { Wallpaper.set(ctx, uri, night = night) }
                                    .onSuccess {
                                        Toast.makeText(
                                            ctx,
                                            if (night) "夜间壁纸已换" else "日间壁纸已换",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        onPicked(night)
                                    }
                                    .onFailure {
                                        Toast.makeText(
                                            ctx,
                                            "这张图读不了：${it.message}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class PickEntry(val file: java.io.File, val isDir: Boolean)

@Composable
private fun PickGridItem(e: PickEntry, onClick: () -> Unit) {
    val t = LocalTokens.current
    val bmp by produceState<ImageBitmap?>(null, e.file.absolutePath) {
        if (!e.isDir) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    BitmapFactory.decodeFile(e.file.absolutePath, opts)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(t.textPrimary.copy(alpha = 0.05f))
            .clickable { onClick() }
            .padding(6.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(t.textPrimary.copy(alpha = 0.07f)),
            contentAlignment = Alignment.Center
        ) {
            when {
                e.isDir -> Text("文件夹", color = t.textSecondary, fontSize = 14.sp)
                bmp != null -> Image(
                    bitmap = bmp!!,
                    contentDescription = e.file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                else -> Text("图片", color = t.textTertiary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            e.file.name,
            color = t.textPrimary,
            fontSize = 12.sp,
            maxLines = 1
        )
    }
}

/** 标题 + 说明 + 右侧动作 */
private val LocalSearchTarget = androidx.compose.runtime.compositionLocalOf { "" }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.searchTarget(title: String): Modifier {
    if (LocalSearchTarget.current != title) return this
    val request = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(request) {
        androidx.compose.runtime.withFrameNanos { }
        request.bringIntoView()
    }
    return bringIntoViewRequester(request).background(LocalTokens.current.accentSoft, RoundedCornerShape(12.dp))
}

@Composable
internal fun SettingRow(
    title: String,
    desc: String,
    state: String,
    ok: Boolean,
    toggle: Boolean = false,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    Row(
        Modifier
            .fillMaxWidth()
            .searchTarget(title)
            .clip(RoundedCornerShape(themeShapes().chipCorner))
            .then(if (toggle) Modifier.toggleable(value = ok, role = androidx.compose.ui.semantics.Role.Switch) { onClick() }
                else Modifier.clickable { onClick() })
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = t.textPrimary, fontSize = 17.sp)
            Spacer(Modifier.height(3.dp))
            Text(desc, color = t.textTertiary, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        if (toggle) {
            androidx.compose.material3.Switch(
                checked = ok, onCheckedChange = null,
                colors = androidx.compose.material3.SwitchDefaults.colors(
                    checkedTrackColor = t.accent, checkedThumbColor = t.surface,
                    uncheckedTrackColor = t.textTertiary.copy(alpha = .30f),
                    uncheckedBorderColor = Color.Transparent, uncheckedThumbColor = t.surface
                )
            )
        } else Text(
            text = state,
            color = if (ok) t.accent else t.textSecondary,
            fontSize = 15.sp,
            fontWeight = if (ok) FontWeight.Medium else FontWeight.Normal
        )
    }
}

/** 一行里放几个互斥选项：点一下就生效，不用进二级页 */
@Composable
internal fun SegmentedRow(
    title: String,
    desc: String,
    options: List<Pair<String, String>>,
    current: String,
    onPick: (String) -> Unit
) {
    val t = LocalTokens.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = t.textPrimary, fontSize = 17.sp)
            Spacer(Modifier.height(3.dp))
            Text(desc, color = t.textTertiary, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            options.forEach { (value, label) ->
                val on = value == current
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (on) t.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
                        .border(
                            1.dp,
                            if (on) t.accent.copy(alpha = 0.5f) else t.hairline,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { onPick(value) }
                        .padding(horizontal = 11.dp, vertical = 7.dp)
                ) {
                    Text(
                        label,
                        color = if (on) t.accent else t.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
internal fun InfoLine(label: String, value: String) {
    val t = LocalTokens.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = t.textSecondary, fontSize = 15.sp)
        Text(value, color = t.textTertiary, fontSize = 15.sp)
    }
}

// ---------------- 系统交互 ----------------

private fun isDefaultHomeApp(ctx: Context): Boolean = runCatching {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    @Suppress("DEPRECATION")
    val resolved = ctx.packageManager.resolveActivity(intent, 0)
    resolved?.activityInfo?.packageName == ctx.packageName
}.getOrDefault(false)

/** 一个能当主屏幕的应用 */
private data class HomeChoice(val pkg: String, val cls: String, val label: String)

/**
 * 系统里所有声明了 HOME 的应用。
 *
 * 原厂桌面、本桌面、第三方桌面（Nova 之类）都会在这里；`com.android.settings`
 * 那种冒充主屏幕的系统页排掉，留着也没法选。
 */
private fun homeChoices(ctx: Context): List<HomeChoice> = runCatching {
    val pm = ctx.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    @Suppress("DEPRECATION")
    pm.queryIntentActivities(intent, 0).mapNotNull { ri ->
        val ai = ri.activityInfo ?: return@mapNotNull null
        if (ai.packageName == "android" || ai.packageName == "com.android.settings") return@mapNotNull null
        val label = runCatching { ai.loadLabel(pm).toString() }.getOrDefault(ai.packageName)
        HomeChoice(ai.packageName, ai.name, label)
    }.distinctBy { it.pkg }
}.getOrDefault(emptyList())

/** 当前默认主屏幕是哪个包 */
private fun currentHomePkg(ctx: Context): String = runCatching {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    @Suppress("DEPRECATION")
    ctx.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName.orEmpty()
}.getOrDefault("")

/** 当前默认主屏幕叫什么 */
private fun currentHomeLabel(ctx: Context): String {
    val pkg = currentHomePkg(ctx)
    if (pkg.isBlank()) return "未知"
    if (pkg == ctx.packageName) return "本桌面"
    return runCatching {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)
}

/**
 * 把某个应用设成默认主屏幕。
 *
 * `cmd package set-home-activity` 是系统自己的入口，比改 Settings 值稳；
 * 它要 shell/root 身份，失败就退回系统选择器让用户自己点一次 —— 不硬来。
 */
private fun setDefaultHome(ctx: Context, pkg: String, cls: String): Boolean {
    val r = RootShell.exec("cmd package set-home-activity $pkg/$cls", 12).orEmpty()
    val now = currentHomePkg(ctx)
    return now == pkg || r.contains("Success")
}

/** 弹一份装了的主屏幕列表，选一个当默认桌面 */
@Composable
private fun HomePickerDialog(
    ctx: Context,
    currentIsSelf: Boolean,
    onPick: (HomeChoice) -> Unit,
    onOpenSystem: () -> Unit,
    onDismiss: () -> Unit
) {
    val t = LocalTokens.current
    val choices = remember { homeChoices(ctx) }
    val curPkg = remember { currentHomePkg(ctx) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(themeShapes().cardCorner))
                .background(t.surface)
                .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline)
                .padding(20.dp)
        ) {
            Text(
                text = "开机进哪个桌面",
                color = t.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "选本桌面，容器里的应用才能直接点开；换回原厂桌面后，这块就交还给原厂",
                color = t.textTertiary,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(10.dp))
            if (choices.isEmpty()) {
                Text(
                    text = "一个都没读到，去系统设置里选吧",
                    color = t.textSecondary,
                    fontSize = 15.sp
                )
            }
            choices.forEach { c ->
                val isCur = if (currentIsSelf) c.pkg == ctx.packageName else c.pkg == curPkg
                PressableBox(onClick = { onPick(c) }) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (c.pkg == ctx.packageName) "本桌面 · ${c.label}" else c.label,
                            color = t.textPrimary,
                            fontSize = 17.sp,
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                        if (isCur) Text("当前", color = t.accent, fontSize = 14.sp)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            ActionChip("打开系统默认应用设置") { onOpenSystem() }
        }
    }
}

/** 跳到本应用的"显示在其他应用上层"授权页，让悬浮分屏球能挂出来 */
private fun openOverlaySettings(ctx: Context) {
    val ok = runCatching {
        ctx.startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:${ctx.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess
    if (!ok) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

internal fun openHomeSettings(ctx: Context) {
    // 记录用户主动进入了系统默认桌面设置，返回/下次开机时同步其选择，避免被开机自愈改回
    com.example.carlauncher.util.HomeController.noteHomeSettingsOpened(ctx)
    val ok = runCatching {
        ctx.startActivity(
            Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess
    if (!ok) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

private fun versionName(ctx: Context): String = runCatching {
    @Suppress("DEPRECATION")
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "—"
}.getOrDefault("—")

/**
 * 单个应用的启动方式。
 *
 * 为什么需要手动指定：有些车机应用在清单里锁死 `resizeableActivity=false`
 * （酷狗车机版就是），系统不允许把它直接投到虚拟屏，只能"先在主屏起来再搬"，
 * 那一下必然闪一帧全屏。与其替用户猜，不如让他自己挑一次：
 * 虚拟屏＝认那一帧换大画面；自由窗口＝主屏上开可缩放窗口，不闪；全屏＝铺满。
 */
@Composable
private fun LaunchModeDialog(onDismiss: () -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val apps = remember { com.example.carlauncher.data.AppRepository.load(ctx) }
    var tick by remember { mutableStateOf(0) }

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(themeShapes().cardCorner))
                .background(t.surface)
                .padding(20.dp)
        ) {
            Column {
                Text(
                    "应用启动方式",
                    color = t.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "虚拟屏＝跑在桌面容器里，锁死全屏的应用会闪一帧；自由窗口＝主屏上开一个窗口，不闪；全屏＝铺满。",
                    color = t.textTertiary,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    apps.forEach { app ->
                        val cur = remember(tick, app.packageName) {
                            com.example.carlauncher.data.Prefs.launchMode(ctx, app.packageName)
                        }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 7.dp)
                        ) {
                            Text(
                                app.label,
                                color = t.textPrimary,
                                fontSize = 14.sp,
                                maxLines = 1
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                listOf(
                                    com.example.carlauncher.data.Prefs.MODE_AUTO to "自动",
                                    com.example.carlauncher.data.Prefs.MODE_VIRT to "虚拟屏",
                                    com.example.carlauncher.data.Prefs.MODE_FREE to "自由窗",
                                    com.example.carlauncher.data.Prefs.MODE_FULL to "全屏",
                                ).forEach { (m, label) ->
                                    val on = cur == m
                                    PressableBox(onClick = {
                                        com.example.carlauncher.data.Prefs
                                            .setLaunchMode(ctx, app.packageName, m)
                                        tick++
                                    }) {
                                        Box(
                                            Modifier
                                                .padding(end = 8.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(
                                                    if (on) t.accentSoft
                                                    else t.textPrimary.copy(alpha = 0.05f)
                                                )
                                                .padding(horizontal = 14.dp, vertical = 7.dp)
                                        ) {
                                            Text(
                                                label,
                                                color = if (on) t.accent else t.textSecondary,
                                                fontSize = 13.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PressableBox(onClick = onDismiss) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(themeShapes().chipCorner))
                                .background(t.accentSoft)
                                .padding(horizontal = 22.dp, vertical = 11.dp)
                        ) {
                            Text("完成", color = t.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}



/** 设置页里"首页容器应用"这一行显示什么 */
private fun containerAppLabel(ctx: Context): String {
    val pkg = Prefs.containerApp(ctx) ?: return "跟导航应用走"
    val name = runCatching {
        com.example.carlauncher.data.AppRepository.load(ctx)
            .firstOrNull { it.packageName == pkg }?.label
    }.getOrNull()
    return name ?: pkg
}

/** 按包名批量取应用图标，给应用宫格用；取不到返回 null 由宫格画首字兜底 */
private fun pkgIconMap(ctx: android.content.Context, pkgs: List<String>): Map<String, androidx.compose.ui.graphics.ImageBitmap?> =
    pkgs.associateWith { pkg ->
        runCatching {
            val d = ctx.packageManager.getApplicationIcon(pkg)
            val bmp = if (d is android.graphics.drawable.BitmapDrawable && d.bitmap != null) {
                d.bitmap
            } else {
                val w = d.intrinsicWidth.coerceAtLeast(1)
                val h = d.intrinsicHeight.coerceAtLeast(1)
                val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(b)
                d.setBounds(0, 0, w, h)
                d.draw(c)
                b
            }
            bmp.asImageBitmap()
        }.getOrNull()
    }

/** 选一个应用绑到首页左边那个容器里 */
@Composable
private fun ContainerAppDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    val apps = remember { com.example.carlauncher.data.AppRepository.load(ctx) }
    val cur = remember { Prefs.containerApp(ctx) }
    // 已装地图单独提到最前面：用户想把容器默认应用切成百度/高德时一眼就能找到，
    // 不用在整份应用宫格里翻。
    val navChoices = remember {
        com.example.carlauncher.nav.NavEngine.installed(ctx).mapNotNull { nav ->
            com.example.carlauncher.nav.NavEngine.pkgOf(ctx, nav)?.let { pkg -> nav to pkg }
        }
    }
    val navPkgs = remember { navChoices.map { it.second }.toSet() }
    val otherApps = remember {
        apps.filter { it.packageName !in navPkgs }
    }
    val style = AppGridStyle(
        tileBg = t.textPrimary.copy(alpha = 0.045f),
        selectedBg = t.accent.copy(alpha = 0.14f),
        textColor = t.textPrimary,
        selectedTextColor = t.accent,
        mutedTextColor = t.textTertiary,
        accent = t.accent,
        onAccent = t.onAccent,
        fallbackBg = t.accent.copy(alpha = 0.12f),
        selectedBorder = t.accent.copy(alpha = 0.55f),
        tileHeight = 104.dp,
        iconSize = 42.dp,
        minTileWidth = 118.dp
    )

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(560.dp)
                .clip(RoundedCornerShape(themeShapes().cardCorner))
                .background(t.surface)
                .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline)
                .padding(20.dp)
        ) {
            Text(
                text = "容器默认应用",
                color = t.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "首页容器里默认打开它；选百度/高德地图时会把默认导航一并切过去。",
                color = t.textSecondary,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(12.dp))
            PressableBox(onClick = {
                Prefs.setContainerApp(ctx, null)
                com.example.carlauncher.nav.NavEngine.invalidate()
                com.example.carlauncher.nav.NavEngine.current(ctx)?.let {
                    com.example.carlauncher.nav.TrafficRepo.setDefaultSource(it.id, it.label)
                }
                Toast.makeText(ctx, "容器改回跟随导航应用", Toast.LENGTH_SHORT).show()
                onDismiss()
            }) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.textPrimary.copy(alpha = 0.045f))
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "跟导航应用走",
                        color = t.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    if (cur == null) Text("当前", color = t.accent, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(350.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (navChoices.isNotEmpty()) {
                    Text(
                        text = "已安装地图",
                        color = t.textTertiary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(start = 2.dp, bottom = 6.dp)
                    )
                    AppGrid(
                        items = navChoices.map { (nav, pkg) ->
                            val info = apps.firstOrNull { it.packageName == pkg }
                            AppGridItem(
                                key = "nav_" + pkg,
                                label = info?.label ?: nav.label,
                                icon = info?.icon,
                                selected = pkg == cur
                            )
                        },
                        style = style,
                        lazy = false,
                        onItemClick = { item ->
                            val pkg = item.key.removePrefix("nav_")
                            val nav = navChoices.firstOrNull { it.second == pkg }?.first ?: return@AppGrid
                            Prefs.setContainerApp(ctx, pkg)
                            com.example.carlauncher.nav.NavEngine.setCurrent(ctx, nav)
                            Toast.makeText(
                                ctx,
                                "容器默认应用已设为「${item.label}」，默认导航同步切换",
                                Toast.LENGTH_SHORT
                            ).show()
                            onDismiss()
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "全部应用",
                        color = t.textTertiary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(start = 2.dp, bottom = 6.dp)
                    )
                }
                AppGrid(
                    items = otherApps.map { app ->
                        AppGridItem(
                            key = app.packageName,
                            label = app.label,
                            icon = app.icon,
                            selected = app.packageName == cur
                        )
                    },
                    style = style,
                    lazy = false,
                    onItemClick = { item ->
                        Prefs.setContainerApp(ctx, item.key)
                        com.example.carlauncher.nav.NavEngine.invalidate()
                        com.example.carlauncher.nav.NavEngine.current(ctx)?.let {
                            com.example.carlauncher.nav.TrafficRepo.setDefaultSource(it.id, it.label)
                        }
                        Toast.makeText(ctx, "首页容器已绑定到「${item.label}」", Toast.LENGTH_SHORT).show()
                        onDismiss()
                    }
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PressableBox(onClick = onDismiss) {
                    Text(
                        text = "关闭",
                        color = t.textSecondary,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

// ---------------- 配置备份 ----------------

/**
 * 配置文件放哪儿：`/sdcard/YeJing/config.txt`。
 *
 * 不用 SAF 是因为这台车机上"选目录"那套界面根本没人用；
 * 固定一个路径，用户拿车机连电脑、或者用文件管理器一看就能找到。
 *
 * 改名前的目录是 `CarLauncher`，导入时仍然认它 —— 老备份不能因为改个名就读不出来。
 */
private const val CONFIG_DIR = "YeJing"
private const val CONFIG_DIR_LEGACY = "CarLauncher"

private fun configFile(): java.io.File =
    java.io.File(Environment.getExternalStorageDirectory(), "$CONFIG_DIR/config.txt")

/** 改名前的老路径，只读不写 */
private fun legacyConfigFile(): java.io.File =
    java.io.File(Environment.getExternalStorageDirectory(), "$CONFIG_DIR_LEGACY/config.txt")

/** 主路径写不进去（没给写权限）时退到应用自己的外置目录，用户照样能拿文件管理器找到 */
private fun configFileFallback(ctx: Context): java.io.File =
    java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "config.txt")

sealed interface ImportOutcome {
    data class Ok(val count: Int) : ImportOutcome
    object NotFound : ImportOutcome
    object TooNew : ImportOutcome
    object Corrupt : ImportOutcome
}

/** 导出：带 schema 头的 key=type:value 文本，旧版桌面也能读；主题偏好一并在内 */
private fun exportConfig(ctx: Context): String? {
    val body = com.example.carlauncher.data.ConfigCodec.encodeExport(
        PortableSettings.export(ctx),
        com.example.carlauncher.data.ConfigCodec.CURRENT_SCHEMA
    )
    val main = configFile()
    val wrote = runCatching {
        main.parentFile?.mkdirs()
        main.writeText(body)
        main.isFile && main.length() > 0
    }.getOrDefault(false)
    if (wrote) return main.absolutePath
    val fb = configFileFallback(ctx)
    return runCatching {
        fb.parentFile?.mkdirs()
        fb.writeText(body)
        fb.absolutePath
    }.getOrNull()
}

/** 导入：先按 schema 迁移，认不出来的行跳过；未知版本/损坏文件明确报原因 */
private fun importConfig(ctx: Context, parts: Set<PortableSettings.Part>): ImportOutcome {
    val candidates = listOf(configFile(), legacyConfigFile(), configFileFallback(ctx))
    val f = candidates.filter { it.isFile }.maxByOrNull { it.lastModified() } ?: return ImportOutcome.NotFound
    if (f.length() !in 1L..4_194_304L) return ImportOutcome.Corrupt
    val text = runCatching { f.readText() }.getOrNull() ?: return ImportOutcome.Corrupt
    return when (val dec = com.example.carlauncher.data.ConfigCodec.decodeExport(text)) {
        com.example.carlauncher.data.ConfigCodec.DecodeResult.Empty -> ImportOutcome.NotFound
        is com.example.carlauncher.data.ConfigCodec.DecodeResult.TooNew -> ImportOutcome.TooNew
        is com.example.carlauncher.data.ConfigCodec.DecodeResult.Ok -> {
            runCatching {
                checkNotNull(com.example.carlauncher.data.ConfigSnapshots.capture(ctx, "before_import"))
                val migrated = com.example.carlauncher.data.ConfigMigrations.migrateEntries(dec.entries, dec.schema)
                val n = PortableSettings.restore(ctx, migrated, parts, pause = true)
                if (n > 0) com.example.carlauncher.data.ConfigMigrations.markCurrent(ctx)
                if (n > 0) ImportOutcome.Ok(n) else ImportOutcome.Corrupt
            }.getOrDefault(ImportOutcome.Corrupt)
        }
    }
}

// ---------------- 主题效果图卡片 ----------------

/**
 * UI 主题的选择卡片：上面一张实拍效果图，下面一行名字，选中时描边加亮。
 *
 * 16:9 的首页缩略图展示两套桌面的卡片方向和底栏位置。
 */
@Composable
private fun ThemePreviewCard(
    name: String,
    previewId: Int,
    previewPath: String? = null,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    val corner = RoundedCornerShape(themeShapes().cardCorner)
    // 主题包自带的效果图：640×360 上下，解一张 30KB 的图不心疼；
    // 没带的（两套内置以外的一切）退回色样，至少能看出是哪一套
    val packPreview = remember(previewPath) {
        previewPath?.let { p ->
            runCatching { android.graphics.BitmapFactory.decodeFile(p) }.getOrNull()?.asImageBitmap()
        }
    }
    Column(
        modifier
            .clip(corner)
            .background(if (selected) t.accent.copy(alpha = 0.12f) else t.surface.copy(alpha = 0.5f))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) t.accent else t.hairline.copy(alpha = 0.6f),
                shape = corner
            )
            .clickable { onClick() }
            .padding(6.dp)
    ) {
        if (packPreview != null) {
            Image(
                bitmap = packPreview,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
            )
        } else if (previewId != 0) {
            Image(
                painter = painterResource(previewId),
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
            )
        } else {
            // 主题包带来的版式没有现成效果图，就用它自己的底色 / 强调色画一块色样，
            // 至少能看出是哪一套，也不挡选择。
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        androidx.compose.ui.graphics.Brush.linearGradient(
                            listOf(t.bg2, t.accent.copy(alpha = 0.55f), t.bg)
                        )
                    )
            ) {
                Text(
                    text = "主题包",
                    color = t.textPrimary.copy(alpha = 0.75f),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = name,
                color = if (selected) t.accent else t.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.weight(1f))
            if (selected) {
                Text("使用中", color = t.accent, fontSize = 12.sp)
            }
        }
    }
}

/**
 * 容器系统注入的状态页：把"安装 → 去 LSPosed 启用 → 重启"三步摊开，
 * 按钮按当前状态给，用户不用记顺序。
 */
@Composable
private fun PaneInjectDialog(state: Int, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var confirmRestart by remember { mutableStateOf(false) }

    androidx.compose.ui.window.Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Box(
            Modifier
                .fillMaxWidth(0.72f)
                .clip(RoundedCornerShape(themeShapes().cardCorner))
                .background(t.surface)
                .padding(22.dp)
        ) {
            Column {
                Text(
                    when (state) {
                        PaneInject.NO_MODULE -> "需要补丁模块"
                        PaneInject.STALE -> "补丁没生效"
                        PaneInject.READY -> "补丁已生效"
                        else -> "容器系统注入"
                    },
                    color = t.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    when (state) {
                        PaneInject.NO_MODULE ->
                            "这台系统的启动逻辑会把容器里的页面搬回主屏。装一个系统侧补丁就能修好，不用改 ROM。"
                        PaneInject.STALE ->
                            "模块装了，但没真的挂上。常见三种原因：LSPosed 里没启用、作用域没勾「系统框架」、启用后没重启。"
                        else ->
                            "已经生效，容器里的页面不会再被搬回主屏。"
                    },
                    color = t.textTertiary,
                    fontSize = 13.sp
                )
                if (note.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(note, color = t.accent, fontSize = 13.sp)
                }
                Spacer(Modifier.height(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (state) {
                        PaneInject.NO_MODULE -> {
                            ActionChip(if (busy) "正在安装…" else "安装补丁模块") {
                                if (!busy) {
                                    busy = true
                                    note = ""
                                    PaneInject.install(ctx) { ok, msg ->
                                        busy = false
                                        note = msg
                                        if (ok) onChanged()
                                    }
                                }
                            }
                            ActionChip("先不开，按系统原行为用") {
                                Prefs.setPaneInject(ctx, false)
                                onChanged()
                                onDismiss()
                            }
                        }
                        PaneInject.STALE -> {
                            ActionChip("去 LSPosed 启用") {
                                note = if (PaneInject.openLsposed(ctx))
                                    "启用「系统框架」作用域后回来点重启"
                                else
                                    "没找到 LSPosed 管理器，请在模块管理器里手动启用"
                            }
                            ActionChip(if (confirmRestart) "确认重启（约 1 分钟）" else "重启生效") {
                                if (confirmRestart) {
                                    note = "正在重启，稍后会自动回到桌面"
                                    PaneInject.restartZygote()
                                } else {
                                    confirmRestart = true
                                    note = "画面会断一下，桌面会自动回来，不用手动开机"
                                }
                            }
                            ActionChip("关掉注入") {
                                Prefs.setPaneInject(ctx, false)
                                onChanged()
                                onDismiss()
                            }
                        }
                        else -> {
                            ActionChip("关掉注入") {
                                Prefs.setPaneInject(ctx, false)
                                onChanged()
                                onDismiss()
                            }
                            ActionChip("关闭") { onDismiss() }
                        }
                    }
                }
            }
        }
    }
}
