package com.example.carlauncher.ui

import android.widget.Toast
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.themeLayout
import com.example.carlauncher.ui.home.FreeBox
import com.example.carlauncher.ui.home.FreeLayouts
import com.example.carlauncher.ui.home.Grid
import com.example.carlauncher.ui.home.LayoutEdit
import com.example.carlauncher.ui.home.LayoutSolver
import com.example.carlauncher.ui.home.PageLayoutsRuntime
import kotlin.math.roundToInt

/**
 * 正在被拖出来的一张滚动行子卡。
 *
 * 手势由行里的真实卡片持有（这样进入编辑以后还能左右滑、不会多出一层假卡片），
 * 但卡片一旦离开时会被行裁掉，所以浮层按这份快照在页面坐标里再画一份"跟手"的卡。
 */
internal data class RowDrag(
    val page: String,
    val sourceBoxKey: String,
    val key: String,
    /** 手指在页面坐标系里的位置（px） */
    val pointerX: Float,
    val pointerY: Float,
    /** 浮层那张卡左上角在页面坐标系里的位置（px） */
    val ghostX: Float,
    val ghostY: Float,
    val cardW: Float,
    val cardH: Float,
    val horizontal: Boolean,
    val style: String,
    val compact: Boolean,
    /** 被拖的是应用卡片时，它选中的应用包名（跟手浮层要画真实的卡） */
    val appPackages: List<String> = emptyList()
)

internal enum class RowDropMode {
    /** 同一行内移动：拖到哪一格，哪一张就被挤开，后面的卡依次让位 */
    MOVE,

    /** 从行外落进来：在两张卡之间插入 */
    INSERT,
}

internal data class RowTarget(
    val page: String,
    val boxKey: String,
    val index: Int,
    val mode: RowDropMode,
    val allowed: Boolean = true,
)

/** 滚动行视觉排版里的一个槽位：key 为空表示正在显示拖拽落点的空位 */
private data class RowSlot(
    val key: String?,
    /** 主方向长度：横滑=宽，纵滑=高 */
    val len: Float,
    /** 交叉方向长度：横滑=高，纵滑=宽（占位框用） */
    val cross: Float
)

/**
 * 滚动行在页面坐标系里的实时几何。
 *
 * 这是给"从别的行 / 从页面拖进来"用的：正在拖手势的那个 Composable 拿不到另一个
 * 行的 composable 局部变量，只能通过这份注册表知道对方的可视区域、滚动位置和卡片尺寸。
 * 只读数据，不参与组合状态 —— 滚动时更新这个值不会触发整行重组。
 */
internal class RowGeometry {
    var page: String = ""
    var boxKey: String = ""
    var horizontal: Boolean = true
    var left: Float = 0f
    var top: Float = 0f
    var width: Float = 0f
    var height: Float = 0f
    var keys: List<String> = emptyList()
    /** 每张子卡在主方向上的长度（横滑=宽，纵滑=高）；应用卡片自适应后会比标准卡窄 */
    var lengths: List<Float> = emptyList()
    var cardW: Float = 0f
    var cardH: Float = 0f
    var gap: Float = 0f
    var scroll: Float = 0f

    private val fallbackLen: Float get() = if (horizontal) cardW else cardH
    private fun lenAt(index: Int): Float = lengths.getOrElse(index) { fallbackLen }

    fun contains(x: Float, y: Float): Boolean =
        if (horizontal) {
            // 横向行的可视视口铺满整屏宽度，只按纵向范围判定命中
            y >= top && y <= top + height
        } else {
            x >= left && x <= left + width && y >= top && y <= top + height
        }

    /** 第 index 张卡在主方向上的起始位置（不含行滚动） */
    fun startOf(index: Int): Float {
        var c = 0f
        for (i in 0 until index.coerceAtMost(keys.size)) c += lenAt(i) + gap
        return c
    }

    /** 手指正压在哪个卡位（0..keys.lastIndex） */
    fun slotIndex(x: Float, y: Float): Int {
        if (keys.isEmpty()) return 0
        val local = if (horizontal) x - left + scroll else y - top + scroll
        var cursor = 0f
        for (i in keys.indices) {
            val end = cursor + lenAt(i)
            if (local < end + gap / 2f || i == keys.lastIndex) return i
            cursor = end + gap
        }
        return keys.lastIndex
    }

    /** 从行外插进来时应该落在第几张之前（0..keys.size） */
    fun insertIndex(x: Float, y: Float): Int {
        if (keys.isEmpty()) return 0
        val local = if (horizontal) x - left + scroll else y - top + scroll
        var cursor = 0f
        for (i in keys.indices) {
            val end = cursor + lenAt(i)
            if (local < end + gap / 2f) return i
            cursor = end + gap
        }
        return keys.size
    }
}

