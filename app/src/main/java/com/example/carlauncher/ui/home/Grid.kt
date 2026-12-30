package com.example.carlauncher.ui.home

import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 首页宫格。
 *
 * **格边长 = 一个图标位。** 这是这一版跟上一版最大的区别：之前固定 8 列 4 行，
 * 1280 宽的屏上一格 150dp，比图标（76~88dp）大一倍，于是卡片的尺寸只能以 150dp 为步进，
 * 想缩 20dp 都做不到。现在反过来 —— 先按图标尺寸定格，再让卡片去适配格。
 *
 * 格数不写死：按内容区的 dp 尺寸去 [BANDS] 里挑最接近的一档（Launcher3 的
 * `device_profiles.xml` 就是这么干的：`InvariantDeviceProfile` 拿屏幕 dp 去匹配
 * `grid-option`，而不是把 4×4 焊在代码里）。表里没有的屏，用 [CELL_TARGET] 现算。
 *
 * 1280×612 的内容区（sky 主题：状态栏 44 + 内容 612 + 底栏 64）→ 选 13×6，
 * 一格约 89dp 宽、93dp 高，正好是一个图标加一圈呼吸位。
 *
 * 盒子对外仍然是归一化坐标（0..1）—— 换分辨率、换主题栏高都还能按比例落位，
 * 落位以后一律量化到格线（见 [quantize]）。
 *
 * **吸附单位是半个格子**（[SUB] = 2）。整格是一档，但卡片内容（32dp 图标 + 一行字）
 * 往往"卡在整格之间"：横向卡 4 格宽偏瘦、5 格宽偏胖，4.5 格才刚好。所以内部把
 * 一个整格切成 2 个单位，位置与跨度都按单位算（[Slot] 里的 col/row/cols/rows
 * 都是**单位**，不是整格数）；对外画整格线时用 [cellLeft]/[spanW]，画单位线时用
 * [unitLeft]/[unitSpanW]，两者只差一个 [SUB] 倍数。
 */
object Grid {

    /** 每个整格切成的单位数：位置与跨度都以半格为最小步进 */
    const val SUB = 2

    /** 一格的目标边长：一个图标加一圈呼吸位。车机图标普遍 76~88dp */
    val CELL_TARGET = 88.dp

    /**
     * 格与格之间的缝、内容区四周的留白。
     *
     * 缝原来 8dp：1280 宽上两块卡片之间只有 8px，容器（应用画面）没有圆角衬着，
     * 看着就是"贴着"的。12dp 才像两块各自独立的东西。四周留白比缝再大一点，
     * 整页才不显得"顶到边上"。
     */
    val GAP = 12.dp
    val PAD_H = 16.dp
    val PAD_V = 12.dp

    /**
     * 主题给的留白/缝（dp）。由 [com.example.carlauncher.theme.CarTheme] 在每次
     * 换主题时同步进来 —— 网格度量有六七个调用点（首页、音乐页、应用页、编辑层、
     * 两处默认版式计算），一个一个传参既啰嗦又容易漏，漏了就是"默认版式和实际
     * 落位差一条缝"。这里只写一次、只读多次，且只在主题切换时变。
     *
     * 默认值等于山野这一版：16 / 12 / 12 / 12，不改主题时一个像素不差。
     */
    var themeGapDp: Float = 12f
        private set
    var themePadHDp: Float = 16f
        private set
    var themePadVDp: Float = 12f
        private set
    var themePadBottomDp: Float = 12f
        private set
    /** 主题强制的格数（0 = 按屏自动分档），见 [com.example.carlauncher.theme.LayoutTokens.gridCols] */
    var themeCols: Int = 0
        private set
    var themeRows: Int = 0
        private set

    fun sync(layout: com.example.carlauncher.theme.LayoutTokens) {
        themeGapDp = layout.gridGap.value
        themePadHDp = layout.gridPadH.value
        themePadVDp = layout.gridPadV.value
        themePadBottomDp = layout.gridPadBottom.value
        themeCols = layout.gridCols
        themeRows = layout.gridRows
    }

    /**
     * 屏宽屏高（dp）→ 格数。
     *
     * 按下限而不是精确值取档：只要屏够大，就往密的一档靠，
     * 因为密一点只是"格小一些"，疏一点会变成"卡片怎么缩都缩不下来"。
     */
    private data class Band(val wDp: Int, val hDp: Int, val cols: Int, val rows: Int)

