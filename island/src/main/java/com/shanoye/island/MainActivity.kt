package com.shanoye.island

import com.shanoye.uikit.panelAccent
import com.shanoye.uikit.panelInk

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.shanoye.uikit.AppGrid
import com.shanoye.uikit.AppGridItem
import com.shanoye.uikit.AppGridStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
        }
        setContent {
            IslandSettingsScreen(onBack = { finish() })
        }
    }

    override fun onResume() {
        super.onResume()
        DynamicIslandService.sync(applicationContext)
        DynamicIslandService.setSettingsVisible(true)
        DynamicIslandService.refreshConfig(applicationContext)
        PluginReport.push(applicationContext)
    }

    override fun onPause() {
        DynamicIslandService.setSettingsVisible(false)
        super.onPause()
    }
}

private data class SettingsSkin(
    val bgTop: Color,
    val bgBottom: Color,
    val card: Color,
    val cardBorder: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val trackOff: Color,
    val chipBg: Color
)

private fun skinOf(dark: Boolean, hostAccent: Long? = null): SettingsSkin {
    val seed = hostAccent?.let { Color(it.toInt()) }
        ?: if (dark) darkBase().accent else lightBase().accent
    val accent = panelAccent(seed, dark)
    return if (dark) SettingsSkin(
        bgTop = Color(0xFF0B0F15),
        bgBottom = Color(0xFF121924),
        card = Color(0xFF171D27),
        cardBorder = Color(0x1FFFFFFF),
        text = Color(0xFFF4F7FA),
        text2 = Color(0xFFB8C2CF),
        text3 = Color(0xFF7F8B9B),
        accent = accent,
        onAccent = panelInk(dark),
        accentSoft = accent.copy(alpha = 0.16f),
        trackOff = Color(0x33FFFFFF),
        chipBg = Color(0x1FFFFFFF)
    ) else SettingsSkin(
        bgTop = Color(0xFFEEF3F7),
        bgBottom = Color(0xFFDDE8F0),
        card = Color(0xFFFDFEFF),
        cardBorder = Color(0x14101A24),
        text = Color(0xFF0F141A),
        text2 = Color(0xFF45515F),
        text3 = Color(0xFF7D8896),
        accent = accent,
        onAccent = panelInk(dark),
        accentSoft = accent.copy(alpha = 0.12f),
        trackOff = Color(0x290F141A),
        chipBg = Color(0x0F0F141A)
    )
}

@Composable
private fun Modifier.clickNoRipple(onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    return clickable(interactionSource = src, indication = null, onClick = onClick)
}

