package com.example.carlauncher.ui

import androidx.compose.foundation.Image
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.example.carlauncher.data.AppIconSize
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import com.example.carlauncher.ui.anim.rememberPressPulse
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.carlauncher.data.Prefs
import androidx.compose.ui.unit.sp
import com.example.carlauncher.data.AppGroupLayout
import com.example.carlauncher.data.AppInfo
import com.example.carlauncher.data.AppRepository
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.dayNight
import com.example.carlauncher.theme.themeShapes
import com.example.carlauncher.theme.cardStroke
import com.example.carlauncher.theme.cardBrush
import com.example.carlauncher.theme.themeLayout
import com.example.carlauncher.ui.components.frostedGlassSurface

/**
 * 已安装应用列表（装/卸自动刷新）。
 *
 * 原来这段逻辑写在 [AppDrawerScreen] 里。现在应用列表也要能当成一件元素摆到
 * 页面上（见 [AppGridPanel]），所以抽出来两边共用：一份缓存、一份广播监听，
 * 不会出现"抽屉里更新了、页面上的宫格还挂着旧图标"。
 */
@Composable
internal fun rememberInstalledApps(): List<AppInfo>? {
    val ctx = LocalContext.current
    // 先同步读内存缓存：进程启动时已经预热过，打开面板第一帧直接出图标，
    // 不用先闪一帧"正在读取应用…"再等后台线程回填。
    var apps by remember { mutableStateOf(AppRepository.cached(ctx)) }
    // 主题也会决定图标长什么样（主题包自带 icons/），所以它换一次就要重解一遍，
    // 否则切了主题还挂着一屏旧图标
    val themeId = LocalTheme.current.id
    // AppRepository 在进程级监听了包变化广播；装/卸应用后它递增 version，
    // 这里跟着重读，不用再在页面里各挂一份广播接收器。
    val repoVersion = AppRepository.version.intValue
    LaunchedEffect(themeId, repoVersion) {
        // load() 自己会因为"图标目录变了/缓存失效"重扫，这里不用强刷
        val loaded = withContext(Dispatchers.IO) { AppRepository.load(ctx) }
        apps = loaded
    }
    return apps
}

/**
 * 应用宫格：整个应用列表作为**一件元素**，能摆进页面上的任意格子。
 *
 * [header] 打开时卡里多一行「所有应用 36 个」—— 那行是这张卡的抬头，
 * 和下面的图标属于同一块，不单独摆。应用页用它，首页宫格用不着。
 *
 * 列数不读主题里的 drawerColumns，改成按自己的宽度自适应。于是同一份代码
 * 占整页、占半屏、占 4 列，图标都不会挤成一坨。
 *
 * 其它行为（点击启动、长按应用信息/卸载、装完自动刷新）和抽屉页完全一致。
 */