    private val BANDS = listOf(
        Band(800, 480, 8, 4),
        Band(1024, 600, 10, 6),
        Band(1280, 600, 13, 6),
        Band(1280, 720, 13, 7),
        Band(1600, 720, 16, 7),
        Band(1920, 720, 19, 7)
    )

    /**
     * 一类元素最少占几格。
     *
     * 这是"卡片内容需要多大"的硬约束，不是美观选择：天气卡低于 4 列就会把温度和
     * 空气质量挤成两行；音乐卡低于 2 行就只能显示半首歌名；容器低于 4×3 放不下
     * 一个能用的应用画面。所以尺寸下限写在这里，拖动/缩放/新增都要过这一关。
     */
    fun minSpans(key: String): Pair<Int, Int> = when (key) {
        FreeLayouts.PANE -> 4 to 3
        "nav" -> 4 to 2
        "nav_mini" -> 4 to 2
        "weather" -> 4 to 2
        // 比亚迪主题的 17×9 网格里，一行只有约 48dp 高，音乐卡一行时
        // 连封面都放不下；至少两行才能走紧凑版（封面 + 歌名 + 播放）。
        "music" -> 3 to 2
        "lyrics" -> 4 to 2
        "apps" -> 4 to 3
        // 应用卡片最小就是单个应用大小：1 整格 × 1 整格
        FreeLayouts.APP_CARD -> 1 to 1
        // 三个按钮横排；这台车机的系统字体是 1.25 倍，三列宽时
        // "停车场/加油站" 会掉最后一个字，所以最小放到四列。
        "quick" -> 4 to 2
        // 滚动容器：横滑那条至少要能给一张卡留出 3/4 的位置，
        // 纵滑那条至少要放得下一张矮卡
        FreeLayouts.ROW -> 4 to 2
        FreeLayouts.COL -> 3 to 3

        // 大时钟：3 列 × 2 行（时间一行、日期一行，宽度刚好放得下 6 个字符）
        FreeLayouts.CLOCK -> 3 to 2
        // 应用页的整块宫格（抬头在卡里，不是独立元素）
        else -> 2 to 1
    }

    /** [minSpans] 换算成半格单位（求解器、[Slot] 都按单位算） */
    fun minUnits(key: String): Pair<Int, Int> =
        minSpans(key).let { it.first * SUB to it.second * SUB }

    /**
     * 每类元素的上限（整格）。
     *
     * 上限不是"屏幕能放多大"，而是"内容到多大仍然合适"：
     * 导航卡再大就是一堆空白，天气卡再大只显示一个温度也不合理。音乐/歌词/
     * 应用宫格在音乐页/应用页有整页用法（音乐页左边音乐卡 5×9、右边歌词 12×9，
     * 应用页整块 17×9），所以那两页单独放开上限，首页仍保留正常的卡片上限。
     *
     * 尺寸最终还会被当前网格的 unitsX/unitsY 夹住；小分辨率不会因为上限写大了
     * 就越过屏幕。
     */
    fun maxSpans(key: String, page: String = PageLayouts.HOME): Pair<Int, Int> {
        if (page == PageLayouts.MUSIC) {
            when (key) {
                "music" -> return 12 to 9
                "lyrics" -> return 17 to 9
            }
        }
        if (page == PageLayouts.APPS && key == "apps") return 17 to 9
        return when (key) {
            FreeLayouts.PANE -> 17 to 9
            FreeLayouts.ROW -> 17 to 6
            FreeLayouts.COL -> 8 to 9
            "nav" -> 8 to 4
            "nav_mini" -> 8 to 4
            "weather" -> 8 to 5
            "music" -> 8 to 6
            "lyrics" -> 10 to 7
            "apps" -> 14 to 8
            FreeLayouts.APP_CARD -> 14 to 8
            "quick" -> 8 to 4
            FreeLayouts.CLOCK -> 8 to 4
            else -> 17 to 9
        }
    }

    /** [maxSpans] 换算成半格单位 */
    fun maxUnits(key: String, page: String = PageLayouts.HOME): Pair<Int, Int> =
        maxSpans(key, page).let { it.first * SUB to it.second * SUB }

    data class Metrics(
        val pageW: Float,
        val pageH: Float,
        val padH: Float,
        val padV: Float,
        val cellW: Float,
        val cellH: Float,
        val gap: Float,
        /** 整格列数 / 行数（画格线、推算默认版式时用） */
        val cols: Int,
        val rows: Int
    ) {
        val stepX: Float get() = cellW + gap
        val stepY: Float get() = cellH + gap
        /** 半格单位下的总列数 / 行数（[Slot] 的边界） */
        val unitsX: Int get() = cols * SUB
        val unitsY: Int get() = rows * SUB
        /** 半格一步的步长（像素） */
        val uStepX: Float get() = stepX / SUB
        val uStepY: Float get() = stepY / SUB
    }

