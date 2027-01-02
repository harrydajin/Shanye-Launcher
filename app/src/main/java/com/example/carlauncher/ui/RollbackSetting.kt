package com.example.carlauncher.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.example.carlauncher.BuildConfig
import com.example.carlauncher.net.DesktopRollback
import com.example.carlauncher.theme.LocalTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun RollbackSetting() {
    val ctx = LocalContext.current
    val result by produceState<DesktopRollback.Choice?>(null, ctx) {
        value = withContext(Dispatchers.IO) {
            runCatching { DesktopRollback.available(ctx) }
                .getOrDefault(DesktopRollback.Choice(null, "无法读取本机版本记录"))
        }
    }
    val item = result ?: return
    val target = item.bundle
    var confirm by remember { mutableStateOf(false) }
    var approved by remember { mutableStateOf(false) }
    val busy = DesktopRollback.busy || approved
    SettingRow("版本回退", DesktopRollback.message.ifBlank { item.detail }, when {
        busy -> "处理中"
        target == null -> "不可用"
        else -> "回退"
    }, target != null && !busy) {
        if (!busy && target != null) confirm = true
    }
    if (confirm && target != null) {
        val t = LocalTokens.current
        AlertDialog(onDismissRequest = { confirm = false },
            containerColor = t.surface.copy(alpha = 1f),
            title = { Text("回到桌面 ${target.version}？", color = t.textPrimary) },
            text = {
                val origin = if (item.fallback) "旧桌面没有记录版本，本次将恢复随包提供的稳定版。" else ""
                Text("当前版本 ${BuildConfig.VERSION_NAME}。$origin" +
                    "回退前会备份配置，覆盖安装后桌面将重启。其他应用不会改变，新版独有的功能将不可用。请停车并结束导航后操作。",
                    fontSize = 17.sp, lineHeight = 25.sp, color = t.textSecondary)
            },
            confirmButton = { TextButton(onClick = { confirm = false; approved = true }) {
                Text("确认回退", fontSize = 17.sp, color = t.accent)
            } },
            dismissButton = { TextButton(onClick = { confirm = false }) {
                Text("取消", fontSize = 17.sp, color = t.textPrimary)
            } })
    }
    LaunchedEffect(approved) {
        if (approved) {
            // A Compose dialog owns focus until its window has detached.
            for (tick in 1..12) {
                if ((ctx as? android.app.Activity)?.hasWindowFocus() == true) break
                delay(35)
            }
            try { DesktopRollback.restore(ctx, item) } finally { approved = false }
        }
    }
}
