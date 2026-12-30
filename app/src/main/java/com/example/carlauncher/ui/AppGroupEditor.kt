package com.example.carlauncher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.carlauncher.data.AppGroup
import com.example.carlauncher.data.AppGroupLayout
import com.example.carlauncher.data.AppInfo
import com.example.carlauncher.data.AppSection
import com.example.carlauncher.theme.LocalTokens

private enum class EditAction { NEW, RENAME, DELETE, RESET, ADD }

/** 编辑期间只改 draft，返回和取消都不写入桌面设置。 */
@Composable
internal fun AppGroupEditor(
    initial: AppGroupLayout, initialId: String, apps: List<AppInfo>, pinned: Set<String>,
    capacity: Int, dismiss: () -> Unit, save: (AppGroupLayout) -> Unit
) {
    val t = LocalTokens.current
    var draft by remember(initial) { mutableStateOf(initial) }
    var selected by remember { mutableStateOf(initialId) }
    var action by remember { mutableStateOf<EditAction?>(null) }
    var moving by remember { mutableStateOf<AppInfo?>(null) }
    val group = draft.groups.firstOrNull { it.id == selected } ?: draft.groups.first()
    val sections = remember(draft, apps, pinned) { draft.sections(apps, pinned) }
    val section = sections.find { it.folder.id == group.id } ?: AppSection(group, emptyList())
    val currentIndex = draft.groups.indexOf(group)
    val closeAction = { action = null }

    GroupPanel(dismiss) { compact ->
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("编辑分类", color = t.textPrimary,
                fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (!compact) {
                Text("在应用页长按图标或分类标题拖动排序", Modifier.padding(start = 18.dp),
                    color = t.textSecondary, fontSize = 14.sp)
            }
            Spacer(Modifier.weight(1f))
            GroupAction("恢复默认", Icons.Rounded.RestartAlt, iconOnly = compact) { action = EditAction.RESET }
            Spacer(Modifier.width(if (compact) 6.dp else 24.dp))
            GroupAction("取消", onClick = dismiss)
            Spacer(Modifier.width(8.dp))
            GroupAction("保存", primary = true) { save(draft) }
        }
        Row(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth(.27f).fillMaxHeight()) {
                GroupAction("新建分类", Icons.Rounded.Add, Modifier.fillMaxWidth(), highlighted = true) {
                    action = EditAction.NEW
                }
                val groupScroll = rememberLazyListState()
                LaunchedEffect(group.id, currentIndex) {
                    val info = groupScroll.layoutInfo
                    val visible = info.visibleItemsInfo.any {
                        it.index == currentIndex && it.offset >= 0 && it.offset + it.size <= info.viewportEndOffset
                    }
                    if (!visible) groupScroll.scrollToItem(currentIndex)
                }
                LazyColumn(Modifier.weight(1f).padding(top = 8.dp), state = groupScroll,
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    items(draft.groups, key = { it.id }) { item ->
                        val active = item.id == group.id
                        val count = sections.find { it.folder.id == item.id }?.apps?.size ?: 0
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                            .background(if (active) t.accent.copy(alpha = .14f) else Color.Transparent)
                            .selectable(active) { selected = item.id }
                            .heightIn(min = 54.dp).padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(item.title, Modifier.weight(1f), fontSize = 15.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, color = t.textPrimary,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                            Text("$count", color = t.textSecondary, fontSize = 13.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.width(if (compact) 12.dp else 22.dp))
            Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(t.bg.copy(alpha = .55f))
                .padding(horizontal = if (compact) 10.dp else 18.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(group.title, Modifier.weight(1f, fill = false), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = t.textPrimary, fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold)
                        GroupAction("重命名", Icons.Rounded.Edit, iconOnly = compact) { action = EditAction.RENAME }
                    }
                    if (group.removable) GroupAction("删除分类", Icons.Rounded.DeleteOutline,
                        danger = true, iconOnly = compact) { action = EditAction.DELETE }
                }
                WidthControls(section, capacity, compact) { draft = draft.resize(group.id, it) }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(t.hairline))
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("组内应用  ${section.apps.size}", Modifier.weight(1f), color = t.textSecondary,
                        fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    GroupAction("添加应用", Icons.Rounded.Add, highlighted = true,
                        enabled = section.apps.size < apps.size) { action = EditAction.ADD }
                }
                if (section.apps.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(if (group.id.startsWith("custom_")) "保存后可以在应用页拖入应用" else "空的默认分类只在这里显示", color = t.textSecondary, fontSize = 14.sp)
                    }
                } else key(group.id) {
                    GroupMembers(section.apps, pinned, compact) { moving = it }
                }
            }
        }
    }

    when (action) {
        EditAction.NEW, EditAction.RENAME -> {
            val rename = action == EditAction.RENAME
            GroupNameDialog(draft, if (rename) group else null, closeAction) { name ->
                if (rename) draft = draft.rename(group.id, name) else {
                    draft = draft.create(name)
                    selected = draft.groups.first().id
                }
                closeAction()
            }
        }
        EditAction.DELETE -> ConfirmGroupChange("删除「${group.title}」？",
            "组内应用将重新自动分类，无法识别的会放入「${draft.groups.first { !it.removable }.title}」。不会卸载应用。",
            "删除分类", closeAction) {
            draft = draft.remove(group.id)
            selected = draft.groups[currentIndex.coerceAtMost(draft.groups.lastIndex)].id
            closeAction()
        }
        EditAction.RESET -> ConfirmGroupChange("恢复默认分类？",
            "将清除自建分类、手动归属、排序和宽度设置。保留置顶和隐藏状态。", "恢复默认", closeAction) {
            draft = AppGroupLayout()
            selected = draft.groups.first().id
            closeAction()
        }
        EditAction.ADD -> AddGroupApps(group, sections, closeAction) { packages ->
            draft = packages.fold(draft) { layout, pkg -> layout.assign(pkg, group.id) }
            closeAction()
        }
        null -> Unit
    }
    moving?.let { app ->
        AppFolderPicker(app, draft, { moving = null }) { target ->
            draft = draft.assign(app.packageName, target)
            moving = null
        }
    }
}

