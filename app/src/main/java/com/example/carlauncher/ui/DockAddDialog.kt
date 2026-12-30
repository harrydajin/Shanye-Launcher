package com.example.carlauncher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.data.AppInfo
import com.example.carlauncher.data.AppRepository
import com.example.carlauncher.data.DockKind
import com.example.carlauncher.ui.components.glyphPainter
import com.example.carlauncher.theme.LocalTokens
import com.shanoye.uikit.AppGrid
import com.shanoye.uikit.AppGridItem
import com.shanoye.uikit.AppGridStyle
import com.example.carlauncher.ui.anim.PressableBox
import com.example.carlauncher.ui.components.DockFunctions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "往 Dock 里加东西"的面板：应用和功能键两个页签。
 *
 * 点一行就加一个，加完面板不关 —— 想连着加三个不用开三次。已经在 Dock 里的
 * 行标"已在"，满了就整列置灰并说明原因，而不是点完再弹一句"放不下了"。
 *
 * 功能键（返回 / 音量 / 关屏 / 日夜 / 后台应用）和常驻页不是一回事：它们是
 * 用户自己挑的快捷动作，可以加、可以再拿掉，所以和应用共用这一张表。
 */
@Composable
fun DockAddDialog(
    slots: List<com.example.carlauncher.data.DockSlot>,
    maxSlots: Int,
    onAdd: (String) -> Unit,
    onAddFunction: (DockKind) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    val apps by produceState<List<AppInfo>?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            AppRepository.load(ctx, force = true).sortedBy { it.label }
        }
    }
    var tab by remember { mutableStateOf(0) }
    val used = slots.size
    val full = used >= maxSlots
    val addedPkgs = remember(slots) {
        slots.filter { it.kind == DockKind.APP }.map { it.pkg }.toSet()
    }
    val addedKinds = remember(slots) { slots.map { it.kind }.toSet() }

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(460.dp)
                .fillMaxHeight(0.80f)
                .clip(RoundedCornerShape(24.dp))
                // 主题的 surface 是半透明的（0.78~0.82），单铺一层会透出底下的底栏和壁纸，
                // 列表在彩色图标上根本读不清。先垫一层不透明的 t.bg，再叠 surface。
                .background(t.bg)
                .background(t.surface)
                .padding(18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "添加到 Dock",
                    color = t.textPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                PressableBox(onClick = onDismiss) {
                    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.Close, "关闭",
                            tint = t.textTertiary, modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))

            // 两个页签：应用 / 功能
            Row(Modifier.fillMaxWidth()) {
                listOf("应用", "功能").forEachIndexed { i, label ->
                    val on = tab == i
                    Box(
                        Modifier
                            .padding(end = 8.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (on) t.accent.copy(alpha = 0.20f) else Color.Transparent
                            )
                            .clickable { tab = i }
                            .padding(horizontal = 16.dp, vertical = 7.dp)
                    ) {
                        Text(
                            label,
                            color = if (on) t.accent else t.textTertiary,
                            fontSize = 14.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (full) "已经摆了 $used 格（上限 $maxSlots），先移除一个再加"
                else "点一下加进 Dock，顺序之后在底栏上拖着调；还能再加 ${maxSlots - used} 格",
                color = t.textTertiary,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(10.dp))

            if (tab == 0) {
                val list = apps
                if (list == null) {
                    Box(
                        Modifier.fillMaxWidth().height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("正在读取应用…", color = t.textTertiary, fontSize = 14.sp)
                    }
                } else {
                    val style = AppGridStyle(
                        tileBg = t.textPrimary.copy(alpha = 0.05f),
                        selectedBg = t.accent.copy(alpha = 0.12f),
                        textColor = t.textPrimary,
                        selectedTextColor = t.textSecondary,
                        mutedTextColor = t.textTertiary,
                        accent = t.accent,
                        onAccent = t.onAccent,
                        fallbackBg = t.textPrimary.copy(alpha = 0.08f),
                        tileHeight = 92.dp,
                        iconSize = 40.dp,
                        labelSize = 12.sp,
                        minTileWidth = 96.dp
                    )
                    AppGrid(
                        items = list.map { app ->
                            val on = addedPkgs.contains(app.packageName)
                            AppGridItem(
                                key = app.packageName,
                                label = app.label,
                                icon = app.icon,
                                selected = on,
                                enabled = !on && !full,
                                badge = if (on) "✓" else null
                            )
                        },
                        style = style,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        onItemClick = { onAdd(it.key) }
                    )
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(DockFunctions.all, key = { it.kind.name }) { fn ->
                        val on = addedKinds.contains(fn.kind)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (on) t.accent.copy(alpha = 0.10f) else Color.Transparent
                                )
                                .clickable(enabled = !on && !full) { onAddFunction(fn.kind) }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(t.textPrimary.copy(alpha = 0.07f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    glyphPainter(fn.glyph),
                                    contentDescription = fn.label,
                                    tint = if (on) t.textSecondary else t.textPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    fn.label,
                                    color = when {
                                        on -> t.textSecondary
                                        full -> t.textTertiary
                                        else -> t.textPrimary
                                    },
                                    fontSize = 15.sp
                                )
                                Text(fn.desc, color = t.textTertiary, fontSize = 11.sp)
                            }
                            if (on) {
                                Text("已在", color = t.accent, fontSize = 12.sp)
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    Icons.Rounded.Check, "已在 Dock",
                                    tint = t.accent, modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.accent.copy(alpha = 0.18f))
                        .clickable { onDismiss() }
                        .padding(horizontal = 22.dp, vertical = 10.dp)
                ) {
                    Text("完成", color = t.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}