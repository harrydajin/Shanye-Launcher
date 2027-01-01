package com.example.carlauncher.nav

import com.example.carlauncher.data.Wallpaper
import com.example.carlauncher.theme.ThemeSignal
import com.example.carlauncher.theme.WallpaperSeed
import com.example.carlauncher.theme.currentTokens
import com.shanoye.uikit.panelAccent
import com.shanoye.uikit.panelInk
import com.example.carshared.SpokenControls as Words
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

private val Ink = panelInk(dark = true)
private val Dim = Color(0xFFC0C8D4)
private val Wash = Color(0x16FFFFFF)
private val Round = RoundedCornerShape(15.dp)

@Composable
private fun Line(text: String, size: Int, color: Color = Color.White, bold: Boolean = false, lines: Int = 1) {
    Text(text, fontSize = size.sp, lineHeight = (size + 5).sp, color = color,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun RowScope.ButtonCell(label: String, primary: Color? = null, countdown: Int = 0, action: () -> Unit) {
    Row(Modifier.weight(if (primary != null) 1.25f else 1f).height(48.dp).clip(Round)
        .background(primary ?: Wash)
        .semantics { if (countdown > 0) stateDescription = "${countdown} 秒后预览路线" }
        .clickable(role = Role.Button, onClick = action),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Line(label, 16, if (primary != null) Ink else Color.White, true)
        if (countdown > 0) {
            Spacer(Modifier.width(7.dp))
            RouteSeconds(countdown)
        }
    }
}

@Composable
private fun RouteSeconds(left: Int) {
    val fraction = remember { Animatable(1f) }
    LaunchedEffect(left) {
        fraction.snapTo(left.toFloat() / NavCountdown.SECONDS)
        fraction.animateTo((left - 1f) / NavCountdown.SECONDS, tween(1000, easing = LinearEasing))
    }
    Box(Modifier.size(25.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(1.dp)) {
            val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(Ink.copy(alpha = .16f), style = stroke)
            drawArc(Ink, -90f, 360f * fraction.value, false, style = stroke)
        }
        Line(left.toString(), 14, Ink, true)
    }
}

@Composable
private fun RoadThumbnail(points: List<RoadEstimate.Point>, accent: Color) {
    if (points.size < 2) return
    Canvas(Modifier.width(94.dp).height(52.dp).clip(Round).background(Wash).padding(7.dp)) {
        val minX = points.minOf { it.x }
        val minY = points.minOf { it.y }
        val dx = points.maxOf { it.x } - minX
        val dy = points.maxOf { it.y } - minY
        if (dx == 0.0 && dy == 0.0) return@Canvas
        val scale = minOf(size.width / dx.coerceAtLeast(1e-10), size.height / dy.coerceAtLeast(1e-10))
        val line = points.map {
            Offset(center.x + ((it.x - minX - dx / 2) * scale).toFloat(),
                center.y + ((it.y - minY - dy / 2) * scale).toFloat())
        }
        drawPoints(line, PointMode.Polygon, accent, strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(Color.White, 3.5.dp.toPx(), line.first())
        drawCircle(accent, 4.dp.toPx(), line.last())
    }
}

@Composable
fun NavPickCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val nav = NavPick
    if (!nav.visible) return
    // 浮层独立于桌面 Compose 树，使用数据桥同一份主题色。地图上方的卡片始终为深底。
    val accent = remember(ctx, ThemeSignal.tick, WallpaperSeed.revision.value, Wallpaper.version.value) {
        panelAccent(currentTokens(ctx).accent, dark = true)
    }
    val surface = remember(accent) {
        val top = accent.copy(alpha = .12f).compositeOver(Color(0xFF131924))
        Brush.linearGradient(listOf(top.copy(alpha = .99f), Color(0xFC10151F)))
    }
    val config = LocalConfiguration.current
    val point = nav.selected
    val slide = remember { Animatable(0f) }
    LaunchedEffect(Unit) { slide.animateTo(1f, tween(270)) }
    val shape = RoundedCornerShape(24.dp)
    val cardWidth = (config.screenWidthDp * .40f).coerceIn(366f, 458f)
        .coerceAtMost((config.screenWidthDp - 32).coerceAtLeast(1).toFloat())
    val showAddress = nav.showAddress
    val routeView = nav.showingRoute
    val area = remember(nav.items) { NavPickText.commonArea(nav.items.map { it.addr }) }
    Column(Modifier.width(cardWidth.dp)
        .heightIn(max = (config.screenHeightDp - 85).coerceAtLeast(190).dp)
        .graphicsLayer { translationX = size.width * (slide.value - 1f); alpha = slide.value }
        .clip(shape).background(surface)
        .border(1.dp, accent.copy(alpha = .26f), shape)
        .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Line(if (nav.portable) "路线核对  ·  以地图实际规划为准"
                    else if (nav.manualRoute) "请在高德核对路线并出发" else if (routeView) nav.route?.summary ?: "正在为你规划路线…"
                    else if (point != null) (if (nav.preview) "确认目的地" else "仅地址确认  ·  地图暂不支持预览")
                    else if (nav.loading) "山野正在查找" else nav.pageLabel, 14, accent, true)
                Line(point?.name ?: nav.query, if (routeView) 18 else 21, bold = true, lines = if (routeView) 1 else 2)
            }
            if (routeView && nav.mic in listOf(NavMic.IDLE, NavMic.UNAVAILABLE)) {
                Box(Modifier.padding(end = 8.dp).size(48.dp).clip(CircleShape).background(Wash)
                    .clickable(onClickLabel = "继续语音选点") { nav.resumeVoice() }, Alignment.Center) {
                    Icon(Icons.Rounded.Mic, null, tint = accent, modifier = Modifier.size(22.dp))
                }
            }
            if (point != null && nav.preview && !routeView) {
                Box(Modifier.padding(horizontal = 9.dp).clip(Round).background(Wash)
                    .clickable { nav.showAgain() }.padding(horizontal = 12.dp, vertical = 12.dp)) {
                    Line("看位置", 15, accent, true)
                }
            }
            Box(Modifier.size(48.dp).clip(CircleShape).background(Wash).semantics { contentDescription = "取消选点" }.clickable { nav.cancel() }, Alignment.Center) {
                Line("×", 27, Dim)
            }
        }
        if (nav.actionNote.isNotBlank() && !routeView) Line(nav.actionNote, 14, accent, lines = 2)
        if (nav.feedback.isNotBlank()) Line(nav.feedback, 15, accent, true, lines = 2)
        if (nav.routeNotice.isNotBlank()) Line(nav.routeNotice, 14, accent, true, lines = 2)
        when {
            nav.loading -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent)
            nav.portable && point != null -> {
                val result = nav.estimate
                if (point.addr.isNotBlank()) Line(point.addr, 14, Dim)
                when {
                    nav.estimating -> {
                        Line("正在查询驾车路线…", 15, accent)
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent)
                    }
                    result != null -> Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RoadThumbnail(result.points, accent)
                        Column(Modifier.weight(1f)) {
                            Line(result.info.travel, 17, accent, true)
                            Line("高德参考路线 · 说“确认出发”", 14, Dim)
                        }
                    }
                    else -> Line("说“在线预览”或点按同名按钮，本次将起终点发送给地理服务和高德。", 14, Dim, lines = 2)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ButtonCell(Words.GO, accent) { nav.confirm() }
                    if (!nav.estimating && result == null) ButtonCell("在线预览") { nav.requestEstimate() }
                    else ButtonCell("看位置") { nav.showAgain() }
                    ButtonCell("重新选择") { nav.listPage(nav.page) }
                }
            }
            routeView -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 与列表“确认路线”错开，防止同一位置连点误发车。
                    if (nav.planning) Box(Modifier.weight(1.25f).height(48.dp), Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = accent, strokeWidth = 2.dp)
                    } else if (!nav.manualRoute) ButtonCell(Words.GO, accent) { nav.confirm() }
                    ButtonCell("看位置") { nav.showAgain() }
                    ButtonCell("重新选择") { nav.listPage(nav.page) }
                }
            }
            point != null -> {
                if (point.addr.isNotBlank()) {
                    if (nav.preview) {
                        Row(Modifier.fillMaxWidth().clip(Round).background(Wash)
                            .clickable { nav.address(!showAddress) }.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Line(if (showAddress) "搜索地址 · 请核对地图标点" else "请核对地图上的目的地", 14, Dim)
                                if (showAddress) Line(point.addr, 14, lines = 2)
                            }
                            Line(if (showAddress) "收起" else Words.ADDRESS, 14, accent)
                        }
                    } else Line(point.addr, 15, Dim, lines = 2)
                }
                if (nav.seconds == 0) {
                    Row { ButtonCell("看路线") { nav.seeRoute() } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (nav.seconds == 0) ButtonCell(Words.GO, accent) { nav.confirm() }
                    ButtonCell("重新选择") { nav.listPage(nav.page) }
                    if (nav.seconds > 0) ButtonCell("暂停") { nav.pauseByUser() }
                    else if (nav.preview) {
                        if (nav.canCount) ButtonCell(Words.LATER) { nav.countdown() }
                        else Box(Modifier.weight(1f).height(48.dp), Alignment.Center) { Line("核对地点", 15, Dim) }
                    }
                    if (nav.seconds > 0) Box(Modifier.weight(1.25f).height(48.dp), Alignment.Center) {
                        Line("${nav.seconds} 秒后出发", 16, accent, true)
                    }
                }
                if (nav.routeFailed) Line("路线未提交，确认可重试或重新选择", 14, accent)
                else if (nav.hint.startsWith("无法")) Line(nav.hint, 14, Dim)
                MicRow(true, accent)
            }
            nav.items.isEmpty() -> {
                Line(when (nav.failure) {
                    GeoLookup.Failure.AUTH -> "地理服务未授权，请检查云端登录，或用地图搜索"
                    GeoLookup.Failure.CONFIG -> "云端高德 Key 未配置或不可用，请用地图搜索"
                    GeoLookup.Failure.NETWORK -> "网络未连接，请重试或用地图搜索"
                    GeoLookup.Failure.SERVICE -> "地点服务暂不可用，请重试或用地图搜索"
                    null -> "没有可用结果，可说“搜索”加新地名"
                }, 15, Dim, lines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ButtonCell(Words.AGAIN) { nav.begin(ctx, nav.query) }
                    ButtonCell(Words.MAP, accent) { nav.fallback() }
                }
                MicRow(false, accent)
            }
            else -> {
                val start = nav.page * NavPick.PAGE_SIZE
                val focus = nav.focusedIndex
                val scroll = key(nav.page, nav.query) { rememberScrollState() }
                LaunchedEffect(scroll.isScrollInProgress) {
                    if (scroll.isScrollInProgress && nav.routeSeconds > 0) nav.pause()
                }
                Column(Modifier.weight(1f, fill = false)
                    .selectableGroup()
                    .verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    nav.items.drop(start).take(NavPick.PAGE_SIZE).forEachIndexed { i, hit ->
                        val index = start + i
                        val focused = index == focus
                        Row(Modifier.fillMaxWidth().clip(Round)
                            .background(if (focused) accent.copy(alpha = .12f) else Wash)
                            .then(if (focused) Modifier.border(1.4.dp, accent.copy(alpha = .8f), Round) else Modifier)
                            .selectable(selected = focused, role = Role.RadioButton) { nav.preselect(index) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(34.dp).clip(CircleShape).background(if (focused) accent else Wash), Alignment.Center) {
                                Line((index + 1).toString(), 18, if (focused) Ink else Color.White, true)
                            }
                            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                val name = buildAnnotatedString {
                                    append(hit.name)
                                    NavPickText.suffixStart(nav.query, hit.name)?.let {
                                        addStyle(SpanStyle(color = accent), it, length)
                                    }
                                }
                                Text(name, color = Color.White, fontSize = 18.sp, lineHeight = 23.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Line(NavPickText.distance(hit.dist) + hit.addr.removePrefix(area).ifBlank { "查看位置" },
                                    14, Dim, lines = 2)
                            }
                        }
                    }
                }
                MicRow(false, accent)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (nav.routeSeconds > 0) ButtonCell("暂停计时") { nav.pauseByUser() }
                    else ButtonCell("读出选项") { nav.readPage() }
                    if (nav.pages > 1) ButtonCell(if (nav.page == 0) "下一页" else "上一页") { nav.listPage(1 - nav.page) }
                    ButtonCell(NavChoiceRules.CONFIRM_ROUTE, accent, nav.routeSeconds) { nav.confirmRoute(focus) }
                }
            }
        }
    }
}

