package com.example.carlauncher.ui.home

import android.widget.Toast
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import com.example.carlauncher.ui.CardLiveThumb
import com.example.carlauncher.ui.RowDropMode
import com.example.carlauncher.ui.RowTarget
import com.example.carlauncher.ui.ScrollRowEdit
import com.example.carlauncher.data.AppInfo
import com.example.carlauncher.theme.LocalTokens
import com.shanoye.uikit.AppGrid
import com.shanoye.uikit.AppGridItem
import com.shanoye.uikit.AppGridStyle
import com.example.carlauncher.ui.HomeCardPreview
import com.example.carlauncher.ui.rememberInstalledApps
import kotlin.math.roundToInt

/**
 * 首页版式编辑层。
 *
 * 为什么画在 [com.example.carlauncher.MainActivity] 里，而不是画在首页那一页里：
 * 应用容器（高德的虚拟屏）是桌面外层那一层画的，它压在页面**之上**。编辑层如果
 * 画在页面里，一进编辑就会被容器画面盖住 —— 容器那一格的框、×、缩放角全都看不见，
 * 更别说点。放在页面之上、容器之上，框才盖得住所有东西。
 *
 * 这一层只画框，不画内容：卡片和容器还是页面自己在画，两边读同一份盒子坐标，
 * 所以拖框的时候内容是跟着动的。
 *
 * 滚动卡片行是例外中的例外：里面的子卡不在这层重画，仍由运行时那排真卡片
 * 自己接手势（删除、长按拖换位、拖进拖出、左右滑），这层只负责外框、整行把手
 * 和跨行拖拽时的跟手浮层。
 */
