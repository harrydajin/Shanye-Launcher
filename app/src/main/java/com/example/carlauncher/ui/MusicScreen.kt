package com.example.carlauncher.ui

import androidx.compose.ui.res.painterResource
import com.example.carlauncher.R
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode

import androidx.compose.runtime.State
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.MusicOff
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.example.carlauncher.music.LyricAccess
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.data.LyricLine
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.data.MediaState
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.music.MusicApp
import com.example.carlauncher.music.MusicEngine
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.ui.anim.Motion
import com.example.carlauncher.ui.anim.PressableBox
import com.example.carlauncher.ui.components.GlyphKind
import com.example.carlauncher.ui.components.MediaRepoLifecycleWatch
import com.example.carlauncher.ui.components.MediaSourceBadge
import com.example.carlauncher.ui.components.glyphPainter
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.ThemePalette
import com.example.carlauncher.ui.components.RecordDisc
import com.example.carlauncher.theme.Tokens
import androidx.compose.ui.graphics.luminance
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.carlauncher.theme.themeShapes
import com.example.carlauncher.theme.BackdropKind
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.theme.MusicSkin
import com.example.carlauncher.theme.cardBrush
import com.example.carlauncher.theme.cardStroke
import com.example.carlauncher.theme.LocalNightFade
import com.example.carlauncher.theme.dayNight
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate

private val AccentGreen = Color(0xFF35D0A5)

/**
 * 这一页以前是"永远一块深色底"，白天在浅色桌面上就是一大片灰黑，
 * 跟旁边的白卡完全不是一套。改成跟着主题走：白天浅色卡片 + 深字，
 * 夜里保持原来的深色渐变 + 白字。
 *
 * 这几个取值都是"压在这一页底色上的前景色"，走 dayNight 那套换板进度，
 * 不再按"底色亮度过半没有"二选一 —— 底色是连续插值的，二选一会在跨过
 * 中点的那一帧整页翻面，跟旁边的卡片对不上。
 */
/** 标题级文字 */
private val Tokens.onStrong: Color
    @Composable get() = dayNight(textPrimary, Color(0xF2FFFFFF))

/** 正文/按钮文字 */
private val Tokens.onMid: Color
    @Composable get() = dayNight(textSecondary, Color(0xE6FFFFFF))

/** 次要说明文字 */
private val Tokens.onWeak: Color
    @Composable get() = dayNight(textTertiary, Color(0x99FFFFFF))

/** 弹层卡片底 */
private val Tokens.onSheet: Color
    @Composable get() = dayNight(surface, Color(0xF014171C))

/**
 * 这一页的定版色板。
 *
 * 取自 media-720 那张稿子：底色近黑、三团彩色雾（紫/青/品红）、
 * 主色是青绿 #2FD3C7，强调信息用 accent，其余一律压在灰阶里。
 * 白天有对应的一套浅色值，不是把深色反过来用 —— 浅底上用深青做强调，
 * 不然青绿压在浅灰上会发白、看不清。
 */
internal class Palette(
    val bg: Color,
    /** 页面底色渐变的下半段，跟随主题走 */
    val bg2: Color,
    val text: Color,
    val sub: Color,
    val dim: Color,
    val chip: Color,
    val chipLine: Color,
    val accent: Color,
    val accent2: Color,
    val accentInk: Color,
    val rail: Color,
    /** 歌词区的底床（原型 --lyrBed）：日间白 55%、夜间黑 52% */
    val lyrBed: Color,
    /** 这一份色板取到的换板进度（0=白天定版、1=夜间定版），留给还得分档的地方插值 */
    val night: Float
)

/**
 * 音乐页配色**全部从当前主题推出来**，不再自己写死一套青绿。
 *
 * 之前这一页是独立色板，配上"琥珀/暮紫"这类主题时，页面还是青绿 —
 * 一眼就看得出"这不是一套东西"。现在强调色直接取 t.accent，
 * 底色取 t.bg/t.bg2，雾光也是把 accent 往紫/品红方向偏出来的。
 *
 * `night` 是换板进度，色板里每一档都由日/夜两个定版值插值出来，
 * 而不是"底色过半了就换另一套" —— 后者在跨过中点那一帧整页翻面。
 */
internal fun paletteOf(t: com.example.carlauncher.theme.Tokens, night: Float): Palette {
    fun k(day: Color, dark: Color) =
        androidx.compose.ui.graphics.lerp(day, dark, night)
    val accent = t.accent
    return Palette(
        bg = t.bg,
        bg2 = t.bg2,
        text = k(t.textPrimary, Color(0xFFEAF0F6)),
        sub = k(t.textSecondary, Color(0xFF8B98A6)),
        dim = k(t.textTertiary, Color(0xFF5F6D7A)),
        chip = k(t.textPrimary.copy(alpha = 0.06f), Color(0x0DFFFFFF)),
        chipLine = k(t.textPrimary.copy(alpha = 0.12f), Color(0x1CFFFFFF)),
        accent = accent,
        accent2 = androidx.compose.ui.graphics.lerp(
            accent, Color.Black, 0.16f + 0.16f * night
        ),
        accentInk = ThemePalette.onAccent(accent),
        rail = k(t.textPrimary.copy(alpha = 0.15f), Color(0x24FFFFFF)),
        lyrBed = k(Color(0x8CFFFFFF), Color(0x85000000)),
        night = night
    )
}

/**
 * 音乐页：完整遥控器。
 *
 * 数据全部来自系统里正在播的那个会话（MediaRepo），不是写死的示例。
 * 没在播就老实说没在播，并告诉用户去哪儿开。
 */
@Composable
fun MusicScreen(
    onBackHome: () -> Unit,
    compact: Boolean = false,
    inSplit: Boolean = false,
    /** 打开用户指定的那个音乐应用本体（桌面只做遥控，点歌、搜歌都在它里面） */
    onOpenApp: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val media by MediaRepo.state.collectAsState()
    val nav by NavStateRepo.state.collectAsState()
    // U 盘：插着就有这一路音源，里面几首由 UsbStorage 扫出来
    val usbInfo by com.example.carlauncher.data.UsbStorage.state.collectAsState()
    val usbPlay by com.example.carlauncher.music.UsbPlayer.state.collectAsState()
    var listOpen by remember { mutableStateOf(false) }

    // 音源切换面板。列表在每次打开时重算 —— 用户可能刚装了新的播放器。
    // `--ez picker true` 直接把面板打开：调试和自动化截图用，不影响正常点击
    var pickerOpen by remember {
        mutableStateOf(
            (ctx as? android.app.Activity)?.intent?.getBooleanExtra("picker", false) == true
        )
    }
    var currentLabel by remember { mutableStateOf(MusicEngine.label(ctx)) }
    // 界面上写的音源要跟着"正在播的那个 App"走，不是跟着设置里绑定过的那一项：
    // 用户换了 QQ 音乐，绑定项可能还停在酷狗，标签就会一直写错。
    // 会话里拿不到包名（QQ 车机版有些版本不注册会话）时再退回绑定项。
    val liveLabel = remember(media.pkg) { MusicEngine.labelOf(ctx, media.pkg) }
    val srcLabel = liveLabel ?: currentLabel
    val musicApps = remember(pickerOpen) { if (pickerOpen) MusicEngine.installed(ctx) else emptyList() }
    val currentPkg = remember(pickerOpen, currentLabel) { Prefs.getMusicApp(ctx).orEmpty() }

    // 设置页改完这里要能跟上：每 1.5 秒读一次偏好，代价是一次内存读，
    // 比让用户"改完设置得重启桌面才生效"划算。
    var coverStyle by remember { mutableStateOf(Prefs.coverStyle(ctx)) }
    LaunchedEffect(Unit) {
        while (true) {
            coverStyle = Prefs.coverStyle(ctx)
            delay(1500)
        }
    }

    // 进度要跟着走，但不再各页各起一条循环：MediaRepo 里有一条共享的 1 秒轮询，
    // 谁在看数据就 watch 一下，离开页面或不可见时 unwatch。相邻页同时活着也只有一条线。
    MediaRepoLifecycleWatch()
    LaunchedEffect(Unit) {
        // 先把音乐应用列表在后台算一遍（装了什么、叫什么），列表进缓存；
        // 这样点「切换音源」时面板是立刻出来的，不会卡在主线程查包名。
        withContext(Dispatchers.IO) { runCatching { MusicEngine.installed(ctx) } }
    }

    // 拔盘 / 格式不支持这些一次性提示：弹一条就清掉，别一直挂着
    LaunchedEffect(usbPlay.error) {
        val msg = usbPlay.error ?: return@LaunchedEffect
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()
        com.example.carlauncher.music.UsbPlayer.clearError()
    }

    val t = LocalTokens.current
    val pal = paletteOf(t, LocalNightFade.current)

    // 音乐页皮肤也可以是注册表：主题只声明 musicSkin，页面按 id 查表拿绘制函数。
    // 唱盘版式按 1280 宽排的，窗口很窄（compact）时统一退回经典双列。
    val skinDef = MusicSkinDefs[LocalTheme.current.musicSkin]
        ?: MusicSkinDefs.getValue(MusicSkin.CLASSIC)
    val turntable = skinDef.transparentBackdrop && !compact
    // 唱盘版式下这一页不再自己铺底：让主题的实景底（天色 + 山）透上来，
    // 卡片才像"压在山景上的玻璃片"，而不是压在一层雾光渐变上。
    val skyLook = turntable && LocalTheme.current.backdrop.kind == BackdropKind.SKY

    // 音乐页不自铺底色：它和首页是同一张画布，壁纸原样透上来，
    // 卡片浮在上面。以前这里有一层雾光渐变，于是"音乐页"看起来像另一个应用。
    Box(modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // 皮肤只决定默认怎么摆；卡片本身跟首页是同一套注册表
            MusicGridPage(
                MusicPageCtx(
                    media = media,
                    pal = pal,
                    compact = compact,
                    srcLabel = srcLabel,
                    coverStyle = coverStyle,
                    usbInfo = usbInfo,
                    usbPlay = usbPlay,
                    ctx = ctx,
                    onOpenApp = onOpenApp,
                    onOpenSource = { pickerOpen = true },
                    onOpenList = { listOpen = true }
                ),
                LocalTheme.current.musicSkin
            )
        }

        // ---- 音源选择：整块盖在页面上，点空白处关掉 ----
        if (pickerOpen) {
            MusicPicker(
                apps = musicApps,
                currentPkg = if (usbPlay.active) com.example.carlauncher.music.UsbPlayer.PKG else currentPkg,
                usbCount = if (usbInfo.attached) usbInfo.trackCount else -1,
                usbScanning = usbInfo.scanning,
                compact = compact,
                onDismiss = { pickerOpen = false },
                onPick = { app ->
                    // 换到别的音源：U 盘那一路先收声，不然两路声音叠在一起
                    com.example.carlauncher.music.UsbPlayer.stop()
                    Prefs.setMusicApp(ctx, app.pkg)
                    currentLabel = app.label
                    pickerOpen = false
                    // 选完直接交给外面去开：启动方式（全屏 / 容器）由 MainActivity
                    // 统一决定，这里不再自己 startActivity，免得同一个 App 被拉两次。
                    onOpenApp()
                },
                onUsb = {
                    pickerOpen = false
                    scope.launch {
                        // 先掐掉外面那一路：以前从 QQ 音乐切到 U 盘，两边会一起响
                        MediaRepo.pauseOthers(ctx)
                        val list = com.example.carlauncher.data.UsbStorage.trackList(ctx)
                        // 接着上次听的那一首、那个位置放，不再每次从第一首开始
                        if (list.isNotEmpty()) com.example.carlauncher.music.UsbPlayer.resume(ctx, list)
                    }
                }
            )
        }

        // ---- U 盘播放列表：顺序 / 单曲 / 随机，点一首就切 ----
        if (listOpen) UsbListPanel(
            usbPlay = usbPlay,
            usbInfo = usbInfo,
            compact = compact,
            onDismiss = { listOpen = false },
            onPick = { l, i ->
                scope.launch {
                    MediaRepo.pauseOthers(ctx)
                    com.example.carlauncher.music.UsbPlayer.playList(ctx, l, i)
                }
                listOpen = false
            },
            onOrder = { o -> com.example.carlauncher.music.UsbPlayer.setOrder(ctx, o) },
            onStart = {
                scope.launch {
                    MediaRepo.pauseOthers(ctx)
                    val list = com.example.carlauncher.data.UsbStorage.trackList(ctx)
                    if (list.isNotEmpty()) com.example.carlauncher.music.UsbPlayer.resume(ctx, list)
                }
            }
        )
    }
}