@Composable
private fun MicRow(confirm: Boolean, accent: Color) {
    val mic = NavPick.mic
    val count = NavPick.seconds > 0
    val available = !count && (mic == NavMic.IDLE || mic == NavMic.UNAVAILABLE)
    val color = if (mic == NavMic.REPLY || count && mic != NavMic.LISTENING) Dim else accent
    val label = if (NavPick.items.isEmpty() && (available || mic == NavMic.LISTENING))
        (if (available) "点此说" else "正在听，说") + "“重新查找”或“用地图搜索”"
        else if (NavPick.routeSeconds > 0) when (mic) {
            NavMic.LISTENING -> "正在听，说“等等”可暂停"
            NavMic.IDLE, NavMic.UNAVAILABLE -> "点此说话，或等待预览路线"
            else -> "倒计时结束后预览路线"
        }
        else NavPickText.voice(mic, confirm, count)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(Round)
        .then(if (available) Modifier.background(accent.copy(alpha = 0.09f))
            .clickable(onClickLabel = "继续语音选点") { NavPick.resumeVoice() } else Modifier)
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        if (available || mic == NavMic.LISTENING) {
            Icon(Icons.Rounded.Mic, null, tint = color, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(7.dp))
        }
        Line(label, 14, color, lines = 2)
    }
}
