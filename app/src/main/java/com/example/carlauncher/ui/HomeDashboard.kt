package com.example.carlauncher.ui

import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.boundsInWindow
import com.example.carlauncher.ui.components.SceneClockPreference
import androidx.compose.material.icons.rounded.History
import androidx.compose.ui.res.painterResource
import com.example.carlauncher.R

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalCarWash
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.data.MediaState
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.data.WeatherRepo
import com.example.carlauncher.data.WeatherState
import com.example.carlauncher.data.WeatherStatus
import com.example.carlauncher.music.MusicEngine
import com.example.carlauncher.nav.NavEngine
import com.example.carlauncher.nav.NavState
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.theme.LocalNightFade
import com.example.carlauncher.ui.components.GlyphKind
import com.example.carlauncher.ui.components.MediaRepoLifecycleWatch
import com.example.carlauncher.ui.components.frostedGlassSurface
import com.example.carlauncher.ui.components.glassCardTokens
import com.example.carlauncher.ui.components.glyphPainter
import com.example.carlauncher.ui.components.MediaSourceBadge
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.ThemePalette
import com.example.carlauncher.util.ContainerProbe
import com.example.carlauncher.theme.surfaceBrush
import com.example.carlauncher.ui.components.RecordDisc
import com.example.carlauncher.ui.components.rememberClock
import com.example.carlauncher.ui.components.rememberDayLabel
import com.example.carlauncher.ui.anim.Motion
import com.example.carlauncher.ui.anim.PressableBox
import com.example.carlauncher.ui.anim.PressGlow
import com.example.carlauncher.ui.anim.PressHalo
import com.example.carlauncher.ui.anim.rememberPressPulse

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.example.carlauncher.nav.NavText
import com.example.carlauncher.theme.themeShapes
import com.example.carlauncher.theme.cardBrush
import com.example.carlauncher.theme.cardStroke
import com.example.carlauncher.theme.themeLayout
import com.example.carlauncher.theme.themeType
import com.example.carlauncher.ui.home.CardsFlow
import com.example.carlauncher.ui.home.HomeCard
import com.example.carlauncher.ui.home.HomeLayoutSpec
import com.example.carlauncher.ui.home.PaneSide

/**
 * 首页。
 *
 * 左边那一大块留给应用容器（导航软件就住在里面），这一页自己只画右栏：
 * 上=导航状态、中=天气和时间、下=音乐。容器在桌面外层绘制，尺寸和这块
 * 留白对齐，所以这里只在"还没有应用进来"的时候画一张占位卡。
 */
@Composable
fun HomeDashboard(
    compact: Boolean = false,
    /** 容器由桌面外层单独画（常驻左列），这里就不再占位、也不画回容器卡 */
    containerOutside: Boolean = false,
    /** 容器里现在是谁；null = 空着 */
    containerLabel: String? = null,
    /**
     * 容器本体（虚拟屏那一格）直接画在这一页里。
     *
     * 放在页面内而不是桌面外层，是为了让它跟着 pager 一起平移 —— 外层是固定
     * 坐标的覆盖层，页面滑走时它不会动，看起来就像"窗口钉死在左边"。
     */
    containerSlot: (@Composable (Modifier) -> Unit)? = null,
    onBackToContainer: () -> Unit = {},
    onStartNav: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenMusic: () -> Unit,
    /** 容器能力检测后的状态：检测中 / 可用 / 检测确认需要 Root */
    containerState: ContainerProbe.UiState = ContainerProbe.UiState.READY,
    containerEnabling: Boolean = false,
    onEnableContainer: () -> Unit = {},
    onOpenFullscreenNav: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current

    // 用户自己拖出来的版式（可能没有）。版式按 UI 主题分开存，所以主题切换后
    // 必须重新读一次当前主题那一份；山野/比亚迪的首屏结构完全不同，不能把
    // 上一套主题的盒子继续留在内存里。
    val homeThemeId = LocalTheme.current.id
    LaunchedEffect(homeThemeId) {
        com.example.carlauncher.ui.home.HomeLayoutsRuntime.reload(ctx)
    }

    // 媒体数据走 MediaRepo 那条共享轮询（全桌面一条线），这里只管天气。
    // 只在页面可见时持有引用，退后台/息屏自动释放；同时存活的页面共用同一条线。
    MediaRepoLifecycleWatch()
    LaunchedEffect(Unit) {
        // 只先把缓存亮出来；启动后的首次刷新由 MainActivity 统一发起，
        // 没有权限时不在后台自动重试，等用户点天气卡再申请并刷新。
        WeatherRepo.primeFromCache(ctx)
    }

    // 版式从主题里来：主题对象直接给（山野 / 比亚迪），或者主题包 JSON 的 home 段。
    // 页面这里不再判断主题 id —— 容器放哪、卡片竖排还是横排，都是数据。
    HomeCanvas(
        spec = com.example.carlauncher.ui.home.HomeLayouts.of(LocalTheme.current),
        compact = compact,
        containerOutside = containerOutside,
        containerLabel = containerLabel,
        containerSlot = containerSlot,
        onBackToContainer = onBackToContainer,
        onStartNav = onStartNav,
        onOpenApps = onOpenApps,
        onOpenMusic = onOpenMusic,
        containerState = containerState,
        containerEnabling = containerEnabling,
        onEnableContainer = onEnableContainer,
        onOpenFullscreenNav = onOpenFullscreenNav,
        modifier = modifier
    )
}

/**
 * 首页卡片的导航动作执行器。
 *
 * 这里以前是"点下去当场把 NavEngine 那条链路跑完，再弹 Toast"。可那条链路上
 * 每一步都是跨进程调用：问 PackageManager 装没装（一家地图 2~3 个包名）、
 * 让系统 resolve 每条 URI 看谁接、最后 startActivity。这台车机上加起来
 * 200~600ms，全压在主线程 —— 表现就是"按下去先愣一下，卡片还卡住不动"，
 * 连按压脉冲都跟着掉帧。
 *
 * 现在点下去立刻返回：动作丢到后台线程，结果回到主线程再弹提示。
 * 按压反馈在第一帧就出，应用该多快起来还是多快。
 *
 * 另外两件事：
 *   - 600ms 去抖：高德冷启动要一两秒，用户容易连点，点三次就是三条 Intent；
 *   - [NavBusy]：脉冲只亮 110~300ms，之后到地图真出现还有一两秒空白，
 *     这段时间卡片副标题换成"正在打开××"，让人知道点到了、在等地图。
 */
private val navTapAt = java.util.concurrent.atomic.AtomicLong(0)

/** 串行的小后台线程：比每次点都 new Thread 少一次线程创建和调度抖动 */
private val navTapExec = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
    Thread(r, "nav-tap").apply { isDaemon = true }
}

private fun navTap(ctx: android.content.Context, action: () -> Boolean) {
    val now = android.os.SystemClock.uptimeMillis()
    val last = navTapAt.getAndSet(now)
    if (now - last < 600L) {
        android.util.Log.i("NavTap", "去抖，忽略这一下（上一次 ${now - last}ms 前）")
        return
    }
    NavBusy.mark()
    navTapExec.execute {
        val t0 = android.os.SystemClock.uptimeMillis()
        val ok = runCatching(action).getOrDefault(false)
        // 这条日志是给"点击到底慢在哪"用的：动作本身耗时（含后台线程排队）
        android.util.Log.i("NavTap", "动作 ok=$ok ${android.os.SystemClock.uptimeMillis() - t0}ms")
        val label = runCatching { NavEngine.current(ctx)?.label }.getOrNull()
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            // 没送出去就立刻收掉"正在打开"，别让卡片一直悬在那儿
            if (!ok) NavBusy.clear()
            android.widget.Toast.makeText(
                ctx,
                when {
                    ok -> "已交给${label ?: "地图应用"}"
                    label == null -> "未找到可用的地图应用"
                    else -> "$label 没有响应，请稍后重试"
                },
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }
}

/**
 * "已经受理、正在打开地图"的短暂状态。
 *
 * 高德在容器里跑着时也要几百毫秒才把目的地算出来，冷启动一两秒更是常事。
 * 按压脉冲只有一百多毫秒，之后屏幕上什么变化都没有 —— 用户会以为没点中，
 * 于是连点。这个状态让卡片在等地图的这段时间里一直有交代。
 *
 * 由三件事收掉：动作失败（立刻）、桌面退到后台（MainActivity.onPause）、
 * 或者 3 秒兜底超时。
 */
internal object NavBusy {
    val busy = androidx.compose.runtime.mutableStateOf(false)
    private val gen = java.util.concurrent.atomic.AtomicInteger(0)

    fun mark(ms: Long = 3000L) {
        val g = gen.incrementAndGet()
        busy.value = true
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (gen.get() == g) busy.value = false
        }, ms)
    }

    fun clear() {
        gen.incrementAndGet()
        busy.value = false
    }
}

@Composable
internal fun CardShell(
    modifier: Modifier,
    padding: PaddingValues? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val t = LocalTokens.current
    val sh = themeShapes()
    val theme = LocalTheme.current
    val bd = theme.backdrop
    val shape = RoundedCornerShape(sh.cardCorner)
    // 玻璃卡：比亚迪那套始终是深色磨砂，卡内文字固定白系；卡面的 tone 和
    // 透明度随壁纸的昼夜进度变化（见 frostedGlassSurface）。
    val glass = sh.glassCard
    val night = LocalNightFade.current
    val stroke = if (sh.cardBorderColor != 0L) androidx.compose.ui.graphics.Color(sh.cardBorderColor) else t.hairline
    // 比亚迪卡面始终是深色玻璃，卡内如果直接读 Tokens.textPrimary，白天会
    // 拿到深色字，压在深卡上就糊了（导航简卡的图标/标签就是这个毛病）。
    // 卡内统一提供深色卡色板：白字、亮图标、深色子面板；卡面本身的深浅仍
    // 由 [frostedGlassSurface] 里的 tone + alpha 按壁纸昼夜进度控制。
    CompositionLocalProvider(
        LocalTokens provides if (glass) glassCardTokens(theme.night) else t,
        LocalNightFade provides if (glass) 1f else night
    ) {
        Column(
            modifier
                // 阴影必须压在 clip 之前：先投影、再裁圆，边才干净
                .then(if (sh.cardShadow > 0.dp) Modifier.shadow(sh.cardShadow, shape) else Modifier)
                .then(
                    if (glass) Modifier.frostedGlassSurface(shape)
                    else {
                        Modifier
                            .clip(shape)
                            // cardBrush 而不是 surfaceBrush：实景底主题要的是单色 rgba 玻璃片，
                            // 渐变卡压在照片上会花（山野 cardFlat = true 就是走这条路）
                            .background(t.cardBrush(bd))
                    }
                )
                .cardStroke(shape, stroke)
                // 内边距跟着卡片高度收：117 高的扁卡上再留 16/14 的呼吸带，
                // 内容区只剩 80，一排图标挤在中间、上下各空一条 —— 看着就是"卡大内容小"。
                // 只收玻璃卡（比亚迪那套扁卡），山野的高卡保持原样。
                .padding(padding ?: PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = if (glass) 13.dp else 14.dp,
                    bottom = if (glass) 12.dp else 13.dp
                )),
            content = content
        )
    }
}

/** 容器里有应用、但应用暂时退到后面（桌面被点了）时显示：把人送回容器 */
@Composable
private fun ContainerBackCard(compact: Boolean, label: String, onBack: () -> Unit) {
    val t = LocalTokens.current
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(themeShapes().cardCorner))
            .background(t.surface.copy(alpha = 0.94f))
            .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline)
            .clickable { onBack() },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(t.accentSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_grid),
                    null,
                    tint = t.accent,
                    modifier = Modifier.size(30.dp)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "「$label」在容器里",
                color = t.textPrimary,
                fontSize = if (compact) 20.sp else 24.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "点这里，或者点下方运行栏里的图标，都能回到它",
                color = t.textTertiary,
                fontSize = 14.sp
            )
        }
    }
}

/**
 * 容器未启用时的保留卡片。
 *
 * 不自动申请 Root，也不把卡片删掉：说明这块功能还在，只是需要 Root 才能启动，
 * 同时给一条不依赖 Root 的退路（全屏导航）。
 */
@Composable
private fun ContainerLockedCard(
    compact: Boolean,
    state: ContainerProbe.UiState,
    enabling: Boolean,
    onEnable: () -> Unit,
    onOpenFullscreenNav: () -> Unit
) {
    val t = LocalTokens.current
    val checking = state == ContainerProbe.UiState.CHECKING
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(themeShapes().cardCorner))
            .background(t.surface.copy(alpha = 0.94f))
            .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(20.dp)
        ) {
            Box(
                Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(t.accentSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_grid),
                    null,
                    tint = t.accent,
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(themeShapes().chipCorner))
                    .background(t.accentSoft)
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = if (checking) "正在检测" else "需要配置",
                    color = t.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "应用容器",
                color = t.textPrimary,
                fontSize = if (compact) 21.sp else 24.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = when {
                    checking -> "正在检测当前系统能否无 Root 启动容器…\n检测完成前可先使用全屏导航"
                    state == ContainerProbe.UiState.DISABLED -> "开启后可在首页显示指定应用\n也可以直接使用全屏导航"
                    else -> "当前系统需要 Root 授权\n可按步骤配置，或直接使用全屏导航"
                },
                color = t.textTertiary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigKey(
                    when {
                        checking -> "检测中…"
                        enabling -> "正在申请…"
                        else -> "设置容器"
                    },
                    if (checking) t.textPrimary.copy(alpha = 0.08f) else t.accent,
                    if (checking) t.textTertiary else t.onAccent
                ) {
                    if (!checking && !enabling) onEnable()
                }
                BigKey("全屏导航", t.textPrimary.copy(alpha = 0.10f), t.textPrimary) {
                    onOpenFullscreenNav()
                }
            }
        }
    }
}

/** 容器空着时的占位：说清楚这块是干嘛的，并给出两个动作 */
@Composable
private fun NavEmptyCard(
    compact: Boolean,
    navLabel: String,
    onStartNav: () -> Unit,
    onOpenApps: () -> Unit
) {
    val t = LocalTokens.current
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(themeShapes().cardCorner))
            .background(t.surface.copy(alpha = 0.94f))
            .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp)
        ) {
            Box(
                Modifier
                    .size(74.dp)
                    .clip(CircleShape)
                    .background(t.accentSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    glyphPainter(GlyphKind.NAV),
                    null,
                    tint = t.accent,
                    modifier = Modifier.size(36.dp)
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = "导航容器",
                color = t.textPrimary,
                fontSize = if (compact) 22.sp else 26.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "启动 $navLabel，它就跑在这块区域里\n底栏和状态栏永远压不到它的画面",
                color = t.textTertiary,
                fontSize = 14.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigKey("启动导航", t.accent, t.onAccent) {
                    onStartNav()
                }
                BigKey("打开应用", t.textPrimary.copy(alpha = 0.10f), t.textPrimary) {
                    onOpenApps()
                }
            }
        }
    }
}

