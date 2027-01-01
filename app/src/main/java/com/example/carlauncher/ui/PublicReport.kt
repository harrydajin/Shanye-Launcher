package com.example.carlauncher.ui

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.BuildConfig
import com.example.carlauncher.net.ToolInstaller
import com.example.carlauncher.theme.LocalTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 公开反馈从固定字段生成，不读取私人诊断包、日志、配置和设备标识。 */
internal object PublicReport {
    private val version = Regex("""[0-9]{1,8}(?:\.[0-9]{1,8}){2}""")
    private val abis = setOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
    fun render(sdk: Int, width: Int, height: Int, abi: String, versions: Map<String, String>) = buildString {
        appendLine("系统 API $sdk · ${width}×$height · ${abi.takeIf { it in abis } ?: "未知架构"}")
        for ((id, name) in listOf("app" to "桌面", "voice" to "语音", "wallpaper" to "壁纸",
            "island" to "灵动岛", "obdbridge" to "车况桥")) {
            val v = versions[id].orEmpty()
            appendLine("$name " + when {
                v.isBlank() -> "未检测到"
                version.matches(v) -> v
                else -> "版本未知"
            })
        }
        appendLine()
        appendLine("操作步骤")
        appendLine()
        appendLine("实际表现")
        appendLine()
        append("期望结果")
    }

    fun generate(ctx: Context): String {
        val metrics = ctx.resources.displayMetrics
        val versions = ToolInstaller.tools.associate { it.id to ToolInstaller.installedName(ctx, it.pkg) }
        return render(Build.VERSION.SDK_INT, metrics.widthPixels, metrics.heightPixels,
            Build.SUPPORTED_ABIS.firstOrNull().orEmpty(), versions + ("app" to BuildConfig.VERSION_NAME))
    }
}

@Composable
internal fun ReportButton() {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val t = LocalTokens.current
    var preview by remember { mutableStateOf(false) }
    TextButton(onClick = { preview = true }) { Text("预览脱敏报告", color = t.accent) }
    if (!preview) return
    val report by produceState("", ctx) { value = withContext(Dispatchers.IO) { PublicReport.generate(ctx) } }
    AlertDialog(onDismissRequest = { preview = false }, containerColor = t.surface.copy(alpha = 1f),
        title = { Text("问题反馈", color = t.textPrimary) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("只在本机生成。复制后自行粘贴到 GitHub，并补充问题描述。请勿附上账号、位置或原始诊断包。",
                color = t.textSecondary, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            Text(report, color = t.textPrimary, fontSize = 15.sp)
        } },
        confirmButton = { TextButton(enabled = report.isNotBlank(), onClick = {
            clipboard.setText(AnnotatedString(report))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "已复制脱敏报告", Toast.LENGTH_SHORT).show()
            preview = false
        }) { Text("复制报告", color = t.accent) } },
        dismissButton = { TextButton(onClick = { preview = false }) { Text("关闭", color = t.textSecondary) } })
}