/**
 * 音源选择面板。
 *
 * 车机上这一屏是横向的，所以用居中的一列大按钮而不是系统那种细列表：
 * 一行一个应用、整行可点、当前在用的打勾。
 */
@Composable
private fun MusicPicker(
    apps: List<MusicApp>,
    currentPkg: String,
    /** U 盘里能放几首；-1 表示没插 U 盘 */
    usbCount: Int,
    usbScanning: Boolean,
    compact: Boolean,
    onDismiss: () -> Unit,
    onPick: (MusicApp) -> Unit,
    onUsb: () -> Unit
) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    // 应用图标：面板打开时按包名取一次，别在每个重组里查 PackageManager
    val icons by androidx.compose.runtime.produceState<Map<String, android.graphics.Bitmap?>>(
        initialValue = emptyMap(),
        apps.map { it.pkg }
    ) {
        value = withContext(Dispatchers.IO) {
            apps.associate { app ->
                app.pkg to runCatching {
                    ctx.packageManager.getApplicationIcon(app.pkg).toBitmap(96, 96)
                }.getOrNull()
            }
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .clickable { /* 吃掉点击，别让它穿到遮罩上把面板关了 */ }
                .clip(RoundedCornerShape(themeShapes().cardCornerCompact))
                .background(t.onSheet)
                .padding(horizontal = 18.dp, vertical = 16.dp)
                .widthIn(max = 480.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "默认音乐软件",
                    color = t.onStrong,
                    fontSize = if (compact) 17.sp else 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                PressableBox(onClick = onDismiss) {
                    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            glyphPainter(GlyphKind.CLOSE), "关闭",
                            tint = t.onWeak,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            if (apps.isEmpty() && usbCount < 0) {
                Text(
                    "没有找到音乐应用",
                    color = t.onWeak,
                    fontSize = 14.sp
                )
            } else {
                // U 盘并进同一张列表：它和其它音源是一层的东西，
                // 不该另开一栏让人去"USB 音乐"里再找一次
                if (usbCount >= 0) {
                    val onUsb = currentPkg == com.example.carlauncher.music.UsbPlayer.PKG
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(themeShapes().chipCorner))
                            .background(
                                if (onUsb) AccentGreen.copy(alpha = 0.18f)
                                else dayNight(t.textPrimary.copy(alpha = 0.04f), Color(0x14FFFFFF))
                            )
                            .clickable(enabled = usbCount > 0) { onUsb() }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            glyphPainter(GlyphKind.USB), null,
                            tint = if (onUsb) AccentGreen else t.onMid,
                            modifier = Modifier.size(26.dp)
                        )
                        androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "U盘音乐",
                                color = if (onUsb) AccentGreen else t.onMid,
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                when {
                                    usbScanning -> "正在读取…"
                                    usbCount > 0 -> "$usbCount 首 · 直接放盘里的文件"
                                    else -> "盘里没找到能放的歌"
                                },
                                color = t.onWeak,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                        if (onUsb) {
                            Icon(
                                glyphPainter(GlyphKind.CHECK), "当前",
                                tint = AccentGreen,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                // 两列排：四个音源占两行就够，不用像纵向列表那样拉一长条
                apps.chunked(2).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { app ->
                            val on = app.pkg == currentPkg
                            Row(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(themeShapes().chipCorner))
                                    .background(
                                        if (on) AccentGreen.copy(alpha = 0.18f)
                                        else dayNight(t.textPrimary.copy(alpha = 0.04f), Color(0x14FFFFFF))
                                    )
                                    .clickable { onPick(app) }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val bmp = icons[app.pkg]
                                if (bmp != null) {
                                    androidx.compose.foundation.Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = app.label,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(34.dp)
                                    )
                                    androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
                                }
                                Text(
                                    app.label,
                                    color = if (on) AccentGreen else t.onMid,
                                    fontSize = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (on) {
                                    Icon(
                                        glyphPainter(GlyphKind.CHECK), "当前",
                                        tint = AccentGreen,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        // 奇数个时把最后一行补满，避免半格撑开
                        if (row.size == 1) {
                            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/**
 * U 盘播放列表。
 *
 * 别的音源都在自己 App 里管列表，只有 U 盘这路是桌面自己放的，
 * 所以"下一首是谁""现在是第几首""按什么顺序走"必须在这儿说清楚。
 */
@Composable
private fun UsbListPanel(
    usbPlay: com.example.carlauncher.music.UsbPlayState,
    usbInfo: com.example.carlauncher.data.UsbInfo,
    compact: Boolean,
    onDismiss: () -> Unit,
    onPick: (List<com.example.carlauncher.music.UsbTrack>, Int) -> Unit,
    onOrder: (Int) -> Unit,
    onStart: () -> Unit
) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    // 没在放 U 盘时曲库是空的，但盘还插着 —— 用户点"播放列表"是想挑一首听，
    // 不该只看到"盘里没找到能放的歌"。这里单独读一份盘上的列表当预览，
    // 点哪首就从哪首开始放（曲库现在有缓存，读一次就够）。
    var preview by remember(usbInfo.root, usbInfo.trackCount) {
        mutableStateOf<List<com.example.carlauncher.music.UsbTrack>>(emptyList())
    }
    LaunchedEffect(usbInfo.root, usbInfo.trackCount, usbPlay.playlist.size) {
        if (usbPlay.playlist.isEmpty() && usbInfo.attached && usbInfo.trackCount > 0) {
            preview = com.example.carlauncher.data.UsbStorage.trackList(ctx)
        }
    }
    val list = if (usbPlay.playlist.isNotEmpty()) usbPlay.playlist else preview

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .clickable { /* 吃掉点击 */ }
                .clip(RoundedCornerShape(themeShapes().cardCornerCompact))
                .background(t.onSheet)
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "播放列表",
                        color = t.onStrong,
                        fontSize = if (compact) 17.sp else 19.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = when {
                            !usbInfo.attached -> "没有插 U 盘"
                            usbInfo.scanning -> "正在读取…"
                            list.isEmpty() -> "盘里没找到能放的歌"
                            else -> "U盘音乐 · ${list.size} 首"
                        },
                        color = t.onWeak,
                        fontSize = 12.sp
                    )
                }
                PressableBox(onClick = onDismiss) {
                    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            glyphPainter(GlyphKind.CLOSE), "关闭",
                            tint = t.onWeak,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // 播放顺序：三档，当前那档点亮
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    com.example.carlauncher.music.UsbOrder.SEQUENTIAL to "顺序播放",
                    com.example.carlauncher.music.UsbOrder.SINGLE to "单曲循环",
                    com.example.carlauncher.music.UsbOrder.SHUFFLE to "随机播放"
                ).forEach { (o, name) ->
                    val on = usbPlay.order == o
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (on) AccentGreen.copy(alpha = 0.18f)
                                else dayNight(t.textPrimary.copy(alpha = 0.05f), Color(0x14FFFFFF))
                            )
                            .border(
                                1.dp,
                                if (on) AccentGreen.copy(alpha = 0.55f)
                                else dayNight(t.textPrimary.copy(alpha = 0.14f), Color(0x22FFFFFF)),
                                RoundedCornerShape(50)
                            )
                            .clickable { onOrder(o) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            name,
                            color = if (on) AccentGreen else t.onMid,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            if (list.isEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (usbInfo.attached) "盘里的 mp3 / flac / mp4 都会被读出来" else "插上 U 盘再回来",
                        color = t.onWeak,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (usbInfo.attached) {
                        PressableBox(onClick = {
                            com.example.carlauncher.data.UsbStorage.refreshAsync(ctx, force = true)
                        }) {
                            Text(
                                "重新读取",
                                color = AccentGreen,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    itemsIndexed(list) { i, tr ->
                        val on = i == usbPlay.index && usbPlay.active
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(themeShapes().chipCorner))
                                .background(
                                    if (on) AccentGreen.copy(alpha = 0.14f) else Color.Transparent
                                )
                                .clickable { onPick(list, i) }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                (i + 1).toString().padStart(2, '0'),
                                color = if (on) AccentGreen else t.onWeak,
                                fontSize = 12.sp,
                                modifier = Modifier.width(26.dp)
                            )
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        tr.title.ifBlank { tr.file.name },
                                        color = if (on) AccentGreen else t.onMid,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    // 格式小标：mp3 / flac / mp4 混在一张表里时不至于分不清
                                    if (tr.format.isNotBlank()) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            tr.format,
                                            color = t.onWeak,
                                            fontSize = 10.sp,
                                            letterSpacing = 0.4.sp,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(
                                                    dayNight(Color(0x0F000000), Color(0x1AFFFFFF))
                                                )
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                if (tr.artist.isNotBlank()) {
                                    Text(
                                        tr.artist,
                                        color = t.onWeak,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (on) {
                                Icon(
                                    if (usbPlay.playing) glyphPainter(GlyphKind.PAUSE) else glyphPainter(GlyphKind.PLAY),
                                    "正在播放",
                                    tint = AccentGreen,
                                    modifier = Modifier
                                        .padding(start = 6.dp)
                                        .size(16.dp)
                                )
                            }
                        }
                    }
                }
                if (!usbPlay.active) {
                    PressableBox(onClick = onStart) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(50))
                                .background(AccentGreen.copy(alpha = 0.18f))
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text("从第一首开始放", color = AccentGreen, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 方形封面。
 *
 * 源图不够大时（酷狗只给 150×150），槽位仍是 208：底下铺一张同一张图的模糊放大版当底，
 * 上面压一层渐变，再居中放 1:1 的清晰原图。占位不变、边缘是柔的、中间是锐的，
 * 不再出现"整张图被硬拉大所以糊"。QQ 音乐给几百像素的图就直接铺满，不需要这套。
 * 没有封面时画一个跟主题同族的渐变块 + 音符，不留突兀的白洞。
 */
/** 顶栏 / 底部用的小胶囊：深色是白 5% 底 + 白 11% 边，浅色是深 5% / 10% */
@Composable
private fun MusicChip(
    text: String,
    pal: Palette,
    icon: @Composable (Color) -> Unit = {},
    onClick: () -> Unit
) {
    PressableBox(onClick = onClick) {
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(pal.chip)
                .border(1.dp, pal.chipLine, RoundedCornerShape(50))
                .padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            icon(pal.sub)
            Spacer(Modifier.width(6.dp))
            Text(text, color = pal.text, fontSize = 14.sp, maxLines = 1)
        }
    }
}

/** 曲目下面那排小标签：accent 版是"这是谁给的"，灰版是补充信息 */
@Composable
private fun MusicTag(text: String, color: Color, pal: Palette, filled: Boolean) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (filled) color.copy(alpha = 0.12f) else pal.chip)
            .border(
                1.dp,
                if (filled) color.copy(alpha = 0.28f) else pal.chipLine,
                RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            color = if (filled) color else pal.sub,
            fontSize = 12.sp,
            maxLines = 1
        )
    }
}

/**
 * 封面。
 *
 * 三种样式，设置里能换：
 * - `vinyl` 唱片：黑胶盘 + 中间圆形封面，播放时匀速转（暂停停在原地）
 * - `photo` 纯图：封面铺满，源图太小就垫模糊底，不拉伸
 *
 * 有封面时三种都优先显示真图；没有封面才退回画出来的黑胶，
 * 否则"没图"这件事会被一张渐变糊住，看不出是真没图还是加载失败。
 */
@Composable
private fun CoverArt(
    media: MediaState,
    compact: Boolean,
    pal: Palette,
    side: Dp,
    sourceLabel: String,
    style: String = "vinyl"
) {
    // 唱片和方块是两种外框：
    // 方块需要一块深色底板衬着图；唱片本身就是圆的，再垫一块近黑的方底，
    // 盘面和底板颜色几乎一样，整块就糊成一团黑方块、看不出是张唱片了。
    // 所以唱片样式只给圆形落影，底直接透到页面。
    val disc = style != "photo"
    val shape: androidx.compose.ui.graphics.Shape =
        if (disc) CircleShape else RoundedCornerShape(themeShapes().cardCorner)

    Box(
        Modifier
            .size(side)
            .shadow(if (disc) 24.dp else 18.dp, shape)
            .then(
                if (disc) Modifier
                else Modifier
                    .clip(shape)
                    .background(Color(0xFF0B0E17))
                    .border(1.dp, Color(0x14FFFFFF), shape)
            ),
        contentAlignment = Alignment.Center
    ) {
        when (style) {
            "photo" -> PhotoCover(media.art, side)
            // 和首页音乐卡是同一个 RecordDisc：同一盘面、同一转速、同一个中心封面比例。
            // 以前这里另写了一套 VinylCover（整张图当盘面、只有 8 道细纹），
            // 两处看到的"唱片"根本不是一张东西。
            else -> RecordDisc(media.art, media.isPlaying, Modifier.fillMaxSize(0.96f))
        }

        // 左下角：这条音是谁给的。
        // 只在方块样式下贴角标 —— 唱片是内切圆，角标压在左下角会被圆边切掉半截，
        // 改为右下角贴应用图标（和灵动岛胶囊封面同一套）。
        if (!disc) Row(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                .clip(RoundedCornerShape(themeShapes().chipCorner))
                .background(Color(0xA6080C12))
                .padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (media.pkg.isNotBlank()) {
                MediaSourceBadge(media.pkg, size = 16.dp, corner = 5.dp)
                Spacer(Modifier.width(6.dp))
            } else {
                Box(
                    Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(pal.accent)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = sourceLabel,
                color = Color(0xFFEDF4F8),
                fontSize = 10.sp,
                letterSpacing = 1.sp,
                maxLines = 1
            )
        } else {
            MediaSourceBadge(
                pkg = media.pkg,
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp),
                size = if (side >= 180.dp) 30.dp else 22.dp,
                corner = if (side >= 180.dp) 9.dp else 7.dp
            )
        }
    }
}

/** 纯图：铺满；源图比槽位小就先垫一层模糊放大版，中间放清晰原图，不拉伸 */
@Composable
private fun PhotoCover(art: android.graphics.Bitmap?, side: Dp) {
    if (art == null) {
        RecordDisc(null, false, Modifier.fillMaxSize())
        return
    }
    val srcDp = with(LocalDensity.current) { art.width.toDp() }
    if (srcDp >= side - 1.dp) {
        Image(
            bitmap = art.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        val soft = remember(art) { blurSmall(art) }
        if (soft != null) {
            Image(
                bitmap = soft.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
                modifier = Modifier.fillMaxSize()
            )
        }
        Image(
            bitmap = art.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.None,
            modifier = Modifier.size(srcDp.coerceIn(96.dp, side - 16.dp))
        )
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(0x1FFFFFFF), Color(0x00FFFFFF), Color(0x14000000))
                )
            )
    )
}

/**
 * 把封面缩到 10×10 再跑五遍 3×3 均值，回来当模糊底用。
 *
 * 这台是 Android 10，Modifier.blur 要 API 31；100 个像素上做卷积代价可以忽略，
 * 按歌缓存一次就够。
 */
private fun blurSmall(src: android.graphics.Bitmap, side: Int = 10): android.graphics.Bitmap? {
    return try {
        val small = android.graphics.Bitmap.createScaledBitmap(src, side, side, true)
        val w = small.width
        val h = small.height
        var a = IntArray(w * h)
        var b = IntArray(w * h)
        small.getPixels(a, 0, w, 0, 0, w, h)
        repeat(5) {
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var sa = 0; var sr = 0; var sg = 0; var sb = 0; var n = 0
                    for (dy in -1..1) {
                        val yy = (y + dy).coerceIn(0, h - 1)
                        for (dx in -1..1) {
                            val xx = (x + dx).coerceIn(0, w - 1)
                            val c = a[yy * w + xx]
                            sa += (c ushr 24) and 0xFF
                            sr += (c shr 16) and 0xFF
                            sg += (c shr 8) and 0xFF
                            sb += c and 0xFF
                            n++
                        }
                    }
                    b[y * w + x] = ((sa / n) shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
                }
            }
            val t = a; a = b; b = t
        }
        val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        out.setPixels(a, 0, w, 0, 0, w, h)
        out
    } catch (e: Throwable) {
        null
    }
}

/**
 * 没有歌词时的右侧占位。
 *
 * 原先只有一行灰字，右边一整块（约 660×560）全空着，看起来像页面缺了一半。
 * 这里放一组"唱片同轴圆环 + 一条静态声波"，都和唱盘是同一个语言，
 * 安静但不空；文案拆成主副两行，第二行给一句明确的下一步。
 *
 * 声波用固定相位生成，不随播放跳动 —— 这块是"没有内容"的提示，
 * 让它动起来反而像在假装有歌词。
 */
@Composable
private fun LyricEmpty(
    pal: Palette,
    text: String,
    compact: Boolean,
    canOpenApp: Boolean = false,
    /** 覆盖默认那句副文案（U 盘用："U 盘里没有同名 .lrc…"） */
    hint: String? = null,
    onOpenApp: () -> Unit = {},
    onRetry: (() -> Unit)? = null
) {
    val ink = pal.sub
    val ctx = LocalContext.current
    var askOnline by remember { mutableStateOf(false) }
    val online = LyricAccess.enabled(ctx)
    if (askOnline) LyricPermissionDialog(
        onAllow = { LyricAccess.set(ctx, true); askOnline = false },
        onCancel = { askOnline = false }
    )
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(Modifier.size(if (compact) 56.dp else 74.dp)) {
            val c = center
            val r = size.minDimension / 2f
            drawCircle(ink.copy(alpha = 0.46f), radius = r - 0.7.dp.toPx(), style = Stroke(1.3.dp.toPx()))
            drawCircle(ink.copy(alpha = 0.30f), radius = r * 0.74f, style = Stroke(1.dp.toPx()))
            drawCircle(ink.copy(alpha = 0.24f), radius = r * 0.52f, style = Stroke(1.dp.toPx()))
            drawCircle(ink.copy(alpha = 0.40f), radius = 2.4.dp.toPx(), center = c)
        }
        Spacer(Modifier.height(18.dp))
        Text(text, color = ink, fontSize = 15.sp)
        Spacer(Modifier.height(6.dp))
        Text(
            hint ?: if (canOpenApp) "先打开音源 App，它的歌词才会被推过来"
            else "换一首，或者滑回首页看唱盘",
            color = ink.copy(alpha = 0.72f),
            fontSize = 12.sp
        )
        if (canOpenApp || onRetry != null) {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canOpenApp) {
                    EmptyAction(pal, "打开音源", filled = true) { onOpenApp() }
                    if (onRetry != null) Spacer(Modifier.width(10.dp))
                }
                if (onRetry != null) {
                    EmptyAction(pal, if (online) "联网重试" else "开启在线歌词", filled = !canOpenApp) {
                        if (LyricAccess.enabled(ctx)) onRetry() else askOnline = true
                    }
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        Canvas(
            Modifier
                .fillMaxWidth(if (compact) 0.42f else 0.50f)
                .height(26.dp)
        ) {
            val n = if (compact) 34 else 46
            val gap = size.width / (n * 1.9f)
            val bw = size.width / (n * 1.9f)
            for (i in 0 until n) {
                val k = kotlin.math.sin(i * 12.9898f) * 0.5f + 0.5f
                val h = size.height * (0.20f + 0.66f * k)
                val x = i * (bw + gap)
                drawRoundRect(
                    color = ink.copy(alpha = 0.46f),
                    topLeft = Offset(x, (size.height - h) / 2f),
                    size = Size(bw, h),
                    cornerRadius = CornerRadius(bw / 2f, bw / 2f)
                )
            }
        }
    }
}

/** "找不到词"下面那两颗小胶囊：打开音源 / 联网重试 */
@Composable
private fun EmptyAction(
    pal: Palette,
    text: String,
    filled: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(50)
    PressableBox(onClick = onClick) {
        Box(
            Modifier
                .clip(shape)
                .background(if (filled) pal.accent else androidx.compose.ui.graphics.Color.Transparent)
                .border(
                    1.dp,
                    pal.accent.copy(alpha = if (filled) 0.0f else 0.55f),
                    shape
                )
                .padding(horizontal = 16.dp, vertical = 7.dp)
        ) {
            Text(
                text,
                color = if (filled) androidx.compose.ui.graphics.Color.White
                else pal.sub,
                fontSize = 13.sp
            )
        }
    }
}

/**
 * 歌词窗口：真正的滚动列表，当前句在正中。
 *
 * 换句时平滑上移，不是整块跳格；用户自己能上下滑，下一句到来时再被拉回正中。
 * 上下用两条与底色同色的渐变做"渐隐"，代替 CSS 的 mask-image。
 */@Composable
internal fun LyricPanel(
    media: MediaState,
    compact: Boolean,
    pal: Palette,
    modifier: Modifier = Modifier,
    /** 歌词床色：给了就铺一层竖渐变，并在上下 14% 做渐隐（原型 .lyr 的 mask-image） */
    bed: Color? = null,
    /** "找不到词"时给的两个出口：打开音源（会话可能没后台跑）、联网重试 */
    onOpenApp: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null
) {
    val hasTranslation = media.lyricLines.any { !it.translation.isNullOrBlank() }
    val idx = media.lyricIndex
    val empty = if (media.available) "这首暂时没有歌词" else "打开音乐应用，这里就会跟着滚"
    // 歌词字号：设置里三档（小/中/大）。只缩放字体不动行高，
    // 字不会挤到相邻那一句上；1.5 秒轮询一次，改完设置回来立刻是新的。
    val lyricCtx = LocalContext.current
    var lyricScale by remember { mutableStateOf(Prefs.lyricScale(lyricCtx)) }
    LaunchedEffect(Unit) {
        while (true) {
            lyricScale = Prefs.lyricScale(lyricCtx)
            delay(1500)
        }
    }

    Box(
        modifier
            .then(
                if (bed == null) Modifier
                else Modifier
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        // 上下两端淡出：原型用 mask-image，这里用 DstIn 擦 alpha
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.14f to Color.Black,
                                0.86f to Color.Black,
                                1f to Color.Transparent
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    }
            )
    ) {
        if (bed != null) {
            // 歌词床（--lyrBed）：把字从壁纸上托起来一点，又不至于挡住山
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.20f to bed,
                            0.80f to bed,
                            1f to Color.Transparent
                        )
                    )
            )
        }
        if (!media.hasLyric) {
            // U 盘这一路没有"音源 App"可开：词只能来自同名 .lrc 或联网，
            // 所以按钮和文案要分两套，不能对着 U 盘说"先打开音源 App"。
            val isUsb = media.pkg == com.example.carlauncher.music.UsbPlayer.PKG
            LyricEmpty(
                pal = pal,
                text = if (isUsb && media.available) "这首歌没有歌词" else empty,
                compact = compact,
                // 有歌没词，十有八九是音源 App 被冻结了：词要它活着才推得过来。
                // 所以这里直接给"打开音源"，而不是让用户自己猜。
                canOpenApp = media.available && !isUsb && onOpenApp != null,
                hint = when {
                    media.available && !LyricAccess.enabled(lyricCtx) -> if (isUsb) "未找到同名 .lrc，在线歌词未开启" else "只使用播放器和本地歌词，在线歌词未开启"
                    isUsb -> "U 盘里没有同名 .lrc，联网也没匹配到"
                    else -> null
                },
                onOpenApp = onOpenApp ?: {},
                onRetry = onRetry.takeIf { media.available && media.title.isNotBlank() }
            )
        } else {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val lineH = when {
                    hasTranslation -> if (compact) 56.dp else 64.dp
                    compact -> 46.dp
                    else -> 52.dp
                }
                val viewportDp = maxHeight
                val listState = rememberLazyListState()
                // 第一次定位直接跳过去，之后换句才用动画 —— 否则进页面会从第一句
                // 一路滑到当前句，像被人拽了一把
                var located by remember { mutableStateOf(false) }
                LaunchedEffect(idx, hasTranslation) {
                    if (idx >= 0) {
                        if (located) listState.animateScrollToItem(idx)
                        else {
                            listState.scrollToItem(idx)
                            located = true
                        }
                    }
                }
                val pad = ((viewportDp - lineH) / 2).coerceAtLeast(0.dp)

                // 当前句唱到哪儿了：给卡拉 OK 逐字用。
                // 行时间戳只有起始时刻，所以拿下一行的起点当结尾；
                // 最后一行没有下一句，就用整曲时长兜底。
                val curLine = media.lyricLines.getOrNull(idx)
                val nextAt = media.lyricLines.getOrNull(idx + 1)?.at ?: media.durationMs

                // MediaRepo 的 positionMs 是 1 秒一刷，直接拿它算逐字进度就是"一秒跳一格"。
                // 这里用帧时钟把它补成连续值：每次收到新的 positionMs 就重新对锚，
                // 中间按真实流逝的毫秒自己往前推；暂停时停在锚点不动。
                val smoothPos = remember { mutableFloatStateOf(media.positionMs.toFloat()) }
                LaunchedEffect(media.positionMs, media.isPlaying) {
                    smoothPos.floatValue = media.positionMs.toFloat()
                    if (!media.isPlaying) return@LaunchedEffect
                    val anchor = media.positionMs
                    val t0 = System.nanoTime()
                    while (true) {
                        // 逐字歌词 30fps 足够（一个字要唱几十毫秒），挂在
                        // withFrameNanos 上是每帧重组整屏歌词，这台车机进音乐页
                        // 直接掉到 17fps。
                        kotlinx.coroutines.delay(33)
                        val now = System.nanoTime()
                        val p = anchor + (now - t0) / 1_000_000f
                        smoothPos.floatValue =
                            if (media.durationMs > 0) p.coerceAtMost(media.durationMs.toFloat()) else p
                    }
                }
                val fillNow: () -> Float = {
                    if (curLine == null || idx < 0) 0f
                    else {
                        val from = curLine.at.toFloat()
                        val to = if (nextAt > curLine.at + 400L) nextAt.toFloat() else from + 4000f
                        ((smoothPos.floatValue - from) / (to - from)).coerceIn(0f, 1f)
                    }
                }
                val zeroFill: () -> Float = { 0f }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = pad),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    itemsIndexed(media.lyricLines) { i, line ->
                        LyricRow(
                            line = line,
                            isCurrent = i == idx && idx >= 0,
                            distance = if (idx >= 0) kotlin.math.abs(i - idx) else 0,
                            compact = compact,
                            lineH = lineH,
                            hasTranslation = hasTranslation,
                            pal = pal,
                            scale = lyricScale,
                            fill = if (i == idx) fillNow else zeroFill
                        )
                    }
                }
            }
        }
    }
}

