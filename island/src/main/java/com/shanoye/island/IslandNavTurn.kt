package com.shanoye.island

import androidx.compose.foundation.Canvas
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.RoundaboutRight
import androidx.compose.material.icons.rounded.Straight
import androidx.compose.material.icons.rounded.TurnLeft
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material.icons.rounded.TurnSharpLeft
import androidx.compose.material.icons.rounded.TurnSharpRight
import androidx.compose.material.icons.rounded.TurnSlightLeft
import androidx.compose.material.icons.rounded.TurnSlightRight
import androidx.compose.material.icons.rounded.UTurnLeft
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 高德车机版 10001 广播 ICON 编码 -> 转向箭头。
 * 编码与桌面侧 TurnArrow 保持同一套（3=右转已在实车对照高德画面核对过）；
 * 认不出的编码返回 null，由界面回退到通用导航箭头，绝不猜方向。
 */
internal fun turnIconOf(code: Int): ImageVector? = when (code) {
    1 -> Icons.Rounded.Straight
    2 -> Icons.Rounded.TurnLeft
    3 -> Icons.Rounded.TurnRight
    4 -> Icons.Rounded.TurnSlightLeft
    5 -> Icons.Rounded.TurnSlightRight
    6 -> Icons.Rounded.TurnSharpLeft
    7 -> Icons.Rounded.TurnSharpRight
    8 -> Icons.Rounded.UTurnLeft
    9 -> Icons.Rounded.Flag
    10 -> Icons.Rounded.RoundaboutRight
    else -> null
}

internal fun turnActionLabel(code: Int): String = when (code) {
    1 -> "直行"
    2 -> "左转"
    3 -> "右转"
    4 -> "向左前方"
    5 -> "向右前方"
    6 -> "向左后方"
    7 -> "向右后方"
    8 -> "掉头"
    9 -> "到达目的地"
    10 -> "进入环岛"
    else -> ""
}

/**
 * 自定义导航箭头：统一 48×48 坐标系。
 * 整支箭头（杆 + 箭头 + 尾部圆角）由一个闭合轮廓 Path 一次填充，不做线段与三角形拼接；
 * 左右前/左右后/掉头/环岛都用连续中心线生成同一块实体轮廓，箭头与杆严格同向。
 */
@Composable
internal fun TurnArrowGlyph(
    code: Int,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val path = remember(code) { buildTurnArrowPath(code) }
    Canvas(modifier) {
        val s = size.minDimension / 48f
        withTransform({ scale(s, s, pivot = Offset.Zero) }) {
            // 轻微投影让白色箭头在深色背景上更立体
            withTransform({ translate(0.6f, 1.2f) }) {
                drawPath(path, Color.Black.copy(alpha = 0.26f))
            }
            drawPath(path, tint)
        }
    }
}

/** 单条车道里的方向组合（0..23 映射自高德车道图标文档） */
internal enum class TurnDir { STRAIGHT, LEFT, RIGHT, ULEFT, URIGHT }

internal fun laneDirs(code: Int): List<TurnDir> = when (code) {
    0 -> listOf(TurnDir.STRAIGHT)
    1 -> listOf(TurnDir.LEFT)
    2 -> listOf(TurnDir.STRAIGHT, TurnDir.LEFT)
    3 -> listOf(TurnDir.RIGHT)
    4 -> listOf(TurnDir.STRAIGHT, TurnDir.RIGHT)
    5 -> listOf(TurnDir.ULEFT)
    6 -> listOf(TurnDir.LEFT, TurnDir.RIGHT)
    7 -> listOf(TurnDir.STRAIGHT, TurnDir.LEFT, TurnDir.RIGHT)
    8 -> listOf(TurnDir.URIGHT)
    9 -> listOf(TurnDir.STRAIGHT, TurnDir.ULEFT)
    10 -> listOf(TurnDir.STRAIGHT, TurnDir.URIGHT)
    11 -> listOf(TurnDir.LEFT, TurnDir.ULEFT)
    12 -> listOf(TurnDir.RIGHT, TurnDir.URIGHT)
    13 -> listOf(TurnDir.STRAIGHT)
    14 -> listOf(TurnDir.LEFT, TurnDir.ULEFT)
    16 -> listOf(TurnDir.STRAIGHT, TurnDir.LEFT, TurnDir.ULEFT)
    17 -> listOf(TurnDir.RIGHT, TurnDir.ULEFT)
    18 -> listOf(TurnDir.LEFT, TurnDir.ULEFT, TurnDir.RIGHT)
    19 -> listOf(TurnDir.STRAIGHT, TurnDir.RIGHT, TurnDir.ULEFT)
    20 -> listOf(TurnDir.LEFT, TurnDir.URIGHT)
    21, 23 -> emptyList()
    else -> emptyList()
}

