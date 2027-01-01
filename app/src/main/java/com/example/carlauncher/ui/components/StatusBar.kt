package com.example.carlauncher.ui.components

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.R
import com.example.carlauncher.theme.ThemePalette
import com.example.carlauncher.data.CarBt
import com.example.carlauncher.data.LiveMusicState
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.data.SystemLiveWallpaper
import com.example.carlauncher.data.SystemStatus
import com.example.carlauncher.data.WeatherRepo
import com.example.carlauncher.ui.BarSignal
import com.example.carlauncher.util.SysLoadHub
import com.example.carlauncher.util.awaitResumed
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.ui.components.GlyphKind
import com.example.carlauncher.ui.components.glyphPainter
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.topBarBrush
import com.example.carlauncher.theme.dayNight
import com.example.carlauncher.theme.ThemeMode
import com.example.carlauncher.theme.ThemePrefs
import com.example.carlauncher.theme.ThemeSignal
import com.example.carlauncher.ui.anim.AnimatedText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val HHMM = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun rememberClock(): String {
    var time by remember { mutableStateOf(LocalTime.now().format(HHMM)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        // 不再是"对齐到下一整分钟再醒"。开机那阵子墙钟要等 NTP 才准，
        // 一旦校准就是整块跳变；按分钟对齐的话，跳完还得等最多 59 秒才显示出来。
        // 每 500ms 比一次字符串，跳变一秒内就上屏；不可见时挂起，不空转。
        while (true) {
            lifecycle.awaitResumed()
            val t = LocalTime.now().format(HHMM)
            if (t != time) time = t
            delay(500)
        }
    }
    return time
}

/** 顶栏那枚日期：12月15日 周一。跨零点自己会变，不用外部催 */
@Composable
fun rememberDayLabel(): String {
    var s by remember { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        while (true) {
            lifecycle.awaitResumed()
            val d = LocalDate.now()
            val txt = "${d.monthValue}月${d.dayOfMonth}日 " + when (d.dayOfWeek.value) {
                1 -> "周一"; 2 -> "周二"; 3 -> "周三"; 4 -> "周四"
                5 -> "周五"; 6 -> "周六"; else -> "周日"
            }
            if (txt != s) s = txt
            delay(30_000)
        }
    }
    return s
}

/** WMO 天气代码 → 顶栏那枚小图标（和天气卡同一套判断，避免两处不一致） */
private fun weatherGlyph(code: Int?) = when (code ?: -1) {
    0, 1 -> R.drawable.ic_sun
    2, 3, 45, 48 -> R.drawable.ic_cloud
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82, 95, 96, 99 -> R.drawable.ic_cloud_rain
    71, 73, 75, 77, 85, 86 -> R.drawable.ic_snow
    else -> R.drawable.ic_cloud
}

/**
 * 状态栏：左侧时间，右侧 WiFi / 蓝牙 / SIM / 日夜切换。
 *
 * 三个连接图标都是真状态，而且是**广播驱动**的：WiFi 连上/断开、蓝牙开关
 * 系统都会发广播，收到就立刻重画。之前只有 3 秒一次的轮询，插拔热点、
 * 关蓝牙之后要等一小会儿才变，看着就像"没同步"。
 *
 * 右下角那颗原来是电池。这是台油车，一直挂着 12V，电池百分比永远是 100%，
 * 这条信息没有任何用；换成一个日夜模式开关更有用 —— 白天进隧道、晚上开夜路，
 * 顺手点一下就能把整套配色切过去。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun StatusBar(
    modifier: Modifier = Modifier,
    onWallpaper: Boolean = false,
    /** 顶栏底色不透明度：0 = 全透，1 = 纯黑。设置里可调；-1 = 用主题给的值 */
    barAlpha: Float = -1f,
    /** 点 U 盘图标去哪儿。给了就跳音乐页（插盘就该能直接听），没给退回系统存储页 */
    onUsbClick: (() -> Unit)? = null,
    /**
     * 点时间右边那枚"运行中的应用"（图层）键。
     *
     * 给了才画这枚键：入口在不在由调用方决定（当前是设置里的显隐开关），
     * 配色跟着顶栏明暗走，跟主题无关 —— 应用切换是桌面的能力，不是某套皮肤的外观。
     */
    onRunning: (() -> Unit)? = null,
    hideDateWeather: Boolean = false
) {
    val t = LocalTokens.current
    val theme = LocalTheme.current
    val ch = theme.chrome
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycle = lifecycleOwner.lifecycle
    val clock = rememberClock()

    // ---- 顶栏负载读数：CPU / 内存 / GPU ----
    // 三档开关在设置页「顶栏」里。用 BarSignal 的版本号做 key：用户在设置里
    // 关掉后返回桌面，这里就会重读一次，不用重启桌面才生效。
    val showCpu = remember(BarSignal.version.value) { Prefs.showCpu(ctx) }
    val showMem = remember(BarSignal.version.value) { Prefs.showMem(ctx) }
    val showGpu = remember(BarSignal.version.value) { Prefs.showGpu(ctx) }
    // 运行中应用那枚键：设置里可以关。跟负载读数走同一个版本号，
    // 在设置里一关，回桌面就没了，不用重启。
    val showRunning = remember(BarSignal.version.value) { Prefs.showRunning(ctx) }
    val anyMetric = showCpu || showMem || showGpu

    // 采样统一交给 SysLoadHub：整机只跑一个循环，值放 StateFlow 里，
    // 顶栏切来切去读的都是同一份，不会每换一个页面就从 "—" 重新等一遍
    val load by SysLoadHub.state.collectAsState()
    val islandActive by com.example.carlauncher.plugin.IslandBridge.pluginActive.collectAsState()
    val cpuPct = load.cpu
    val memPct = load.mem
    val gpuPct = load.gpu

    // 采样统一交给 SysLoadHub：只在顶栏可见且确实开了某项读数时按需启动，
    // 离屏/后台立即停止；只开 CPU/内存时不读 GPU，也就不会触发 su。
    LaunchedEffect(anyMetric, showGpu, lifecycleOwner) {
        if (!anyMetric) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            SysLoadHub.acquire(ctx, showGpu)
            try {
                awaitCancellation()
            } finally {
                SysLoadHub.release(showGpu)
            }
        }
    }

    val userAlpha = if (barAlpha >= 0f) barAlpha else ch.topAlpha
    val barA = dayNight(
        (userAlpha + ch.topLightBoost).coerceIn(0f, 0.92f),
        userAlpha.coerceIn(0f, 1f)
    )

    val transparent = onWallpaper && barA < .42f
    val defaultInk = dayNight(t.textPrimary, Color.White)
    val leftInk = wallpaperInk(if (transparent) androidx.compose.ui.geometry.Rect(0f, 0f, .17f, .07f) else null, defaultInk)
    val rightInk = wallpaperInk(if (transparent) androidx.compose.ui.geometry.Rect(.83f, 0f, 1f, .07f) else null, defaultInk)
    val fgPrimary = leftInk
    val fgSecondary = leftInk.copy(alpha = .94f)
    val fgTertiary = leftInk.copy(alpha = .84f)
    val fgOff = leftInk.copy(alpha = .48f)

    var wifi by remember { mutableStateOf(SystemStatus.isWifiConnected(ctx)) }
    var btFallback by remember { mutableStateOf(SystemStatus.isBluetoothConnected(ctx)) }
    // 车机蓝牙走 com.syu.bt，状态从 com.syu.ms 的 ToolkitService 实时上报；
    // 拿不到这路 IPC 时才退回标准蓝牙连接判断。
    val btState by CarBt.state.collectAsState()
    val bt = if (btState >= 0) CarBt.isConnected(btState) else btFallback
    var cell by remember { mutableIntStateOf(-1) }
    // U 盘：插上就亮一颗，点一下进 U 盘音乐（没歌就停在音乐页，让用户自己选源）
    val usb by com.example.carlauncher.data.UsbStorage.state.collectAsState()
    // 山野壁纸音乐：仅在自研动态壁纸运行时显示；无音乐暗淡，有音乐高亮，点击播放/暂停
    var wpMusic by remember { mutableStateOf<LiveMusicState?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        while (true) {
            lifecycle.awaitResumed()
            // 换板过渡的 1.5 秒里先不轮询壁纸音乐状态：这里 700ms 一次跨进程读，
            // 读回来的状态还会触发本页重组，没必要跟整屏过渡抢帧。
            if (!com.example.carlauncher.ui.anim.UiTransition.isActive) {
                val st = withContext(Dispatchers.IO) {
                    runCatching {
                        if (!SystemLiveWallpaper.isOwnActive(ctx)) null
                        else SystemLiveWallpaper.readOwnMusicState(ctx, assumeActive = true)
                    }.getOrNull()
                }
                wpMusic = st?.takeIf { it.active || it.slideshowEnabled }
            }
            delay(700)
        }
    }
    LaunchedEffect(Unit) {
        CarBt.start(ctx)
        com.example.carlauncher.data.UsbStorage.refreshAsync(ctx)
    }

    fun snap() {
        wifi = SystemStatus.isWifiConnected(ctx)
        btFallback = SystemStatus.isBluetoothConnected(ctx)
        cell = SystemStatus.cellularLevel(ctx)
    }

    // 广播：状态一变就重画，不再干等下一轮轮询
    DisposableEffect(Unit) {
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                snap()
            }
        }
        val filter = IntentFilter().apply {
            addAction(ConnectivityManager.CONNECTIVITY_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
        }
        // U 盘插拔单独一个接收器：媒体挂载广播带 data scheme，和上面那组
        // 没有 data 的广播塞进同一个 filter 会互相匹配不上
        val rxUsb = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                com.example.carlauncher.data.UsbStorage.refreshAsync(ctx, force = true)
            }
        }
        val usbFilter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction("android.hardware.usb.action.USB_DEVICE_ATTACHED")
            addAction("android.hardware.usb.action.USB_DEVICE_DETACHED")
            addDataScheme("file")
        }
        runCatching { ctx.registerReceiver(rx, filter) }
        runCatching { ctx.registerReceiver(rxUsb, usbFilter) }
        onDispose {
            runCatching { ctx.unregisterReceiver(rx) }
            runCatching { ctx.unregisterReceiver(rxUsb) }
        }
    }

    // 轮询兜底：个别车机的定制 ROM 会吞广播，5 秒一轮不至于一直不动；不可见时不跑
    LaunchedEffect(Unit) {
        while (true) {
            lifecycle.awaitResumed()
            val s = withContext(Dispatchers.IO) {
                intArrayOf(
                    if (SystemStatus.isWifiConnected(ctx)) 1 else 0,
                    if (SystemStatus.isBluetoothConnected(ctx)) 1 else 0,
                    SystemStatus.cellularLevel(ctx)
                )
            }
            wifi = s[0] == 1
            btFallback = s[1] == 1
            cell = s[2]
            // U 盘：个别 ROM 会吞挂载广播，顺手看一眼（同一支盘不会重复扫）
            com.example.carlauncher.data.UsbStorage.refreshAsync(ctx)
            delay(5000)
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (ch.topFloating) ch.topInsetH else 0.dp,
                vertical = if (ch.topFloating) ch.topInsetTop else 0.dp
            )
            .height(ch.topHeight)
            // 顶栏要不要底板，交给主题决定（看 topAlpha）：
            //   山野：topAlpha = 0 —— 不铺底，时间直接压在天色上，整屏只有底栏一条底；
            //   极光：topAlpha = 0.32 + 圆角 + 两侧留白 —— 浮起的胶囊条，这里照旧铺。
            // 所以这里不能一刀切，只按令牌走。
            .then(
                if (barA > 0.001f) {
                    Modifier
                        .clip(RoundedCornerShape(ch.topCorner))
                        .background(t.topBarBrush(barA))
                } else {
                    // 顶栏全透时不再铺日间白色薄雾，直接压在壁纸上
                    Modifier
                }
            )
            .then(if (transparent) {
                val protection = remember(leftInk,rightInk) {
                    fun edge(ink: Color) = if (ink.red > .5f) Color.Black.copy(alpha=.27f) else Color.White.copy(alpha=.28f)
                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                        0f to edge(leftInk), .17f to edge(leftInk).copy(alpha=.15f),
                        .35f to Color.Transparent, .65f to Color.Transparent,
                        .83f to edge(rightInk).copy(alpha=.15f), 1f to edge(rightInk)
                    )
                }
                Modifier.clip(RoundedCornerShape(ch.topCorner)).background(protection)
            } else Modifier)
            .padding(horizontal = ch.topPaddingH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // 左：时间。时间右边可以挂一枚"运行中的应用"入口 ——
        // 这枚键只跟设置里的开关走，不再跟某套主题绑定。
        Row(verticalAlignment = Alignment.CenterVertically) {
            AnimatedText(
                text = clock,
                style = theme.type.clock,
                color = fgPrimary
            )
            // 山野壁纸音乐：放在左侧时间旁，运行中常驻。
            // 播放时给音符实色底，避免透明顶栏下主题色和动态壁纸重合。
            val wm = wpMusic
            if (wm != null && wm.active) {
                Spacer(Modifier.width(10.dp))
                val playing = wm.playing
                val active = wm.enabled && wm.hasMusic && playing
                val badge = if (active) ThemePalette.musicBadge(leftInk, t.accent) else Color.Transparent
                val tint = when {
                    active -> ThemePalette.onAccent(badge)
                    !wm.enabled || !wm.hasMusic -> fgOff
                    else -> fgSecondary
                }
                Box(
                    Modifier
                        .size(ch.iconSize)
                        .clip(CircleShape)
                        .background(badge)
                        .clickable {
                            if (!wm.enabled) {
                                Toast.makeText(
                                    ctx,
                                    "壁纸音乐已关闭，可在山野壁纸设置或语音中开启",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else if (!wm.hasMusic) {
                                Toast.makeText(ctx, "当前壁纸没有音乐", Toast.LENGTH_SHORT).show()
                            } else {
                                // 先乐观翻转图标，最多 700ms 后由壁纸侧真实状态校准
                                wpMusic = wm.copy(playing = !playing)
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        runCatching { SystemLiveWallpaper.toggleOwnMusic(ctx) }
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        glyphPainter(if (active) GlyphKind.MUSIC else GlyphKind.MUSIC_OFF),
                        contentDescription = when {
                            !wm.enabled -> "壁纸音乐已关闭"
                            !wm.hasMusic -> "当前壁纸没有音乐"
                            playing -> "暂停壁纸音乐"
                            else -> "播放壁纸音乐"
                        },
                        tint = tint,
                        modifier = Modifier.size(if (active) 23.dp else 20.dp)
                    )
                }
            }
            if (wm?.slideshowEnabled == true) {
                fun changeSlide(previous: Boolean) {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            SystemLiveWallpaper.stepSlideshow(ctx, previous)
                        }
                        if (result.changed) com.example.carlauncher.scene.SceneTips.manualSlide(previous)
                        else Toast.makeText(ctx, result.message, Toast.LENGTH_SHORT).show()
                    }
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    painterResource(R.drawable.ic_slide_next),
                    contentDescription = "切换壁纸",
                    tint = fgPrimary,
                    modifier = Modifier.size(40.dp).clip(CircleShape)
                        .combinedClickable(
                            onClickLabel = "下一张壁纸", onLongClickLabel = "上一张壁纸",
                            onLongClick = { changeSlide(true) }, onClick = { changeSlide(false) }
                        ).padding(8.dp)
                )
            }
            // 比亚迪那套：顶栏左半边是"日期 + 天气"，时间继续留在最左 ——
            // 原厂把大号时间压在桌面左上，我们首页是满铺宫格，没有那块留白，
            // 时间就留在顶栏，不然一整天看不到几点。
            if (!hideDateWeather && ch.topShowDate && !islandActive) {
                Spacer(Modifier.width(14.dp))
                Text(
                    text = rememberDayLabel(),
                    color = fgSecondary,
                    fontSize = ch.topDateSize
                )
                val wx by WeatherRepo.state.collectAsState()
                if (wx.hasData) {
                    Spacer(Modifier.width(16.dp))
                    Icon(
                        painterResource(weatherGlyph(wx.code)),
                        contentDescription = wx.text,
                        tint = androidx.compose.ui.graphics.Color(0xFFF0A81F),
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = buildString {
                            append(if (wx.ok) wx.text.ifBlank { "天气" } else "上次天气")
                            wx.tempC?.let { append("  ").append(it).append("°") }
                        },
                        color = fgSecondary,
                        fontSize = ch.topDateSize
                    )
                }
            }
            if (onRunning != null && showRunning) {
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier
                        .size(31.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            // 这枚键的底托同理：跟着换板进度走，别在跨 0.5 那帧硬翻
                            dayNight(
                                androidx.compose.ui.graphics.Color(0x14000000),
                                androidx.compose.ui.graphics.Color(0x1FFFFFFF)
                            )
                        )
                        .clickable { onRunning() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        glyphPainter(GlyphKind.LAYERS),
                        contentDescription = "运行中的应用",
                        tint = fgSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }

        // 中间这段是可以整段消失的：三个开关全关时它不占位，
        // 时间就回到"左时间右图标"的原样。
        if (anyMetric && !islandActive) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showCpu) {
                    LoadReadout("CPU", cpuPct, fgTertiary)
                }
                if (showMem) {
                    if (showCpu) { Spacer(Modifier.width(14.dp)) }
                    LoadReadout("RAM", memPct, fgTertiary)
                }
                if (showGpu) {
                    if (showCpu || showMem) { Spacer(Modifier.width(14.dp)) }
                    LoadReadout("GPU", gpuPct, fgTertiary)
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            // 插件状态栏位：插件在清单里声明 status（图标 + 标签）才有。
            // 只画一枚小图标，点一下把 CLICK 交回插件；停用的插件不出现。
            com.example.carlauncher.plugin.CardPlugins.statusPacks().forEach { p ->
                val bmp = p.statusIcon ?: return@forEach
                Box(
                    Modifier
                        .size(ch.iconSize)
                        .clip(CircleShape)
                        .clickable {
                            com.example.carlauncher.plugin.CardPlugins.clickStatus(ctx, p.pkg)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = p.statusLabel.ifBlank { p.name },
                        colorFilter = ColorFilter.tint(rightInk.copy(alpha = .94f)),
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(ch.topIconGap))
            }
            // U 盘：只在插着的时候出现。没插就不占位置，状态栏别挂一排灰图标。
            // 点它：直接进音乐页并接管这一路音源；没有回调才退回系统存储设置。
            if (usb.attached) {
                Icon(
                    glyphPainter(GlyphKind.USB),
                    contentDescription = when {
                        usb.scanning -> "U盘已连接，正在读取"
                        usb.trackCount > 0 -> "U盘已连接，${usb.trackCount} 首歌，点击播放"
                        else -> "U盘已连接，没有可播放的音频"
                    },
                    tint = if (usb.trackCount > 0) rightInk else rightInk.copy(alpha = .94f),
                    modifier = Modifier
                        .size(ch.iconSize)
                        .clickable {
                            if (onUsbClick != null) onUsbClick()
                            else openSystemPage(ctx, Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                        }
                        .padding(5.dp)
                )
                Spacer(Modifier.width(ch.topIconGap))
            }
            Icon(
                glyphPainter(GlyphKind.WIFI),
                contentDescription = if (wifi) "WiFi 已连接" else "WiFi 未连接",
                tint = if (wifi) rightInk.copy(alpha = .94f) else rightInk.copy(alpha = .50f),
                modifier = Modifier
                    .size(ch.iconSize)
                    .clickable { openSystemPage(ctx, Settings.ACTION_WIFI_SETTINGS) }
                    .padding(5.dp)
            )
            Spacer(Modifier.width(ch.topIconGap))
            Icon(
                glyphPainter(GlyphKind.BLUETOOTH),
                contentDescription = if (bt) "蓝牙已连接" else "蓝牙未连接",
                tint = if (bt) rightInk.copy(alpha = .94f) else rightInk.copy(alpha = .50f),
                modifier = Modifier
                    .size(ch.iconSize)
                    .clickable { openSystemPage(ctx, Settings.ACTION_BLUETOOTH_SETTINGS) }
                    .padding(5.dp)
            )
            Spacer(Modifier.width(ch.topIconGap))
            // 移动网络：四格信号条，格数就是真实信号等级；没卡/没服务全暗
            Box(
                Modifier
                    .size(ch.iconSize)
                    .clickable { openSystemPage(ctx, Settings.ACTION_DATA_ROAMING_SETTINGS) }
                    .padding(5.dp),
                contentAlignment = Alignment.Center
            ) {
                SignalBars(
                    level = cell,
                    tint = if (cell > 0) rightInk.copy(alpha = .94f) else rightInk.copy(alpha = .50f),
                    dim = rightInk.copy(alpha = .50f),
                    modifier = Modifier.size(20.dp, 15.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            // 主题三档：自动（按日出日落）→ 日间 → 夜间，点一下滚一格
            val themeMode = remember(ThemeSignal.tick) { ThemePrefs.getMode(ctx) }
            Box(
                Modifier
                    .size(ch.iconSize)
                    .clip(CircleShape)
                    .clickable {
                        val next = when (ThemePrefs.getMode(ctx)) {
                            ThemeMode.AUTO -> ThemeMode.LIGHT
                            ThemeMode.LIGHT -> ThemeMode.DARK
                            ThemeMode.DARK -> ThemeMode.AUTO
                        }
                        ThemePrefs.setMode(ctx, next)
                        ThemeSignal.notifyChanged()
                        Toast.makeText(
                            ctx,
                            when (next) {
                                ThemeMode.AUTO -> "主题跟随日出日落"
                                ThemeMode.LIGHT -> "主题：日间"
                                ThemeMode.DARK -> "主题：夜间"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(
                        when (themeMode) {
                            ThemeMode.AUTO -> R.drawable.ic_cloud_sun
                            ThemeMode.LIGHT -> R.drawable.ic_sun
                            ThemeMode.DARK -> R.drawable.ic_moon
                        }
                    ),
                    contentDescription = when (themeMode) {
                        ThemeMode.AUTO -> "主题：自动，点击切到日间"
                        ThemeMode.LIGHT -> "主题：日间，点击切到夜间"
                        ThemeMode.DARK -> "主题：夜间，点击切回自动"
                    },
                    tint = rightInk.copy(alpha = .94f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * 顶栏上的一格负载读数：`CPU 42%`。
 *
 * 用等宽字体 + 固定宽度右对齐：不然 9% 变 45% 时整行会左右抖一下，
 * 旁边几个图标跟着挪，看着像界面在抽。读不到的项画成 `CPU —`，
 * 灰一档表示"这项没有数据"，而不是拿 0% 冒充空闲。
 */
@Composable
private fun LoadReadout(
    label: String,
    pct: Int,
    base: androidx.compose.ui.graphics.Color
) {
    val tok = LocalTokens.current
    val warn = tok.warning
    val danger = tok.danger
    val color = when {
        pct < 0 -> base.copy(alpha = 0.55f)
        pct >= 88 -> danger
        pct >= 70 -> warn
        else -> base
    }
    // 宽度必须跟着字号走：这台车机把系统字体缩放设成了 1.25，原来写死的
    // 64dp 装不下 "CPU 10%"（7 个等宽字符），文字在空格处折成两行，
    // 第二行又被 maxLines = 1 裁掉 —— 结果就只剩标签、数字整个不见。
    // 按 em 算（等宽字宽约 0.6em，7 字符 + 余量），再关掉 softWrap 兜底。
    val w = with(androidx.compose.ui.platform.LocalDensity.current) { (13.sp.toDp() * 4.6f) }
    Text(
        text = if (pct < 0) "$label —" else "$label $pct%",
        color = color,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.Monospace,
        maxLines = 1,
        softWrap = false,
        textAlign = TextAlign.End,
        modifier = Modifier.width(w)
    )
}

/** 四格信号条：level 0..4 是亮的格数，-1 全暗（没卡/没服务） */@Composable
private fun SignalBars(
    level: Int,
    tint: androidx.compose.ui.graphics.Color,
    dim: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        val n = 4
        val gap = size.width * 0.08f
        val barW = (size.width - gap * (n - 1)) / n
        repeat(n) { i ->
            val h = size.height * (0.32f + 0.225f * i)
            drawRoundRect(
                color = if (i < level) tint else dim,
                topLeft = Offset(i * (barW + gap), size.height - h),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW * 0.28f)
            )
        }
    }
}

private fun openSystemPage(ctx: Context, action: String) {
    runCatching {
        ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}