/**
 * 一行歌词：原文 + 可选译文，整体居中。
 *
 * 焦点用 0→1 的连续值驱动字号和颜色，换句时是"长出来"的，不是啪一下换样式；
 * 行高固定，字号变化不会把整块顶得抖。
 */
@Composable
private fun LyricRow(
    line: LyricLine,
    isCurrent: Boolean,
    distance: Int,
    compact: Boolean,
    lineH: Dp,
    hasTranslation: Boolean,
    pal: Palette,
    /** 字号倍数：设置里的歌词字号三档，1.0 是默认 */
    scale: Float = 1f,
    /** 当前句已唱比例 0~1；其余行恒为 0。用 lambda 传：帧更新时只在绘制阶段读，不触发重组 */
    fill: () -> Float = { 0f }
) {
    val focus by animateFloatAsState(
        targetValue = if (isCurrent) 1f else 0f,
        animationSpec = tween(260, easing = Motion.EaseLinearOut),
        label = "lyricFocus"
    )
    val targetSp = (if (isCurrent) {
        if (hasTranslation) if (compact) 21f else 24f else if (compact) 24f else 28f
    } else {
        if (compact) 15f else 17f
    }) * scale
    val sizeSp by animateFloatAsState(targetSp, tween(260), label = "lyricSize")
    // 离当前句越远越淡：不靠"盖一块底色"做渐隐，避免在彩色雾背景上留下一道暗带
    // 浅底上不能照搬深底那套透明度：0.16 的深灰压在浅粉上就是"没有字"，
    // 白天整体抬一档，远句仍然淡，但不至于读不出来
    // 深底这组值原先是 0.66/0.38/0.16，实机夜间截图里紧挨着的上下两句都快看不见了 ——
    // 歌词是拿来跟着唱的，不是纯装饰，抬到 0.82/0.54/0.26，远近层级还在，字能读
    val targetAlpha = when {
        isCurrent -> 1f
        distance <= 1 -> 0.82f
        // 远近两档在日/夜之间只是微微不同，按换板进度插值，别在半夜变白天时跳一下
        distance == 2 -> 0.58f - 0.04f * pal.night
        else -> 0.34f - 0.08f * pal.night
    }
    val rowAlpha by animateFloatAsState(targetAlpha, tween(260), label = "lyricAlpha")
    val tr = line.translation?.takeIf { it.isNotBlank() }
    // 量一遍这一行的自然宽度：给"要不要横向滚动"用，量一次就够，不进绘制循环
    val measurer = rememberTextMeasurer()

    Box(
        Modifier
            .height(lineH)
            .fillMaxWidth()
            .alpha(rowAlpha)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 超长句横向滚动：白字和绿色进度层塞进同一个"无限宽"容器一起平移，
            // 裁切线跟着容器走，两层不会各滚各的；短句仍是居中 + 省略号。
            val mainStyle = TextStyle(
                fontSize = sizeSp.sp,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                // 当前句那圈青色辉光，稿子里是 text-shadow，这里用文字阴影做
                shadow = if (isCurrent) {
                    androidx.compose.ui.graphics.Shadow(
                        color = pal.accent.copy(alpha = 0.45f),
                        blurRadius = 18f
                    )
                } else null
            )
            BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds()) {
                val availW = constraints.maxWidth.toFloat()
                val naturalW = remember(line.text, sizeSp, isCurrent) {
                    measurer.measure(line.text, mainStyle, softWrap = false, maxLines = 1)
                        .size.width.toFloat()
                }
                val overflow = (naturalW - availW).coerceAtLeast(0f)
                if (isCurrent && overflow > 0.5f) {
                    val scroll = marqueeScroll(overflow)
                    // 两端渐隐：滚到一半时左右两侧的字是"化开"的，不是被刀切断。
                    // 需要离屏合成，DstOut 只擦这一层的内容，不会把卡片背景啃掉。
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                val fade = 22.dp.toPx()
                                val frac = (fade / size.width).coerceIn(0f, 0.4f)
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        // DstOut 是"按源的 alpha 擦目的"：所以两端要给不透明色，
                                        // 中间给全透明，擦除量才从左到右是 1→0→1
                                        0f to Color.Black,
                                        frac to Color.Transparent,
                                        1f - frac to Color.Transparent,
                                        1f to Color.Black
                                    ),
                                    blendMode = BlendMode.DstOut
                                )
                            }
                            .clipToBounds()
                    ) {
                        Box(
                            Modifier
                                .wrapContentWidth(unbounded = true)
                                .graphicsLayer { translationX = -scroll.value }
                        ) {
                            Text(
                                text = line.text,
                                color = pal.text,
                                style = mainStyle,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Visible
                            )
                            Text(
                                text = line.text,
                                color = pal.accent,
                                style = mainStyle.copy(shadow = null),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Visible,
                                modifier = Modifier.drawWithContent {
                                    val f = fill()
                                    if (f > 0.004f) {
                                        clipRect(right = size.width * f) {
                                            this@drawWithContent.drawContent()
                                        }
                                    }
                                }
                            )
                        }
                    }
                } else {
                    // 必须 fillMaxWidth：父级 BoxWithConstraints 的子内容默认靠左上摆放，
                    // 这个 Box 若只跟文字一样宽，整句歌词就贴到左边去了（之前就是这样）。
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = line.text,
                            // 未聚焦行的底子色别再压到 55%：叠上 0.82 的行透明度，
                            // 净结果只剩两成多，等于又暗回去了
                            color = lerp(pal.sub.copy(alpha = 0.78f), pal.text, focus),
                            style = mainStyle,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        // 卡拉 OK：同字号的强调色盖在上面，按当句进度从左往右揭开。
                        // 两层必须用同一套排版参数 —— 尤其是 style 和 overflow。
                        // 早先这里给的是 Visible（允许溢出绘制），长句时绿层量出来比白层宽
                        // （白层被 Ellipsis 截到行宽），两层居中的起点也跟着偏，
                        // 裁切线又按绿层自己的宽度算，于是"绿字永远追不上白字"。
                        if (isCurrent) {
                            Text(
                                text = line.text,
                                color = pal.accent,
                                style = mainStyle.copy(shadow = null),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.drawWithContent {
                                    val f = fill()
                                    if (f > 0.004f) {
                                        clipRect(right = size.width * f) {
                                            this@drawWithContent.drawContent()
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
            if (tr != null) {
                Text(
                    text = tr,
                    // 原型 .lyr p.on small：当前句的译文换强调色、12.5px
                    color = if (isCurrent) pal.accent.copy(alpha = 0.9f)
                    else lerp(pal.sub.copy(alpha = 0.62f), pal.sub, focus),
                    fontSize = if (isCurrent) 12.5.sp else 12.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * 长句横向滚动的位移（px）。
 *
 * 节奏按"读一行字"的眼速走，不跟歌曲进度 —— 进度由绿色层自己按 fill() 扫。
 * 先停 0.7s 让人看清开头，再匀速走到末尾就停在那儿：这句剩下的时间本来就该
 * 停在结尾，不回头也不重播。换句时状态重建，又从 0 开始。
 * 短句根本不会调到这里，所以静止时依旧零帧、零动画对象。
 */
@Composable
private fun marqueeScroll(overflow: Float): State<Float> {
    val anim = remember(overflow) { Animatable(0f) }
    val speed = with(LocalDensity.current) { 46.dp.toPx() }
    val travel = ((overflow / speed) * 1000f).toInt().coerceIn(1200, 9000)
    LaunchedEffect(overflow) {
        anim.snapTo(0f)
        delay(700)
        anim.animateTo(overflow, tween(travel, easing = LinearEasing))
    }
    return anim.asState()
}

/**
 * 进度条：左边已播、右边总长，中间一条 6dp 的轨，指尖按哪跳哪、也能拖着走。
 *
 * 拖动过程中只动本地游标，松手才真正 seek —— 否则每一帧都发一次 binder，
 * 车机上会看到进度条自己在抖。
 */
@Composable
private fun ProgressRow(media: MediaState, ctx: android.content.Context, pal: Palette, compact: Boolean) {
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    val frac = dragFrac ?: media.progress
    val dur = media.durationMs

    fun seekTo(f: Float) {
        if (dur > 0) MediaRepo.seek(ctx, (f.coerceIn(0f, 1f) * dur).toLong())
    }

    fun text(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (dragFrac != null) text((frac * dur).toLong()) else media.elapsedText(),
            // 时间戳两个坑：12sp 在车机上就是一排小蚂蚁；数字用比例宽度，
            // 秒数一跳整行就跟着左右抖。这里放大一档 + 等宽数字（tnum）
            color = androidx.compose.ui.graphics.lerp(pal.sub, Color(0xD9FFFFFF), pal.night),
            fontSize = if (compact) 13.sp else 14.sp,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .weight(1f)
                .height(30.dp)
                .pointerInput(dur) {
                    detectTapGestures { o ->
                        val f = (o.x / size.width).coerceIn(0f, 1f)
                        dragFrac = f
                        seekTo(f)
                        dragFrac = null
                    }
                }
                .pointerInput(dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> dragFrac = (o.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = {
                            dragFrac?.let { seekTo(it) }
                            dragFrac = null
                        },
                        onDragCancel = { dragFrac = null }
                    ) { change, _ ->
                        dragFrac = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
                }
        ) {
            // 轨
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .align(Alignment.CenterStart)
                    .clip(RoundedCornerShape(8.dp))
                    .background(pal.rail)
            )
            // 已播：青绿渐变
            Box(
                Modifier
                    .fillMaxWidth(frac)
                    .height(6.dp)
                    .align(Alignment.CenterStart)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.horizontalGradient(listOf(pal.accent2, pal.accent)))
            )
            // 游标：白点 + 一圈青色晕
            Box(
                Modifier
                    .fillMaxWidth(frac)
                    .align(Alignment.CenterStart)
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(pal.accent.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(pal.text)
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = if (dur > 0) text(dur) else "0:00",
            color = androidx.compose.ui.graphics.lerp(pal.sub, Color(0xD9FFFFFF), pal.night),
            fontSize = if (compact) 13.sp else 14.sp,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

/** 播放控制：两侧 58dp 圆按钮，中间那颗 84dp 的实心青绿 */
@Composable
private fun ControlsRow(
    media: MediaState,
    ctx: android.content.Context,
    pal: Palette,
    compact: Boolean
) {
    val side = if (compact) 50.dp else 58.dp
    val main = if (compact) 70.dp else 84.dp

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PressableBox(onClick = { MediaRepo.prev(ctx) }) {
            Box(
                Modifier
                    .size(side)
                    .clip(CircleShape)
                    .background(pal.chip)
                    .border(1.dp, pal.chipLine, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    glyphPainter(GlyphKind.PREV), "上一首",
                    tint = pal.text,
                    modifier = Modifier.size(if (compact) 22.dp else 26.dp)
                )
            }
        }
        Spacer(Modifier.width(if (compact) 20.dp else 26.dp))
        PressableBox(onClick = { MediaRepo.toggle(ctx) }) {
            Box(
                Modifier
                    .size(main)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(pal.accent, pal.accent2))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (media.isPlaying) glyphPainter(GlyphKind.PAUSE) else glyphPainter(GlyphKind.PLAY),
                    if (media.isPlaying) "暂停" else "播放",
                    tint = pal.accentInk,
                    modifier = Modifier.size(if (compact) 28.dp else 34.dp)
                )
            }
        }
        Spacer(Modifier.width(if (compact) 20.dp else 26.dp))
        PressableBox(onClick = { MediaRepo.next(ctx) }) {
            Box(
                Modifier
                    .size(side)
                    .clip(CircleShape)
                    .background(pal.chip)
                    .border(1.dp, pal.chipLine, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    glyphPainter(GlyphKind.NEXT), "下一首",
                    tint = pal.text,
                    modifier = Modifier.size(if (compact) 22.dp else 26.dp)
                )
            }
        }
    }
}

/** 没在播放时：别拿假歌名糊弄，直接说清楚去哪儿放 */
@Composable
internal fun EmptyPlayer(denied: Boolean, compact: Boolean, pal: Palette) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            // 缺权限时整块可点：直接送到系统「通知使用权」页，列表里第一行
            // 就是山野桌面，拨一下开关就回来了。光写"去设置里打开"等于
            // 让人自己在车机菜单里翻。
            .then(
                if (denied) Modifier.clickable {
                    com.example.carlauncher.util.NotifAccess.openSettings(ctx)
                } else Modifier
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            glyphPainter(GlyphKind.MUSIC_OFF), null,
            tint = pal.dim,
            modifier = Modifier.size(if (compact) 26.dp else 30.dp)
        )
        Text(
            text = if (denied) "还没给通知使用权，读不到播放状态" else "没有正在播放的音乐",
            color = pal.sub,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        Text(
            text = if (denied) "点一下去开启「通知使用权」" else "在下面的常用应用里打开音乐 App",
            color = pal.dim,
            fontSize = 12.sp,
            textAlign = TextAlign.Center
        )
    }
}


/* =====================================================================
 * 唱盘版式（音乐皮肤 TURNTABLE）
 *
 * 原型 home-v3：左列一张半透明播放卡 —— 唱盘 + 外圈进度环 + 唱臂 +
 * 歌名/标签 + 波形进度 + 五颗控制键；右列歌词直接压在实景底上。
 * 唱盘复用首页音乐卡那一个 RecordDisc：用户要的"和卡片一样的唱片"。
 * ===================================================================== */

private fun fmtClock(ms: Long): String {
    val sec = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(sec / 60, sec % 60)
}

@Composable
private fun MusicTurntable(
    media: MediaState,
    pal: Palette,
    sourceLabel: String,
    usbInfo: com.example.carlauncher.data.UsbInfo,
    usbPlay: com.example.carlauncher.music.UsbPlayState,
    onSwitchSource: () -> Unit,
    onOpenApp: () -> Unit,
    onPlaylist: () -> Unit
) {
    val tok = LocalTokens.current
    val lctx = LocalContext.current
    val cardShape = RoundedCornerShape(themeShapes().cardCorner)

    Row(
        Modifier
            .fillMaxSize()
            .padding(start = 18.dp, end = 24.dp, top = 2.dp, bottom = 4.dp)
    ) {
        Column(
            Modifier
                .width(520.dp)
                .fillMaxHeight()
                .clip(cardShape)
                .background(tok.cardBrush(LocalTheme.current.backdrop))
                .cardStroke(cardShape, pal.chipLine)
                .padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // ---- 卡片顶栏：现在放哪儿在放 + 三个入口 ----
            // 「换音源 / 打开音源」原来压在下面那排控制键里，跟上一首/下一首
            // 混在一起：一个是"切歌"，一个是"换设备"，手感完全不同。
            // 挪到顶上之后，下面那排只剩真正属于"这一首歌"的三个键。
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PressableBox(onClick = onSwitchSource) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(pal.chip)
                            .border(1.dp, pal.chipLine, RoundedCornerShape(50))
                            .padding(start = 11.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (media.pkg.isNotBlank()) {
                            MediaSourceBadge(media.pkg, size = 18.dp, corner = 5.dp)
                            Spacer(Modifier.width(6.dp))
                        } else {
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (media.isPlaying) pal.accent else pal.dim)
                            )
                            Spacer(Modifier.width(7.dp))
                        }
                        Text(
                            text = sourceLabel,
                            color = pal.sub,
                            fontSize = 12.sp,
                            letterSpacing = 0.3.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(3.dp))
                        Icon(
                            glyphPainter(GlyphKind.CHEVRON_D), null,
                            tint = pal.dim, modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                // 播放列表：U 盘这路才有"看得见的列表"，
                // 其它音源都在自己 App 里管，这里不硬塞一个空面板
                if (usbPlay.playlist.isNotEmpty() || usbInfo.attached) {
                    TurntableKey(pal, size = 34.dp, onClick = onPlaylist) { tint ->
                        Icon(glyphPainter(GlyphKind.LIST_MUSIC), "播放列表", tint = tint, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                }
                TurntableKey(pal, size = 34.dp, onClick = onSwitchSource) { tint ->
                    Icon(glyphPainter(GlyphKind.SWAP), "切换音源", tint = tint, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(8.dp))
                TurntableKey(pal, size = 34.dp, onClick = onOpenApp) { tint ->
                    Icon(glyphPainter(GlyphKind.EXT_LINK), "打开音源", tint = tint, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                TurntableDeck(media = media, pal = pal, side = 256.dp)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (media.available) media.title.ifBlank { "未知曲目" } else "没有正在播放的音乐",
                color = pal.text,
                fontSize = 27.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (media.available) media.artist.ifBlank { "未知歌手" } else "",
                color = pal.sub,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (media.available) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MusicTag(sourceLabel, pal.accent, pal, filled = true)
                    // 格式跟着音源并排：一眼看出这首是 mp3 还是 mp4（MV 只出声不出画面）
                    if (media.format.isNotBlank()) {
                        Spacer(Modifier.width(7.dp))
                        MusicTag(media.format, pal.sub, pal, filled = false)
                    }
                    if (media.hasLyric) {
                        Spacer(Modifier.width(7.dp))
                        MusicTag("歌词同步", pal.sub, pal, filled = false)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (media.available) {
                TurntableWave(media = media, pal = pal)
                Spacer(Modifier.height(10.dp))
                TurntableControls(media = media, pal = pal, onSwitchSource = onSwitchSource, onOpenApp = onOpenApp)
            } else {
                EmptyPlayer(denied = media.denied, compact = true, pal = pal)
            }
        }

        Spacer(Modifier.width(20.dp))

        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(top = 6.dp, bottom = 6.dp)
        ) {
            LyricPanel(
                media = media,
                compact = false,
                pal = pal,
                modifier = Modifier.fillMaxSize(),
                bed = pal.lyrBed,
                onOpenApp = onOpenApp,
                onRetry = { MediaRepo.retryLyric(lctx) }
            )
        }
    }
}

/**
 * 唱盘：盘面（RecordDisc）+ 外圈进度环 + 进度端点 + 唱臂。
 *
 * 进度环只画"已经走过"的那一段，端点带一圈光晕；暂停时整环压淡 ——
 * 和原型 .playcard.paused .ring{opacity:.38} 是同一件事。
 */
@Composable
internal fun TurntableDeck(media: MediaState, pal: Palette, side: Dp) {
    // 环比盘大 12dp：原型 .ring 是 280 套 268 的盘，进度环落在盘外的留白里
    val ring = side + 12.dp
    Box(Modifier.size(ring), contentAlignment = Alignment.Center) {
        // 盘底下压一层影子：原型 .disc 是 0 16px 36px rgba(6,12,20,.28)
        Box(Modifier.size(side)) {
            RecordDisc(
                media.art,
                media.isPlaying,
                Modifier
                    .fillMaxSize()
                    .shadow(16.dp, CircleShape)
            )
            MediaSourceBadge(
                pkg = media.pkg,
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp),
                size = 32.dp,
                corner = 10.dp
            )
        }

        Canvas(Modifier.fillMaxSize()) {
            val stroke = 3.dp.toPx()
            val r = size.minDimension / 2f - stroke / 2f
            val tl = Offset(center.x - r, center.y - r)
            val sz = Size(r * 2f, r * 2f)
            // 未播的那一圈：压得很淡，只当"还有多少没放"的暗示
            drawArc(
                color = pal.rail.copy(alpha = 0.40f),
                startAngle = 0f, sweepAngle = 360f, useCenter = false,
                topLeft = tl, size = sz,
                style = Stroke(stroke)
            )
            val sweep = 360f * media.progress.coerceIn(0f, 1f)
            if (sweep > 0.6f) {
                // 暂停时整环压到 0.38 —— 原型 .playcard.paused .ring{opacity:.38}
                val a = if (media.isPlaying) 1f else 0.38f
                drawArc(
                    color = pal.accent.copy(alpha = a),
                    startAngle = -90f, sweepAngle = sweep, useCenter = false,
                    topLeft = tl, size = sz,
                    style = Stroke(stroke)
                )
                // 端点：8dp 实心 + 一圈光晕
                val rad = Math.toRadians((-90f + sweep).toDouble())
                val px = center.x + kotlin.math.cos(rad).toFloat() * r
                val py = center.y + kotlin.math.sin(rad).toFloat() * r
                drawCircle(pal.accent.copy(alpha = 0.18f * a), 9.dp.toPx(), Offset(px, py))
                drawCircle(pal.accent.copy(alpha = a), 4.dp.toPx(), Offset(px, py))
            }
        }

        // 唱臂：支点底座 + 配重 + 臂杆 + 唱头 + 唱针，外加一支落臂架。
        //
        // 角度是按几何算的，不是照原型抄的：支点在 (0.905W, 0.115H)，臂长 0.33·短边，
        // 针尖落在支点下方约 109dp 处。
        //   · 播放 15° → 针尖离盘心约 96dp，压在黑胶最外圈音轨（真唱片起播位）；
        //   · 走到 24° → 针尖离盘心约 64dp，靠近标签外圈（一张唱片放完的位置）；
        //   · 暂停 -34° → 针尖离盘心约 170dp，整根臂连着唱头一起停在盘外的落臂架上。
        // v305：以前播放固定 15°，唱针"压在盘上但从不走"。真唱片是针随播放从外圈
        // 一圈圈走到内圈，所以 v305 按进度在 15°~24° 之间插值。
        // 但一整首歌下来这点位移只有 9°，720p 屏上几乎看不出来，代价是这块 Canvas
        // 每帧都要跟着 progress 重画。现在默认"落针后就停在外圈"，要那点走针手感
        // 再去设置里打开「唱臂跟随进度」。
        val ctx = LocalContext.current
        var armFollow by remember { mutableStateOf(Prefs.armFollow(ctx)) }
        LaunchedEffect(Unit) {
            while (true) {
                armFollow = Prefs.armFollow(ctx)
                delay(1500)
            }
        }
        val playDeg = if (armFollow) 15f + 9f * media.progress.coerceIn(0f, 1f) else 15f
        val armDeg by animateFloatAsState(
            targetValue = if (media.isPlaying) playDeg else -34f,
            animationSpec = androidx.compose.animation.core.spring(
                dampingRatio = 0.62f,
                stiffness = 240f,
                visibilityThreshold = 0.02f
            ),
            label = "tonearm"
        )
        Canvas(Modifier.fillMaxSize()) {
            val pivot = Offset(size.width * 0.905f, size.height * 0.115f)
            val len = size.minDimension * 0.33f

            // 落臂架：停在盘外时臂头正好搁在这上面。
            // 只在臂快停稳时显出来 —— 播放中它悬在盘外的半空中，一块孤零零的
            // 灰片看着像脏点；跟着停臂角度渐入，反而像"抬臂时顺手放上去"。
            run {
                val a = ((-armDeg - 8f) / 22f).coerceIn(0f, 1f)
                if (a > 0.01f) {
                    val rad2 = Math.toRadians(-34.0)
                    val rx = pivot.x + (-kotlin.math.sin(rad2)).toFloat() * (len + 14.dp.toPx())
                    val ry = pivot.y + kotlin.math.cos(rad2).toFloat() * (len + 14.dp.toPx())
                    drawRoundRect(
                        color = Color(0x66808D9C).copy(alpha = 0.40f * a),
                        topLeft = Offset(rx - 6.dp.toPx(), ry - 1.dp.toPx()),
                        size = Size(12.dp.toPx(), 4.dp.toPx()),
                        cornerRadius = CornerRadius(2.dp.toPx())
                    )
                    drawRoundRect(
                        color = Color(0x33808D9C).copy(alpha = 0.20f * a),
                        topLeft = Offset(rx - 1.5.dp.toPx(), ry + 2.dp.toPx()),
                        size = Size(3.dp.toPx(), 5.dp.toPx()),
                        cornerRadius = CornerRadius(1.5.dp.toPx())
                    )
                }
            }

            // 支点：一圈金属壳 + 中心孔
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0xFFF4F8FC), Color(0xFFB9C4D1), Color(0xFF8592A0)),
                    center = Offset(pivot.x - 3.dp.toPx(), pivot.y - 3.dp.toPx()),
                    radius = 10.dp.toPx()
                ),
                radius = 9.dp.toPx(), center = pivot
            )
            drawCircle(Color(0x55FFFFFF), 9.dp.toPx(), pivot, style = Stroke(1.dp.toPx()))
            drawCircle(Color(0xFF5E6A78), 2.5.dp.toPx(), pivot)
            rotate(degrees = armDeg, pivot = pivot) {
                val w = 5.5.dp.toPx()
                // 配重：支点后方那截短粗的金属，臂摆动时它跟着反向甩
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color(0xFF6F7C8A), Color(0xFFB7C2CE), Color(0xFF6F7C8A))
                    ),
                    topLeft = Offset(pivot.x - 5.dp.toPx(), pivot.y - 20.dp.toPx()),
                    size = Size(10.dp.toPx(), 13.dp.toPx()),
                    cornerRadius = CornerRadius(3.dp.toPx())
                )
                // 臂杆：四段渐变做出圆柱感
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color(0xFF8E9BA9), Color(0xFFE9F0F7),
                            Color(0xFFBEC9D5), Color(0xFF8A97A5)
                        )
                    ),
                    topLeft = Offset(pivot.x - w / 2f, pivot.y - 2.dp.toPx()),
                    size = Size(w, len),
                    cornerRadius = CornerRadius(w / 2f)
                )
                // 唱头壳：比杆宽一圈，下端收一点，看着像压在片上
                drawRoundRect(
                    brush = Brush.linearGradient(
                        listOf(Color(0xFFF0F5FA), Color(0xFFA2AEBC))
                    ),
                    topLeft = Offset(pivot.x - 7.dp.toPx(), pivot.y + len - 6.dp.toPx()),
                    size = Size(14.dp.toPx(), 19.dp.toPx()),
                    cornerRadius = CornerRadius(3.5.dp.toPx())
                )
                // 唱头前沿那道暗缝，分开"壳"和"针尖"，不然整块白豆腐
                drawRoundRect(
                    color = Color(0x33303A46),
                    topLeft = Offset(pivot.x - 6.dp.toPx(), pivot.y + len + 9.dp.toPx()),
                    size = Size(12.dp.toPx(), 1.2.dp.toPx()),
                    cornerRadius = CornerRadius(0.6.dp.toPx())
                )
                // 唱针：唱头下方一根细针
                drawRoundRect(
                    color = Color(0xFF4A5462),
                    topLeft = Offset(pivot.x - 0.8.dp.toPx(), pivot.y + len + 10.5.dp.toPx()),
                    size = Size(1.6.dp.toPx(), 8.dp.toPx()),
                    cornerRadius = CornerRadius(0.8.dp.toPx())
                )
                // 落针时针尖压出来的那一点：有了它，唱头才像"落在"片上而不是浮在片上
                if (media.isPlaying) {
                    val tip = Offset(pivot.x, pivot.y + len + 18.dp.toPx())
                    drawCircle(Color(0x33000000), 3.2.dp.toPx(), tip)
                    drawCircle(Color(0xCC1E252E), 1.2.dp.toPx(), tip)
                }
            }
        }
    }
}

/** 波形进度：52 根竖条，已播部分用 accent，播放时高度缓慢起伏；可点可拖 */
@Composable
internal fun TurntableWave(media: MediaState, pal: Palette) {
    val ctx = LocalContext.current
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    val shown = (dragFrac ?: media.progress).coerceIn(0f, 1f)
    val dur = media.durationMs
    var phase by remember { mutableFloatStateOf(0f) }

    // 52 根条的"基础高度"和"相位偏移"只跟序号有关，是常量。以前每帧在 draw 里
    // 重算 52 次 sin，纯浪费；这里一次算好，draw 里只做一次乘加。
    val bars = 52
    val baseH = remember {
        FloatArray(bars) { i -> 0.16f + 0.76f * kotlin.math.abs(kotlin.math.sin(i * 1.73f)) }
    }
    val phaseOff = remember { FloatArray(bars) { i -> i * 0.52f } }

    LaunchedEffect(media.isPlaying) {
        if (!media.isPlaying) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            // 整屏换板期间波形先停在当前相位，不同时跑两套每帧动画。
            if (com.example.carlauncher.ui.anim.UiTransition.isActive) continue
            phase = (phase + 0.17f) % 628f
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(26.dp)
                .pointerInput(dur) {
                    detectTapGestures { o ->
                        val f = (o.x / size.width).coerceIn(0f, 1f)
                        dragFrac = f
                        if (dur > 0) MediaRepo.seek(ctx, (f * dur).toLong())
                        dragFrac = null
                    }
                }
                .pointerInput(dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> dragFrac = (o.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = {
                            dragFrac?.let { f -> if (dur > 0) MediaRepo.seek(ctx, (f * dur).toLong()) }
                            dragFrac = null
                        },
                        onDragCancel = { dragFrac = null }
                    ) { change, _ ->
                        dragFrac = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
                }
        ) {
            // 这条波形每帧都在动（phase 由帧时钟推进），是音乐页唯一持续失效的绘制点。
            // 给它单独一层：重绘只发生在这条 26dp 高的带子里，不再牵动整块播放卡片。
            Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                // 上下各留 4dp：游标圆点要露在条的顶上，不能被画布裁掉半颗
                val pad = 4.dp.toPx()
                val lane = size.height - pad * 2f
                val gap = 4.dp.toPx()
                val bw = ((size.width - gap * (bars - 1)) / bars).coerceAtLeast(1.2f)
                val cr = CornerRadius(1.5.dp.toPx())
                // 未播条：rail 本身是 14% 白，再乘 0.6 —— 直接 copy(alpha=0.55f)
                // 等于"白 55%"，比已播的还抢眼，这是上一版的错
                // 原型日间 rgba(16,20,24,.18) / 夜间 rgba(255,255,255,.22)，
                // rail 本身是 15% 左右，乘 1.5 正好落在 22% 附近
                val off = pal.rail.copy(alpha = (pal.rail.alpha * 1.5f).coerceAtMost(0.26f))
                for (i in 0 until bars) {
                    // 播放时整排按 0.42~1 起伏（原型 @keyframes wv 也是 scaleY）
                    val live =
                        if (media.isPlaying) 0.71f + 0.29f * kotlin.math.sin(phase + phaseOff[i])
                        else 1f
                    val hh = (lane * baseH[i] * live).coerceIn(2f, lane)
                    val on = (i + 0.5f) / bars <= shown
                    drawRoundRect(
                        color = if (on) pal.accent else off,
                        topLeft = Offset(i * (bw + gap), (size.height - hh) / 2f),
                        size = Size(bw, hh),
                        cornerRadius = cr
                    )
                }
                // 游标：2dp 竖线 + 顶端一颗圆点（原型 .knob）
                val x = (size.width * shown).coerceIn(1f, size.width - 1f)
                drawRoundRect(
                    color = pal.accent,
                    topLeft = Offset(x - 1.dp.toPx(), pad),
                    size = Size(2.dp.toPx(), lane),
                    cornerRadius = CornerRadius(1.dp.toPx())
                )
                drawCircle(pal.accent.copy(alpha = 0.18f), 7.dp.toPx(), Offset(x, pad))
                drawCircle(pal.accent, 4.dp.toPx(), Offset(x, pad))
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = if (dragFrac != null) fmtClock((shown * dur).toLong()) else media.elapsedText(),
                color = pal.dim,
                fontSize = 11.sp
            )
            Text(
                text = if (dur > 0) fmtClock(dur) else "0:00",
                color = pal.dim,
                fontSize = 11.sp
            )
        }
    }
}