/**
 * 单条车道图标：每个方向的箭头本身就是一块闭合轮廓，多方向通过 Path 布尔并集合成
 * 一个连续实体（共享主杆分叉），不再出现杆与箭头分离的拼接感。
 */
@Composable
internal fun LaneGlyph(
    code: Int,
    tint: Color,
    modifier: Modifier = Modifier,
    glow: Boolean = false,
    glowColor: Color = Color(0xFF84B8FF)
) {
    val dirs = remember(code) {
        laneDirs(code).distinct()
    }
    if (dirs.isEmpty()) {
        Canvas(modifier) { drawCircle(Color.White.copy(alpha = 0.32f), radius = size.minDimension * 0.07f) }
        return
    }
    val path = remember(dirs) { buildLanePath(dirs) }
    Canvas(modifier) {
        val s = size.minDimension / 48f
        withTransform({ scale(s, s, pivot = Offset.Zero) }) {
            if (glow) {
                withTransform({ scale(1.14f, 1.14f, pivot = Offset(24f, 24f)) }) {
                    drawPath(path, glowColor.copy(alpha = 0.34f))
                }
                withTransform({ scale(1.06f, 1.06f, pivot = Offset(24f, 24f)) }) {
                    drawPath(path, glowColor.copy(alpha = 0.55f))
                }
            }
            withTransform({ translate(0.5f, 1.0f) }) {
                drawPath(path, Color.Black.copy(alpha = 0.24f))
            }
            drawPath(path, tint)
        }
    }
}

// ---------------------------------------------------------------------------
// 统一轮廓生成：沿中心线做左/右偏移，再与箭头两翼、尖端连成一条闭合轮廓一次填充
// ---------------------------------------------------------------------------

private const val TAIL_Y = 44.2f

private fun mirrorX(p: Offset) = Offset(48f - p.x, p.y)

private fun sampleQuad(p0: Offset, c: Offset, p1: Offset, steps: Int = 12): List<Offset> {
    val out = ArrayList<Offset>(steps + 1)
    for (i in 0..steps) {
        val t = i.toFloat() / steps
        val u = 1f - t
        out += Offset(
            u * u * p0.x + 2f * u * t * c.x + t * t * p1.x,
            u * u * p0.y + 2f * u * t * c.y + t * t * p1.y
        )
    }
    return out
}

private fun sampleCubic(
    p0: Offset,
    c1: Offset,
    c2: Offset,
    p1: Offset,
    steps: Int = 16
): List<Offset> {
    val out = ArrayList<Offset>(steps + 1)
    for (i in 0..steps) {
        val t = i.toFloat() / steps
        val u = 1f - t
        val a = u * u * u
        val b = 3f * u * u * t
        val c = 3f * u * t * t
        val d = t * t * t
        out += Offset(
            a * p0.x + b * c1.x + c * c2.x + d * p1.x,
            a * p0.y + b * c1.y + c * c2.y + d * p1.y
        )
    }
    return out
}

private fun sampleArc(center: Offset, radius: Float, startDeg: Float, endDeg: Float, steps: Int = 32): List<Offset> {
    val out = ArrayList<Offset>(steps + 1)
    for (i in 0..steps) {
        val a = Math.toRadians((startDeg + (endDeg - startDeg) * i / steps).toDouble())
        out += Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
    }
    return out
}

