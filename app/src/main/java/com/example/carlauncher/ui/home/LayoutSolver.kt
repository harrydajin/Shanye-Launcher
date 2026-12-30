package com.example.carlauncher.ui.home

import kotlin.math.hypot

/**
 * 一个元素在宫格上的位置：第几列、第几行、占几列、占几行。
 *
 * 对应 Launcher3 里 `CellLayoutLayoutParams` 的 `cellX / cellY / cellHSpan / cellVSpan` ——
 * 元素只认格坐标，像素是画的时候才换算的。
 *
 * **单位是半格**（[Grid.SUB] = 2）：col=3 表示"第 1 格半再往右半格"，cols=9 表示
 * 4.5 个整格。整格 = 偶数单位。求解器本身不在乎单位多细，只要坐标都是整数就行。
 */
data class Slot(
    val key: String,
    val col: Int,
    val row: Int,
    val cols: Int,
    val rows: Int
) {
    val right: Int get() = col + cols
    val bottom: Int get() = row + rows
    val isPane: Boolean get() = key == FreeLayouts.PANE

    fun intersects(o: Slot): Boolean =
        col < o.right && o.col < right && row < o.bottom && o.row < bottom

    fun insideBounds(m: Grid.Metrics): Boolean =
        col >= 0 && row >= 0 && right <= m.unitsX && bottom <= m.unitsY

    fun clampToBounds(m: Grid.Metrics, page: String? = null): Slot {
        val (minC, minR) = Grid.minUnits(key)
        val (maxC0, maxR0) = if (page != null) {
            Grid.maxUnits(key, page)
        } else {
            m.unitsX to m.unitsY
        }
        val maxC = maxC0.coerceAtMost(m.unitsX)
        val maxR = maxR0.coerceAtMost(m.unitsY)
        val cw = cols.coerceIn(minC.coerceAtMost(maxC), maxC)
        val rh = rows.coerceIn(minR.coerceAtMost(maxR), maxR)
        return copy(
            col = col.coerceIn(0, m.unitsX - cw),
            row = row.coerceIn(0, m.unitsY - rh),
            cols = cw,
            rows = rh
        )
    }
}

/**
 * 首页宫格求解。
 *
 * 模型照着 AOSP Launcher3 的 `CellLayout` 走：元素只存格坐标与跨度，占用用一张二维表判，
 * 落位前先"试算"、失败就整体回滚（对应 `ItemConfiguration.save()/restore()`）。
 *
 * 但有一处**故意不一样**：Launcher3 的核心是 `pushViewsToTempLocation` 那套多级推挤，
 * 我们不用。原因很实在 —— 它是按"一个图标 ≈ 一格、屏有很多页"设计的；我们这里是单屏，
 * 容器一个人就占掉半屏，推挤在这种密度下每一步都推不动，只会让手感变差。
 *
 * 所以这里换成三层策略，跟用户定的语义一致：
 *   1. 空着就直接放（Launcher3 的 dropInPlaceSolution）；
 *   2. 压到别的卡片 → **交换**：它挪到我的原位，尺寸按原位空间收，收不下就退一层；
 *   3. 交换不成 → 自己去找最近的空位（closestEmptySpaceReorder）；
 *   4. 都不成 → 回弹，什么都不改。
 *
 * 容器是"底座"：**被压到时不挪窝**（卡片不跟它交换），但它的格子照样挡路 ——
 * 容器的应用画面画在页面之上，卡片真落进去会被整块盖住，看起来像丢了。
 */
object LayoutSolver {

    /** 求解结果。[slots] 是解出来的整套格位；[ok] == false 表示无解，调用方应回弹 */
    data class Solution(val slots: List<Slot>, val ok: Boolean)

    // ------------------------------------------------------------------ 拖动

