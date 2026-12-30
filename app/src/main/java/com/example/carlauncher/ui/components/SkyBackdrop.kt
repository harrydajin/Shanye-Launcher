package com.example.carlauncher.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.skyColors

/**
 * "天色 + 层叠山峦 + 雾"的背景底（home-v3 那套）。
 *
 * 全屏画一层，卡片以半透明浮在上面 —— 卡片透出来的是真山不是纯色，
 * 这才叫"半透明方案"；没有这层底，只降 alpha 会让卡片发灰。
 *
 * 坐标按 home-v3 的 1280×720 稿归一化，任何尺寸等比铺开。
 */
@Composable
fun SkyBackdrop(modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    val bd = LocalTheme.current.backdrop
    val sky = t.skyColors(bd)

    val top = Color(sky.top)
    val mid = Color(sky.mid)
    val bottom = Color(sky.bottom)
    val far = Color(sky.hillFar)
    val midHill = Color(sky.hillMid)
    val near = Color(sky.hillNear)
    val nearest = Color(sky.hillNearest)
    val mist = Color(sky.mist)

    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        drawRect(
            brush = Brush.verticalGradient(
                0f to top, 0.55f to mid, 1f to bottom,
                startY = 0f, endY = h
            ),
            size = Size(w, h)
        )

        drawHill(FAR, far.copy(alpha = 0.85f), w, h)
        drawHill(MID, midHill.copy(alpha = 0.95f), w, h)
        drawHill(NEAR, near, w, h)
        drawHill(NEAREST, nearest.copy(alpha = 0.92f), w, h)

        // 两层薄雾：压住山脚，制造纵深
        drawRect(
            brush = Brush.verticalGradient(
                0f to mist, 1f to Color.Transparent, startY = 0f, endY = 180f / 720f * h
            ),
            topLeft = Offset(0f, 430f / 720f * h),
            size = Size(w, 180f / 720f * h)
        )
        drawRect(
            brush = Brush.verticalGradient(
                0f to mist.copy(alpha = mist.alpha * 0.6f), 1f to Color.Transparent,
                startY = 0f, endY = 120f / 720f * h
            ),
            topLeft = Offset(0f, 560f / 720f * h),
            size = Size(w, 120f / 720f * h)
        )
    }
}

/**
 * 一层山。
 *
 * 顶点用 Catmull-Rom 转三次贝塞尔：曲线严格穿过每个顶点，山峰、山坳都保得住，
 * 而折线在大屏空背景上会像一张数据图表（原型是 SVG 的平滑曲线）。
 */
private fun DrawScope.drawHill(pts: List<Pair<Float, Float>>, color: Color, w: Float, h: Float) {
    val p = pts.map { Offset(it.first / 1280f * w, it.second / 720f * h) }
    val n = p.size
    val path = Path()
    path.moveTo(p[0].x, p[0].y)
    for (i in 1 until n) {
        val a = p[(i - 2).coerceAtLeast(0)]
        val b = p[i - 1]
        val c = p[i]
        val d = p[(i + 1).coerceAtMost(n - 1)]
        path.cubicTo(
            b.x + (c.x - a.x) / 6f, b.y + (c.y - a.y) / 6f,
            c.x - (d.x - b.x) / 6f, c.y - (d.y - b.y) / 6f,
            c.x, c.y
        )
    }
    path.lineTo(w, h)
    path.lineTo(0f, h)
    path.close()
    drawPath(path, color)
}

private val FAR = listOf(
    0f to 372f, 120f to 300f, 208f to 344f, 326f to 268f, 432f to 336f,
    540f to 292f, 648f to 350f, 760f to 282f, 868f to 344f, 980f to 296f,
    1090f to 352f, 1188f to 310f, 1280f to 348f
)

private val MID = listOf(
    0f to 448f, 150f to 372f, 286f to 442f, 420f to 364f, 566f to 452f,
    706f to 386f, 846f to 462f, 988f to 392f, 1128f to 468f, 1280f to 410f
)

private val NEAR = listOf(
    0f to 540f, 186f to 470f, 372f to 546f, 560f to 480f, 748f to 556f,
    936f to 492f, 1122f to 562f, 1280f to 512f
)

private val NEAREST = listOf(
    0f to 626f, 240f to 588f, 480f to 634f, 720f to 596f, 960f to 640f,
    1200f to 602f, 1280f to 616f
)
