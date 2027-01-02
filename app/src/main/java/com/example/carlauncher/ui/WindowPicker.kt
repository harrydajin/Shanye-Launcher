package com.example.carlauncher.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.carlauncher.data.AppInfo
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.window.MusicPipActivity
import com.example.carlauncher.window.WindowActions
import com.example.carlauncher.window.windowSpace

@Composable
internal fun SmallWindowDialog(app: AppInfo, close: () -> Unit) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    val busy by WindowActions.busy.collectAsState()
    val pip = MusicPipActivity.supported(ctx)
    val small = ctx.windowSpace().small() != null
    AlertDialog(onDismissRequest = close, containerColor = t.surface,
        title = { Text(app.label, color = t.textPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (small) "应用小窗需要 Root 和系统自由窗口支持。拖动标题栏移动，点最大化还原。"
                    else "屏幕空间不足，无法打开应用小窗。", color = t.textSecondary)
                Spacer(Modifier.height(12.dp))
                Text(if (pip) "音乐画中画跟随当前播放器，无需 Root，不会切换音源。"
                    else "这台车机未开放系统画中画。", color = t.textSecondary)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && small, onClick = {
                close()
                WindowActions.startSmall(ctx, app.packageName)
            }) { Text("打开小窗") }
        },
        dismissButton = {
            TextButton(enabled = !busy && pip, onClick = { close(); MusicPipActivity.open(ctx) }) {
                Text("音乐画中画")
            }
        })
}