@Composable
private fun BigKey(
    label: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit
) {
    PressableBox(onClick = onClick) {
        Box(
            Modifier
                .height(48.dp)
                .clip(RoundedCornerShape(themeShapes().chipCorner))
                .background(bg)
                .padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(label, color = fg, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** 导航卡正面样式注册表：加一套样式 = 这里加一条 */
private val NavCardStyles: Map<String, @Composable (Modifier, Boolean) -> Unit> = mapOf(
    Prefs.NAV_CARD_A to { m, c -> NavCardA(m, c) },
    Prefs.NAV_CARD_B to { m, c -> NavCardB(m, c) },
    Prefs.NAV_CARD_C to { m, c -> NavCardC(m, c) }
)

private fun navCardPainter(style: String): @Composable (Modifier, Boolean) -> Unit =
    NavCardStyles[style] ?: NavCardStyles.getValue(Prefs.NAV_CARD_B)

/**
 * 右上导航卡：正反两面。
 *
 * 正面 = 功能面（设目的地 / 回家 / 公司 / 加油站），也就是三套样式里选中的那套；
 * 背面 = 导航信息面（目的地、下一步转向、剩余里程与时间）。
 *
 * 未导航时是正面；高德真的开始导航（通知里带出 active）后整卡绕竖轴翻过去，
 * 翻到侧面 90° 那一帧才换内容，所以看不到内容跳变；导航结束后再翻回来。
 * 卡面不再放样式切换的小圆点 —— 样式只在设置里改，卡上点了也不该改外观。
 */
@Composable
private fun NavStatusCard(modifier: Modifier, compact: Boolean) {
    val ctx = LocalContext.current
    val nav by NavStateRepo.state.collectAsState()
    val granted = remember { com.example.carlauncher.util.NotifAccess.isGranted(ctx) }
    val style = remember { Prefs.navCardStyle(ctx) }

    // 只有"确实在导航"才翻到信息面：通知权限没给时 nav.active 不可信
    val active = granted && nav.active
    var face by remember { mutableStateOf(active) }
    val rot = remember { Animatable(0f) }

    LaunchedEffect(active) {
        if (active == face) return@LaunchedEffect
        rot.animateTo(-92f, tween(180))
        face = active
        rot.snapTo(92f)
        rot.animateTo(0f, tween(210))
    }

    BoxWithConstraints(modifier) {
        // 比亚迪 4×2 / 4×3 的矮卡放不下 A/B/C 任何一套完整导航卡（搜索条、
        // 大块入口、底部快捷区叠起来至少 4 行）。这个尺寸改用紧凑版：没在导航
        // 时显示 4 个入口，在导航时显示转向 + 剩余信息；放大回正常尺寸再切回
        // 用户选的那套导航样式。
        val tiny = maxHeight < 200.dp || maxWidth < 320.dp
        if (tiny) {
            BydNavCompact(active = active, nav = nav, compact = compact)
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        rotationY = rot.value
                        // 透视距离小一点，翻面才有"厚度"感；纯 2D 缩放看不出是翻转
                        cameraDistance = 14f * density
                    }
            ) {
                // key：两面的节点结构完全不同，不加 key 复用旧节点会出现布局错帧
                key(face, style) {
                    if (face) {
                        NavInfoFace(Modifier.fillMaxSize(), compact)
                    } else {
                        // 导航卡样式也是注册表：设置里选的 id 直接查表，加第四套样式不用改这里
                        navCardPainter(style)(Modifier.fillMaxSize(), compact)
                    }
                }
            }
        }
    }
}

/**
 * 矮导航卡（比亚迪 4×2 / 4×3 或窄卡）的紧凑版。
 *
 * 不套 A/B/C 那三套完整样式 —— 它们都需要至少 4 行高度，硬塞会裁字。
 * 没在导航时只留四个入口：搜索、回家、公司、加油站；在导航时换成
 * 转向图标 + 目的地/剩余信息，点一下进导航应用。尺寸放大后
 * [NavStatusCard] 会恢复用户选的那套样式。
 */
@Composable
private fun BydNavCompact(active: Boolean, nav: NavState, compact: Boolean) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    if (!active) {
        CardShell(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                MiniKey(
                    glyphPainter(GlyphKind.SEARCH), "搜索", t.accent,
                    Modifier.weight(1f),
                    iconBoxSize = 38.dp,
                    iconSize = 26.dp,
                    labelSize = 12.sp
                ) { navTap(ctx) { NavEngine.open(ctx) } }
                MiniKey(
                    glyphPainter(GlyphKind.NAV_HOME), "回家", Color(0xFF35D0A5),
                    Modifier.weight(1f),
                    iconBoxSize = 38.dp,
                    iconSize = 26.dp,
                    labelSize = 12.sp
                ) { navTap(ctx) { NavEngine.goHome(ctx) } }
                MiniKey(
                    glyphPainter(GlyphKind.COMPANY), "公司", Color(0xFF5AA9FF),
                    Modifier.weight(1f),
                    iconBoxSize = 38.dp,
                    iconSize = 26.dp,
                    labelSize = 12.sp
                ) { navTap(ctx) { NavEngine.goCompany(ctx) } }
                MiniKey(
                    glyphPainter(GlyphKind.FUEL), "加油站", Color(0xFFFF9E3D),
                    Modifier.weight(1f),
                    iconBoxSize = 38.dp,
                    iconSize = 26.dp,
                    labelSize = 12.sp
                ) { navTap(ctx) { NavEngine.search(ctx, "加油站") } }
            }
        }
        return
    }
    CardShell(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxSize()
                .clickable { navTap(ctx) { NavEngine.open(ctx) } },
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (nav.turnIcon > 0) {
                com.example.carlauncher.ui.components.TurnArrow(
                    code = nav.turnIcon,
                    size = 38.dp,
                    tint = t.accent,
                    bg = t.accent.copy(alpha = 0.13f)
                )
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = NavText.title(nav),
                    color = t.textPrimary,
                    fontSize = if (compact) 14.sp else 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = NavText.remaining(nav),
                    color = t.accent,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                glyphPainter(GlyphKind.CHEVRON_R),
                contentDescription = null,
                tint = t.textTertiary.copy(alpha = 0.8f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/**
 * 导航卡背面：只讲"现在怎么走"。
 *
 * 与正面的分工：正面是出发前的入口（设目的地、三个常去地点），背面是路上的读数
 * （下一步转向、还有多远、还剩几分钟）。所以这里不放任何按钮，避免"正在开车时
 * 还要在小卡片上找按钮"。
 */
@Composable
private fun NavInfoFace(modifier: Modifier, compact: Boolean) {
    val t = LocalTokens.current
    val nav by NavStateRepo.state.collectAsState()

    CardShell(modifier) {
        // ---- 顶行：导航中 + 目的地 ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(t.accent)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = "导航中",
                color = t.accent,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            if (nav.destination.isNotBlank()) {
                Text(
                    text = nav.destination,
                    color = t.textSecondary,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.weight(0.9f))

        // ---- 主体：转向箭头 + 剩余里程/时间 ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (nav.turnIcon > 0) {
                com.example.carlauncher.ui.components.TurnArrow(
                    code = nav.turnIcon,
                    size = if (compact) 58.dp else 68.dp,
                    tint = t.accent,
                    bg = t.accent.copy(alpha = 0.13f)
                )
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                // 有真实里程/分钟才用大字；只有"等待路况"时压小，否则一行占位文案
                // 会把整张卡撑得像坏了
                val hasNum = nav.minutes > 0 || nav.distanceKm.isNotBlank() ||
                    nav.distanceMeters in 1..999
                Text(
                    text = NavText.remaining(nav),
                    color = t.textPrimary,
                    fontSize = if (!hasNum) 17.sp else if (compact) 22.sp else 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val nextStep = listOf(
                    com.example.carlauncher.ui.components.turnDistanceText(nav.turnDistanceM),
                    nav.turnRoad
                ).filter { it.isNotBlank() }.joinToString(" · ")
                val sub = nextStep.ifBlank { nav.road }
                if (sub.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = sub,
                        color = t.textSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(Modifier.weight(1.1f))

        // ---- 底行：一条细线把读数区和卡片下缘分开 ----
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(t.hairline)
        )
        Spacer(Modifier.height(9.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                glyphPainter(GlyphKind.NAV),
                contentDescription = null,
                tint = t.accent,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = NavText.detail(nav),
                color = t.textTertiary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/* ==================== 样式 A：路线卡式 ==================== */

/**
 * 顶部一行应用名 + 绿色胶囊主按钮，中间一个大转向箭头配目的地，
 * 底部一条细线分隔出三个带文字的图标。信息层级最简单，扫一眼就能读完。
 */
@Composable
private fun NavCardA(modifier: Modifier, compact: Boolean) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val nav by NavStateRepo.state.collectAsState()
    val granted = remember { com.example.carlauncher.util.NotifAccess.isGranted(ctx) }
    val busy by NavBusy.busy

    fun go(action: () -> Boolean) = navTap(ctx, action)

    CardShell(modifier) {
        // ---- 顶部：应用标识（原来的「设置目的地」胶囊已去掉，改由中间的箭头承担）----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(t.accent)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = NavEngine.label(ctx),
                color = t.textTertiary,
                fontSize = 13.sp,
                maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            // 胶囊按钮去掉后，「目的地」这个入口就没字面提示了。
            // 用一行最轻的三级色小字点一下，不抢视觉，但告诉人箭头能点。
            Text(
                text = "点箭头设目的地",
                color = t.textTertiary.copy(alpha = 0.75f),
                fontSize = 13.sp,
                maxLines = 1
            )
        }

        // 信息块略高于卡片中线（上下 0.85 : 1.15）：完全正中会显得上下两块空
        // 一样大、像悬浮；略微偏上更贴合视线落点，底部留给图标区。
        Spacer(Modifier.weight(0.85f))

        // ---- 主体：目的地文字在左，箭头按钮贴右（点箭头设目的地）----
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                // 导航中把高德的转向箭头摆在最前：远看是"下一步要拐"，再看才是目的地。
                // 拿不到图标编码时不留空位，退回纯文字块。
                val showTurn = granted && nav.active && nav.turnIcon > 0
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showTurn) {
                        com.example.carlauncher.ui.components.TurnArrow(
                            code = nav.turnIcon,
                            size = if (compact) 44.dp else 50.dp,
                            tint = t.accent,
                            bg = t.accent.copy(alpha = 0.13f)
                        )
                        Spacer(Modifier.width(11.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = when {
                                !granted -> "导航状态未同步"
                                nav.active -> NavText.title(nav)
                                else -> "准备出发"
                            },
                            color = t.textPrimary,
                            fontSize = if (showTurn) (if (compact) 19.sp else 21.sp)
                            else (if (compact) 21.sp else 24.sp),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = when {
                                // 刚点完、地图还没起来：先给个"已经受理"的交代，
                                // 否则脉冲亮完这一百多毫秒屏幕就没动静了
                                busy -> "正在打开${NavEngine.label(ctx)}…"
                                !granted -> "开启通知使用权后显示"
                                nav.active -> NavText.remaining(nav)
                                else -> "还没开始导航"
                            },
                            color = t.textSecondary,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                        val hint = if (showTurn) {
                            listOf(
                                com.example.carlauncher.ui.components.turnDistanceText(nav.turnDistanceM),
                                nav.turnRoad
                            ).filter { it.isNotBlank() }.joinToString(" · ")
                        } else nav.road
                        if (granted && nav.active && hint.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = hint,
                                color = t.accent,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            NavArrowButton(onClick = { go { NavEngine.open(ctx) } })
        }

        Spacer(Modifier.weight(1.15f))

        // ---- 底部：细分隔线 + 三等分图标 ----
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(t.hairline)
        )
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .height(66.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconKeyA(
                glyphPainter(GlyphKind.NAV_HOME), "回家", Color(0xFF35D0A5), Modifier.weight(1f)
            ) { go { NavEngine.goHome(ctx) } }
            IconKeyA(
                glyphPainter(GlyphKind.COMPANY), "公司", Color(0xFF5AA9FF), Modifier.weight(1f)
            ) { go { NavEngine.goCompany(ctx) } }
            IconKeyA(
                glyphPainter(GlyphKind.FUEL), "加油站", Color(0xFFFF9E3D), Modifier.weight(1f)
            ) { go { NavEngine.search(ctx, "加油站") } }
        }
    }
}

/**
 * A 卡右侧的导航箭头按钮。
 *
 * 圆底 + 箭头，按下去整块缩一点、圆底从淡绿转成实绿、箭头反白，
 * 松手弹回 —— 车机上要的就是这种"确实按到了"的手感。
 */
@Composable
private fun NavArrowButton(onClick: () -> Unit) {
    val t = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    val flash = rememberPressPulse(src)
    val f = flash.asState()

    Box(
        Modifier
            // requiredSize：Row 里剩下的宽度不够时普通 size 会被压成椭圆，
            // 这里必须硬锁正方形，宁可让旁边的文字让位。
            .requiredSize(width = 116.dp, height = 96.dp)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .graphicsLayer {
                val s = 1f - f.value * 0.10f
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .requiredSize(60.dp)
                .clip(CircleShape)
                // 圆底常态是淡绿；按下去靠上面一层实绿覆盖，覆盖层的 alpha 走图层，不重绘
                .background(t.accentSoft),
            contentAlignment = Alignment.Center
        ) {
            PressGlow(f = f, color = t.accent)
            PressHalo(f = f, color = t.accent, maxAlpha = 0.26f, radiusFactor = 0.95f)
            Icon(
                glyphPainter(GlyphKind.NAV),
                contentDescription = "设置目的地",
                tint = t.accent,
                modifier = Modifier.size(34.dp)
            )
        }
    }
}

/** A 版底部图标键：无底色，按下只变色 + 轻缩放 + 一圈柔光 */
@Composable
private fun IconKeyA(
    icon: androidx.compose.ui.graphics.painter.Painter,
    desc: String,
    tint: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    val flash = rememberPressPulse(src)
    val f = flash.asState()

    Box(
        modifier
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .graphicsLayer {
                val s = 1f - f.value * 0.10f
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center
    ) {
        PressHalo(f = f, color = tint, maxAlpha = 0.26f, radiusFactor = 0.62f)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = desc, tint = tint, modifier = Modifier.size(32.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                desc,
                color = t.textTertiary,
                fontSize = 13.sp,
                maxLines = 1
            )
        }
    }
}

/* ==================== 样式 C：上下分区式 ==================== */

/**
 * 上半用主色的浅色块承载"去哪儿 + 设置"，下半留白放三个快捷去向。
 * 颜色分区让"操作"和"快捷"一眼分开，代价是浅色块在夜间会比另两套亮一些。
 */
@Composable
private fun NavCardC(modifier: Modifier, compact: Boolean) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val nav by NavStateRepo.state.collectAsState()
    val granted = remember { com.example.carlauncher.util.NotifAccess.isGranted(ctx) }
    val busy by NavBusy.busy

    fun go(action: () -> Boolean) = navTap(ctx, action)

    val sh = themeShapes()
    val bd = LocalTheme.current.backdrop
    val shape = RoundedCornerShape(sh.cardCorner)
    Column(
        modifier
            .then(if (sh.cardShadow > 0.dp) Modifier.shadow(sh.cardShadow, shape) else Modifier)
            .then(
                if (sh.glassCard) Modifier.frostedGlassSurface(shape)
                else Modifier
                    .clip(shape)
                    .background(t.cardBrush(bd))
            )
            .cardStroke(shape, t.hairline)
    ) {
        // ---- 上半：主色浅块 ----
        Column(
            Modifier
                .fillMaxWidth()
                .weight(0.56f)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            t.accent.copy(alpha = 0.20f),
                            t.accent.copy(alpha = 0.07f)
                        )
                    )
                )
                .padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val showTurn = granted && nav.active && nav.turnIcon > 0
                if (showTurn) {
                    com.example.carlauncher.ui.components.TurnArrow(
                        code = nav.turnIcon,
                        size = 46.dp,
                        tint = t.accent,
                        bg = t.accent.copy(alpha = 0.13f)
                    )
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = when {
                            !granted -> "导航状态未同步"
                            nav.active -> NavText.title(nav)
                            else -> "准备出发"
                        },
                        color = t.textPrimary,
                        fontSize = if (compact) 20.sp else 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = when {
                            !granted -> "开启通知使用权后显示"
                            nav.active -> NavText.remaining(nav)
                            else -> "还没开始导航"
                        },
                        color = t.textSecondary,
                        fontSize = 13.5.sp,
                        maxLines = 1
                    )
                    val hint = if (showTurn) {
                        listOf(
                            com.example.carlauncher.ui.components.turnDistanceText(nav.turnDistanceM),
                            nav.turnRoad
                        ).filter { it.isNotBlank() }.joinToString(" · ")
                    } else ""
                    if (hint.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = hint,
                            color = t.accent,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    PressableBox(
                        onClick = { go { NavEngine.open(ctx) } },
                        modifier = Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(themeShapes().chipCorner))
                            // 不再铺一层卡面同色实底：白卡上叠一块白，看着像卡里还有张卡
                            .background(t.accent.copy(alpha = 0.10f))
                            .cardStroke(
                                RoundedCornerShape(themeShapes().chipCorner),
                                t.accent.copy(alpha = 0.20f)
                            )
                    ) {
                        Row(
                            Modifier
                                .fillMaxHeight()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                glyphPainter(GlyphKind.NAV),
                                contentDescription = null,
                                tint = t.accent,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                "设置目的地",
                                color = t.accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // ---- 下半：三个快捷去向 ----
        Row(
            Modifier
                .fillMaxWidth()
                .weight(0.44f),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconKeyA(
                glyphPainter(GlyphKind.NAV_HOME), "回家", Color(0xFF35D0A5), Modifier.weight(1f)
            ) { go { NavEngine.goHome(ctx) } }
            IconKeyA(
                glyphPainter(GlyphKind.COMPANY), "公司", Color(0xFF5AA9FF), Modifier.weight(1f)
            ) { go { NavEngine.goCompany(ctx) } }
            IconKeyA(
                glyphPainter(GlyphKind.FUEL), "加油站", Color(0xFFFF9E3D), Modifier.weight(1f)
            ) { go { NavEngine.search(ctx, "加油站") } }
        }
    }
}

/* ==================== 样式 B：通勤卡式 ==================== */

/** 右上：导航状态（原来首页左边那张卡，整体搬到右上） */
@Composable
private fun NavCardB(modifier: Modifier, compact: Boolean) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val nav by NavStateRepo.state.collectAsState()
    val granted = remember { com.example.carlauncher.util.NotifAccess.isGranted(ctx) }
    val busy by NavBusy.busy

    fun go(action: () -> Boolean) = navTap(ctx, action)

    CardShell(modifier) {
        // ---- 顶部：搜索条式入口（B 方案）----
        // 不再用绿色实心胶囊压在右上角：车机上"搜目的地"这件事，
        // 用户的心智就是一个输入框，做成搜索条比按钮更省一次理解。
        PressableBox(
            onClick = { go { NavEngine.open(ctx) } },
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(RoundedCornerShape(themeShapes().barCorner))
                .background(t.textPrimary.copy(alpha = 0.05f))
        ) {
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    glyphPainter(GlyphKind.SEARCH),
                    contentDescription = null,
                    tint = t.textTertiary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "搜索目的地",
                    color = t.textTertiary,
                    fontSize = 14.5.sp,
                    maxLines = 1
                )
                Spacer(Modifier.weight(1f))
                // 右侧留一个小箭头暗示"点进去"，不抢视线
                Icon(
                    glyphPainter(GlyphKind.CHEVRON_R),
                    contentDescription = null,
                    tint = t.textTertiary.copy(alpha = 0.7f),
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // ---- 导航中：一条紧凑的实时状态；没导航时整行不占位 ----
        if (granted && nav.active) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (nav.turnIcon > 0) {
                    com.example.carlauncher.ui.components.TurnArrow(
                        code = nav.turnIcon,
                        size = 34.dp,
                        tint = t.accent,
                        bg = t.accent.copy(alpha = 0.13f)
                    )
                    Spacer(Modifier.width(9.dp))
                } else {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(t.accent)
                    )
                    Spacer(Modifier.width(7.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = NavText.title(nav),
                        color = t.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = NavText.remaining(nav),
                        color = t.accent,
                        fontSize = 13.5.sp,
                        maxLines = 1
                    )
                }
            }
            val hintB = listOf(
                com.example.carlauncher.ui.components.turnDistanceText(nav.turnDistanceM),
                nav.turnRoad
            ).filter { it.isNotBlank() }.joinToString(" · ")
            val roadLine = if (nav.turnIcon > 0) hintB else nav.road
            if (roadLine.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = roadLine,
                    color = t.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        // ---- 中部：回家 / 公司 两个大块（B 方案的核心）----
        // 副行只有在"正在导航且目的地就是这里"时才显示真实距离时间；
        // 其余情况写"一键导航"。高德的通知里拿不到"回家"的通勤预估，
        // 所以绝不放一个假的 12 分钟在那儿。
        Row(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            NavBigTile(
                icon = glyphPainter(GlyphKind.NAV_HOME),
                title = "回家",
                sub = if (granted && nav.active && nav.destination.contains("家"))
                    NavText.remaining(nav) else "一键导航",
                tint = Color(0xFF35D0A5),
                active = granted && nav.active && nav.destination.contains("家"),
                modifier = Modifier.weight(1f).fillMaxHeight()
            ) { go { NavEngine.goHome(ctx) } }

            NavBigTile(
                icon = glyphPainter(GlyphKind.COMPANY),
                title = "公司",
                sub = if (granted && nav.active && nav.destination.contains("公司"))
                    NavText.remaining(nav) else "一键导航",
                tint = Color(0xFF5AA9FF),
                active = granted && nav.active && nav.destination.contains("公司"),
                modifier = Modifier.weight(1f).fillMaxHeight()
            ) { go { NavEngine.goCompany(ctx) } }
        }

        Spacer(Modifier.height(8.dp))

        // ---- 底部：途中常用入口，无底色、只有彩色图标 + 小字 ----
        // 不放进大块里，是因为这些是"顺手搜一下"，权重比回家/公司低一档。
        Row(
            Modifier
                .fillMaxWidth()
                .height(62.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavSmallEntry(glyphPainter(GlyphKind.FUEL), "加油站", Color(0xFFFF9E3D)) {
                go { NavEngine.search(ctx, "加油站") }
            }
            NavSmallEntry(glyphPainter(GlyphKind.PARKING), "停车场", Color(0xFF8B7CF6)) {
                go { NavEngine.search(ctx, "停车场") }
            }
            NavSmallEntry(glyphPainter(GlyphKind.WASH), "洗车", Color(0xFF4FC3F7)) {
                go { NavEngine.search(ctx, "洗车") }
            }
        }
    }
}

/**
 * 回家 / 公司大块：浅灰底 + 彩色图标 + 名称 + 副行。
 *
 * 底色用 textPrimary 的 4.5% —— 日间是极淡的灰，夜间是极淡的白，
 * 跟着主题走，不用两套硬编码色。按下时只做 3% 缩放和一层同色薄雾，
 * 不做位移、不做阴影。
 *
 * 版式是"图标在左、字在右"，不是常见的"图标压在上面"。这块的高度只有
 * 60 上下（导航卡在右栏里按 1.36 的权重分，扣掉搜索条和底部三个小入口就剩这些），
 * 竖着排要 32 图标 + 8 间距 + 18 名称 + 副行，一百多，必然被裁：表现就是
 * 汉字底部笔画少一块、副行"一键导航"整行不见。横排之后占用高度 = max(图标, 两行字)，
 * 系统字体放大到 1.25 倍也不会溢出。
 */
@Composable
private fun NavBigTile(
    icon: androidx.compose.ui.graphics.painter.Painter,
    title: String,
    sub: String,
    tint: androidx.compose.ui.graphics.Color,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    val flash = rememberPressPulse(src)
    val f = flash.asState()
    val base = t.textPrimary.copy(alpha = 0.045f)
    val hot = tint.copy(alpha = 0.16f)
    // graphicsLayer 的 lambda 不是 composable，主题值先在外面取好
    val pressDepth = 1f - themeShapes().pressScale

    Box(
        modifier
            .graphicsLayer {
                val s = 1f - f.value * pressDepth
                scaleX = s
                scaleY = s
            }
            .clip(RoundedCornerShape(themeShapes().cardCornerCompact))
            .background(base)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
    ) {
        PressGlow(f = f, color = hot, shape = RoundedCornerShape(themeShapes().cardCornerCompact))
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 13.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                icon,
                contentDescription = title,
                tint = tint,
                modifier = Modifier.size(26.dp)
            )
            Spacer(Modifier.width(9.dp))
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = title,
                    color = t.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = sub,
                    color = if (active) t.accent else t.textTertiary,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** 底部小入口：只有图标和字，没有任何底色块 */
@Composable
private fun NavSmallEntry(
    icon: androidx.compose.ui.graphics.painter.Painter,
    label: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    val flash = rememberPressPulse(src)
    val f = flash.asState()

    Box(
        Modifier
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .graphicsLayer {
                val s = 1f - f.value * 0.10f
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center
    ) {
        PressHalo(f = f, color = tint, maxAlpha = 0.26f, radiusFactor = 0.62f)
        Column(
            Modifier.padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(30.dp))
            Spacer(Modifier.height(3.dp))
            Text(label, color = t.textTertiary, fontSize = 13.5.sp, maxLines = 1)
        }
    }
}

/**
 * 右下上：时间 + 天气卡，版式照 home.html 的 `.wc` 抄。
 *
 * 稿子的结构是：顶行"定位点 + 地名 / 天气 + 风"，主体左边是**大时钟 + 日期**，
 * 右边是"今日 8°/-3° / 空气 优 · 湿度 38%"，最右一颗 54 的天气图标加 40 号温度。
 * 之前这里只放了温度和三格预报，跟稿子不是一个东西 —— 现在按它排。
 * 明天/后天稿子上没有，压成一行小字塞在日期下面，不另开一行。
 */
@Composable
private fun WeatherClockCard(modifier: Modifier, compact: Boolean) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val weather by WeatherRepo.state.collectAsState()
    val clock = rememberClock()
    val today = remember(weather.day0Max, weather.day0Min) {
        rangeText(weather.day0Max, weather.day0Min)
    }
    val dateText = remember(clock) {
        val d = java.time.LocalDate.now()
        val w = when (d.dayOfWeek.value) {
            1 -> "周一"; 2 -> "周二"; 3 -> "周三"; 4 -> "周四"
            5 -> "周五"; 6 -> "周六"; else -> "周日"
        }
        "%s %d月%d日".format(w, d.monthValue, d.dayOfMonth)
    }

    val onWeatherClick = rememberWeatherCardClick()
    val src = remember { MutableInteractionSource() }
    val flash = rememberPressPulse(src)
    val f = flash.asState()

    CardShell(modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .graphicsLayer {
                    val sc = 1f - f.value * 0.012f
                    scaleX = sc
                    scaleY = sc
                }
                .clickable(interactionSource = src, indication = null) {
                    onWeatherClick()
                },
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // ---- 顶行：定位 + 天气条件 ----
            // 卡宽只有 250 上下，顶行两侧都可能是长文本（"山西晋城" / "晴 西北风 3 级"），
            // 左侧给 weight、两侧都 ellipsis：宁可截断，也不要把字挤到卡外面去。
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(t.accent)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = weather.locationLabel,
                    color = t.textSecondary,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = when {
                        !weather.ok || weather.status != WeatherStatus.READY -> weather.summary
                        else -> buildString {
                            append(weather.text.ifBlank { "—" })
                            if (weather.windDir.isNotBlank()) {
                                append(" ${weather.windDir}${weather.windScale}级")
                            }
                        }
                    },
                    color = t.textSecondary,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // ---- 主体：左 时间，右 图标 + 温度（今日区间压在温度下面） ----
            // 以前这里是"时间列 + 今日列 + 空气湿度列 + 温度列"四列挤一行：
            // 卡宽不够，28 个字符硬塞，最后就是温度"10°"压到卡片右边缘、
            // 空气湿度糊成一团。现在只留两列，信息按行分下去。
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = clock,
                    color = t.textPrimary,
                    // 这张卡只有 160 上下，四行字（定位 / 时间 / 日期 / 明天后天）里
                    // 时间那行占多少，剩下三行就剩多少。主题 display 给到 56 号时，
                    // 最后一行会被挤成半行——所以这里按 50 封顶，特大主题也不往上顶。
                    fontSize = if (compact) themeType().displayCompact
                    else minOf(themeType().display.value, 50f).sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )

                Spacer(Modifier.width(8.dp))

                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = iconOf(weather.code),
                            contentDescription = null,
                            tint = if (weather.code == 0 || weather.code == 1) Color(0xFFF0A81F)
                            else t.textSecondary,
                            modifier = Modifier.size(if (compact) 38.dp else 42.dp)
                        )
                        Spacer(Modifier.width(if (compact) 6.dp else 8.dp))
                        Row(verticalAlignment = Alignment.Top) {
                            Text(
                                text = weather.tempC?.toString() ?: "--",
                                color = t.textPrimary,
                                fontSize = if (compact) 32.sp else 38.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = "°",
                                color = t.textPrimary,
                                fontSize = if (compact) 15.sp else 17.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "今日 $today",
                        color = t.textSecondary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }

            // ---- 日期 + 空气/湿度：左右两端，各自 ellipsis ----
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = dateText,
                    color = t.textSecondary,
                    fontSize = 12.5.sp,
                    letterSpacing = 0.4.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(10.dp))
                // 空气质量只给数字的话，"152"和"32"长得一模一样，
                // 而 152 已经是要开内循环的中度污染了。这里给数字按档着色：
                // 绿/黄/橙/红/深红，只看颜色扫一眼就知道今天空气行不行。
                // 段内着色用 AnnotatedString，宽度一点没多，不会把这一行挤出去。
                val aqi = weather.aqi
                val nightCard = t.bg.luminance() < 0.5f
                Text(
                    text = buildAnnotatedString {
                        append("空气 ")
                        if (aqi == null) {
                            append("—")
                        } else {
                            withStyle(
                                SpanStyle(
                                    color = aqiTone(aqi, t.textTertiary, nightCard),
                                    fontWeight = FontWeight.SemiBold
                                )
                            ) { append("$aqi") }
                        }
                        append(" · 湿度 ")
                        append(weather.humidity?.let { "$it%" } ?: "—")
                    },
                    color = t.textTertiary,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // ---- 明天/后天 ----
            Text(
                text = "明天 ${rangeText(weather.day1Max, weather.day1Min)}" +
                    " · 后天 ${rangeText(weather.day2Max, weather.day2Min)}",
                color = t.textTertiary,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * AQI（US 口径，和 open-meteo 返回的一致）按档取色。
 *
 * 这是语义色，不跟主题走：空气的红黄绿换了主题也还是那个意思。
 * 但要分日夜两套亮度 —— 同一支砖红压在白色卡片上刚好，压在近黑卡片上
 * 就糊成一团脏红；夜里那套统一往亮里提一档，色相不动。
 */
private fun aqiTone(aqi: Int?, fallback: Color, dark: Boolean): Color = when {
    aqi == null -> fallback
    aqi <= 50 -> if (dark) Color(0xFF57C87B) else Color(0xFF3E9E5C)   // 优
    aqi <= 100 -> if (dark) Color(0xFFE0B33A) else Color(0xFFC08A15)  // 良
    aqi <= 150 -> if (dark) Color(0xFFF09347) else Color(0xFFD9741A)  // 轻度
    aqi <= 200 -> if (dark) Color(0xFFF27264) else Color(0xFFCC4438)  // 中度
    else -> if (dark) Color(0xFFE0635F) else Color(0xFFA3282A)        // 重度及以上
}

/** 温度区间："7°/-3°"；没有数据就一条横杠，别编 */
private fun rangeText(max: Int?, min: Int?): String =
    if (max != null && min != null) "$max°/$min°" else "—"

/** WMO 天气代码 → 图标。拿不准的一律给云，比给个大太阳实在 */
@Composable
private fun iconOf(code: Int?): androidx.compose.ui.graphics.painter.Painter = when (code ?: -1) {
    0, 1 -> glyphPainter(GlyphKind.SUN)
    2, 3, 45, 48 -> glyphPainter(GlyphKind.CLOUD)
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82, 95, 96, 99 -> glyphPainter(GlyphKind.RAIN)
    71, 73, 75, 77, 85, 86 -> glyphPainter(GlyphKind.SNOW)
    else -> glyphPainter(GlyphKind.CLOUD)
}

/**
 * 右下：音乐卡。
 *
 * 版式跟 home.html 的 460×140 那张走：左边 92 方图（没封面就画黑胶）、
 * 中间歌名 + "歌手 · 音源"、右边三颗键，卡片底部一条 3dp 进度。
 * 整张卡点一下进播放页；三颗键自己吃掉点击，不会顺带把页面打开。
 */
@Composable
private fun MusicCard(modifier: Modifier, compact: Boolean, onOpenMusic: () -> Unit) {
    // 卡片自己看尺寸决定形态：一格高是窄条、两格是标准、够大就是音乐页左栏那一张。
    // 这样网格里拖多大就长什么样，不用给同一张卡开三个 key。
    BoxWithConstraints(modifier) {
        val inner = Modifier.fillMaxSize()
        when {
            maxHeight < 130.dp -> MusicNarrow(inner, compact, onOpenMusic)
            maxHeight < 260.dp -> MusicStandard(inner, compact, onOpenMusic)
            // 5×5 以上（1280 上约 465×468）才算"音乐页那张"：不再画简化版，
            // 直接调音乐页左栏那张卡 —— 顶栏音源、大黑胶、标签、波形、控制钮
            // 一套都在。用户会说"这就是音乐页那张"，因为根本就是同一个函数画的。
            maxWidth >= 460.dp && maxHeight >= 460.dp ->
                TurntableCard(inner, musicPageCtxFor(compact, onOpenMusic))
            else -> MusicTall(inner, compact, onOpenMusic)
        }
    }
}

/**
 * 首页上的卡片要按音乐页那套画，就得给它们同一个上下文。
 *
 * 音乐页那张卡读的是 [MusicPageCtx]（媒体状态 + 调色板 + 音源标签 + 回调用它），
 * 这里在首页这一侧现搭一份：数据源完全一样（MediaRepo / UsbStorage / Palette），
 * 回调统一指向"打开音源"，首页没有音源选择面板和 U 盘列表，不该假装修得出来。
 */
@Composable
private fun musicPageCtxFor(
    compact: Boolean,
    onOpenMusic: () -> Unit,
    palette: Palette? = null
): MusicPageCtx {
    val ctx = LocalContext.current
    val tokens = LocalTokens.current
    val night = com.example.carlauncher.theme.LocalNightFade.current
    val media by MediaRepo.state.collectAsState()
    val usbInfo by com.example.carlauncher.data.UsbStorage.state.collectAsState()
    val usbPlay by com.example.carlauncher.music.UsbPlayer.state.collectAsState()
    val fallback = remember(tokens, night) { paletteOf(tokens, night) }
    val pal = palette ?: fallback
    val srcLabel = remember(media.pkg) {
        MusicEngine.labelOf(ctx, media.pkg) ?: MusicEngine.label(ctx)
    }
    return MusicPageCtx(
        media = media,
        pal = pal,
        compact = compact,
        srcLabel = srcLabel,
        coverStyle = com.example.carlauncher.data.Prefs.coverStyle(ctx),
        usbInfo = usbInfo,
        usbPlay = usbPlay,
        ctx = ctx,
        onOpenApp = onOpenMusic,
        onOpenSource = onOpenMusic,
        onOpenList = onOpenMusic
    )
}

/**
 * 比亚迪卡片里复用山野音乐页那些控件时用的深色色板。
 *
 * [paletteOf] 的夜间档是给山野实景底调的（次级文字约 55% 灰）；放在比亚迪的
 * 深色磨砂卡上，图标和歌手名会发灰。这里直接取卡片 token 的主/次/三级文字色，
 * 强调色仍跟随主题，唱盘、标签、歌词都还是同一套。
 */
@Composable
private fun bydCardPalette(): Palette {
    val t = LocalTokens.current
    return remember(t) {
        val accent = t.accent
        Palette(
            bg = t.bg,
            bg2 = t.bg2,
            text = t.textPrimary,
            sub = t.textSecondary,
            dim = t.textTertiary,
            chip = Color(0x0DFFFFFF),
            chipLine = Color(0x1CFFFFFF),
            accent = accent,
            accent2 = lerp(accent, Color.Black, 0.28f),
            accentInk = ThemePalette.onAccent(accent),
            rail = Color(0x24FFFFFF),
            lyrBed = Color.Transparent,
            night = 1f
        )
    }
}

/** 一格高（3×1）的窄条：只留"谁在唱 + 一个播放键"。一颗键塞三个按钮点不住 */
@Composable
private fun MusicNarrow(modifier: Modifier, compact: Boolean, onOpenMusic: () -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val media by MediaRepo.state.collectAsState()
    val appLabel = remember(media.pkg) {
        MusicEngine.labelOf(ctx, media.pkg) ?: MusicEngine.label(ctx)
    }
    val src = remember { MutableInteractionSource() }
    val f = rememberPressPulse(src).asState()
    val psrc = remember { MutableInteractionSource() }
    val pf = rememberPressPulse(psrc).asState()
    val playLit = t.onAccent

    CardShell(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .graphicsLayer {
                    val s = 1f - f.value * 0.012f
                    scaleX = s
                    scaleY = s
                }
                .clickable(interactionSource = src, indication = null) {
                    if (media.denied) {
                        com.example.carlauncher.util.NotifAccess.openSettings(ctx)
                    } else {
                        onOpenMusic()
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(if (compact) 36.dp else 40.dp)) {
                RecordDisc(
                    art = media.art,
                    playing = media.isPlaying,
                    // 和同排卡里的图标同档（32dp 图标 + 一圈图），封面 40 压住它一档
                    modifier = Modifier.fillMaxSize()
                )
                MediaSourceBadge(
                    pkg = media.pkg,
                    modifier = Modifier.align(Alignment.BottomEnd).offset(x = 1.dp, y = 1.dp),
                    size = if (compact) 14.dp else 16.dp,
                    corner = 5.dp
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = when {
                        media.available -> media.title.ifBlank { "未知曲目" }
                        media.denied -> "收不到播放信息"
                        else -> "没有在播放"
                    },
                    color = t.textPrimary,
                    // 13sp 跟简版导航卡的标签对齐：同排卡上的"字"应该是同一号字
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when {
                        media.available -> media.artist.ifBlank { "未知歌手" }
                        media.denied -> "点一下开启通知使用权"
                        else -> "点一下打开 $appLabel"
                    },
                    color = t.textTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(if (compact) 32.dp else 34.dp)
                    .graphicsLayer {
                        val s = 1f - pf.value * 0.09f
                        scaleX = s
                        scaleY = s
                    }
                    .clip(CircleShape)
                    .background(t.accent)
                    .clickable(interactionSource = psrc, indication = null) {
                        if (media.available) MediaRepo.toggle(ctx) else onOpenMusic()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = if (media.isPlaying) glyphPainter(GlyphKind.PAUSE) else glyphPainter(GlyphKind.PLAY),
                    contentDescription = null,
                    tint = playLit,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(t.hairline)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(media.progress)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(t.accent)
            )
        }
    }
}

/** 三格高（3×3）的大卡：黑胶放大居中，歌名在下面，键和控制放最底 —— 音乐页左侧那张的版 */
@Composable
private fun MusicTall(modifier: Modifier, compact: Boolean, onOpenMusic: () -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val media by MediaRepo.state.collectAsState()
    val appLabel = remember(media.pkg) {
        MusicEngine.labelOf(ctx, media.pkg) ?: MusicEngine.label(ctx)
    }
    val src = remember { MutableInteractionSource() }
    val f = rememberPressPulse(src).asState()
    val psrc = remember { MutableInteractionSource() }
    val pf = rememberPressPulse(psrc).asState()
    val playLit = t.onAccent

    CardShell(modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .graphicsLayer {
                    val s = 1f - f.value * 0.012f
                    scaleX = s
                    scaleY = s
                }
                .clickable(interactionSource = src, indication = null) {
                    if (media.denied) {
                        com.example.carlauncher.util.NotifAccess.openSettings(ctx)
                    } else {
                        onOpenMusic()
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxHeight().aspectRatio(1f)) {
                    RecordDisc(
                        art = media.art,
                        playing = media.isPlaying,
                        modifier = Modifier.fillMaxSize()
                    )
                    MediaSourceBadge(
                        pkg = media.pkg,
                        modifier = Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp),
                        size = 28.dp,
                        corner = 9.dp
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = when {
                    media.available -> media.title.ifBlank { "未知曲目" }
                    media.denied -> "收不到播放信息"
                    else -> "没有在播放"
                },
                color = t.textPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = when {
                    media.available -> listOf(media.artist.ifBlank { "未知歌手" }, appLabel).joinToString(" · ")
                    media.denied -> "点一下开启通知使用权"
                    else -> "点一下打开 $appLabel"
                },
                color = t.textTertiary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircleKey(glyphPainter(GlyphKind.PREV), "上一首", 34.dp, 20.dp) { MediaRepo.prev(ctx) }
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier
                        .size(46.dp)
                        .graphicsLayer {
                            val s = 1f - pf.value * 0.09f
                            scaleX = s
                            scaleY = s
                        }
                        .clip(CircleShape)
                        .background(t.accent)
                        .clickable(interactionSource = psrc, indication = null) {
                            if (media.available) MediaRepo.toggle(ctx) else onOpenMusic()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = if (media.isPlaying) glyphPainter(GlyphKind.PAUSE) else glyphPainter(GlyphKind.PLAY),
                        contentDescription = null,
                        tint = playLit,
                        modifier = Modifier.size(23.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                CircleKey(glyphPainter(GlyphKind.NEXT), "下一首", 34.dp, 20.dp) { MediaRepo.next(ctx) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(t.hairline)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(media.progress)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.horizontalGradient(listOf(t.accent, t.accent.copy(alpha = 0.75f))))
            )
        }
    }
}

/** 两格高的标准形态 —— 首页默认就是这张 */
@Composable
private fun MusicStandard(modifier: Modifier, compact: Boolean, onOpenMusic: () -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val media by MediaRepo.state.collectAsState()
    // 写正在播的那个 App 的名字；没有会话时退回设置里绑定的那个
    val appLabel = remember(media.pkg) {
        MusicEngine.labelOf(ctx, media.pkg) ?: MusicEngine.label(ctx)
    }

    val cardSrc = remember { MutableInteractionSource() }
    val cardFlash = rememberPressPulse(cardSrc)
    val cardF = cardFlash.asState()

    CardShell(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .graphicsLayer {
                    val s = 1f - cardF.value * 0.012f
                    scaleX = s
                    scaleY = s
                }
                .clickable(interactionSource = cardSrc, indication = null) {
                    // 没给通知使用权的时候，点卡片不再往播放页带：
                    // 那一页也没有声源，等于让人白跑一趟。直接送到系统那一页，
                    // 列表里第一行就是「山野桌面」，拨一下开关就完事。
                    if (media.denied) {
                        com.example.carlauncher.util.NotifAccess.openSettings(ctx)
                    } else {
                        onOpenMusic()
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            // ---- 封面：跟随设置里的样式，胶片是黑片基框，其余是圆角方块 ----
            var coverStyle by remember { mutableStateOf(Prefs.coverStyle(ctx)) }
            LaunchedEffect(Unit) {
                while (true) {
                    coverStyle = Prefs.coverStyle(ctx)
                    delay(2000)
                }
            }
            val coverSize = if (compact) 76.dp else 88.dp
            Box(Modifier.size(coverSize)) {
                if (coverStyle == "vinyl") {
                    // 圆形黑胶，跟播放页那套一样，会跟着播放转
                    RecordDisc(
                        art = media.art,
                        playing = media.isPlaying,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    // ---- 封面 ----
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(themeShapes().chipCorner))
                            .background(Color(0xFF0D0D14)),
                        contentAlignment = Alignment.Center
                    ) {
                        val art = media.art
                        if (art != null) {
                            androidx.compose.foundation.Image(
                                bitmap = art.asImageBitmap(),
                                contentDescription = null,
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                                val r = size.minDimension / 2f
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        listOf(Color(0xFF6A3399), Color(0xFF2A1440), Color(0xFF0D0D14)),
                                        center = androidx.compose.ui.geometry.Offset(size.width * 0.28f, size.height * 0.22f),
                                        radius = r * 1.4f
                                    ),
                                    radius = r
                                )
                                drawCircle(color = Color(0xFF0A0A0E), radius = r * 0.78f)
                                for (i in 1..14) {
                                    drawCircle(
                                        color = Color(0x14FFFFFF),
                                        radius = r * (0.30f + 0.48f * i / 14f),
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1f)
                                    )
                                }
                                drawCircle(
                                    brush = Brush.linearGradient(
                                        listOf(Color(0xFFD42B66), Color(0xFFA4164A))
                                    ),
                                    radius = r * 0.26f
                                )
                            }
                        }
                    }
                }
                MediaSourceBadge(
                    pkg = media.pkg,
                    modifier = Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp),
                    size = if (compact) 22.dp else 26.dp,
                    corner = if (compact) 7.dp else 8.dp
                )
            }

            Spacer(Modifier.width(if (compact) 10.dp else 13.dp))

            // ---- 歌名 / 歌手 ----
            Column(Modifier.weight(1f)) {
                Text(
                    text = when {
                        media.available -> media.title.ifBlank { "未知曲目" }
                        media.denied -> "收不到播放信息"
                        else -> "没有在播放"
                    },
                    color = t.textPrimary,
                    fontSize = if (compact) 17.sp else 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    text = when {
                        media.available -> listOf(
                            media.artist.ifBlank { "未知歌手" },
                            appLabel
                        ).joinToString(" · ")
                        media.denied -> "点一下开启通知使用权"
                        else -> "点一下打开 $appLabel"
                    },
                    color = t.textTertiary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(8.dp))

            // ---- 三颗键 ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircleKey(
                    glyphPainter(GlyphKind.PREV),
                    "上一首",
                    size = if (compact) 30.dp else 34.dp,
                    iconSize = if (compact) 17.dp else 20.dp
                ) { MediaRepo.prev(ctx) }

                Spacer(Modifier.width(if (compact) 6.dp else 9.dp))

                val playSrc = remember { MutableInteractionSource() }
                val playFlash = rememberPressPulse(playSrc)
                val playF = playFlash.asState()
                val playLit = t.onAccent
                val playSize = if (compact) 40.dp else 46.dp
                Box(
                    Modifier
                        .size(playSize)
                        .graphicsLayer {
                            val s = 1f - playF.value * 0.09f
                            scaleX = s
                            scaleY = s
                        }
                        .clip(CircleShape)
                        .background(t.accent)
                        .clickable(interactionSource = playSrc, indication = null) {
                            if (media.available) MediaRepo.toggle(ctx) else onOpenMusic()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    PressGlow(f = playF, color = Color.White, maxAlpha = 0.12f)
                    Icon(
                        painter = if (media.isPlaying) glyphPainter(GlyphKind.PAUSE) else glyphPainter(GlyphKind.PLAY),
                        contentDescription = if (media.isPlaying) "暂停" else "播放",
                        tint = playLit,
                        modifier = Modifier.size(if (compact) 20.dp else 23.dp)
                    )
                }

                Spacer(Modifier.width(if (compact) 6.dp else 9.dp))

                CircleKey(
                    glyphPainter(GlyphKind.NEXT),
                    "下一首",
                    size = if (compact) 30.dp else 34.dp,
                    iconSize = if (compact) 17.dp else 20.dp
                ) { MediaRepo.next(ctx) }
            }
        }

        // ---- 底部进度：细一条，跟稿子一样压在最底下 ----
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(t.hairline)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(media.progress)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.horizontalGradient(listOf(t.accent, t.accent.copy(alpha = 0.75f))))
            )
        }
    }
}
@Composable
private fun CircleKey(
    icon: androidx.compose.ui.graphics.painter.Painter,
    label: String,
    size: Dp = 36.dp,
    iconSize: Dp = 24.dp,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    val flash = rememberPressPulse(src)
    val f = flash.asState()

    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                val s = 1f - f.value * 0.10f
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .clickable(
                interactionSource = src,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        // 平时透明、按下去才浮出一层浅底：不打眼，但手指知道自己在按什么
        PressGlow(f = f, color = t.textPrimary, maxAlpha = 0.10f)
        Icon(
            icon,
            label,
            tint = t.textSecondary,
            modifier = Modifier.size(iconSize)
        )
    }
}

/* ==================== 比亚迪版式 ==================== */

/**
 * 比亚迪（DiLink）版式：大时钟 + 底部一排矮卡。
 *
 * 三张卡不套用上面那套 CardShell：那套是"浅色大卡、卡片里塞四五行信息"，
 * 放到 96dp 高的横条里会全挤变形。这里换成深色磨砂矮卡，一卡一件事：
 * 音乐是一条播放条、中间是三个快捷入口、右边是天气。
 *
 * 容器格的位置和桌面外层那个"跟手层"用同一组 token（pagePadH / homePaneTop /
 * homePaneBottom / homeSplit），所以有没有应用进来都不会错位。
 */
/** 卡片绘制上下文：把回调打包，注册表里的函数就不用带一长串参数 */
internal data class CardCtx(
    val compact: Boolean,
    val weatherStyle: String,
    val onStartNav: () -> Unit,
    val onOpenMusic: () -> Unit,
    /** 应用卡片当前挑中的应用包名（其它卡片不用） */
    val appPackages: List<String> = emptyList(),
    val appBox: String? = null,
    val appPage: String = com.example.carlauncher.ui.home.PageLayouts.HOME,
)

/**
 * 天气卡实现集：`weatherStyle 名 → 绘制函数`。
 *
 * 和 [CardSets]（按版式风格分组）不同，这张表是**独立一维**：主题可以只要经典
 * 竖排卡、却把天气换成别的外观，也可以整套换。主题只声明 `weatherStyle` 这个名字，
 * 名字不认识就退回 classic，不会空着。
 */
private val WeatherCardStyles: Map<String, @Composable (Modifier, CardCtx) -> Unit> = mapOf(
    "classic" to { m, c -> WeatherClockCard(m, c.compact) },
    "byd" to { m, c -> BydWeatherTile(m) }
)

private fun weatherCardPainter(style: String): @Composable (Modifier, CardCtx) -> Unit =
    WeatherCardStyles[style] ?: WeatherCardStyles.getValue("classic")

/**
 * 卡片实现集：`style 名 → (卡片种类 → 绘制函数)`。
 *
 * 加一套卡片外观，在这里加一条映射即可；页面只按版式数据里的 style 名字查表，
 * 不再认识具体主题的 id。底部横排那种矮卡（DiLink 风）和竖排大卡（玻璃卡）
 * 就是两个集。
 */
/**
 * 导航简卡：只要三个键（搜索 / 回家 / 加油站）。
 *
 * 完整导航卡把状态、目的地、六个入口全塞在一张卡里，块小、字密，开车时扫一眼
 * 找不到"回家"在哪。这张只留最常用的三个动作：色块 52dp、标签 15sp、等分三列，
 * 一眼一个。
 */
@Composable
private fun NavMiniCard(modifier: Modifier, compact: Boolean) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val nav by NavStateRepo.state.collectAsState()
    val picker = com.example.carlauncher.nav.NavPick
    var recentOpen by remember { mutableStateOf(false) }
    if (nav.active && !nav.cruising) {
        Box(modifier) { BydNavCompact(true, nav, compact) }
        return
    }
    if (recentOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { recentOpen = false },
            title = { Text("最近目的地") },
            text = {
                Column {
                    picker.recent.forEach { name ->
                        Text(name, modifier = Modifier.fillMaxWidth().clickable {
                            recentOpen = false
                            picker.begin(ctx, name)
                        }.padding(vertical = 15.dp), fontSize = 17.sp, maxLines = 2)
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { recentOpen = false }) { Text("关闭") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { picker.clearRecent(); recentOpen = false }) { Text("清空记录") }
            }
        )
    }
    fun go(action: () -> Boolean) = navTap(ctx, action)

    CardShell(modifier) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val addRecent = maxWidth >= 276.dp && picker.recent.isNotEmpty()
            val roomy = maxWidth >= 400.dp || maxHeight >= 150.dp
            val tall = maxHeight >= 170.dp
            val iconBox = when {
                tall -> 54.dp
                roomy -> 48.dp
                else -> 44.dp
            }
            val icon = when {
                tall -> 40.dp
                roomy -> 36.dp
                else -> 32.dp
            }
            val label = when {
                tall -> 15.sp
                roomy -> 14.sp
                else -> 13.sp
            }
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center
            ) {
                if (tall) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(t.accent.copy(alpha = 0.85f))
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "快捷导航",
                            color = t.textPrimary.copy(alpha = 0.46f),
                            fontSize = 11.sp,
                            letterSpacing = 1.sp
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if (tall) Modifier.weight(1f) else Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)
                ) {
                    MiniKey(
                        glyphPainter(GlyphKind.SEARCH), "搜索", t.accent,
                        Modifier.weight(1f),
                        iconBoxSize = iconBox,
                        iconSize = icon,
                        labelSize = label,
                        labelAlpha = 0.80f
                    ) { go { NavEngine.open(ctx) } }
                    if (addRecent) MiniKey(
                        androidx.compose.ui.graphics.vector.rememberVectorPainter(androidx.compose.material.icons.Icons.Rounded.History), "最近", t.accent, Modifier.weight(1f),
                        iconBoxSize = iconBox, iconSize = icon, labelSize = label
                    ) { recentOpen = true }
                    MiniKey(
                        glyphPainter(GlyphKind.NAV_HOME), "回家", Color(0xFF35D0A5),
                        Modifier.weight(1f),
                        iconBoxSize = iconBox,
                        iconSize = icon,
                        labelSize = label,
                        labelAlpha = 0.80f
                    ) { go { NavEngine.goHome(ctx) } }
                    MiniKey(
                        glyphPainter(GlyphKind.FUEL), "加油站", Color(0xFFFF9E3D),
                        Modifier.weight(1f),
                        iconBoxSize = iconBox,
                        iconSize = icon,
                        labelSize = label,
                        labelAlpha = 0.80f
                    ) { go { NavEngine.search(ctx, "加油站") } }
                }
            }
        }
    }
}

/** 简卡里的一格：圆角色块 + 图标 + 一行标签 */
@Composable
private fun MiniKey(
    icon: androidx.compose.ui.graphics.painter.Painter,
    desc: String,
    tint: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    iconBoxSize: Dp = 44.dp,
    iconSize: Dp = 32.dp,
    labelSize: TextUnit = 13.sp,
    labelAlpha: Float = 0.78f,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    val f = rememberPressPulse(src).asState()
    BoxWithConstraints(
        modifier
            .fillMaxHeight()
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .graphicsLayer {
                val s = 1f - f.value * 0.06f
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center
    ) {
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val showLabel = maxHeight >= (32 + 19 * fontScale).dp && maxWidth >= (desc.length * 12 * fontScale).dp
        val short = maxHeight < (54 + 20 * fontScale).dp
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // 比亚迪那套卡是扁平磨砂面，卡里的快捷键不再垫彩色圆角块 ——
            // 一块块小色片压在哑光深卡上，等于把"扁平"又堆成"塑料按钮"。
            //
            // 图标也**不按去向着色**了：排在一起的三个入口一个绿一个青一个橙，
            // 看着像三个不同的按钮，其实是同一排的功能键。原厂那排是同一档浅色，
            // 靠字形区分功能，不靠颜色。彩色留给"正在导航"这类真正要跳出来的状态。
            val flat = LocalTheme.current.cardStyle == "byd"
            val iconTint = if (flat) t.textPrimary.copy(alpha = 0.92f) else tint
            Box(
                Modifier
                    .size(if (short) 30.dp else if (flat) iconBoxSize else 52.dp)
                    .then(
                        if (flat) Modifier
                        else Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(tint.copy(alpha = 0.14f))
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    icon,
                    contentDescription = desc,
                    tint = iconTint,
                    // 扁卡上一排三个入口，图标就是这格的主体：30dp 太小，
                    // 卡里空出一圈，看着像"没填满"。32dp 配 15sp 才是原厂那档比例。
                    modifier = Modifier.size(if (short) 27.dp else if (flat) iconSize else 30.dp)
                )
            }
            if (showLabel) {
                Spacer(Modifier.height(if (short) 3.dp else 6.dp))
                Text(
                    text = desc,
                    color = if (flat) t.textPrimary.copy(alpha = labelAlpha) else t.textPrimary,
                    fontSize = if (short) 12.sp else if (flat) labelSize else 15.sp,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * 歌词卡：当前这一句放大，上下各带一句当上下文。
 *
 * 高度不够（一格或两格矮的时候）就只留当前句 —— 歌词卡的价值是"跟着唱到哪"，
 * 不是把整段歌词铺出来，上下文行有位置才给。
 */
@Composable
private fun LyricsCard(modifier: Modifier, compact: Boolean, onOpenMusic: () -> Unit) {
    // 歌词卡只有一种长相：音乐页右栏那块面板。尺寸只决定能露出几句，
    // 不决定"换成另一种设计的卡"—— 小盒子是同一块面板被裁窄，不是另一张卡。
    TurntableLyricsCard(modifier, musicPageCtxFor(compact, onOpenMusic))
}

/** 旧的精简版歌词卡：留着给窄盒子兜底（一行高的时候面板塞不下） */
@Composable
private fun LyricsCompactCard(modifier: Modifier, compact: Boolean, onOpenMusic: () -> Unit) {
    val t = LocalTokens.current
    val media by MediaRepo.state.collectAsState()
    val src = remember { MutableInteractionSource() }
    val f = rememberPressPulse(src).asState()

    CardShell(
        modifier
            .graphicsLayer {
                val s = 1f - f.value * 0.012f
                scaleX = s
                scaleY = s
            }
            .clickable(interactionSource = src, indication = null) { onOpenMusic() }
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val roomy = maxHeight > 110.dp
            val lines = media.lyricLines
            val i = media.lyricIndex
            val cur = if (i >= 0) lines.getOrNull(i)?.text.orEmpty() else lines.firstOrNull()?.text.orEmpty()
            val prev = if (i > 0) lines.getOrNull(i - 1)?.text.orEmpty() else ""
            val next = lines.getOrNull(i + 1)?.text.orEmpty()

            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                Text(
                    text = if (media.title.isBlank()) "歌词" else media.title,
                    color = t.textTertiary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                if (cur.isNullOrBlank()) {
                    Text(
                        text = if (media.available) "这首歌还没有歌词" else "没有在播放",
                        color = t.textTertiary,
                        fontSize = 14.sp
                    )
                } else {
                    if (roomy && !prev.isNullOrBlank()) {
                        Text(
                            text = prev,
                            color = t.textTertiary.copy(alpha = 0.55f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        text = cur,
                        color = t.accent,
                        fontSize = if (roomy) 21.sp else 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (roomy && !next.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = next,
                            color = t.textTertiary.copy(alpha = 0.55f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(t.hairline)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(media.progress)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(t.accent)
            )
        }
    }
}

/** 经典外观下的快捷卡：四个一键去向（回家 / 公司 / 加油站 / 搜索地图） */
@Composable
private fun QuickCard(modifier: Modifier, compact: Boolean) {
    val ctx = LocalContext.current
    val keys: List<Pair<androidx.compose.ui.graphics.painter.Painter, Pair<String, () -> Unit>>> = listOf(
        glyphPainter(GlyphKind.NAV_HOME) to ("回家" to { navTap(ctx) { NavEngine.goHome(ctx) } }),
        glyphPainter(GlyphKind.COMPANY) to ("公司" to { navTap(ctx) { NavEngine.goCompany(ctx) } }),
        glyphPainter(GlyphKind.FUEL) to ("加油站" to { navTap(ctx) { NavEngine.search(ctx, "加油站") } }),
        glyphPainter(GlyphKind.SEARCH) to ("搜索" to { navTap(ctx) { NavEngine.open(ctx) } })
    )
    CardShell(modifier) {
        // 卡片可以被拖成任意大小：够宽就横排四键，窄了自动折成 2×2，
        // 免得框缩小时只露得出一个图标（以前就是这个毛病）。
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val perKey = maxWidth / 4
            if (perKey >= 54.dp) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    keys.forEach { (icon, pair) ->
                        QuickCardKey(icon, pair.first, compact) { pair.second() }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.SpaceEvenly
                ) {
                    keys.chunked(2).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth().weight(1f),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            row.forEach { (icon, pair) ->
                                QuickCardKey(icon, pair.first, true) { pair.second() }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickCardKey(
    icon: androidx.compose.ui.graphics.painter.Painter,
    label: String,
    compact: Boolean,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 6.dp else 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(if (compact) 30.dp else 34.dp)
                .clip(CircleShape)
                .background(t.accentSoft),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = t.accent,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp)
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = label,
            color = t.textPrimary,
            fontSize = if (compact) 10.sp else 11.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

private val ClassicCardSet: Map<HomeCard, @Composable (Modifier, CardCtx) -> Unit> = mapOf(
    HomeCard.NAV to { m, c -> NavStatusCard(m, c.compact) },
    HomeCard.NAV_MINI to { m, c -> NavMiniCard(m, c.compact) },
    HomeCard.WEATHER to { m, c -> weatherCardPainter(c.weatherStyle)(m, c) },
    HomeCard.MUSIC to { m, c -> MusicCard(m, c.compact, c.onOpenMusic) },
    HomeCard.LYRICS to { m, c -> LyricsCard(m, c.compact, c.onOpenMusic) },
    // 应用宫格也是普通元素：整块列表摆进格子，列数按自己宽度自适应
    HomeCard.APPS to { m, c -> AppGridPanel(m, c.compact) },
    // 自选应用卡片：只放自己挑的应用，最小一格一个
    HomeCard.APP_CARD to { m, c -> AppShortcutCard(m, c.compact, c.appPackages, page = c.appPage, boxKey = c.appBox) },
    // 以前经典外观没有 QUICK，添加面板里加上去是块空气 —— 现在补上同名的四键卡片
    HomeCard.QUICK to { m, c -> QuickCard(m, c.compact) }
)

private val BydCardSet: Map<HomeCard, @Composable (Modifier, CardCtx) -> Unit> = mapOf(
    HomeCard.NAV to { m, c -> NavStatusCard(m, c.compact) },
    HomeCard.NAV_MINI to { m, c -> NavMiniCard(m, c.compact) },
    HomeCard.MUSIC to { m, c -> BydMusicTile(m, c.compact, c.onOpenMusic) },
    HomeCard.LYRICS to { m, c -> BydLyricsTile(m, c.compact, c.onOpenMusic) },
    HomeCard.APPS to { m, c -> AppGridPanel(m, c.compact) },
    HomeCard.APP_CARD to { m, c -> AppShortcutCard(m, c.compact, c.appPackages, page = c.appPage, boxKey = c.appBox) },
    HomeCard.QUICK to { m, c -> BydQuickTile(m, c.onStartNav) },
    HomeCard.WEATHER to { m, c -> weatherCardPainter(c.weatherStyle)(m, c) }
)

private val CardSets: Map<String, Map<HomeCard, @Composable (Modifier, CardCtx) -> Unit>> =
    mapOf("classic" to ClassicCardSet, "byd" to BydCardSet)

internal fun cardPainter(style: String, card: HomeCard): (@Composable (Modifier, CardCtx) -> Unit)? {
    val paint = (CardSets[style] ?: ClassicCardSet)[card] ?: return null
    if (style != "byd") return paint
    // 比亚迪卡面永远是深色玻璃，卡内内容也按深色卡色板画：白字、亮图标，
    // 应用宫格里的名称色、导航卡在函数开头提前取到的色都会正确。卡面
    // 自身的深浅由 frostedGlassSurface 按壁纸昼夜进度单独控制，不受这里影响。
    return { modifier, ctx ->
        CompositionLocalProvider(
            LocalTokens provides glassCardTokens(LocalTheme.current.night),
            LocalNightFade provides 1f
        ) {
            paint(modifier, ctx)
        }
    }
}

/**
 * 添加面板里的预览：不是示意图，就是把真卡片按 320×180 画一遍再整体缩小。
 *
 * 同一张注册表、同一套 token、同一份数据 —— 面板里看到什么，拖到首页上就是什么。
 * 回调留空：点预览不该真的开导航、放音乐。
 */
@Composable
internal fun HomeCardPreview(
    key: String,
    style: String,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    if (key == com.example.carlauncher.ui.home.FreeLayouts.PANE) {
        // 容器不是卡片，它是一块嵌应用画面的地方：画它的空态
        val t = LocalTokens.current
        val sh = themeShapes()
        val shape = RoundedCornerShape(sh.cardCorner)
        Box(
            modifier
                .clip(shape)
                .background(Color(0x66000000))
                .cardStroke(shape, t.hairline),
            contentAlignment = Alignment.Center
        ) {
            Text("应用画面", color = t.textTertiary, fontSize = 13.sp)
        }
        return
    }
    if (key == com.example.carlauncher.ui.home.FreeLayouts.APP_CARD) {
        // 应用卡片还没选应用时，用已装应用做示例，让添加面板里看起来就是真卡片
        AppCardPreview(modifier)
        return
    }
    if (com.example.carlauncher.plugin.PluginProtocol.isPluginKey(key)) {
        // 插件卡：和真卡片同一套模板，只是外面缩到设计尺寸，和原生卡预览一致
        BoxWithConstraints(modifier) {
            val designW = 320.dp
            val designH = 180.dp
            val k = minOf(maxWidth / designW, maxHeight / designH)
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(designW, designH)
                    .graphicsLayer {
                        scaleX = k
                        scaleY = k
                    }
            ) {
                PluginCard(Modifier.fillMaxSize(), key, compact)
            }
        }
        return
    }
    // 滚动容器：画两张真卡（一宽一窄），示意"这条能往下/往右滑"
    if (key == com.example.carlauncher.ui.home.FreeLayouts.ROW ||
        key == com.example.carlauncher.ui.home.FreeLayouts.COL
    ) {
        val horizontal = key == com.example.carlauncher.ui.home.FreeLayouts.ROW
        val p1 = com.example.carlauncher.ui.home.FreeLayouts.cardOf("nav_mini")
            ?.let { cardPainter(style, it) }
        val p2 = com.example.carlauncher.ui.home.FreeLayouts.cardOf("weather")
            ?.let { cardPainter(style, it) }
        val ctx = CardCtx(compact, LocalTheme.current.weatherStyle, {}, {})
        Box(modifier) {
            if (horizontal) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1.2f).fillMaxHeight()) {
                        p1?.invoke(Modifier.fillMaxSize(), ctx)
                    }
                    Box(Modifier.weight(0.8f).fillMaxHeight()) {
                        p2?.invoke(Modifier.fillMaxSize(), ctx)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.fillMaxWidth().weight(1.2f)) {
                        p1?.invoke(Modifier.fillMaxSize(), ctx)
                    }
                    Box(Modifier.fillMaxWidth().weight(0.8f)) {
                        p2?.invoke(Modifier.fillMaxSize(), ctx)
                    }
                }
            }
        }
        return
    }
    val card = com.example.carlauncher.ui.home.FreeLayouts.cardOf(key) ?: return
    val paint = cardPainter(style, card) ?: return
    BoxWithConstraints(modifier) {
        val designW = 320.dp
        val designH = 180.dp
        val k = minOf(maxWidth / designW, maxHeight / designH)
        Box(
            Modifier
                .align(Alignment.Center)
                .size(designW, designH)
                .graphicsLayer {
                    scaleX = k
                    scaleY = k
                }
        ) {
            paint(
                Modifier.fillMaxSize(),
                CardCtx(compact, LocalTheme.current.weatherStyle, {}, {})
            )
        }
    }
}

/**
 * 卡片真身按给定尺寸直接画（滚动行拖动时的跟手浮层用）。
 *
 * 和 [HomeCardPreview] 的区别：那个是把 320×180 的拼版整体缩放居中，适合 16:9 的
 * 列表面板；这里不缩放，卡片就按卡位大小排版 —— 跟运行时那排卡长得一样。
 */
@Composable
internal fun CardLiveThumb(
    key: String,
    style: String,
    compact: Boolean,
    modifier: Modifier = Modifier,
    appPackages: List<String> = emptyList()
) {
    val card = com.example.carlauncher.ui.home.FreeLayouts.cardOf(key) ?: return
    val paint = cardPainter(style, card) ?: return
    Box(modifier) {
        paint(
            Modifier.fillMaxSize(),
            CardCtx(compact, LocalTheme.current.weatherStyle, {}, {}, appPackages)
        )
    }
}

/** 竖排一列时，卡片没写权重就按主题令牌里的那一档 */
private fun rowWeight(card: HomeCard, lay: com.example.carlauncher.theme.LayoutTokens): Float = when (card) {
    HomeCard.NAV -> lay.homeRowNav
    HomeCard.NAV_MINI -> lay.homeRowNav
    HomeCard.WEATHER -> lay.homeRowWeather
    HomeCard.MUSIC -> lay.homeRowMusic
    HomeCard.LYRICS -> lay.homeRowMusic
    HomeCard.APPS -> 1.40f
    HomeCard.APP_CARD -> 1f
    HomeCard.QUICK -> 1f
}

/**
 * 首页画布：只做一件事 —— 按 [spec] 把三类元素摆出来。
 *
 *   - 容器（[com.example.carlauncher.ui.home.PaneSpec]）：可以放左 / 放右，
 *     比重、上下内缩、外层已画时是否仍占位都在描述里；
 *   - 卡片（[com.example.carlauncher.ui.home.CardsSpec]）：哪种外观集、哪几张、
 *     竖排还是底部横排、各自权重；
 *   - 大时钟（[com.example.carlauncher.ui.home.HomeLayoutSpec.bigClock]）：可选。
 *
 * 菜单栏不在这里 —— 高度/透明度/悬浮由 ChromeTokens 决定，属于主题参数。
 */
@Composable
private fun HomeCanvas(
    spec: HomeLayoutSpec,
    compact: Boolean,
    containerOutside: Boolean,
    containerLabel: String?,
    containerSlot: (@Composable (Modifier) -> Unit)?,
    onBackToContainer: () -> Unit,
    onStartNav: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenMusic: () -> Unit,
    containerState: ContainerProbe.UiState,
    containerEnabling: Boolean,
    onEnableContainer: () -> Unit,
    onOpenFullscreenNav: () -> Unit,
    modifier: Modifier
) {
    val lay = themeLayout()
    val paneWeight = if (compact) spec.pane.splitCompact else spec.pane.split
    val cardsCtx = CardCtx(compact, LocalTheme.current.weatherStyle, onStartNav, onOpenMusic)
    // 添加面板要按同一套外观画预览，所以把当前这张卡片集在渲染时记下来
    if (com.example.carlauncher.ui.home.HomeStyleRuntime.style.value != com.example.carlauncher.theme.LocalTheme.current.cardStyle) {
        com.example.carlauncher.ui.home.HomeStyleRuntime.style.value = com.example.carlauncher.theme.LocalTheme.current.cardStyle
    }
    val den = androidx.compose.ui.platform.LocalDensity.current
    val chromeBar = LocalTheme.current.chrome.bottomHeight
    val editing = com.example.carlauncher.ui.home.LayoutEdit.active.value
    var freeBoxes by com.example.carlauncher.ui.home.HomeLayoutsRuntime.boxes
    val homeContext = LocalContext.current
    val minimal = remember(homeContext) {
        homeContext.getSharedPreferences("home_presentation", 0).getBoolean("minimal", false)
    }
    var revealed by remember(minimal, editing) { mutableStateOf(false) }
    val scene = SceneClockPreference.active()
    val skipClock = !editing && SceneClockPreference.hidden(homeContext, scene)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val pageW = constraints.maxWidth.toFloat()
        val pageH = constraints.maxHeight.toFloat()

        // 第一次进编辑：把当前主题版式原样落成盒子（画面不跳），之后拖动的就是盒子。
        // `freeBoxes == null` 也当 key：编辑里按「重置」时可能是退回"没有自定义"，
        // 盒子被清成 null，这时得重新拍平一份，编辑层才不会因为没盒子而整层消失。
        LaunchedEffect(editing, pageW, pageH, freeBoxes == null) {
            if (editing && freeBoxes == null && pageW > 0f && pageH > 0f) {
                freeBoxes = com.example.carlauncher.ui.home.FreeLayouts.fromSpec(
                    spec = spec,
                    compact = compact,
                    pageW = pageW,
                    pageH = pageH,
                    density = den.density,
                    padTopPx = with(den) { lay.pagePadTop.toPx() },
                    padBottomPx = with(den) { lay.pagePadBottom.toPx() },
                    bottomBarPx = with(den) { chromeBar.toPx() }
                )
            }
        }

        val minimalNow = minimal && !editing && !containerOutside
        if (minimalNow) {
            Box(Modifier.fillMaxSize().clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClickLabel = if (revealed) "隐藏卡片" else "显示卡片"
            ) { revealed = !revealed })
        }
        if (spec.bigClock && !skipClock) BigClockOverlay(lay)

        val boxes = freeBoxes?.let { list ->
            // 一律按宫格落位：老版式（按比例拖出来的）在渲染这一层就对到格线上，
            // 换分辨率、换主题栏高都不会出现半格错位
            val m = com.example.carlauncher.ui.home.Grid.metrics(pageW, pageH, den.density)
            list.map {
                com.example.carlauncher.ui.home.Grid.quantize(
                    it, m, com.example.carlauncher.ui.home.PageLayouts.HOME
                )
            }
        }
        if (minimalNow && !revealed && boxes == null) return@BoxWithConstraints
        if (boxes != null) {
            // 自由版式：位置全由盒子决定，主题只提供"卡片长什么样"
            FreeCanvas(
                boxes = if (!skipClock && (!minimalNow || revealed)) boxes else boxes.filter {
                    if (it.key == com.example.carlauncher.ui.home.FreeLayouts.CLOCK) !skipClock
                    else !minimalNow || revealed
                },
                style = com.example.carlauncher.theme.LocalTheme.current.cardStyle,
                cardsCtx = cardsCtx,
                compact = compact,
                containerOutside = containerOutside,
                containerLabel = containerLabel,
                containerSlot = containerSlot,
                onBackToContainer = onBackToContainer,
                onStartNav = onStartNav,
                onOpenApps = onOpenApps,
                containerState = containerState,
                containerEnabling = containerEnabling,
                onEnableContainer = onEnableContainer,
                onOpenFullscreenNav = onOpenFullscreenNav,
                pageW = pageW,
                pageH = pageH
            )
        } else if (spec.cards.flow == CardsFlow.SIDE) {
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(
                        start = lay.pagePadH, top = lay.pagePadTop,
                        end = lay.pagePadH, bottom = lay.pagePadBottom
                    )
            ) {
                if (spec.pane.side == PaneSide.LEFT) {
                    PaneCell(
                        Modifier.weight(paneWeight).fillMaxHeight(), compact,
                        containerOutside, containerLabel, containerSlot,
                        onBackToContainer, onStartNav, onOpenApps,
                        containerState, containerEnabling, onEnableContainer, onOpenFullscreenNav
                    )
                    Spacer(Modifier.width(spec.pane.gap))
                    CardColumn(spec, Modifier.weight(1f).fillMaxHeight(), cardsCtx, lay)
                } else {
                    CardColumn(spec, Modifier.weight(1f).fillMaxHeight(), cardsCtx, lay)
                    Spacer(Modifier.width(spec.pane.gap))
                    PaneCell(
                        Modifier.weight(paneWeight).fillMaxHeight(), compact,
                        containerOutside, containerLabel, containerSlot,
                        onBackToContainer, onStartNav, onOpenApps,
                        containerState, containerEnabling, onEnableContainer, onOpenFullscreenNav
                    )
                }
            }
        } else {
            // 容器缩在中间一条（比亚迪那套：上面让给大时钟、下面让给矮卡）
            if (!containerOutside || spec.pane.reserveWhenOutside) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(
                            start = lay.pagePadH, top = spec.pane.topInset,
                            end = lay.pagePadH, bottom = spec.pane.bottomInset
                        )
                ) {
                    if (spec.pane.side == PaneSide.LEFT) {
                        PaneCell(
                            Modifier.weight(spec.pane.split).fillMaxHeight(), compact,
                            containerOutside, containerLabel, containerSlot,
                            onBackToContainer, onStartNav, onOpenApps,
                            containerState, containerEnabling, onEnableContainer, onOpenFullscreenNav
                        )
                        Spacer(Modifier.width(spec.pane.gap))
                        Spacer(Modifier.weight(1f))
                    } else {
                        Spacer(Modifier.weight(1f))
                        Spacer(Modifier.width(spec.pane.gap))
                        PaneCell(
                            Modifier.weight(spec.pane.split).fillMaxHeight(), compact,
                            containerOutside, containerLabel, containerSlot,
                            onBackToContainer, onStartNav, onOpenApps,
                            containerState, containerEnabling, onEnableContainer, onOpenFullscreenNav
                        )
                    }
                }
            }

            val bottomBar = LocalTheme.current.chrome.bottomHeight
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(
                        start = lay.pagePadH, end = lay.pagePadH,
                        bottom = bottomBar + spec.cards.bottomExtra
                    )
                    .height(spec.cards.rowHeight),
                horizontalArrangement = Arrangement.spacedBy(spec.cards.gap)
            ) {
                spec.cards.slots.forEach { slot ->
                    val paint = cardPainter(com.example.carlauncher.theme.LocalTheme.current.cardStyle, slot.card) ?: return@forEach
                    val w = if (slot.weight > 0f) slot.weight else 1f
                    paint(Modifier.weight(w).fillMaxHeight(), cardsCtx)
                }
            }
        }
    }
}

/**
 * 大时钟：桌面左上那块"没有卡片底"的时间。
 *
 * 字号跟着盒子高度走（0.55 倍高），所以拖大拖小都撑得住，不用为每一档另开字号。
 * 时间每秒刷、日期跨零点刷，和顶栏那两个是同一份实现。
 */
@Composable
private fun ClockCard(modifier: Modifier) {
    val clock = rememberClock()
    val day = rememberDayLabel()
    val t = LocalTokens.current
    // 竖排两行、按盒子高度分配字号：时间占大头，日期跟着走。
    // 不能像以前那样把两块都绝对定位到同一个角上 —— 它们会叠在一起。
    var region by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val ink = com.example.carlauncher.ui.components.wallpaperInk(region, t.textPrimary)
    val shade = if (ink.luminance() > .5f) Color(0x80000000) else Color(0x75FFFFFF)
    val shadow = androidx.compose.ui.graphics.Shadow(shade, androidx.compose.ui.geometry.Offset(0f, 1f), 5f)
    BoxWithConstraints(modifier) {
        val h = maxHeight.value
        Column(Modifier.onGloballyPositioned { node ->
            val rect = node.boundsInWindow()
            val screen = node.findRootCoordinates().size
            if (screen.width > 0 && screen.height > 0 && !rect.isEmpty) {
                region = androidx.compose.ui.geometry.Rect(rect.left / screen.width, rect.top / screen.height,
                    rect.right / screen.width, rect.bottom / screen.height)
            }
        }) {
            Text(
                text = clock,
                color = ink,
                fontSize = (h * 0.50f).coerceIn(20f, 96f).sp,
                style = androidx.compose.ui.text.TextStyle(letterSpacing = 1.sp, shadow = shadow),
                maxLines = 1
            )
            Text(
                text = day,
                color = ink.copy(alpha = .92f),
                style = androidx.compose.ui.text.TextStyle(shadow = shadow),
                fontSize = (h * 0.15f).coerceIn(11f, 22f).sp,
                maxLines = 1
            )
        }
    }
}

/**
 * 自由版式画布：每个盒子一块矩形，位置和大小都按比例算，和分辨率无关。
 *
 * 和 [HomeCanvas] 的分工：这个是"摆哪儿"，那个是"默认怎么摆"。卡片本身还是走
 * 同一套 `cardPainter`，所以换成自由版式以后外观不会跟着变差。
 */
@Composable
private fun BoxScope.FreeCanvas(
    boxes: List<com.example.carlauncher.ui.home.FreeBox>,
    style: String,
    cardsCtx: CardCtx,
    compact: Boolean,
    containerOutside: Boolean,
    containerLabel: String?,
    containerSlot: (@Composable (Modifier) -> Unit)?,
    onBackToContainer: () -> Unit,
    onStartNav: () -> Unit,
    onOpenApps: () -> Unit,
    containerState: ContainerProbe.UiState,
    containerEnabling: Boolean,
    onEnableContainer: () -> Unit,
    onOpenFullscreenNav: () -> Unit,
    pageW: Float,
    pageH: Float
) {
    val den = androidx.compose.ui.platform.LocalDensity.current
    // 滚动容器里的卡片宽度要按网格的步长取整（见 ScrollCardsCard），这里算一份度量传下去
    val gm = androidx.compose.runtime.remember(pageW, pageH, den) {
        com.example.carlauncher.ui.home.Grid.metrics(pageW, pageH, den.density)
    }
    boxes.forEach { b ->
        val x = with(den) { (b.x * pageW).toDp() }
        val y = with(den) { (b.y * pageH).toDp() }
        val w = with(den) { (b.w * pageW).toDp() }
        val h = with(den) { (b.h * pageH).toDp() }
        // 横向卡片行的滚动视口铺满整屏宽度：盒子坐标只决定静止时第一张卡的起始
        // 缩进；滚动时卡片可以从屏幕左边界滑出、末尾卡片可以顶到屏幕右边界。
        val bleed = b.isScroll && b.horizontal
        Box(
            Modifier
                .offset(x = if (bleed) 0.dp else x, y = y)
                .size(
                    width = if (bleed) with(den) { pageW.toDp() } else w,
                    height = h
                )
                .zIndex(1f)
                // 版式编辑层拖动某个盒子时，真实内容一起跟手。位移放在绘制层
                // 的 lambda 里读，拖动过程中不触发整页重组。
                .graphicsLayer {
                    if (!b.isPane &&
                        b.key == com.example.carlauncher.ui.home.LayoutDragVisual.key.value
                    ) {
                        translationX =
                            com.example.carlauncher.ui.home.LayoutDragVisual.dx.value * pageW
                        translationY =
                            com.example.carlauncher.ui.home.LayoutDragVisual.dy.value * pageH
                    }
                }
        ) {
            if (b.isPane) {
                PaneCell(
                    Modifier.fillMaxSize(), compact,
                    containerOutside, containerLabel, containerSlot,
                    onBackToContainer, onStartNav, onOpenApps,
                    containerState, containerEnabling, onEnableContainer, onOpenFullscreenNav
                )
            } else if (b.isScroll) {
                ScrollCardsCard(
                    modifier = Modifier.fillMaxSize(),
                    box = b,
                    style = style,
                    cardsCtx = cardsCtx,
                    compact = compact,
                    gm = gm,
                    page = com.example.carlauncher.ui.home.PageLayouts.HOME,
                    pageW = pageW,
                    pageH = pageH
                )
            } else if (b.key == com.example.carlauncher.ui.home.FreeLayouts.CLOCK) {
                ClockCard(Modifier.fillMaxSize())
            } else if (com.example.carlauncher.plugin.PluginProtocol.isPluginKey(b.key)) {
                PluginCard(Modifier.fillMaxSize(), b.key, compact)
            } else {
                val card = com.example.carlauncher.ui.home.FreeLayouts.cardOf(b.key)
                val paint = card?.let { cardPainter(style, it) }
                val boxCtx = if (b.key == com.example.carlauncher.ui.home.FreeLayouts.APP_CARD) {
                    cardsCtx.copy(appPackages = b.apps, appBox = b.key)
                } else cardsCtx
                paint?.invoke(Modifier.fillMaxSize(), boxCtx)
            }
        }
    }
}

/** 竖排卡片列：顺序、间距、权重都来自版式数据 */
@Composable
private fun CardColumn(spec: HomeLayoutSpec, modifier: Modifier, cardsCtx: CardCtx, lay: com.example.carlauncher.theme.LayoutTokens) {
    Column(modifier) {
        spec.cards.slots.forEachIndexed { i, slot ->
            if (i > 0) Spacer(Modifier.height(spec.cards.gap))
            val paint = cardPainter(com.example.carlauncher.theme.LocalTheme.current.cardStyle, slot.card) ?: return@forEachIndexed
            val w = if (slot.weight > 0f) slot.weight else rowWeight(slot.card, lay)
            paint(Modifier.weight(w).fillMaxWidth(), cardsCtx)
        }
    }
}

/** 容器那一格：外层已画时要么留空占位（山野），要么整块不画（比亚迪） */
@Composable
private fun PaneCell(
    modifier: Modifier,
    compact: Boolean,
    containerOutside: Boolean,
    containerLabel: String?,
    containerSlot: (@Composable (Modifier) -> Unit)?,
    onBack: () -> Unit,
    onStartNav: () -> Unit,
    onOpenApps: () -> Unit,
    containerState: ContainerProbe.UiState,
    containerEnabling: Boolean,
    onEnableContainer: () -> Unit,
    onOpenFullscreenNav: () -> Unit
) {
    if (containerOutside) {
        Box(modifier)
        return
    }
    val ctx = LocalContext.current
    Box(modifier) {
        val slot = containerSlot
        val label = containerLabel
        when {
            slot != null -> slot(Modifier.fillMaxSize())
            label == null && containerState != ContainerProbe.UiState.READY -> ContainerLockedCard(
                compact = compact,
                state = containerState,
                enabling = containerEnabling,
                onEnable = onEnableContainer,
                onOpenFullscreenNav = onOpenFullscreenNav
            )
            label == null -> NavEmptyCard(
                compact = compact,
                navLabel = remember { NavEngine.label(ctx) },
                onStartNav = onStartNav,
                onOpenApps = onOpenApps
            )
            else -> ContainerBackCard(compact = compact, label = label, onBack = onBack)
        }
    }
}

/** 左上角大时钟（比亚迪那套） */
@Composable
private fun BoxScope.BigClockOverlay(lay: com.example.carlauncher.theme.LayoutTokens) {
    val t = LocalTokens.current
    val clock = rememberClock()
    val dateText = remember(clock) {
        val d = java.time.LocalDate.now()
        val w = when (d.dayOfWeek.value) {
            1 -> "周一"; 2 -> "周二"; 3 -> "周三"; 4 -> "周四"
            5 -> "周五"; 6 -> "周六"; else -> "周日"
        }
        "%s %d月%d日".format(w, d.monthValue, d.dayOfMonth)
    }
    Column(
        Modifier
            .align(Alignment.TopStart)
            .padding(start = lay.pagePadH + 16.dp, top = 4.dp)
    ) {
        Text(
            text = clock,
            color = t.textPrimary,
            fontSize = themeType().display,
            fontWeight = FontWeight.Thin,
            letterSpacing = 2.sp,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = dateText,
            color = t.textPrimary.copy(alpha = 0.68f),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.6.sp,
            maxLines = 1
        )
    }
}

/** 深色磨砂矮卡：DiLink 那套卡面，一卡一件事 */
@Composable
private fun BydGlassCard(
    modifier: Modifier,
    onClick: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit
) {
    val src = remember { MutableInteractionSource() }
    val flash = rememberPressPulse(src)
    val f = flash.asState()
    // 自定义布局和小屏上的同一排卡片可能只有 58dp 高。
    BoxWithConstraints(modifier) {
        val padding = when {
            maxHeight < 72.dp -> PaddingValues(horizontal = 8.dp, vertical = 5.dp)
            maxHeight < 100.dp -> PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            else -> null
        }
        CardShell(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    val s = 1f - f.value * 0.012f
                    scaleX = s
                    scaleY = s
                }
                .clickable(interactionSource = src, indication = null, onClick = onClick),
            padding = padding
        ) {
            Box(Modifier.fillMaxSize(), content = content)
        }
    }
}

/** 卡里的圆键：中间那颗（播放）带一层浅底 */
@Composable
private fun BydKey(
    icon: androidx.compose.ui.graphics.painter.Painter,
    label: String,
    primary: Boolean = false,
    buttonSize: Dp = if (primary) 38.dp else 32.dp,
    iconSize: Dp = if (primary) 22.dp else 18.dp,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .size(buttonSize)
            .clip(CircleShape)
            .background(if (primary) Color(0x48FFFFFF) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            label,
            tint = Color(0xFFF2F5F9),
            modifier = Modifier.size(iconSize)
        )
    }
}

private fun bydMusicTitle(media: MediaState): String = when {
    media.available -> media.title.ifBlank { "未知曲目" }
    media.denied -> "收不到播放信息"
    else -> "没有在播放"
}

private fun bydMusicSubtitle(media: MediaState, appLabel: String? = null): String = when {
    media.available -> {
        val artist = media.artist.ifBlank { "未知歌手" }
        if (appLabel.isNullOrBlank()) artist else "$artist · $appLabel"
    }
    media.denied -> "点一下开启通知使用权"
    else -> "点一下打开播放"
}

@Composable
private fun BydMusicArt(media: MediaState, size: Dp) {
    // 和山野音乐页同一张黑胶：圆心封面 + 盘纹，播放时跟着转。
    // 封面右下角贴来源应用图标，和灵动岛胶囊上的角标一致。
    Box(Modifier.size(size)) {
        RecordDisc(
            art = media.art,
            playing = media.isPlaying,
            modifier = Modifier.fillMaxSize()
        )
        val badge = (size * 0.36f).coerceIn(14.dp, 34.dp)
        MediaSourceBadge(
            pkg = media.pkg,
            modifier = Modifier.align(Alignment.BottomEnd).offset(x = 1.5.dp, y = 1.5.dp),
            size = badge,
            corner = (badge * 0.3f).coerceIn(5.dp, 10.dp)
        )
    }
}

@Composable
private fun BydMusicProgress(media: MediaState, modifier: Modifier = Modifier) {
    if (media.durationMs <= 0) return
    val accent = LocalTokens.current.accent
    Box(
        modifier
            .height(2.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Color(0x22FFFFFF))
    ) {
        Box(
            Modifier
                .fillMaxWidth(media.progress.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(accent)
        )
    }
}

@Composable
private fun BydMusicControls(
    media: MediaState,
    compact: Boolean = false,
    large: Boolean = false
) {
    val ctx = LocalContext.current
    val play = if (media.isPlaying) glyphPainter(GlyphKind.PAUSE) else glyphPainter(GlyphKind.PLAY)
    if (compact) {
        BydKey(play, "播放", primary = true, buttonSize = 44.dp, iconSize = 17.dp) {
            MediaRepo.toggle(ctx)
        }
        return
    }
    val otherSize = if (large) 48.dp else 44.dp
    val otherIcon = if (large) 20.dp else 18.dp
    val primarySize = if (large) 52.dp else 48.dp
    val primaryIcon = if (large) 30.dp else 27.dp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (large) 6.dp else 4.dp)
    ) {
        BydKey(
            glyphPainter(GlyphKind.PREV), "上一首",
            buttonSize = otherSize, iconSize = otherIcon
        ) { MediaRepo.prev(ctx) }
        BydKey(
            play, if (media.isPlaying) "暂停" else "播放",
            primary = true,
            buttonSize = primarySize,
            iconSize = primaryIcon
        ) { MediaRepo.toggle(ctx) }
        BydKey(
            glyphPainter(GlyphKind.NEXT), "下一首",
            buttonSize = otherSize, iconSize = otherIcon
        ) { MediaRepo.next(ctx) }
    }
}

/** 小横卡让歌名独占第一行，避免大字号时三枚播放键把歌名挤成三四个字。 */
@Composable
private fun BydMusicTwoLines(media: MediaState, height: Dp) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
            BydMusicArt(media, (height * .57f).coerceIn(42.dp, 62.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(
                    text = bydMusicTitle(media),
                    color = Color(0xFFF2F5F9),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = bydMusicSubtitle(media),
                        color = Color(0xDEFFFFFF),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    BydMusicControls(media)
                }
            }
        }
        BydMusicProgress(media, Modifier.fillMaxWidth())
    }
}

