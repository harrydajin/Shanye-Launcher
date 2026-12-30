package com.example.carlauncher.ui.anim

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.PressInteraction


import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.TextStyle

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.example.carlauncher.theme.LocalTheme

/**
 * 轻点也看得见的按压反馈，并且跟着按压时长走。
 *
 * 老写法是 collectIsPressedAsState 驱动动画：手指轻点下去几十毫秒就抬了，
 * pressed 只在一两帧成立，animateFloatAsState 还没涨起来就又往回走，
 * 屏幕上等于什么都没发生 —— 就是"能点动但没反馈"。
 *
 * 这里改成直接收 interactionSource 的 Press 事件：按下那一刻就开始推值（45ms 到位），
 * 抬手时再按"按了多久"决定回落速度：
 *   - 轻点（<120ms）      → 110ms 就收干净，干脆利落
 *   - 按住越久回得越慢    → 最多 320ms，感觉"按下去有分量"
 * 数值在绘制阶段读（graphicsLayer / drawBehind 的 lambda），不产生重组。
 *
 * 用法：
 *   val src = remember { MutableInteractionSource() }
 *   val flash = rememberPressPulse(src)
 *   Modifier.clickable(src, indication = null, onClick = ...)
 *          .graphicsLayer { val p = flash.asState().value ... }
 */
@Composable
fun rememberPressPulse(interaction: MutableInteractionSource): Animatable<Float, AnimationVector1D> {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(interaction) {
        var downAt = 0L
        interaction.interactions.collect { ev ->
            when (ev) {
                is PressInteraction.Press -> {
                    downAt = android.os.SystemClock.uptimeMillis()
                    launch {
                        anim.stop()
                        // 先 snap 到一个"已经明显下去"的亮度，再补满。
                        // 纯 0→1 的 tween 前几帧变化太小，低性能车机上还要等它爬起来，
                        // 手指会觉得"按了没反应"；直接给个起点，等于零延迟。
                        anim.snapTo(0.62f)
                        anim.animateTo(1f, tween(90, easing = Motion.EaseOut))
                    }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    val held = (android.os.SystemClock.uptimeMillis() - downAt).coerceAtLeast(0L)
                    // 峰值至少停到"按下后 110ms"：轻点再快，也先亮住一下再收，
                    // 否则 40ms 的触摸会让整段反馈一闪就没。
                    val holdMs = (110L - held).coerceIn(0L, 110L)
                    // 回落：轻点 120ms 收干净；按得越久收得越慢，封顶 300ms。
                    val backMs = (120 + (held - 110L).coerceIn(0L, 520L) * 0.35f)
                        .toInt().coerceIn(120, 300)
                    launch {
                        if (anim.value < 0.99f) {
                            anim.animateTo(1f, tween(50, easing = Motion.EaseOut))
                        }
                        if (holdMs > 0L) delay(holdMs)
                        anim.animateTo(0f, tween(backMs, easing = Motion.EaseOut))
                    }
                }
            }
        }
    }
    return anim
}

/**
 * 按下时浮出的一层底色，铺满父 Box。
 *
 * 关键：颜色是**常量**，只有 alpha 跟着脉冲走 —— alpha 属于图层属性，
 * 不会让这一层（连同卡片里的文字、图标）重新绘制。
 * 以前的写法是在父节点的 drawBehind 里 lerp 颜色，等于每帧把整块卡片重画一遍，
 * 车机上就表现成"手指按下去要等一小会儿才看见反馈"。
 */
@Composable
fun BoxScope.PressGlow(
    f: State<Float>,
    color: Color,
    shape: androidx.compose.ui.graphics.Shape = androidx.compose.ui.graphics.RectangleShape,
    maxAlpha: Float = 1f
) {
    Box(
        Modifier
            .matchParentSize()
            .graphicsLayer { alpha = f.value * maxAlpha }
            .background(color, shape)
    )
}

/** 按下时一圈外扩柔光，铺满父 Box；同样只动 alpha，不重绘内容 */
@Composable
fun BoxScope.PressHalo(
    f: State<Float>,
    color: Color,
    maxAlpha: Float = 0.26f,
    radiusFactor: Float = 0.62f
) {
    Box(
        Modifier
            .matchParentSize()
            .graphicsLayer { alpha = f.value }
            .drawBehind {
                val r = size.minDimension * radiusFactor
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(color.copy(alpha = maxAlpha), color.copy(alpha = 0f)),
                        center = center,
                        radius = r
                    ),
                    radius = r,
                    center = center
                )
            }
    )
}

/**
 * 按下反馈容器。
 *
 * 用 MutableInteractionSource 监听按压，再用 graphicsLayer 的 lambda 版本改动，
 * 避免每帧重组 —— 这是 4G 内存机器不掉帧的关键写法。
 */
@Composable
fun PressableBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    // 给 BoxScope：调用方要在里面用 align(BottomCenter) 之类的定位，
    // 不给的话那些调用会解析到 ColumnScope/RowScope 的同名扩展上，报类型不匹配
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    // 和卡片里的按钮共用同一套"按下即响应、轻点快、按住慢"的脉冲
    val flash = rememberPressPulse(interaction)
    val f = flash.asState()
    // 幅度由主题给（默认 0.96，与历版一致），脉冲只驱动强度
    val depth = 1f - LocalTheme.current.shapes.pressScale

    Box(
        modifier = modifier
            // lambda 版本：只在绘制阶段读值，不触发重组
            .graphicsLayer {
                val s = 1f - f.value * depth
                scaleX = s
                scaleY = s
                alpha = 1f - f.value * 0.10f
            }
            .clickable(
                interactionSource = interaction,
                indication = null,   // 去掉水波纹，车机上显得廉价
                onClick = onClick
            )
    ) {
        content()
    }
}

/**
 * 数字/文字变化动画：旧值淡出上移，新值淡入。
 *
 * 只对"会变的内容"使用（时间、分钟数、距离）。
 * 静态文本直接用 Text，别包这层 —— 包了就等于多一层重组。
 */
@Composable
fun AnimatedText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = 1
) {
    AnimatedContent(
        targetState = text,
        modifier = modifier,
        transitionSpec = {
            (fadeIn(tween(Motion.NUMBER_MS, easing = Motion.EaseOut)) +
                    slideInVertically(
                        animationSpec = tween(Motion.NUMBER_MS, easing = Motion.EaseOut),
                        initialOffsetY = { it / 3 }
                    ))
                .togetherWith(
                    fadeOut(tween(Motion.NUMBER_MS / 2, easing = Motion.EaseOut)) +
                            slideOutVertically(
                                animationSpec = tween(Motion.NUMBER_MS / 2, easing = Motion.EaseOut),
                                targetOffsetY = { -it / 3 }
                            )
                )
        },
        label = "animatedText"
    ) { target ->
        Text(
            text = target,
            style = style,
            color = color,
            maxLines = maxLines
        )
    }
}