    fun metrics(pageW: Float, pageH: Float, density: Float): Metrics {
        val gap = themeGapDp * density
        val padH = themePadHDp * density
        val padV = themePadVDp * density
        val padB = themePadBottomDp * density
        val wDp = pageW / density
        val hDp = pageH / density

        val band = BANDS.minByOrNull { abs(it.wDp - wDp) + abs(it.hDp - hDp) }
        // 表里那档如果跟真实尺寸差太多（非标准屏），别硬套，按图标基准现算
        val fit = band != null && abs(band.wDp - wDp) < 160 && abs(band.hDp - hDp) < 160
        val step = CELL_TARGET.value + themeGapDp
        val autoCols = if (fit) band!!.cols
        else ((wDp - themePadHDp * 2 + themeGapDp) / step).roundToInt().coerceIn(6, 24)
        val autoRows = if (fit) band!!.rows
        else ((hDp - themePadVDp - themePadBottomDp + themeGapDp) / step).roundToInt().coerceIn(3, 12)
        // 主题点名要的格数优先：分档表只保证"一格≈一个图标"，
        // 保证不了"一行卡片多高"——后者是版式，主题说了算。
        val cols = if (themeCols > 0) themeCols else autoCols
        val rows = if (themeRows > 0) themeRows else autoRows

        val cellW = ((pageW - padH * 2 - gap * (cols - 1)) / cols).coerceAtLeast(1f)
        val cellH = ((pageH - padV - padB - gap * (rows - 1)) / rows).coerceAtLeast(1f)
        return Metrics(pageW, pageH, padH, padV, cellW, cellH, gap, cols, rows)
    }

    // ------------------------------------------------------------ 格 ↔ 像素

    /** 整格坐标 → 像素（画整格线、计算默认版式用） */
    fun cellLeft(col: Int, m: Metrics): Float = m.padH + col * m.stepX

    fun cellTop(row: Int, m: Metrics): Float = m.padV + row * m.stepY

    fun spanW(span: Int, m: Metrics): Float = span * m.cellW + (span - 1) * m.gap

    fun spanH(span: Int, m: Metrics): Float = span * m.cellH + (span - 1) * m.gap

    /**
     * 半格单位坐标 → 像素。
     *
     * 单位 u 占 [unitLeft(u), unitLeft(u) + unitSpanW(1)]；相邻两个单位之间还是
     * [Metrics.gap] 那么宽的缝，两个单位（u 为偶数、跨度 2）合起来正好是一个整格：
     * unitSpanW(2) = stepX - gap = cellW。
     */
    fun unitLeft(u: Int, m: Metrics): Float = m.padH + u * m.uStepX

    fun unitTop(u: Int, m: Metrics): Float = m.padV + u * m.uStepY

    fun unitSpanW(units: Int, m: Metrics): Float = units * m.uStepX - m.gap

    fun unitSpanH(units: Int, m: Metrics): Float = units * m.uStepY - m.gap

    // ------------------------------------------------------------ 像素 → 单位
    // 下面四个返回的都是**单位**序号（半格步进），不是整格数。

    fun colAt(xPx: Float, m: Metrics): Int =
        ((xPx - m.padH) / m.uStepX).roundToInt().coerceIn(0, m.unitsX - 1)

    fun rowAt(yPx: Float, m: Metrics): Int =
        ((yPx - m.padV) / m.uStepY).roundToInt().coerceIn(0, m.unitsY - 1)

    fun colsAt(wPx: Float, m: Metrics): Int =
        ((wPx + m.gap) / m.uStepX).roundToInt().coerceIn(1, m.unitsX)

    fun rowsAt(hPx: Float, m: Metrics): Int =
        ((hPx + m.gap) / m.uStepY).roundToInt().coerceIn(1, m.unitsY)

    // ------------------------------------------------------------ 盒子换算

    /** 盒子 → 单位坐标（col,row,colSpan,rowSpan 都是半格单位） */
    fun unitsOf(b: FreeBox, m: Metrics): IntArray {
        val col = colAt(b.x * m.pageW, m)
        val row = rowAt(b.y * m.pageH, m)
        val cw = colsAt(b.w * m.pageW, m)
        val rh = rowsAt(b.h * m.pageH, m)
        return intArrayOf(col, row, cw, rh)
    }