@Composable
private fun BydMusicRow(media: MediaState, height: Dp, appLabel: String) {
    val cover = (height * 0.45f).coerceIn(38.dp, 64.dp)
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BydMusicArt(media, cover)
            Spacer(Modifier.width(7.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = bydMusicTitle(media),
                    color = Color(0xFFF2F5F9),
                    fontSize = if (height >= 120.dp) 15.sp else 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = bydMusicSubtitle(media, appLabel),
                    color = Color(0xCEFFFFFF),
                    fontSize = if (height >= 120.dp) 12.5.sp else 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BydMusicControls(media)
        }
        BydMusicProgress(media, Modifier.fillMaxWidth())
    }
}

@Composable
private fun BydMusicCompact(media: MediaState) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BydMusicArt(media, 36.dp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = bydMusicTitle(media),
                    color = Color(0xFFF2F5F9),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = bydMusicSubtitle(media),
                    color = Color(0x99FFFFFF),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BydMusicControls(media, compact = true)
        }
        BydMusicProgress(media, Modifier.fillMaxWidth())
    }
}

@Composable
private fun BydMusicWide(c: MusicPageCtx, width: Dp, height: Dp) {
    val media = c.media
    val pal = c.pal
    val grow = ((height.value - 180f) / 240f).coerceIn(0f, 1f)
    val showTopBar = height >= 420.dp
    val showTags = height >= 280.dp
    val showWave = height >= 330.dp
    val showControls = 0.65f + 0.35f * grow
    val usableH = if (showTopBar) height - 36.dp else height
    val cover = minOf(usableH * 0.55f, width * 0.38f, 280.dp)
    val title = if (media.available) media.title.ifBlank { "未知曲目" } else "没有正在播放的音乐"
    val artist = if (media.available) {
        val name = media.artist.ifBlank { "未知歌手" }
        if (!showTags) "$name · ${c.srcLabel}" else name
    } else {
        ""
    }
    Column(Modifier.fillMaxSize()) {
        if (showTopBar) {
            TurntableTopBar(c)
            Spacer(Modifier.height(2.dp))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BydMusicArt(media, cover)
            Spacer(Modifier.width(22.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = pal.text,
                    fontSize = if (height >= 220.dp) 24.sp else 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (height >= 260.dp) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = artist,
                    color = pal.sub,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (media.available && showTags) {
                    Spacer(Modifier.height(6.dp))
                    TurntableTags(media = media, srcLabel = c.srcLabel, pal = pal)
                }
                if (media.available) {
                    Spacer(Modifier.height(if (showWave) 8.dp else 6.dp))
                    if (showWave) {
                        TurntableWave(media = media, pal = pal)
                    } else {
                        TurntableProgressLine(media = media, pal = pal)
                    }
                    Spacer(Modifier.height(if (showWave) 8.dp else 6.dp))
                    TurntableControls(
                        media = media,
                        pal = pal,
                        onSwitchSource = c.onOpenSource,
                        onOpenApp = c.onOpenApp,
                        scale = showControls
                    )
                } else {
                    Spacer(Modifier.height(12.dp))
                    EmptyPlayer(denied = media.denied, compact = true, pal = pal)
                }
            }
        }
    }
}

@Composable
private fun BydMusicTile(modifier: Modifier, compact: Boolean, onOpenMusic: () -> Unit) {
    val ctx = LocalContext.current
    val media by MediaRepo.state.collectAsState()
    val appLabel = remember(media.pkg) {
        MusicEngine.labelOf(ctx, media.pkg) ?: MusicEngine.label(ctx)
    }
    BydGlassCard(
        modifier = modifier,
        onClick = {
            // 没有通知使用权时，点卡直接送到系统那一页去开
            if (media.denied) {
                com.example.carlauncher.util.NotifAccess.openSettings(ctx)
            } else {
                onOpenMusic()
            }
        }
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val w = maxWidth
            val h = maxHeight
            when {
                w >= 430.dp && h >= 180.dp -> BydMusicWide(
                    c = musicPageCtxFor(compact, onOpenMusic, bydCardPalette()),
                    width = w,
                    height = h
                )
                // 竖卡和山野音乐页共用同一套内容；adaptive 让顶栏 / 标签 /
                // 波形按高度逐步露出来，不在某个大尺寸处整块换掉。
                h >= 180.dp -> TurntableCard(
                    modifier = Modifier.fillMaxSize(),
                    c = musicPageCtxFor(compact, onOpenMusic, bydCardPalette()),
                    surface = false,
                    innerPadding = PaddingValues(0.dp),
                    adaptive = true
                )
                h < 54.dp || w < 180.dp -> Row(
                    Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(bydMusicTitle(media), color = Color(0xFFF2F5F9), fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 4.dp))
                    BydMusicControls(media, compact = true)
                }
                w < 260.dp -> BydMusicCompact(media)
                w < 350.dp && h >= 80.dp && media.available -> BydMusicTwoLines(media, h)
                else -> BydMusicRow(media, h, appLabel)
            }
        }
    }
}