private fun openOverlaySettings(ctx: Context) {
    val ok = runCatching {
        ctx.startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${ctx.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess
    if (!ok) {
        runCatching {
            ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

private val TAB_LABELS = listOf(
    "overview" to "概览",
    "media" to "媒体",
    "plugins" to "组件",
    "control" to "控制"
)

internal data class LaunchApp(val pkg: String, val label: String)

private const val CAT_COMMON = "common"
private const val CAT_BASIC = "basic"
private const val CAT_LOOK = "look"
private const val CAT_GLASS = "glass"
private const val CAT_NAV = "nav"
private const val CAT_DYNAMICS = "dynamics"
private const val CAT_DIAG = "diag"

private data class SettingsCategory(val id: String, val label: String, val subtitle: String)

private val SETTINGS_CATEGORIES = listOf(
    SettingsCategory(CAT_COMMON, "常用", "高频开关与外观"),
    SettingsCategory(CAT_BASIC, "基础与显示", "启用、权限、歌词、插件"),
    SettingsCategory(CAT_LOOK, "外观与布局", "大小、位置、页面、主题"),
    SettingsCategory(CAT_GLASS, "液态与玻璃", "毛玻璃、背景、动画、极细边"),
    SettingsCategory(CAT_NAV, "导航与全屏", "巡航态、安静模式、收起态"),
    SettingsCategory(CAT_DYNAMICS, "动态与活动", "停留时长、自动收起"),
    SettingsCategory(CAT_DIAG, "诊断与说明", "运行状态、控制、使用说明")
)

private data class SettingHit(val title: String, val category: String, val desc: String, val keywords: String = "")

/** 设置搜索索引：只存标题和所属分类，不复制控件本身 */
private val SETTINGS_INDEX = listOf(
    SettingHit("启用灵动岛", CAT_BASIC, "总开关、悬浮窗权限与运行状态", "开关 关闭 开启 enabled"),
    SettingHit("开机自启", CAT_BASIC, "开机后自动恢复顶部胶囊", "自启动 boot"),
    SettingHit("悬浮窗权限", CAT_BASIC, "显示在其他应用上层的系统授权", "权限 overlay 授权"),
    SettingHit("媒体胶囊显示歌词", CAT_BASIC, "收起态优先显示当前歌词", "歌词 lyrics"),
    SettingHit("显示歌词翻译", CAT_BASIC, "外文歌曲显示中文翻译", "翻译 lyrics translation"),
    SettingHit("插件动态提示", CAT_BASIC, "插件变化时弹成实时活动", "插件 动态 事件"),
    SettingHit("气泡提示音", CAT_BASIC, "弹出气泡时播放提示音", "声音 铃声 音效"),
    SettingHit("插件常驻位", CAT_BASIC, "收起态右侧轮播插件胶囊", "胶囊 常驻 插件"),
    SettingHit("点面板外部", CAT_BASIC, "仅收起或收起并透传", "点击 外部 透传"),
    SettingHit("灵动岛大小", CAT_LOOK, "整体缩放 100% 到 150%", "缩放 字号 大小 scale"),
    SettingHit("收起态小野位置", CAT_LOOK, "小野放在左侧或右侧", "小野 位置 宠物 左 右"),
    SettingHit("防烧屏微位移", CAT_LOOK, "长时间亮屏时缓慢错位防烧屏", "烧屏 微位移 burn"),
    SettingHit("标签页配置", CAT_LOOK, "拖拽排序、隐藏或显示页面", "标签 页面 排序 隐藏 tab"),
    SettingHit("显示性能数据", CAT_LOOK, "概览和胶囊的性能数据", "cpu gpu ram 内存"),
    SettingHit("常用应用", CAT_LOOK, "自定义概览底栏，最多 12 个应用", "启动条 快捷 入口 dock 添加 自定义应用"),
    SettingHit("主题配色", CAT_LOOK, "跟随桌面、浅色、深色、胭脂、晴空、车机强光", "主题 颜色 配色 theme"),
    SettingHit("恢复默认外观", CAT_LOOK, "重置大小、位置、主题与布局", "恢复 重置 默认 reset"),
    SettingHit("毛玻璃质感", CAT_GLASS, "壁纸磨砂或半透明玻璃", "毛玻璃 磨砂 玻璃 模糊 glass"),
    SettingHit("展开背景不透明度", CAT_GLASS, "70% 到 100% 展开面板底色", "背景 透明度 浓度 不透明度"),
    SettingHit("磨砂刷新频率", CAT_GLASS, "流畅高刷新或性能优先低频", "刷新 频率 性能 磨砂"),
    SettingHit("液态呼吸与水波", CAT_GLASS, "流畅动画或省电静态轮廓", "呼吸 水波 动画 省电 液态"),
    SettingHit("极细边流光", CAT_GLASS, "标准、慢速或关闭扫光", "流光 极细边 动画 扫光"),
    SettingHit("极细边高度", CAT_GLASS, "6dp 到 16dp 视觉高度", "极细边 高度 细条"),
    SettingHit("巡航态", CAT_NAV, "后台巡航时显示车道、信号灯与音乐", "巡航 驾驶 车道 红绿灯 限速 音乐 歌词"),
    SettingHit("导航时安静模式", CAT_NAV, "导航中语音不自动展开面板", "导航 安静 语音 展开"),
    SettingHit("导航时收起态显示", CAT_NAV, "导航+迷你媒体、仅导航或仅转向提醒", "导航 收起 媒体 转向"),
    SettingHit("导航台显示模式", CAT_NAV, "详细含车速限速电子眼路况条，简洁保留原布局", "导航台 详细 简洁 车速 限速 电子眼 路况"),
    SettingHit("全屏应用时自动极细边", CAT_NAV, "进入全屏应用后自动收成细边", "全屏 极细边 自动 应用"),
    SettingHit("自动进入极细边时间", CAT_NAV, "3 秒到 8 秒后进入极细边", "极细边 时间 延迟"),
    SettingHit("点按极细边", CAT_NAV, "先回常规胶囊或直接展开面板", "极细边 点击 展开"),
    SettingHit("临时活动停留时长", CAT_DYNAMICS, "系统 HUD 与插件提醒停留 3 到 8 秒", "临时活动 停留 时长 HUD 提醒"),
    SettingHit("面板自动收起", CAT_DYNAMICS, "展开后无操作自动缩回的时间", "自动收起 收起 时间 超时"),
    SettingHit("常驻页面策略", CAT_DYNAMICS, "全部按时、媒体页常驻、媒体+组件常驻", "常驻 收起 媒体 组件"),
    SettingHit("运行状态诊断", CAT_DIAG, "桌面桥、权限与当前显示状态", "诊断 状态 桌面桥 在线 离线"),
    SettingHit("系统控制", CAT_DIAG, "音量、亮度、WLAN 与蓝牙控制说明", "控制 音量 亮度 WLAN 蓝牙"),
    SettingHit("显示规则与使用说明", CAT_DIAG, "顶部融合、收起态、极细边与手势说明", "说明 帮助 规则 手势")
)

private fun searchSettings(query: String): List<SettingHit> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    return SETTINGS_INDEX.filter { hit ->
        hit.title.contains(q, ignoreCase = true) ||
            hit.desc.contains(q, ignoreCase = true) ||
            hit.keywords.contains(q, ignoreCase = true)
    }
}

/** 取应用图标给启动条宫格用；取不到返回 null，宫格画首字兜底 */
private fun loadAppIcon(ctx: Context, pkg: String): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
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

internal fun loadLaunchApps(ctx: Context): List<LaunchApp> {
    return runCatching {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == ctx.packageName) return@mapNotNull null
                if (pm.getLaunchIntentForPackage(pkg) == null) return@mapNotNull null
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
                LaunchApp(pkg, label)
            }
            .distinctBy { it.pkg }
            .sortedBy { it.label }
    }.getOrDefault(emptyList())
}

@Composable
private fun IslandSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    var hostAccent by remember { mutableStateOf(Prefs.hostThemeAccent(ctx)) }
    val skin = remember(dark, hostAccent) {
        skinOf(dark, hostAccent)
    }

    var enabled by remember { mutableStateOf(Prefs.enabled(ctx)) }
    var bootStart by remember { mutableStateOf(Prefs.bootStart(ctx)) }
    var lyrics by remember { mutableStateOf(Prefs.lyrics(ctx)) }
    var lyricsTrans by remember { mutableStateOf(Prefs.lyricsTranslation(ctx)) }
    var pluginEvents by remember { mutableStateOf(Prefs.pluginEvents(ctx)) }
    var bubbleSound by remember { mutableStateOf(Prefs.bubbleSound(ctx)) }
    var pinnedSlot by remember { mutableStateOf(Prefs.pinnedSlot(ctx)) }
    var glassMode by remember { mutableStateOf(Prefs.glassMode(ctx)) }
    var glassRefresh by remember { mutableStateOf(Prefs.glassRefresh(ctx)) }
    var expandedBgOpacity by remember { mutableFloatStateOf(Prefs.expandedBgOpacity(ctx)) }
    var ambientMode by remember { mutableStateOf(Prefs.ambientMode(ctx)) }
    var edgeFlow by remember { mutableStateOf(Prefs.edgeFlow(ctx)) }
    var edgeHeightDp by remember { mutableIntStateOf(Prefs.edgeHeightDp(ctx)) }
    var outsideTapMode by remember { mutableStateOf(Prefs.outsideTapMode(ctx)) }
    var edgeTapAction by remember { mutableStateOf(Prefs.edgeTapAction(ctx)) }
    var cruise by remember { mutableStateOf(Prefs.cruise(ctx)) }
    var quietNav by remember { mutableStateOf(Prefs.quietNav(ctx)) }
    var autoEdge by remember { mutableStateOf(Prefs.autoEdge(ctx)) }
    var themeMode by remember { mutableStateOf(Prefs.themeMode(ctx)) }
    var showPerformance by remember { mutableStateOf(Prefs.showPerformance(ctx)) }
    var customApps by remember { mutableStateOf(Prefs.customQuickApps(ctx)) }
    // 设置页可能留在后台，概览中完成选取后同步，避免再打开设置时用旧列表覆盖。
    DisposableEffect(ctx) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == Prefs.K_CUSTOM_QUICK_APPS) customApps = Prefs.customQuickApps(ctx)
        }
        Prefs.addChangeListener(ctx, listener)
        onDispose { Prefs.removeChangeListener(ctx, listener) }
    }
    var tabOrder by remember { mutableStateOf(Prefs.tabOrder(ctx)) }
    var hiddenTabs by remember { mutableStateOf(Prefs.hiddenTabs(ctx)) }
    var scale by remember { mutableStateOf(Prefs.scale(ctx)) }
    var petSide by remember { mutableStateOf(Prefs.petSide(ctx)) }
    var burnIn by remember { mutableStateOf(Prefs.burnIn(ctx)) }
    var autoEdgeDelay by remember { mutableIntStateOf(Prefs.autoEdgeDelaySec(ctx)) }
    var navCollapsed by remember { mutableStateOf(Prefs.navCollapsed(ctx)) }
    var navDetail by remember { mutableStateOf(Prefs.navDetail(ctx)) }
    var activitySec by remember { mutableIntStateOf(Prefs.activitySec(ctx)) }
    var collapseSec by remember { mutableFloatStateOf(Prefs.collapseSec(ctx)) }
    var collapsePolicy by remember { mutableStateOf(Prefs.collapsePolicy(ctx)) }
    var canDraw by remember { mutableStateOf(DynamicIslandService.canDraw(ctx)) }
    var showAppPicker by remember { mutableStateOf(false) }
    val launchApps = remember { loadLaunchApps(ctx) }
    val installedMap = remember(launchApps) { launchApps.associate { it.pkg to it.label } }

    // 方案4：左侧分类 + 右侧单分类内容；常用置顶，搜索作为右上角/左栏入口
    var category by remember { mutableStateOf(CAT_COMMON) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchHint by remember { mutableStateOf<String?>(null) }
    val contentScroll = rememberScrollState()
    val searchFocus = remember { FocusRequester() }
    var diagRefresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(category, searchOpen) {
        if (category != CAT_DIAG || searchOpen) return@LaunchedEffect
        while (isActive) {
            diagRefresh++
            delay(1000)
        }
    }

    LaunchedEffect(category, searchOpen) {
        if (!searchOpen) contentScroll.scrollTo(0)
    }

    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            delay(80)
            runCatching { searchFocus.requestFocus() }
        }
    }

    // 系统悬浮窗授权页回来不会触发重组，这里慢轮询兜底
    LaunchedEffect(Unit) {
        while (isActive) {
            val nowCan = DynamicIslandService.canDraw(ctx)
            val nowEnabled = Prefs.enabled(ctx)
            if (nowEnabled != enabled) enabled = nowEnabled
            val ha = Prefs.hostThemeAccent(ctx)
            if (ha != hostAccent) hostAccent = ha
            if (nowCan != canDraw) {
                canDraw = nowCan
                if (nowCan && Prefs.enabled(ctx)) {
                    DynamicIslandService.start(ctx)
                    PluginReport.push(ctx)
                }
            }
            delay(700)
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(skin.bgTop, skin.bgBottom))),
        contentAlignment = Alignment.TopCenter
    ) {
        val narrow = maxWidth < 760.dp
        val railW = if (narrow) 188.dp else 236.dp
        Row(
            Modifier.widthIn(max = 1180.dp).fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ================= 左侧分类栏 =================
            Column(Modifier.width(railW).fillMaxHeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(skin.chipBg)
                            .clickNoRipple(onBack),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.ArrowBack, "返回", tint = skin.text, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    HeroGlyph(skin)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("灵动岛", color = skin.text, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(1.dp))
                        Text("设置中心", color = skin.text2, fontSize = 11.5.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                val status = when {
                    !enabled -> "已关闭"
                    !canDraw -> "待授权"
                    else -> "已开启"
                }
                val statusColor = when {
                    !enabled -> skin.text2
                    !canDraw -> Color(0xFFE0A030)
                    else -> skin.accent
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(statusColor.copy(alpha = 0.14f))
                            .padding(horizontal = 11.dp, vertical = 5.dp)
                    ) {
                        Text(status, color = statusColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.weight(1f))
                    Text("v${BuildConfig.VERSION_NAME}", color = skin.text3, fontSize = 11.sp)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(if (searchOpen) skin.accentSoft else skin.card)
                        .border(
                            1.dp,
                            if (searchOpen) skin.accent.copy(alpha = 0.55f) else skin.cardBorder,
                            RoundedCornerShape(14.dp)
                        )
                        .clickNoRipple { searchOpen = true }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Search, null,
                        tint = if (searchOpen) skin.accent else skin.text2,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "搜索设置",
                        color = if (searchOpen) skin.accent else skin.text2,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SETTINGS_CATEGORIES.forEach { cat ->
                        val selected = !searchOpen && category == cat.id
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(if (selected) skin.accentSoft else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (selected) skin.accent.copy(alpha = 0.55f) else Color.Transparent,
                                    RoundedCornerShape(14.dp)
                                )
                                .clickNoRipple {
                                    category = cat.id
                                    searchOpen = false
                                    searchQuery = ""
                                    searchHint = null
                                }
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(7.dp).clip(CircleShape)
                                        .background(if (selected) skin.accent else skin.text3.copy(alpha = 0.55f))
                                )
                                Spacer(Modifier.width(9.dp))
                                Text(
                                    cat.label,
                                    color = if (selected) skin.accent else skin.text,
                                    fontSize = 14.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                cat.subtitle,
                                color = if (selected) skin.text2 else skin.text3,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 16.dp)
                            )
                        }
                    }
                }
            }
            // ================= 右侧内容区 =================
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (searchOpen) {
                    Row(
                        Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(16.dp))
                            .background(skin.card)
                            .border(1.dp, skin.accent.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Search, null, tint = skin.accent, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(9.dp))
                        Box(Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    "搜索设置，例如：歌词、磨砂、安静、极细边",
                                    color = skin.text3, fontSize = 14.5.sp
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = skin.text, fontSize = 14.5.sp),
                                cursorBrush = SolidColor(skin.accent),
                                modifier = Modifier.fillMaxWidth().focusRequester(searchFocus)
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Box(
                                Modifier.size(28.dp).clip(CircleShape).background(skin.chipBg)
                                    .clickNoRipple { searchQuery = "" },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("×", color = skin.text2, fontSize = 17.sp)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        SmallAction("取消", skin, enabled = true, emphasize = true) {
                            searchOpen = false
                            searchQuery = ""
                        }
                    }
                } else {
                    val curCat = SETTINGS_CATEGORIES.firstOrNull { it.id == category } ?: SETTINGS_CATEGORIES.first()
                    Row(Modifier.fillMaxWidth().height(50.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(curCat.label, color = skin.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(2.dp))
                            Text(curCat.subtitle, color = skin.text2, fontSize = 12.5.sp)
                        }
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(skin.card)
                                .border(1.dp, skin.cardBorder, RoundedCornerShape(50))
                                .clickNoRipple { searchOpen = true; searchQuery = "" }
                                .padding(horizontal = 13.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Search, null, tint = skin.text2, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("搜索", color = skin.text2, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (!searchOpen && searchHint != null) {
                    val hitCat = SETTINGS_CATEGORIES.firstOrNull { it.id == category }?.label.orEmpty()
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(skin.accentSoft)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "已切换到「$hitCat」· 查找：${searchHint}",
                            color = skin.accent, fontSize = 12.5.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "知道了", color = skin.text2, fontSize = 12.sp,
                            modifier = Modifier.clickNoRipple { searchHint = null }.padding(6.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(contentScroll).padding(bottom = 8.dp)
                ) {
                    if (searchOpen) {
                        val q = searchQuery.trim()
                        val hits = remember(q) { searchSettings(q) }
                        if (q.isEmpty()) {
                            Text(
                                "经常查找的设置",
                                color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp)
                            )
                            listOf(
                                listOf("歌词", "磨砂", "安静模式"),
                                listOf("极细边", "自动收起", "主题")
                            ).forEach { rowWords ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowWords.forEach { w ->
                                        PickChip(
                                            skin = skin,
                                            label = w,
                                            selected = false,
                                            modifier = Modifier.weight(1f),
                                            onClick = { searchQuery = w }
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                            Text(
                                "也可以直接输入配置名称或功能关键词；搜索结果会显示所属分类，点击即可跳转。",
                                color = skin.text3, fontSize = 12.5.sp, lineHeight = 18.sp,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                            )
                        } else if (hits.isEmpty()) {
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(skin.card)
                                    .padding(18.dp)
                            ) {
                                Text("没有找到「$q」相关设置", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "换个关键词试试，比如：歌词、磨砂、安静、极细边、自动收起、主题、权限。",
                                    color = skin.text2, fontSize = 13.sp, lineHeight = 19.sp
                                )
                            }
                        } else {
                            Text(
                                "找到 ${hits.size} 项设置",
                                color = skin.text2, fontSize = 12.5.sp,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                hits.forEach { hit ->
                                    val catLabel = SETTINGS_CATEGORIES.firstOrNull { it.id == hit.category }?.label ?: hit.category
                                    Column(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                            .background(skin.card)
                                            .border(1.dp, skin.cardBorder, RoundedCornerShape(14.dp))
                                            .clickNoRipple {
                                                category = hit.category
                                                searchOpen = false
                                                searchQuery = ""
                                                searchHint = hit.title
                                            }
                                            .padding(horizontal = 14.dp, vertical = 11.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(hit.title, color = skin.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                            Text(catLabel, color = skin.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                        }
                                        Spacer(Modifier.height(3.dp))
                                        Text(hit.desc, color = skin.text2, fontSize = 12.5.sp, lineHeight = 18.sp)
                                    }
                                }
                            }
                        }
                    } else {
                        when (category) {
                            CAT_COMMON -> {
                                SettingsGroup(
                                    skin = skin,
                                    title = "常用设置",
                                    subtitle = "最常调整的开关与外观项",
                                    expanded = true,
                                    onToggle = {},
                                    collapsible = false,
                                    showHeader = false
                                ) {
                                    ToggleRow(
                                        skin = skin,
                                        title = "启用灵动岛",
                                        desc = when {
                                            !enabled -> "关闭后不显示，也不占系统资源"
                                            !canDraw -> "需要先允许「显示在其他应用上层」"
                                            else -> "正在运行，空闲显示小野与时间，播放时显示歌词"
                                        },
                                        checked = enabled && canDraw,
                                        onClick = {
                                            val next = !enabled
                                            enabled = next
                                            Prefs.setEnabled(ctx, next)
                                            if (next) {
                                                if (DynamicIslandService.canDraw(ctx)) {
                                                    DynamicIslandService.start(ctx)
                                                    Toast.makeText(ctx, "灵动岛已开启", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    Toast.makeText(ctx, "请先允许「显示在其他应用上层」", Toast.LENGTH_LONG).show()
                                                    openOverlaySettings(ctx)
                                                }
                                            } else {
                                                DynamicIslandService.stop(ctx)
                                                Toast.makeText(ctx, "灵动岛已关闭", Toast.LENGTH_SHORT).show()
                                            }
                                            PluginReport.push(ctx)
                                        }
                                    )
                                    RowDivider(skin)
                                    ToggleRow(
                                        skin = skin,
                                        title = "媒体胶囊显示歌词",
                                        desc = if (lyrics) "收起时优先滚动显示当前歌词；没有歌词时回退到歌名 · 歌手"
                                        else "收起时只显示歌名 · 歌手",
                                        checked = lyrics,
                                        onClick = {
                                            lyrics = !lyrics
                                            Prefs.setLyrics(ctx, lyrics)
                                        }
                                    )
                                    RowDivider(skin)
                                    ToggleRow(
                                        skin = skin,
                                        title = "显示歌词翻译",
                                        desc = if (lyricsTrans) "外文歌曲在当前歌词下方显示中文翻译，随网易云时间轴同步"
                                        else "只显示原文歌词，不额外占一行",
                                        checked = lyricsTrans,
                                        onClick = {
                                            lyricsTrans = !lyricsTrans
                                            Prefs.setLyricsTranslation(ctx, lyricsTrans)
                                        }
                                    )
                                    RowDivider(skin)
                                    ToggleRow(
                                        skin = skin,
                                        title = "导航时安静模式",
                                        desc = "导航进行中时，语音助手等不会再自动展开灵动岛面板；语音仍可正常收音执行",
                                        checked = quietNav,
                                        onClick = {
                                            quietNav = !quietNav
                                            Prefs.setQuietNav(ctx, quietNav)
                                        }
                                    )
                                    RowDivider(skin)
                                    ToggleRow(
                                        skin = skin,
                                        title = "全屏应用时自动极细边",
                                        desc = "进入全屏应用后先显示常规胶囊，停留设定秒数后自动收成顶部极细边；返回桌面自动恢复",
                                        checked = autoEdge,
                                        onClick = {
                                            autoEdge = !autoEdge
                                            Prefs.setAutoEdge(ctx, autoEdge)
                                        }
                                    )
                                    RowDivider(skin)
                                    Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                                        Text("灵动岛大小", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text = "文本、图标、内边距和胶囊一起缩放，按 9 寸屏观感默认放大到 115%",
                                            color = skin.text2, fontSize = 13.sp, lineHeight = 18.sp
                                        )
                                        Spacer(Modifier.height(10.dp))
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(
                                                1.0f to "100%",
                                                1.15f to "115%",
                                                1.3f to "130%",
                                                1.4f to "140%",
                                                1.5f to "150%"
                                            ).forEach { (value, label) ->
                                                PickChip(
                                                    skin = skin,
                                                    label = label,
                                                    selected = kotlin.math.abs(scale - value) < 0.01f,
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
                                                        scale = value
                                                        Prefs.setScale(ctx, value)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    RowDivider(skin)
                                    Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                                        Text("收起态小野位置", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text = "小野在所有收起形态中常驻显示，可放在左侧或右侧",
                                            color = skin.text2, fontSize = 13.sp, lineHeight = 18.sp
                                        )
                                        Spacer(Modifier.height(10.dp))
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            PickChip(
                                                skin = skin,
                                                label = "左侧（默认）",
                                                selected = petSide != Prefs.PET_RIGHT,
                                                modifier = Modifier.weight(1f),
                                                onClick = {
                                                    petSide = Prefs.PET_LEFT
                                                    Prefs.setPetSide(ctx, petSide)
                                                }
                                            )
                                            PickChip(
                                                skin = skin,
                                                label = "右侧",
                                                selected = petSide == Prefs.PET_RIGHT,
                                                modifier = Modifier.weight(1f),
                                                onClick = {
                                                    petSide = Prefs.PET_RIGHT
                                                    Prefs.setPetSide(ctx, petSide)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            CAT_BASIC -> SettingsGroup(
                                skin = skin,
                                title = "基础与显示",
                                subtitle = "启用、悬浮窗权限、歌词与插件动态",
                                expanded = true,
                                onToggle = {},
                                collapsible = false,
                                showHeader = false
                            ) {
                                ToggleRow(
                    skin = skin,
                    title = "启用灵动岛",
                    desc = when {
                        !enabled -> "关闭后不显示，也不占系统资源"
                        !canDraw -> "需要先允许「显示在其他应用上层」"
                        else -> "正在运行，空闲显示小野与时间，播放时显示歌词"
                    },
                    checked = enabled && canDraw,
                    onClick = {
                        val next = !enabled
                        enabled = next
                        Prefs.setEnabled(ctx, next)
                        if (next) {
                            if (DynamicIslandService.canDraw(ctx)) {
                                DynamicIslandService.start(ctx)
                                Toast.makeText(ctx, "灵动岛已开启", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(ctx, "请先允许「显示在其他应用上层」", Toast.LENGTH_LONG).show()
                                openOverlaySettings(ctx)
                            }
                        } else {
                            DynamicIslandService.stop(ctx)
                            Toast.makeText(ctx, "灵动岛已关闭", Toast.LENGTH_SHORT).show()
                        }
                        PluginReport.push(ctx)
                    }
                )
                RowDivider(skin)
                ToggleRow(
                    skin = skin,
                    title = "开机自启",
                    desc = if (bootStart) "开机后由系统/桌面自动恢复顶部胶囊（需已开启并授权悬浮窗）"
                    else "开机后不自动启动，需要时手动打开灵动岛",
                    checked = bootStart,
                    onClick = {
                        bootStart = !bootStart
                        Prefs.setBootStart(ctx, bootStart)
                        PluginReport.syncAutostart(ctx, bootStart)
                    }
                )
                RowDivider(skin)
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("悬浮窗权限", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            if (canDraw) "已允许显示在其他应用上层"
                            else "未允许；灵动岛是系统级悬浮胶囊，必须开启这项权限",
                            color = if (canDraw) skin.text2 else Color(0xFFE0A030),
                            fontSize = 13.sp
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (canDraw) skin.chipBg else skin.accentSoft)
                            .clickNoRipple { if (!canDraw) openOverlaySettings(ctx) }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            if (canDraw) "已授权" else "去授权",
                            color = if (canDraw) skin.text2 else skin.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                RowDivider(skin)
                ToggleRow(
                    skin = skin,
                    title = "媒体胶囊显示歌词",
                    desc = if (lyrics) "收起时优先滚动显示当前歌词；没有歌词时回退到歌名 · 歌手"
                    else "收起时只显示歌名 · 歌手",
                    checked = lyrics,
                    onClick = {
                        lyrics = !lyrics
                        Prefs.setLyrics(ctx, lyrics)
                    }
                )
                RowDivider(skin)
                ToggleRow(
                    skin = skin,
                    title = "显示歌词翻译",
                    desc = if (lyricsTrans) "外文歌曲在当前歌词下方显示中文翻译，随网易云时间轴同步"
                    else "只显示原文歌词，不额外占一行",
                    checked = lyricsTrans,
                    onClick = {
                        lyricsTrans = !lyricsTrans
                        Prefs.setLyricsTranslation(ctx, lyricsTrans)
                    }
                )
                RowDivider(skin)
                ToggleRow(
                    skin = skin,
                    title = "插件动态提示",
                    desc = "其它插件上报的组件变化时弹成灵动岛实时活动；同一来源会合并排队，不再互相挤掉",
                    checked = pluginEvents,
                    onClick = {
                        pluginEvents = !pluginEvents
                        Prefs.setPluginEvents(ctx, pluginEvents)
                    }
                )
                RowDivider(skin)
                ToggleRow(
                    skin = skin,
                    title = "气泡提示音",
                    desc = if (bubbleSound) "弹出气泡时播放一声轻柔的玻璃风铃提示音，跟随系统通知音量"
                    else "气泡静默弹出，不播放提示音",
                    checked = bubbleSound,
                    onClick = {
                        bubbleSound = !bubbleSound
                        Prefs.setBubbleSound(ctx, bubbleSound)
                        if (bubbleSound) BubbleSoundPlayer.play(ctx)
                    }
                )
                RowDivider(skin)
                ToggleRow(
                    skin = skin,
                    title = "插件常驻位",
                    desc = if (pinnedSlot) "待机与媒体收起态右侧显示插件常驻胶囊，多个插件每 4.5 秒轮播，点击直达对应插件；临时活动与导航态优先显示主内容"
                    else "收起态不显示插件常驻位，仅在展开后的组件标签页查看插件卡片",
                    checked = pinnedSlot,
                    onClick = {
                        pinnedSlot = !pinnedSlot
                        Prefs.setPinnedSlot(ctx, pinnedSlot)
                    }
                )
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("点面板外部", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "展开时点灵动岛面板以外的区域：默认只把这一次触摸用于收起面板，不会误点到下层应用；也可以改回「收起并透传」，收起的同时把点击传给下层。开启「保持展开」时点外部不收起、直接透传。",
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(11.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PickChip(
                            skin = skin,
                            label = "仅收起（推荐）",
                            selected = outsideTapMode == Prefs.OUTSIDE_CONSUME,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                outsideTapMode = Prefs.OUTSIDE_CONSUME
                                Prefs.setOutsideTapMode(ctx, outsideTapMode)
                            }
                        )
                        PickChip(
                            skin = skin,
                            label = "收起并透传",
                            selected = outsideTapMode == Prefs.OUTSIDE_PASS,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                outsideTapMode = Prefs.OUTSIDE_PASS
                                Prefs.setOutsideTapMode(ctx, outsideTapMode)
                            }
                        )
                    }
                }
            }

            CAT_LOOK -> SettingsGroup(
                                skin = skin,
                                title = "外观与布局",
                                subtitle = "大小、收起态、页面、常用应用与主题",
                                expanded = true,
                                onToggle = {},
                                collapsible = false,
                                showHeader = false
                            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("灵动岛大小", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "文本、图标、内边距和胶囊一起缩放，按 9 寸屏观感默认放大到 115%；小屏/高分辨率会自动限幅避免盖住两侧状态图标，所有按钮热区会反向补偿保持至少约 44dp 可点",
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(11.dp))
                    val sizes = listOf(
                        1.0f to "100%  标准",
                        1.15f to "115%  舒适",
                        1.3f to "130%  大",
                        1.4f to "140%  特大",
                        1.5f to "150%  巨幕"
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        sizes.forEach { (value, label) ->
                            PickChip(
                                skin = skin,
                                label = label,
                                selected = kotlin.math.abs(scale - value) < 0.01f,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scale = value
                                    Prefs.setScale(ctx, value)
                                }
                            )
                        }
                    }
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("收起态小野位置", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "小野在所有收起形态（空闲、音乐、导航与临时活动）中常驻显示，与展开页共用同一套表情渲染；可自由选择放在左侧或右侧",
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(11.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PickChip(
                            skin = skin,
                            label = "左侧（默认）",
                            selected = petSide != Prefs.PET_RIGHT,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                petSide = Prefs.PET_LEFT
                                Prefs.setPetSide(ctx, petSide)
                            }
                        )
                        PickChip(
                            skin = skin,
                            label = "右侧",
                            selected = petSide == Prefs.PET_RIGHT,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                petSide = Prefs.PET_RIGHT
                                Prefs.setPetSide(ctx, petSide)
                            }
                        )
                    }
                }
                RowDivider(skin)
                ToggleRow(
                    skin = skin,
                    title = "防烧屏微位移",
                    desc = if (burnIn) "收起态小野、常驻位与极细边每 3 分钟沿 1px 范围缓慢错位一次，展开时自动归位；适合车机长时间亮屏"
                    else "保持收起态完全静止，不做周期性微位移",
                    checked = burnIn,
                    onClick = {
                        burnIn = !burnIn
                        Prefs.setBurnIn(ctx, burnIn)
                    }
                )
                RowDivider(skin)
                // 页面配置：拖拽排序 + 右侧小眼睛控制显示/隐藏
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("标签页配置", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "按住左侧手柄上下拖动调整顺序；点右侧小眼睛隐藏或显示页面，至少保留一个页面",
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    // 只保留过滤后的全部标签顺序，兼容历史偏好
                    val ordered = tabOrder.filter { k -> TAB_LABELS.any { it.first == k } }
                    fun moveTab(key: String, delta: Int) {
                        val cur = tabOrder.filter { k -> TAB_LABELS.any { it.first == k } }.toMutableList()
                        val at = cur.indexOf(key)
                        val to = at + delta
                        if (at < 0 || to < 0 || to >= cur.size) return
                        val moved = cur.removeAt(at)
                        cur.add(to, moved)
                        tabOrder = cur
                        Prefs.setTabOrder(ctx, cur)
                    }
                    fun toggleHidden(key: String) {
                        val next = hiddenTabs.toMutableSet()
                        if (key in next) {
                            next.remove(key)
                        } else {
                            val visibleCount = ordered.count { it !in next }
                            if (visibleCount <= 1) {
                                Toast.makeText(ctx, "至少保留一个标签页", Toast.LENGTH_SHORT).show()
                                return
                            }
                            next.add(key)
                        }
                        hiddenTabs = next
                        Prefs.setHiddenTabs(ctx, next)
                    }
                    ordered.forEachIndexed { idx, key ->
                        val label = TAB_LABELS.firstOrNull { it.first == key }?.second ?: key
                        val visible = key !in hiddenTabs
                        val moveState = rememberUpdatedState<(String, Int) -> Unit> { k, d -> moveTab(k, d) }
                        val rowH = 46.dp
                        val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { rowH.toPx() }
                        Row(
                            Modifier.fillMaxWidth().height(rowH)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (visible) Color.Transparent else skin.chipBg.copy(alpha = 0.45f))
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            var dragAcc by remember(key) { mutableStateOf(0f) }
                            Box(
                                Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
                                    .pointerInput(key) {
                                        detectDragGestures(
                                            onDragStart = { dragAcc = 0f },
                                            onDrag = { change, drag ->
                                                change.consume()
                                                dragAcc += drag.y
                                                val threshold = rowPx * 0.55f
                                                while (dragAcc > threshold) {
                                                    moveState.value(key, 1)
                                                    dragAcc -= rowPx
                                                }
                                                while (dragAcc < -threshold) {
                                                    moveState.value(key, -1)
                                                    dragAcc += rowPx
                                                }
                                            },
                                            onDragEnd = { dragAcc = 0f }
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Rounded.DragHandle,
                                    contentDescription = "拖动排序",
                                    tint = skin.text3,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier.size(24.dp).clip(RoundedCornerShape(7.dp))
                                    .background(if (visible) skin.accent else skin.trackOff),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "${idx + 1}",
                                    color = if (visible) skin.onAccent else skin.text3,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                label,
                                color = if (visible) skin.text else skin.text3,
                                fontSize = 14.sp,
                                fontWeight = if (visible) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                Modifier.size(36.dp).clip(RoundedCornerShape(9.dp))
                                    .clickNoRipple { toggleHidden(key) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                    contentDescription = if (visible) "隐藏 $label" else "显示 $label",
                                    tint = if (visible) skin.accent else skin.text3,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
                RowDivider(skin)
                ToggleRow(skin, "显示性能数据", "允许在概览和顶部胶囊显示性能数据与运行时长", showPerformance) {
                    showPerformance = !showPerformance
                    Prefs.setShowPerformance(ctx, showPerformance)
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("概览常用应用", color = skin.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "按选择顺序显示在概览底部，最多 12 个",
                                color = skin.text2,
                                fontSize = 12.sp
                            )
                        }
                        SmallAction("添加应用", skin, enabled = launchApps.isNotEmpty(), emphasize = true) {
                            showAppPicker = true
                        }
                    }
                    if (customApps.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            customApps.forEach { pkg ->
                                val label = installedMap[pkg] ?: pkg
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 46.dp)
                                        .clip(RoundedCornerShape(10.dp)).background(skin.chipBg)
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(label, color = skin.text, fontSize = 12.5.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("移除", color = skin.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.clickNoRipple {
                                            val next = customApps.filter { it != pkg }
                                            customApps = next
                                            Prefs.setCustomQuickApps(ctx, next)
                                        }.padding(12.dp))
                                }
                            }
                        }
                    }
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("主题配色", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "高亮与选中色统一跟随桌面当前颜色主题；「跟随桌面」以及浅色 / 深色挡位都会同步该强调色",
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(11.dp))
                    val themes = listOf(
                        Triple("desktop", "跟随桌面", "完整同步桌面配色") to (hostAccent?.let { Color(it.toInt()) } ?: skin.accent),
                        Triple("light", "浅色", "浅色玻璃 · 同色高亮") to Color(0xFFF2F4F9),
                        Triple("dark", "深色", "深色玻璃 · 同色高亮") to Color(0xFF262A36),
                        Triple("rouge", "胭脂", "红粉撞色") to Color(0xFFFF7CA2),
                        Triple("sky", "晴空", "天空蓝渐变") to Color(0xFF32ABFD),
                        Triple("car", "车机强光", "高对比 · 琥珀强调") to Color(0xFFFFB020)
                    )
                    themes.chunked(3).forEachIndexed { rowIdx, chunk ->
                        if (rowIdx > 0) Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            chunk.forEach { (item, dotColor) ->
                                val (mode, title, desc) = item
                                val selected = themeMode == mode
                                Column(
                                    Modifier.weight(1f).height(78.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (selected) skin.accentSoft else skin.chipBg)
                                        .border(
                                            1.dp,
                                            if (selected) skin.accent else skin.cardBorder,
                                            RoundedCornerShape(14.dp)
                                        )
                                        .clickNoRipple {
                                            themeMode = mode
                                            Prefs.setThemeMode(ctx, mode)
                                        }
                                        .padding(horizontal = 9.dp, vertical = 8.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(9.dp).clip(CircleShape).background(dotColor))
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            title,
                                            color = if (selected) skin.accent else skin.text,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        desc,
                                        color = skin.text2,
                                        fontSize = 10.5.sp,
                                        lineHeight = 14.sp,
                                        maxLines = 2
                                    )
                                }
                            }
                            repeat(3 - chunk.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                RowDivider(skin)
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("恢复默认外观", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "恢复默认大小、小野位置、主题、毛玻璃、背景不透明度、动画、页面和常用应用，保留启用状态",
                            color = skin.text2,
                            fontSize = 13.sp
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(skin.chipBg)
                            .clickNoRipple {
                                Prefs.resetAppearance(ctx)
                                scale = Prefs.scale(ctx)
                                petSide = Prefs.petSide(ctx)
                                autoEdgeDelay = Prefs.autoEdgeDelaySec(ctx)
                                lyrics = Prefs.lyrics(ctx)
                                lyricsTrans = Prefs.lyricsTranslation(ctx)
                                themeMode = Prefs.themeMode(ctx)
                                glassMode = Prefs.glassMode(ctx)
                                glassRefresh = Prefs.glassRefresh(ctx)
                                expandedBgOpacity = Prefs.expandedBgOpacity(ctx)
                                ambientMode = Prefs.ambientMode(ctx)
                                quietNav = Prefs.quietNav(ctx)
                                autoEdge = Prefs.autoEdge(ctx)
                                showPerformance = Prefs.showPerformance(ctx)
                                customApps = Prefs.customQuickApps(ctx)
                                tabOrder = Prefs.tabOrder(ctx)
                                hiddenTabs = Prefs.hiddenTabs(ctx)
                                DynamicIslandService.refreshConfig(ctx)
                                Toast.makeText(ctx, "已恢复默认外观", Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text("恢复默认", color = skin.text2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            CAT_GLASS -> SettingsGroup(
                                skin = skin,
                                title = "液态与玻璃",
                                subtitle = "毛玻璃挡位、展开背景浓度、刷新频率与呼吸/水波动画",
                                expanded = true,
                                onToggle = {},
                                collapsible = false,
                                showHeader = false
                            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("毛玻璃质感", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = when (glassMode) {
                            Prefs.GLASS_FROST -> "壁纸磨砂：复用桌面卡片的模糊壁纸底图，深色玻璃更通透"
                            else -> "半透明玻璃：PC 灵动岛配色，随日夜切换浅色 / 深色渐变，开销最低"
                        },
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(11.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassChoice(
                            skin = skin,
                            title = "壁纸磨砂",
                            desc = "桌面卡片同款\n模糊壁纸 · 深色玻璃",
                            selected = glassMode == Prefs.GLASS_FROST,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (glassMode != Prefs.GLASS_FROST) {
                                    glassMode = Prefs.GLASS_FROST
                                    Prefs.setGlassMode(ctx, glassMode)
                                    DynamicIslandService.refreshConfig(ctx)
                                }
                            }
                        )
                        GlassChoice(
                            skin = skin,
                            title = "半透明玻璃",
                            desc = "PC 灵动岛配色\n随日夜切换 · 开销低",
                            selected = glassMode == Prefs.GLASS_GLASS,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (glassMode != Prefs.GLASS_GLASS) {
                                    glassMode = Prefs.GLASS_GLASS
                                    Prefs.setGlassMode(ctx, glassMode)
                                    DynamicIslandService.refreshConfig(ctx)
                                }
                            }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "系统级悬浮窗在 Android 10 上无法用 GPU 直接采样下层应用画面；实时画面模糊已取消，只保留上面两种稳定挡位。",
                        color = skin.text3,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    )
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("展开背景不透明度", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "调节「半透明玻璃」展开面板的底色浓度：数值越低越通透、越能看到壁纸，越高越厚重、文字对比更稳。默认 90%，收起态胶囊不受影响。",
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            0.70f to "70% 通透",
                            0.80f to "80% 轻盈",
                            0.90f to "90% 默认",
                            1.00f to "100% 厚实"
                        ).forEach { (value, label) ->
                            PickChip(
                                skin = skin,
                                label = label,
                                selected = kotlin.math.abs(expandedBgOpacity - value) < 0.005f,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    expandedBgOpacity = value
                                    Prefs.setExpandedBgOpacity(ctx, value)
                                }
                            )
                        }
                    }
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("磨砂刷新频率", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "控制壁纸磨砂底图的更新频率：流畅更顺滑，性能优先降低底图推送与绘制开销",
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PickChip(
                            skin = skin,
                            label = "流畅（高刷新）",
                            selected = glassRefresh == Prefs.REFRESH_SMOOTH,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                glassRefresh = Prefs.REFRESH_SMOOTH
                                Prefs.setGlassRefresh(ctx, glassRefresh)
                                DynamicIslandService.refreshConfig(ctx)
                            }
                        )
                        PickChip(
                            skin = skin,
                            label = "性能优先（低频）",
                            selected = glassRefresh == Prefs.REFRESH_PERFORMANCE,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                glassRefresh = Prefs.REFRESH_PERFORMANCE
                                Prefs.setGlassRefresh(ctx, glassRefresh)
                                DynamicIslandService.refreshConfig(ctx)
                            }
                        )
                    }
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("液态呼吸与水波", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "流畅：液态轮廓缓慢呼吸、底部水波与游走高光持续变化；省电：关闭呼吸和水波，只保留静态液态轮廓与必要状态动画",
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PickChip(
                            skin = skin,
                            label = "流畅",
                            selected = ambientMode == Prefs.AMBIENT_SMOOTH,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                ambientMode = Prefs.AMBIENT_SMOOTH
                                Prefs.setAmbientMode(ctx, ambientMode)
                            }
                        )
                        PickChip(
                            skin = skin,
                            label = "省电（静态轮廓）",
                            selected = ambientMode == Prefs.AMBIENT_POWER,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                ambientMode = Prefs.AMBIENT_POWER
                                Prefs.setAmbientMode(ctx, ambientMode)
                            }
                        )
                    }
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("极细边流光", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "标准：柔光带约 2.8 秒横向扫过一次；慢速：降到约 5.5 秒并更省电；关闭：只保留静态主题色细条。开启「省电（静态轮廓）」时流光会自动停止。",
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            Prefs.EDGE_FLOW_SMOOTH to "标准",
                            Prefs.EDGE_FLOW_POWER to "慢速",
                            Prefs.EDGE_FLOW_OFF to "关闭"
                        ).forEach { (value, label) ->
                            PickChip(
                                skin = skin,
                                label = label,
                                selected = edgeFlow == value,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    edgeFlow = value
                                    Prefs.setEdgeFlow(ctx, value)
                                }
                            )
                        }
                    }
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("极细边高度", color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "极细边视觉高度，默认 10dp；6dp 最细、12dp 适中、16dp 最醒目。触摸热区始终保持 128×30dp，不随视觉高度缩小。",
                        color = skin.text2,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            6 to "6dp 极细",
                            8 to "8dp 细",
                            10 to "10dp 标准",
                            12 to "12dp 适中",
                            16 to "16dp 醒目"
                        ).forEach { (dpValue, label) ->
                            PickChip(
                                skin = skin,
                                label = label,
                                selected = edgeHeightDp == dpValue,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    edgeHeightDp = dpValue
                                    Prefs.setEdgeHeightDp(ctx, dpValue)
                                }
                            )
                        }
                    }
                }
            }

            CAT_NAV -> SettingsGroup(
                                skin = skin,
                                title = "导航与全屏应用",
                                subtitle = "导航时安静不展开；进入全屏应用后自动切极细边",
                                expanded = true,
                                onToggle = {},
                                collapsible = false,
                                showHeader = false
                            ) {
                ToggleRow(
                    skin = skin,
                    title = "巡航态",
                    desc = "未规划路线时，显示高德在后台提供的车道、信号灯和车速等信息。播放音乐时右侧显示歌词与控制键。只有路名时保持收起。",
                    checked = cruise,
                    onClick = {
                        cruise = !cruise
                        Prefs.setCruise(ctx, cruise)
                    }
                )
                if (cruise) CruiseExample(dark, lyrics)
                RowDivider(skin)
                ToggleRow(
                    skin = skin,
                    title = "导航时安静模式",
                    desc = "导航进行中时，语音助手等不会再自动展开灵动岛面板；语音仍可正常收音执行，需要看详情时点顶部胶囊展开（极细边先点一下回到胶囊）",
                    checked = quietNav,
                    onClick = {
                        quietNav = !quietNav
                        Prefs.setQuietNav(ctx, quietNav)
                    }
                )
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("导航时收起态显示", color = skin.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "导航进行中时顶部收起胶囊的内容：默认同时保留导航指引和右侧迷你播放条；也可以只显示导航，或只在接近路口 600 米内弹出导航提示。",
                        color = skin.text2,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(9.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            Prefs.NAV_COLLAPSED_BOTH to "导航+迷你媒体",
                            Prefs.NAV_COLLAPSED_NAV to "仅导航",
                            Prefs.NAV_COLLAPSED_TURN to "仅转向提醒"
                        ).forEach { (value, label) ->
                            PickChip(
                                skin = skin,
                                label = label,
                                selected = navCollapsed == value,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    navCollapsed = value
                                    Prefs.setNavCollapsed(ctx, value)
                                }
                            )
                        }
                    }
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("导航台显示模式", color = skin.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "导航台（收起态自动展开的导航速览）显示内容：详细模式增加车速、限速、电子眼和前方路况分段条；简洁模式保留原来的车道、转向、红绿灯与剩余里程。没有数据的项目自动隐藏。",
                        color = skin.text2,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(9.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            Prefs.NAV_DETAIL_FULL to "详细模式",
                            Prefs.NAV_DETAIL_SIMPLE to "简洁模式"
                        ).forEach { (value, label) ->
                            PickChip(
                                skin = skin,
                                label = label,
                                selected = navDetail == value,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    navDetail = value
                                    Prefs.setNavDetail(ctx, value)
                                }
                            )
                        }
                    }
                }
                RowDivider(skin)
                ToggleRow(
                    skin = skin,
                    title = "全屏应用时自动极细边",
                    desc = "进入任意全屏应用后，灵动岛收起会先显示常规胶囊，停留设定秒数后自动收成顶部极细边；返回桌面自动恢复，点按细线回到常规胶囊，从顶部下滑展开面板",
                    checked = autoEdge,
                    onClick = {
                        autoEdge = !autoEdge
                        Prefs.setAutoEdge(ctx, autoEdge)
                    }
                )
                if (autoEdge) {
                    RowDivider(skin)
                    Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                        Text("自动进入极细边时间", color = skin.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "进入全屏应用并收起灵动岛后等待几秒进入极细边；期间向上滑动胶囊可提前进入，返回桌面自动恢复常规胶囊",
                            color = skin.text2,
                            fontSize = 12.5.sp
                        )
                        Spacer(Modifier.height(9.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(3, 4, 6, 8).forEach { sec ->
                                PickChip(
                                    skin = skin,
                                    label = "$sec 秒",
                                    selected = autoEdgeDelay == sec,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        autoEdgeDelay = sec
                                        Prefs.setAutoEdgeDelaySec(ctx, sec)
                                    }
                                )
                            }
                        }
                    }
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("点按极细边", color = skin.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "默认点一下先回到常规收起胶囊，再点一次才展开；也可以改成点按直接展开。从顶部下滑始终直接展开面板。",
                        color = skin.text2,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(9.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PickChip(
                            skin = skin,
                            label = "先回常规胶囊",
                            selected = edgeTapAction == Prefs.EDGE_TAP_CAPSULE,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                edgeTapAction = Prefs.EDGE_TAP_CAPSULE
                                Prefs.setEdgeTapAction(ctx, edgeTapAction)
                            }
                        )
                        PickChip(
                            skin = skin,
                            label = "直接展开面板",
                            selected = edgeTapAction == Prefs.EDGE_TAP_EXPAND,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                edgeTapAction = Prefs.EDGE_TAP_EXPAND
                                Prefs.setEdgeTapAction(ctx, edgeTapAction)
                            }
                        )
                    }
                }
            }

            CAT_DYNAMICS -> SettingsGroup(
                                skin = skin,
                                title = "动态与活动",
                                subtitle = "临时活动停留、面板自动收起与最近动态",
                                expanded = true,
                                onToggle = {},
                                collapsible = false,
                                showHeader = false
                            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("临时活动停留时长", color = skin.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "插件提醒、音量/亮度/WLAN/蓝牙等系统 HUD 默认显示多久；导航转向提醒固定 3.6 秒，语音状态不受此项影响。超长文案会先加宽再自动换行。",
                        color = skin.text2,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(9.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(3, 4, 6, 8).forEach { sec ->
                            PickChip(
                                skin = skin,
                                label = "$sec 秒",
                                selected = activitySec == sec,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    activitySec = sec
                                    Prefs.setActivitySec(ctx, sec)
                                }
                            )
                        }
                    }
                }
                RowDivider(skin)
                Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text("面板自动收起", color = skin.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "展开后多久没有操作就缩回胶囊（开启「保持展开」、点面板右上角小锁临时锁定本次展开、或语音进行中时不自动收）。也可以按页面设置常驻，导航候选仍按这里的秒数自动收起。",
                        color = skin.text2,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(9.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(4f, 6.5f, 10f, 15f).forEach { sec ->
                            PickChip(
                                skin = skin,
                                label = if (sec % 1f == 0f) "${sec.toInt()} 秒" else "$sec 秒",
                                selected = collapseSec == sec,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    collapseSec = sec
                                    Prefs.setCollapseSec(ctx, sec)
                                }
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("常驻页面策略", color = skin.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "保留按时收起，或让媒体/组件页不自动收起；面板右上角小锁只锁定本次展开，收起后自动解除。",
                        color = skin.text2,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(9.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            Prefs.COLLAPSE_ALL to "全部按时",
                            Prefs.COLLAPSE_MEDIA to "媒体页常驻",
                            Prefs.COLLAPSE_CONTENT to "媒体+组件"
                        ).forEach { (key, label) ->
                            PickChip(
                                skin = skin,
                                label = label,
                                selected = collapsePolicy == key,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    collapsePolicy = key
                                    Prefs.setCollapsePolicy(ctx, key)
                                }
                            )
                        }
                    }
                }
            }

            CAT_DIAG -> {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    // ---------------- 运行状态诊断
                                    SettingsGroup(
                                        skin = skin,
                                        title = "运行状态诊断",
                                        subtitle = "桌面桥、权限与当前显示状态（每秒刷新）",
                                        expanded = true,
                                        onToggle = {},
                                        collapsible = false
                                    ) {
                                        val bridge = remember(diagRefresh) { DynamicIslandService.bridgeStatus() }
                                        val ageSec = if (bridge.ageMs >= 0L) bridge.ageMs / 1000L else -1L
                                        val bridgeText = when {
                                            !bridge.running -> "服务未运行"
                                            ageSec < 0L -> "等待桌面状态"
                                            bridge.online -> "在线 · ${ageSec} 秒前更新"
                                            else -> "离线 · 最后状态 ${ageSec} 秒前"
                                        }
                                        val bridgeColor = when {
                                            bridge.online -> skin.accent
                                            !bridge.running || ageSec >= 0L -> Color(0xFFE0A030)
                                            else -> skin.text2
                                        }
                                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                            DiagRow(skin, "桌面桥", bridgeText, bridgeColor)
                                            RowDivider(skin)
                                            DiagRow(
                                                skin,
                                                "当前显示",
                                                if (!bridge.online) "—" else if (bridge.fullscreen) "全屏应用" else "桌面",
                                                skin.text
                                            )
                                            RowDivider(skin)
                                            DiagRow(skin, "灵动岛服务", if (bridge.running) "运行中" else "未运行",
                                                if (bridge.running) skin.accent else Color(0xFFE0A030))
                                            RowDivider(skin)
                                            DiagRow(skin, "悬浮窗权限", if (canDraw) "已授权" else "未授权",
                                                if (canDraw) skin.accent else Color(0xFFE0A030))
                                            RowDivider(skin)
                                            DiagRow(skin, "启用状态", if (enabled) "已开启" else "已关闭",
                                                if (enabled) skin.text else skin.text2)
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                "桌面桥超过 10 秒没有状态更新时会自动清空媒体、导航、天气和插件等易过期数据，只保留本地时钟；息屏期间暂停时钟、动画与心跳。",
                                                color = skin.text3,
                                                fontSize = 12.sp,
                                                lineHeight = 17.sp
                                            )
                                        }
                                    }
                                    // ---------------- 系统控制说明
                                    SettingsGroup(
                                        skin = skin,
                                        title = "系统控制",
                                        subtitle = "音量、亮度、WLAN 与蓝牙已接入「控制」页",
                                        expanded = true,
                                        onToggle = {},
                                        collapsible = false
                                    ) {
                                        Column(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                                            Text(
                                                "展开灵动岛后切到「控制」页，可调媒体音量、屏幕亮度，并开关 WLAN 与蓝牙；WLAN 与蓝牙卡片会显示当前连接的网络/设备名称。桌面侧收到指令后优先调用系统接口，系统拒绝时自动回退到 root 命令执行。",
                                                color = skin.text2,
                                                fontSize = 13.sp,
                                                lineHeight = 19.sp
                                            )
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                "如果没有「控制」页，请在「外观与布局 → 标签页配置」里显示它。",
                                                color = skin.text3,
                                                fontSize = 12.5.sp,
                                                lineHeight = 18.sp
                                            )
                                        }
                                    }
                                    // ---------------- 显示规则与使用说明
                                    SettingsGroup(
                                        skin = skin,
                                        title = "显示规则与使用说明",
                                        subtitle = "顶部融合、收起态、临时活动与操作手势",
                                        expanded = true,
                                        onToggle = {},
                                        collapsible = false
                                    ) {
                                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                                            HintLine(skin, "顶部融合", "胶囊贴在屏幕最上端；日期天气和 CPU/RAM/GPU 读数移入灵动岛，桌面顶栏只保留时间与状态图标")
                                            HintLine(skin, "收起要素", "小野常驻所有收起态（左侧或右侧可在外观设置中选择）；空闲显示时间天气，播放切媒体，导航显示转向，临时活动会排队依次展示")
                                            HintLine(skin, "极细边", "展开态不能直接进入极细边：收起后先回到常规胶囊；常规收起态在胶囊上向上滑动进入极细边，进入全屏应用后收起停留数秒也会自动进入，返回桌面自动退出。点按细线的动作可在设置中选择（默认回到常规胶囊），从顶部下滑始终直接展开面板；极细边流光支持标准 / 慢速 / 关闭")
                                            HintLine(skin, "语音助手", "唤醒或点麦克风后自动展开大面板；导航安静模式开启时不会自动展开")
                                            HintLine(skin, "临时活动", "同一来源事件合并、不同事件排队依次展示、互不挤掉；导航只在新转向或接近路口时提醒一次；组件页每个插件右上角可单独静音该插件的临时活动（语音不受影响）")
                                            HintLine(skin, "展开面板", "标签页在设置里按手柄拖拽排序，右侧眼睛控制隐藏/显示；左右滑切页、上滑或点右上角收起；点灵动岛外部会收起并透传给下层应用，开启「保持展开」后点外部不收起但下层应用仍可正常点击")
                                            HintLine(skin, "保持展开", "展开后点「保持展开」或双击面板，点外部和自动收起都会暂停；关闭后恢复默认行为")
                                            HintLine(skin, "控制页", "音量 / 亮度拖动或点按滑轨，WLAN / 蓝牙点按切换；卡片会显示当前连接的 WLAN 名称与蓝牙设备名；点概览底部的加号可选择常用应用")
                                        }
                                    }
                                    Text(
                                        text = "可作为普通插件在桌面「设置 → 组件 → 插件」里启用或停用；卸载本应用后桌面不再显示灵动岛。\n当前版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）· 由山野发布中心统一更新。",
                                        color = skin.text3,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showAppPicker) {
            Dialog(onDismissRequest = { showAppPicker = false }) {
                AppPickerDialog(
                    skin = skin,
                    apps = launchApps,
                    selected = customApps,
                    onToggle = { pkg ->
                        val next = OverviewApps.toggle(customApps, pkg)
                        if (next == customApps) {
                            Toast.makeText(ctx, "最多添加 12 个常用应用", Toast.LENGTH_SHORT).show()
                        }
                        customApps = next
                        Prefs.setCustomQuickApps(ctx, next)
                    },
                    onClose = { showAppPicker = false }
                )
            }
        }
    }
}

@Composable
private fun AppPickerDialog(
    skin: SettingsSkin,
    apps: List<LaunchApp>,
    selected: List<String>,
    onToggle: (String) -> Unit,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    val icons by produceState<Map<String, androidx.compose.ui.graphics.ImageBitmap?>>(emptyMap(), apps) {
        value = withContext(Dispatchers.IO) {
            apps.associate { app -> app.pkg to loadAppIcon(ctx, app.pkg) }
        }
    }
    Column(
        Modifier.width(620.dp).clip(RoundedCornerShape(22.dp))
            .background(skin.card).padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("概览常用应用", color = skin.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text("已选 ${selected.size}/12 · 点击应用切换添加或移除", color = skin.text2, fontSize = 12.5.sp)
            }
            SmallAction("完成", skin, enabled = true, emphasize = true) { onClose() }
        }
        Spacer(Modifier.height(12.dp))
        if (apps.isEmpty()) {
            Text("没有找到可启动的应用", color = skin.text3, fontSize = 13.sp)
        } else {
            val style = AppGridStyle(
                tileBg = skin.chipBg.copy(alpha = 0.55f),
                selectedBg = skin.accentSoft,
                textColor = skin.text,
                selectedTextColor = skin.accent,
                mutedTextColor = skin.text3,
                accent = skin.accent,
                onAccent = skin.onAccent,
                fallbackBg = skin.chipBg,
                tileHeight = 92.dp,
                iconSize = 42.dp,
                labelSize = 11.5.sp,
                minTileWidth = 104.dp
            )
            AppGrid(
                items = apps.map { app ->
                    val added = app.pkg in selected
                    AppGridItem(
                        key = app.pkg,
                        label = app.label,
                        icon = icons[app.pkg],
                        selected = added,
                        badge = if (added) "✓" else null
                    )
                },
                style = style,
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
                onItemClick = { onToggle(it.key) }
            )
        }
    }
}

@Composable
private fun SettingsGroup(
    skin: SettingsSkin,
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    collapsible: Boolean = true,
    showHeader: Boolean = true,
    content: @Composable () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(skin.card)
    ) {
        if (showHeader) {
            val headModifier = if (collapsible) {
                Modifier.fillMaxWidth().clickNoRipple(onToggle).padding(horizontal = 18.dp, vertical = 14.dp)
            } else {
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)
            }
            Row(
                headModifier,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, color = skin.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(subtitle, color = skin.text2, fontSize = 12.5.sp)
                }
                if (collapsible) {
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.size(30.dp).clip(CircleShape).background(skin.chipBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                            contentDescription = if (expanded) "收起" else "展开",
                            tint = skin.text2,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp)
                    .padding(top = if (showHeader) 0.dp else 6.dp, bottom = 6.dp)
            ) {
                if (showHeader) RowDivider(skin)
                content()
            }
        }
    }
}

