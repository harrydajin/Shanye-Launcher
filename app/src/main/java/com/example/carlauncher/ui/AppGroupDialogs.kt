package com.example.carlauncher.ui

import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.carlauncher.data.AppGroup
import com.example.carlauncher.data.AppGroupLayout
import com.example.carlauncher.data.AppSection
import com.example.carlauncher.theme.LocalTokens

@Composable
internal fun GroupNameDialog(
    layout: AppGroupLayout, group: AppGroup?, dismiss: () -> Unit, applyName: (String) -> Unit
) {
    val t = LocalTokens.current
    val initial = group?.title.orEmpty()
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val error = layout.nameError(field.text, group?.id)
    Dialog(dismiss, properties = DialogProperties(dismissOnClickOutside = false)) {
        val focus = remember { FocusRequester() }
        // FYT 横屏输入法会直接覆盖浮窗下半部，操作放在输入框之上。
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window) {
            window?.setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            focus.requestFocus()
        }
        Column(Modifier.width(430.dp).padding(top = 56.dp)
            .clip(RoundedCornerShape(22.dp)).background(t.surface.copy(alpha = 1f))
            .verticalScroll(rememberScrollState()).padding(18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (group == null) "新建分类" else "重命名分类", Modifier.weight(1f),
                    color = t.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                GroupAction("取消", onClick = dismiss)
                GroupAction(if (group == null) "新建" else "完成", primary = true, enabled = error == null) {
                    applyName(field.text)
                }
            }
            Spacer(Modifier.height(12.dp))
            BasicTextField(field, { field = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
                    .background(t.bg, RoundedCornerShape(12.dp)).padding(14.dp),
                cursorBrush = SolidColor(t.accent),
                textStyle = TextStyle(fontSize = 17.sp, color = t.textPrimary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (error == null) applyName(field.text) }),
                decorationBox = { input ->
                    Box {
                        if (field.text.isEmpty()) Text("例如：常用应用", color = t.textSecondary, fontSize = 16.sp)
                        input()
                    }
                })
            if (error != null && field.text.isNotEmpty())
                Text(error, Modifier.padding(top = 6.dp), color = t.danger, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun ConfirmGroupChange(
    title: String, detail: String, action: String, dismiss: () -> Unit, applyChange: () -> Unit
) {
    val t = LocalTokens.current
    Dialog(dismiss) {
        Column(Modifier.width(440.dp).clip(RoundedCornerShape(22.dp)).background(t.surface.copy(alpha = 1f))
            .verticalScroll(rememberScrollState()).padding(22.dp)) {
            Text(title, color = t.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, Modifier.padding(vertical = 14.dp), color = t.textSecondary, fontSize = 15.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                GroupAction("取消", onClick = dismiss)
                GroupAction(action, danger = true, onClick = applyChange)
            }
        }
    }
}

@Composable
internal fun AddGroupApps(
    group: AppGroup, sections: List<AppSection>, dismiss: () -> Unit, add: (Set<String>) -> Unit
) {
    val t = LocalTokens.current
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val candidates = remember(group.id, sections) {
        sections.filterNot { it.folder.id == group.id }.flatMap { section ->
            section.apps.map { it to section.folder.title }
        }
    }
    val filtered = remember(query, candidates) {
        val key = query.trim()
        candidates.filter { (app, title) ->
            app.label.contains(key, true) || app.packageName.contains(key, true) || title.contains(key, true)
        }
    }
    GroupPanel(dismiss) { compact ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("添加到「${group.title}」", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = t.textPrimary)
            GroupAction("取消", onClick = dismiss)
            GroupAction("移入 ${selected.size} 个", primary = true, enabled = selected.isNotEmpty()) { add(selected) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.widthIn(max = 320.dp).border(1.dp, t.hairline, RoundedCornerShape(16.dp))) {
                SettingsSearch(query, "搜索应用或分类") { query = it }
            }
            if (!compact) Text("移入后，应用将从原分类移出", Modifier.padding(start = 20.dp),
                color = t.textSecondary, fontSize = 14.sp)
        }
        if (filtered.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("没有匹配的应用", color = t.textSecondary, fontSize = 15.sp)
        } else LazyVerticalGrid(columns = GridCells.Adaptive(218.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(filtered, key = { it.first.packageName }) { (app, source) ->
                val pkg = app.packageName
                val checked = pkg in selected
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                    .background(if (checked) t.accent.copy(alpha = .12f) else t.bg.copy(alpha = .48f))
                    .then(if (checked) Modifier.border(1.5.dp, t.accent, RoundedCornerShape(15.dp)) else Modifier)
                    .toggleable(checked, role = Role.Checkbox) {
                        selected = if (it) selected + pkg else selected - pkg
                    }.heightIn(min = 78.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    GroupAppIcon(app)
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(app.label, color = t.textPrimary, maxLines = 1,
                            fontSize = 15.sp, overflow = TextOverflow.Ellipsis)
                        Text(source, color = t.textSecondary, maxLines = 1,
                            fontSize = 12.sp, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(if (checked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        null, tint = if (checked) t.accent else t.textTertiary, modifier = Modifier.size(23.dp))
                }
            }
        }
    }
}