/**
 * 比亚迪歌词卡：和山野音乐页共用同一个 [LyricPanel]。
 *
 * 不再做"左侧蓝条 + 当前一句 + 周围几句"的裁剪窗口；直接复用它那套完整内容：
 * 当前句居中放大、上下句渐隐、换句平滑滚动、可选译文、长句横向滚动和空状态入口。
 * 卡面仍是比亚迪的深色磨砂玻璃，上下只启用歌词区的渐隐遮罩，不额外铺歌词床。
 */
@Composable
private fun BydLyricsTile(
    modifier: Modifier,
    compact: Boolean,
    onOpenMusic: () -> Unit
) {
    val media by MediaRepo.state.collectAsState()
    val ctx = LocalContext.current
    BydGlassCard(
        modifier = modifier,
        onClick = {
            if (media.denied) {
                com.example.carlauncher.util.NotifAccess.openSettings(ctx)
            } else {
                onOpenMusic()
            }
        }
    ) {
        val pal = bydCardPalette()
        LyricPanel(
            media = media,
            compact = compact,
            pal = pal,
            modifier = Modifier.fillMaxSize(),
            // 透明歌词床只启用上下渐隐；底色已经是外层卡壳的深色磨砂。
            bed = Color.Transparent,
            onOpenApp = onOpenMusic,
            onRetry = { MediaRepo.retryLyric(ctx) }
        )
    }
}

