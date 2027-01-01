package com.example.carlauncher.ui

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.data.CarBt
import com.example.carlauncher.scene.*
import com.example.carlauncher.theme.LocalTokens
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ScenePage { DAILY, CUSTOM, HISTORY }

@Composable
internal fun SceneSettings(scroll: ScrollState) {
    val t = LocalTokens.current
    val events = SceneEvent.values()
    var expanded by remember { mutableStateOf<Pair<SceneEvent, Int>?>(null) }
    var focus by remember { mutableStateOf<Pair<SceneEvent, Int>?>(null) }
    var page by remember { mutableStateOf(ScenePage.DAILY) }
    fun go(dest: ScenePage, event: SceneEvent? = null) {
        expanded = event?.let { e ->
            val all = SceneAssistant.all(e)
            val slot = all.indexOfFirst { it.enabled }.takeIf { it >= 0 } ?: if (all.size > 1) 1 else 0
            e to slot
        }
        focus = expanded
        page = dest
    }
    androidx.activity.compose.BackHandler(enabled = page != ScenePage.DAILY) { go(ScenePage.DAILY) }
    LaunchedEffect(page) { scroll.scrollTo(0) }
    DisposableEffect(page) {
        if (page == ScenePage.CUSTOM) SceneAssistant.diagnostics(true)
        onDispose { SceneAssistant.diagnostics(false) }
    }
    val paused = SceneAssistant.isPaused()
    val count = events.sumOf { event -> SceneAssistant.all(event).count { it.enabled } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val narrow = maxWidth < 500.dp
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(when (page) {
                ScenePage.DAILY -> "场景助手"
                ScenePage.CUSTOM -> "自定义规则"
                ScenePage.HISTORY -> "执行记录"
            }, color = t.textPrimary,
                fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            val note = when {
                page == ScenePage.HISTORY -> "仅本机 · 最近 ${SceneRecord.LIMIT} 条"
                paused -> if (SceneAssistant.paused) "自动执行已暂停" else "今天已暂停"
                page == ScenePage.CUSTOM -> "已启用 $count 条规则"
                else -> ""
            }
            if (note.isNotEmpty()) Text(note, color = t.textSecondary, fontSize = 13.sp)
        }
        if (page == ScenePage.DAILY) {
          if (paused || count > 0 || SceneHabits.mode != Learning.OFF || SceneTips.learning || SceneTips.saved.isNotEmpty()) {
            TextButton(onClick = { SceneAssistant.pauseAutomation(!paused) }) {
                Text(if (paused) "恢复" else "暂停", color = t.accent, fontSize = 15.sp)
            }
          }
          TextButton(onClick = { go(ScenePage.HISTORY) }) {
            Icon(Icons.Rounded.History, "执行记录", tint = t.textSecondary, modifier = Modifier.size(20.dp))
            if (!narrow) Text(" 执行记录", color = t.textSecondary, fontSize = 15.sp)
          }
          TextButton(onClick = { go(ScenePage.CUSTOM) }) {
            Icon(Icons.Rounded.Tune, "自定义规则", tint = t.accent, modifier = Modifier.size(19.dp))
            if (!narrow) Text(" 自定义", color = t.accent, fontSize = 15.sp)
          }
        } else {
          TextButton(onClick = { go(ScenePage.DAILY) }) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = t.accent, modifier = Modifier.size(19.dp))
            Text(" 返回", color = t.accent, fontSize = 15.sp)
          }
        }
      }
    }
    Spacer(Modifier.height(6.dp))
    if (page == ScenePage.HISTORY) {
        SceneHistory()
        return
    }
    if (paused) {
        Text("已暂停自动操作和习惯学习。试运行仍会执行，恢复时不补做错过的动作。",
            color = t.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(bottom = 12.dp))
    }
    if (page == ScenePage.DAILY) {
        SceneAccessGuide()
        SceneDaily(scroll) { event -> go(ScenePage.CUSTOM, event) }
        return
    }
    SceneTools()
    val ordered = (listOfNotNull(focus?.first, SceneEvent.BOARD) + events).distinct()
    for (event in ordered) {
        val all = SceneAssistant.all(event)
        for (index in all.indices.sortedBy { if (focus == (event to it)) 0 else 1 }) {
            val rule = all[index]
            key(event, index) {
                val open = expanded == (event to index)
                SceneCard(event, index, rule, open, { expanded = if (open) null else event to index },
                    { next -> expanded = next?.let { event to it } })
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun SceneHistory() {
    val t = LocalTokens.current
    val history = SceneAssistant.history
    if (history.isEmpty()) {
        Text("暂无记录。点开一条场景，选择动作后可试运行。", color = t.textSecondary,
            fontSize = 15.sp, modifier = Modifier.padding(vertical = 18.dp))
        return
    }
    var confirm by remember { mutableStateOf(false) }
    val format = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    history.forEach { item ->
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.surface).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.event.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    color = t.textPrimary, modifier = Modifier.weight(1f))
                Text(if (item.manual) "试运行" else "自动", color = t.accent, fontSize = 13.sp)
                Spacer(Modifier.width(10.dp))
                Text(format.format(Date(item.at)), fontSize = 13.sp, color = t.textSecondary)
            }
            Spacer(Modifier.height(5.dp))
            Text(item.message, fontSize = 14.sp, color = t.textSecondary)
        }
        Spacer(Modifier.height(8.dp))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (confirm) TextButton(onClick = { confirm = false }) { Text("取消", color = t.textSecondary) }
        TextButton(onClick = { if (confirm) SceneAssistant.clearHistory() else confirm = true }) {
            Text(if (confirm) "确认清空记录" else "清空记录", color = t.accent)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SceneCard(event: SceneEvent, index: Int, rule: SceneRule, open: Boolean,
                      onExpand: () -> Unit, select: (Int?) -> Unit) {
    val t = LocalTokens.current
    val running = SceneAssistant.running(event)
    val deadline = SceneAssistant.deadline(event)
    val active = rule.enabled && !SceneAssistant.isPaused()
    val icon = when (event) {
        SceneEvent.BOOT -> Icons.Rounded.PowerSettingsNew
        SceneEvent.WAKE -> Icons.Rounded.WbSunny
        SceneEvent.CONNECT -> Icons.Rounded.BluetoothConnected
        SceneEvent.DISCONNECT -> Icons.Rounded.BluetoothDisabled
        SceneEvent.NAV_START -> Icons.Rounded.Navigation
        SceneEvent.NAV_END -> Icons.Rounded.Flag
        SceneEvent.BOARD -> Icons.Rounded.DirectionsCar
        SceneEvent.DEPART -> Icons.Rounded.Speed
        SceneEvent.TRIP_END -> Icons.Rounded.LocalParking
    }
    val shape = RoundedCornerShape(18.dp)
    val request = remember { BringIntoViewRequester() }
    var cardHeight by remember { mutableIntStateOf(0) }
    val peek = with(LocalDensity.current) { 280.dp.toPx() }
    LaunchedEffect(open) {
        if (open) {
            withFrameNanos { }
            val height = if (cardHeight > peek * 1.5f) peek else cardHeight.toFloat()
            request.bringIntoView(Rect(0f, 0f, 1f, height))
        }
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(request).onSizeChanged { cardHeight = it.height }
        .clip(shape).background(t.surface)
        .then(if (open) Modifier.border(1.dp, t.accent.copy(alpha = .45f), shape) else Modifier)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 78.dp).clickable(onClick = onExpand)
            .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp))
                .background(t.accent.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = t.accent, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(event.title + if (index == 0) "" else " · 时段 $index", color = t.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
                Text(SceneAction.values().filter { it in rule.actions }.joinToString(" · ") { it.title }.ifBlank { "请选择动作" },
                    color = if (active) t.accent else t.textSecondary,
                    fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val summary = rule.limits()
                if (summary.isNotEmpty() && !open) Text(summary, color = t.textSecondary, fontSize = 13.sp)
            }
            Switch(rule.enabled, { SceneAssistant.save(event, rule.copy(enabled = it), index) },
                modifier = Modifier.semantics { contentDescription = event.title + "自动执行" },
                enabled = rule.actions.isNotEmpty() && (!running || deadline != null), colors = SwitchDefaults.colors(
                    checkedTrackColor = t.accent, checkedThumbColor = t.surface,
                    uncheckedTrackColor = t.textSecondary.copy(alpha = .14f),
                    uncheckedThumbColor = t.textSecondary, uncheckedBorderColor = t.hairline))
            Spacer(Modifier.width(12.dp))
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = t.textSecondary)
        }
        if (deadline != null && SceneAssistant.selected(event) === rule) {
            var left by remember(deadline) { mutableLongStateOf(deadline - SystemClock.elapsedRealtime()) }
            LaunchedEffect(deadline) {
                while (left > 0) {
                    delay((left - 1) % 1000 + 1)
                    left = deadline - SystemClock.elapsedRealtime()
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (left > 0) "${(left + 999) / 1000} 秒后执行" else "正在检查条件",
                    color = t.accent, modifier = Modifier.weight(1f), fontSize = 14.sp)
                TextButton(onClick = { SceneAssistant.cancel(event) }) { Text("取消本次", color = t.accent) }
            }
        }
        if (open) SceneEditor(event, index, rule, running, select)
    }
}

