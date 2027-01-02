package com.shanoye.island

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 设置页明示的静态示例。没有媒体命令、位置或导航副作用。 */
@Composable
internal fun CruiseExample(dark: Boolean, lyrics: Boolean) {
    val skin = if (dark) darkBase() else lightBase()
    val example = remember {
        IslandNav(cruising = true, lanes = listOf(IslandLane(1, 1), IslandLane(2, 0, true),
            IslandLane(3, 0, true), IslandLane(4, 4)), trafficColor = "red", trafficSeconds = 18,
            trafficUpdatedAt = 1000L, limitedSpeed = 60, curSpeed = 43, cameraDist = 300,
            cameraType = 1015)
    }
    val song = remember {
        IslandMedia(available = true, isPlaying = true, title = "栖湖的清晨", artist = "山野",
            lyric = "风过湖面，山色渐明", receivedAtElapsedMs = 0L)
    }
    Text("布局示例 · 非实时数据", color = skin.text2, fontSize = 12.sp)
    Spacer(Modifier.height(6.dp))
    Box(Modifier.widthIn(max = 600.dp).fillMaxWidth().height(140.dp).clip(RoundedCornerShape(20.dp))
        .background(if (dark) Color(0xFF152238) else Color(0xFFE7EFF9))) {
        CruiseContent(example, 1000L, skin, null, song, lyrics, {}, {}, preview = true)
    }
    Spacer(Modifier.height(10.dp))
    Text("车道、灯色和秒数取决于高德实际提供的数据。蓝色标出推荐车道，没有推荐时不高亮。上滑可收起。",
        color = skin.text2, fontSize = 12.sp, lineHeight = 18.sp)
    Spacer(Modifier.height(12.dp))
}

@Composable
internal fun CruiseContent(
    nav: IslandNav, now: Long, skin: IslandPalette, speed: Float?, media: IslandMedia?,
    lyrics: Boolean, onTouch: () -> Unit, onExpand: () -> Unit, preview: Boolean = false
) {
    val ctx = LocalContext.current
    val detail = NavMidLogic.detailInfo(nav, now, speed.takeIf { nav.cruising })
    val lanes = nav.lanes.take(12)
    val signal = NavMidLogic.lightLabel(nav, now)
    val seconds = NavMidLogic.lightSeconds(nav, now)
    val signalColor = TrafficUiLogic.colorArgb(nav.trafficColor).takeIf { it != 0L }
        ?.let { Color(it.toInt()) } ?: skin.readableAccent
    val tap = if (preview) Modifier else Modifier.clickNoRipple { onTouch(); onExpand() }
    Row(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().then(tap), contentAlignment = Alignment.Center) {
            val narrow = maxWidth < 242.dp
            val dotSize = if (narrow) 44.dp else 56.dp
            val count = if (nav.remainTrafficLights > 0) NavMidLogic.lightsText(nav) else ""
            val road = detail.trafficText
            val mainInfo = lanes.isNotEmpty() || signal.isNotEmpty() || count.isNotEmpty()
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("巡航", color = skin.readableAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(10.dp))
                    val header = when {
                        signal.isNotBlank() && count.isNotBlank() && !narrow -> "$signal  ·  $count"
                        signal.isNotBlank() -> signal
                        count.isNotBlank() && lanes.isNotEmpty() -> count
                        else -> ""
                    }
                    Text(header, color = skin.text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (mainInfo) {
                    Row(Modifier.fillMaxWidth().height(dotSize), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (lanes.isNotEmpty()) {
                            BoxWithConstraints(Modifier.weight(1f)) {
                                MidLaneBlock(lanes, maxWidth.value, skin.text, skin.readableAccent,
                                    Modifier.fillMaxWidth().height(if (narrow) 39.dp else 47.dp))
                            }
                        }
                        if (signal.isNotBlank()) {
                            if (seconds != null) MidLightBadge(seconds, signalColor, skin.text, dotSize)
                            else Box(Modifier.size(dotSize).background(signalColor.copy(alpha = .16f), CircleShape),
                                contentAlignment = Alignment.Center) {
                                Box(Modifier.size(25.dp).background(signalColor, CircleShape))
                            }
                        } else if (lanes.isEmpty()) {
                            Text(count, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = skin.text, maxLines = 1)
                        }
                        if (lanes.isEmpty() && signal.isNotEmpty() && detail.hasSpeed) SpeedCluster(detail, skin)
                    }
                }
                val speedBelow = detail.hasSpeed && (lanes.isNotEmpty() || signal.isEmpty())
                if (speedBelow || detail.cameraText.isNotBlank() || road.isNotBlank()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (speedBelow) SpeedCluster(detail, skin)
                        val info = listOf(detail.cameraText, road).filter(String::isNotBlank).joinToString("  ·  ")
                        if (info.isNotBlank()) Text(info, color = skin.text, fontSize = 13.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        if (media != null) {
            Box(Modifier.padding(horizontal = 12.dp).width(1.dp).fillMaxHeight(.78f).background(skin.outline))
            val line = CruisePolicy.lyric(media, lyrics)
            val song = listOf(media.title, media.artist).filter(String::isNotBlank).joinToString(" · ")
            Column(Modifier.weight(.85f).fillMaxHeight(), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.fillMaxWidth().then(tap),horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (line.isEmpty()) media.artist.ifBlank { media.appName } else song,
                        color = skin.text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(line.ifBlank { media.title }, color = skin.text, fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    @Composable fun key(icon: ImageVector, label: String, action: String, main: Boolean = false) {
                        val shape = Modifier.size(44.dp).clip(CircleShape)
                        val button = if (preview) shape else shape.clickNoRipple { onTouch(); HostBridge.cmd(ctx, action) }
                        Box(button, contentAlignment = Alignment.Center) {
                            if (main) Box(Modifier.size(37.dp).background(skin.readableAccent.copy(alpha=.15f), CircleShape))
                            Icon(icon, label, Modifier.size(if (main) 26.dp else 23.dp),
                                tint = if (main) skin.readableAccent else skin.text)
                        }
                    }
                    key(Icons.Rounded.SkipPrevious, "上一首", HostBridge.CMD_PREV)
                    key(if (media.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (media.isPlaying) "暂停" else "播放", HostBridge.CMD_TOGGLE, true)
                    key(Icons.Rounded.SkipNext, "下一首", HostBridge.CMD_NEXT)
                }
            }
        }
    }
}