@Composable
private fun BydQuickTile(modifier: Modifier, onStartNav: () -> Unit) {
    val ctx = LocalContext.current
    BydGlassCard(modifier = modifier, onClick = onStartNav) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val twoRows = maxHeight >= 180.dp
            val short = !twoRows && maxHeight < 78.dp
            val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            val iconsOnly = !twoRows && maxHeight < (40 + 18 * fontScale).dp
            val sixWide = maxWidth >= 380.dp
            val showSix = twoRows || sixWide
            val iconSize = when {
                twoRows -> 34.dp
                iconsOnly -> 28.dp
                short -> 26.dp
                sixWide -> 30.dp
                else -> 32.dp
            }
            val labelSize = when {
                twoRows -> 13.sp
                short || sixWide -> 12.sp
                else -> 13.sp
            }
            val primary = listOf(
                BydQuickAction(glyphPainter(GlyphKind.PARKING), "停车场") {
                    navTap(ctx) { NavEngine.search(ctx, "停车场") }
                },
                BydQuickAction(glyphPainter(GlyphKind.WASH), "洗车") {
                    navTap(ctx) { NavEngine.search(ctx, "洗车") }
                },
                BydQuickAction(glyphPainter(GlyphKind.FUEL), "加油站") {
                    navTap(ctx) { NavEngine.search(ctx, "加油站") }
                }
            )
            val actions = if (showSix) listOf(
                BydQuickAction(glyphPainter(GlyphKind.NAV_HOME), "回家") {
                    navTap(ctx) { NavEngine.goHome(ctx) }
                },
                BydQuickAction(glyphPainter(GlyphKind.COMPANY), "公司") {
                    navTap(ctx) { NavEngine.goCompany(ctx) }
                },
                BydQuickAction(glyphPainter(GlyphKind.FUEL), "加油站") {
                    navTap(ctx) { NavEngine.search(ctx, "加油站") }
                },
                BydQuickAction(glyphPainter(GlyphKind.SEARCH), "搜索") {
                    navTap(ctx) { NavEngine.open(ctx) }
                },
                BydQuickAction(glyphPainter(GlyphKind.PARKING), "停车场") {
                    navTap(ctx) { NavEngine.search(ctx, "停车场") }
                },
                BydQuickAction(glyphPainter(GlyphKind.WASH), "洗车") {
                    navTap(ctx) { NavEngine.search(ctx, "洗车") }
                }
            ) else primary

            if (twoRows) {
                Column(Modifier.fillMaxSize()) {
                    actions.chunked(3).forEach { row ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            row.forEach { action ->
                                BydQuickItem(
                                    icon = action.icon,
                                    label = action.label,
                                    iconSize = iconSize,
                                    labelSize = labelSize,
                                    modifier = Modifier.weight(1f),
                                    onClick = action.onClick
                                )
                            }
                        }
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    actions.forEach { action ->
                        BydQuickItem(
                            icon = action.icon,
                            label = action.label,
                            iconSize = iconSize,
                            labelSize = labelSize,
                            iconsOnly = iconsOnly,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = action.onClick
                        )
                    }
                }
            }
        }
    }
}

