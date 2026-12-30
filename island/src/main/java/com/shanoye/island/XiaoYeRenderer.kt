package com.shanoye.island

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.min

@Composable
internal fun PetFace(
    skin: IslandPalette, stateMood: Int = 0, surpriseSignal: Long = 0L,
    pulse: () -> Float = { 0f }, onTap: () -> Unit
) {
    var sample by remember(stateMood) { mutableStateOf<Int?>(null) }
    var resting by remember { mutableStateOf(false) }
    LaunchedEffect(surpriseSignal) {
        if (surpriseSignal > 0L) sample = XiaoYe.LISTENING
    }
    LaunchedEffect(sample, stateMood) {
        resting = false
        if (sample != null) {
            delay(3000)
            sample = null
        } else if (stateMood == XiaoYe.IDLE) {
            delay(24000)
            resting = true
        }
    }
    val mood = sample ?: if (resting) XiaoYe.ASLEEP else stateMood
    PetBadge(skin, Modifier.size(162.dp, 117.dp).clickNoRipple {
        sample = XiaoYe.next(mood)
        onTap()
    }, mood, pulse)
}

/** 两道短弧和一笔浅笑。透明底，不画头部、瞳孔、轮廓或光晕。 */
@Composable
internal fun PetBadge(
    skin: IslandPalette, modifier: Modifier = Modifier, mood: Int = 0,
    pulse: () -> Float = { 0f },
    calm: Boolean = false
) {
    val target = XiaoYe.shape(mood)
    var pose by remember { mutableStateOf(target) }
    val eyelid = remember { Animatable(1f) }
    val path = remember { Path() }
    val glance = remember { Animatable(0f) }
    val preview = remember { Animatable(0f) }
    LaunchedEffect(target) {
        // 连续点按也从屏幕当前轮廓接着变，不跳回上一个预设。
        val start = pose
        if (start != target) {
            animate(0f, 1f, animationSpec = tween(if (mood == XiaoYe.LISTENING) 120 else 220)) { value, _ ->
                pose = start.blend(target, value)
            }
            pose = target
        }
    }
    LaunchedEffect(mood, calm) {
        eyelid.snapTo(1f)
        glance.snapTo(0f)
        if (mood != XiaoYe.IDLE && mood != XiaoYe.LISTENING) return@LaunchedEffect
        var longPause = false
        while (true) {
            delay(if (calm) 7600L else if (longPause) kotlin.random.Random.nextLong(4750L, 6700L) else kotlin.random.Random.nextLong(3100L, 4300L))
            eyelid.animateTo(0f, tween(76))
            eyelid.animateTo(1f, tween(148))
            if (!calm && mood == XiaoYe.IDLE && !longPause) {
                glance.animateTo(if (kotlin.random.Random.nextBoolean()) 1f else -1f, tween(215))
                delay(590)
                glance.animateTo(0f, tween(310))
            }
            longPause = !longPause
        }
    }
    // 仅主动预览时补一段短动效。正常播报和聆听从面板读取实际节奏。
    LaunchedEffect(mood) {
        preview.snapTo(0f)
        if (mood == XiaoYe.THINKING || mood == XiaoYe.TALKING || mood == XiaoYe.MUSIC) {
            preview.animateTo(1f, tween(2600, easing = androidx.compose.animation.core.LinearEasing))
        }
    }
    val peach = if (skin.dark) Color(0xFFFFA49C) else Color(0xFFBA4C57)
    val ink = if (skin.dark) Color.White else Color(0xFF10141C)
    Canvas(modifier) {
        val small = size.width < 70.dp.toPx()
        val scale = min(size.width / 92f, size.height / 59f) * if (small) 1f else 0.90f
        if (scale <= 0f) return@Canvas
        val face = pose
        val sample = preview.value
        val pulseNow = pulse().coerceIn(-0.06f, 0.09f) * if (calm) .55f else 1f
        val beat = if (pulseNow == 0f && mood == XiaoYe.MUSIC) sin(sample * 12.56637f) * 0.026f else pulseNow
        val listening = if (mood == XiaoYe.LISTENING) beat else 0f
        val sway = if (mood == XiaoYe.MUSIC) beat * 115f else 0f
        val glanceX = if (small) 0f else glance.value
        withTransform({
            translate(center.x, center.y)
            scale(scale, scale, Offset.Zero)
            rotate(face.tilt + sway - glanceX * 3f, Offset.Zero)
            translate(face.shift + glanceX * 3f, -abs(beat) * 18f - glanceX)
        }) {
            val gap = face.gap + if (small) 2f else 0f
            val lookUp = if (mood == XiaoYe.THINKING) -2.2f * sin(sample * 3.14159f) else 0f
            val lookSide = if (mood == XiaoYe.THINKING && !calm) sin(sample * 6.28318f) * 2f else 0f
            withTransform({ translate(lookSide, lookUp) }) {
                eye(path, face.left, -gap, eyelid.value, listening, small, ink)
                eye(path, face.right, gap, eyelid.value, listening, small, ink)
            }

            // 收起时只保留眼睛与微笑。扩大后才有两侧短短的暖色笔触。
            if (!small && face.blush > 0f) {
                val blush = peach.copy(alpha = face.blush)
                for (side in -1..1 step 2) {
                    val x = side * (gap + 5f)
                    val w = 2f + 2.6f * face.blush
                    drawLine(blush, Offset(x - w, 11f), Offset(x + w, 11f), 3.9f, StrokeCap.Round)
                }
            }
            val width = face.width + if (small) 1.3f else 0f
            val y = if (small) 6f else 5f
            if (mood == XiaoYe.THINKING) {
                for (i in -1..1) {
                    val lift = sin(sample * 18.84956f - i * 1.3f).coerceAtLeast(0f)
                    drawCircle(ink, if (small) 2.5f else 1.95f, Offset(6.3f * i, y + 3f - 2.8f * lift))
                }
            } else {
                val rhythm = if (beat == 0f) sin(sample * 31.4159f) * 0.033f else beat
                val opening = if (mood == XiaoYe.TALKING) (face.mouthOpen + rhythm * 95f).coerceIn(1f, 9f)
                    else face.mouthOpen
                val bow = face.smile - opening * 0.45f
                path.reset()
                path.moveTo(-width, y)
                path.cubicTo(-width * 0.58f, y + bow * 1.35f, width * 0.58f, y + bow * 1.35f, width, y)
                if (opening > 0.1f) {
                    path.cubicTo(width * 0.73f, y + (bow + opening) * 1.36f,
                        -width * 0.73f, y + (bow + opening) * 1.36f, -width, y)
                    path.close()
                    drawPath(path, ink)
                }
                drawPath(path, ink,
                    style = Stroke(if (small) 5.6f else 3.5f, cap = StrokeCap.Round,
                        join = StrokeJoin.Round))
            }
        }
    }
}

