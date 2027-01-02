package com.example.carlauncher.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.net.*
import com.example.carlauncher.theme.LocalTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/** Only generate verified, public full-package links, even when a private mirror is configured. */
internal fun publicQr(link: String): Bitmap {
    require(link == CommunityReleases.manualUrl(link, CommunityReleases.line(link) == "GitHub"))
    return linkQrBitmap(link)
}

internal fun linkQrBitmap(link: String): Bitmap {
    require(link.startsWith("https://"))
    val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 384, 384)
    val pixels = IntArray(384*384) { if (matrix[it%384,it/384]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(pixels,384,384,Bitmap.Config.ARGB_8888)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ToolDetails(
    tool: ToolInstaller.Tool, title: String, local: Long, localName: String,
    info: ToolInstaller.Info?, compatible: Boolean
) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    var mode by remember { mutableStateOf("") }
    val version = info?.versionStatus(local, localName)
    val download = info?.takeIf { compatible && version?.canInstall == true }
    val details = listOfNotNull(
        localName.takeIf { info == null && local > 0 && it.isNotBlank() }?.let { "本机 $it" },
        info?.let {
            when (version) {
                ToolInstaller.VersionStatus.LOCAL_NEWER, ToolInstaller.VersionStatus.UNKNOWN ->
                    "${it.provider} ${it.versionName}"
                else -> it.provider
            }
        },
        info?.abi?.takeIf { it.isNotBlank() } ?: if (tool.id == "voice") ToolInstaller.toolAbis(ctx).firstOrNull() else null,
        if (tool.id == "voice" && download != null) (if (download.appOnly) "轻量更新" else "完整包") else null,
        download?.size?.takeIf { it > 0 }?.let { PackageTransfer.size(it) })
    FlowRow(Modifier.fillMaxWidth().padding(start = 60.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (details.isNotEmpty()) Text(details.joinToString("  ·  "), modifier = Modifier.align(Alignment.CenterVertically),
            fontSize = 13.sp, color = t.textSecondary)
        Row {
            TextButton(onClick={mode="更新日志"}) { Text("更新日志",color=t.accent) }
            TextButton(onClick={mode="扫码下载"}) { Text("扫码下载",color=t.accent) }
        }
    }
    if (mode.isBlank()) return
    val qr = mode == "扫码下载"
    val fromCloud = info?.source?.isNotBlank() == true
    var github by remember(mode) { mutableStateOf(false) }
    var text by remember(mode, info, github) { mutableStateOf("正在读取…") }
    var bitmap by remember(mode, info, github) { mutableStateOf<Bitmap?>(null) }
    var openPage by remember(mode, info, github) { mutableStateOf(false) }
    LaunchedEffect(mode, info, github, local, localName, compatible) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val cached = info?.takeIf { it.source.isBlank() }
                if (qr) {
                    val asset = if (cached == null) CommunityReleases.select(CommunityReleases.fetch(),tool.id,ToolInstaller.toolAbis(ctx)) else null
                    val link = CommunityReleases.manualUrl(cached?.url ?: requireNotNull(asset).url, github)
                    val block = ToolInstaller.unsupported(ctx,tool,cached?.versionName ?: asset?.versionName.orEmpty())
                    if (block != null) return@runCatching ("当前公开安装包不适合这台车机。"+block) to null
                    link.substringAfterLast('/') + "\n完整安装包，手机下载后可用 U 盘在车机安装。" to publicQr(link)
                } else {
                    val topic = mapOf("voice" to "语音", "wallpaper" to "壁纸", "obdbridge" to "车况", "island" to "灵动岛")[tool.id] ?: title
                    val history = ctx.assets.list("release-notes").orEmpty().sortedDescending().flatMap { file ->
                        ctx.assets.open("release-notes/$file").bufferedReader().use { input ->
                            ChangeLog.forTool(input.readText(), topic).map {
                                file.removePrefix("release-v").removeSuffix(".md")+"  ·  "+it.title+"\n"+it.text
                            }
                        }
                    }
                    val note = when {
                        fromCloud -> info?.note.orEmpty()
                        cached != null && version == ToolInstaller.VersionStatus.UPDATE && compatible ->
                            runCatching {
                                val tag = CommunityReleases.select(CommunityReleases.fetch(),"app",emptyList()).versionName
                                ChangeLog.forTool(CommunityReleases.releaseNotes(tag), topic)
                                    .joinToString("\n") { it.title + "  " + it.text }
                            }.getOrDefault("")
                        else -> ""
                    }
                    val summary = if (note.isBlank() || info == null) "" else {
                        val heading = if (compatible) info.noteTitle(local, localName) else "${info.provider} ${info.versionName}"
                        "$heading\n" + note.take(2500) + "\n\n"
                    }
                    (summary + if (history.isEmpty()) "此工具暂无单独说明" else
                        "随桌面发布的相关变化\n\n"+history.take(8).joinToString("\n\n")) to null
                }
            }
        }
        result.onSuccess { text = it.first; bitmap = it.second }
            .onFailure {
                text = if (qr) "未能读取清单，请扫码打开公开版本页，选择完整安装包。" else "暂时无法读取更新日志"
                openPage = qr
            }
    }
    AlertDialog(onDismissRequest={mode=""}, containerColor=t.surface.copy(alpha=1f),
        title={ Text("$title · $mode", color=t.textPrimary) },
        text={ Column(Modifier.verticalScroll(rememberScrollState())) {
            if (qr) Row(Modifier.align(Alignment.CenterHorizontally)) {
                listOf("CNB 国内", "GitHub").forEachIndexed { i, name ->
                    TextButton(onClick = { github = i == 1 }) {
                        Text(if (github == (i == 1)) "✓ $name" else name, color = if (github == (i == 1)) t.accent else t.textSecondary)
                    }
                }
            }
            bitmap?.let { Image(it.asImageBitmap(), "完整包下载二维码", Modifier.size(205.dp).align(Alignment.CenterHorizontally),filterQuality=FilterQuality.None) }
            if (openPage) Image(androidx.compose.ui.res.painterResource(if (github)
                com.example.carlauncher.R.drawable.project_release_qr else com.example.carlauncher.R.drawable.project_cnb_qr),
                "公开版本页",Modifier.size(186.dp).align(Alignment.CenterHorizontally))
            Text(text,color=t.textSecondary,fontSize=15.sp,lineHeight=23.sp)
            if (qr) Text("二维码只含公开地址。使用自建云端请点工具页的安装按钮。",color=t.textSecondary,fontSize=13.sp)
        } }, confirmButton={TextButton(onClick={mode=""}) {Text("关闭",color=t.accent)}})
}