private data class BydQuickAction(
    val icon: androidx.compose.ui.graphics.painter.Painter,
    val label: String,
    val onClick: () -> Unit
)

@Composable
private fun BydQuickItem(
    icon: androidx.compose.ui.graphics.painter.Painter,
    label: String,
    iconSize: Dp = 32.dp,
    labelSize: TextUnit = 13.sp,
    iconsOnly: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 3.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, label, tint = Color(0xFFF2F5F9), modifier = Modifier.size(iconSize))
        if (!iconsOnly) {
            Spacer(Modifier.height(if (iconSize <= 26.dp) 3.dp else 6.dp))
            Text(label, color = Color(0xCCFFFFFF), fontSize = labelSize, maxLines = 1)
        }
    }
}

@Composable
private fun BydWeatherTile(modifier: Modifier) {
    val weather by WeatherRepo.state.collectAsState()
    val onWeatherClick = rememberWeatherCardClick()
    BydGlassCard(
        modifier = modifier,
        onClick = onWeatherClick
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // 两行高的矮卡只放"图标 + 温度 + 最高/最低"；四行以上多给一条
            // 细分隔线和风/湿度/空气/明天，才不浪费空间。
            val rich = maxHeight >= 180.dp
            val detailColumns = if (maxWidth >= 380.dp) 4 else 2
            val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            if (maxHeight < (54 * fontScale).dp || maxWidth < (66 + 112 * fontScale).dp) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center) {
                    Icon(iconOf(weather.code), contentDescription = weather.summary,
                        tint = if (weather.code in 0..1) Color(0xFFF5B942) else Color(0xCCFFFFFF),
                        modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(weather.tempC?.let { "$it°" } ?: "--", color = Color(0xFFF2F5F9),
                        fontSize = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    if (this@BoxWithConstraints.maxWidth >= 160.dp) {
                        Text(weather.summary, color = Color(0xCCFFFFFF), fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            } else if (rich) {
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center
                ) {
                    BydWeatherMainRow(weather, large = true)
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(Color.White.copy(alpha = 0.08f))
                    )
                    Spacer(Modifier.height(8.dp))
                    BydWeatherDetails(
                        weather,
                        columns = detailColumns
                    )
                }
            } else {
                Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    BydWeatherMainRow(weather, large = false)
                }
            }
        }
    }
}