    /**
     * 把 [moving] 拖到它自己当前所指的格上，返回整套元素的新位置。
     *
     * 有一条底线：**任何元素都不能压在任何元素上**。这条不是洁癖 —— 应用容器的画面
     * 是画在页面之上的一层，卡片要是落在容器的格里，退出编辑就整块被容器画面盖住，
     * 看起来像"卡片丢了"（装机实测过一次）。所以占用只有一张表，不分层。
     */
    fun solveMove(
        moving: Slot,
        all: List<Slot>,
        m: Grid.Metrics,
        page: String? = null
    ): Solution {
        val target = moving.clampToBounds(m, page)
        val home = all.firstOrNull { it.key == target.key } ?: return Solution(all, false)

        // others：除自己以外的全部元素（容器和卡片一样挡路）
        val others = all.filter { it.key != target.key }
        val hit = others.filter { it.intersects(target) }
        if (hit.isEmpty()) return Solution(replace(all, target), true)

        // 1) 交换：只发生在卡片之间。容器是底座，被压到时不挪窝
        if (!target.isPane) {
            hit.filter { !it.isPane }.forEach { h ->
                val maxCols = minOf(h.cols, home.cols)
                val maxRows = minOf(h.rows, home.rows)
                val swapped = bestFit(
                    key = h.key,
                    col = home.col,
                    row = home.row,
                    maxCols = maxCols,
                    maxRows = maxRows,
                    obstacles = others.filter { it.key != h.key } + target,
                    m = m,
                    page = page
                )
                if (swapped != null) return Solution(replace(replace(all, target), swapped), true)
            }
        }

        // 2) 不折腾别人：自己去找离目标最近的一块空地
        val free = nearestFree(target, others, m)
        if (free != null) return Solution(replace(all, free), true)

        // 3) 无处可去：回弹
        return Solution(all, false)
    }

    // ------------------------------------------------------------------ 缩放

    /**
     * 放大到压住别人就停在别人边上：从目标尺寸往下收，第一个不冲突的就是结果。
     * （Launcher3 的 resize 也是这个手感 —— 拉过头不会跳，只会顶住）
     */
    fun solveResize(
        resized: Slot,
        all: List<Slot>,
        m: Grid.Metrics,
        page: String? = null
    ): Solution {
        val key = resized.key
        val wanted = resized.clampToBounds(m, page)
        val obstacles = obstaclesFor(wanted, all)
        val (minC, minR) = Grid.minUnits(key)
        for (cw in wanted.cols downTo minC) {
            for (rh in wanted.rows downTo minR) {
                val s = wanted.copy(cols = cw, rows = rh)
                if (s.insideBounds(m) && obstacles.none { it.intersects(s) }) {
                    return Solution(replace(all, s), true)
                }
            }
        }
        return Solution(all, false)
    }

    // ------------------------------------------------------------------ 新增

    /**
     * 新元素落哪儿：从 [wantCols] × [wantRows]（单位）开始往下退，找第一块放得下的地方。
     * 返回 null 表示首页没空间了。
     */
    fun place(
        key: String,
        wantCols: Int,
        wantRows: Int,
        all: List<Slot>,
        m: Grid.Metrics,
        page: String? = null
    ): Slot? {
        val (minC, minR) = Grid.minUnits(key)
        val (maxC0, maxR0) = if (page != null) {
            Grid.maxUnits(key, page)
        } else {
            m.unitsX to m.unitsY
        }
        val maxC = maxC0.coerceAtMost(m.unitsX)
        val maxR = maxR0.coerceAtMost(m.unitsY)
        // 想要的尺寸可能比最小跨度还小（比如宫格想给 5×2、最小却是 4×3），
        // 直接 downTo 会得到空区间、永远放不进去，所以先抬到 min 再往下退。
        val fromC = wantCols.coerceIn(minC.coerceAtMost(maxC), maxC)
        val fromR = wantRows.coerceIn(minR.coerceAtMost(maxR), maxR)
        for (cw in fromC downTo minC) {
            for (rh in fromR downTo minR) {
                for (r in 0..(m.unitsY - rh)) {
                    for (c in 0..(m.unitsX - cw)) {
                        val s = Slot(key, c, r, cw, rh)
                        if (all.none { it.intersects(s) }) return s
                    }
                }
            }
        }
        return null
    }

