package com.example.carlauncher.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.theme.LocalTokens

@Composable
internal fun SettingsSearch(query: String, placeholder: String = "搜索桌面设置", change: (String) -> Unit) {
    val t = LocalTokens.current
    val focus = LocalFocusManager.current
    Row(Modifier.widthIn(max = 352.dp).fillMaxWidth().heightIn(min = 48.dp)
        .clip(RoundedCornerShape(16.dp)).background(t.surface).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, placeholder, tint = t.textSecondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(9.dp))
        BasicTextField(query, { change(it.take(48)) }, Modifier.weight(1f),
            textStyle = TextStyle(color = t.textPrimary, fontSize = 15.sp), singleLine = true,
            cursorBrush = SolidColor(t.accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text(placeholder, color = t.textSecondary, fontSize = 15.sp)
                    field()
                }
            })
        if (query.isNotEmpty()) IconButton({ change(""); focus.clearFocus() }) {
            Icon(Icons.Rounded.Close, "清空搜索", tint = t.textSecondary)
        }
    }
}

@Composable
internal fun SettingsShortcuts(query: String, open: (Int, Int, String) -> Unit) {
    val t = LocalTokens.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val items = remember(query) { SettingsIndex.find(query) }
    val music = remember(ctx) { com.example.carlauncher.music.MusicEngine.label(ctx) }
    val map = remember(ctx) { com.example.carlauncher.nav.NavEngine.label(ctx) }
    val size = remember(ctx, AppIconSignal.version.value) { com.example.carlauncher.data.Prefs.appIconDp(ctx) }
    val focus = LocalFocusManager.current
    Text(if (query.isBlank()) "常用设置" else "搜索结果 · " + items.size, color = t.textPrimary,
        fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(14.dp))
    val sceneOffer = if (query.isBlank() && !com.example.carlauncher.scene.SceneAssistant.isPaused())
        com.example.carlauncher.scene.SceneTips.current else null
    if (sceneOffer == null && query.isBlank() && com.example.carlauncher.scene.SceneTips.enabled) PatternCards(true)
    sceneOffer?.let {
        SceneOffer(it)
        Spacer(Modifier.height(12.dp))
    }
    if (items.isEmpty()) Text("没有匹配的设置，可试试“壁纸”“语音”或“底栏”", color = t.textSecondary, fontSize = 15.sp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val count = if (maxWidth >= 574.dp) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items.chunked(count).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { e ->
                        val icon = when (e.tab) {
                            0 -> Icons.Rounded.Person
                            1 -> if (e.sub == 0) Icons.Rounded.Dashboard else Icons.Rounded.ViewDay
                            2 -> if (e.sub == 0) Icons.Rounded.Wallpaper else Icons.Rounded.Palette
                            3 -> when(e.sub) {
                                1 -> Icons.Rounded.Navigation
                                2 -> Icons.Rounded.MusicNote
                                else -> Icons.Rounded.Apps
                            }
                            4 -> when {
                                e.name == "场景助手" -> Icons.Rounded.Bolt
                                e.sub == 1 -> Icons.Rounded.Mic
                                else -> Icons.Rounded.Settings
                            }
                            5 -> Icons.Rounded.Extension
                            else -> Icons.Rounded.Info
                        }
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(17.dp)).background(t.surface)
                            .clickable { focus.clearFocus(); open(e.tab, e.sub, e.name) }
                            .heightIn(min = if (sceneOffer == null) 92.dp else 74.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(t.accentSoft),
                                contentAlignment = Alignment.Center) {
                                Icon(icon, null, tint = t.accent, modifier = Modifier.size(24.dp))
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                                Text(e.name, color = t.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(5.dp))
                                Text(when (e.name) {
                                "音乐卡片" -> "默认音乐 · $music"
                                "导航卡片" -> "默认地图 · $map"
                                "桌面布局" -> "图标 $size dp · 字体与卡片"
                                else -> e.detail
                            }, color = t.textSecondary, fontSize = 13.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.Rounded.ChevronRight, null, tint = t.textSecondary)
                        }
                    }
                    if (pair.size < count) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