internal enum class RowDropResult { OK, DUPLICATE, NO_SPACE, INVALID }

/** 当前被拿起来的那张卡的身份（和手指位置无关，供每张卡订阅，避免拖动时逐帧重组） */
internal data class DraggedCardRef(
    val page: String,
    val sourceBoxKey: String,
    val key: String,
)

/**
 * 卡片行编辑态的唯一状态入口。
 *
 * 拖拽、目标位置、加卡面板都挂在这里，而不是挂在某个行的局部 remember 上：
 * 拖动起点可能在 A 行，落点可能是 B 行，也可能落到页面上变成一张独立卡。
 */
internal object ScrollRowEdit {

    val dragged = mutableStateOf<RowDrag?>(null)
    val target = mutableStateOf<RowTarget?>(null)

    /** 只暴露"哪张卡被拿起"，不暴露每帧变化的指针坐标 */
    val draggingRef = derivedStateOf {
        dragged.value?.let { DraggedCardRef(it.page, it.sourceBoxKey, it.key) }
    }

    /** 当前正打开"往这一行加卡片"面板的行 */
    val picker = mutableStateOf<String?>(null)

    /**
     * 当前正打开"选应用"弹窗的行（boxKey）。
     * 行里最多一张「应用卡片」，它的应用包名存在该行 FreeBox.apps 上。
     */
    val appPicker = mutableStateOf<String?>(null)

    private val geometries = HashMap<String, RowGeometry>()

    fun id(page: String, boxKey: String): String = "$page|$boxKey"

    fun register(id: String, g: RowGeometry) {
        geometries[id] = g
    }

    fun unregister(id: String) {
        geometries.remove(id)
    }

    fun row(page: String, boxKey: String): RowGeometry? = geometries[id(page, boxKey)]

    fun rowsOf(page: String): List<RowGeometry> =
        geometries.values.filter { it.page == page }

    fun clearInteraction() {
        dragged.value = null
        target.value = null
        picker.value = null
        appPicker.value = null
    }
}

// ------------------------------------------------------------------ 数据修改
//
// 下面的操作都把 [PageLayoutsRuntime] 当作唯一草稿：先读当前值、再整份写回，
// 不要在事件回调里拿闭包里的旧 items —— 拖动期间可能经过一次重组。

internal fun rowKeys(page: String, boxKey: String): List<String> {
    val row = PageLayoutsRuntime.boxes(page).value?.firstOrNull { it.key == boxKey } ?: return emptyList()
    return row.items.ifEmpty { FreeLayouts.defaultItems(row.horizontal) }
}

private fun rowSetItems(page: String, boxKey: String, items: List<String>): Boolean {
    val cur = PageLayoutsRuntime.boxes(page).value ?: return false
    val row = cur.firstOrNull { it.key == boxKey && it.isScroll } ?: return false
    val clean = items.distinct()
    val old = row.items.ifEmpty { FreeLayouts.defaultItems(row.horizontal) }
    if (old == clean) return false
    val next = if (clean.isEmpty()) {
        // 空着的滚动行没有意义：删掉最后一张卡，整行一起收起。
        cur.filterNot { it.key == boxKey }
    } else {
        cur.map {
        if (it.key == boxKey) {
            it.copy(
                items = clean,
                // 应用卡片被移出行后，行上的应用选择跟着清掉，避免下次再加时留着旧数据
                apps = if (FreeLayouts.APP_CARD in clean) it.apps else emptyList()
            )
        } else it
    }
    }
    PageLayoutsRuntime.update(page, next)
    return true
}

internal fun rowRemoveKey(page: String, boxKey: String, key: String): Boolean {
    val keys = rowKeys(page, boxKey)
    if (key !in keys) return false
    return rowSetItems(page, boxKey, keys.filterNot { it == key })
}

internal fun rowMoveKey(page: String, boxKey: String, from: Int, to: Int): Boolean {
    val keys = rowKeys(page, boxKey)
    if (from !in keys.indices || to !in keys.indices || from == to) return false
    val list = keys.toMutableList()
    // 先把被拖的卡抽出来，再插到目标格位：目标及其后面的卡整体让一格。
    val item = list.removeAt(from)
    list.add(to.coerceIn(0, list.size), item)
    return rowSetItems(page, boxKey, list)
}

/**
 * 给滚动行加一张卡。独立盒子的身份就是 key：页面已经有一张同名独立卡、
 * 或者这一行里已经有同名卡时都不再复制；不同滚动行之间可以各放一张。
 */
internal fun rowAddKey(page: String, boxKey: String, key: String): Boolean {
    if (key !in FreeLayouts.SCROLL_ITEMS &&
        !com.example.carlauncher.plugin.PluginProtocol.isPluginKey(key)
    ) return false
    val cur = PageLayoutsRuntime.boxes(page).value ?: return false
    if (cur.any { it.key == key }) return false
    val keys = rowKeys(page, boxKey)
    if (key in keys) return false
    return rowSetItems(page, boxKey, keys + key)
}