    /**
     * 把一张从滚动行里拖出来的卡放回页面：先在手指落点放，压到别人就找离落点
     * 最近的空地，实在找不着再一格一格缩小。
     *
     * 跟 [place] 的区别是 [place] 永远从左上角开始扫，而"拖出来"的用户预期是
     * 落在松手的地方。这里保持落点优先，只有真压住了才退而求其次。
     */
    fun placeNear(
        key: String,
        wantCols: Int,
        wantRows: Int,
        wantCol: Int,
        wantRow: Int,
        all: List<Slot>,
        m: Grid.Metrics,
        page: String? = null
    ): Slot? {
        val (minC, minR) = Grid.minUnits(key)
        val (maxC0, maxR0) = if (page != null) {
            Grid.maxUnits(key, page)
        } else {
            m.unitsX to m.unitsY
        }
        val maxC = maxC0.coerceAtMost(m.unitsX)
        val maxR = maxR0.coerceAtMost(m.unitsY)
        val startC = wantCols.coerceIn(minC.coerceAtMost(maxC), maxC)
        val startR = wantRows.coerceIn(minR.coerceAtMost(maxR), maxR)
        for (cw in startC downTo minC) {
            for (rh in startR downTo minR) {
                val target = Slot(
                    key = key,
                    col = wantCol.coerceIn(0, (m.unitsX - cw).coerceAtLeast(0)),
                    row = wantRow.coerceIn(0, (m.unitsY - rh).coerceAtLeast(0)),
                    cols = cw,
                    rows = rh
                )
                if (all.none { it.intersects(target) }) return target
                val near = nearestFree(target, all, m)
                if (near != null) return near
            }
        }
        return null
    }

    // ------------------------------------------------------------------ 工具

    /** 除自己以外，所有元素都挡路（容器也挡） */
    private fun obstaclesFor(s: Slot, all: List<Slot>): List<Slot> =
        all.filter { it.key != s.key }

    /**
     * 在 [col],[row] 这个左上角、最多 [maxCols] × [maxRows] 的范围里，找一块能放下的最大尺寸。
     * 尺寸优先，其次行列都不低于元素的最小跨度。
     */
    private fun bestFit(
        key: String,
        col: Int,
        row: Int,
        maxCols: Int,
        maxRows: Int,
        obstacles: List<Slot>,
        m: Grid.Metrics,
        page: String? = null
    ): Slot? {
        val (minC, minR) = Grid.minUnits(key)
        val (maxC0, maxR0) = if (page != null) {
            Grid.maxUnits(key, page)
        } else {
            m.unitsX to m.unitsY
        }
        val maxC = maxC0.coerceAtMost(m.unitsX)
        val maxR = maxR0.coerceAtMost(m.unitsY)
        for (cw in maxCols.coerceAtMost(maxC) downTo minC) {
            for (rh in maxRows.coerceAtMost(maxR) downTo minR) {
                val s = Slot(key, col, row, cw, rh)
                if (s.insideBounds(m) && obstacles.none { it.intersects(s) }) return s
            }
        }
        return null
    }

    /** 离 [want] 最近的一块空地（欧氏距离，和 Launcher3 的 findNearestVacantArea 一个思路） */
    private fun nearestFree(want: Slot, obstacles: List<Slot>, m: Grid.Metrics): Slot? {
        var best: Slot? = null
        var bestD = Float.MAX_VALUE
        for (r in 0..(m.unitsY - want.rows)) {
            for (c in 0..(m.unitsX - want.cols)) {
                val s = want.copy(col = c, row = r)
                if (obstacles.any { it.intersects(s) }) continue
                val d = hypot((c - want.col).toFloat(), (r - want.row).toFloat())
                if (d < bestD) {
                    bestD = d
                    best = s
                }
            }
        }
        return best
    }

    private fun replace(all: List<Slot>, s: Slot): List<Slot> =
        all.map { if (it.key == s.key) s else it }
}