@Composable
private fun BydWeatherMainRow(weather: WeatherState, large: Boolean) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = iconOf(weather.code),
            contentDescription = null,
            tint = if (weather.code == 0 || weather.code == 1) Color(0xFFF5B942)
            else Color(0xCCFFFFFF),
            modifier = Modifier.size(if (large) 46.dp else 32.dp)
        )
        Spacer(Modifier.width(if (large) 12.dp else 10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = weather.tempC?.toString() ?: "--",
                    color = Color(0xFFF2F5F9),
                    fontSize = if (large) 40.sp else 31.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    text = "°",
                    color = Color(0xFFF2F5F9),
                    fontSize = if (large) 17.sp else 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = if (large) 4.dp else 2.dp)
                )
            }
            Text(
                text = buildString {
                    append(weather.summary)
                    if (weather.hasData && (weather.place.isNotBlank() || weather.source == com.example.carlauncher.data.WeatherSource.RECENT)) {
                        append(" · ").append(weather.locationLabel)
                    }
                },
                color = Color(0x99FFFFFF),
                fontSize = if (large) 13.sp else 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "最高 ${weather.day0Max?.let { "$it°" } ?: "--"}",
                color = Color(0x99FFFFFF),
                fontSize = if (large) 13.sp else 12.sp,
                maxLines = 1
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "最低 ${weather.day0Min?.let { "$it°" } ?: "--"}",
                color = Color(0x99FFFFFF),
                fontSize = if (large) 13.sp else 12.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun BydWeatherDetails(weather: WeatherState, columns: Int) {
    val wind = listOfNotNull(
        weather.windDir.takeIf { it.isNotBlank() },
        weather.windScale.takeIf { it > 0 }?.let { "${it}级" }
    ).joinToString(" ").ifBlank { "—" }
    val humidity = weather.humidity?.let { "$it%" } ?: "—"
    val air = weather.aqiText.ifBlank { "—" }
    val tomorrow = if (weather.day1Max != null || weather.day1Min != null) {
        val hi = weather.day1Max?.let { "$it°" } ?: "--"
        val lo = weather.day1Min?.let { "$it°" } ?: "--"
        "$hi/$lo"
    } else {
        "—"
    }
    val items = listOf(
        "风" to wind,
        "湿度" to humidity,
        "空气" to air,
        "明天" to tomorrow
    )
    Column(Modifier.fillMaxWidth()) {
        items.chunked(columns.coerceAtLeast(1)).forEachIndexed { rowIndex, row ->
            if (rowIndex > 0) Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth()) {
                row.forEach { (label, value) ->
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = label,
                            color = Color(0x73FFFFFF),
                            fontSize = 10.5.sp,
                            maxLines = 1
                        )
                        Text(
                            text = value,
                            color = Color(0xD6FFFFFF),
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