@Composable
fun AppGridPanel(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onLaunch: ((String) -> Unit)? = null,
    shell: Boolean = true,
    header: Boolean = false
) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    val apps = rememberInstalledApps()
    val iconVer = AppIconSignal.version.value
    val savedIconDp = remember(ctx, iconVer) { Prefs.appIconDp(ctx) }
    // 拖动只重排当前宫格。松手后写一次偏好并通知其他页面。
    var iconDp by remember(ctx, iconVer) { androidx.compose.runtime.mutableIntStateOf(savedIconDp) }
    val previewSize: (Int) -> Unit = { iconDp = it }
    val saveSize: () -> Unit = {
        if (iconDp != savedIconDp) {
            Prefs.setAppIconDp(ctx, iconDp)
            AppIconSignal.bump()
        }
    }
    var menuApp by remember { mutableStateOf<AppInfo?>(null) }
    var smallWindow by remember { mutableStateOf<AppInfo?>(null) }
    val panelPrefs = remember(ctx) { ctx.getSharedPreferences("app_drawer_ui", 0) }
    var query by remember { mutableStateOf("") }
    var showHidden by remember { mutableStateOf(false) }
    var hidden by remember { mutableStateOf(panelPrefs.getStringSet("hidden", emptySet()).orEmpty().toSet()) }
    var pinned by remember { mutableStateOf(panelPrefs.getStringSet("pinned", emptySet()).orEmpty().toSet()) }
    var columns by remember { mutableStateOf(panelPrefs.getInt("columns", 0)) }
    var grouped by remember { mutableStateOf(header && panelPrefs.getBoolean("grouped", false)) }
    var assigning by remember { mutableStateOf<AppInfo?>(null) }
    var groupLayout by remember(header, panelPrefs) {
        mutableStateOf(if (header) AppGroupLayout.restore(
            panelPrefs.getString(AppGroupLayout.PREF, null), panelPrefs.getStringSet("folders", null).orEmpty()
        ) else AppGroupLayout())
    }
    var editingGroupId by remember { mutableStateOf<String?>(null) }
    fun saveGroups(value: AppGroupLayout) {
        panelPrefs.edit().putString(AppGroupLayout.PREF, value.encode()).apply()
        groupLayout = value
    }
    androidx.activity.compose.BackHandler(header && (query.isNotEmpty() || showHidden)) {
        if (query.isNotEmpty()) query = "" else showHidden = false
    }

    // 摆进页面它就是一张卡：得有自己的底、边、圆角，否则图标直接浮在壁纸上，
    // 滚到盒子底部还是硬切一刀。抽屉页用 shell = false，那边本来就是整页背景。
    val theme = LocalTheme.current
    val sh = themeShapes()
    val shape = RoundedCornerShape(sh.cardCorner)
    // 首页宫格是卡片，和导航/音乐/天气共用同一层磨砂玻璃；应用页
    // 整页列表（shell = false）没有卡面，保持整页背景，不套这层。
    val glass = shell && sh.glassCard
    val body = if (shell) {
        Modifier
            .fillMaxSize()
            .then(
                if (glass) Modifier.frostedGlassSurface(shape)
                else Modifier
                    .clip(shape)
                    .background(t.cardBrush(theme.backdrop))
            )
            .cardStroke(shape, t.hairline)
    } else {
        Modifier.fillMaxSize()
    }
    val edge = if (shell) 6.dp else 12.dp

    val list = remember(apps, header, showHidden, hidden, pinned, query) {
        val keyword = query.trim()
        if (!header) apps else apps?.filter {
            (it.packageName in hidden) == showHidden &&
                (it.label.contains(keyword, true) || it.packageName.contains(keyword, true))
        }?.sortedByDescending { it.packageName in pinned }
    }
    val showSections = header && grouped && !showHidden
    val sections = remember(list, showSections, groupLayout, pinned, query.isBlank()) {
        if (showSections) groupLayout.sections(list.orEmpty(), pinned, showEmptyCustom = query.isBlank()) else emptyList()
    }
    val launchApp: (AppInfo) -> Unit = { app ->
        if (onLaunch != null) onLaunch(app.packageName)
        else if (!AppRepository.launchFromTap(ctx, app.packageName)) {
            android.widget.Toast.makeText(ctx, "打不开 ${app.label}", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    BoxWithConstraints(modifier) {
    val panelWidth = maxWidth
    // 首页小卡片保持原来的上限。应用页按实际图标尺寸调整可放下的列数。
    val gridIconDp = if (!header && shell && panelWidth < 300.dp) minOf(iconDp, 72) else iconDp
    val maxColumns = AppIconSize.maxColumns(panelWidth.value, gridIconDp, showSections)
    val colCount = if (!header) 0 else columns.coerceIn(0, maxColumns)
    val sectionColumns = if (colCount > 0) colCount else {
        ((panelWidth.value - 18f) / (gridIconDp + 30).coerceAtLeast(82)).toInt().coerceAtLeast(1)
    }
    val editing = header && com.example.carlauncher.ui.home.LayoutEdit.active.value
    Column(body) {
        if (header) {
            val layout = AppIconSize.header(panelWidth.value, LocalDensity.current.fontScale,
                showSections, hidden.isNotEmpty())
            val inlineSize = layout.inline
            val showTitle = if (editing) panelWidth >= 320.dp else layout.title
            // 编辑态左上角压着一枚「应用宫格」标签，抬头往下让一让，别被盖掉；
            // 平时（运行时）不需要为浮层留位置。
            val headerInk = if (glass) Color(0xFFF2F5F9) else t.textPrimary
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (compact) 18.dp else 22.dp,
                        end = 18.dp,
                        top = if (editing) 34.dp else 5.dp,
                        bottom = 2.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showTitle) {
                    Text(when {
                        showHidden -> "已隐藏"
                        query.isNotBlank() -> "搜索结果"
                        else -> "所有应用"
                    }, color = headerInk, fontSize = if (compact) 18.sp else 20.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Spacer(Modifier.width(10.dp))
                    Text("${list?.size ?: 0} 个", color = headerInk.copy(alpha = .8f), fontSize = 13.sp, maxLines = 1)
                }
                if (inlineSize && !editing) {
                    Box(Modifier.weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterEnd) {
                        DrawerIconSlider(iconDp, headerInk, previewSize, saveSize)
                    }
                } else Spacer(Modifier.weight(1f))
                if (!editing) {
                    if (!showHidden) {
                        AppGroupingSwitch(grouped, headerInk, layout.shortLabels) { checked ->
                            grouped = checked
                            panelPrefs.edit().putBoolean("grouped", checked).apply()
                        }
                        if (grouped && apps != null) {
                            EditGroupsButton(headerInk, compact = layout.iconOnlyEdit) {
                                editingGroupId = sections.firstOrNull()?.folder?.id ?: groupLayout.groups.first().id
                            }
                        }
                    }
                    if (hidden.isNotEmpty()) {
                        Text(if (showHidden) "返回" else "隐藏项", color = headerInk, fontSize = 14.sp,
                            maxLines = 1, modifier = Modifier.clickable { showHidden = !showHidden; query = "" }.padding(10.dp))
                    }
                    if (panelWidth >= (if (showSections) 600.dp else 500.dp)) Text(if (columns != 0) "$colCount 列" else if (layout.shortLabels) "自动" else "自动列数", color = headerInk,
                        fontSize = 14.sp, modifier = Modifier.clickable {
                            val options = listOf(0, 6, 8, 10, 12).filter { it <= maxColumns }
                            columns = options[(options.indexOf(columns) + 1) % options.size]
                            panelPrefs.edit().putInt("columns", columns).apply()
                        }.padding(12.dp))
                    if (panelWidth >= (if (showSections) 430.dp else 330.dp)) Box(Modifier.width(layout.searchWidth.dp)) {
                        SettingsSearch(query, "搜索应用") { query = it }
                    }
                }
            }
            if (!editing && !inlineSize) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    DrawerIconSlider(iconDp, headerInk, previewSize, saveSize)
                }
            }
        }
    when {
        list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text = "正在读取应用…", color = t.textTertiary, fontSize = 14.sp)
        }
        list.isEmpty() && sections.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(when {
                query.isNotBlank() -> "未找到匹配的应用"
                showHidden -> "没有已隐藏的应用"
                hidden.isNotEmpty() -> "可以在隐藏项中恢复应用"
                else -> "没有读到任何可启动的应用"
            }, color = if (glass) Color.White else t.textTertiary, fontSize = 14.sp)
        }
        showSections -> {
            val grid = rememberLazyGridState()
            val drag = remember(sections, pinned, editing, query, sectionColumns) {
                if (!editing && query.isBlank()) AppGroupDrag(sections, pinned) else null
            }
            val gesture = drag?.gestures({ menuApp = it }) {
                val updated = drag.drop(groupLayout)
                if (updated != groupLayout) saveGroups(updated)
            } ?: Modifier
            Box(Modifier.fillMaxSize().then(gesture)) {
                LazyVerticalGrid(
                    state = grid, columns = GridCells.Fixed(sectionColumns),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize().then(if (glass) Modifier.bottomFadeMask(26.dp) else Modifier)
                ) {
                    items(sections, key = { it.folder.id }, span = { GridItemSpan(it.span(sectionColumns)) }) { section ->
                        AppSectionCard(section, section.span(sectionColumns), glass, drag,
                            onEdit = if (editing) null else ({ editingGroupId = section.folder.id })
                        ) { app ->
                            AppTile(
                                app = app, iconDp = gridIconDp, onGlass = glass, inSection = true,
                                onClick = { launchApp(app) },
                                onLongClick = if (drag == null) ({ menuApp = app }) else null
                            )
                        }
                    }
                }
                if (drag != null) AppDragPreview(drag, grid)
            }
        }
        else -> LazyVerticalGrid(
            // Adaptive 而不是 Fixed：列数由这块地方有多宽决定，元素被拖窄不会溢出
            columns = if (colCount == 0) GridCells.Adaptive(minSize = gridIconDp.dp + 54.dp) else GridCells.Fixed(colCount),
            contentPadding = PaddingValues(
                start = edge,
                end = edge,
                top = 8.dp,
                bottom = if (glass) 28.dp else 10.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxSize()
                .then(if (glass) Modifier.bottomFadeMask(26.dp) else Modifier)
        ) {
            items(list, key = { it.packageName }) { app ->
                AppTile(
                    app = app,
                    iconDp = gridIconDp,
                    onGlass = glass,
                    onClick = { launchApp(app) },
                    onLongClick = { menuApp = app }
                )
            }
        }
    }
    }
        // 宫格是滚动的，露在盒子底边的那行会被硬切一刀；压一条同色渐隐看着才像"还能往下翻"。
        // 磨砂卡片不能压一块不透明色，会盖掉模糊底；改成给滚动内容本身做
        // 向下渐隐（见 LazyVerticalGrid 的 bottomFadeMask），露出来的是同一块玻璃。
        if (shell && !glass) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(26.dp)
                    .clip(shape)
                    .background(
                        Brush.verticalGradient(listOf(t.surface.copy(alpha = 0.05f), t.surface))
                    )
            )
        }
        editingGroupId?.let { id ->
            // 搜索只过滤展示，编辑时仍能管理所有未隐藏的应用。
            val available = remember(apps, hidden) { apps.orEmpty().filterNot { it.packageName in hidden } }
            AppGroupEditor(groupLayout, id, available, pinned, sectionColumns,
                dismiss = { editingGroupId = null },
                save = { saveGroups(it); editingGroupId = null })
        }
    }

    assigning?.let { app ->
        AppFolderPicker(app, groupLayout, { assigning = null }) { folder ->
            saveGroups(groupLayout.assign(app.packageName, folder))
            assigning = null
        }
    }
    smallWindow?.let { app -> SmallWindowDialog(app) { smallWindow = null } }
    menuApp?.let { app ->
        AppMenuDialog(
            app = app,
            canManage = header,
            onWindow = { menuApp = null; smallWindow = app },
            changeFolder = { menuApp = null; assigning = app },
            pinned = app.packageName in pinned,
            hidden = app.packageName in hidden,
            togglePin = {
                pinned = if (app.packageName in pinned) pinned - app.packageName else pinned + app.packageName
                panelPrefs.edit().putStringSet("pinned", pinned).apply()
                menuApp = null
            },
            toggleHide = {
                hidden = if (app.packageName in hidden) hidden - app.packageName else hidden + app.packageName
                if (hidden.isEmpty()) showHidden = false
                panelPrefs.edit().putStringSet("hidden", hidden).apply()
                menuApp = null
            },
            onAppInfo = {
                openAppDetails(ctx, app.packageName)
                menuApp = null
            },
            onUninstall = {
                uninstallApp(ctx, app.packageName)
                menuApp = null
            },
            onDismiss = { menuApp = null }
        )
    }
}