/** 三颗控制键：上一首 / 播放暂停 / 下一首。换音源那类入口已经在卡片顶上了 */
@Composable
internal fun TurntableControls(
    media: MediaState,
    pal: Palette,
    @Suppress("UNUSED_PARAMETER") onSwitchSource: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenApp: () -> Unit = {},
    /** 紧凑自适应卡片里控制键跟着高度缩；山野音乐页固定 1f。 */
    scale: Float = 1f
) {
    val ctx = LocalContext.current
    val s = scale.coerceIn(0.55f, 1.15f)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TurntableKey(pal, size = 42.dp * s, onClick = { MediaRepo.prev(ctx) }) { tint ->
            Icon(
                glyphPainter(GlyphKind.PREV), "上一首",
                tint = tint, modifier = Modifier.size(20.dp * s)
            )
        }
        Spacer(Modifier.width(26.dp * s))
        PressableBox(onClick = { MediaRepo.toggle(ctx) }) {
            Box(
                Modifier
                    .size(60.dp * s)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(pal.accent, pal.accent2))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (media.isPlaying) glyphPainter(GlyphKind.PAUSE) else glyphPainter(GlyphKind.PLAY),
                    if (media.isPlaying) "暂停" else "播放",
                    tint = pal.accentInk,
                    modifier = Modifier.size(28.dp * s)
                )
            }
        }
        Spacer(Modifier.width(26.dp * s))
        TurntableKey(pal, size = 42.dp * s, onClick = { MediaRepo.next(ctx) }) { tint ->
            Icon(
                glyphPainter(GlyphKind.NEXT), "下一首",
                tint = tint, modifier = Modifier.size(20.dp * s)
            )
        }
    }
}