@Composable
private fun SmallAction(
    text: String,
    skin: SettingsSkin,
    enabled: Boolean,
    emphasize: Boolean = false,
    onClick: () -> Unit
) {
    val bg = when {
        !enabled -> skin.chipBg.copy(alpha = 0.4f)
        emphasize -> skin.accentSoft
        else -> skin.chipBg
    }
    val fg = when {
        !enabled -> skin.text3.copy(alpha = 0.45f)
        emphasize -> skin.accent
        else -> skin.text2
    }
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(bg)
            .clickNoRipple { if (enabled) onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun HeroGlyph(skin: SettingsSkin) {
    Box(
        Modifier.size(52.dp).clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(skin.accent.copy(alpha = .58f), skin.accent))),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier.width(36.dp).height(20.dp).clip(RoundedCornerShape(50))
                .background(Color(0xFF10141C)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(skin.accent))
            Spacer(Modifier.width(4.dp))
            Box(Modifier.width(11.dp).height(2.5.dp).clip(RoundedCornerShape(50)).background(Color.White))
        }
    }
}

@Composable
private fun GlassChoice(
    skin: SettingsSkin,
    title: String,
    desc: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) skin.accentSoft else skin.chipBg)
            .border(
                1.dp,
                if (selected) skin.accent else skin.cardBorder,
                RoundedCornerShape(14.dp)
            )
            .clickNoRipple(onClick)
            .padding(horizontal = 11.dp, vertical = 10.dp)
    ) {
        Text(
            title,
            color = if (selected) skin.accent else skin.text,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(3.dp))
        Text(desc, color = skin.text2, fontSize = 11.sp, lineHeight = 15.sp)
    }
}

