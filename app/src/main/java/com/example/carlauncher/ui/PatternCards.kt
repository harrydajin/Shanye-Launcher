package com.example.carlauncher.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.MainActivity
import com.example.carlauncher.data.AppFolder
import com.example.carlauncher.scene.*
import com.example.carlauncher.theme.LocalTokens

@Composable
internal fun PatternCards(onlyNew: Boolean = false) {
    val t = LocalTokens.current
    val offers = ManualHabits.suggestions()
    val items = if (onlyNew) offers.keys.take(1) else ManualHabits.saved + offers.keys
    for (p in items) key(p.key) {
        val enabled = p in ManualHabits.saved
        val description = ManualHabits.describe(p)
        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp, vertical=8.dp),verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.time.label + when {
                    !enabled -> " · 有 " + offers[p] + " 天这样做"
                    ManualHabits.reconsider(p) -> " · 多次手动改回，要停用吗？"
                    SceneAssistant.isPaused() -> " · 已暂停"
                    else -> " · 已采纳"
                },color=t.accent,fontSize=14.sp)
                Text(description ?: "关联应用已隐藏或不可用，暂不执行",color=t.textPrimary,fontSize=16.sp)
            }
            if (enabled) TextButton(onClick = { ManualHabits.change(p,false) }) { Text("停用",color=t.accent) }
            else {
                TextButton(onClick = { ManualHabits.dismiss(p) }) { Text("不再提示",color=t.textSecondary) }
                Button(onClick = { ManualHabits.change(p,true) }) { Text("采纳") }
            }
        }
    }
}

@Composable
internal fun NextMapHint(host:MainActivity, modifier:Modifier) {
    val p = ManualHabits.shortcut ?: return
    val label = SceneTips.label(p.value.substringAfter('>'),AppFolder.MAP) ?: return
    val t = LocalTokens.current
    Surface(modifier.padding(bottom=100.dp), shape=androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        color=t.surface,shadowElevation=6.dp) {
        Row(Modifier.padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick={ ManualHabits.choose(host,p) }) { Text("打开「$label」",color=t.accent) }
            TextButton(onClick={ ManualHabits.choose(null,p) }) { Text("忽略",color=t.textSecondary) }
        }
    }
}
