package com.example.carlauncher.ui

import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.scene.*
import com.example.carlauncher.theme.LocalTokens
import java.time.LocalDate

@Composable
private fun DailySwitch(on: Boolean) {
    val t = LocalTokens.current
    Switch(on, onCheckedChange = null, colors = SwitchDefaults.colors(
        checkedTrackColor = t.accent, checkedThumbColor = t.onAccent,
        uncheckedTrackColor = t.textSecondary.copy(alpha = .14f),
        uncheckedThumbColor = t.textSecondary, uncheckedBorderColor = t.hairline))
}

@Composable
private fun GoalCard(goal: SceneGoal, modifier: Modifier, edit: (SceneEvent) -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val state = SceneAssistant.goalState(goal)
    val on = state == GoalState.ON
    val custom = state == GoalState.CUSTOM
    val shape = RoundedCornerShape(16.dp)
    val icon = when (goal) {
        SceneGoal.WAKE -> Icons.Rounded.PlayCircle
        SceneGoal.PHONE -> Icons.Rounded.BluetoothDisabled
        SceneGoal.NAV_MUSIC -> Icons.Rounded.Navigation
        SceneGoal.LYRICS -> Icons.Rounded.Lyrics
        SceneGoal.DRIVE -> Icons.Rounded.DirectionsCar
        SceneGoal.NIGHT -> Icons.Rounded.DarkMode
    }
    val interaction = if (custom) Modifier.clickable { edit(SceneAssistant.editorFor(goal)) }
    else Modifier.toggleable(on, role = Role.Switch) { value ->
        val message = SceneAssistant.setGoal(goal, value)
        val needs = if (value && SceneAssistant.goalState(goal) == GoalState.ON)
            sceneNeeds(ctx,goal.event,setOfNotNull(goal.action),false) else emptyList()
        if (needs.isNotEmpty()) Toast.makeText(ctx, needs.joinToString(" · "),Toast.LENGTH_LONG).show()
        else if ((SceneAssistant.goalState(goal) == GoalState.ON) != value || value &&
            (SceneAssistant.isPaused() || goal == SceneGoal.LYRICS || goal == SceneGoal.DRIVE))
            Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
    }
    Row(modifier.clip(shape).background(t.surface)
        .then(if (on) Modifier.border(1.dp, t.accent.copy(alpha = .44f), shape) else Modifier)
        .then(interaction).heightIn(min = 76.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (on) t.accent else t.textSecondary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(goal.title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = t.textPrimary)
            Spacer(Modifier.height(3.dp))
            Text(if (custom) "已有自定义规则，点此查看" else goal.detail, color = t.textSecondary, fontSize = 13.sp)
        }
        Spacer(Modifier.width(6.dp))
        if (custom) Icon(Icons.Rounded.ChevronRight, null, tint = t.textSecondary) else DailySwitch(on)
    }
}

private val hints = listOf(
    "每天上车都先打开地图？" to "开启上车学习，照常从山野点开地图。形成规律后，小野会问你要不要自动打开。",
    "下班时提醒你回家" to "对小野说「工作日下午五点以后上车，提醒我回家」，再说「确认保存」。",
    "想临时停用一天？" to "说「今天先不要执行」，明天就会自动恢复。",
    "想知道刚才为什么没执行？" to "点右上角「执行记录」，可以查看执行结果和跳过原因。",
    "周末和工作日的习惯不同？" to "小野会分开学习。比如周一到周五早上打开地图，周末早上换张壁纸。"
)

@Composable
private fun SmallHint() {
    val t = LocalTokens.current
    var pos by remember { mutableIntStateOf((LocalDate.now().toEpochDay() % hints.size).toInt()) }
    val index = if (SceneTips.learning && pos == 0) 1 else pos
    val (title, detail) = hints[index]
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.surface)
        .background(Brush.horizontalGradient(listOf(t.accent.copy(alpha = .10f), t.accent.copy(alpha = .02f))))
        .heightIn(min = 76.dp).padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Lightbulb, "小技巧", tint = t.accent, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = t.textPrimary)
            Spacer(Modifier.height(3.dp))
            Text(detail, color = t.textSecondary, fontSize = 14.sp)
        }
        TextButton(onClick = { pos = (index + 1) % hints.size }) {
            Icon(Icons.Rounded.Refresh, null, tint = t.accent, modifier = Modifier.size(18.dp))
            Text(" 换一条", color = t.accent)
        }
    }
}

