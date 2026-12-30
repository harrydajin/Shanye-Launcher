package com.example.carlauncher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.plugin.CardPlugins
import com.example.carlauncher.theme.LocalTokens

/**
 * 插件卡片：桌面统一模板，插件只提供数据。
 *
 * 三段式：左上标题、中间主值（可带单位/图标）、底部一句说明 + 可选进度条。
 * 点整张卡会把 CLICK 广播回插件，插件自己决定打开哪个页面或做什么动作。
 *
 * 没有数据时不留空白格：写"等待插件数据"和插件名，用户知道是插件没上报，
 * 而不是桌面卡了。
 */
@Composable
internal fun PluginCard(modifier: Modifier, key: String, compact: Boolean) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val spec = CardPlugins.specOf(key)
    val pack = CardPlugins.packOf(key)
    // 停用的插件不读数据，但卡还留在原位，告诉用户去哪儿开回来
    val enabled = pack?.let { CardPlugins.isEnabled(it.pkg) } ?: true
    val data = if (enabled) CardPlugins.dataOf(key) else null
    val accent = data?.color?.let { Color(it) } ?: t.accent

    CardShell(
        modifier.clickable(enabled = enabled) { CardPlugins.click(ctx, key) }
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = spec?.title ?: "插件组件",
                        color = t.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(if (compact) 4.dp else 7.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = data?.value?.ifBlank { "—" } ?: "—",
                            color = t.textPrimary,
                            fontSize = if (compact) 26.sp else 34.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        data?.unit?.takeIf { it.isNotBlank() }?.let { unit ->
                            Text(
                                text = unit,
                                color = t.textSecondary,
                                fontSize = if (compact) 12.sp else 14.sp,
                                modifier = Modifier.padding(start = 3.dp, bottom = 3.dp)
                            )
                        }
                    }
                }
                data?.icon?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .size(if (compact) 26.dp else 32.dp)
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            val note = when {
                !enabled -> "插件已停用，在 设置 · 高级功能 · 插件 里开启"
                spec == null && pack == null -> "插件未连接，打开对应应用后会自动回来"
                spec == null -> "插件里已经没有这张卡"
                data == null -> "${pack?.name ?: spec.pkg} · 等待插件数据"
                else -> data.subtitle.ifBlank { data.label }
            }
            Text(
                text = note,
                color = t.textTertiary,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            data?.progress?.let { p ->
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { p },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(t.hairline),
                    color = accent,
                    trackColor = t.hairline
                )
            }
        }
    }
}