@Composable
fun HomeLayoutOverlay(
    page: String,
    pageW: Float,
    pageH: Float,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /** 添加面板里那一格缩略图：每页传自己的（首页卡片 / 音乐卡） */
    preview: (@Composable (String, Modifier) -> Unit)? = null
) {
    val t = LocalTokens.current
    val den = LocalDensity.current
    val ctx = LocalContext.current
    val spec = PageLayouts.spec(page)
    var boxes by PageLayoutsRuntime.boxes(page)
    var adding by remember { mutableStateOf(false) }
    // 正在给哪张应用卡片挑应用（盒子 key）；null 表示没开选应用弹窗
    var appPickerFor by remember { mutableStateOf<String?>(null) }
    val accent = t.accent

    val list = boxes ?: return

    // 一面 8×4 的宫格：卡片、容器都落在格子上，拖动/缩放都以"格"为单位
    val gm = remember(pageW, pageH, den) { Grid.metrics(pageW, pageH, den.density) }

    // 进编辑先对齐一次：老版式（按比例拖的）在这里落到格线上，之后才谈"拖到第几格"
    LaunchedEffect(Unit) {
        val cur = PageLayoutsRuntime.boxes(page).value ?: return@LaunchedEffect
        val snapped = cur.map { Grid.quantize(it, gm, page) }
        if (snapped != cur) PageLayoutsRuntime.update(page, snapped)
    }

    // 退出编辑：改过就落盘。点空白和点「完成」走同一条路 ——
    // 编辑到这里算数，"反悔"交给工具条上的「重置」。
    val commit: () -> Unit = {
        if (LayoutEdit.dirty) PageLayoutsRuntime.boxes(page).value?.let { PageLayouts.save(ctx, page, it) }
        onDone()
    }

    // 进编辑时播一次"整体缩一下再回弹"。页面那层读的是同一个 pulse，
    // 所以框和卡片一起缩、一起弹回原位。
    LaunchedEffect(Unit) { LayoutEdit.playPulse() }

    // 一次只可能有一个拖动：基准盒子 + 累计位移。
    // 累计值必须拿着"没吸过的原始位移"，否则每一帧都从吸附后的位置再算，
    // 小于半个网格的移动会被原地吃掉（手指动了、框不动）。
    var dragBase by remember { mutableStateOf<FreeBox?>(null) }
    var accX by remember { mutableStateOf(0f) }
    var accY by remember { mutableStateOf(0f) }
    /** 正被拿着的那一块（长按后浮起、松手落下） */
    var liftedKey by remember { mutableStateOf<String?>(null) }
    /** 拖着一张散卡悬在滚动容器上方时：松手把这张卡收进那一行（容器 key） */
    var dropInto by remember { mutableStateOf<String?>(null) }

    /**
     * 拖到哪儿了：只有"要落到哪几格"，还没真写进 boxes。
     *
     * 跟 Launcher3 的 `mDragCell / mDragCellSpan` 是一个角色 —— 拖动过程中只更新这个
     * 目标格并画一个落位轮廓，松手时才用 [LayoutSolver] 求解并提交。以前是每帧直接
     * `moveTo` 改数据，于是压到别人身上就只是叠在一起，谁也看不见"会落到哪"。
     */
    var target by remember { mutableStateOf<Slot?>(null) }

    /**
     * 松手：把"要落到哪"交给 [LayoutSolver] 求解，能放就整批写回，放不了就原样不动
     * （块自己会弹回原位 —— 因为拖动期间 boxes 一直没被改过）。
     */
    val commitDrag: () -> Unit = {
        val cur = PageLayoutsRuntime.boxes(page).value
        val base = dragBase
        val dropKey = dropInto
        val rowTarget = ScrollRowEdit.target.value
        var handled = false
        // 拖进卡片行：松手落在某个滚动容器上、且这张卡本身能进滚动容器 → 收进那一行
        if (cur != null && base != null && dropKey != null) {
            val rowBox = cur.firstOrNull { it.key == dropKey && it.isScroll }
            if (rowBox != null) {
                val items = rowBox.items.ifEmpty { FreeLayouts.defaultItems(rowBox.horizontal) }
                handled = true
                if (items.contains(base.key)) {
                    Toast.makeText(
                        ctx, "这一行里已经有「${FreeLayouts.label(base.key)}」了", Toast.LENGTH_SHORT
                    ).show()
                } else {
                    val at = if (rowTarget != null && rowTarget.page == page &&
                        rowTarget.boxKey == rowBox.key && rowTarget.mode == RowDropMode.INSERT
                    ) rowTarget.index else items.size
                    val result = com.example.carlauncher.ui.rowInsertFromBox(
                        page = page,
                        sourceBoxKey = base.key,
                        destBoxKey = rowBox.key,
                        index = at
                    )
                    if (result == com.example.carlauncher.ui.RowDropResult.OK) {
                        Toast.makeText(
                            ctx, "已放进「${FreeLayouts.label(rowBox.key)}」", Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            ctx, "这一行里已经有「${FreeLayouts.label(base.key)}」了", Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
        val t = target
        if (!handled && cur != null && t != null) {
            val all = cur.map { Grid.slotOf(it, gm) }
            val sol = LayoutSolver.solveMove(t, all, gm, page)
            if (sol.ok) PageLayoutsRuntime.update(page, boxesOf(sol.slots, gm, cur))
        }
        dragBase = null; accX = 0f; accY = 0f; liftedKey = null; target = null; dropInto = null
        ScrollRowEdit.target.value = null
        LayoutDragVisual.clear()
    }

    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = LayoutEdit.pulse.value
                scaleX = p
                scaleY = p
            }
    ) {
        // 半透明压暗：编辑时桌面内容退成背景，框和手柄才跳出来
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x33000000))
        )

        // 点空白处 = 这一轮改完了（按生效处理）。滚动卡片行是**挖洞**的：
        // 真实卡片在自己的运行时那层接收滑动/拖动，编辑层不能在整块区域上再盖
        // 一个点击捕获器，否则一按就被判成"点空白"退出了。把页面矩形挖掉这几行
        // 以后，剩下区域仍然由这层接，滚动行里的卡则能直接操作。
        val holes = list.filter { it.isScroll }.map {
            if (it.horizontal) {
                // 横向卡片行的可视视口铺满整屏宽度，整条纵向带都让给真实卡片
                Rect(0f, it.y * pageH, pageW, it.bottom * pageH)
            } else {
                Rect(it.x * pageW, it.y * pageH, it.right * pageW, it.bottom * pageH)
            }
        }
        val catchers = remember(list, pageW, pageH) {
            complementRects(Rect(0f, 0f, pageW, pageH), holes)
        }
        catchers.forEach { r ->
            Box(
                Modifier
                    .offset { IntOffset(r.left.roundToInt(), r.top.roundToInt()) }
                    .size(
                        width = with(den) { r.width.toDp() },
                        height = with(den) { r.height.toDp() }
                    )
                    .pointerInput(r) {
                        detectTapGestures {
                            if (LayoutEdit.active.value) commit()
                        }
                    }
            )
        }

        // 宫格：把 8×4 的格线画出来，拖到第几格有据可依。
        // 画在元素之上（很淡）而不是只在缝里：这样整面内容区都是同一张网格，
        // 卡片压在上面也不会把"格"切断。
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(4f)
                .drawBehind {
                    val line = Color.White.copy(alpha = 0.09f)
                    val stroke = 1f
                    val x0 = Grid.unitLeft(0, gm)
                    val y0 = Grid.unitTop(0, gm)
                    val totalW = Grid.unitSpanW(gm.unitsX, gm)
                    val totalH = Grid.unitSpanH(gm.unitsY, gm)
                    // 只画整格线（偶数单位）；半格吸附照旧生效，只是不画出来
                    for (u in 1 until gm.unitsX step Grid.SUB) {
                        val x = Grid.unitLeft(u, gm) - gm.gap / 2f
                        drawLine(line, Offset(x, y0), Offset(x, y0 + totalH), strokeWidth = stroke)
                    }
                    for (u in 1 until gm.unitsY step Grid.SUB) {
                        val y = Grid.unitTop(u, gm) - gm.gap / 2f
                        drawLine(line, Offset(x0, y), Offset(x0 + totalW, y), strokeWidth = stroke)
                    }
                }
        )

        // 落位轮廓：手指下面是哪几格，先画出来再松手。
        // 对应 Launcher3 的 mDragOutlines —— 没有它，用户只能靠松手后的结果猜落点。
        val tgt = target
        if (tgt != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(6f)
                    .drawBehind {
                        val gx = Grid.unitLeft(tgt.col, gm)
                        val gy = Grid.unitTop(tgt.row, gm)
                        val gw = Grid.unitSpanW(tgt.cols, gm)
                        val gh = Grid.unitSpanH(tgt.rows, gm)
                        drawRoundRect(
                            color = accent.copy(alpha = 0.16f),
                            topLeft = Offset(gx, gy),
                            size = Size(gw, gh),
                            cornerRadius = CornerRadius(18f, 18f)
                        )
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.9f),
                            topLeft = Offset(gx, gy),
                            size = Size(gw, gh),
                            cornerRadius = CornerRadius(18f, 18f),
                            style = Stroke(
                                width = 2.5f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 6f))
                            )
                        )
                    }
            )
        }

        list.forEach { b ->
            val x = b.x * pageW
            val y = b.y * pageH
            val w = b.w * pageW
            val h = b.h * pageH
            val lifted = liftedKey == b.key
            // 位置和尺寸都补间：交换的时候两块是"换过去"，不是瞬移。
            // 150ms 是照着 Launcher3 的 REORDER_ANIMATION_DURATION 取的。
            // 正被拿着的那块不吃补间 —— 它得跟手。
            val animPos by animateIntOffsetAsState(
                IntOffset(x.roundToInt(), y.roundToInt()), tween(150), label = "pos"
            )
            val animW by animateDpAsState(with(den) { w.toDp() }, tween(150), label = "w")
            val animH by animateDpAsState(with(den) { h.toDp() }, tween(150), label = "h")
            Box(
                Modifier
                    .offset {
                        if (lifted) IntOffset(x.roundToInt(), y.roundToInt()) else animPos
                    }
                    .size(width = animW, height = animH)
                    .zIndex(if (lifted) 5f else 2f)
                    // 长按拿起来的块整体放大一点点：手底下的东西"浮"上来，
                    // 别的框退到下面，才分得清在拖哪一块。
                    // 拖动期间这里只是位移，boxes 一直没动，松手才求解。
                    .graphicsLayer {
                        if (lifted) {
                            translationX = accX * pageW
                            translationY = accY * pageH
                            scaleX = 1.02f
                            scaleY = 1.02f
                        }
                    }
                    .drawBehind {
                        val corner = CornerRadius(18f, 18f)
                        // 编辑态不显示应用画面：虚拟屏是画在页面**上面**的一层，
                        // 只要它还在，拖卡片进容器区域就会被整块盖掉，只看得到虚线框，
                        // 根本判断不了位置。所以这里直接铺不透明底，把容器画面遮住，
                        // 容器还剩多大一块，看边框就够了。
                        if (lifted) {
                            // 浮起：一层投影 + 更实的底，视觉上离开页面
                            drawRoundRect(
                                color = Color(0x66000000),
                                topLeft = Offset(0f, 8f),
                                size = Size(size.width, size.height),
                                cornerRadius = corner
                            )
                        }
                        drawRoundRect(
                            color = when {
                                // 滚动行现在直接显示运行时那排真卡片：编辑层不能再
                                // 铺一块实底把卡片盖掉，否则"在卡片本身上编辑"就无从谈起。
                                b.isScroll -> if (lifted) accent.copy(alpha = 0.06f) else Color.Transparent
                                lifted -> PlateSolid
                                b.isPane() -> PlateSolid
                                else -> Color.White.copy(alpha = 0.10f)
                            },
                            cornerRadius = corner
                        )
                        drawRoundRect(
                            color = accent,
                            cornerRadius = corner,
                            style = Stroke(
                                width = if (lifted) 2.5f else 2f,
                                // 拿起来的块用实线，剩下的都是用虚线画的可放置位
                                pathEffect = if (lifted) null
                                else PathEffect.dashPathEffect(floatArrayOf(10f, 7f))
                            )
                        )
                    }
                    // 滚动容器：里面那排卡由运行时的 ScrollCardsCard 直接接手势
                    // （能滑、能删、能拖进拖出），拖整行交给浮在上沿的标题条 ——
                    // 这里不再给整块挂手势，否则一按就"拿起整块"，子卡根本碰不到。
                    .then(
                        if (b.isScroll) Modifier
                        else Modifier
                            // 点这一块算不算"点空白"：
                            //   - 卡片：算交互区，点它不退出（上面有 × 和缩放手柄，退出了就点不到）
                            //   - 容器：编辑态它只是块遮板、不显示任何内容，点它跟点空白没区别，
                            //     所以照样按"改完了、生效"处理。
                            .pointerInput(b.key, b.isPane()) {
                                detectTapGestures(onTap = { if (b.isPane()) commit() })
                            }
                            // 整块可拖：长按拿起来再移动
                            .pointerInput(b.key, pageW, pageH) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        dragBase = PageLayoutsRuntime.boxes(page).value
                                            ?.firstOrNull { it.key == b.key }
                                        accX = 0f
                                        accY = 0f
                                        liftedKey = b.key
                                        dropInto = null
                                        LayoutDragVisual.start(b.key)
                                    },
                                    onDragEnd = {
                                        // 松手才求解：能放就放（必要时跟挡路的换位），放不了就弹回原位
                                        commitDrag()
                                    },
                                    onDragCancel = {
                                        dragBase = null; accX = 0f; accY = 0f
                                        liftedKey = null; target = null; dropInto = null
                                        ScrollRowEdit.target.value = null
                                        LayoutDragVisual.clear()
                                    }
                                ) { change, drag ->
                                    change.consume()
                                    val base = dragBase ?: return@detectDragGesturesAfterLongPress
                                    accX += drag.x / pageW
                                    accY += drag.y / pageH
                                    // 页面里的真卡片/滚动行跟着边框一起动，不能只有编辑框在走
                                    LayoutDragVisual.move(accX, accY)
                                    // 目标格按"这一块的中心"算。用左上角的话，拖一张大卡片时
                                    // 手指在卡片中间，落点是偏的（差半张卡）。
                                    val c = Grid.unitsOf(base, gm)
                                    val cx = (base.x + accX + base.w / 2f) * pageW
                                    val cy = (base.y + accY + base.h / 2f) * pageH
                                    // 拖进卡片行：卡片悬在某个滚动容器上方、且它本身能进滚动容器
                                    // → 松手就收进那一行，不再按格子求解落位
                                    val hitRow = if (FreeLayouts.SCROLL_ITEMS.contains(b.key)) {
                                        list.firstOrNull {
                                            it.isScroll &&
                                                (if (it.horizontal) {
                                                    cy >= it.y * pageH && cy <= (it.y + it.h) * pageH
                                                } else {
                                                    cx >= it.x * pageW && cx <= (it.x + it.w) * pageW &&
                                                        cy >= it.y * pageH && cy <= (it.y + it.h) * pageH
                                                })
                                        }
                                    } else null
                                    dropInto = hitRow?.key
                                    // 给目标行一个插入位置：运行时的行会在两张卡之间画一根
                                    // 竖线，松手时也按这个位置插进去，而不是永远追加到末尾。
                                    ScrollRowEdit.target.value = if (hitRow != null) {
                                        val g = ScrollRowEdit.row(page, hitRow.key)
                                        val rowItems = hitRow.items.ifEmpty {
                                            FreeLayouts.defaultItems(hitRow.horizontal)
                                        }
                                        RowTarget(
                                            page = page,
                                            boxKey = hitRow.key,
                                            index = g?.insertIndex(cx, cy) ?: rowItems.size,
                                            mode = RowDropMode.INSERT,
                                            allowed = !rowItems.contains(b.key)
                                        )
                                    } else null
                                    target = if (hitRow != null) null else {
                                        val col = Grid.colAt(cx - Grid.unitSpanW(c[2], gm) / 2f, gm)
                                        val row0 = Grid.rowAt(cy - Grid.unitSpanH(c[3], gm) / 2f, gm)
                                        Slot(b.key, col, row0, c[2], c[3]).clampToBounds(gm, page)
                                    }
                                }
                            }
                    )
            ) {
                // 左上角：名称 + 删除。容器和卡片都能删 —— 删容器就等于"我现在
                // 不想让应用占这一格"，空了再从「添加」里拿回来。
                // 滚动容器的标题浮在框的上沿外面：框里整块地方要留给真实卡片。
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .then(
                            if (b.isScroll && !lifted) Modifier.offset(y = (-27).dp)
                            else Modifier
                        )
                        // 滚动容器整行搬运：按住标题条长按拖。箱子里那排子卡自己要用
                        // 手势（滑动、长按换位），所以整行不能挂在框上
                        .then(
                            if (b.isScroll) Modifier.pointerInput(b.key, pageW, pageH) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        dragBase = PageLayoutsRuntime.boxes(page).value
                                            ?.firstOrNull { it.key == b.key }
                                        accX = 0f; accY = 0f; liftedKey = b.key; dropInto = null
                                        ScrollRowEdit.target.value = null
                                        LayoutDragVisual.start(b.key)
                                    },
                                    onDragEnd = { commitDrag() },
                                    onDragCancel = {
                                        dragBase = null; accX = 0f; accY = 0f
                                        liftedKey = null; target = null; dropInto = null
                                        ScrollRowEdit.target.value = null
                                        LayoutDragVisual.clear()
                                    }
                                ) { change, drag ->
                                    change.consume()
                                    val base = dragBase ?: return@detectDragGesturesAfterLongPress
                                    accX += drag.x / pageW
                                    accY += drag.y / pageH
                                    LayoutDragVisual.move(accX, accY)
                                    val c = Grid.unitsOf(base, gm)
                                    val cx = (base.x + accX + base.w / 2f) * pageW
                                    val cy = (base.y + accY + base.h / 2f) * pageH
                                    val col = Grid.colAt(cx - Grid.unitSpanW(c[2], gm) / 2f, gm)
                                    val r0 = Grid.rowAt(cy - Grid.unitSpanH(c[3], gm) / 2f, gm)
                                    target = Slot(b.key, col, r0, c[2], c[3]).clampToBounds(gm, page)
                                }
                            } else Modifier
                        )
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color(0xF2364760))
                            .clickable {
                                val cur = PageLayoutsRuntime.boxes(page).value ?: return@clickable
                                PageLayoutsRuntime.update(page, cur.filterNot { it.key == b.key })
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "移除",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    val narrowAppChip = b.key == FreeLayouts.APP_CARD && w / den.density < 96f
                    Spacer(Modifier.width(if (narrowAppChip) 3.dp else 6.dp))
                    if (b.key == FreeLayouts.APP_CARD) {
                        // 应用卡片：标题条直接当"选应用"入口。窄到一格时只留一个「选」字，
                        // 否则四个字加按钮会撑破 58dp 宽的格子、竖着折行
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xF2364760))
                                .clickable { appPickerFor = b.key }
                                .padding(
                                    horizontal = if (narrowAppChip) 4.dp else 7.dp,
                                    vertical = if (narrowAppChip) 3.dp else 4.dp
                                )
                        ) {
                            Text(
                                text = if (narrowAppChip) "选" else "选应用",
                                color = Color.White,
                                fontSize = if (narrowAppChip) 9.5.sp else 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    } else {
                        Text(
                            // 滚动容器的子卡在下面能直接编辑，按住这一行(标签处)拖的才是整行
                            text = if (b.isScroll) FreeLayouts.label(b.key) + " · 按住此处移动整行"
                            else FreeLayouts.label(b.key),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xF2364760))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                // 容器格：画面被遮住了，用一行说明标出"这块是应用容器"。
                // 文案贴在左上角而不是居中：卡片拖进容器区域时会盖住中间，
                // 居中的话那行字看起来像是写在卡片里的
                if (b.isPane()) {
                    Text(
                        text = "应用容器 · 编辑时不显示画面",
                        color = Color.White.copy(alpha = 0.42f),
                        fontSize = 11.sp,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 14.dp, top = 34.dp)
                    )
                }

                // 有卡片正被拖在这一行上方：整块高亮 + 提示，松手就把它收进来。
                // 运行时行内拖别行卡片过来时，目标状态也在这里同步亮一下。
                val rowDrop = ScrollRowEdit.target.value
                val insertHere = rowDrop != null &&
                    rowDrop.page == page && rowDrop.boxKey == b.key &&
                    rowDrop.mode == RowDropMode.INSERT && rowDrop.allowed
                if (dropInto == b.key || insertHere) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(18.dp))
                            .background(accent.copy(alpha = 0.22f))
                            .border(2.5.dp, accent, RoundedCornerShape(18.dp))
                            .zIndex(4f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "松手放进这一行",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(accent.copy(alpha = 0.94f))
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }

                // 右下角：缩放手柄。只改 w/h，左上角不动（从右下角往外拉最直观）
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(2.dp)
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(accent)
                        .pointerInput(b.key, pageW, pageH) {
                            detectDragGestures(
                                onDragStart = {
                                    dragBase = PageLayoutsRuntime.boxes(page).value
                                        ?.firstOrNull { it.key == b.key }
                                    accX = 0f
                                    accY = 0f
                                },
                                onDragEnd = {
                                    dragBase = null; accX = 0f; accY = 0f
                                },
                                onDragCancel = { dragBase = null; accX = 0f; accY = 0f }
                            ) { change, drag ->
                                change.consume()
                                val base = dragBase ?: return@detectDragGestures
                                accX += drag.x / pageW
                                accY += drag.y / pageH
                                // 大小按半格单位改，压住别人就顶住不再长（solveResize 会
                                // 从目标尺寸往下收，第一个不冲突的尺寸就是结果）。
                                // 下限由 Grid.minUnits 管（卡片最小 2×1，容器最小 3×3）。
                                val c = Grid.unitsOf(base, gm)
                                val cw = Grid.colsAt((base.w + accX) * pageW, gm)
                                val rh = Grid.rowsAt((base.h + accY) * pageH, gm)
                                val cur = PageLayoutsRuntime.boxes(page).value
                                    ?: return@detectDragGestures
                                val all = cur.map { Grid.slotOf(it, gm) }
                                val want = Slot(b.key, c[0], c[1], cw, rh).clampToBounds(gm, page)
                                val sol = LayoutSolver.solveResize(want, all, gm, page)
                                if (sol.ok) {
                                    PageLayoutsRuntime.update(page, boxesOf(sol.slots, gm, cur))
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.OpenInFull,
                        contentDescription = "缩放",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }

        // 行内卡片被拿起来时，真正的卡片由运行时那层暂时隐藏，这里画一张跟手的
        // 同款卡片。它必须放在整页最上层（容器画面之上），否则拖出行的瞬间会被
        // 行自己的 clipToBounds 裁掉，看起来像卡片"被吞了"。
        RowDragGhost(page)

        // 工具条：加元素、完成。放在**底部居中**而不是顶部 ——
        // 顶部那一条正好压着上排元素左上角的 ×，"删掉这块"就点不到了（实测过）。
        // 底部元素的手柄在它自己右下角，跟这条不打架。
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 6.dp)
                .clip(RoundedCornerShape(50))
                .background(Color(0xF22A3440))
                .border(1.dp, accent.copy(alpha = 0.8f), RoundedCornerShape(50))
                .padding(horizontal = 6.dp, vertical = 5.dp)
                .zIndex(9f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "布局编辑",
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 11.sp,
                modifier = Modifier.padding(start = 8.dp)
            )
            PillButton("添加元素", accent, filled = false) { adding = true }
            // 重新开始：这一轮拖的、缩的、加的、删的全部还原，人还留在编辑里
            PillButton("重置", accent, filled = false) { LayoutEdit.reset() }
            // 退回这一页的默认摆法：设置里那条"恢复主题版式"是恢复所有页，
            // 只想收拾当前这一页时点这里，不用为了一页把三页全清掉。
            PillButton("本页复原", accent, filled = false) {
                LayoutEdit.restoreDefault(
                    ctx = ctx,
                    page = page,
                    pageW = pageW,
                    pageH = pageH,
                    density = den.density,
                    compact = pageW / den.density < 700f
                )
            }
            PillButton("完成", accent, filled = true) { commit() }
        }
    }

    if (adding) {
        AddElementDialog(
            spec = spec,
            preview = preview,
            // 盒子的身份是 key：已经在页面里、或者已经收在某个滚动行里的卡，
            // 都不再作为独立元素重复添加。
            existing = list.map { it.key }.toSet() + list
                .filter { it.isScroll }
                .flatMap { it.items.ifEmpty { FreeLayouts.defaultItems(it.horizontal) } },
            onPick = { key ->
                val cur = PageLayoutsRuntime.boxes(page).value.orEmpty()
                val spot = placeFor(key, page, cur, gm)
                if (spot != null) {
                    PageLayoutsRuntime.update(page, cur + spot)
                    // 新加的应用卡片是空的：紧接着把选应用弹窗打开，不用再多点一步
                    if (key == FreeLayouts.APP_CARD) appPickerFor = key
                } else {
                    // 格子真满了：不是"加了看不见"，是加不进去，得说清楚
                    Toast.makeText(ctx, "这一页没有空位了，先移除一个元素", Toast.LENGTH_SHORT).show()
                }
                adding = false
            },
            onDismiss = { adding = false }
        )
    }

    // 应用卡片：挑应用 / 调整已有选择
    val appPickerKey = appPickerFor
    val appPickerBox = appPickerKey?.let { k -> list.firstOrNull { it.key == k && it.key == FreeLayouts.APP_CARD } }
    if (appPickerBox != null) {
        AppCardPickerDialog(
            initial = appPickerBox.apps,
            onCommit = { picked ->
                val cur = PageLayoutsRuntime.boxes(page).value.orEmpty()
                PageLayoutsRuntime.update(
                    page,
                    cur.map { if (it.key == appPickerKey) it.copy(apps = picked) else it }
                )
                appPickerFor = null
            },
            onDismiss = { appPickerFor = null }
        )
    }

    // 应用卡片在滚动容器里：选应用弹窗挂在行上，选择存到该行的 apps
    val rowAppPickerKey = ScrollRowEdit.appPicker.value
    val rowAppPickerBox = rowAppPickerKey?.let { k ->
        list.firstOrNull { it.key == k && it.isScroll }
    }
    if (rowAppPickerBox != null) {
        AppCardPickerDialog(
            initial = rowAppPickerBox.apps,
            onCommit = { picked ->
                val cur = PageLayoutsRuntime.boxes(page).value.orEmpty()
                PageLayoutsRuntime.update(
                    page,
                    cur.map {
                        if (it.key == rowAppPickerKey && it.isScroll) it.copy(apps = picked)
                        else it
                    }
                )
                ScrollRowEdit.appPicker.value = null
            },
            onDismiss = { ScrollRowEdit.appPicker.value = null }
        )
    }

    // 滚动容器的"往这一行加卡片"面板。状态挂在 ScrollRowEdit 上：入口是运行时
    // 那排卡片末尾的 "+"，面板还是画在编辑层（这一层知道页面的预览）。
    val pickBox = ScrollRowEdit.picker.value?.let { k ->
        list.firstOrNull { it.key == k && it.isScroll }
    }
    if (pickBox != null) {
        val keys = pickBox.items.ifEmpty { FreeLayouts.defaultItems(pickBox.horizontal) }
        ScrollItemPicker(
            preview = preview,
            existing = list.map { it.key }.toSet() + keys,
            onPick = { k ->
                val added = com.example.carlauncher.ui.rowAddKey(page, pickBox.key, k)
                if (!added) {
                    Toast.makeText(
                        ctx,
                        "「${FreeLayouts.label(k)}」已经在这一页了",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                ScrollRowEdit.picker.value = null
                // 刚往行里加的是应用卡片：直接接着让用户挑应用
                if (added && k == FreeLayouts.APP_CARD) {
                    ScrollRowEdit.appPicker.value = pickBox.key
                }
            },
            onDismiss = { ScrollRowEdit.picker.value = null }
        )
    }
}

/** 滚动容器加卡面板：列出还没在里面的子卡，带真卡片缩略图，点一下加进去 */
@Composable
private fun ScrollItemPicker(
    preview: (@Composable (String, Modifier) -> Unit)?,
    existing: Set<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val style = HomeStyleRuntime.style.value
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF2141A24))
                .padding(18.dp)
        ) {
            Text(
                text = "往这一行加卡片",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "挑一张加进去；之后长按拖动换位、点右上角 × 移出，拖出这一行会变成独立卡片",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                val rowPickKeys = (FreeLayouts.SCROLL_ITEMS +
                    com.example.carlauncher.plugin.CardPlugins.enabledKeys()).distinct()
                rowPickKeys.forEach { key ->
                    val already = existing.contains(key)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(88.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (already) Color(0x0DFFFFFF) else Color(0x1AFFFFFF))
                            .clickable {
                                if (already) {
                                    Toast.makeText(
                                        ctx,
                                        "「${FreeLayouts.label(key)}」已经在这一页了",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    onPick(key)
                                }
                            }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val thumbMod = Modifier
                            .size(width = 150.dp, height = 72.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .graphicsLayer { alpha = if (already) 0.45f else 1f }
                        if (preview != null) {
                            preview(key, thumbMod)
                        } else {
                            HomeCardPreview(key = key, style = style, compact = true, modifier = thumbMod)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = FreeLayouts.label(key),
                                color = if (already) Color.White.copy(alpha = 0.55f) else Color.White,
                                fontSize = 14.sp
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = FreeLayouts.hint(key),
                                color = Color.White.copy(alpha = 0.42f),
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (already) {
                            Text(
                                text = "已存在",
                                color = Color.White.copy(alpha = 0.38f),
                                fontSize = 11.sp
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Add,
                                contentDescription = null,
                                tint = t.accent.copy(alpha = 0.9f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier
                    .align(Alignment.End)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text("关闭", color = t.accent, fontSize = 13.sp)
            }
        }
    }
}

/** 应用卡片选应用弹窗：多选，按选择顺序排；点已完成写回盒子 */
@Composable
internal fun AppCardPickerDialog(
    initial: List<String>,
    onCommit: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val t = LocalTokens.current
    val apps = rememberInstalledApps()
    var picked by remember(initial) { mutableStateOf(initial) }
    val scrollState = rememberScrollState()
    val pickedStyle = AppGridStyle(
        tileBg = t.accent.copy(alpha = 0.18f),
        selectedBg = t.accent.copy(alpha = 0.18f),
        textColor = Color.White,
        selectedTextColor = Color.White,
        mutedTextColor = Color.White.copy(alpha = 0.6f),
        accent = t.accent,
        onAccent = t.onAccent,
        fallbackBg = Color(0x22FFFFFF),
        tileHeight = 96.dp,
        iconSize = 42.dp,
        labelSize = 12.sp,
        minTileWidth = 118.dp
    )
    val moreStyle = AppGridStyle(
        tileBg = Color(0x1AFFFFFF),
        selectedBg = Color(0x1AFFFFFF),
        textColor = Color.White.copy(alpha = 0.86f),
        selectedTextColor = Color.White.copy(alpha = 0.86f),
        mutedTextColor = Color.White.copy(alpha = 0.5f),
        accent = t.accent,
        onAccent = t.onAccent,
        fallbackBg = Color(0x22FFFFFF),
        tileHeight = 96.dp,
        iconSize = 38.dp,
        labelSize = 12.sp,
        minTileWidth = 118.dp
    )
    Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier
                .width(700.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF2141A24))
                .padding(18.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "选择应用",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "点一下添加或移除；上方已选应用按住图标拖动，即可调整卡片里的先后顺序",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "${picked.size} 个",
                    color = t.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 450.dp)
                    .verticalScroll(scrollState)
            ) {
                when {
                    apps == null -> Box(
                        Modifier.fillMaxWidth().height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("正在读取应用…", color = Color.White.copy(alpha = 0.55f), fontSize = 14.sp)
                    }
                    apps.isEmpty() -> Box(
                        Modifier.fillMaxWidth().height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("没有读到可启动的应用", color = Color.White.copy(alpha = 0.55f), fontSize = 14.sp)
                    }
                    else -> {
                        val byPkg = remember(apps) { apps.associateBy { it.packageName } }
                        val pickedApps = remember(apps, picked) { picked.mapNotNull { byPkg[it] } }
                        val restApps = remember(apps, picked) { apps.filter { it.packageName !in picked } }
                        if (pickedApps.isNotEmpty()) {
                            Text(
                                text = "已选应用 · ${pickedApps.size} 个（按住图标拖动排序）",
                                color = t.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 2.dp, bottom = 6.dp)
                            )
                            AppGrid(
                                items = pickedApps.mapIndexed { idx, app ->
                                    AppGridItem(
                                        key = app.packageName,
                                        label = app.label,
                                        icon = app.icon,
                                        selected = true,
                                        badge = "${idx + 1}",
                                        badgeAtStart = true
                                    )
                                },
                                style = pickedStyle,
                                lazy = false,
                                onItemClick = { item ->
                                    picked = picked.filterNot { it == item.key }
                                },
                                onMove = { from, to ->
                                    val keys = pickedApps.map { it.packageName }.toMutableList()
                                    if (from in keys.indices && to in keys.indices && from != to) {
                                        val moved = keys.removeAt(from)
                                        keys.add(to, moved)
                                        val extras = picked.filter { it !in keys }
                                        picked = keys + extras
                                    }
                                }
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        if (restApps.isNotEmpty()) {
                            Text(
                                text = if (pickedApps.isEmpty()) "全部应用" else "更多应用",
                                color = Color.White.copy(alpha = 0.6f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 2.dp, bottom = 6.dp)
                            )
                            AppGrid(
                                items = restApps.map { app ->
                                    AppGridItem(
                                        key = app.packageName,
                                        label = app.label,
                                        icon = app.icon
                                    )
                                },
                                style = moreStyle,
                                lazy = false,
                                onItemClick = { item -> picked = picked + item.key }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "清空",
                    color = if (picked.isEmpty()) Color.White.copy(alpha = 0.25f)
                    else Color.White.copy(alpha = 0.72f),
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = picked.isNotEmpty()) { picked = emptyList() }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "取消",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.accent)
                        .clickable {
                            val allowed = apps?.map { it.packageName }?.toSet()
                            val finalPicked = if (allowed == null) picked
                            else picked.filter { it in allowed }
                            onCommit(finalPicked.distinct())
                        }
                        .padding(horizontal = 18.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "完成",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun PillButton(
    text: String,
    accent: Color,
    filled: Boolean,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) accent else Color(0x22FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text = text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

/** 容器格的遮板底色：和桌面夜间底同一调子，不抢眼但足够挡住应用画面 */
private val PlateSolid = Color(0xFF0E141B)

private fun FreeBox.isPane(): Boolean = key == FreeLayouts.PANE

/**
 * 新元素落哪儿：从默认格数（容器 5×4、卡片 3×2 / 3×1）往下退，找第一块放得下的地方。
 *
 * 这里跟「拖动」用同一张占用表，所以加进来的元素不会跟已有的撞上；
 * 返回 null 表示首页确实满了（8×4 = 32 格，5 个元素就可能塞满）。
 */
private fun placeFor(key: String, page: String, existing: List<FreeBox>, m: Grid.Metrics): FreeBox? {
    if (com.example.carlauncher.plugin.PluginProtocol.isStatusOnly(key)) return null
    // defaultSpans 写的是整格，这里换成半格单位再交给求解器
    val cells = defaultSpans(key, page)
    val wanted = cells.first * Grid.SUB to cells.second * Grid.SUB
    val all = existing.map { Grid.slotOf(it, m) }
    val slot = LayoutSolver.place(key, wanted.first, wanted.second, all, m, page) ?: return null
    val box = Grid.boxOf(slot, m)
    // 滚动容器一进来就带几张卡：空的横条看不出它是"能滑的一行"
    return if (key == FreeLayouts.ROW || key == FreeLayouts.COL) {
        box.copy(items = FreeLayouts.defaultItems(key == FreeLayouts.ROW))
    } else box
}

/**
 * 各类元素默认占几格（按 13×6 的内容区算：容器 8 列 = 六成宽，卡片 5 列）。
 *
 * 同一个 key 在不同页可以有不同默认 —— 音乐页的歌词要占大半屏，首页的歌词卡
 * 只是一条。默认值只影响"第一次加进来多大"，之后用户拖成什么样就存什么样。
 */
private fun defaultSpans(key: String, page: String): Pair<Int, Int> {
    // 插件卡自己声明默认格数；插件卸了也按缓存的清单给，落位不会跳
    if (com.example.carlauncher.plugin.PluginProtocol.isPluginKey(key)) {
        return com.example.carlauncher.plugin.CardPlugins.defaultSpans(key)
    }
    // 应用卡片默认 2×2（四个应用位），最小仍可缩到一格
    if (key == FreeLayouts.APP_CARD) return 2 to 2
    return when (page) {
        PageLayouts.MUSIC -> when (key) {
            // 音乐页默认两块：左边音乐卡、右边歌词卡。加回来的时候照这个尺寸给，
            // 免得"删掉再添加"变成一张 4×3 的小卡贴在角落。
            "music" -> 5 to 6
            "lyrics" -> 8 to 6
            else -> Grid.minSpans(key)
        }
        PageLayouts.APPS -> when (key) {
            "apps" -> 13 to 6
            else -> Grid.minSpans(key)
        }
        else -> when (key) {
            FreeLayouts.PANE -> 8 to 6
            // 滚动容器：横滑给一整条（8 列 × 2 行），纵滑给一竖条（4 列 × 5 行）
            FreeLayouts.ROW -> 8 to 2
            FreeLayouts.COL -> 4 to 5
            FreeLayouts.CLOCK -> 3 to 2
            "nav" -> 5 to 2
            "nav_mini" -> 4 to 2
            "weather" -> 5 to 2
            "music" -> 5 to 2
            "lyrics" -> 5 to 2
            "apps" -> 5 to 3
            "quick" -> 5 to 2
            else -> Grid.minSpans(key)
        }
    }
}

@Composable
private fun AddElementDialog(
    spec: PageLayoutSpec,
    preview: (@Composable (String, Modifier) -> Unit)?,
    existing: Set<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    // 预览要和页面现在这套外观一致，所以取的是渲染时记下来的那张卡片集
    val style = HomeStyleRuntime.style.value
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(480.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF2141A24))
                .padding(18.dp)
        ) {
            Text(
                text = "添加到这一页",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "下面是它现在的样子，挑一个加进来；加进去还能拖、能缩",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 448.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // 原生元素在前，插件声明的卡接在后面；插件没装时这一段就是空的
                val pluginKeys = com.example.carlauncher.plugin.CardPlugins.enabledKeys()
                (spec.catalog + pluginKeys).distinct().forEach { key ->
                    val already = existing.contains(key)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(100.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (already) Color(0x0DFFFFFF) else Color(0x1AFFFFFF))
                            .clickable {
                                if (already) {
                                    Toast.makeText(
                                        ctx,
                                        "${spec.label(key)}已经在这一页了",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    onPick(key)
                                }
                            }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (preview != null) {
                            preview(
                                key,
                                Modifier
                                    .size(width = 164.dp, height = 92.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .graphicsLayer { alpha = if (already) 0.45f else 1f }
                            )
                        } else {
                            HomeCardPreview(
                                key = key,
                                style = style,
                                compact = true,
                                modifier = Modifier
                                    .size(width = 164.dp, height = 92.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .graphicsLayer { alpha = if (already) 0.45f else 1f }
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = spec.label(key),
                                color = if (already) Color.White.copy(alpha = 0.55f) else Color.White,
                                fontSize = 14.sp
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = spec.hint(key),
                                color = Color.White.copy(alpha = 0.42f),
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (already) {
                            Text(
                                text = "已在这一页",
                                color = Color.White.copy(alpha = 0.38f),
                                fontSize = 11.sp
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Add,
                                contentDescription = null,
                                tint = t.accent.copy(alpha = 0.9f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier
                    .align(Alignment.End)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text("关闭", color = t.accent, fontSize = 13.sp)
            }
        }
    }
}

/**
 * 求解结果 → 盒子列表，**把滚动容器的子卡列表接回去**。
 *
 * [Slot] 里只有格位，没有 items。以前这里是 `sol.slots.map { Grid.boxOf(it, gm) }`，
 * 于是每次拖动或缩放保存之后，横滑行的子卡都被清空，重开桌面就悄悄回落到
 * 默认子卡（用户看到的是"我那一排卡自己变成别的卡了"）。
 * 按 key 从旧数据里把 items 找回来即可 —— 同一页里同 key 只会有一个滚动容器。
 */
private fun boxesOf(
    slots: List<Slot>,
    gm: Grid.Metrics,
    old: List<FreeBox>
): List<FreeBox> = slots.map { s ->
    var b = Grid.boxOf(s, gm)
    val oldBox = old.firstOrNull { it.key == s.key }
    if (oldBox != null) {
        // 滚动容器的子卡列表、应用卡片选中的应用都不在格位里，重建时要按 key 接回来
        if (oldBox.items.isNotEmpty()) b = b.copy(items = oldBox.items)
        if (oldBox.apps.isNotEmpty()) b = b.copy(apps = oldBox.apps)
    }
    b
}

/** 行内卡片拖动时的跟手浮层；单独成一个 Composable，拖动时只重组它自己 */
@Composable
private fun RowDragGhost(page: String) {
    val rowDrag = ScrollRowEdit.dragged.value ?: return
    if (rowDrag.page != page) return
    val den = LocalDensity.current
    Box(
        Modifier
            .offset {
                IntOffset(rowDrag.ghostX.roundToInt(), rowDrag.ghostY.roundToInt())
            }
            .size(
                width = with(den) { rowDrag.cardW.toDp() },
                height = with(den) { rowDrag.cardH.toDp() }
            )
            .zIndex(8f)
            .graphicsLayer {
                scaleX = 1.03f
                scaleY = 1.03f
                alpha = 0.97f
            }
            .drawBehind {
                drawRoundRect(
                    color = Color(0x55000000),
                    topLeft = Offset(0f, 7.dp.toPx()),
                    size = Size(size.width, size.height),
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
                )
            }
            .clip(RoundedCornerShape(12.dp))
    ) {
        CardLiveThumb(
            key = rowDrag.key,
            style = rowDrag.style,
            compact = rowDrag.compact,
            modifier = Modifier.fillMaxSize(),
            appPackages = rowDrag.appPackages
        )
    }
}

/**
 * 页面矩形减去若干"让给运行时交互"的洞，返回剩下需要接点击的矩形。
 *
 * 先按所有洞的左右边把页面切成竖条，再在每条里扣掉被洞盖住的 y 段。
 * 洞只有滚动行，数量个位数，直接算就行；这样做是为了不把"点空白完成"
 * 做成全屏覆盖层 —— 那层会把真实卡片的滑动和拖动手势全部截走。
 */
private fun complementRects(bounds: Rect, holes: List<Rect>): List<Rect> {
    if (holes.isEmpty()) return listOf(bounds)
    val clipped = holes.mapNotNull { h ->
        val l = maxOf(bounds.left, h.left)
        val t = maxOf(bounds.top, h.top)
        val r = minOf(bounds.right, h.right)
        val b = minOf(bounds.bottom, h.bottom)
        if (r > l && b > t) Rect(l, t, r, b) else null
    }
    if (clipped.isEmpty()) return listOf(bounds)

    val xs = ArrayList<Float>()
    xs += bounds.left
    xs += bounds.right
    clipped.forEach {
        xs += it.left
        xs += it.right
    }
    val sorted = xs.distinct().sorted()
    val out = ArrayList<Rect>()
    for (i in 0 until sorted.size - 1) {
        val x0 = sorted[i]
        val x1 = sorted[i + 1]
        if (x1 - x0 < 0.5f) continue
        val blocked = clipped
            .filter { it.left < x1 && it.right > x0 }
            .map {
                maxOf(bounds.top, it.top) to minOf(bounds.bottom, it.bottom)
            }
            .filter { it.second > it.first }
            .sortedBy { it.first }
        var y = bounds.top
        blocked.forEach { (a, b) ->
            if (a > y) out += Rect(x0, y, x1, a)
            y = maxOf(y, b)
        }
        if (y < bounds.bottom) out += Rect(x0, y, x1, bounds.bottom)
    }
    return out
}