/** 用一条中心线（尾 → 颈）和箭头尖端生成单一闭合箭头轮廓。 */
private fun buildArrowOutline(
    centers: List<Offset>,
    tip: Offset,
    shaftHalf: Float,
    headHalf: Float
): Path {
    if (centers.size < 2) return Path()
    val n = centers.size
    val tx = FloatArray(n)
    val ty = FloatArray(n)
    for (i in 0 until n) {
        val a = centers[(i - 1).coerceAtLeast(0)]
        val b = centers[(i + 1).coerceAtMost(n - 1)]
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len = hypot(dx, dy)
        if (len > 1e-4f) {
            tx[i] = dx / len
            ty[i] = dy / len
        }
    }
    val left = Array(n) { i ->
        Offset(centers[i].x - ty[i] * shaftHalf, centers[i].y + tx[i] * shaftHalf)
    }
    val right = Array(n) { i ->
        Offset(centers[i].x + ty[i] * shaftHalf, centers[i].y - tx[i] * shaftHalf)
    }

    val neck = centers.last()
    val hdx = tip.x - neck.x
    val hdy = tip.y - neck.y
    val hlen = hypot(hdx, hdy)
    if (hlen < 1e-3f) return Path()
    val nx = -hdy / hlen
    val ny = hdx / hlen
    val barbLeft = Offset(neck.x + nx * headHalf, neck.y + ny * headHalf)
    val barbRight = Offset(neck.x - nx * headHalf, neck.y - ny * headHalf)

    val path = Path()
    path.moveTo(left[0].x, left[0].y)
    for (i in 1 until n) path.lineTo(left[i].x, left[i].y)
    path.lineTo(barbLeft.x, barbLeft.y)
    path.lineTo(tip.x, tip.y)
    path.lineTo(barbRight.x, barbRight.y)
    for (i in n - 1 downTo 0) path.lineTo(right[i].x, right[i].y)

    // 尾部半圆收口：把左右轮廓在起点的背面接成圆弧，避免直角杆尾
    val c = 0.5523f * shaftHalf
    val backX = tx[0] * c
    val backY = ty[0] * c
    path.cubicTo(
        right[0].x - backX, right[0].y - backY,
        left[0].x - backX, left[0].y - backY,
        left[0].x, left[0].y
    )
    path.close()
    return path
}

private fun unionPaths(parts: List<Path>): Path {
    if (parts.isEmpty()) return Path()
    if (parts.size == 1) return parts.first()
    var acc = parts.first()
    for (i in 1 until parts.size) {
        val merged = Path()
        if (merged.op(acc, parts[i], PathOperation.Union)) {
            acc = merged
        } else {
            acc.addPath(parts[i])
        }
    }
    return acc
}

// ---------------------------------------------------------------------------
// 转向大箭头（48 坐标系，统一 7.6 粗杆 + 大箭头）
// ---------------------------------------------------------------------------

private fun straightTurnPath(x: Float, tipY: Float = 3f, headLen: Float = 17f): Path =
    buildArrowOutline(
        centers = listOf(Offset(x, TAIL_Y), Offset(x, tipY + headLen)),
        tip = Offset(x, tipY),
        shaftHalf = 3.8f,
        headHalf = 11f
    )

private fun leftTurnPath(mirror: Boolean = false): Path {
    val tip = Offset(2.5f, 22f)
    val headLen = 16f
    val neck = Offset(tip.x + headLen, tip.y)
    var centers: List<Offset> = listOf(Offset(33f, TAIL_Y)) +
        sampleQuad(Offset(33f, 31f), Offset(33f, 22f), Offset(24f, 22f), 12) +
        neck
    if (mirror) {
        centers = centers.map(::mirrorX)
        return buildArrowOutline(centers, mirrorX(tip), 3.8f, 11f)
    }
    return buildArrowOutline(centers, tip, 3.8f, 11f)
}

private fun slightLeftPath(mirror: Boolean = false): Path {
    // 向左前方：竖直起杆 → 圆弧过渡到 45° 斜线，箭头与末端 45° 完全同向
    val tip = Offset(4f, 2.5f)
    val headLen = 16.5f
    val u = 0.7071f
    val neck = Offset(tip.x + u * headLen, tip.y + u * headLen)
    val curveEnd = Offset(neck.x + u * 5f, neck.y + u * 5f)
    val start = Offset(35f, 34f)
    var centers: List<Offset> = listOf(Offset(35f, TAIL_Y)) +
        sampleCubic(start, Offset(35f, 27.5f), Offset(curveEnd.x + u * 5f, curveEnd.y + u * 5f), curveEnd, 14) +
        neck
    if (mirror) {
        centers = centers.map(::mirrorX)
        return buildArrowOutline(centers, mirrorX(tip), 3.8f, 11f)
    }
    return buildArrowOutline(centers, tip, 3.8f, 11f)
}