/**
 * 滚动列表底部渐隐。
 *
 * 不能像浅色卡片那样压一条同色不透明渐隐 —— 磨砂卡的底下是壁纸的模糊图，
 * 压一块纯色会把模糊盖掉。这里直接把列表内容自己往下擦透明，露出来的
 * 仍是同一块玻璃。只对首页宫格这类 shell 卡用，整页应用列表不用。
 */
private fun Modifier.bottomFadeMask(fade: Dp): Modifier =
    this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fadePx = fade.toPx()
            if (fadePx > 0f && size.height > fadePx) {
                val stop = 1f - fadePx / size.height
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Black,
                        stop to Color.Black,
                        1f to Color.Transparent
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
        }

/** 应用卡片里每个应用格的尺寸（卡片行自适应宽度、内容居中都以这套为准） */
internal val AppCardTileW = 74.dp
internal val AppCardTileH = 72.dp
internal val AppCardGap = 2.dp
internal val AppCardPad = 4.dp
/** 卡片行里应用卡片最多按 3 个应用并排增长，再多也不继续变宽 */
internal const val AppCardMaxCols = 3

/**
 * 自选应用卡片：只摆用户挑中的应用。
 *
 * 卡片行里的应用卡片会按应用数量收缩/展开（1~3 个并排，超过 3 个不再变宽），
 * 所有应用统一居中排布：单个应用居中，多个应用作为整体在卡片里水平+垂直居中；
 * 应用多到卡片放不下时可上下滑动。
 *
 * 不用整页宫格那套 72dp 大图标：小卡里会被裁掉，图标和名字也挤不进去。
 * 这里按卡片实际尺寸收紧：一格走紧凑矮卡（42dp 图标 + 11.5sp 名字）。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun AppShortcutCard(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    packages: List<String> = emptyList(),
    preview: Boolean = false,
    page: String = com.example.carlauncher.ui.home.PageLayouts.HOME,
    boxKey: String? = null
) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    val theme = LocalTheme.current
    val sh = themeShapes()
    val glass = sh.glassCard
    val installed = rememberInstalledApps()
    // 预览态还没选应用：拿前两个已装应用当示例，让添加面板里看着像真卡片
    var pickerOpen by remember(boxKey, page) { mutableStateOf(false) }
    val allowPick = !preview && boxKey != null && !com.example.carlauncher.ui.home.LayoutEdit.active.value
    val openPicker: () -> Unit = { if (allowPick) pickerOpen = true }
    if (pickerOpen && allowPick) {
        com.example.carlauncher.ui.home.AppCardPickerDialog(packages, onCommit = { selected ->
            val state = com.example.carlauncher.ui.home.PageLayoutsRuntime.boxes(page)
            val boxes = state.value.orEmpty()
            if (boxes.any { it.key == boxKey }) {
                val next = boxes.map { if (it.key == boxKey) it.copy(apps = selected) else it }
                com.example.carlauncher.ui.home.PageLayouts.save(ctx, page, next)
                state.value = next
            }
            pickerOpen = false
        }, onDismiss = { pickerOpen = false })
    }
    val target = remember(packages, installed, preview) {
        if (preview && packages.isEmpty()) {
            installed?.take(2)?.map { it.packageName }.orEmpty()
        } else {
            packages
        }
    }
    val apps = remember(installed, target) {
        if (installed == null) emptyList() else {
            val byPkg = installed.associateBy { it.packageName }
            target.mapNotNull { byPkg[it] }
        }
    }
    val loading = installed == null && packages.isNotEmpty() && !preview

    BoxWithConstraints(modifier.fillMaxSize()) {
        val cardW = maxWidth
        val cardH = maxHeight
        // 比亚迪 17×9 宫格的一格只有约 58×51dp：放不下图标+名称，走"单图标"形态
        val ultraTiny = cardW < 72.dp || cardH < 76.dp
        val shape = RoundedCornerShape(if (ultraTiny) 14.dp else sh.cardCorner)
        val tiny = cardW < 132.dp || cardH < 118.dp
        val iconDp = when {
            // 图标档位要同时看宽高：卡片行里高度统一对齐行高，1/2/3 个应用并排时
            // 只变宽不变高，图标保持同一档，不随应用数量忽大忽小。
            cardW >= 230.dp && cardH >= 150.dp -> 50
            cardW >= 132.dp && cardH >= 130.dp -> 46
            else -> 42
        }
        val pad = when {
            tiny -> 3.dp
            compact -> 6.dp
            else -> 8.dp
        }
        val body = Modifier
            .fillMaxSize()
            .then(
                if (glass) Modifier.frostedGlassSurface(shape)
                else Modifier
                    .clip(shape)
                    .background(t.cardBrush(theme.backdrop))
            )
            .cardStroke(shape, t.hairline)

        Box(body) {
            when {
                apps.isEmpty() -> Box(Modifier.fillMaxSize().clickable(enabled = allowPick, onClick = openPicker), contentAlignment = Alignment.Center) {
                    Text(
                        text = when {
                            preview -> "应用"
                            loading -> "…"
                            packages.isNotEmpty() -> "应用不可用"
                            else -> "未选应用"
                        },
                        color = if (glass) Color(0x88FFFFFF)
                        else dayNight(t.textTertiary, Color(0x88FFFFFF)),
                        fontSize = if (tiny) 10.sp else 12.sp,
                        maxLines = 1
                    )
                }
                // 矮卡省略名称，仍可横滑访问所有已选应用。
                ultraTiny -> {
                    val iconSize = (minOf(cardW, cardH) - 8.dp).coerceIn(20.dp, 40.dp)
                    val slot = (cardW / apps.size).coerceIn(48.dp, 76.dp)
                    Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center) {
                        apps.forEach { app ->
                            Box(
                                Modifier.width(slot).height(cardH)
                                    .combinedClickable(enabled = !preview, onLongClick = openPicker, onClick = {
                                        if (!preview) AppRepository.launchFromTap(ctx, app.packageName)
                                    }),
                                contentAlignment = Alignment.Center
                            ) {
                                val bmp = app.icon
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = app.label,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(iconSize)
                                    )
                                } else {
                                    Text(
                                        text = app.label.take(1),
                                        color = if (glass) Color(0xFFF2F5F9) else t.textPrimary,
                                        fontSize = (iconSize.value * 0.5f).sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
                // 应用统一按格排布：单个居中，多个整体在卡片里水平+垂直居中；
                // 放不下时整块可上下滑动，不再从左上角开始堆。
                else -> {
                    val den = LocalDensity.current
                    val slotW = AppCardTileW
                    val slotH = (iconDp + 30).dp
                    val innerPad = if (tiny) 2.dp else pad
                    val gap = AppCardGap
                    val cols = with(den) {
                        val availPx = (cardW - innerPad * 2).coerceAtLeast(0.dp).toPx()
                        val stepPx = (slotW + gap).toPx()
                        ((availPx + gap.toPx()) / stepPx).toInt()
                            .coerceAtLeast(1)
                            .coerceAtMost(apps.size)
                    }
                    val rows = apps.chunked(cols)
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(innerPad),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically)
                        ) {
                            rows.forEach { rowApps ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    rowApps.forEach { app ->
                                        Box(
                                            Modifier.size(slotW, slotH),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            AppTile(
                                                app = app,
                                                iconDp = iconDp,
                                                onClick = {
                                                    if (!preview) AppRepository.launchFromTap(ctx, app.packageName)
                                                },
                                    onLongClick = openPicker,
                                                onGlass = glass,
                                                dense = true
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 添加面板里的应用卡片预览：带两个示例应用，不至于只看到一块空玻璃 */
@Composable
internal fun AppCardPreview(modifier: Modifier = Modifier) {
    AppShortcutCard(
        modifier = modifier,
        compact = true,
        preview = true
    )
}

