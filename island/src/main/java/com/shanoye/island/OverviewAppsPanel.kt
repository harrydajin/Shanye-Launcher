package com.shanoye.island

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanoye.uikit.AppGrid
import com.shanoye.uikit.AppGridItem
import com.shanoye.uikit.AppGridStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 底栏内联选择器。只在完成时写入，取消、收起和被语音打断都不覆盖旧列表。 */
@Composable
internal fun OverviewAppsPanel(
    ctx: Context,
    skin: IslandPalette,
    selected: List<String>,
    draft: List<String>,
    onDraft: (List<String>) -> Unit,
    onCancel: () -> Unit,
    onSave: (List<String>) -> Unit
) {
    val apps by produceState<List<AppGridItem>?>(null, ctx, selected) {
        value = withContext(Dispatchers.IO) {
            val available = loadLaunchApps(ctx).associateBy { it.pkg }
            // 已选应用在最前面，过程中只改变序号，防止正在点按时图标跳位。
            (selected + available.keys).distinct().map { pkg ->
                AppGridItem(
                    key = pkg,
                    label = available[pkg]?.label ?: pkg,
                    icon = loadAppIconBitmap(ctx, pkg)?.asImageBitmap(),
                    warning = pkg !in available
                )
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("常用应用", color = skin.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.width(12.dp))
            Text(draft.size.toString() + "/" + OverviewApps.LIMIT,
                color = skin.text2, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Box(Modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).clickNoRipple { onCancel() }
                .padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                Text("取消", color = skin.text2, fontSize = 13.sp)
            }
            Box(Modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(skin.readableAccent)
                .clickNoRipple { onSave(draft) }.padding(horizontal = 17.dp), contentAlignment = Alignment.Center) {
                Text("完成", color = skin.controlInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(10.dp))
        val entries = apps
        if (entries.isNullOrEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (entries == null) "正在读取应用…" else "没有找到可启动的应用", color = skin.text2)
            }
        } else {
            AppGrid(
                items = entries.map { app ->
                    val index = draft.indexOf(app.key)
                    app.copy(selected = index >= 0, badge = if (index >= 0) (index + 1).toString() else null,
                        enabled = index >= 0 || (!app.warning && draft.size < OverviewApps.LIMIT))
                },
                style = AppGridStyle(
                    tileBg = skin.card, selectedBg = skin.readableAccent.copy(alpha = .16f),
                    textColor = skin.text, selectedTextColor = skin.readableAccent, mutedTextColor = skin.text3,
                    accent = skin.readableAccent, onAccent = skin.controlInk, fallbackBg = skin.track,
                    tileHeight = 78.dp, iconSize = 32.dp, labelSize = 11.sp, minTileWidth = 90.dp
                ),
                modifier = Modifier.fillMaxSize(),
                onItemClick = { onDraft(OverviewApps.toggle(draft, it.key)) }
            )
        }
    }
}