private fun sharpLeftPath(mirror: Boolean = false): Path {
    // 向左后方：向上再折回左下方
    val tip = Offset(4f, 44f)
    val headLen = 15.5f
    val u = 0.7071f
    val neck = Offset(tip.x + u * headLen, tip.y - u * headLen)
    val curveEnd = Offset(neck.x + u * 5f, neck.y - u * 5f)
    val start = Offset(34f, 29f)
    var centers: List<Offset> = listOf(Offset(34f, TAIL_Y)) +
        sampleCubic(start, Offset(34f, 23f), Offset(curveEnd.x + u * 5f, curveEnd.y - u * 5f), curveEnd, 14) +
        neck
    if (mirror) {
        centers = centers.map(::mirrorX)
        return buildArrowOutline(centers, mirrorX(tip), 3.8f, 11f)
    }
    return buildArrowOutline(centers, tip, 3.8f, 11f)
}

private fun uTurnLeftPath(): Path {
    val tip = Offset(14f, 45f)
    val headLen = 16f
    val neck = Offset(14f, tip.y - headLen)
    val centers = listOf(
        Offset(34f, TAIL_Y),
        Offset(34f, 24f)
    ) + sampleCubic(
        Offset(34f, 24f), Offset(34f, 7.5f), Offset(14f, 7.5f), Offset(14f, 24f), 20
    ) + Offset(14f, 25f) + neck
    return buildArrowOutline(centers, tip, 3.8f, 11f)
}

private fun roundaboutPath(): Path {
    val center = Offset(24f, 25f)
    val radius = 9.5f
    val tip = Offset(44f, 15.5f)
    val headLen = 14f
    val neck = Offset(tip.x - headLen, tip.y)
    val arc = sampleArc(center, radius, -30f, 270f, 32)
    val centers = arc + neck
    return buildArrowOutline(centers, tip, 3.5f, 10f)
}

private fun flagPath(): Path {
    // 旗杆与旗面连成一块闭合轮廓（不做两根图形叠放）
    val p = Path()
    p.moveTo(12.7f, 5.5f)
    p.lineTo(41.5f, 7f)
    p.lineTo(35f, 16f)
    p.lineTo(41.5f, 25f)
    p.lineTo(15.4f, 25f)
    p.lineTo(15.4f, 43.2f)
    p.cubicTo(15.4f, 45.5f, 13.8f, 46.8f, 12.7f, 46.8f)
    p.cubicTo(11.6f, 46.8f, 10f, 45.5f, 10f, 43.2f)
    p.lineTo(10f, 8f)
    p.quadraticBezierTo(10f, 5.5f, 12.7f, 5.5f)
    p.close()
    return p
}

private fun buildTurnArrowPath(code: Int): Path = when (code) {
    1 -> straightTurnPath(24f)
    2 -> leftTurnPath(mirror = false)
    3 -> leftTurnPath(mirror = true)
    4 -> slightLeftPath(mirror = false)
    5 -> slightLeftPath(mirror = true)
    6 -> sharpLeftPath(mirror = false)
    7 -> sharpLeftPath(mirror = true)
    8 -> uTurnLeftPath()
    9 -> flagPath()
    10 -> roundaboutPath()
    else -> straightTurnPath(24f)
}

// ---------------------------------------------------------------------------
// 车道小箭头（单方向也是单一轮廓；组合方向用并集把多个分支融成一个实体）
// ---------------------------------------------------------------------------

private fun laneStraightPath(x: Float, tipY: Float = 2.5f, headLen: Float = 16f, headHalf: Float = 10.5f): Path =
    buildArrowOutline(
        centers = listOf(Offset(x, TAIL_Y), Offset(x, tipY + headLen)),
        tip = Offset(x, tipY),
        shaftHalf = 3.6f,
        headHalf = headHalf
    )