/**
 * 全屏应用列表。
 *
 * 两种用途：
 * - 普通模式：点一下直接启动该应用
 * - 选择模式：点一下把应用绑定到主页大区域
 */
@Composable
fun AppDrawerScreen(
    onBack: () -> Unit,
    compact: Boolean = false,
    /**
     * 由桌面接管"点了某个应用"这件事：容器、运行栏、页面切换都在桌面那一层，
     * 列表只负责把包名报上去。为空时退回自己启动（老路径）。
     */
    onLaunch: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    // 整页是一块元素：宫格卡自带「所有应用 N 个」抬头。
    // 抬头和图标是一个整体，不该拆成两块分别摆。
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        val den = LocalDensity.current
        val gm = com.example.carlauncher.ui.home.Grid.metrics(wPx, hPx, den.density)

        var freeBoxes by com.example.carlauncher.ui.home.PageLayoutsRuntime.boxes(
            com.example.carlauncher.ui.home.PageLayouts.APPS
        )
        val editing = com.example.carlauncher.ui.home.LayoutEdit.active.value
        // 上一版把抬头当成独立元素存过一次（apps_title）。那是个错的设计：
        // 见到就当这一页没改过，直接走「一整块宫格」。不用写盘清理 ——
        // 用户下次保存会把旧串覆盖掉。
        val legacy = freeBoxes?.any { it.key == "apps_title" } == true
        LaunchedEffect(editing, wPx, hPx, freeBoxes == null, legacy) {
            if (wPx > 0f && hPx > 0f && editing && (freeBoxes == null || legacy)) {
                freeBoxes = com.example.carlauncher.ui.home.AppPageLayouts.boxes(gm)
            }
        }

        val boxes = freeBoxes
            ?.takeIf { !legacy }
            ?.filter { it.key == com.example.carlauncher.ui.home.AppPageLayouts.GRID }
            ?.takeIf { it.isNotEmpty() }
            ?.map {
                com.example.carlauncher.ui.home.Grid.quantize(
                    it, gm, com.example.carlauncher.ui.home.PageLayouts.APPS
                )
            }
            ?: com.example.carlauncher.ui.home.AppPageLayouts.boxes(gm)

        boxes.forEach { b ->
            Box(
                Modifier
                    .offset(
                        x = with(den) { (b.x * wPx).toDp() },
                        y = with(den) { (b.y * hPx).toDp() }
                    )
                    .size(
                        width = with(den) { (b.w * wPx).toDp() },
                        height = with(den) { (b.h * hPx).toDp() }
                    )
            ) {
                AppGridPanel(Modifier.fillMaxSize(), compact, onLaunch, header = true)
            }
        }
    }
}

