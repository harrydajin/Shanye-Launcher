package com.example.carlauncher.voice

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * 声场本体：柔光 + 涟漪 + 呼吸环 + 两道扫光弧 + 中央麦克风球。
 *
 * 只动 Canvas 的渐变 alpha / 半径与整体 scale，各层共用同一个无限动画时钟。
 * 电平越高：柔光越亮越大、球轻微放大（最多 10%），跟说话的起伏对上。
 * 灵动岛和桌面备用面板共用这一套绘制。
 */
@Composable
internal fun VoiceOrb(level: Float, listening: Boolean) {
    val accent = Color(0xFF2FD3A2)
    val t = rememberInfiniteTransition(label = "voiceOrb")

    // 待机呼吸：0..1 往返
    val breathe by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )
    val spinA by t.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(3100, easing = LinearEasing)),
        label = "spinA"
    )
    val spinB by t.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(5600, easing = LinearEasing)),
        label = "spinB"
    )
    val ripple by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3600, easing = LinearEasing)),
        label = "ripple"
    )
    val ripple2 by t.animateFloat(
        initialValue = 0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(tween(3600, easing = LinearEasing)),
        label = "ripple2"
    )

    Box(Modifier.size(250.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val base = size.minDimension / 2f

            // 1. 柔光：说话时整体鼓起来，这是"听见了"最直观的一层
            val glowR = base * (0.66f + level * 0.26f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.20f + level * 0.30f),
                        accent.copy(alpha = 0.06f + level * 0.10f),
                        Color.Transparent
                    ),
                    center = c,
                    radius = glowR
                ),
                radius = glowR,
                center = c
            )

            // 2. 两道涟漪：从球边缘扩散出去，alpha 随半径衰减
            val rp = ripple.coerceIn(0f, 1f)
            drawCircle(
                color = accent.copy(alpha = (0.26f * (1f - rp)).coerceAtLeast(0f)),
                radius = base * (0.60f + rp * 0.42f),
                center = c,
                style = Stroke(width = 1.5.dp.toPx())
            )
            val rp2 = (ripple2 - 0.5f).coerceIn(0f, 1f)
            drawCircle(
                color = accent.copy(alpha = (0.20f * (1f - rp2)).coerceAtLeast(0f)),
                radius = base * (0.60f + rp2 * 0.42f),
                center = c,
                style = Stroke(width = 1.2.dp.toPx())
            )

            // 3. 呼吸环（待机明显、聆听淡出，避免和扫光弧抢线条）
            val breatheAlpha = if (listening) 0.05f + 0.05f * breathe else 0.16f + 0.14f * breathe
            drawCircle(
                color = Color.White.copy(alpha = breatheAlpha),
                radius = base * (0.84f + 0.03f * breathe),
                center = c,
                style = Stroke(width = 1.dp.toPx())
            )
            drawCircle(
                color = Color.White.copy(alpha = breatheAlpha * 0.6f),
                radius = base * 0.72f,
                center = c,
                style = Stroke(width = 0.8.dp.toPx())
            )

            // 4. 扫光弧：只旋转，不重算路径
            if (listening) {
                val arcR = base * 0.90f
                rotate(spinA) {
                    drawArc(
                        color = accent.copy(alpha = 0.10f + level * 0.75f),
                        startAngle = 0f,
                        sweepAngle = 58f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(c.x - arcR, c.y - arcR),
                        size = androidx.compose.ui.geometry.Size(arcR * 2, arcR * 2),
                        style = Stroke(width = 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    )
                }
                val arcR2 = base * 0.78f
                rotate(spinB) {
                    drawArc(
                        color = accent.copy(alpha = 0.06f + level * 0.42f),
                        startAngle = 0f,
                        sweepAngle = 42f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(c.x - arcR2, c.y - arcR2),
                        size = androidx.compose.ui.geometry.Size(arcR2 * 2, arcR2 * 2),
                        style = Stroke(width = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    )
                }
            }
        }

        // 5. 中央麦克风球：电平驱动轻微放大（最多 10%），不要大到看着晃
        val scale = 1f + level * 0.10f
        Box(
            Modifier
                .size(190.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .shadow(26.dp, CircleShape)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF3FE0B0), Color(0xFF0E9F6E))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Mic,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(78.dp)
            )
        }
    }
}