@Composable
private fun PickChip(
    skin: SettingsSkin,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier.height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) skin.accentSoft else skin.chipBg)
            .border(1.dp, if (selected) skin.accent else skin.cardBorder, RoundedCornerShape(12.dp))
            .clickNoRipple(onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) skin.accent else skin.text2,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun ToggleRow(
    skin: SettingsSkin,
    title: String,
    desc: String,
    checked: Boolean,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickNoRipple(onClick).padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = skin.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(3.dp))
            Text(desc, color = skin.text2, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(18.dp))
        Box(
            Modifier.width(50.dp).height(30.dp).clip(RoundedCornerShape(50))
                .background(if (checked) skin.accent else skin.trackOff),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(
                Modifier.padding(horizontal = 3.dp).size(24.dp).clip(CircleShape)
                    .background(if (checked) skin.onAccent else Color.White)
            )
        }
    }
}

@Composable
private fun RowDivider(skin: SettingsSkin) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(skin.cardBorder))
}

@Composable
private fun DiagRow(skin: SettingsSkin, label: String, value: String, valueColor: Color) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = skin.text2, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun HintLine(skin: SettingsSkin, tag: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            text = tag,
            color = skin.accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(68.dp)
        )
        Text(text = text, color = skin.text2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
    }
}