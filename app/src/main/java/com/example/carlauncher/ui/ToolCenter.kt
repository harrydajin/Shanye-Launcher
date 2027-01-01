package com.example.carlauncher.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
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

/** Only generate public GitHub asset links, even when a private mirror is configured. */
internal fun publicQr(link: String): Bitmap {
    val uri = java.net.URI(link)
    require(link.startsWith(CommunityReleases.PAGE + "/download/") && uri.query == null && uri.fragment == null &&
        uri.path.substringAfterLast('/').matches(Regex("Shanye-[a-zA-Z0-9_.-]+[.]apk")))
    val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 384, 384)
    val pixels = IntArray(384*384) { if (matrix[it%384,it/384]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(pixels,384,384,Bitmap.Config.ARGB_8888)
}

@Composable
internal fun ToolDetails(tool:ToolInstaller.Tool, title:String, installed:String, state:ToolInstaller.UiState) {
    val info = state.remote
    val ctx = LocalContext.current
    val t = LocalTokens.current
    var mode by remember { mutableStateOf("") }
    val chip = listOfNotNull(installed.takeIf { it.isNotBlank() && it != "—" }?.let { "本机 $it" },
        info?.let { "可用 " + it.versionName },
        info?.abi?.takeIf { it.isNotBlank() } ?: if (tool.id == "voice") ToolInstaller.toolAbis(ctx).firstOrNull() else null,
        info?.size?.takeIf { it > 0 }?.let { PackageTransfer.size(it) })
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 60.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (chip.isNotEmpty()) Text(chip.joinToString("  ·  "), fontSize=13.sp,color=t.textSecondary)
        TextButton(onClick={mode="更新日志"}) { Text("更新日志",color=t.accent) }
        TextButton(onClick={mode="扫码下载"}) { Text("扫码下载",color=t.accent) }
        if (state.busy && PackageTransfer.active(tool.id)) TextButton(onClick={PackageTransfer.cancel(tool.id)}) {
            Text("取消下载",color=t.accent)
        }
    }
    if (mode.isBlank()) return
    val qr = mode == "扫码下载"
    val fromCloud = info?.source?.isNotBlank() == true
    var text by remember(mode) { mutableStateOf("正在读取…") }
    var bitmap by remember(mode) { mutableStateOf<Bitmap?>(null) }
    var openPage by remember(mode) { mutableStateOf(false) }
    LaunchedEffect(mode, info) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val cached = info?.takeIf { it.source.isBlank() }
                if (qr) {
                    val asset = if (cached == null) CommunityReleases.select(CommunityReleases.fetch(),tool.id,ToolInstaller.toolAbis(ctx)) else null
                    val link = cached?.url ?: requireNotNull(asset).url
                    val block = ToolInstaller.unsupported(ctx,tool,cached?.versionName ?: asset?.versionName.orEmpty())
                    if (block != null) return@runCatching ("当前公开安装包不适合这台车机。"+block) to null
                    link.substringAfterLast('/') + "\n仅供手机下载，复制到 U 盘后在车机安装。" to publicQr(link)
                } else {
                    val topic = mapOf("voice" to "语音", "wallpaper" to "壁纸", "obdbridge" to "车况", "island" to "灵动岛")[tool.id] ?: title
                    val local = ctx.assets.list("release-notes").orEmpty().sortedDescending().flatMap { file ->
                        ctx.assets.open("release-notes/$file").bufferedReader().use { input ->
                            ChangeLog.lines(input.readText()).filter { topic in it.title }.map {
                                file.removePrefix("release-v").removeSuffix(".md")+"  ·  "+it.title+"\n"+it.text
                            }
                        }
                    }
                    val note = when {
                        fromCloud -> info?.note.orEmpty()
                        cached != null && cached.isNewer(state.localCode,state.localName) && state.localCode > 0 ->
                            runCatching {
                                val tag = CommunityReleases.select(CommunityReleases.fetch(),"app",emptyList()).versionName
                                ChangeLog.lines(CommunityReleases.releaseNotes(tag)).filter { topic in it.title }
                                    .joinToString("\n") { it.title + "  " + it.text }
                            }.getOrDefault("")
                        else -> ""
                    }
                    val summary = if (note.isBlank()) "" else "可用版本 ${info?.versionName}\n" + note.take(2500)+"\n\n"
                    (summary + if (local.isEmpty()) "此工具暂无单独说明" else
                        "随桌面发布的相关变化\n\n"+local.take(8).joinToString("\n\n")) to null
                }
            }
        }
        result.onSuccess { text = it.first; bitmap = it.second }
            .onFailure { text = "无法连接 GitHub，可用手机打开公共版本页选取对应安装包。"; openPage = qr }
    }
    AlertDialog(onDismissRequest={mode=""}, containerColor=t.surface.copy(alpha=1f),
        title={ Text("$title · $mode", color=t.textPrimary) },
        text={ Column(Modifier.verticalScroll(rememberScrollState())) {
            bitmap?.let { Image(it.asImageBitmap(), "GitHub 下载二维码", Modifier.size(205.dp).align(Alignment.CenterHorizontally),filterQuality=FilterQuality.None) }
            if (openPage) Image(androidx.compose.ui.res.painterResource(com.example.carlauncher.R.drawable.project_release_qr),
                "GitHub 版本页",Modifier.size(186.dp).align(Alignment.CenterHorizontally))
            Text(text,color=t.textSecondary,fontSize=15.sp,lineHeight=23.sp)
            if (qr) Text("仅链接 GitHub 公开版本，云端安装请使用工具页的安装按钮。",color=t.textSecondary,fontSize=13.sp)
        } }, confirmButton={TextButton(onClick={mode=""}) {Text("关闭",color=t.accent)}})
}