@Composable
private fun TurntableKey(
    pal: Palette,
    size: Dp = 38.dp,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    PressableBox(onClick = onClick) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(pal.chip)
                .border(1.dp, pal.chipLine, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            icon(pal.sub)
        }
    }
}

/* ==================== 音乐页皮肤注册表 ==================== */

/**
 * 皮肤绘制需要的东西：媒体状态、配色、回调都打包进来。
 *
 * 这样每个皮肤的绘制函数签名只有 `(ctx)` 一个参数，加一套皮肤不用改页面。
 * 回调用的是 lambda 而不是页面里的 var，皮肤自己不碰页面状态（pickerOpen 之类）。
 */
internal class MusicPageCtx(
    val media: MediaState,
    val pal: Palette,
    val compact: Boolean,
    val srcLabel: String,
    val coverStyle: String,
    val usbInfo: com.example.carlauncher.data.UsbInfo,
    val usbPlay: com.example.carlauncher.music.UsbPlayState,
    val ctx: android.content.Context,
    val onOpenApp: () -> Unit,
    val onOpenSource: () -> Unit,
    val onOpenList: () -> Unit,
)

/**
 * 一套皮肤 = id + 一个标志 + 一个绘制函数。
 *
 * [transparentBackdrop]：true 表示这一页不铺自己的底，让主题实景透上来（唱盘那套）。
 * 加新皮肤：写好绘制函数，在 [MusicSkinDefs] 里加一条即可，页面一行不用动。
 */
