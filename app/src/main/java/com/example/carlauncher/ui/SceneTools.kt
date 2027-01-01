package com.example.carlauncher.ui

import android.app.TimePickerDialog
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.scene.*
import com.example.carlauncher.theme.LocalTokens

@Composable
internal fun SceneClock(time: SceneTime, enabled: Boolean, save: (SceneTime) -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val latest by rememberUpdatedState(time)
    val commit by rememberUpdatedState(save)
    var picker by remember { mutableStateOf<TimePickerDialog?>(null) }
    DisposableEffect(Unit) { onDispose { picker?.dismiss() } }
    fun choose(start: Boolean) {
        val minute = (if (start) time.start else time.end) % 1440
        picker = TimePickerDialog(ctx, { _, hour, min ->
            val value = hour * 60 + min
            val from = if (start) value else latest.start
            val to = if (start) latest.end else if (value == 0) 1440 else value
            if (from == to) Toast.makeText(ctx, "起止时间不能相同", Toast.LENGTH_SHORT).show()
            else commit(SceneTime(latest.days, from, to))
        }, minute / 60, minute % 60, true).also {
            it.show()
            it.getButton(TimePickerDialog.BUTTON_POSITIVE).text = "确定"
            it.getButton(TimePickerDialog.BUTTON_NEGATIVE).text = "取消"
        }
    }
    Choices(SceneDays.values().toList(), 3, { it.title }, { time.days == it }, enabled, 112) {
        save(time.copy(days = it))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { choose(true) }, enabled = enabled) { Text("从 " + SceneTime.clock(time.start), color = t.accent) }
        TextButton(onClick = { choose(false) }, enabled = enabled) {
            Text((if (time.end < time.start) "到次日 " else "到 ") + SceneTime.clock(time.end), color = t.accent)
        }
        if (!time.allDay) TextButton(onClick = { save(SceneTime(time.days)) }, enabled = enabled) { Text("全天", color = t.accent) }
    }
    Text("时段按序号优先，同一触发只执行第一条匹配的时段，其余时间用基础规则。", fontSize = 13.sp,
        color = t.textSecondary, modifier = Modifier.padding(bottom = 10.dp))
}

@Composable
internal fun SceneSlotButton(event: SceneEvent, index: Int, rule: SceneRule, enabled: Boolean, select: (Int?) -> Unit) {
    val t = LocalTokens.current
    var confirming by remember { mutableStateOf(false) }
    if (index == 0) {
        val next = SceneAssistant.all(event).size
        if (next <= SceneSlots.MAX) TextButton(enabled = enabled, onClick = {
            SceneAssistant.save(event, rule.copy(enabled = false, time = SceneTime.morning), next)
            select(next)
        }) { Text("新增时段", color = t.accent) }
    } else {
        if (confirming) TextButton(onClick = { confirming = false }) { Text("取消", color = t.textSecondary) }
        TextButton(enabled = enabled, onClick = {
            if (confirming) {
                SceneAssistant.remove(event, index)
                select(null)
            } else confirming = true
        }) { Text(if (confirming) "确认删除" else "删除时段", color = t.accent) }
    }
}

@Composable
internal fun SceneTools() {
    val t = LocalTokens.current
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(18.dp)).background(t.surface)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Sensors, null, tint = t.accent, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("车辆感知 · " + SceneSensors.phase.label, color = t.textPrimary, fontWeight = FontWeight.Medium, fontSize = 16.sp)
                Text(SceneSensors.source.label + " · " + SceneSensors.engine, color = t.textSecondary, fontSize = 13.sp)
            }
            Text("更多选项", color = t.accent, fontSize = 14.sp)
            Spacer(Modifier.width(8.dp))
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = t.textSecondary)
        }
        if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            Text("优先使用车况桥车速，高德实测车速作补充。缺少信号不能推断点火、挡位或停车。", color = t.textSecondary, fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("夜间不自动续播  18:00–06:00", color = t.textPrimary, modifier = Modifier.weight(1f), fontSize = 15.sp)
                Switch(SceneAssistant.quietNight, { SceneAssistant.night(it) }, colors = SwitchDefaults.colors(
                    checkedTrackColor = t.accent, checkedThumbColor = t.surface,
                    uncheckedTrackColor = t.textSecondary.copy(alpha = .14f), uncheckedThumbColor = t.textSecondary,
                    uncheckedBorderColor = t.hairline))
            }
            if (!SceneAssistant.isPaused()) TextButton(onClick = { SceneAssistant.skipToday() }) { Text("仅今天暂停自动执行", color = t.accent) }
            Text("试着对小野说", fontSize = 15.sp, color = t.textPrimary, modifier = Modifier.padding(top = 6.dp))
            Text("“工作日下午五点以后上车，提醒我回家”\n“导航时隐藏歌词，导航结束后恢复”\n说“确认保存”才生效，也可以说“我有哪些自动化”。",
                fontSize = 14.sp, color = t.textSecondary)
        }
    }
}

@Composable
internal fun HabitControls() {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val mode = SceneHabits.mode
    var confirm by remember { mutableStateOf(false) }
    val samples = SceneHabits.samples
    val patterns = remember(samples, mode) { derivedStateOf { SceneHabits.patterns() } }.value
    Text("通勤习惯", color = t.textPrimary, fontSize = 16.sp, modifier = Modifier.padding(vertical = 8.dp))
    Choices(Learning.values().toList(), 3, { it.label }, { it == mode }, true, 122) { SceneHabits.setLearning(it) }
    Text("仅在本机保留近 28 天回家、去公司的日期和 3 小时时段。相似时段至少 3 天才建议，最多每天一次。采纳后只提醒，不自动导航。",
        color = t.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
    if (mode == Learning.SUGGEST) patterns.forEach { habit ->
        key(habit.key) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(habit.time.label + " · " + habit.days + " 天" + habit.target.title, modifier = Modifier.weight(1f),
                    color = t.textPrimary, fontSize = 14.sp)
                TextButton(onClick = { SceneHabits.ignore(habit) }) { Text("忽略", color = t.textSecondary) }
                TextButton(onClick = {
                    Toast.makeText(ctx, SceneAssistant.adopt(habit), Toast.LENGTH_LONG).show()
                }) { Text("添加提醒", color = t.accent) }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("已记录 " + samples.map { it.date }.distinct().size + " 天 · 关闭后停止学习，已有记录可清空", color = t.textSecondary,
            modifier = Modifier.weight(1f), fontSize = 13.sp)
        if (confirm) TextButton(onClick = { confirm = false }) { Text("取消", color = t.textSecondary) }
        TextButton(onClick = {
            if (confirm) { SceneHabits.clear(); confirm = false } else confirm = true
        }) { Text(if (confirm) "确认清空" else "清空学习记录", color = t.accent) }
    }
}
