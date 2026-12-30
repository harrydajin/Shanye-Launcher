package com.example.carlauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import com.example.carlauncher.data.AppSection
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.carlauncher.data.AppGroupLayout
import com.example.carlauncher.data.AppInfo
import com.example.carlauncher.theme.LocalTokens

@Composable
internal fun AppGroupingSwitch(checked: Boolean, ink: Color, shortLabel: Boolean, onChange: (Boolean) -> Unit) {
    val t = LocalTokens.current
    Row(
        Modifier.clip(RoundedCornerShape(14.dp))
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (shortLabel) "分类" else "分类显示", color = ink, fontSize = 14.sp, maxLines = 1)
        Spacer(Modifier.width(9.dp))
        Switch(checked, onCheckedChange = null, colors = SwitchDefaults.colors(
            checkedTrackColor = t.accent, checkedThumbColor = t.onAccent,
            checkedBorderColor = Color.Transparent, uncheckedTrackColor = ink.copy(alpha = .10f),
            uncheckedBorderColor = ink.copy(alpha = .34f), uncheckedThumbColor = ink.copy(alpha = .8f)
        ))
    }
}

@Composable
internal fun EditGroupsButton(ink: Color, compact: Boolean, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(14.dp))
        .clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Tune, if (compact) "编辑分类" else null, tint = ink, modifier = Modifier.size(21.dp))
        if (!compact) {
            Spacer(Modifier.width(6.dp))
            Text("编辑分类", color = ink, fontSize = 14.sp, maxLines = 1)
        }
    }
}

/** 同行可放多个类别。大类直接换行，所有行使用外层列表的滚动和点击逻辑。 */
@Composable
internal fun AppSectionCard(
    section: AppSection, columns: Int, glass: Boolean, drag: AppGroupDrag?, onEdit: (() -> Unit)?,
    content: @Composable (AppInfo) -> Unit
) {
    val t = LocalTokens.current
    val ink = if (glass) Color.White else t.textPrimary
    val shape = RoundedCornerShape(18.dp)
    val rows = remember(section.apps, columns) { section.apps.chunked(columns) }
    val origin = drag?.source
    val hovered = drag?.target?.takeIf { it.group == section }
    val marker = hovered?.marker?.takeIf { origin?.app != null }
    val highlight = if (glass) Color.White else t.accent
    Column(
        Modifier.fillMaxWidth().then(drag?.card(section.folder.id) ?: Modifier)
            .then(if (origin?.group == section && origin.app == null) Modifier.alpha(.52f) else Modifier)
            .background(if (glass) Color.Black.copy(alpha = .22f) else ink.copy(alpha = .045f), shape)
            .then(if (hovered != null) Modifier.border(2.dp, highlight, shape)
                .background(highlight.copy(alpha = .14f), shape) else Modifier.border(1.dp, ink.copy(alpha = .07f), shape))
            .padding(start = 6.dp, end = 6.dp, bottom = 6.dp)
    ) {
        Row(Modifier.fillMaxWidth().then(drag?.header(section.folder.id) ?: Modifier)
            .clip(RoundedCornerShape(12.dp))
            .then(if (onEdit != null) Modifier.clickable(onClickLabel = "编辑分类", onClick = onEdit) else Modifier)
            .heightIn(min = 40.dp).padding(start = 9.dp, end = 6.dp)
            .semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically) {
            Text(section.folder.title, color = ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(8.dp))
            Text(section.apps.size.toString(), color = ink.copy(alpha = .64f), fontSize = 12.sp)
            if (onEdit != null) {
                Spacer(Modifier.width(7.dp))
                Icon(Icons.Rounded.Edit, null, tint = ink.copy(alpha = .55f), modifier = Modifier.size(14.dp))
            }
        }
        if (rows.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(90.dp)
                .then(if (onEdit == null) Modifier else Modifier.clickable(onClick = onEdit)),
                contentAlignment = Alignment.Center) {
                Text(if (hovered != null) "松开移入" else "拖入应用", color = ink.copy(alpha = .84f), fontSize = 14.sp)
            }
        }
        for ((r, row) in rows.withIndex()) {
            Row(Modifier.fillMaxWidth()) {
                for ((c, app) in row.withIndex()) key(app.packageName) {
                    val index = r * columns + c
                    Box(Modifier.weight(1f).then(drag?.icon(app.packageName) ?: Modifier),
                        contentAlignment = Alignment.Center) {
                        Box(if (origin?.app == app) Modifier.alpha(.32f) else Modifier) { content(app) }
                        if (marker == index || (marker == section.apps.size && index == section.apps.lastIndex)) {
                            Box(Modifier.align(if (marker == index) Alignment.CenterStart else Alignment.CenterEnd)
                                .width(4.dp).height(56.dp).background(highlight, RoundedCornerShape(4.dp)))
                        }
                    }
                }
                if (row.size < columns && section.apps.size > 1) Spacer(Modifier.weight((columns - row.size).toFloat()))
            }
        }
    }
}

@Composable
internal fun AppFolderPicker(app: AppInfo, layout: AppGroupLayout, dismiss: () -> Unit, set: (String?) -> Unit) {
    val t = LocalTokens.current
    Dialog(onDismissRequest = dismiss) {
        Column(Modifier.width(360.dp).clip(RoundedCornerShape(24.dp)).background(t.surface.copy(alpha = 1f)).padding(16.dp)) {
            Text("调整分类 · ${app.label}", color = t.textPrimary, fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                for (folder in listOf(null) + layout.groups) {
                    val active = layout.overrides[app.packageName] == folder?.id
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (active) t.accent.copy(alpha = .12f) else Color.Transparent)
                        .clickable { set(folder?.id) }.padding(horizontal = 14.dp, vertical = 14.dp)) {
                        Text(folder?.title ?: "自动分类 · ${layout.automatic(app).title}", Modifier.weight(1f),
                            color = t.textPrimary, fontSize = 16.sp)
                        if (active) Text("已选", color = t.accent, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}
