package com.example.carlauncher.voice

import android.util.Log
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * 灵动岛未安装/不可用时，桌面自带的语音备用面板状态。
 *
 * 字段与灵动岛的语音状态对齐：waking → listening → processing → preparing →
 * speaking → done，另带云端解析标记，保证没装灵动岛时语音交互仍然完整可见。
 */
object VoiceFallbackUi {

    data class State(
        val phase: String = "idle",
        val partial: String = "",
        val text: String = "",
        val reply: String = "",
        val level: Float = 0f,
        val cloud: Boolean = false,
        /** 本轮实际使用的语音识别服务，用于面板标注 */
        val asrService: String = "",
        val shownAt: Long = 0L,
        val seq: Long = 0L
    )

    var state by mutableStateOf(State())
        private set

    fun update(
        phase: String,
        partial: String,
        text: String,
        reply: String,
        level: Float,
        cloud: Boolean,
        asrService: String = ""
    ) {
        val old = state
        val newTurn = old.phase == "idle" || phase == "waking" || old.phase == "done"
        val newSeq = if (newTurn && phase != "idle") old.seq + 1L else old.seq
        val shownAt = if (phase != "idle" && (old.phase == "idle" || newTurn)) {
            System.currentTimeMillis()
        } else {
            old.shownAt
        }
        state = State(
            phase = phase,
            partial = partial,
            text = text,
            reply = reply,
            level = level.coerceIn(0f, 1f),
            cloud = cloud,
            asrService = asrService,
            shownAt = shownAt,
            seq = if (phase == "idle") old.seq + 1L else newSeq
        )
    }

    fun dismiss() {
        state = State(phase = "idle", seq = state.seq + 1L)
    }

    fun isActive(): Boolean = state.phase != "idle"
}

/**
 * 备用语音面板：视觉沿用森林绿声纹球 + 深色玻璃文字板，支持完整语音阶段和云端标记。
 * 仅当灵动岛未安装或未能拉起时由 VoiceLinkHub/IslandVoiceBridge 激活。
 */
@Composable
fun VoiceFallbackPanel(floating: Boolean = true) {
    val s = VoiceFallbackUi.state
    if (s.phase == "idle") return

    val ctx = LocalContext.current
    val level by animateFloatAsState(
        targetValue = if (s.phase == "listening" || s.phase == "waking") s.level else 0f,
        animationSpec = tween(110, easing = FastOutSlowInEasing),
        label = "voiceFallbackLevel"
    )

    LaunchedEffect(s.phase, s.seq) {
        if (s.phase == "done") {
            val dwell = (4500L + s.reply.length * 80L).coerceAtMost(12_000L)
            delay(dwell)
            val now = VoiceFallbackUi.state
            if (now.seq == s.seq && now.phase == "done") VoiceFallbackUi.dismiss()
        }
    }

    val listening = s.phase == "listening"
    val showingReply = s.phase == "preparing" || s.phase == "speaking" || s.phase == "done"
    val asrLabel = VoiceBridge.asrServiceLabel(s.asrService)
    val headline = when (s.phase) {
        "waking" -> "我在呢"
        "listening" -> s.partial.ifBlank { "请说话…" }
        "processing" -> s.text.ifBlank { "正在理解…" }
        "preparing", "speaking" -> s.reply.ifBlank { "正在准备回复…" }
        "done" -> s.reply.ifBlank { "已完成" }
        else -> ""
    }
    val hint = when (s.phase) {
        "waking" -> "马上开始收音…"
        "listening" -> if (s.partial.isBlank()) "正在聆听 · 点空白处取消" else "正在听 · 继续说，停顿后自动结束"
        "processing" -> "正在理解…"
        "preparing" -> "准备播报…"
        "speaking" -> "正在播报…"
        "done" -> "已完成"
        else -> ""
    }

    Box(
        Modifier
            .fillMaxSize()
            .then(
                if (floating) Modifier.background(Color.Transparent)
                else Modifier.background(Color.Black.copy(alpha = 0.32f))
            )
            .pointerInput(Unit) {
                detectTapGestures {
                    val now = VoiceFallbackUi.state
                    val age = System.currentTimeMillis() - now.shownAt
                    if (age < 900L) return@detectTapGestures
                    Log.i("VoiceFallbackPanel", "点击面板空白处，phase=${now.phase}")
                    if (now.phase == "done") {
                        VoiceFallbackUi.dismiss()
                    } else {
                        VoiceLinkHub.cancel(ctx, "点击语音备用面板取消")
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.width(760.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            VoiceOrb(
                level = if (listening || s.phase == "waking") level else 0f,
                listening = listening
            )

            Spacer(Modifier.height(22.dp))

            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xF2141B24))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(22.dp))
                    .padding(horizontal = 26.dp, vertical = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val showAsr = s.phase != "waking" && asrLabel.isNotEmpty()
                    val showCloud = showingReply && s.cloud
                    if (showAsr || showCloud) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (showAsr) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Color.White.copy(alpha = 0.10f))
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "识别 · $asrLabel",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color(0xFFD8E4ED)
                                    )
                                }
                            }
                            if (showCloud) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Color(0xFF2FD3A2).copy(alpha = 0.18f))
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "云端解析",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color(0xFF7BF0D0)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        text = headline,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 38.sp,
                        color = Color(0xFFF4FFF9),
                        textAlign = TextAlign.Center,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = hint,
                        fontSize = 14.sp,
                        color = Color(0xFF8FA3B4),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