@Composable
private fun WidthControls(section: AppSection, capacity: Int, compact: Boolean, change: (Int) -> Unit) {
    val t = LocalTokens.current
    val width = section.span(capacity)
    val setting = section.folder.columns
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 8.dp)) {
        if (!compact) Text("容器宽度", color = t.textSecondary, fontSize = 14.sp)
        GroupAction("自动", highlighted = setting == AppGroup.AUTO) { change(AppGroup.AUTO) }
        Row(Modifier.clip(RoundedCornerShape(14.dp)).background(t.surface),
            verticalAlignment = Alignment.CenterVertically) {
            GroupAction("减少列数", Icons.Rounded.Remove, iconOnly = true, enabled = width > 2) { change(width - 1) }
            Text("$width 列", fontSize = 14.sp,
                color = if (setting > 0) t.accent else t.textSecondary, maxLines = 1)
            GroupAction("增加列数", Icons.Rounded.Add, iconOnly = true, enabled = width < capacity) { change(width + 1) }
        }
        GroupAction("整行", highlighted = setting == AppGroup.FULL) { change(AppGroup.FULL) }
    }
}

@Composable
private fun GroupMembers(
    apps: List<AppInfo>, pinned: Set<String>, compact: Boolean, move: (AppInfo) -> Unit
) {
    val t = LocalTokens.current
    LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items(apps, key = { it.packageName }) { app ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(t.surface)
                .heightIn(min = 60.dp).padding(start = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                GroupAppIcon(app)
                Text(app.label, Modifier.weight(1f), fontSize = 15.sp, color = t.textPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (app.packageName in pinned) Icon(Icons.Rounded.PushPin, "置顶", tint = t.accent,
                    modifier = Modifier.size(17.dp))
                GroupAction("移至", Icons.AutoMirrored.Rounded.DriveFileMove, iconOnly = compact) { move(app) }
            }
        }
    }
}

@Composable
internal fun GroupPanel(dismiss: () -> Unit, body: @Composable ColumnScope.(Boolean) -> Unit) {
    val t = LocalTokens.current
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        BoxWithConstraints(Modifier.widthIn(max = 1120.dp).fillMaxWidth(.94f)
            .heightIn(max = 700.dp).fillMaxHeight(.90f)
            .clip(RoundedCornerShape(24.dp)).background(t.surface.copy(alpha = 1f))) {
            val compact = maxWidth < 760.dp
            Column(Modifier.fillMaxSize().padding(if (compact) 12.dp else 20.dp)) { body(compact) }
        }
    }
}

@Composable
internal fun GroupAppIcon(app: AppInfo) {
    val modifier = Modifier.size(36.dp)
    if (app.icon == null) Icon(Icons.Rounded.Apps, null, modifier, tint = LocalTokens.current.textSecondary)
    else Image(app.icon, null, modifier)
    Spacer(Modifier.width(10.dp))
}

@Composable
internal fun GroupAction(
    label: String, icon: ImageVector? = null, modifier: Modifier = Modifier,
    primary: Boolean = false, highlighted: Boolean = false, danger: Boolean = false,
    iconOnly: Boolean = false, enabled: Boolean = true, onClick: () -> Unit
) {
    val t = LocalTokens.current
    val ink = when {
        !enabled -> t.textSecondary.copy(alpha = .36f)
        primary -> t.onAccent
        danger -> t.danger
        highlighted -> t.accent
        else -> t.textPrimary
    }
    val background = when {
        primary && enabled -> t.accent
        highlighted -> t.accent.copy(alpha = .12f)
        else -> Color.Transparent
    }
    Row(modifier.clip(RoundedCornerShape(14.dp)).background(background)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .sizeIn(minHeight = 48.dp, minWidth = 48.dp)
        .padding(horizontal = if (iconOnly) 0.dp else if (primary) 22.dp else 12.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, if (iconOnly) label else null, Modifier.size(21.dp), tint = ink)
        if (!iconOnly) {
            if (icon != null) Spacer(Modifier.width(6.dp))
            Text(label, color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}
