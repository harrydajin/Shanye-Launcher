package com.example.carlauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.ui.anim.PressableBox
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.cardStroke
import com.example.carlauncher.theme.themeShapes

/**
 * 首次安装时的说明：标准模式与 Root 可选增强的关系。
 *
 * 不自动申请 Root；需要增强功能的用户可以直接在这里主动获取，
 * 也可以稍后在「关于桌面 → 设备适配 → Root 权限」里再申请。
 */
@Composable
fun RootEnhancementNoticeDialog(
    onDismiss: () -> Unit,
    onGrantRoot: () -> Unit
) {
    val t = LocalTokens.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier
                .fillMaxWidth(0.86f)
                .clip(RoundedCornerShape(themeShapes().cardCorner))
                .background(t.surface)
                .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline)
                .padding(24.dp)
        ) {
            Column {
                Text(
                    text = "关于 Root 权限",
                    color = t.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "山野桌面默认以标准模式运行，不会自动申请 Root；容器与导航卡片会先做一轮无 Root 能力检测。",
                    color = t.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 21.sp
                )
                Spacer(Modifier.height(12.dp))
                NoticeLine("标准模式：应用全屏打开，导航卡片的搜索、回家、加油站等入口直接通过普通方式工作。")
                Spacer(Modifier.height(8.dp))
                NoticeLine("需要 Root 的可选增强：应用容器、系统小部件、停用预装应用、底栏关屏/返回注入等；系统确需 Root 时功能入口会说明并引导授权。")
                Spacer(Modifier.height(8.dp))
                NoticeLine("你可以现在主动申请：点「获取 Root 权限」；若系统直接弹出授权框就选「允许」，若没有弹框会引导打开 Magisk → 超级用户勾选本应用，返回后自动复检。不授权也不影响桌面其它功能。")
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    PressableBox(onClick = onDismiss) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(themeShapes().chipCorner))
                                .background(t.textPrimary.copy(alpha = 0.08f))
                                .padding(horizontal = 18.dp, vertical = 11.dp)
                        ) {
                            Text("暂不开启", color = t.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    PressableBox(onClick = onGrantRoot) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(themeShapes().chipCorner))
                                .background(t.accentSoft)
                                .padding(horizontal = 20.dp, vertical = 11.dp)
                        ) {
                            Text("获取 Root 权限", color = t.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoticeLine(text: String) {
    val t = LocalTokens.current
    Row(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .padding(top = 8.dp)
                .clip(RoundedCornerShape(50))
                .background(t.accent.copy(alpha = 0.7f))
                .size(6.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            color = t.textSecondary,
            fontSize = 14.sp,
            lineHeight = 21.sp
        )
    }
}