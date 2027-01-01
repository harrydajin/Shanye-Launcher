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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.cardStroke
import com.example.carlauncher.theme.themeShapes
import com.example.carlauncher.ui.anim.PressableBox

/** 从首次引导或其它入口跳转到「设置 → 云端服务」。 */
object ServiceAccessNav {
    var request by mutableIntStateOf(0)
        private set

    fun open() {
        request += 1
    }

    /** 消费一次跳转请求；返回 true 表示本次应切到账号分类。 */
    fun consume(): Boolean {
        if (request <= 0) return false
        request = 0
        return true
    }
}

/**
 * 开源构建首次启动的账号接入向导：
 * 解释账号服务 / 自建服务 / 仅本地三种用法，不强制用户配置服务器。
 */
@Composable
fun ServiceOnboardingDialog(
    onConfigure: () -> Unit,
    onLocalOnly: () -> Unit,
    onDismiss: () -> Unit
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
                    text = "选择使用方式",
                    color = t.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "桌面默认在本地运行。无需账号，安装后即可使用。",
                    color = t.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 21.sp
                )
                Spacer(Modifier.height(12.dp))
                OnboardingLine("桌面、灵动岛和本地壁纸可直接使用。安装山野语音后，离线唤醒和中文听写会自动就绪。")
                Spacer(Modifier.height(8.dp))
                OnboardingLine("需要在线识别、AI 对话或云端资源时，在「设置 → 云端服务」填写 HTTPS 地址。仅在服务器要求时登录。")
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    PressableBox(onClick = onLocalOnly) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(themeShapes().chipCorner))
                                .background(t.textPrimary.copy(alpha = 0.06f))
                                .padding(horizontal = 18.dp, vertical = 11.dp)
                        ) {
                            Text("仅本地使用", color = t.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    PressableBox(onClick = onConfigure) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(themeShapes().chipCorner))
                                .background(t.accentSoft)
                                .padding(horizontal = 20.dp, vertical = 11.dp)
                        ) {
                            Text("配置自建服务", color = t.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingLine(text: String) {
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
