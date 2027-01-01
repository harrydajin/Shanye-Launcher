package com.example.carlauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

internal object FirstSetupNav {
    var pending by androidx.compose.runtime.mutableStateOf(false)
}
@Composable
fun ServiceOnboardingDialog(
    onGuide: () -> Unit,
    onConfigure: () -> Unit,
    onLocalOnly: () -> Unit,
    onDismiss: () -> Unit
) {
    val t = LocalTokens.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(themeShapes().cardCorner))
                .background(t.surface)
                .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline)
                .padding(24.dp)
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "欢迎使用山野桌面",
                    color = t.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "停车后用几步选好常用应用和权限。也可以跳过，稍后在「设置 → 常用」继续。",
                    color = t.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 21.sp
                )
                Spacer(Modifier.height(12.dp))
                OnboardingLine("先试用桌面，再选择默认桌面、导航和音乐。灵动岛、语音和壁纸可按需安装。")
                Spacer(Modifier.height(8.dp))
                OnboardingLine("离线唤醒与常用指令无需账号。AI 对话、语音选点和云端资源可在「设置 → 云端服务」按需配置。")
                Spacer(Modifier.height(18.dp))
                PressableBox(onClick = onGuide) {
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(themeShapes().chipCorner))
                        .background(t.accent).padding(14.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Text("开始设置", color = t.onAccent, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    androidx.compose.material3.TextButton(onClick = onLocalOnly) { Text("跳过，仅本地使用", color = t.textSecondary) }
                    androidx.compose.material3.TextButton(onClick = onConfigure) { Text("连接云端", color = t.accent) }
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