@Composable
internal fun SceneOffer(offer: RoutineOffer) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    LaunchedEffect(offer) { SceneTips.shown(offer) }
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.surface)
        .background(t.accent.copy(alpha = .09f)).padding(horizontal = 14.dp, vertical = 8.dp)) {
        val narrow = maxWidth < 590.dp
        val controls = @Composable {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { SceneTips.ignore(offer) }) {
                    Text("不再建议", color = t.textSecondary)
                }
                Button(onClick = {
                    Toast.makeText(ctx, SceneTips.adopt(offer), Toast.LENGTH_SHORT).show()
                }, colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent)) {
                    Text("下次自动执行", fontWeight = FontWeight.Medium)
                }
            }
        }
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lightbulb, null, tint = t.accent, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(offer.reason, color = t.textPrimary, fontWeight = FontWeight.Medium, fontSize = 16.sp)
                    Text(offer.suggestion, color = t.textSecondary, fontSize = 14.sp)
                }
                if (!narrow) controls()
            }
            if (narrow) controls()
        }
    }
}

@Composable
private fun LearningCard() {
    val t = LocalTokens.current
    val learning = SceneTips.learning
    val days = (SceneTips.samples.map { it.date } + ManualHabits.samples.map { it.day }).distinct().size
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(t.surface)
        .padding(horizontal = 18.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = t.accent, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(when {
                    !learning -> "学习上车习惯"
                    SceneAssistant.isPaused() -> "上车学习已暂停"
                    days == 0 -> "从下次上车开始学习"
                    else -> "上车习惯 · 已学习 $days 天"
                }, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = t.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(if (learning) "在本机保留近 28 天的操作。至少 3 天重复、占比达 75% 才建议，采纳后才执行。"
                    else "学习常用应用、音乐后开地图、夜间调暗和导航时调音量。仅在本机记录。",
                    color = t.textSecondary, fontSize = 14.sp)
            }
            Spacer(Modifier.width(8.dp))
            if (!learning) Button(onClick = { SceneTips.learn(true) },
                colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent)) {
                Text("开启学习")
            } else Switch(true, onCheckedChange = { SceneTips.learn(false) },
                colors = SwitchDefaults.colors(checkedTrackColor = t.accent, checkedThumbColor = t.onAccent))
        }
        Spacer(Modifier.height(10.dp))
        val progress = remember(learning, SceneTips.samples, SceneTips.saved, SceneAssistant.isPaused(), SceneTips.hasDismissals()) {
            SceneTips.progress()
        }
        if (progress != null) {
            Text("${progress.routine.time.label} · ${progress.action}   ${progress.match.days} / ${progress.match.total} 天",
                fontSize = 15.sp, color = t.accent, fontWeight = FontWeight.Medium)
            Text("同一时段至少 3 天做过这件事，且占上车天数的 75% 才会建议。", color=t.textSecondary, fontSize=13.sp)
            Spacer(Modifier.height(6.dp))
        }
        Text("上车后 3 分钟内，只看你先开哪个地图、电台、音乐或车辆应用，或有没有换壁纸。日期、时段和操作仅在本机保留 28 天。",
            color = t.textSecondary, fontSize = 13.sp)
        if (days > 0 || SceneTips.hasDismissals()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (confirm) "清空学习和忽略记录？已采纳的操作会保留。" else "关闭学习后，已采纳的操作仍会执行。",
                    color = t.textSecondary, modifier = Modifier.weight(1f), fontSize = 13.sp)
                if (confirm) TextButton(onClick = { confirm = false }) { Text("取消", color = t.textSecondary) }
                TextButton(onClick = {
                    if (confirm) { SceneTips.clearLearning(); confirm = false } else confirm = true
                }) { Text(if (confirm) "确认清空" else "清空学习记录", color = t.accent) }
            }
        }
    }
}

