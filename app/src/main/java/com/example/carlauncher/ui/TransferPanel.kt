package com.example.carlauncher.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.net.PackageTransfer
import com.example.carlauncher.theme.LocalTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun transferStatus(id: String): PackageTransfer.Snapshot? {
    val ctx = LocalContext.current
    LaunchedEffect(id) {
        withContext(Dispatchers.IO) { PackageTransfer.restore(id, transferFile(ctx.cacheDir, id)) }
    }
    return PackageTransfer.watch(id).collectAsState().value
}

private fun transferFile(cache: File, id: String) = File(cache, if (id == "app") "update.apk" else "$id.apk")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransferPanel(id: String, status: PackageTransfer.Snapshot, busy: Boolean,
                           caption: String = "", resume: () -> Unit, discarded: () -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    val paused = status.paused
    val speed = when {
        paused || status.stopping -> ""
        status.rate <= 0 -> "正在连接"
        status.rate < 1048576 -> "${(status.rate / 1024).coerceAtLeast(1)} KB/s"
        else -> PackageTransfer.size(status.rate) + "/s"
    }
    val eta = when {
        status.eta <= 0 || status.stopping -> ""
        status.eta < 60 -> "约 ${status.eta} 秒"
        else -> "约 ${(status.eta + 59) / 60} 分钟"
    }
    val progress = if (status.percent >= 0) "${status.percent}%" else "下载中"
    val bytes = (if (status.bytes == 0L) "0 MB" else PackageTransfer.size(status.bytes)) +
        if (status.total > 0L) " / " + PackageTransfer.size(status.total) else ""
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(16.dp))
        .background(t.accentSoft).padding(horizontal = 16.dp, vertical = 10.dp)) {
        if (caption.isNotBlank()) Text(caption, color = t.textPrimary, fontSize = 15.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                status.stopping -> "正在暂停…"
                paused && status.percent < 0 -> "已暂停"
                paused -> "已暂停  $progress"
                else -> progress
            }, color = t.accent, fontSize = 17.sp, modifier = Modifier.weight(1f))
            if (paused) {
                TextButton(enabled = !busy, onClick = { confirm = true }) { Text("取消下载", color = t.textSecondary) }
                Button(enabled = !busy, onClick = resume, colors = ButtonDefaults.buttonColors(
                    containerColor = t.accent, contentColor = t.onAccent)) { Text("继续") }
            } else {
                TextButton(enabled = !status.stopping, onClick = { PackageTransfer.cancel(id) }) { Text("暂停", color = t.accent) }
            }
        }
        val bar = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(5.dp))
        if (status.percent >= 0 || paused) LinearProgressIndicator(progress = { status.percent.coerceAtLeast(0) / 100f },
            modifier = bar, color = t.accent, trackColor = t.hairline)
        else LinearProgressIndicator(modifier = bar, color = t.accent, trackColor = t.hairline)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            listOf(bytes, speed, eta).filter(String::isNotBlank).forEach { Text(it, color = t.textPrimary, fontSize = 14.sp) }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, containerColor = t.surface,
        title = { Text("取消下载？", color = t.textPrimary) },
        text = { Text("将清除已下载的部分。已安装的应用和设置不受影响。", color = t.textSecondary) },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("保留进度", color = t.accent) } },
        confirmButton = { TextButton(onClick = {
            confirm = false
            scope.launch {
                if (withContext(Dispatchers.IO) { PackageTransfer.discard(id, transferFile(ctx.cacheDir,id)) }) discarded()
                else Toast.makeText(ctx, "下载状态已变化，稍后重试", Toast.LENGTH_SHORT).show()
            }
        }) { Text("取消下载", color = t.accent) } })
}