private enum class SceneCondition(val title: String) {
    PHONE("手机已连接"), NO_NAV("未在导航")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SceneEditor(event: SceneEvent, index: Int, rule: SceneRule, running: Boolean, select: (Int?) -> Unit) {
    fun save(next: SceneRule) = SceneAssistant.save(event, next, index)
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val last = SceneAssistant.history.firstOrNull { it.event == event }
    val format = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    var options by remember { mutableStateOf(index > 0) }
    val optionEnd = remember { BringIntoViewRequester() }
    LaunchedEffect(options) {
        if (options) {
            withFrameNanos { }
            optionEnd.bringIntoView()
        }
    }
    val phone by CarBt.state.collectAsState()
    val detail = when {
        event.isPhone || rule.requirePhone -> event.detail + when {
            phone < 0 -> " · 车机蓝牙状态不可用"
            CarBt.isConnected(phone) -> " · 手机已连接"
            else -> " · 手机未连接"
        }
        event.isNavigation -> event.detail + " · 导航演示不会触发"
        else -> event.detail
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(t.hairline))
        Text(detail, color = t.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(vertical = 10.dp))
        val hints = sceneNeeds(ctx, event, rule.actions, rule.requirePhone)
        if (hints.isNotEmpty()) Text(hints.joinToString(" · "), color = t.accent, fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 8.dp))
        val actions = SceneAction.values().filter(event::accepts)
        Choices(actions, if (actions.size == 9) 3 else 4, { it.title }, { it in rule.actions }, !running) {
            save(rule.copy(actions = event.toggle(rule.actions, it)))
        }
        if (event == SceneEvent.NAV_START && rule.reversible) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp))
                .background(t.accent.copy(alpha = .07f))
                .clickable(enabled = !running) { save(rule.copy(restoreTrip = !rule.restoreTrip)) }
                .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("导航结束后智能恢复", color = t.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    val hints = listOfNotNull(
                        if (SceneAction.PAUSE in rule.actions) "只续播助手暂停的原曲" else null,
                        if (SceneAction.LYRICS_OFF in rule.actions) "临时隐藏歌词，不改个人设置" else null
                    )
                    Text(hints.joinToString(" · ") + "。途中手动调整优先。", color = t.textSecondary, fontSize = 13.sp)
                }
                Switch(checked = rule.restoreTrip, onCheckedChange = {
                    save(rule.copy(restoreTrip = it))
                }, enabled = !running, modifier = Modifier.semantics { contentDescription = "导航结束后智能恢复" },
                    colors = SwitchDefaults.colors(checkedTrackColor = t.accent, checkedThumbColor = t.surface))
            }
        }
        val hint = when {
            event == SceneEvent.NAV_END && SceneTrip.start(SceneAssistant.rule(SceneEvent.NAV_START))
                ?.let { trip -> rule.actions.any(trip::protects) } == true ->
                "已启用导航智能恢复。恢复时会跳过对应的继续音乐或显示歌词，保留手动调整。"
            SceneAction.RESTORE in rule.actions && event == SceneEvent.WAKE ->
                "息屏前在播放才续播。已切歌、换音源或手动暂停时跳过。"
            SceneAction.RESTORE in rule.actions -> {
                val off = SceneAssistant.rule(SceneEvent.DISCONNECT)
                if (off.enabled && SceneAction.PAUSE in off.actions)
                    "15 分钟内重连，只续播断开时由助手暂停的音乐。"
                else "需同时启用「手机已断开 → 暂停音乐」，才能在重连后按需续播。"
            }
            else -> null
        }
        if (hint != null) Text(hint, fontSize = 13.sp, color = t.textSecondary, modifier = Modifier.padding(top = 9.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { options = !options },
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Schedule, null, tint = t.textSecondary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("时段、延时与条件", fontSize = 14.sp, color = t.textPrimary)
            Spacer(Modifier.width(12.dp))
            Text(rule.limits().ifEmpty { "触发后立即执行" }, fontSize = 13.sp,
                color = t.textSecondary, modifier = Modifier.weight(1f))
            Icon(if (options) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = t.textSecondary)
        }
        if (options) {
            SceneClock(rule.time, !running) { time -> save(rule.copy(time = time)) }
            Text("触发后额外等待", fontSize = 13.sp, color = t.textSecondary, modifier = Modifier.padding(bottom = 7.dp))
            Choices(SceneRule.delays, 5, { if (it == 0) "立即" else "$it 秒" }, { it == rule.delaySeconds }, !running, 84) {
                save(rule.copy(delaySeconds = it))
            }
            Text("执行时须满足所选条件", fontSize = 13.sp, color = t.textSecondary, modifier = Modifier.padding(vertical = 8.dp))
            val conditions = listOfNotNull(if (!event.isPhone) SceneCondition.PHONE else null,
                if (!event.isNavigation) SceneCondition.NO_NAV else null)
            Choices(conditions, 2, { it.title }, { if (it == SceneCondition.PHONE) rule.requirePhone else rule.outsideNavigation }, !running) {
                save(if (it == SceneCondition.PHONE) rule.copy(requirePhone = !rule.requirePhone)
                    else rule.copy(outsideNavigation = !rule.outsideNavigation))
            }
            Spacer(Modifier.height(8.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(t.hairline))
        Row(Modifier.fillMaxWidth().bringIntoViewRequester(optionEnd).padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(when {
                    rule.actions.isEmpty() -> "至少选择一个动作才能启用"
                    rule.restoreTrip && rule.reversible || SceneAction.RESTORE in rule.actions ->
                        "试运行只预览智能动作，其余动作立即执行"
                    else -> "试运行将忽略开关、延时和条件，立即执行"
                },
                    color = t.textSecondary, fontSize = 13.sp)
                if (last != null) {
                    Text(format.format(Date(last.at)) + (if (last.manual) "  试运行 · " else "  自动 · ") + last.message,
                        fontSize = 13.sp, color = t.textPrimary, modifier = Modifier.padding(top = 4.dp))
                }
            }
            val canTest = rule.actions.isNotEmpty() && !running
            SceneSlotButton(event, index, rule, !running, select)
            TextButton(onClick = { SceneAssistant.test(ctx, event, rule) }, enabled = canTest) {
                Text(when {
                    SceneAssistant.deadline(event) != null -> "等待中"
                    running -> "执行中"
                    else -> "试运行"
                }, fontSize = 15.sp, color = if (canTest) t.accent else t.textTertiary)
            }
        }
    }
}

@Composable
internal fun <T> Choices(items: List<T>, maxColumns: Int, title: (T) -> String,
                        selected: (T) -> Boolean, enabled: Boolean, minWidth: Int = 144, onClick: (T) -> Unit) {
    val t = LocalTokens.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = ((maxWidth.value + 8) / (minWidth + 8)).toInt().coerceIn(1, maxColumns)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { item ->
                        val on = selected(item)
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (on) t.accent.copy(alpha = .16f) else t.textSecondary.copy(alpha = .08f))
                            .clickable(enabled = enabled) { onClick(item) }.heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            if (on) {
                                Icon(Icons.Rounded.Check, "已选", tint = t.accent, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(title(item), color = if (on) t.accent else t.textPrimary,
                                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
