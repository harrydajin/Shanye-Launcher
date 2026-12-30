package com.shanoye.island

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas as GCanvas
import android.graphics.Paint as APaint
import android.graphics.Typeface
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// ======================================================================== 语音 / 天气详情面板

internal fun uncertainReply(reply: String) = listOf("没听清", "没有", "未能", "未确认", "暂时", "失败", "重试", "无法", "请说", "不可用", "超时", "？")
    .any { it in reply }

internal fun voiceMoodForReply(voice: IslandVoice): Int {
    if (voice.phase == "done" && uncertainReply(voice.reply)) return XiaoYe.DOUBT
    return XiaoYe.voiceMood(voice.phase) ?: XiaoYe.IDLE
}

internal fun quickResult(voice: IslandVoice): Boolean =
    NavFeedback.isReceipt(voice) ||
    (voice.display == com.shanoye.uikit.VoiceDisplay.BRIEF &&
        (voice.phase in setOf("preparing","speaking","done") ||
            (voice.phase == "processing" && voice.progress.isNotBlank()))) ||
    voice.display.isEmpty() && voice.phase in setOf("preparing", "speaking", "done") &&
        voice.reply.length in 1..22 && !uncertainReply(voice.reply) &&
        listOf("音量", "已静音", "已恢复音量", "下一首", "上一首", "正在打开", "已切换至",
            "好的，已暂停", "好的，开始播放", "好的，继续播放", "当前音量", "当前已静音")
            .any { voice.reply.startsWith(it) }