/**
 * 应用页元素的缩略图：按 320×180 真渲染再缩。
 *
 * 和首页 / 音乐页的预览同一套做法 —— 画的就是加进去之后的样子，
 * 抬头也在里面（它本来就是这张卡的一部分）。
 */
@Composable
internal fun AppElementPreview(key: String, modifier: Modifier = Modifier) {
    val designW = 320.dp
    val designH = 180.dp
    BoxWithConstraints(modifier) {
        val k = minOf(maxWidth / designW, maxHeight / designH)
        Box(
            Modifier
                .align(Alignment.Center)
                .requiredSize(designW, designH)
                .graphicsLayer {
                    scaleX = k
                    scaleY = k
                }
        ) {
            AppGridPanel(Modifier.fillMaxSize(), header = true)
        }
    }
}

@Composable
internal fun DrawerIconSlider(
    iconDp: Int,
    ink: Color,
    onPreview: (Int) -> Unit,
    onSave: () -> Unit,
    label: String = "图标大小",
    modifier: Modifier = Modifier.widthIn(max = 320.dp)
) {
    val t = LocalTokens.current
    val stops = AppIconSize.stops
    val index = stops.indexOf(iconDp).coerceAtLeast(0)
    val isDefault = iconDp == AppIconSize.DEFAULT
    Row(modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = ink, fontSize = 14.sp, maxLines = 1)
        BoxWithConstraints(Modifier.weight(1f).padding(horizontal = 9.dp).height(52.dp)) {
            val track = (maxWidth - 20.dp).coerceAtLeast(0.dp)
            val mark = 10.dp + track * (AppIconSize.defaultIndex.toFloat() / stops.lastIndex)
            Slider(
                value = index.toFloat(), valueRange = 0f..stops.lastIndex.toFloat(),
                steps = stops.size - 2,
                onValueChange = { onPreview(stops[it.roundToInt().coerceIn(stops.indices)]) },
                onValueChangeFinished = onSave,
                colors = SliderDefaults.colors(
                    thumbColor = ink, activeTrackColor = t.accent,
                    inactiveTrackColor = ink.copy(alpha = .32f),
                    activeTickColor = ink, inactiveTickColor = ink
                ),
                modifier = Modifier.fillMaxWidth().align(Alignment.Center).height(48.dp).semantics {
                    contentDescription = "应用图标大小"
                    stateDescription = "第${index + 1}档，$iconDp dp" + if (isDefault) "，默认" else ""
                }
            )
            // 独立于滑块的固定标记，选中 56 dp 时也不会被滑块挡住。
            Box(Modifier.offset(x = mark - 3.dp, y = 40.dp).size(6.dp)
                .background(ink.copy(alpha = .95f), RoundedCornerShape(50)))
        }
        Text("$iconDp dp", color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun AppMenuDialog(
    app: AppInfo,
    onWindow: () -> Unit,
    canManage: Boolean, pinned: Boolean, hidden: Boolean, changeFolder: () -> Unit,
    togglePin: () -> Unit, toggleHide: () -> Unit,
    onAppInfo: () -> Unit,
    onUninstall: () -> Unit,
    onDismiss: () -> Unit
) {
    val t = LocalTokens.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(340.dp)
                .clip(RoundedCornerShape(themeShapes().cardCorner))
                .background(t.surface)
                .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline)
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Text(app.label, color = t.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(app.packageName, color = t.textTertiary, fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.height(16.dp))
            if (!hidden) MenuRow("小窗打开", t.accent, onWindow)
            if (canManage) {
                if (!hidden) MenuRow("调整分类", t.textPrimary, changeFolder)
                if (!hidden) MenuRow(if (pinned) "取消置顶" else "置顶应用", t.textPrimary, togglePin)
                MenuRow(if (hidden) "恢复显示" else "从应用列表隐藏", t.textPrimary, toggleHide)
            }
            MenuRow("应用信息", t.textPrimary, onAppInfo)
            MenuRow("卸载", t.accent, onUninstall)
        }
    }
}

