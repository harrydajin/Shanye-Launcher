package com.example.carlauncher.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.R
import com.example.carlauncher.net.CommunityReleases
import com.example.carlauncher.theme.LocalTokens

private data class ProjectLink(val label: String, val url: String, val qr: Int)

// 静态二维码只包含公开地址。打开本机信息或切换目标均无需联网。
private val projectLinks = listOf(
    ProjectLink("项目主页", CommunityReleases.PROJECT, R.drawable.project_home_qr),
    ProjectLink("版本下载", CommunityReleases.PAGE, R.drawable.project_release_qr),
    ProjectLink("问题反馈", CommunityReleases.ISSUES, R.drawable.project_issues_qr),
    ProjectLink("开源许可", CommunityReleases.LICENSE, R.drawable.project_license_qr),
)

@Composable
internal fun ProjectAbout(version: String, initial: Int = 0) {
    var index by rememberSaveable { mutableIntStateOf(initial) }
    val link = projectLinks[index]
    val t = LocalTokens.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    Section(null) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 520.dp
            val details: @Composable () -> Unit = {
                Text("山野桌面  $version", fontSize = 21.sp, fontWeight = FontWeight.SemiBold,
                    color = t.textPrimary)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    projectLinks.forEachIndexed { i, entry ->
                        val selected = i == index
                        Text(entry.label, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            color = if (selected) t.onAccent else t.textSecondary,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp))
                                .background(if (selected) t.accent else t.textSecondary.copy(alpha = .08f))
                                .clickable(role = Role.Tab) { index = i }
                                .padding(horizontal = 13.dp, vertical = 11.dp))
                    }
                }
                Column(Modifier.fillMaxWidth().clickable(onClickLabel = "复制链接") {
                    clipboard.setText(AnnotatedString(link.url))
                    if (android.os.Build.VERSION.SDK_INT < 33)
                        Toast.makeText(context, "已复制${link.label}链接", Toast.LENGTH_SHORT).show()
                }.padding(top = 10.dp, bottom = 3.dp)) {
                    Text(link.url, color = t.textPrimary, fontSize = 15.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("手机扫码打开  ·  点网址复制  ·  Apache-2.0", color = t.textSecondary, fontSize = 13.sp)
                }
            }
            val qr: @Composable () -> Unit = {
                Image(bitmap = ImageBitmap.imageResource(link.qr), contentDescription = "${link.label}二维码",
                    modifier = Modifier.size(146.dp).clip(RoundedCornerShape(12.dp))
                        .background(Color.White).padding(3.dp), filterQuality = FilterQuality.None)
            }
            if (compact) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { details(); qr() }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f)) { details() }
                    qr()
                }
            }
        }
    }
}