@Composable
internal fun VoicePanel(
    skin: IslandPalette,
    voice: IslandVoice,
    phase: State<Float>,
    onCancel: () -> Unit,
    onTouch: () -> Unit
) {
    val level by animateFloatAsState(
        voice.level.coerceIn(0f, 1f),
        animationSpec = tween(90),
        label = "voiceLevel"
    )
    val waking = voice.phase == "waking"
    val opening = voice.phase == "listening" && !voice.micReady
    val listening = voice.phase == "listening" && voice.micReady
    val processing = voice.phase == "processing"
    val preparing = voice.phase == "preparing"
    val speaking = voice.phase == "speaking"
    val done = voice.phase == "done"
    val replyMode = (preparing || speaking || done) && voice.reply.isNotBlank()
    val replyLen = voice.reply.length
    val petMood = voiceMoodForReply(voice)
    val status = when {
        waking -> "小野正在回应"
        opening -> "正在打开麦克风"
        listening -> "小野正在听"
        processing -> voice.progress.ifBlank { "小野正在处理" }
        preparing -> "小野正在准备回复"
        speaking -> "小野正在说"
        done -> if (uncertainReply(voice.reply)) "需要你确认" else "小野的回复"
        else -> "小野语音助手"
    }
    val plainMain = when {
        waking || opening -> "我在呢"
        listening -> voice.partial.ifBlank { "请说话…" }
        processing -> voice.text.ifBlank { "正在识别…" }
        else -> ""
    }
    val mainText = if (replyMode) voice.reply else plainMain
    val mainFontSize = when {
        waking || listening -> 25.sp
        replyMode -> when {
            replyLen <= 28 -> 23.sp
            replyLen <= 64 -> 20.sp
            else -> 17.sp
        }
        else -> 22.sp
    }
    val mainMaxLines = when {
        replyMode && replyLen <= 28 -> 3
        replyMode && replyLen <= 64 -> 4
        replyMode -> 5
        else -> 2
    }
    val hint = when {
        waking || opening -> "马上开始收音…"
        listening -> "说完稍停即可  ·  点 × 结束对话"
        processing -> "点 × 取消这次请求"
        preparing -> "点 × 结束对话"
        speaking -> "可直接插话或说唤醒词  ·  点 × 结束对话"
        done -> "点 × 收起"
        else -> ""
    }
    Column(
        Modifier.fillMaxSize().clickNoRipple { onTouch() }
            .padding(horizontal = 24.dp, vertical = 10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().height(44.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(skin.card)
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (preparing || speaking) Icons.Rounded.VolumeUp else Icons.Rounded.Mic,
                    null,
                    tint = skin.readableAccent,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("小野语音", color = skin.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                status,
                color = if (waking || listening || preparing || speaking) skin.readableAccent else skin.text2,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.weight(1f))
            // 44dp 触控热区：图标保持 20dp，四周透明可点，行车时更容易点中
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickNoRipple { onCancel() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Close, if (done) "收起回复" else "结束对话", tint = skin.text2, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(
            Modifier.fillMaxWidth().weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PetBadge(skin, Modifier.size(124.dp), mood = petMood, pulse = {
                    when {
                        listening -> level.coerceIn(0f, 1f) * 0.075f
                        speaking || waking -> 0.031f * sin(phase.value * 9f) + 0.016f * sin(phase.value * 15.5f)
                        else -> 0f
                    }
                })
                Spacer(Modifier.height(4.dp))
                // 小野表情下方的声纹：聆听时跟随真实麦克风电平，准备/处理/播报时轻幅流动
                VoiceWaveBars(
                    level = level,
                    listening = listening,
                    speaking = speaking,
                    active = waking || listening || processing || preparing || speaking,
                    phase = phase,
                    skin = skin,
                    modifier = Modifier.width(118.dp).height(26.dp)
                )
            }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                if (replyMode && voice.text.isNotBlank()) {
                    // 回复优先：用户原话缩成一行提示，把空间留给 AI 回复正文
                    Text(
                        text = voice.text,
                        color = skin.text2,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(5.dp))
                }
                Text(
                    text = mainText,
                    color = if (listening && voice.partial.isBlank()) skin.text2 else skin.text,
                    fontSize = mainFontSize,
                    fontWeight = FontWeight.Bold,
                    lineHeight = (mainFontSize.value * 1.15f).sp,
                    maxLines = mainMaxLines,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                Text(text = hint, color = skin.text3, fontSize = 11.5.sp, maxLines = 1)
            }
        }
    }
}

/** 语音面板小野表情下方的收音律动条：中间高两边低，随真实收音电平跳动 */
@Composable
internal fun VoiceWaveBars(
    level: Float,
    listening: Boolean,
    speaking: Boolean,
    active: Boolean,
    phase: State<Float>,
    skin: IslandPalette,
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val ph = phase.value
        val n = 9
        val gap = 4.2.dp.toPx()
        val barW = ((size.width - gap * (n - 1)) / n).coerceIn(2.4.dp.toPx(), 4.6.dp.toPx())
        val total = barW * n + gap * (n - 1)
        val startX = (size.width - total) / 2f
        val maxH = size.height
        val minBar = minOf(2.2.dp.toPx(), maxH)
        val center = (n - 1) / 2f
        for (i in 0 until n) {
            // 中间高、两端低，像一条自然起伏的声波
            val env = 1f - abs(i - center) / center * 0.62f
            val wave = abs(sin(ph * (3.8f + i * 0.42f) + i * 0.85f))
            val voice = level.coerceIn(0f, 1f)
            val energy = when {
                listening -> {
                    // 静音时也保留一条轻轻起伏的低波形，开口后随真实电平明显拔高
                    val body = 0.28f + 0.52f * voice
                    body * (0.45f + 0.55f * wave)
                }
                speaking -> 0.40f + 0.32f * wave
                active -> 0.36f + 0.24f * wave
                else -> 0.18f
            }
            val h = (maxH * env * (0.22f + 0.78f * energy)).coerceIn(minBar, maxH)
            val x = startX + i * (barW + gap)
            drawRoundRect(
                color = skin.readableAccent.copy(
                    alpha = when {
                        listening -> (0.74f + 0.26f * voice).coerceIn(0f, 1f)
                        speaking -> 0.74f
                        active -> 0.58f
                        else -> 0.32f
                    }
                ),
                topLeft = Offset(x, (size.height - h) / 2f),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

@Composable
internal fun VoiceOrb(
    level: Float,
    active: Boolean,
    listening: Boolean,
    phase: State<Float>,
    skin: IslandPalette,
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        val ph = phase.value
        val r = size.minDimension * 0.42f
        if (r <= 0f) return@Canvas
        val c = Offset(size.width / 2f, size.height / 2f)
        val glow = if (active) 0.22f + 0.25f * level else 0.14f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(skin.readableAccent.copy(alpha = glow), Color.Transparent),
                center = c,
                radius = r * 1.55f
            ),
            radius = r * 1.55f,
            center = c
        )
        drawCircle(color = skin.readableAccent.copy(alpha = 0.20f), radius = r, center = c)
        drawCircle(
            color = skin.readableAccent.copy(alpha = 0.38f + 0.35f * level),
            radius = r,
            center = c,
            style = Stroke(width = (1.6f + level * 1.4f).dp.toPx())
        )
        if (listening) {
            val ringR = r * (1.05f + 0.22f * ((ph * 0.55f) % 1f))
            drawCircle(
                color = skin.readableAccent.copy(alpha = 0.22f * (1f - ((ph * 0.55f) % 1f))),
                radius = ringR,
                center = c,
                style = Stroke(width = 2.dp.toPx())
            )
        }
        // 真实收音电平驱动的 5 根声纹
        val n = 5
        val barW = 4.5.dp.toPx()
        val gap = 5.dp.toPx()
        val total = barW * n + gap * (n - 1)
        val startX = (size.width - total) / 2f
        val maxH = (r * 1.15f).coerceAtLeast(1f)
        val minBar = minOf(4.dp.toPx(), maxH)
        for (i in 0 until n) {
            val wave = abs(sin(ph * (4.2f + i * 1.15f) + i * 1.3f))
            val shape = (0.35f + 0.65f * wave)
            val h = if (listening) {
                (maxH * (0.12f + 0.88f * level * shape)).coerceIn(minBar, maxH)
            } else {
                (maxH * (if (active) 0.16f + 0.08f * wave else 0.12f)).coerceIn(minBar, maxH)
            }
            val x = startX + i * (barW + gap)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.92f),
                topLeft = Offset(x, c.y - h / 2f),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}