@Composable
private fun MenuRow(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(themeShapes().chipCorner))
            .background(color.copy(alpha = 0.05f))
            .clickable { onClick() }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(label, color = color, fontSize = 17.sp)
    }
    Spacer(Modifier.height(8.dp))
}

private fun openAppDetails(ctx: android.content.Context, pkg: String) {
    runCatching {
        ctx.startActivity(
            android.content.Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:$pkg")
            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

private fun uninstallApp(ctx: android.content.Context, pkg: String) {
    runCatching {
        ctx.startActivity(
            android.content.Intent(
                android.content.Intent.ACTION_DELETE,
                android.net.Uri.parse("package:$pkg")
            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AppTile(
    app: AppInfo,
    iconDp: Int = 56,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onGlass: Boolean = false,
    inSection: Boolean = false,
    /** 紧凑应用卡片里用：压掉上下留白和字号，一格 85×88dp 也放得下 */
    dense: Boolean = false
) {
    val t = LocalTokens.current
    // 只让图标本身有反馈：按下时缩小 10%、压到 75% 不透明，松手弹回。
    // 原来格子上铺了一层 surface 色底板 + combinedClickable 的默认涟漪，
    // 在车机这种大格子上就是"图标外面套个方块、一点还整块变黑"。
    //
    // 反馈必须看"按压脉冲"而不是 pressed 布尔：车机上轻点一下只有几十毫秒，
    // collectIsPressedAsState 在一两帧里就变回 false，动画还没起来就收回去，
    // 看起来就是点了没反应。rememberPressPulse 会把最短反馈时间兜住。
    val inter = remember { MutableInteractionSource() }
    val flash = rememberPressPulse(inter)
    val pulse = flash.asState()
    // 静止时一个层都不建；按下/回弹这段时间才临时建一层，
    // 层里只读 pulse，动画每帧不会重组。
    val layerOn by remember { derivedStateOf { pulse.value > 0.001f } }

    Column(
        modifier = (if (inSection) Modifier.fillMaxWidth() else Modifier)
            .combinedClickable(
                interactionSource = inter,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(
                vertical = when { dense -> 2.dp; inSection -> 6.dp; else -> 10.dp },
                horizontal = when { inSection -> 0.dp; dense -> 2.dp; else -> 4.dp }
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size((iconDp + if (dense) 4 else 6).dp)
                // 只有按下时才建图层。
                //
                // 原来这里无条件挂着 graphicsLayer：36 个图标就是 36 个独立
                // RenderNode，静止时它们也一直在合成队列里，翻页时再叠加一层
                // 整页平移，GPU 合成带宽直接吃满 —— 实测应用页横滑 70% 的帧
                // 都超时。按下才建层之后，静止状态一个层都没有。
                .then(
                    if (layerOn) {
                        Modifier.graphicsLayer {
                            val p = pulse.value
                            scaleX = 1f - 0.10f * p
                            scaleY = 1f - 0.10f * p
                            alpha = 1f - 0.28f * p
                        }
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            val bmp = app.icon
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = app.label,
                    contentScale = ContentScale.Fit,
                    // 圆角已经在 AppRepository 加载图标时裁好了（一次性），
                    // 这里直接画就行 —— 不在每帧里做 clipPath，滚动才是零开销
                    modifier = Modifier.size(iconDp.dp)
                )
            } else {
                Text(
                    text = app.label.take(1),
                    color = t.textPrimary,
                    fontSize = (iconDp * 0.5f).sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(Modifier.height(if (dense) 2.dp else 7.dp))
        // 名称单独垫一块半透明底：应用页背后是模糊壁纸，纯文字压在亮处会糊掉。
        // 只垫名称这一条，不铺整格，避免又变成"图标外套方块"。
        // 浅底用白纱、深底用黑纱 —— 都取"和背景反着来"的方向，字才立得起来。
        //
        // 这里以前是 `if (t.bg.luminance() > 0.5f)` 二选一：换板途中底色跨过 0.5 的
        // 那一帧，36 个名字的白纱会一起翻成黑纱，图标没动、它自己跳了。
        // 现在跟卡片走同一份换板进度，纱和字都是渐变的。
        val labelBed = dayNight(
            androidx.compose.ui.graphics.Color.White.copy(alpha = 0.58f),
            t.scrim.copy(alpha = 0.38f)
        )
        Text(
            text = app.label,
            color = if (inSection && !onGlass) t.textPrimary
            else if (onGlass) Color(0xFFF2F5F9)
            else dayNight(t.textSecondary, Color(0xF2FFFFFF)),
            fontSize = when { dense -> 11.5.sp; inSection -> 12.sp; else -> 13.5.sp },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                // 注意别写成 .clip(...) + .background(...)：clip 会为这一小块
                // 建一个真正的裁剪图层，36 个图标就是 36 个。直接让 background
                // 自己按圆角形状画，效果一样，一个层都不建。
                .then(
                    if (onGlass || inSection) Modifier
                    else Modifier.background(labelBed, RoundedCornerShape(if (dense) 6.dp else 8.dp))
                )
                .padding(
                    // 五字中文名在 125% 字号下仍能放下，超长名称之间留出分隔。
                    horizontal = when {
                        inSection -> if (app.label.length > 5) 4.dp else 0.dp
                        dense -> 4.dp
                        else -> 6.dp
                    },
                    vertical = 1.dp
                )
        )
    }
}