/** 把独立卡片拖进滚动行：原盒子删除，卡片 key 插到目标行的指定位置 */
internal fun rowInsertFromBox(
    page: String,
    sourceBoxKey: String,
    destBoxKey: String,
    index: Int
): RowDropResult {
    if (sourceBoxKey == destBoxKey) return RowDropResult.INVALID
    val cur = PageLayoutsRuntime.boxes(page).value ?: return RowDropResult.INVALID
    val src = cur.firstOrNull { it.key == sourceBoxKey && !it.isScroll } ?: return RowDropResult.INVALID
    val dst = cur.firstOrNull { it.key == destBoxKey && it.isScroll } ?: return RowDropResult.INVALID
    val srcKey = src.key
    val dstKeys = dst.items.ifEmpty { FreeLayouts.defaultItems(dst.horizontal) }
    if (srcKey in dstKeys) return RowDropResult.DUPLICATE
    val at = index.coerceIn(0, dstKeys.size)
    val next = cur.mapNotNull { b ->
        when (b.key) {
            sourceBoxKey -> null
            destBoxKey -> b.copy(
                items = dstKeys.toMutableList().apply { add(at, srcKey) },
                // 拖进来的是应用卡片：把它已经选好的应用带到行里
                apps = if (srcKey == FreeLayouts.APP_CARD) src.apps else b.apps
            )
            else -> b
        }
    }
    PageLayoutsRuntime.update(page, next)
    return RowDropResult.OK
}

/** 把 A 行里的卡移到 B 行（A、B 可以是横滑和纵滑的任意组合） */
internal fun rowMoveToRow(
    page: String,
    sourceBoxKey: String,
    key: String,
    destBoxKey: String,
    index: Int
): RowDropResult {
    if (sourceBoxKey == destBoxKey) return RowDropResult.INVALID
    val cur = PageLayoutsRuntime.boxes(page).value ?: return RowDropResult.INVALID
    val src = cur.firstOrNull { it.key == sourceBoxKey && it.isScroll } ?: return RowDropResult.INVALID
    val dst = cur.firstOrNull { it.key == destBoxKey && it.isScroll } ?: return RowDropResult.INVALID
    val srcKeys = src.items.ifEmpty { FreeLayouts.defaultItems(src.horizontal) }
    if (key !in srcKeys) return RowDropResult.INVALID
    val dstKeys = dst.items.ifEmpty { FreeLayouts.defaultItems(dst.horizontal) }
    if (key in dstKeys) return RowDropResult.DUPLICATE
    val rest = srcKeys.filterNot { it == key }
    val at = index.coerceIn(0, dstKeys.size)
    val next = cur.mapNotNull { b ->
        when (b.key) {
            sourceBoxKey -> if (rest.isEmpty()) null else b.copy(
                items = rest,
                apps = if (key == FreeLayouts.APP_CARD) emptyList() else b.apps
            )
            destBoxKey -> b.copy(
                items = dstKeys.toMutableList().apply { add(at, key) },
                apps = if (key == FreeLayouts.APP_CARD) src.apps else b.apps
            )
            else -> b
        }
    }
    PageLayoutsRuntime.update(page, next)
    return RowDropResult.OK
}

/**
 * 行里的卡拖到行外：变成页面上一张独立盒子。
 *
 * 落点先按松手位置算尺寸；如果那里被别的盒子占了，就找最近的空位。尺寸跟着
 * 行里那张卡走（它长什么样，掉到页面上还长什么样），不是另套一个默认大小。
 */
internal fun rowExtractToPage(
    drag: RowDrag,
    gm: Grid.Metrics
): RowDropResult {
    val cur = PageLayoutsRuntime.boxes(drag.page).value ?: return RowDropResult.INVALID
    val row = cur.firstOrNull { it.key == drag.sourceBoxKey && it.isScroll } ?: return RowDropResult.INVALID
    val keys = row.items.ifEmpty { FreeLayouts.defaultItems(row.horizontal) }
    if (drag.key !in keys) return RowDropResult.INVALID
    // 页面上已经有一张同 key 的独立卡时不能落：盒子的身份就是 key
    if (cur.any { it.key == drag.key && !it.isScroll }) return RowDropResult.DUPLICATE
    val rest = keys.filterNot { it == drag.key }
    val without = cur.mapNotNull { b ->
        when {
            b.key != drag.sourceBoxKey -> b
            rest.isEmpty() -> null
            else -> b.copy(
                items = rest,
                // 应用卡片被拖出行了，它的应用选择跟着卡片走，行上不再保留
                apps = if (drag.key == FreeLayouts.APP_CARD) emptyList() else b.apps
            )
        }
    }
    val all = without.map { Grid.slotOf(it, gm) }
    val wantCols = Grid.colsAt(drag.cardW, gm)
    val wantRows = Grid.rowsAt(drag.cardH, gm)
    val wantCol = Grid.colAt(drag.ghostX, gm)
    val wantRow = Grid.rowAt(drag.ghostY, gm)
    val slot = LayoutSolver.placeNear(
        key = drag.key,
        wantCols = wantCols,
        wantRows = wantRows,
        wantCol = wantCol,
        wantRow = wantRow,
        all = all,
        m = gm,
        page = drag.page
    ) ?: return RowDropResult.NO_SPACE
    val newBox = Grid.boxOf(slot, gm).let { b ->
        if (drag.key == FreeLayouts.APP_CARD) b.copy(apps = row.apps) else b
    }
    PageLayoutsRuntime.update(drag.page, without + newBox)
    return RowDropResult.OK
}