    /** 单位坐标 → 归一化盒子 */
    fun boxOf(
        key: String,
        col: Int,
        row: Int,
        colSpan: Int,
        rowSpan: Int,
        m: Metrics
    ): FreeBox {
        val min = minUnits(key)
        val cw = colSpan.coerceIn(min.first, m.unitsX)
        val rh = rowSpan.coerceIn(min.second, m.unitsY)
        val c = col.coerceIn(0, m.unitsX - cw)
        val r = row.coerceIn(0, m.unitsY - rh)
        return FreeBox(
            key = key,
            x = unitLeft(c, m) / m.pageW,
            y = unitTop(r, m) / m.pageH,
            w = unitSpanW(cw, m) / m.pageW,
            h = unitSpanH(rh, m) / m.pageH
        )
    }

    /** 盒子 → 单位格位。求解只在格位上算，像素只在最后绘制时用 */
    fun slotOf(b: FreeBox, m: Metrics): Slot {
        val c = unitsOf(b, m)
        return Slot(b.key, c[0], c[1], c[2], c[3])
    }

    /** 格位 → 盒子（夹回边界、不小于最小跨度） */
    fun boxOf(s: Slot, m: Metrics): FreeBox =
        boxOf(s.key, s.col, s.row, s.cols, s.rows, m)

    /**
     * 把一个盒子拉到网格上：位置按最近单位取整、大小按最近单位数取整，
     * 再夹回内容区里（不能超出 unitsX×unitsY）。
     */
    fun quantize(b: FreeBox, m: Metrics, page: String = PageLayouts.HOME): FreeBox {
        val c = unitsOf(b, m)
        // items 一定要带过去：滚动容器的子卡列表不在格子里，重建盒子时一漏，
        // 这个"横滑行"下次读盘就变成空的、退回默认子卡（用户会以为自己的卡丢了）
        val (minC, minR) = minUnits(b.key)
        val (maxC, maxR) = maxUnits(b.key, page)
        val capC = maxC.coerceAtMost(m.unitsX)
        val capR = maxR.coerceAtMost(m.unitsY)
        val cw = c[2].coerceIn(minC.coerceAtMost(capC), capC)
        val rh = c[3].coerceIn(minR.coerceAtMost(capR), capR)
        return boxOf(b.key, c[0], c[1], cw, rh, m).copy(items = b.items, apps = b.apps)
    }

    /** 按单位移动：把盒子挪到 (col,row)，大小不变 */
    fun moveTo(b: FreeBox, col: Int, row: Int, m: Metrics): FreeBox {
        val c = unitsOf(b, m)
        return boxOf(b.key, col, row, c[2], c[3], m).copy(items = b.items, apps = b.apps)
    }

    /** 按单位缩放：左上角不动，改占几列几行（单位数） */
    fun resizeTo(b: FreeBox, colSpan: Int, rowSpan: Int, m: Metrics): FreeBox {
        val c = unitsOf(b, m)
        return boxOf(b.key, c[0], c[1], colSpan, rowSpan, m).copy(items = b.items, apps = b.apps)
    }

    /** 两盒是否压在一起（按单位判，隔着一条缝就不算） */
    fun overlaps(a: FreeBox, b: FreeBox, m: Metrics): Boolean {
        val ca = unitsOf(a, m)
        val cb = unitsOf(b, m)
        val ax1 = ca[0]; val ay1 = ca[1]; val ax2 = ca[0] + ca[2]; val ay2 = ca[1] + ca[3]
        val bx1 = cb[0]; val by1 = cb[1]; val bx2 = cb[0] + cb[2]; val by2 = cb[1] + cb[3]
        return ax1 < bx2 && bx1 < ax2 && ay1 < by2 && by1 < ay2
    }

    /** 找一块能放下 [cw]×[rh]（单位）的空位，从左上开始扫 */
    fun findFree(
        key: String,
        cw: Int,
        rh: Int,
        others: List<FreeBox>,
        m: Metrics
    ): IntArray {
        for (row in 0..(m.unitsY - rh)) {
            for (col in 0..(m.unitsX - cw)) {
                val probe = boxOf(key, col, row, cw, rh, m)
                if (others.none { overlaps(probe, it, m) }) return intArrayOf(col, row)
            }
        }
        return intArrayOf(0, 0)
    }
}
