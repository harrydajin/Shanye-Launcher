package com.shanoye.island

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 高德后台引导。第一眼看转向和距离，车道与倒计时独立显示，结束引导需二次点按。 */
@Composable
internal fun NavMidPanel(
    skin: IslandPalette,
    nav: IslandNav,
    trafficNowMs: Long,
    petMood: Int,
    petPulse: () -> Float,
    petRight: Boolean,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onTouch: () -> Unit,
    modifier: Modifier = Modifier,
    carSpeedKph: Float? = null,
    detailed: Boolean = true,
    cruiseMedia: IslandMedia? = null,
    cruiseLyrics: Boolean = false,
    voiceLine: String = "",
    listening: Boolean = false,
    level: Float = 0f
) {
    val modeLabel = NavMidLogic.modeLabel(nav, trafficNowMs)
    val primary = NavMidLogic.primaryText(nav, trafficNowMs)
    val secondary = NavMidLogic.secondaryText(nav, trafficNowMs)
    val guide2 = NavMidLogic.secondaryGuideText(nav)
    val headerSub = NavMidLogic.currentRoadText(nav)
    val dist = NavMidLogic.distanceText(nav)
    val lightSec = NavMidLogic.lightSeconds(nav, trafficNowMs)
    val lightArgb = TrafficUiLogic.colorArgb(nav.trafficColor)
    val lightColor = if (lightSec != null && lightArgb != 0L) Color(lightArgb.toInt()) else skin.accent
    val detail = if (detailed) NavMidLogic.detailInfo(nav, trafficNowMs, carSpeedKph) else NavMidDetail()
    val showDetail = detail.hasAny
    val lightsRaw = NavMidLogic.lightsText(nav)
    // 巡航态主文案可能本身就是“前方 N 个信号灯”，此时右上角不再重复
    val lights = if (lightsRaw.isNotBlank() && lightsRaw != primary) lightsRaw else ""
    val lanes = if (nav.active || nav.cruising) nav.lanes.take(12) else emptyList()
    val accent = skin.readableAccent
    val arrowDesc = turnActionLabel(nav.turnIcon).ifBlank { "转向" }

    val collapseNow by rememberUpdatedState(onCollapse)
    val expandNow by rememberUpdatedState(onExpand)
    val touchNow by rememberUpdatedState(onTouch)
    val swipeThresholdPx = with(LocalDensity.current) { 30.dp.toPx() }

    Box(
        modifier
            .fillMaxSize()
            .pointerInput(swipeThresholdPx) {
                var totalY = 0f
                detectVerticalDragGestures(
                    onDragStart = {
                        totalY = 0f
                        touchNow()
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        totalY += dragAmount
                    },
                    onDragEnd = {
                        if (totalY <= -swipeThresholdPx) {
                            collapseNow()
                        } else if (totalY >= swipeThresholdPx) {
                            expandNow()
                        }
                        totalY = 0f
                    },
                    onDragCancel = { totalY = 0f }
                )
            }
    ) {
        if (!nav.active) {
            CruiseContent(nav, trafficNowMs, skin, carSpeedKph, cruiseMedia, cruiseLyrics, onTouch, onExpand)
            return@Box
        }
        Column(
            Modifier
                .fillMaxSize()
                .clickNoRipple {
                    onTouch()
                    onExpand()
                }
                .padding(start = 15.dp, end = 15.dp, top = 7.dp, bottom = 6.dp)
        ) {
            Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!petRight) {
                    PetBadge(skin, Modifier.size(28.dp, 20.dp), mood = petMood, pulse = petPulse, calm = nav.active)
                    Spacer(Modifier.width(6.dp))
                }
                Text(modeLabel.ifBlank { "导航中" }, color = accent, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1)
                Spacer(Modifier.width(10.dp))
                Text(headerSub, color = skin.text2, fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (lights.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(lights, color = skin.text2, fontSize = 12.sp, maxLines = 1)
                }
                if (petRight) {
                    Spacer(Modifier.width(6.dp))
                    PetBadge(skin, Modifier.size(28.dp, 20.dp), mood = petMood, pulse = petPulse, calm = nav.active)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val short = maxHeight < 85.dp
                val roomForNext = primary.length <= 12 || maxHeight >= 111.dp
                val narrow = maxWidth < 425.dp
                val arrow = if (narrow || short) 36.dp else if (primary.length > 12) 44.dp else 52.dp
                val signalSize = minOf(if (narrow) 62.dp else 80.dp, maxHeight)
                val hasArrow = nav.active && turnActionLabel(nav.turnIcon).isNotBlank()
                val laneW = PanelLayout.guidanceLaneWidth(maxWidth.value, lanes.size,
                    arrow = if (hasArrow) arrow.value else 0f,
                    signal = if (lightSec != null) signalSize.value else 0f).dp
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    if (hasArrow) {
                        TurnArrowGlyph(code = nav.turnIcon, tint = skin.text,
                            modifier = Modifier.size(arrow).semantics { contentDescription = arrowDesc })
                        Spacer(Modifier.width(8.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                        if (dist.isNotBlank()) {
                            Text(dist, color = skin.text,
                                fontSize = when {
                                    narrow || short -> 21.sp
                                    NavCollapseLogic.nearTurn(nav) -> 33.sp
                                    else -> 29.sp
                                },
                                fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }
                        AutoFitPrimaryText(primary, skin.text, Modifier.fillMaxWidth(), short)
                        if (guide2.isNotBlank() && !short && !narrow && roomForNext) {
                            Text(guide2, color = skin.text2, fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (laneW > 0.dp) {
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.width(laneW), horizontalAlignment = Alignment.CenterHorizontally) {
                            MidLaneBlock(lanes, laneW.value, skin.text, accent, Modifier.fillMaxWidth().height(if (short) 42.dp else 55.dp))
                            if (!short) {
                                Spacer(Modifier.height(4.dp))
                                Text(if (lanes.any { it.advised } && laneW >= 58.dp) "推荐车道" else "车道",
                                    color = skin.text2, fontSize = 11.sp, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    if (lightSec != null) {
                        Spacer(Modifier.width(if (narrow) 8.dp else 14.dp))
                        MidLightBadge(lightSec, lightColor, skin.text, signalSize)
                    } else if (nav.active && lanes.isEmpty() && !narrow) {
                        val arrival = remember(nav.routeRemainSeconds, nav.destination) {
                            NavMidLogic.arrival(nav, System.currentTimeMillis())
                        }
                        if (arrival != null) {
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.width(1.dp).fillMaxHeight(.48f).background(skin.text.copy(alpha = .12f)))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.width(if (arrival.length > 5) 104.dp else 85.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(arrival, color = skin.text, fontWeight = FontWeight.Medium, maxLines = 1,
                                    fontSize = if (arrival.length > 5) 15.sp else 21.sp)
                                Text("预计到达", color = skin.text2, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
            if (showDetail) {
                NavMidDetailStrip(detail, skin)
                Spacer(Modifier.height(4.dp))
            }
            if (nav.active) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(skin.text.copy(alpha = .11f)))
                Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (nav.ending) {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp),
                            color = accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(NavFeedback.ENDING, color = accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    } else {
                        if (listening) {
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                                listOf(9, 18, 13, 21, 8).forEach { amplitude ->
                                    Box(Modifier.width(3.dp).height((5 + level.coerceIn(0f, 1f) * amplitude).dp)
                                        .clip(CircleShape).background(accent))
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(voiceLine.ifBlank { secondary }, color = if (voiceLine.isBlank()) skin.text2 else accent,
                            fontSize = if (voiceLine.isBlank()) 12.5.sp else 14.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        EndGuidanceButton(nav.destination, skin.text, onTouch)
                    }
                }
            }
        }
    }
}

@Composable
private fun EndGuidanceButton(destination: String, ink: Color, onTouch: () -> Unit) {
    val context = LocalContext.current
    var confirming by remember(destination) { mutableStateOf(false) }
    LaunchedEffect(confirming, destination) {
        if (confirming) {
            delay(3500)
            confirming = false
        }
    }
    Box(Modifier.height(42.dp).width(88.dp).clickNoRipple {
        onTouch()
        if (confirming) HostBridge.endGuidance(context)
        confirming = !confirming
    }, contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(31.dp).clip(RoundedCornerShape(50))
            .background(if (confirming) Color(0xFFB83843) else ink.copy(alpha = .065f)),
            contentAlignment = Alignment.Center) {
            Text(if (confirming) "确认结束" else "结束导航", color = if (confirming) Color.White else ink.copy(alpha = .86f),
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** 保留距离和下一转向空间，长路名最多显示两行。 */
@OptIn(ExperimentalTextApi::class)
@Composable
private fun AutoFitPrimaryText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    short: Boolean = false
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val maxWpx = constraints.maxWidth
        val fit = remember(text, maxWpx, measurer, short) {
            if (maxWpx <= 0) return@remember 14f to 2
            fun fits(fontSize: Float, maxLines: Int): Boolean {
                val style = TextStyle(
                    fontSize = fontSize.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = (fontSize + 3f).sp
                )
                val result = measurer.measure(
                    text = AnnotatedString(text),
                    style = style,
                    maxLines = maxLines,
                    softWrap = true,
                    constraints = Constraints(maxWidth = maxWpx)
                )
                return !result.hasVisualOverflow && result.lineCount <= maxLines
            }
            val lines = if (short) 1 else 2
            var fs = if (short) 14f else 17f
            while (fs > 13f) {
                if (fits(fs, lines)) return@remember fs to lines
                fs -= 1f
            }
            13f to lines
        }
        Text(
            text = text,
            color = color,
            fontSize = fit.first.sp,
            lineHeight = (fit.first + 3f).sp,
            fontWeight = FontWeight.Bold,
            maxLines = fit.second,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** 颜色和底纹共同标示推荐车道，保留每个车道的真实顺序与方向。 */
@Composable
internal fun MidLaneBlock(lanes: List<IslandLane>, blockWidthDp: Float, ink: Color, accent: Color, modifier: Modifier = Modifier) {
    val count = lanes.size.coerceAtLeast(1)
    val slot = blockWidthDp / count
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        lanes.forEach { lane ->
            val advised = lane.advised && laneDirs(lane.icon).isNotEmpty()
            val tint = if (advised) Color.White else ink.copy(alpha = .65f)
            Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = if (slot > 22f) 1.5.dp else .5.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (advised) Color(0xFF266CDB) else ink.copy(alpha = .07f)),
                contentAlignment = Alignment.Center) {
                when (lane.icon) {
                    21, 23 -> Text(if (lane.icon == 21) "公交" else "可变", color = tint,
                        fontSize = if (slot >= 25f) 10.sp else 7.sp, maxLines = if (slot >= 18f) 1 else 2)
                    else -> LaneGlyph(code = lane.icon, tint = tint, glow = false, glowColor = accent,
                        modifier = Modifier.size(minOf(36f, slot * .88f).dp))
                }
                if (advised) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp)
                    .fillMaxWidth(.5f).height(2.dp).background(Color.White, RoundedCornerShape(50)))
            }
        }
    }
}

/** 详细模式底部详情条：按已有数据动态出现，三项全缺时外层不渲染、不占高度。 */
@Composable
private fun NavMidDetailStrip(detail: NavMidDetail, skin: IslandPalette) {
    Row(
        Modifier.fillMaxWidth().height(30.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (detail.hasSpeed) {
            SpeedCluster(detail, skin)
        }
        if (detail.cameraText.isNotBlank()) {
            CameraChip(detail.cameraText, skin)
        }
        if (detail.trafficText.isNotBlank()) {
            TrafficDetailChip(detail, skin, Modifier.weight(1f))
        }
    }
}

@Composable
internal fun SpeedCluster(detail: NavMidDetail, skin: IslandPalette) {
    val shape = RoundedCornerShape(9.dp)
    val warn = if (skin.dark) Color(0xFFF87171) else Color(0xFFDC2626)
    Row(
        Modifier
            .height(30.dp)
            .clip(shape)
            .background(skin.card)
            .border(1.dp, skin.outline.copy(alpha = 0.6f), shape)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (detail.speedKph != null) {
            Text("车速", color = skin.text2, fontSize = 9.5.sp, maxLines = 1)
            Spacer(Modifier.width(4.dp))
            Text(
                text = "${detail.speedKph}",
                color = if (detail.overLimit) warn else skin.text,
                fontSize = 19.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.width(2.dp))
            Text(
                "km/h",
                color = skin.text2,
                fontSize = 9.sp,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(bottom = 1.dp)
            )
        }
        if (detail.speedLimitKph != null) {
            if (detail.speedKph != null) Spacer(Modifier.width(7.dp))
            Text("限速", color = skin.text2, fontSize = 9.5.sp, maxLines = 1)
            Spacer(Modifier.width(4.dp))
            SpeedLimitSign(detail.speedLimitKph, detail.overLimit, warn)
        }
    }
}

/** 红圈白底限速牌；超速时数字与边框改用告警红。 */
@Composable
private fun SpeedLimitSign(limit: Int, overLimit: Boolean, warn: Color) {
    Box(
        Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(Color(0xFFF8FAFC))
            .border(2.dp, if (overLimit) warn else Color(0xFFDC2626), CircleShape)
            .semantics { contentDescription = "限速 $limit" },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "$limit",
            color = Color(0xFF111827),
            fontSize = if (limit >= 100) 9.sp else 11.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** 电子眼提示胶囊：红描边 + 红点，文本由 NavMidLogic 按类型/距离/限速组合。 */
@Composable
private fun CameraChip(text: String, skin: IslandPalette) {
    val shape = RoundedCornerShape(9.dp)
    val amber = if (skin.dark) Color(0xFFFFBC51) else Color(0xFFAF6400)
    val fg = if (skin.dark) Color(0xFFFFD795) else Color(0xFF794000)
    Row(
        Modifier
            .height(30.dp)
            .clip(shape)
            .background(amber.copy(alpha = if (skin.dark) 0.12f else 0.08f))
            .border(1.dp, amber.copy(alpha = 0.32f), shape)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(amber))
        Spacer(Modifier.width(5.dp))
        Text(
            text = text,
            color = fg,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** 路况详情：有分段时显示“文案 + 分段彩条”，无分段退回纯文字胶囊。 */
@Composable
private fun TrafficDetailChip(detail: NavMidDetail, skin: IslandPalette, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier
            .height(30.dp)
            .clip(shape)
            .background(skin.card)
            .border(1.dp, skin.outline.copy(alpha = 0.6f), shape)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (detail.trafficSegments.isNotEmpty()) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = detail.trafficText,
                    color = skin.text2,
                    fontSize = 10.sp,
                    lineHeight = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(50))
                        .background(skin.track)
                ) {
                    detail.trafficSegments.forEach { seg ->
                        Box(
                            Modifier
                                .weight(seg.distanceM.coerceAtLeast(1).toFloat())
                                .fillMaxHeight()
                                .background(trafficSegmentColor(seg.congestion))
                        )
                    }
                }
            }
        } else {
            Text(
                text = detail.trafficText,
                color = skin.text2,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun trafficSegmentColor(wire: String): Color = when (wire.trim().lowercase()) {
    "clear" -> Color(0xFF22C55E)
    "slow" -> Color(0xFFF59E0B)
    "congested" -> Color(0xFFEF4444)
    "severe" -> Color(0xFFB91C1C)
    else -> Color(0xFF64748B)
}

/** 秒数始终使用高德原始灯色，不绘制缺少周期依据的进度。 */
@Composable
internal fun MidLightBadge(seconds: Int, color: Color, ink: Color, diameter: androidx.compose.ui.unit.Dp) {
    val size = diameter.value
    val signal = lerp(color, ink, .18f)
    Box(Modifier.size(diameter).semantics { contentDescription = "信号灯剩余 $seconds 秒" }
        .background(color.copy(alpha = .16f), CircleShape)
        .border(2.5.dp, signal, CircleShape), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(seconds.toString(), color = ink, fontWeight = FontWeight.Bold,
                fontSize = (size * if (seconds > 99) .33f else .4f).sp,
                lineHeight = (size * .43f).sp, maxLines = 1, softWrap = false)
            Text("秒", color = ink.copy(alpha = .86f), fontSize = (size * .15f).sp,
                lineHeight = (size * .18f).sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}