// ------------------------------------------------------------------ 行内手势

private fun updateTargetForDrag(drag: RowDrag) {
    val hit = ScrollRowEdit.rowsOf(drag.page)
        .firstOrNull { it.contains(drag.pointerX, drag.pointerY) }
    if (hit == null) {
        ScrollRowEdit.target.value = null
        return
    }
    if (hit.boxKey == drag.sourceBoxKey) {
        val keys = rowKeys(drag.page, drag.sourceBoxKey)
        val from = keys.indexOf(drag.key)
        val to = hit.slotIndex(drag.pointerX, drag.pointerY)
        ScrollRowEdit.target.value =
            if (from >= 0 && to != from) {
                RowTarget(drag.page, hit.boxKey, to, RowDropMode.MOVE, true)
            } else null
        return
    }
    val dstKeys = rowKeys(drag.page, hit.boxKey)
    ScrollRowEdit.target.value = RowTarget(
        page = drag.page,
        boxKey = hit.boxKey,
        index = hit.insertIndex(drag.pointerX, drag.pointerY),
        mode = RowDropMode.INSERT,
        allowed = drag.key !in dstKeys
    )
}

private fun finishDrag(
    drag: RowDrag,
    target: RowTarget?,
    gm: Grid.Metrics,
    ctx: android.content.Context
) {
    val hit = ScrollRowEdit.rowsOf(drag.page)
        .firstOrNull { it.contains(drag.pointerX, drag.pointerY) }
    if (hit == null) {
        when (rowExtractToPage(drag, gm)) {
            RowDropResult.OK ->
                Toast.makeText(ctx, "已拖出为独立卡片", Toast.LENGTH_SHORT).show()
            RowDropResult.DUPLICATE ->
                Toast.makeText(ctx, "页面上已经有「${FreeLayouts.label(drag.key)}」了", Toast.LENGTH_SHORT).show()
            RowDropResult.NO_SPACE ->
                Toast.makeText(ctx, "页面没有空位了", Toast.LENGTH_SHORT).show()
            RowDropResult.INVALID -> Unit
        }
        return
    }
    if (hit.boxKey == drag.sourceBoxKey) {
        if (target == null || target.mode != RowDropMode.MOVE ||
            target.boxKey != drag.sourceBoxKey
        ) return
        val keys = rowKeys(drag.page, drag.sourceBoxKey)
        val from = keys.indexOf(drag.key)
        val to = target.index.coerceIn(0, keys.lastIndex)
        if (from >= 0) rowMoveKey(drag.page, drag.sourceBoxKey, from, to)
        return
    }
    val dstKeys = rowKeys(drag.page, hit.boxKey)
    if (drag.key in dstKeys) {
        Toast.makeText(
            ctx,
            "这一行里已经有「${FreeLayouts.label(drag.key)}」了",
            Toast.LENGTH_SHORT
        ).show()
        return
    }
    val index = if (target != null && target.mode == RowDropMode.INSERT &&
        target.boxKey == hit.boxKey
    ) target.index else hit.insertIndex(drag.pointerX, drag.pointerY)
    rowMoveToRow(drag.page, drag.sourceBoxKey, drag.key, hit.boxKey, index)
}

// ------------------------------------------------------------------ 运行时绘制

/**
 * 滚动卡片行 / 列的真实渲染。
 *
 * 编辑态不再换一套"缩略图编辑器"：还是这一排真实卡片，只是：
 *   - 每张卡右上角多了一个 ×；
 *   - 长按卡片可拖走：拖到同排另一张上 = 把它挤开并占住它的格位；拖到另一排上 = 插进去；
 *     拖到行外松手 = 变成页面上的独立卡片；
 *   - 卡片行本身还能左右/上下滑，所以超出可视范围的卡也能滚过去删、拖。
 *
 * 长按拖拽和横向滚动能共存：横向滚动由父级 scroll 识别器处理，卡片自己的
 * `detectDragGesturesAfterLongPress` 只在真正长按之后才消费移动，短滑仍然是滚动。
 */