private fun laneLeftPath(mirror: Boolean = false): Path {
    val tip = Offset(2.5f, 22f)
    val headLen = 15.5f
    val neck = Offset(tip.x + headLen, tip.y)
    var centers: List<Offset> = listOf(Offset(32f, TAIL_Y)) +
        sampleQuad(Offset(32f, 31f), Offset(32f, 22f), Offset(23f, 22f), 12) +
        neck
    if (mirror) {
        centers = centers.map(::mirrorX)
        return buildArrowOutline(centers, mirrorX(tip), 3.6f, 10.5f)
    }
    return buildArrowOutline(centers, tip, 3.6f, 10.5f)
}

private fun laneULeftPath(
    stemX: Float,
    tipY: Float = 45f,
    headLen: Float = 15.5f,
    headHalf: Float = 10.5f,
    mirror: Boolean = false
): Path {
    val otherX = (stemX - 20f).coerceAtLeast(11f)
    val neck = Offset(otherX, tipY - headLen)
    var centers: List<Offset> = listOf(Offset(stemX, TAIL_Y), Offset(stemX, 24f)) +
        sampleCubic(
            Offset(stemX, 24f), Offset(stemX, 7.5f), Offset(otherX, 7.5f), Offset(otherX, 24f), 20
        ) + Offset(otherX, 25f) + neck
    var tip = Offset(otherX, tipY)
    if (mirror) {
        centers = centers.map(::mirrorX)
        tip = mirrorX(tip)
    }
    return buildArrowOutline(centers, tip, 3.6f, headHalf)
}

private fun laneURightPath(stemX: Float, tipY: Float = 45f, headLen: Float = 15.5f, headHalf: Float = 10.5f): Path =
    laneULeftPath(48f - stemX, tipY, headLen, headHalf, mirror = true)

/** 组合车道里的左右分叉：从共享主杆的 junction 弯出，末端与水平箭头同向。 */
private fun laneBranchPath(
    tailX: Float,
    side: Int,
    headY: Float = 25.5f,
    headLen: Float = 12.5f,
    headHalf: Float = 8.2f
): Path {
    val dirX = side.toFloat()
    val tipX = if (side < 0) 2.5f else 45.5f
    val neckX = tipX - dirX * headLen
    val junction = Offset(tailX, 34f)
    val turnEnd = Offset(tailX + dirX * 6.5f, headY)
    val centers = listOf(Offset(tailX, TAIL_Y)) +
        sampleQuad(junction, Offset(tailX, headY), turnEnd, 12) +
        Offset(neckX, headY)
    return buildArrowOutline(centers, Offset(tipX, headY), 3.4f, headHalf)
}

private fun buildLanePath(dirs: List<TurnDir>): Path {
    val hasStraight = TurnDir.STRAIGHT in dirs
    val hasLeft = TurnDir.LEFT in dirs
    val hasRight = TurnDir.RIGHT in dirs
    val hasULeft = TurnDir.ULEFT in dirs
    val hasURight = TurnDir.URIGHT in dirs

    if (dirs.size == 1) {
        return when (dirs.first()) {
            TurnDir.STRAIGHT -> laneStraightPath(24f)
            TurnDir.LEFT -> laneLeftPath(mirror = false)
            TurnDir.RIGHT -> laneLeftPath(mirror = true)
            TurnDir.ULEFT -> laneULeftPath(33f)
            TurnDir.URIGHT -> laneURightPath(15f)
        }
    }

    val stemX = when {
        hasStraight && hasLeft && !hasRight -> 29f
        hasStraight && hasRight && !hasLeft -> 19f
        hasLeft && !hasRight && !hasStraight && !hasURight && hasULeft -> 31f
        hasRight && !hasLeft && !hasStraight && !hasULeft && hasURight -> 17f
        else -> 24f
    }

    val parts = ArrayList<Path>()
    if (hasStraight) parts += laneStraightPath(stemX)
    if (hasLeft) parts += laneBranchPath(stemX, -1)
    if (hasRight) parts += laneBranchPath(stemX, +1)
    if (hasULeft) parts += laneULeftPath(stemX)
    if (hasURight) parts += laneURightPath(stemX)
    return unionPaths(parts)
}