@Composable
private fun SavedRoutine(routine: BoardRoutine) {
    val t = LocalTokens.current
    val action = remember(routine, com.example.carlauncher.data.AppRepository.version.intValue) { SceneTips.action(routine) }
    val conflict = SceneAssistant.conflicts(routine)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.surface)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (routine.slide) Icons.Rounded.Wallpaper else Icons.Rounded.Apps, null, tint = t.accent)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(action?.let { "上车自动" + it } ?: "应用已隐藏或不可用", color = t.textPrimary,
                fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(routine.time.label + when {
                action == null -> " · 跳过执行"
                conflict -> " · 与自定义规则冲突，已跳过"
                else -> " · 轻触首页可跳过本次"
            }, color = t.textSecondary, fontSize = 13.sp)
        }
        TextButton(onClick = { SceneTips.remove(routine) }) { Text("取消自动执行", color = t.accent) }
    }
}

@Composable
internal fun SceneDaily(scroll: ScrollState, edit: (SceneEvent) -> Unit) {
    val t = LocalTokens.current
    val paused = SceneAssistant.isPaused()
    var habits by remember { mutableStateOf(false) }
    var shortcuts by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { SceneTips.prune(); SceneHabits.prune() }
    val matches by remember { derivedStateOf { SceneTips.patterns() } }
    DisposableEffect(matches) {
        SceneTips.visible(matches.singleOrNull())
        onDispose { SceneTips.visible(null) }
    }
    val offer = SceneTips.current
    LaunchedEffect(shortcuts, habits) {
        if (shortcuts || habits) {
            withFrameNanos { }
            withFrameNanos { }
            scroll.animateScrollTo(scroll.maxValue)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val pending = SceneEvent.values().firstOrNull { SceneAssistant.deadline(it) != null }
        if (pending != null) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("等待执行 · " + pending.title, fontSize = 14.sp, color = t.accent, modifier = Modifier.weight(1f))
                TextButton(onClick = { SceneAssistant.cancel(pending) }) { Text("取消本次", color = t.accent) }
            }
        }
        if (offer != null && offer in matches) SceneOffer(offer)
        SceneTips.saved.sortedBy { it.time.start }.forEach { key(it.key) { SavedRoutine(it) } }
        if (matches.any { it != offer }) {
            Text("发现的习惯", color = t.textSecondary, fontSize = 14.sp)
            matches.filter { it != offer }.forEach { key(it.routine.key) { SceneOffer(it) } }
        }
        PatternCards()
        LearningCard()
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.surface)
            .clickable { habits = !habits; shortcuts = false }
            .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Schedule, null, tint = t.textSecondary, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("上班和回家提醒", color = t.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text("按你常去公司和回家的时段建议 · " + SceneHabits.mode.label, color = t.textSecondary, fontSize = 13.sp)
            }
            Icon(if (habits) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = t.textSecondary)
        }
        if (habits) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.surface).padding(14.dp)) {
                HabitControls()
            }
        }
        if (SceneTips.enabled && !paused && matches.isEmpty() && SceneTips.saved.isEmpty() && !habits && !shortcuts) SmallHint()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 570.dp) 2 else 1
            val toggles = @Composable { modifier: Modifier ->
                Row(modifier.clip(RoundedCornerShape(16.dp)).background(t.surface).clickable { shortcuts = !shortcuts; habits = false }
                    .heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Tune, null, tint = t.textSecondary, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("快捷开关", color = t.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text("导航、灵动岛和音乐", color = t.textSecondary, fontSize = 13.sp)
                    }
                    Icon(if (shortcuts) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = t.textSecondary)
                }
            }
            val tips = @Composable { modifier: Modifier ->
                Row(modifier.clip(RoundedCornerShape(16.dp)).background(t.surface)
                    .toggleable(SceneTips.enabled, role = Role.Switch) { SceneTips.allow(it) }
                    .heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Lightbulb, null, tint = t.textSecondary, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("场景提示", color = t.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text("小技巧和上车建议，每天最多提示一次", color = t.textSecondary, fontSize = 13.sp)
                    }
                    DailySwitch(SceneTips.enabled)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (columns == 2) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        toggles(Modifier.weight(1f))
                        tips(Modifier.weight(1f))
                    }
                } else {
                    tips(Modifier.fillMaxWidth())
                    toggles(Modifier.fillMaxWidth())
                }
                if (shortcuts) SceneGoal.values().toList().chunked(columns).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { goal -> GoalCard(goal, Modifier.weight(1f), edit) }
                    }
                }
            }
        }
    }
}