@Composable
internal fun ScrollCardsCard(
    modifier: Modifier,
    box: FreeBox,
    style: String,
    cardsCtx: CardCtx,
    compact: Boolean,
    gm: Grid.Metrics,
    page: String,
    pageW: Float,
    pageH: Float
) {
    val editing = LayoutEdit.active.value && LayoutEdit.editingPage.value == page
    val gap = themeLayout().gridGap
    val density = LocalDensity.current
    val gapPx = with(density) { gap.toPx() }
    val scroll = rememberScrollState()
    val ctx = LocalContext.current
    val keys = box.items.ifEmpty { FreeLayouts.defaultItems(box.horizontal) }
    val rowId = ScrollRowEdit.id(page, box.key)
    val geometry = remember(rowId) { RowGeometry() }

    BoxWithConstraints(modifier.clipToBounds()) {
        // 横向卡片行的视口是整个页面宽度（FreeCanvas / MusicScreen 把容器铺满），
        // 盒子的 x/w 只决定静止时的左缩进和卡片尺寸；纵滑列仍按盒子自身宽度渲染。
        val rowW = constraints.maxWidth.toFloat()
        val rowH = constraints.maxHeight.toFloat()
        val logicalW = if (box.horizontal) (box.w * pageW).coerceAtMost(rowW) else rowW
        val startPadPx = if (box.horizontal) box.x * pageW else 0f
        val cardWpx: Float
        val cardHpx: Float
        if (box.horizontal) {
            val minU = 4
            val wantU = ((rowH * 2.75f + gm.gap) / gm.uStepX).roundToInt()
            val capU = ((logicalW * 0.52f + gm.gap) / gm.uStepX).toInt()
            val u = wantU.coerceAtMost(capU.coerceAtLeast(minU)).coerceAtLeast(minU)
            cardWpx = Grid.unitSpanW(u, gm)
            cardHpx = rowH
        } else {
            cardWpx = rowW
            val wantU = ((rowW / 2.2f + gm.gap) / gm.uStepY).roundToInt().coerceAtLeast(4)
            cardHpx = minOf(Grid.unitSpanH(wantU, gm), rowH)
        }
        // 卡片行里的应用卡片按应用数量自适应大小：
        // 1 个应用 = 约一个应用格大小；2/3 个并排变宽；超过 3 个不再继续变宽。
        // 高度保持单行应用格高度（不超过行高），垂直居中摆放。
        fun appCols(appsCount: Int): Int = appsCount.coerceIn(1, AppCardMaxCols)
        fun cellWidthPx(key: String, appsCount: Int = box.apps.size): Float {
            if (!box.horizontal || key != FreeLayouts.APP_CARD) return cardWpx
            val cols = appCols(appsCount)
            return with(density) {
                (AppCardTileW * cols.toFloat() +
                    AppCardGap * (cols - 1).toFloat() +
                    AppCardPad * 2f).toPx()
            }
        }
        // 高度不再单独自适应：卡片行里的应用卡片和其他卡片保持同一行高，
                // 上下对齐；只按应用数量调整宽度，应用内容在卡片内居中。
        fun cellHeightPx(key: String): Float = cardHpx
        fun mainLen(key: String): Float =
            if (box.horizontal) cellWidthPx(key) else cellHeightPx(key)

        SideEffect {
            if (editing) {
                geometry.page = page
                geometry.boxKey = box.key
                geometry.horizontal = box.horizontal
                geometry.left = box.x * pageW
                geometry.top = box.y * pageH
                geometry.width = box.w * pageW
                geometry.height = box.h * pageH
                geometry.keys = keys
                geometry.lengths = keys.map { mainLen(it) }
                geometry.cardW = cardWpx
                geometry.cardH = cardHpx
                geometry.gap = gapPx
                ScrollRowEdit.register(rowId, geometry)
            } else {
                ScrollRowEdit.unregister(rowId)
            }
        }
        DisposableEffect(rowId) {
            onDispose { ScrollRowEdit.unregister(rowId) }
        }
        LaunchedEffect(scroll, rowId) {
            geometry.scroll = scroll.value.toFloat()
            snapshotFlow { scroll.value }.collect { geometry.scroll = it.toFloat() }
        }

        // ---- 拖动中的"挤占"编排 ----
        // 拖动期间不改数据，只算一份视觉位置：拖到哪一格，就在那里留出一个空位，
        // 目标后面的卡依次向后让一格。数据在松手那一刻才真正改，所以手势里的
        // 指针输入节点（被拖那张卡自己）可以一直待在原位，不会被重排打断。
        val drag = ScrollRowEdit.dragged.value
        val dragRef = ScrollRowEdit.draggingRef.value
        val target = ScrollRowEdit.target.value
        val selfDrag = editing && dragRef != null &&
            dragRef.page == page && dragRef.sourceBoxKey == box.key
        val draggedKey = if (selfDrag) dragRef?.key else null
        val sourceIndex = if (draggedKey != null) keys.indexOf(draggedKey) else -1
        val targetHere = target?.takeIf {
            editing && it.page == page && it.boxKey == box.key && it.allowed
        }
        val hasInsertGap = targetHere?.mode == RowDropMode.INSERT
        val moveGap = targetHere != null && targetHere.mode == RowDropMode.MOVE && selfDrag

        // 被拖卡片在原始顺序里的起点：行内拖动时它自己的节点留在原处（内容隐藏，
        // 由跟手浮层代替），其余卡片按新顺序整体让位。
        val draggedSourcePos = if (draggedKey != null && sourceIndex >= 0) {
            var c = 0f
            for (i in 0 until sourceIndex) c += mainLen(keys[i]) + gapPx
            c
        } else 0f

        fun crossOf(key: String): Float =
            if (box.horizontal) cellHeightPx(key) else cardHpx

        val slots = ArrayList<RowSlot>()
        if (hasInsertGap) {
            val at = targetHere!!.index.coerceIn(0, keys.size)
            val draggedKeyNow = drag?.key
            val gapLen = if (box.horizontal) {
                cellWidthPx(draggedKeyNow ?: "", drag?.appPackages?.size ?: 0)
            } else cardHpx
            val gapCrossV = if (box.horizontal) rowH else cardHpx
            for (i in 0..keys.size) {
                if (i == at) slots += RowSlot(null, gapLen, gapCrossV)
                if (i < keys.size) {
                    val k = keys[i]
                    slots += RowSlot(k, mainLen(k), crossOf(k))
                }
            }
        } else if (moveGap && sourceIndex >= 0 && targetHere != null) {
            val to = targetHere.index.coerceIn(0, keys.lastIndex)
            if (to != sourceIndex) {
                val moved = keys.toMutableList()
                val item = moved.removeAt(sourceIndex)
                moved.add(to.coerceIn(0, moved.size), item)
                moved.forEach { k ->
                    if (k == draggedKey) slots += RowSlot(null, mainLen(k), crossOf(k))
                    else slots += RowSlot(k, mainLen(k), crossOf(k))
                }
            } else {
                keys.forEach { k -> slots += RowSlot(k, mainLen(k), crossOf(k)) }
            }
        } else {
            keys.forEach { k -> slots += RowSlot(k, mainLen(k), crossOf(k)) }
        }

        val posMain = HashMap<String, Float>()
        var gapPos = 0f
        var gapLenPx = 0f
        var gapCrossPx = 0f
        var hasGap = false
        var cursor = 0f
        slots.forEachIndexed { si, slot ->
            if (si > 0) cursor += gapPx
            if (slot.key == null) {
                gapPos = startPadPx + cursor
                gapLenPx = slot.len
                gapCrossPx = slot.cross
                hasGap = true
            } else {
                posMain[slot.key] = startPadPx +
                    (if (selfDrag && slot.key == draggedKey) draggedSourcePos else cursor)
            }
            cursor += slot.len
        }
        val addMainPos = if (editing) {
            startPadPx + (if (slots.isEmpty()) 0f else cursor + gapPx)
        } else 0f
        val contentMain = if (editing) {
            addMainPos + (if (box.horizontal) cardWpx else cardHpx)
        } else (startPadPx + cursor).coerceAtLeast(0f)
        val contentW = with(density) { (if (box.horizontal) contentMain else rowW).toDp() }
        val contentH = with(density) { (if (box.horizontal) rowH else contentMain).toDp() }
        val accent = LocalTokens.current.accent

        val beginDrag: (String, Offset) -> Unit = begin@{ key, down ->
            val g = ScrollRowEdit.row(page, box.key) ?: return@begin
            val curKeys = rowKeys(page, box.key)
            val index = curKeys.indexOf(key)
            if (index < 0) return@begin
            val local = g.startOf(index) - scroll.value.toFloat()
            val cellH = if (box.horizontal) cellHeightPx(key) else cardHpx
            val cellW = if (box.horizontal) cellWidthPx(key) else cardWpx
            val cellTop = if (box.horizontal) (rowH - cellH) / 2f else 0f
            val px = g.left + (if (g.horizontal) local else 0f) + down.x
            val py = g.top + (if (g.horizontal) cellTop else local) + down.y
            ScrollRowEdit.dragged.value = RowDrag(
                page = page,
                sourceBoxKey = box.key,
                key = key,
                pointerX = px,
                pointerY = py,
                ghostX = px - down.x,
                ghostY = py - down.y,
                cardW = cellW,
                cardH = cellH,
                horizontal = box.horizontal,
                style = style,
                compact = compact,
                appPackages = if (key == FreeLayouts.APP_CARD) box.apps else emptyList()
            )
            ScrollRowEdit.target.value = null
        }
        val moveDrag: (String, Offset) -> Unit = move@{ key, amount ->
            val d = ScrollRowEdit.dragged.value ?: return@move
            if (d.page != page || d.sourceBoxKey != box.key || d.key != key) return@move
            val next = d.copy(
                pointerX = d.pointerX + amount.x,
                pointerY = d.pointerY + amount.y,
                ghostX = d.ghostX + amount.x,
                ghostY = d.ghostY + amount.y
            )
            ScrollRowEdit.dragged.value = next
            updateTargetForDrag(next)
        }
        val endDrag: (String) -> Unit = end@{ key ->
            val d = ScrollRowEdit.dragged.value ?: return@end
            if (d.page != page || d.sourceBoxKey != box.key || d.key != key) return@end
            val tgt = ScrollRowEdit.target.value
            ScrollRowEdit.dragged.value = null
            ScrollRowEdit.target.value = null
            finishDrag(d, tgt, gm, ctx)
        }
        val cancelDrag: () -> Unit = {
            ScrollRowEdit.dragged.value = null
            ScrollRowEdit.target.value = null
        }

        if (box.horizontal) {
            Box(
                Modifier
                    .fillMaxSize()
                    // 编辑态也保留滚动：卡片多到超出容器时，滑过去照样能删、能拖。
                    .horizontalScroll(scroll)
            ) {
                Box(
                    Modifier
                        .width(contentW)
                        .fillMaxHeight()
                ) {
                    keys.forEach { cardKey ->
                        key(cardKey) {
                            val isDraggedNow = selfDrag && cardKey == draggedKey
                            val cwPx = cellWidthPx(cardKey)
                            val chPx = cellHeightPx(cardKey)
                            RowCardCell(
                                page = page,
                                boxKey = box.key,
                                cardKey = cardKey,
                                offsetX = posMain[cardKey] ?: (startPadPx + draggedSourcePos),
                                offsetY = (rowH - chPx) / 2f,
                                cardW = with(density) { cwPx.toDp() },
                                cardH = with(density) { chPx.toDp() },
                                editing = editing,
                                dragging = isDraggedNow,
                                style = style,
                                cardsCtx = cardsCtx,
                                rowApps = box.apps,
                                onDragStart = { beginDrag(cardKey, it) },
                                onDragMove = { moveDrag(cardKey, it) },
                                onDragEnd = { endDrag(cardKey) },
                                onDragCancel = cancelDrag,
                                modifier = Modifier
                            )
                        }
                    }
                    if (editing) {
                        AddCell(
                            offsetX = addMainPos,
                            offsetY = 0f,
                            cardW = with(density) { cardWpx.toDp() },
                            cardH = with(density) { rowH.toDp() },
                            onClick = { ScrollRowEdit.picker.value = box.key },
                            modifier = Modifier
                        )
                    }
                    if (hasGap) {
                        DropGap(
                            offsetX = gapPos,
                            offsetY = (rowH - gapCrossPx) / 2f,
                            cardW = with(density) { gapLenPx.toDp() },
                            cardH = with(density) { gapCrossPx.toDp() },
                            accent = accent
                        )
                    }
                }
            }
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(contentH)
                ) {
                    keys.forEach { cardKey ->
                        key(cardKey) {
                            val isDraggedNow = selfDrag && cardKey == draggedKey
                            val cwPx = cellWidthPx(cardKey)
                            val chPx = cellHeightPx(cardKey)
                            RowCardCell(
                                page = page,
                                boxKey = box.key,
                                cardKey = cardKey,
                                offsetX = 0f,
                                offsetY = posMain[cardKey] ?: draggedSourcePos,
                                cardW = with(density) { cwPx.toDp() },
                                cardH = with(density) { chPx.toDp() },
                                editing = editing,
                                dragging = isDraggedNow,
                                style = style,
                                cardsCtx = cardsCtx,
                                rowApps = box.apps,
                                onDragStart = { beginDrag(cardKey, it) },
                                onDragMove = { moveDrag(cardKey, it) },
                                onDragEnd = { endDrag(cardKey) },
                                onDragCancel = cancelDrag,
                                modifier = Modifier
                            )
                        }
                    }
                    if (editing) {
                        AddCell(
                            offsetX = 0f,
                            offsetY = addMainPos,
                            cardW = with(density) { rowW.toDp() },
                            cardH = with(density) { cardHpx.toDp() },
                            onClick = { ScrollRowEdit.picker.value = box.key },
                            modifier = Modifier
                        )
                    }
                    if (hasGap) {
                        DropGap(
                            offsetX = 0f,
                            offsetY = gapPos,
                            cardW = with(density) { rowW.toDp() },
                            cardH = with(density) { gapCrossPx.toDp() },
                            accent = accent
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RowCardCell(
    page: String,
    boxKey: String,
    cardKey: String,
    offsetX: Float,
    offsetY: Float,
    cardW: androidx.compose.ui.unit.Dp,
    cardH: androidx.compose.ui.unit.Dp,
    editing: Boolean,
    dragging: Boolean,
    style: String,
    cardsCtx: CardCtx,
    rowApps: List<String>,
    onDragStart: (Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    modifier: Modifier
) {
    val ctx = LocalContext.current
    val target = IntOffset(offsetX.roundToInt(), offsetY.roundToInt())
    val pos by animateIntOffsetAsState(target, tween(180), label = "cardRowPos")
    val startRef = rememberUpdatedState(onDragStart)
    val moveRef = rememberUpdatedState(onDragMove)
    val endRef = rememberUpdatedState(onDragEnd)
    val cancelRef = rememberUpdatedState(onDragCancel)

    Box(
        modifier
            .offset { pos }
            .size(cardW, cardH)
    ) {
        if (!dragging) {
            if (com.example.carlauncher.plugin.PluginProtocol.isPluginKey(cardKey)) {
                com.example.carlauncher.ui.PluginCard(Modifier.fillMaxSize(), cardKey, cardsCtx.compact)
            } else {
                FreeLayouts.cardOf(cardKey)?.let { card ->
                    val cellCtx = if (cardKey == FreeLayouts.APP_CARD) {
                        cardsCtx.copy(appPackages = rowApps, appBox = boxKey, appPage = page)
                    } else cardsCtx
                    cardPainter(style, card)?.invoke(Modifier.fillMaxSize(), cellCtx)
                }
            }
        }
        if (editing) {
            // 这层透明手势区盖在真实卡片上：编辑时挡住卡片内部的按钮，同时保住
            // 行级横向滑动 —— 短滑由父级 scroll 接手，长按才进入拖拽。
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(page, boxKey, cardKey) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { startRef.value(it) },
                            onDragEnd = { endRef.value() },
                            onDragCancel = { cancelRef.value() },
                            onDrag = { change, amount ->
                                change.consume()
                                moveRef.value(amount)
                            }
                        )
                    }
            )
            if (!dragging && cardKey == FreeLayouts.APP_CARD) {
                // 行里的应用卡片也要能换应用：编辑态左上角给一个入口
                val narrow = cardW < 96.dp
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xF2364760))
                        .clickable { ScrollRowEdit.appPicker.value = boxKey }
                        .padding(
                            horizontal = if (narrow) 5.dp else 8.dp,
                            vertical = 3.dp
                        )
                ) {
                    Text(
                        text = if (narrow) "选" else "选应用",
                        color = Color.White,
                        fontSize = if (narrow) 9.5.sp else 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
            if (!dragging) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color(0xF2364760))
                        .clickable {
                            val last = rowKeys(page, boxKey).size <= 1
                            rowRemoveKey(page, boxKey, cardKey)
                            Toast.makeText(
                                ctx,
                                if (last) {
                                    "已移出「${FreeLayouts.label(cardKey)}」，空行已收起"
                                } else {
                                    "已移出「${FreeLayouts.label(cardKey)}」"
                                },
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "移出这一行",
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AddCell(
    offsetX: Float,
    offsetY: Float,
    cardW: androidx.compose.ui.unit.Dp,
    cardH: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val accent = LocalTokens.current.accent
    val target = IntOffset(offsetX.roundToInt(), offsetY.roundToInt())
    val pos by animateIntOffsetAsState(target, tween(180), label = "cardRowAdd")
    Box(
        modifier
            .offset { pos }
            .size(cardW, cardH)
            .clip(RoundedCornerShape(12.dp))
            .border(1.5.dp, accent.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
            .background(Color(0x12FFFFFF))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Rounded.Add,
            contentDescription = "往这一行加卡片",
            tint = accent,
            modifier = Modifier.size(26.dp)
        )
    }
}

@Composable
private fun DropGap(
    offsetX: Float,
    offsetY: Float,
    cardW: androidx.compose.ui.unit.Dp,
    cardH: androidx.compose.ui.unit.Dp,
    accent: Color
) {
    Box(
        Modifier
            .zIndex(4f)
            .offset {
                IntOffset(offsetX.roundToInt(), offsetY.roundToInt())
            }
            .size(cardW, cardH)
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.10f))
            .drawBehind {
                drawRoundRect(
                    color = accent.copy(alpha = 0.78f),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(7.dp.toPx(), 5.dp.toPx())
                        )
                    )
                )
            }
    )
}