private class MusicSkinDef(
    val id: MusicSkin,
    val transparentBackdrop: Boolean,
    val paint: @Composable BoxScope.(MusicPageCtx) -> Unit,
)

private val MusicSkinDefs: Map<MusicSkin, MusicSkinDef> = mapOf(
    MusicSkin.CLASSIC to MusicSkinDef(MusicSkin.CLASSIC, transparentBackdrop = false) { c ->
        MusicGridPage(c, MusicSkin.CLASSIC)
    },
    MusicSkin.TURNTABLE to MusicSkinDef(MusicSkin.TURNTABLE, transparentBackdrop = true) { c ->
        MusicGridPage(c, MusicSkin.TURNTABLE)
    }
)

/** 经典双列：左封面 + 右歌词，底部进度与播放控制 */
@Composable
private fun BoxScope.ClassicMusicPage(c: MusicPageCtx) {
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(
                        start = if (c.compact) 24.dp else 30.dp,
                        end = if (c.compact) 24.dp else 30.dp,
                        top = if (c.compact) 18.dp else 26.dp,
                        bottom = if (c.compact) 140.dp else 166.dp
                    )
            ) {
                Column(
                    Modifier
                        .width(if (c.compact) 250.dp else 276.dp)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        CoverArt(
                            media = c.media,
                            compact = c.compact,
                            pal = c.pal,
                            side = if (c.compact) 228.dp else 248.dp,
                            sourceLabel = c.srcLabel,
                            style = c.coverStyle
                        )
                    }
                    Spacer(Modifier.height(if (c.compact) 10.dp else 12.dp))
                    Text(
                        text = if (c.media.available) c.media.title.ifBlank { "未知曲目" } else "没有正在播放的音乐",
                        color = c.pal.text,
                        fontSize = if (c.compact) 22.sp else 26.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.4.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (c.media.available) c.media.artist.ifBlank { "未知歌手" } else "",
                        color = c.pal.sub,
                        fontSize = if (c.compact) 14.sp else 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (c.media.available) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MusicTag(c.srcLabel, c.pal.accent, c.pal, filled = true)
                            if (c.media.hasLyric) {
                                Spacer(Modifier.width(7.dp))
                                MusicTag(
                                    if (c.media.lyricLines.any { !it.translation.isNullOrBlank() }) "歌词 · 双语" else "歌词同步",
                                    c.pal.sub, c.pal, filled = false
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.width(if (c.compact) 26.dp else 36.dp))

                Column(Modifier.weight(1f)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("歌词", color = c.pal.sub, fontSize = 14.sp, letterSpacing = 1.sp)
                            if (c.media.lyricLines.isNotEmpty()) {
                                Spacer(Modifier.width(8.dp))
                                Text("${c.media.lyricLines.size} 句", color = c.pal.dim, fontSize = 12.sp)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MusicChip(
                                text = "切换音源",
                                pal = c.pal,
                                icon = { tint ->
                                    Icon(glyphPainter(GlyphKind.SWAP), null, tint = tint, modifier = Modifier.size(16.dp))
                                }
                            ) { c.onOpenSource() }
                            Spacer(Modifier.width(8.dp))
                            MusicChip(
                                text = "打开 ${c.srcLabel}",
                                pal = c.pal,
                                icon = { tint ->
                                    Icon(glyphPainter(GlyphKind.EXT_LINK), null, tint = tint, modifier = Modifier.size(14.dp))
                                }
                            ) { c.onOpenApp() }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    LyricPanel(
                        media = c.media,
                        compact = c.compact,
                        pal = c.pal,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        onOpenApp = c.onOpenApp,
                        onRetry = { MediaRepo.retryLyric(c.ctx) }
                    )
                }
            }

            // ---- 经典版式的底部：进度 + 播放控制 ----
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(
                        start = if (c.compact) 24.dp else 30.dp,
                        end = if (c.compact) 24.dp else 30.dp,
                        bottom = if (c.compact) 24.dp else 12.dp
                    )
            ) {
                ProgressRow(media = c.media, ctx = c.ctx, pal = c.pal, compact = c.compact)
                Spacer(Modifier.height(if (c.compact) 8.dp else 12.dp))
                if (c.media.available) {
                    ControlsRow(
                        media = c.media,
                        ctx = c.ctx,
                        pal = c.pal,
                        compact = c.compact
                    )
                } else {
                    EmptyPlayer(denied = c.media.denied, compact = c.compact, pal = c.pal)
                }
            }
}

/** 唱盘皮肤：左播放卡 + 右歌词（实景底透上来） */
@Composable
private fun BoxScope.TurntableMusicPage(c: MusicPageCtx) {
    MusicTurntable(
        media = c.media,
        pal = c.pal,
        sourceLabel = c.srcLabel,
        usbInfo = c.usbInfo,
        usbPlay = c.usbPlay,
        onSwitchSource = c.onOpenSource,
        onOpenApp = c.onOpenApp,
        onPlaylist = c.onOpenList
    )
}

/* ==================== 音乐页的卡片层 ==================== */

/**
 * 音乐页的元素表：左边音乐卡、右边歌词卡、底下控制卡。
 *
 * 和首页是同一套做法 —— 比例盒子（[com.example.carlauncher.ui.home.FreeBox]）
 * 描述"放哪、多大"，注册表描述"长什么样"。页面只负责按盒子摆，不再写死
 * "左边 276dp 的 Column、右边 weight(1f) 的 Column"。
 *
 * 好处是以后音乐页也能像首页那样拖布局，或者让主题换一套组合（比如只要歌词、
 * 把封面藏了），都不用动页面代码。
 */
/**
 * 音乐页的默认版式：左边一张音乐卡、右边一张歌词卡，各占满整列。
 *
 * **不再是"唱盘卡 / 封面卡 / 控制条"这些专属元素** —— 音乐页能放的卡片跟首页
 * 完全一样（[com.example.carlauncher.ui.home.FreeLayouts.CATALOG]），这张表只
 * 决定"默认摆成什么样"。所谓"唱盘卡"，就是音乐卡被拖到 5×6 时该有的样子；
 * "封面卡"是它在 4×5 时的样子。卡片自己按尺寸变形，不需要另起一个 key。
 */
private object MusicPageLayouts {
    val MUSIC = com.example.carlauncher.ui.home.MusicDefaultLayout.MUSIC
    val LYRICS = com.example.carlauncher.ui.home.MusicDefaultLayout.LYRICS

    fun boxes(m: com.example.carlauncher.ui.home.Grid.Metrics): List<com.example.carlauncher.ui.home.FreeBox> =
        com.example.carlauncher.ui.home.MusicDefaultLayout.boxes(m)
}

/** 按盒子表把音乐页摆出来：卡片就是首页那套注册表里的卡，这里只管摆 */
@Composable
private fun BoxScope.MusicGridPage(c: MusicPageCtx, skin: MusicSkin) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        val den = LocalDensity.current
        val gm = com.example.carlauncher.ui.home.Grid.metrics(wPx, hPx, den.density)
        val style = com.example.carlauncher.ui.home.HomeStyleRuntime.style.value
        val cardsCtx = com.example.carlauncher.ui.CardCtx(
            compact = c.compact,
            weatherStyle = LocalTheme.current.weatherStyle,
            onStartNav = {},
            onOpenMusic = c.onOpenApp
        )

        var freeBoxes by com.example.carlauncher.ui.home.PageLayoutsRuntime.boxes(
            com.example.carlauncher.ui.home.PageLayouts.MUSIC
        )
        val editing = com.example.carlauncher.ui.home.LayoutEdit.active.value

        // 第一次进编辑：把默认版式落成盒子，画面不跳，
        // 编辑层也才有东西可画（跟首页那段是同一个做法）
        LaunchedEffect(editing, wPx, hPx, freeBoxes == null) {
            if (editing && freeBoxes == null && wPx > 0f && hPx > 0f) {
                freeBoxes = MusicPageLayouts.boxes(gm)
                    .map {
                        com.example.carlauncher.ui.home.Grid.quantize(
                            it, gm, com.example.carlauncher.ui.home.PageLayouts.MUSIC
                        )
                    }
            }
        }

        val boxes = freeBoxes
            ?.map {
                com.example.carlauncher.ui.home.Grid.quantize(
                    it, gm, com.example.carlauncher.ui.home.PageLayouts.MUSIC
                )
            }
            ?: MusicPageLayouts.boxes(gm)

        boxes.forEach { b ->
            // 横向卡片行与首页一致：滚动视口铺满整屏宽度，盒子只决定静止时的左缩进
            val bleed = b.isScroll && b.horizontal
            Box(
                Modifier
                    .offset(
                        x = if (bleed) 0.dp else with(den) { (b.x * wPx).toDp() },
                        y = with(den) { (b.y * hPx).toDp() }
                    )
                    .size(
                        width = if (bleed) with(den) { wPx.toDp() } else with(den) { (b.w * wPx).toDp() },
                        height = with(den) { (b.h * hPx).toDp() }
                    )
            ) {
                if (b.isScroll) {
                    ScrollCardsCard(
                        modifier = Modifier.fillMaxSize(),
                        box = b,
                        style = style,
                        cardsCtx = cardsCtx,
                        compact = c.compact,
                        gm = gm,
                        page = com.example.carlauncher.ui.home.PageLayouts.MUSIC,
                        pageW = wPx,
                        pageH = hPx
                    )
                } else {
                    if (com.example.carlauncher.plugin.PluginProtocol.isPluginKey(b.key)) {
                        com.example.carlauncher.ui.PluginCard(
                            Modifier.fillMaxSize(), b.key, c.compact
                        )
                    } else {
                        val card = com.example.carlauncher.ui.home.FreeLayouts.cardOf(b.key)
                        val paint = card?.let { com.example.carlauncher.ui.cardPainter(style, it) }
                        val boxCtx = if (b.key == com.example.carlauncher.ui.home.FreeLayouts.APP_CARD) {
                            cardsCtx.copy(appPackages = b.apps, appBox = b.key, appPage = com.example.carlauncher.ui.home.PageLayouts.MUSIC)
                        } else cardsCtx
                        paint?.invoke(Modifier.fillMaxSize(), boxCtx)
                    }
                }
            }
        }
    }
}

