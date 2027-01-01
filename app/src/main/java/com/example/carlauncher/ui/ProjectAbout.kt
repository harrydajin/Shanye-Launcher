package com.example.carlauncher.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

// 静态二维码只包含公开地址，切换标签无需联网。
internal enum class ProjectLink(val label: String, val url: String, val qr: Int) {
    WEBSITE("山野官网", CommunityReleases.WEBSITE, R.drawable.project_website_qr),
    RELEASE("版本下载", CommunityReleases.CNB_RELEASES, R.drawable.project_cnb_qr),
    PROJECT("GitHub", CommunityReleases.PROJECT, R.drawable.project_home_qr),
    ISSUES("问题反馈", CommunityReleases.ISSUES, R.drawable.project_issues_qr),
    LICENSE("开源许可", CommunityReleases.LICENSE, R.drawable.project_license_qr),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProjectAbout(version: String, initial: ProjectLink = ProjectLink.WEBSITE) {
    var link by rememberSaveable(initial) { mutableStateOf(initial) }
    val t = LocalTokens.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    Section(null) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 520.dp
            val details: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("山野桌面  $version", fontSize = 21.sp, fontWeight = FontWeight.SemiBold,
                        color = t.textPrimary, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link.url))
                            .addCategory(Intent.CATEGORY_BROWSABLE)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        try {
                            context.startActivity(intent)
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, "未找到浏览器，请用手机扫码或点网址复制", Toast.LENGTH_LONG).show()
                        } catch (_: SecurityException) {
                            Toast.makeText(context, "系统限制打开链接，请用手机扫码或点网址复制", Toast.LENGTH_LONG).show()
                        }
                    }) {
                        Text(if (link == ProjectLink.WEBSITE) "打开官网" else "打开链接", color = t.accent)
                    }
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProjectLink.entries.forEach { entry ->
                        val selected = entry == link
                        Text(entry.label, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            color = if (selected) t.onAccent else t.textSecondary,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp))
                                .background(if (selected) t.accent else t.textSecondary.copy(alpha = .08f))
                                .selectable(selected = selected, role = Role.Tab) { link = entry }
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
                if (link == ProjectLink.ISSUES) ReportButton()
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