/** 睁眼是圆润的短豆形，闭合时向两侧舒展。眼尾使用半圆收笔，笑眼不留尖角。 */
private fun DrawScope.eye(
    path: Path, shape: EyeStroke, x: Float, blink: Float,
    listening: Float, small: Boolean, ink: Color
) {
    val open = (shape.open * blink).coerceIn(0f, 1.2f)
    val curve = shape.arch * (if (small) 5.3f else 6.2f)
    val radius = if (small) 3.65f else 2.7f
    val w = if (small) 11f else 10.3f
    // 以闭眼圆弧为中线，逐渐撑开上下两段曲线。全程共用一个圆角描边，避免拼接眼尾产生凸点。
    val round = open.coerceAtMost(1f)
    val half = open * ((if (small) 8.4f else 8.2f) + listening * 15f)
    val end = -curve * 0.48f
    val mid = end + curve
    val edge = w - radius - round * (if (small) 1.4f else 2.35f)
    val handle = edge * (0.44f + 0.16f * round)
    val sideX = edge * (0.70f + 0.30f * round)
    val slope = curve * 0.63f
    val sideY = half * 0.57f
    path.reset()
    path.moveTo(-edge, end)
    path.cubicTo(-sideX, end + slope - sideY, -handle, mid - half, 0f, mid - half)
    path.cubicTo(handle, mid - half, sideX, end + slope - sideY, edge, end)
    if (open > 0f) {
        path.cubicTo(sideX, end + slope + sideY, handle, mid + half, 0f, mid + half)
        path.cubicTo(-handle, mid + half, -sideX, end + slope + sideY, -edge, end)
        path.close()
    }
    withTransform({
        translate(x, -4.7f - shape.lift)
        val angle = shape.slant + 5f * round
        rotate(angle * (if (x < 0f) 1f else -1f), Offset.Zero)
    }) {
        if (open > 0f) drawPath(path, ink)
        drawPath(path, ink, style = Stroke(radius * 2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