/**
 * 音乐卡：封面 + 歌名 + 歌手 + 音源标签。
 *
 * 封面尺寸跟着盒子走（取宽和高的 62% 里的小者），所以这张卡被放大缩小都不会
 * 溢出去 —— 原来是写死 248dp，盒子一窄就顶破。
 */
@Composable
private fun MusicCoverCard(modifier: Modifier, c: MusicPageCtx) {
    BoxWithConstraints(modifier) {
        val side = minOf(maxWidth, maxHeight * 0.62f, if (c.compact) 228.dp else 248.dp)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                CoverArt(
                    media = c.media,
                    compact = c.compact,
                    pal = c.pal,
                    side = side,
                    sourceLabel = c.srcLabel,
                    style = c.coverStyle
                )
            }
            Spacer(Modifier.height(if (c.compact) 10.dp else 12.dp))
            Text(
                text = if (c.media.available) c.media.title.ifBlank { "未知曲目" } else "没有正在播放的音乐",
                color = c.pal.text,
                fontSize = if (c.compact) 22.sp else 26.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (c.media.available) c.media.artist.ifBlank { "未知歌手" } else "",
                color = c.pal.sub,
                fontSize = if (c.compact) 14.sp else 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (c.media.available) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MusicTag(c.srcLabel, c.pal.accent, c.pal, filled = true)
                    if (c.media.hasLyric) {
                        Spacer(Modifier.width(7.dp))
                        MusicTag(
                            if (c.media.lyricLines.any { !it.translation.isNullOrBlank() }) "歌词 · 双语" else "歌词同步",
                            c.pal.sub, c.pal, filled = false
                        )
                    }
                }
            }
        }
    }
}

