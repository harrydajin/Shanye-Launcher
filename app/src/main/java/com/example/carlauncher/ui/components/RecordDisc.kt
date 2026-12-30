package com.example.carlauncher.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

/**
 * 唱片：黑胶盘面 + 中间那张圆形封面，播放时 14 秒一圈，暂停就停在原地。
 *
 * 首页那张 88dp 的小卡和播放页 248dp 的大封面是同一个东西 —— 用户说的"胶片"
 * 指的就是这个圆形唱片，不是相机胶卷。
 *
 * 盘纹怎么画才看得见：每条沟槽画"一亮一暗"两笔（受光的亮线 + 紧贴外侧的暗槽），
 * 再叠一条斜向反光带。之前只画一条 6% 的白线、1px，压在近黑盘面或缩到 88dp
 * 就完全糊没了 —— 用户说的"白色条纹不明显"就是这个。
 * 不能靠整体提亮盘面来解决，那样黑胶会发灰、更不像唱片。
 */
@Composable
fun RecordDisc(
    art: android.graphics.Bitmap?,
    playing: Boolean,
    modifier: Modifier = Modifier
) {
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        // 14 秒一圈，60fps 和 15fps 肉眼分辨不出来，但这台车机每帧都要把
        // 整张盘面（26 道沟槽 + 渐变 + 封面）重绘一遍，60fps 单向就把
        // RenderThread 顶到 27%。改成 15fps 步进，负载直接降到四分之一。
        // 用 delay 而不是 withFrameNanos：不参与 vsync，连帧回调都省了。
        while (true) {
            kotlinx.coroutines.delay(66)
            angle = (angle + 66f * 360f / 14_000f) % 360f
        }
    }

    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = angle },
            contentAlignment = Alignment.Center
        ) {
            // ---- 盘面 + 沟槽 ----
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                val big = r > 140.dp.toPx()

                // 底：左上一块漫反射、右下压到近黑，圆盘才有厚度
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF171119), Color(0xFF05060A)),
                        center = Offset(size.width * 0.36f, size.height * 0.30f),
                        radius = r * 1.2f
                    ),
                    radius = r
                )

                // 沟槽区 0.545r ~ 0.93r：真实唱片的信息区就长这样，
                // 中间光滑区留给封面，最外一圈是唱片边缘。
                // 小卡只有 88dp，11 道纹挤在 88px 里每道间隔 1.5px，看着就是一片麻点；
                // 小尺寸改成 6 道更宽的槽，远远看着才像"一张转着的唱片"。
                val rings = if (big) 26 else 6
                val inner = if (big) 0.545f else 0.60f
                val span = if (big) 0.385f else 0.33f
                for (i in 1..rings) {
                    val t = i / rings.toFloat()
                    val rr = r * (inner + span * t)
                    // 受光面：越靠外越亮（外侧半径大、吃到更多反光）
                    val lit = if (big) (0x38 - (0x16 * t).toInt()) else (0x30 - (0x12 * t).toInt())
                    drawCircle(
                        color = Color(lit shl 24 or 0xFFFFFF),
                        radius = rr,
                        style = Stroke(if (big) 1.0f else 0.9f)
                    )
                    // 背光面：紧贴外侧一道暗线，和亮线凑成一条"槽"
                    drawCircle(
                        color = Color(0x26000000),
                        radius = rr + (if (big) 1.3f else 1.0f),
                        style = Stroke(if (big) 1.0f else 0.8f)
                    )
                }

                // 信息区起止各描一道边，把这块区域框出来
                drawCircle(
                    color = Color(0x3DFFFFFF),
                    radius = r * inner,
                    style = Stroke(if (big) 1.2f else 1.0f)
                )
                drawCircle(
                    color = Color(0x33FFFFFF),
                    radius = r * (inner + span + 0.012f),
                    style = Stroke(if (big) 1.2f else 1.0f)
                )

                // 反光：不做整盘均匀提亮（那样黑胶会变灰、像块灰饼），
                // 只留两条窄的镜面光带，光带扫过的沟槽亮起来，中间保持纯黑。
                drawCircle(
                    brush = Brush.linearGradient(
                        0f to Color(0x00FFFFFF),
                        0.16f to Color(0x26FFFFFF),
                        0.30f to Color(0x00FFFFFF),
                        0.66f to Color(0x00000000),
                        0.80f to Color(0x14FFFFFF),
                        1f to Color(0x00FFFFFF),
                        start = Offset(0f, 0f),
                        end = Offset(size.width, size.height)
                    ),
                    radius = r
                )
            }

            // 大尺寸再补一道窄扫掠高光：248dp 那盘光带扫过沟槽时会"闪"一下
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                if (r > 140.dp.toPx()) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            listOf(
                                Color(0x00FFFFFF),
                                Color(0x2BFFFFFF),
                                Color(0x00FFFFFF),
                                Color(0x00FFFFFF)
                            )
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = true,
                        topLeft = Offset(center.x - r, center.y - r),
                        size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f)
                    )
                }
            }

            // ---- 中间封面 ----
            if (art != null) {
                Box(
                    Modifier
                        .fillMaxSize(0.62f)
                        .clip(CircleShape)
                ) {
                    Image(
                        bitmap = art.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                Canvas(Modifier.fillMaxSize(0.62f)) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Color(0xFFB0326B), Color(0xFF3A1024), Color(0xFF120A12))
                        ),
                        radius = size.minDimension / 2f
                    )
                }
            }

            // 封面嵌进盘面的那一圈：内侧暗边 + 外侧亮边
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                drawCircle(color = Color(0x38000000), radius = r * 0.62f, style = Stroke(2f))
                drawCircle(color = Color(0x26FFFFFF), radius = r * 0.62f + 1.5f, style = Stroke(1f))
                // 轴孔 + 边缘亮圈
                drawCircle(color = Color(0x4DFFFFFF), radius = r * 0.99f, style = Stroke(1.dp.toPx()))
                drawCircle(color = Color(0xFF05060A), radius = r * 0.045f)
                drawCircle(color = Color(0x33FFFFFF), radius = r * 0.07f, style = Stroke(1.dp.toPx()))
            }
        }
    }
}