/** 歌词卡：标题行 + 可点跳转的整段歌词 */
@Composable
private fun MusicLyricsCard(modifier: Modifier, c: MusicPageCtx) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("歌词", color = c.pal.sub, fontSize = 14.sp, letterSpacing = 1.sp)
                if (c.media.lyricLines.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text("${c.media.lyricLines.size} 句", color = c.pal.dim, fontSize = 12.sp)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                MusicChip(
                    text = "切换音源",
                    pal = c.pal,
                    icon = { tint ->
                        Icon(glyphPainter(GlyphKind.SWAP), null, tint = tint, modifier = Modifier.size(16.dp))
                    }
                ) { c.onOpenSource() }
                Spacer(Modifier.width(8.dp))
                MusicChip(
                    text = "打开 ${c.srcLabel}",
                    pal = c.pal,
                    icon = { tint ->
                        Icon(glyphPainter(GlyphKind.EXT_LINK), null, tint = tint, modifier = Modifier.size(14.dp))
                    }
                ) { c.onOpenApp() }
            }
        }
        Spacer(Modifier.height(4.dp))
        LyricPanel(
            media = c.media,
            compact = c.compact,
            pal = c.pal,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            onOpenApp = c.onOpenApp,
            onRetry = { MediaRepo.retryLyric(c.ctx) }
        )
    }
}

/** 控制卡：进度 + 播放键（没会话时换成"去开一个"的空态） */
@Composable
private fun MusicControlsCard(modifier: Modifier, c: MusicPageCtx) {
    Column(modifier, verticalArrangement = Arrangement.Center) {
        ProgressRow(media = c.media, ctx = c.ctx, pal = c.pal, compact = c.compact)
        Spacer(Modifier.height(if (c.compact) 8.dp else 12.dp))
        if (c.media.available) {
            ControlsRow(media = c.media, ctx = c.ctx, pal = c.pal, compact = c.compact)
        } else {
            EmptyPlayer(denied = c.media.denied, compact = c.compact, pal = c.pal)
        }
    }
}

/**
 * 唱盘卡的顶栏：音源标签 + 三个入口。
 *
 * 抽出来是给比亚迪的渐进式音乐卡复用；它和山野音乐页用同一套入口，
 * 出现时机不同（矮卡先放歌名和唱盘，够高了再把顶栏逐步露出来）。
 */
@Composable
internal fun TurntableTopBar(c: MusicPageCtx) {
    val pal = c.pal
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PressableBox(onClick = c.onOpenSource) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(pal.chip)
                    .border(1.dp, pal.chipLine, RoundedCornerShape(50))
                    .padding(start = 11.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (c.media.isPlaying) pal.accent else pal.dim)
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = c.srcLabel,
                    color = pal.sub,
                    fontSize = 12.sp,
                    letterSpacing = 0.3.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(3.dp))
                Icon(
                    glyphPainter(GlyphKind.CHEVRON_D), null,
                    tint = pal.dim, modifier = Modifier.size(16.dp)
                )
            }
        }
        Spacer(Modifier.weight(1f))
        // 播放列表：U 盘这路才有"看得见的列表"，其它音源都在自己 App 里管
        if (c.usbPlay.playlist.isNotEmpty() || c.usbInfo.attached) {
            TurntableKey(pal, size = 34.dp, onClick = c.onOpenList) { tint ->
                Icon(glyphPainter(GlyphKind.LIST_MUSIC), "播放列表", tint = tint, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(8.dp))
        }
        TurntableKey(pal, size = 34.dp, onClick = c.onOpenSource) { tint ->
            Icon(glyphPainter(GlyphKind.SWAP), "切换音源", tint = tint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(8.dp))
        TurntableKey(pal, size = 34.dp, onClick = c.onOpenApp) { tint ->
            Icon(glyphPainter(GlyphKind.EXT_LINK), "打开音源", tint = tint, modifier = Modifier.size(16.dp))
        }
    }
}

/** 曲目下面那排标签：音源、格式、歌词状态 */
@Composable
internal fun TurntableTags(media: MediaState, srcLabel: String, pal: Palette) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MusicTag(srcLabel, pal.accent, pal, filled = true)
        // 格式跟着音源并排：一眼看出这首是 mp3 还是 mp4（MV 只出声不出画面）
        if (media.format.isNotBlank()) {
            Spacer(Modifier.width(7.dp))
            MusicTag(media.format, pal.sub, pal, filled = false)
        }
        if (media.hasLyric) {
            Spacer(Modifier.width(7.dp))
            MusicTag("歌词同步", pal.sub, pal, filled = false)
        }
    }
}

/** 波形还没露出来前的一条细进度线 */
@Composable
internal fun TurntableProgressLine(media: MediaState, pal: Palette) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(pal.rail)
    ) {
        Box(
            Modifier
                .fillMaxWidth(media.progress.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(pal.accent)
        )
    }
}

/**
 * 唱盘皮肤的左卡：顶栏 + 唱盘 + 歌名 + 标签 + 波形 + 控制，全部装在这一件里。
 *
 * 原来是写死 520dp 宽的 Column，现在跟着盒子走 —— 盒子多宽它多宽，唱盘取
 * "宽 84%、高 52%、300dp"三个里最小的那个，所以放大缩小都不会顶破卡片。
 */
@Composable
internal fun TurntableCard(
    modifier: Modifier,
    c: MusicPageCtx,
    /**
     * 山野音乐页直接用这张卡自己的玻璃底；比亚迪把它放进统一的深色磨砂
     * 卡壳里时传 false，只取顶栏 / 唱盘 / 标签 / 波形 / 控制这套内容，
     * 卡面仍由外层卡壳决定。
     */
    surface: Boolean = true,
    innerPadding: PaddingValues = PaddingValues(
        start = 24.dp, end = 24.dp, top = 18.dp, bottom = 20.dp
    ),
    /**
     * 自适应模式给比亚迪用：卡片越矮，先隐藏顶栏 / 标签 / 波形，只留
     * 唱盘、歌名、歌手、进度和播放键；随着高度增加依次露出标签、波形、
     * 顶栏，字号和控制键也跟着连续变化，避免在某个高度"内容暴涨"。
     * 默认 false 保持山野音乐页那张卡的完整结构。
     */
    adaptive: Boolean = false
) {
    val tok = LocalTokens.current
    val cardShape = RoundedCornerShape(themeShapes().cardCorner)
    val pal = c.pal

    BoxWithConstraints(modifier) {
        val h = maxHeight
        val grow = if (adaptive) ((h.value - 180f) / 240f).coerceIn(0f, 1f) else 1f
        val showTopBar = !adaptive || (h >= 420.dp && maxWidth >= 290.dp)
        val showTags = !adaptive || (h >= 280.dp && maxWidth >= 260.dp)
        val showWave = !adaptive || (h >= 330.dp && maxWidth >= 220.dp)
        val titleSp = if (adaptive) 16f + 10f * grow else 26f
        val artistSp = if (adaptive) 11f + 2f * grow else 13f
        val controlScale = if (adaptive) 0.65f + 0.35f * grow else 1f
        val side = minOf(maxWidth * 0.84f, maxHeight * 0.52f, 300.dp)
        val title = if (c.media.available) c.media.title.ifBlank { "未知曲目" } else "没有正在播放的音乐"
        val artist = if (c.media.available) {
            val name = c.media.artist.ifBlank { "未知歌手" }
            // 标签还没露出来前，音源名先跟歌手排在一起；标签出现后它由标签表达。
            if (adaptive && !showTags) "$name · ${c.srcLabel}" else name
        } else {
            ""
        }
        val frame = if (surface) {
            Modifier
                .fillMaxSize()
                .clip(cardShape)
                .background(tok.cardBrush(LocalTheme.current.backdrop))
                .cardStroke(cardShape, pal.chipLine)
        } else {
            Modifier.fillMaxSize()
        }
        Column(
            frame.padding(innerPadding),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (showTopBar) TurntableTopBar(c)
            Spacer(
                Modifier.height(
                    if (adaptive) {
                        if (showTopBar) 2.dp else 0.dp
                    } else {
                        4.dp
                    }
                )
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (adaptive) {
                    // 顶栏、标签、波形都是"可选件"：它们出现后由这块剩余空间
                    // 自动收走唱盘尺寸，布局不会溢出去。
                    BoxWithConstraints(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        val deckSide = minOf(
                            maxWidth * 0.84f,
                            (maxHeight - 12.dp).coerceAtLeast(32.dp),
                            300.dp
                        )
                        TurntableDeck(media = c.media, pal = pal, side = deckSide)
                    }
                } else {
                    TurntableDeck(media = c.media, pal = pal, side = side)
                }
            }
            Spacer(Modifier.height(if (adaptive) 2.dp + 4.dp * grow else 6.dp))
            Text(
                text = title,
                color = pal.text,
                fontSize = titleSp.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = artist,
                color = pal.sub,
                fontSize = artistSp.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (c.media.available && showTags) {
                Spacer(Modifier.height(if (adaptive) 2.dp + 4.dp * grow else 8.dp))
                TurntableTags(media = c.media, srcLabel = c.srcLabel, pal = pal)
            }
            if (adaptive) {
                if (c.media.available) {
                    Spacer(Modifier.height(2.dp + 4.dp * grow))
                    if (showWave) {
                        TurntableWave(media = c.media, pal = pal)
                    } else {
                        TurntableProgressLine(media = c.media, pal = pal)
                    }
                    Spacer(Modifier.height(2.dp + 4.dp * grow))
                    TurntableControls(
                        media = c.media,
                        pal = pal,
                        onSwitchSource = c.onOpenSource,
                        onOpenApp = c.onOpenApp,
                        scale = controlScale
                    )
                } else {
                    Spacer(Modifier.height(2.dp + 4.dp * grow))
                    EmptyPlayer(denied = c.media.denied, compact = true, pal = pal)
                }
            } else {
                Spacer(Modifier.height(10.dp))
                if (c.media.available) {
                    TurntableWave(media = c.media, pal = pal)
                    Spacer(Modifier.height(10.dp))
                    TurntableControls(
                        media = c.media,
                        pal = pal,
                        onSwitchSource = c.onOpenSource,
                        onOpenApp = c.onOpenApp
                    )
                } else {
                    EmptyPlayer(denied = c.media.denied, compact = true, pal = pal)
                }
            }
        }
    }
}

/** 唱盘皮肤的歌词卡：纯面板，入口都在左边那张卡的顶栏里，这里不再重复一行 */
@Composable
internal fun TurntableLyricsCard(modifier: Modifier, c: MusicPageCtx) {
    Box(modifier.padding(top = 6.dp, bottom = 6.dp)) {
        LyricPanel(
            media = c.media,
            compact = false,
            pal = c.pal,
            modifier = Modifier.fillMaxSize(),
            bed = c.pal.lyrBed,
            onOpenApp = c.onOpenApp,
            onRetry = { MediaRepo.retryLyric(c.ctx) }
        )
    }
}
