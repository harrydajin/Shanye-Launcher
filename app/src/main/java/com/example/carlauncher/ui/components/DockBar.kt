package com.example.carlauncher.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.zIndex
import com.example.carlauncher.data.DockKind
import com.example.carlauncher.data.DockLayout
import com.example.carlauncher.data.DockSlot
import com.example.carlauncher.data.DockZone
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.bottomBarBrush
import com.example.carlauncher.theme.dayNight
import com.example.carlauncher.theme.themeShapes
import com.example.carlauncher.ui.anim.rememberPressPulse
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** 底栏里的一项（应用图标 + 名字） */
data class RunningChip(
    val pkg: String,
    val label: String,
    val icon: ImageBitmap?,
)

/** 底栏上被点中的是哪个常驻页 */
object DockKey {
    const val HOME = "home"
    const val MUSIC = "music"
    const val APPS = "apps"
    const val SETTINGS = "settings"
}

private val BarDim = Color(0xB3FFFFFF)

/** 编辑态虚线框往外扩多少：贴着格子但不压住图标 */
private val FramePad = 6.dp

/** 整段交换后手指要再走出这么远才允许换第二次，防止在两条段边界上来回抽 */
private val ZONE_SWAP_GUARD = 24.dp

/**
 * 底部 Dock。
 *
 * 一条可编辑的格子表（[DockSlot]），格子可以是应用、常驻页或功能键：
 *
 * - 顺序、落在哪一段全由用户定，存进本地；
 * - **长按任意一格**进编辑态：格子抖动、可拖着换位，应用/功能键
 *   右上角出 ×，左段末尾出 +，点空白或停手几秒退出；
 * - 编辑态给三段各画一个**虚线外框**，框上那枚「⇄ 左/中/右」是整段的把手：
 *   **按住把手拖动**，拖到哪一段身上，那一段就整排让到原来的位置 ——
 *   和拖格子是同一套语义（A 压到 B 上，B 退到 A 的位置），不是"点一下选中再点一下"。
 *   格子的位移和段框的位移共用同一个 180ms 补间，看起来是一起让位。
 *
 * 位置是算出来的绝对坐标（不是 Row 的自动排布），这样换位时每一格都能独立
 * 做位移动画，拖着手感才是"图标让位"，而不是一松手整排跳一下。
 */
@Composable
fun DockBar(
    current: String,
    slots: List<DockSlot>,
    apps: Map<String, RunningChip>,
    onSelect: (String) -> Unit,
    onOpenApp: (String) -> Unit,
    onLayout: (List<DockSlot>) -> Unit,
    /** 编辑态每段末尾的 "+"：往哪一段里加东西 */
    onAddFor: (DockZone) -> Unit,
    onRemoved: (DockSlot) -> Unit = {},
    /** 三段的左右次序（LEAD/CENTER/TRAIL 的排列），编辑态可对调 */
    zoneOrder: List<DockZone> = DockLayout.DEFAULT_ORDER,
    onOrder: (List<DockZone>) -> Unit = {},
    /** 功能键（返回 / 音量 / 关屏 / 日夜 / 后台应用）被点中 */
    onAction: (DockKind) -> Unit = {},
    /**
     * 双击齿轮（设置格）= 原厂那颗齿轮的行为：直接进车机系统设置。
     * 长按齿轮留给了底栏编辑（所有格子统一规则），所以系统设置改挂双击。
     */
    onSettingsDoubleTap: (() -> Unit)? = null,
    barAlpha: Float = -1f,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val t = LocalTokens.current
    val theme = LocalTheme.current
    val ch = theme.chrome
    val density = LocalDensity.current

    val barH = if (compact) ch.bottomHeightCompact else ch.bottomHeight
    val box = if (compact) ch.bottomTabSizeCompact else ch.bottomTabSize
    val iconSize = if (compact) ch.bottomIconSizeCompact else ch.bottomIconSize
    // 应用图标是实心方图，比同尺寸的线性图标"重"，要单独给尺寸：
    // 线性图标（返回/主页/网格/设置）放大只会变粗变笨，实心方图小了又认不出，
    // 所以主题可以只放大应用图标，功能图标保持细一档。
    val appIcon = (if (ch.bottomAppIconSize > 0.dp) ch.bottomAppIconSize else iconSize + 8.dp)
        .coerceAtMost(box - 2.dp)
    val gap = if (compact) ch.bottomGapCompact else ch.bottomGap

    val forceDark = ch.bottomAlwaysDark
    val onFull = if (forceDark) Color.White else dayNight(t.textPrimary, Color.White)
    val onDim = if (forceDark) BarDim
    else dayNight(t.textPrimary.copy(alpha = 0.55f), BarDim)
    // 选中那颗用哪个色：主题给了固定色就用它（原厂蓝），否则跟着强调色走
    val selIcon = when {
        ch.bottomSelectTint != 0L -> Color(ch.bottomSelectTint)
        ch.bottomAccentSelect -> t.accent
        else -> onFull
    }
    val selBg = if (ch.bottomAccentSelect) selIcon.copy(alpha = 0.16f)
    else dayNight(Color(0x1F000000), Color(0x38FFFFFF))
    val favTile = dayNight(Color(0x16000000), Color(0x14FFFFFF))
    val userAlpha = if (barAlpha >= 0f) barAlpha else ch.bottomAlpha
    val barA = if (forceDark) userAlpha.coerceIn(0f, 1f)
    else dayNight(
        (userAlpha + ch.bottomLightBoost).coerceIn(0f, 0.94f),
        userAlpha.coerceIn(0f, 1f)
    )

    val visible = remember(slots) { slots }
    // 组合顺序必须跟槽位在列表里的先后无关：跨段交换会改写槽位的 zone 和列表顺序，
    // 但 id 集合不变。按 id 排一个稳定次序，交换时每个 key(slot.id) 的组合节点都
    // 留在原位置、不被挪动/重建，否则正在进行的拖拽识别器会被取消，
    // 一次拖拽只能换一次、拖不过第二格。绘制位置只由 pos[id] 决定，与遍历顺序无关。
    val laidOut = remember(visible) { visible.sortedBy { it.id } }

    val order = remember(zoneOrder) {
        if (zoneOrder.size == 3 && zoneOrder.distinct().size == 3) zoneOrder
        else DockLayout.DEFAULT_ORDER
    }

    var editing by remember { mutableStateOf(false) }
    /** 松手回位的补间要跑在组合之外的协程里 */
    val scope = rememberCoroutineScope()
    var dragId by remember { mutableStateOf<String?>(null) }
    /** 被拖动那一格的绝对横坐标（格子中线）与相对段落的纵位移 */
    var dragCx by remember { mutableFloatStateOf(0f) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    /** 正在被拖动的整段（按住段把手拖时非空） */
    var zoneDrag by remember { mutableStateOf<DockZone?>(null) }
    /**
     * 整段的跟手位移。拖动中是**即时**跟随手指（不补间，补间就有延迟感）；
     * 松手时补间回 0 —— 于是"没拖到别处就回到原位置"是滑回去，不是瞬移。
     */
    var zoneShiftX by remember { mutableFloatStateOf(0f) }
    var zoneShiftY by remember { mutableFloatStateOf(0f) }
    /**
     * 拿起某一段那一刻，这一段槽位的左边界，以及段内每一格相对它的偏移。
     *
     * 有这两个数，整段拖动期间就不必再去问"我现在的槽位在哪"：段和格子都按
     * "基准 + 手指位移"摆放，交换次序不会让它们重跑一遍滑行动画。
     */
    var zoneL0 by remember { mutableFloatStateOf(0f) }
    var zoneRel by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    /**
     * 上一次"整段交换"发生时，被拖段的视觉中心。
     *
     * 两段宽度不一样（左段还挂着编辑态的 "+"），换完以后槽位边界跟着变，
     * 视觉中心有可能正好越过新边界 → 又跟回来的那一段换一次，看着就是来回抽。
     * 所以换完先记下当时的位置，手指要走出 [ZONE_SWAP_GUARD] 才允许再换。
     */
    var zoneGuardX by remember { mutableFloatStateOf(-1e9f) }
    /** 进编辑那一刻的底栏快照：「取消」把它原样还回去 */
    var editSnapshot by remember { mutableStateOf<List<DockSlot>?>(null) }
    /** 段次序也要一起记，不然取消只还原了格子、三段还错着 */
    var orderSnapshot by remember { mutableStateOf<List<DockZone>?>(null) }

    // 松手后一会儿没动作就自动收起，别让底栏一直处于可拖状态。
    // 30s：编辑里往往要连着换好几格、删几个、再加回来，10s 会中途把人踢出去；
    // 正在拖格子或拖整段时不计时，手指按着就一直是编辑态。
    LaunchedEffect(editing, dragId, zoneDrag) {
        if (editing && dragId == null && zoneDrag == null) {
            delay(30000)
            editing = false
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (ch.bottomFloating) ch.bottomInsetH else 0.dp,
                vertical = if (ch.bottomFloating) ch.bottomInsetBottom else 0.dp
            )
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(barH)
        ) {
            // 背景只在这一层裁圆角：编辑态的虚线框和段标签要压在栏边上，不能被裁掉。
            // 玻璃主题直接复用卡片的模糊底图与深色玻璃色调，底栏和卡片才像同一块材质；
            // 不支持磨砂卡的主题继续走原来的通栏底色。
            val dockShape = RoundedCornerShape(ch.bottomCorner)
            Box(
                Modifier
                    .matchParentSize()
                    .then(
                        if (theme.shapes.glassCard) {
                            Modifier.frostedGlassSurface(dockShape, glassAlpha = barA)
                        } else {
                            Modifier
                                .clip(dockShape)
                                .then(
                                    when {
                                        // 扁平磨砂：一块单色半透明，不叠渐变。深色通栏的主题（比亚迪）
                                        // 原来是一条"上浅下深的玻璃带"，压在图上看得出渐变方向；
                                        // 原厂是一整片哑光深色，只在顶端留一丝亮边。
                                        forceDark && ch.bottomFlat ->
                                            Modifier.background(
                                                Color(0xFF0A0E14).copy(alpha = barA.coerceIn(0.30f, 0.96f))
                                            )
                                        forceDark -> Modifier.background(Color(0xF21A222E))
                                        ch.bottomFlat ->
                                            Modifier.background(t.surface.copy(alpha = barA))
                                        else -> Modifier.background(t.bottomBarBrush(barA))
                                    }
                                )
                        }
                    )
            )

            val wPx = constraints.maxWidth.toFloat()
            val startPad = with(density) { ch.bottomPaddingStart.toPx() }
            val endPad = with(density) { ch.bottomPaddingEnd.toPx() }
            val boxPx = with(density) { box.toPx() }
            val gapPx = with(density) { gap.toPx() }
            val barPx = with(density) { barH.toPx() }

            // 三段之间的竖分隔线：原厂那套是"左段 232 · 中段弹性 · 右段 232"，
            // 中间两根细线把三段点出来。暗底上不能用深线，走 10% 白。
            if (ch.bottomZoneDivider && ch.bottomZoneWidth > 0.dp && !compact) {
                val zw = with(density) { ch.bottomZoneWidth.toPx() }
                // 线不通栏高：只占中间一小段。62 高的栏里 26 高的线是"点一下三段"，
                // 56 高的线就成了"把栏切成三块"，观感差在这。
                val lineH = if (ch.bottomDividerHeight > 0.dp) ch.bottomDividerHeight else 56.dp
                val lineYPx = (barPx - with(density) { lineH.toPx() }) / 2f
                listOf(startPad + zw, wPx - endPad - zw).forEach { x ->
                    Box(
                        Modifier
                            .offset(
                                x = with(density) { x.toDp() },
                                y = with(density) { lineYPx.toDp() }
                            )
                            .size(1.dp, lineH)
                            .background(Color(0x16FFFFFF))
                    )
                }
            }

            // ---- 排版：按段的左右次序（order）算每格的目标左边界 ----
            val leftZ = order[0]
            val midZ = order[1]
            val rightZ = order[2]
            val leftCells = visible.filter { it.zone == leftZ }
            val midCells = visible.filter { it.zone == midZ }
            val rightCells = visible.filter { it.zone == rightZ }

            val pos = HashMap<String, Float>(visible.size)
            // 编辑态每段末尾各挂一个 "+"，各往自己那一段里加东西。
            // 位置按"这一段的末端"算：左段、中段接在最后一格右边，右段因为是从右往左排的，
            // 加号占这一段的最右格 —— 三段看上去都是"跟在段尾巴上"。
            val plusOf = HashMap<DockZone, Float>(3)

            var x = startPad
            leftCells.forEach {
                pos[it.id] = x
                x += boxPx + gapPx
            }
            if (editing) plusOf[leftZ] = x
            val leftEnd = if (editing) {
                x + boxPx
            } else {
                if (leftCells.isEmpty()) startPad else x - gapPx
            }

            var r = wPx - endPad
            if (editing) {
                plusOf[rightZ] = r - boxPx
                r -= boxPx + gapPx
            }
            rightCells.asReversed().forEach {
                pos[it.id] = r - boxPx
                r -= boxPx + gapPx
            }
            val rightStart = if (rightCells.isEmpty() && !editing) wPx - endPad else r + gapPx

            // 中段连同它自己的 "+" 一起居中
            val midItems = midCells.size + (if (editing) 1 else 0)
            val mcw = midItems * boxPx + (midItems - 1).coerceAtLeast(0) * gapPx
            var mx = (wPx - mcw) / 2f
            if (midItems > 0) {
                val lo = leftEnd + gapPx
                val hi = rightStart - gapPx - mcw
                mx = if (hi >= lo) mx.coerceIn(lo, hi) else lo
                midCells.forEach {
                    pos[it.id] = mx
                    mx += boxPx + gapPx
                }
                if (editing) plusOf[midZ] = mx
            }

            /** 某一段在栏里的像素跨度（含这一段的 + 和边框外扩）；空段不画 */
            fun segmentSpan(z: DockZone): Pair<Float, Float>? {
                val cells = when (z) {
                    leftZ -> leftCells
                    midZ -> midCells
                    else -> rightCells
                }
                val plus = plusOf[z]
                val xs = cells.mapNotNull { pos[it.id] }
                if (xs.isEmpty() && plus == null) return null
                var a = xs.minOrNull() ?: plus!!
                var b = (xs.maxOrNull() ?: plus!!) + boxPx
                if (plus != null) {
                    a = minOf(a, plus)
                    b = maxOf(b, plus + boxPx)
                }
                return a to b
            }

            // 拖拽回调要读到"这一帧最新"的列表和坐标，不能吃闭包里那份旧的
            val listRef = rememberUpdatedState(visible)
            val posRef = rememberUpdatedState(pos)
            val layoutRef = rememberUpdatedState(onLayout)
            val removeRef = rememberUpdatedState(onRemoved)
            // 进编辑时立刻留一份快照（这时还没开始拖，列表就是原样）
            LaunchedEffect(editing) {
                if (editing) {
                    if (editSnapshot == null) {
                        editSnapshot = listRef.value.toList()
                        orderSnapshot = order
                    }
                } else {
                    editSnapshot = null
                    orderSnapshot = null
                }
            }
            val orderRef = rememberUpdatedState(order)
            val onOrderRef = rememberUpdatedState(onOrder)
            /**
             * 拖到哪就跟哪交换/转移：
             * - **同段内**压到另一格身上：两格对调（保持原来的"让位"手感）；
             * - **跨段**（或落在段首/段尾/两格之间）：把当前格抽出来插进目标段的目标位置，
             *   目标段里其余格子顺次让一格 —— 即跨段转移，段里的格数可以变化，
             *   不再强制把目标格挤回原来的段；
             * - 拖到整条底栏的最左/最右外侧：按最近的一段处理，落在最左就是该段第 0 位，
             *   所以应用图标可以直接拖到最左边。
             */
            fun reorderTo() {
                val list = listRef.value
                val p = posRef.value
                val me = list.firstOrNull { it.id == dragId } ?: return
                val ord = orderRef.value

                // 各段当前占据的横向范围（不含被拖的这一格；编辑态的 "+" 也算在段内）
                val zoneCells = HashMap<DockZone, List<DockSlot>>(3)
                val spans = HashMap<DockZone, Pair<Float, Float>>(3)
                for (z in ord) {
                    val cells = list.filter { it.zone == z && it.id != me.id }
                        .sortedBy { p[it.id] ?: 0f }
                    zoneCells[z] = cells
                    val xs = cells.mapNotNull { p[it.id] }
                    val plus = plusOf[z]
                    if (xs.isEmpty() && plus == null) continue
                    var a = xs.minOrNull() ?: plus!!
                    var b = (xs.maxOrNull() ?: plus!!) + boxPx
                    if (plus != null) {
                        a = minOf(a, plus)
                        b = maxOf(b, plus + boxPx)
                    }
                    // 这一段只剩被拖的格子时，原位置附近仍算它的活动范围，
                    // 这样在段内往左/右挪到首尾也能被识别成"同一段"
                    if (cells.isEmpty() && me.zone == z) {
                        val mx = p[me.id] ?: 0f
                        a = minOf(a, mx)
                        b = maxOf(b, mx + boxPx)
                    }
                    spans[z] = a to b
                }
                val targetZone = ord.minByOrNull { z ->
                    val s = spans[z] ?: return@minByOrNull Float.MAX_VALUE
                    when {
                        dragCx in s.first..s.second -> 0f
                        dragCx < s.first -> s.first - dragCx
                        else -> dragCx - s.second
                    }
                } ?: return

                // 同段内压在某格身上：对调（和以前一致）
                if (targetZone == me.zone) {
                    val target = zoneCells[targetZone].orEmpty().firstOrNull { s ->
                        val x = p[s.id] ?: return@firstOrNull false
                        dragCx >= x && dragCx <= x + boxPx
                    }
                    if (target != null) {
                        val next = DockLayout.swap(list, me.id, target.id)
                        if (next != list) layoutRef.value(next)
                        return
                    }
                }

                // 插入位置：目标段内有多少格的"中心"在手指左边，就插在它们后面。
                // 拖到段首左侧 → 0（最左），拖到段尾右侧 → 段末尾。
                val cells = zoneCells[targetZone].orEmpty()
                val visIdx = cells.count { s ->
                    val x = p[s.id] ?: return@count false
                    dragCx > x + boxPx / 2f
                }
                val next = DockLayout.move(list, me.id, targetZone, visIdx)
                if (next != list) layoutRef.value(next)
            }

            /**
             * 松手/取消拖动：把格子从手指位置补间回它的目标位置。
             *
             * "拖出底栏"不等于删除 —— 松手就滑回原位；这一路拖拽只可能产生一种
             * 结果：压到同段另一格上完成交换（那时 pos 已是交换后的位置，滑过去
             * 就是落位）。真要删格子，用右上角那个 ×。
             */
            fun settleCell(id: String) {
                val toX = (posRef.value[id] ?: 0f) + boxPx / 2f
                val fromX = dragCx
                val fromY = dragDy
                if (abs(fromX - toX) < 0.5f && abs(fromY) < 0.5f) {
                    dragCx = toX
                    dragDy = 0f
                    if (dragId == id) dragId = null
                    return
                }
                scope.launch {
                    val a = Animatable(0f)
                    a.animateTo(1f, tween(180, easing = FastOutSlowInEasing)) {
                        dragCx = fromX + (toX - fromX) * value
                        dragDy = fromY * (1f - value)
                    }
                    dragCx = toX
                    dragDy = 0f
                    if (dragId == id) dragId = null
                }
            }

            // 点空白处收起。这块垫在所有格子底下：有格子的地方事件先给格子，
            // 只有真正的空白才会落到这里 —— 早先挂在父级 pointerInput 上，
            // 会和格子的 clickable 抢同一次抬手，点 "+" 反而先把编辑关掉了。
            //
            // 必须常驻（不能用 if (editing) 现挂）：正在按着的那根手指还停在屏上，
            // 中途新挂进来的 clickable 会接住这一下的抬手，于是"长按进编辑、
            // 一松手就退出去"。常驻的话它从按下那一刻就在事件链里，只按状态决定做不做。
            Box(
                Modifier
                    .matchParentSize()
                    // 点空白 = **放弃这次编辑**：把这一轮加的、删的、换过的整套还回去，
                    // 不再单独摆一个「取消编辑」按钮 —— 编辑态满屏都在拖东西，
                    // 手指往空处一落就是"算了"。
                    // 长按空白也进编辑：全删光以后底栏没有格子可长按，
                    // 全靠这一下才能再进编辑把东西加回来。
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = {
                                    if (editing) {
                                        // 点空白 = 这一轮改完了，改动留着退出（底栏改一格就落一次盘）。
                                        // 想反悔用右上角那枚重置键 —— 它才回到进编辑那一刻。
                                        editing = false
                                        zoneDrag = null
                                    }
                                },
                                onLongPress = { editing = true }
                            )
                        }
            )

            laidOut.forEachIndexed { index, slot ->
                key(slot.id) {
                    val targetX = pos[slot.id] ?: 0f
                    val dragging = dragId == slot.id
                    val animX by animateFloatAsState(
                        targetValue = targetX,
                        animationSpec = tween(180, easing = FastOutSlowInEasing),
                        label = "dockX"
                    )
                    val cellX = if (dragging) dragCx - boxPx / 2f else animX
                    val cellY = if (dragging) dragDy else 0f
                    // 整段被拿起来时，段里每一格都跟着段刚性平移。
                    //
                    // 这里**不能**再叠加在 animX 上：交换段次序后每一格的 pos 也会变，
                    // animX 会去追新 target（一段 180ms 动画），再叠跟手位移就变成
                    // "格子自己从起点又滑一遍"。所以跟手段整段按"按下时的基准位置 +
                    // 手指位移"摆放，槽位动画只留给没被拿起来的那两段。
                    val inDragZone = zoneDrag != null && slot.zone == zoneDrag
                    val zoneDx = if (inDragZone) zoneShiftX else 0f
                    val zoneDy = if (inDragZone) zoneShiftY else 0f
                    val cellBaseX = if (inDragZone) {
                        zoneL0 + (zoneRel[slot.id] ?: 0f)
                    } else {
                        cellX
                    }
                    // 正被拖的是哪一格 + 这一格是不是"可放置位"：
                    // 拖动可以跨段交换，所以底栏里除被拖那格以外，其余格子都画虚线
                    val showDropSlot = dragId != null && dragId != slot.id
                    val accentColor = t.accent

                    DockSlotView(
                        slot = slot,
                        chip = apps[slot.pkg],
                        selected = when (slot.kind) {
                            DockKind.HOME -> current == DockKey.HOME
                            DockKind.MUSIC -> current == DockKey.MUSIC
                            DockKind.APPS -> current == DockKey.APPS
                            DockKind.SETTINGS -> current == DockKey.SETTINGS
                            else -> false
                        },
                        editing = editing,
                        dragging = dragging,
                        index = index,
                        box = box,
                        appIcon = appIcon,
                        iconSize = iconSize,
                        onFull = onFull,
                        onDim = onDim,
                        selTint = selIcon,
                        selBg = selBg,
                        tile = favTile,
                        onTap = {
                            when (slot.kind) {
                                DockKind.APP -> onOpenApp(slot.pkg)
                                DockKind.HOME -> onSelect(DockKey.HOME)
                                DockKind.MUSIC -> onSelect(DockKey.MUSIC)
                                DockKind.APPS -> onSelect(DockKey.APPS)
                                DockKind.SETTINGS -> onSelect(DockKey.SETTINGS)
                                else -> onAction(slot.kind)
                            }
                        },
                        onDoubleTap = if (slot.kind == DockKind.SETTINGS) onSettingsDoubleTap else null,
                        onRemove = {
                            if (slot.removable) {
                                layoutRef.value(DockLayout.remove(listRef.value, slot.id))
                                removeRef.value(slot)
                            }
                        },
                        onDragStart = {
                            // 长按即进编辑态：松手不动也停在编辑里，方便接着拖别的格
                            editing = true
                            zoneDrag = null
                            dragId = slot.id
                            dragCx = targetX + boxPx / 2f
                            dragDy = 0f
                        },
                        onDrag = { dx, dy ->
                            dragCx += dx
                            dragDy += dy
                            reorderTo()
                        },
                        onDragEnd = {
                            // 松手不一定有结果：拖出底栏、或者拖到空处没压中谁，
                            // 都**滑回原位**，既不删也不隐藏 —— 删除只有右上角那个 ×。
                            // 真发生了交换的话，pos 已经是交换后的位置，滑过去就是落位。
                            settleCell(slot.id)
                        },
                        onDragCancel = { settleCell(slot.id) },
                        accent = t.accent,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .offset {
                                IntOffset(
                                    (cellBaseX + zoneDx).roundToInt(),
                                    (cellY + zoneDy).roundToInt()
                                )
                            }
                            .zIndex(if (dragging) 4f else if (inDragZone) 3f else 1f)
                            // 拖某一格时，同段其余格子就是"能放的地方"：用虚线框标出来
                            .drawBehind {
                                if (showDropSlot) {
                                    drawRoundRect(
                                        color = accentColor.copy(alpha = 0.6f),
                                        cornerRadius = CornerRadius(boxPx / 3f, boxPx / 3f),
                                        style = Stroke(
                                            width = 1.4.dp.toPx(),
                                            pathEffect = PathEffect.dashPathEffect(
                                                floatArrayOf(5.dp.toPx(), 4.dp.toPx())
                                            )
                                        )
                                    )
                                }
                            }
                    )
                }
            }

            // ---- 编辑态：三段虚线外框 + 整段拖拽把手 ----
            if (editing) {
                val frameTop = 2.dp
                val frameH = barH - 4.dp
                val cornerDp = themeShapes().chipCorner
                // 每段当前的像素跨度。拖拽回调里必须读"这一帧"的跨度：
                // 换完一段以后各段宽度都变了，吃闭包里那份旧的会把手指判到错的段上
                val spansRef = rememberUpdatedState(
                    order.mapNotNull { z -> segmentSpan(z)?.let { z to it } }.toMap()
                )

                /**
                 * 松手回位：从当前位置滑到"这一段现在该在的槽位"。
                 *
                 * 交换过的话槽位已经变了，滑过去就是落位；没交换就滑回原处。
                 * 跟手段全程是"基准 + 手指位移"，所以这里只补间位移本身，
                 * 动画不会在交换那一下重播一遍。
                 */
                fun settleZone() {
                    val z = zoneDrag ?: return
                    val pad = with(density) { FramePad.toPx() }
                    val s = spansRef.value[z]
                    val targetL = if (s != null) (s.first - pad).coerceAtLeast(0f) else zoneL0
                    val goal = targetL - zoneL0
                    val x0 = zoneShiftX
                    val y0 = zoneShiftY
                    if (abs(goal - x0) < 0.5f && abs(y0) < 0.5f) {
                        zoneL0 = targetL
                        zoneShiftX = 0f
                        zoneShiftY = 0f
                        zoneDrag = null
                        return
                    }
                    scope.launch {
                        val a = Animatable(0f)
                        a.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) {
                            zoneShiftX = x0 + (goal - x0) * value
                            zoneShiftY = y0 * (1f - value)
                        }
                        zoneL0 = targetL
                        zoneShiftX = 0f
                        zoneShiftY = 0f
                        zoneDrag = null
                    }
                }

                order.forEach { z ->
                    val span = segmentSpan(z) ?: return@forEach
                    val l = (span.first - with(density) { FramePad.toPx() }).coerceAtLeast(0f)
                    val rr = (span.second + with(density) { FramePad.toPx() }).coerceAtMost(wPx)
                    val wd = (rr - l).coerceAtLeast(boxPx)
                    key(z) {
                        // 段框和格子共用同一个 180ms 补间：整段换位时框和图标一起滑过去，
                        // 不是"图标动了、框直接跳"
                        val animL by animateFloatAsState(
                            targetValue = l,
                            animationSpec = tween(180, easing = FastOutSlowInEasing),
                            label = "zoneL"
                        )
                        val animW by animateFloatAsState(
                            targetValue = wd,
                            animationSpec = tween(180, easing = FastOutSlowInEasing),
                            label = "zoneW"
                        )
                        val lifted = zoneDrag == z
                        // 被拿起来的那一段整体跟手：框、把手、段里的每一格都用同一个基准
                        // 位移。**不能**再叠加在 animL 上 —— 交换后 l 会变，animL 会从头
                        // 播一遍槽位动画，再叠跟手位移就成了"交换时动画重播一次"。
                        val baseX = if (lifted) zoneL0 + zoneShiftX else animL
                        val dy = if (lifted) zoneShiftY else 0f
                        val stroke = if (lifted) t.accent else onDim.copy(alpha = 0.55f)
                        Box(
                            Modifier
                                .align(Alignment.TopStart)
                                .offset {
                                    IntOffset(
                                        baseX.roundToInt(),
                                        (with(density) { frameTop.toPx() } + dy).roundToInt()
                                    )
                                }
                                .size(with(density) { animW.toDp() }, frameH)
                                // 格子自己有 zIndex(1)，这边不抬高就会被图标盖住：
                                // 虚线框看着还在、段标签却压在图标底下点不到
                                .zIndex(if (lifted) 8f else 6f)
                                .graphicsLayer {
                                    // 拿起来时铺一层阴影感：底色压一层深色 + 少量放大
                                    val s = if (lifted) 1.03f else 1f
                                    scaleX = s
                                    scaleY = s
                                }
                                .drawBehind {
                                    if (lifted) {
                                        // 跟手时框里填一层底色，段和它下面的其它段分得开
                                        drawRoundRect(
                                            color = Color(0xCC0E141B),
                                            cornerRadius = CornerRadius(
                                                cornerDp.toPx(), cornerDp.toPx()
                                            )
                                        )
                                    }
                                    drawRoundRect(
                                        color = stroke,
                                        cornerRadius = CornerRadius(
                                            cornerDp.toPx(), cornerDp.toPx()
                                        ),
                                        style = Stroke(
                                            width = (if (lifted) 1.8.dp else 1.dp).toPx(),
                                            pathEffect = if (lifted) null else PathEffect.dashPathEffect(
                                                floatArrayOf(6.dp.toPx(), 4.dp.toPx())
                                            )
                                        )
                                    )
                                }
                        )
                        // 这一段的 "+"：往这一段里加东西。贴在段尾，段被拿起来时
                        // 和框共用一份 baseX/dy，跟着整段走，不会留在原地掉队。
                        val plusPos = plusOf[z]
                        if (plusPos != null) {
                            val relPlus = plusPos - l
                            Box(
                                Modifier
                                    .align(Alignment.CenterStart)
                                    .offset {
                                        IntOffset(
                                            (baseX + relPlus).roundToInt(),
                                            dy.roundToInt()
                                        )
                                    }
                                    .size(box)
                                    .zIndex(if (lifted) 7f else 2f)
                                    .clip(RoundedCornerShape(themeShapes().chipCorner))
                                    .clickable { onAddFor(z) },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    Modifier
                                        .size(appIcon + 6.dp)
                                        .clip(RoundedCornerShape(themeShapes().chipCorner))
                                        .background(favTile),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        glyphPainter(GlyphKind.PLUS),
                                        contentDescription = "添加到这一段",
                                        tint = onDim.copy(alpha = 0.8f),
                                        modifier = Modifier.size(iconSize * 0.9f)
                                    )
                                }
                            }
                        }
                        // 段把手：框顶上一根小横条。**按住拖**这一段，拖到哪一段身上
                        // 就整排换过去 —— 和拖格子同一套语义，不用"先点选再点另一段"。
                        // 拖出底栏松手不算删除：整段滑回原位，只有压到另一段上交换才落位。
                        // 横条本身很小（不写字、不挡图标），但判定盒比它宽松得多，
                        // 手指不用压得那么准；判定盒宽度不超过段宽，免得抢了邻段的触摸。
                        val gripW = 34.dp
                        val gripH = 5.dp
                        val touchH = 30.dp
                        val touchW = minOf(96.dp, with(density) { animW.toDp() })
                        val touchWpx = with(density) { touchW.toPx() }
                        Box(
                            Modifier
                                .align(Alignment.TopStart)
                                .offset {
                                    IntOffset(
                                        (baseX + (animW - touchWpx) / 2f).roundToInt(),
                                        (dy + with(density) { 1.dp.toPx() }).roundToInt()
                                    )
                                }
                                .size(touchW, touchH)
                                .zIndex(if (lifted) 9f else 7f)
                                .pointerInput(z) {
                                    // 和拖格子同一个节奏：长按一下，这一段整块浮起来，
                                    // 然后才跟着手指走。浮起的瞬间是"拿起来了"的反馈。
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            // 拖整段时清掉格子的拖动态，两种拖动别叠在一起
                                            dragId = null
                                            zoneShiftX = 0f
                                            zoneShiftY = 0f
                                            // 记下拿起时的槽位基准和段内每一格的相对位置：
                                            // 后面无论次序怎么换，段和格子都按这一份基准平移
                                            val pad = with(density) { FramePad.toPx() }
                                            val s0 = spansRef.value[z]
                                            zoneL0 = if (s0 != null) {
                                                (s0.first - pad).coerceAtLeast(0f)
                                            } else {
                                                0f
                                            }
                                            zoneRel = listRef.value
                                                .filter { it.zone == z }
                                                .associate { slot ->
                                                    slot.id to ((posRef.value[slot.id] ?: zoneL0) -
                                                        zoneL0)
                                                }
                                            zoneGuardX = -1e9f
                                            zoneDrag = z
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            // 即时跟手：不补间，补间就有"手指走了框才追"的延迟
                                            zoneShiftX += amount.x
                                            zoneShiftY += amount.y
                                            val s = spansRef.value[z]
                                                ?: return@detectDragGesturesAfterLongPress
                                            val selfW = s.second - s.first
                                            val center = zoneL0 + zoneShiftX + selfW / 2f
                                            // 刚换过就先别判定，等手指走出这段距离 —— 段宽不同，
                                            // 换完边界会挪，不然会在两条边上来回抽
                                            if (abs(center - zoneGuardX) <
                                                with(density) { ZONE_SWAP_GUARD.toPx() }
                                            ) {
                                                return@detectDragGesturesAfterLongPress
                                            }
                                            val under = spansRef.value.entries.firstOrNull {
                                                it.key != z &&
                                                    center >= it.value.first &&
                                                    center <= it.value.second
                                            } ?: return@detectDragGesturesAfterLongPress
                                            val next = DockLayout.swapZones(
                                                orderRef.value, z, under.key
                                            )
                                            if (next != orderRef.value) {
                                                onOrderRef.value(next)
                                                zoneGuardX = center
                                            }
                                        },
                                        onDragEnd = {
                                            // 和拖图标一个规则：拖出底栏**不是**删除也不是停用，
                                            // 松手滑回自己的位置；只有压到另一段上完成交换了，
                                            // 才停在新位置（槽位已经换过，滑过去就是落位）。
                                            settleZone()
                                        },
                                        onDragCancel = { settleZone() }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            // 小横条：平时主题色、拿起来变白 —— 只当"这里有把手"的记号，
                            // 不写字是因为三段的字数没有信息量，还挡图标。
                            Box(
                                Modifier
                                    .size(gripW, gripH)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (lifted) Color.White else t.accent.copy(alpha = 0.9f))
                            )
                        }
                    }
                }
            }

            // 编辑态右上角：重置这一轮的改动。
            // 用 Popup 而不是直接画在栏里：底栏内部已经被三段格子、把手、加号占满，
            // 往外挪一格又会被父布局裁掉触摸。Popup 是独立窗口，位置能浮在栏上沿，
            // 触摸也不受底栏边界限制。
            if (editing) {
                Popup(
                    alignment = Alignment.TopEnd,
                    offset = IntOffset(
                        with(density) { (-12).dp.roundToPx() },
                        with(density) { (-48).dp.roundToPx() }
                    )
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xF21A222C))
                            .border(1.dp, t.accent.copy(alpha = 0.9f), RoundedCornerShape(50))
                            .clickable {
                                // 回到进编辑那一刻：格子、段次序一起还回去，然后退出
                                editSnapshot?.let { snap -> layoutRef.value(snap) }
                                orderSnapshot?.let { snap -> onOrderRef.value(snap) }
                                editing = false
                                zoneDrag = null
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            glyphPainter(GlyphKind.RESET),
                            contentDescription = "重置本次编辑",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // 编辑态标记：底边一条细亮线，安静但一眼看得出来"现在能拖"
            if (editing) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(t.accent.copy(alpha = 0.85f))
                )
            }
        }
    }
}

/**
 * 底栏的一格：应用图标、常驻键、功能键，共用同一个格子尺寸和同一套拖拽/长按规则。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DockSlotView(
    slot: DockSlot,
    chip: RunningChip?,
    selected: Boolean,
    editing: Boolean,
    dragging: Boolean,
    index: Int,
    box: Dp,
    appIcon: Dp,
    iconSize: Dp,
    onFull: Color,
    onDim: Color,
    selBg: Color,
    tile: Color,
    onTap: () -> Unit,
    /** 双击（只给齿轮用；其它格子不传，单击就不用等双击超时） */
    onDoubleTap: (() -> Unit)? = null,
    onRemove: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    accent: Color = Color.White,
    /** 选中时的图标色：比亚迪那套是淡底 + 亮蓝图标，山野是白底 + 白图标 */
    selTint: Color = Color.White,
    modifier: Modifier = Modifier
) {
    val tapRef = rememberUpdatedState(onTap)
    val dblRef = rememberUpdatedState(onDoubleTap)
    val hasDoubleTap = onDoubleTap != null
    val removeRef = rememberUpdatedState(onRemove)
    val startRef = rememberUpdatedState(onDragStart)
    val dragRef = rememberUpdatedState(onDrag)
    val endRef = rememberUpdatedState(onDragEnd)
    val cancelRef = rememberUpdatedState(onDragCancel)
    val editingRef = rememberUpdatedState(editing)
    // 底栏图标点一下要立刻"凹"一下；同一套按压脉冲也用于底栏里的应用图标。
    // 不能只等页面切换：点应用会直接跳到别的 App，页面切换的反馈根本来不及看见。
    val pressInter = remember { MutableInteractionSource() }
    val pressFlash = rememberPressPulse(pressInter)
    val pressPulse = pressFlash.asState()
    /*
     * 长按判定为什么交给 detectTapGestures + detectDragGesturesAfterLongPress 两个识别器：
     *
     * 以前点击用 combinedClickable（onLongClick 空实现），长按拖动靠另一个识别器。
     * 两个识别器都自己算长按时间，谁先吃掉这一下手势不一定 —— 一旦被
     * combinedClickable 先判成长按，空回调什么也不做，编辑器一点反应都没有。
     * 现在两个识别器都在长按判定后调 startRef（幂等），谁先到都进编辑；
     * 而 detectTapGestures 判成长按以后不再回调 onTap，应用也不会被顺手打开。
     */

    // 编辑态轻微摇摆：奇偶反向，看起来像一排东西在"松动"。
    // 只有编辑态才创建无限动画（不进编辑就一直零帧）；数值也不在组合期解包，
    // 放到 graphicsLayer 的 lambda 里读，旋转只更新图层属性，不逐帧重组格子。
    val wiggleRot: State<Float>? = if (editing && !dragging) {
        val wiggle = rememberInfiniteTransition(label = "dockWiggle")
        wiggle.animateFloat(
            initialValue = if (index % 2 == 0) -1.6f else 1.6f,
            targetValue = if (index % 2 == 0) 1.6f else -1.6f,
            animationSpec = infiniteRepeatable(
                animation = tween(260, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dockWiggleRot"
        )
    } else null

    Box(
        modifier
            .size(box)
            .graphicsLayer {
                rotationZ = wiggleRot?.value ?: 0f
                val p = pressPulse.value
                val s = if (dragging) 1.12f else 1f - p * 0.08f
                scaleX = s
                scaleY = s
                alpha = 1f - p * 0.20f
            }
            // 拿起来的那一格底下垫一层影、外面描一圈主题色：一长按就"浮"起来
            .drawBehind {
                if (dragging) {
                    val corner = size.width / 3f
                    drawRoundRect(
                        color = Color(0x66000000),
                        topLeft = Offset(0f, 5f),
                        size = size,
                        cornerRadius = CornerRadius(corner, corner)
                    )
                    drawRoundRect(
                        color = accent,
                        cornerRadius = CornerRadius(corner, corner),
                        style = Stroke(1.6.dp.toPx())
                    )
                }
            }
    ) {
        // 圆角、选中底色、点击和拖拽都挂在这一层"格子本体"上。
        // 编辑态那个 × 必须画在外层：它正好压在圆角的缺口上，被本体裁掉一角以后
        // 看着还在、实际点不到 —— 实机上就是这么踩到的。
        Box(
            Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(themeShapes().chipCorner))
                .background(if (selected) selBg else Color.Transparent)
                // 点击和长按走 detectTapGestures：长按之后它不会再回调 onTap，
                // 所以"按住进编辑"不会顺手把应用打开。
                .pointerInput(slot.id, hasDoubleTap) {
                    detectTapGestures(
                        onPress = {
                            // 编辑态里格子本身在摇，再叠缩放会像在抖；不发射按压。
                            if (!editingRef.value) {
                                val press = PressInteraction.Press(it)
                                pressInter.emit(press)
                                val released = tryAwaitRelease()
                                pressInter.emit(
                                    if (released) PressInteraction.Release(press)
                                    else PressInteraction.Cancel(press)
                                )
                            }
                        },
                        onLongPress = { startRef.value() },
                        // 双击只有齿轮挂：单击照旧进桌面设置，双击直接进车机系统设置。
                        // 不挂的格子传 null，单击不会被双击超时拖慢。
                        onDoubleTap = if (hasDoubleTap) {
                            {
                                if (!editingRef.value) dblRef.value?.invoke()
                            }
                        } else null,
                        onTap = {
                            // 编辑态里点格子什么都不做：这时候到处是 × 和「⇄」，
                            // 误碰一下就把应用打开了
                            if (!editingRef.value) tapRef.value()
                        }
                    )
                }
                // 拖拽单独一个识别器：它自己负责长按判定和跟手位移。
                // 两个识别器都会在长按判定后回调 startRef，谁先到都算数，
                // 不会再出现"长按被 combinedClickable 吃掉、编辑器一点反应没有"。
                .pointerInput(slot.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { startRef.value() },
                        onDrag = { change, amount ->
                            change.consume()
                            dragRef.value(amount.x, amount.y)
                        },
                        onDragEnd = { endRef.value() },
                        onDragCancel = { endRef.value() }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            when (slot.kind) {
                DockKind.APP -> {
                    val tileSize = (appIcon + 6.dp).coerceAtMost(box)
                    val tileCorner = minOf(themeShapes().chipCorner, tileSize * 0.30f)
                    Box(
                        Modifier
                            .size(tileSize)
                            .clip(RoundedCornerShape(tileCorner))
                            .background(tile),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = chip?.icon
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = chip.label,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(appIcon)
                                    .clip(
                                        RoundedCornerShape(
                                            (tileCorner - 2.dp).coerceAtLeast(0.dp)
                                        )
                                    )
                            )
                        } else {
                            Text(
                                (chip?.label ?: "应用").take(1),
                                color = onFull,
                                fontSize = 16.sp
                            )
                        }
                    }
                }
                else -> {
                    val (ic, desc) = iconOf(slot.kind)
                    Box(Modifier.size(appIcon), contentAlignment = Alignment.Center) {
                        Icon(
                            glyphPainter(ic),
                            contentDescription = desc,
                            tint = if (selected) selTint else onDim,
                            modifier = Modifier.size(iconSize)
                        )
                    }
                }
            }
        }

        // 所有格子（包括常驻键）都可以移出底栏，需要时从「添加 Dock → 功能」里加回来
        if (editing && slot.removable) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFE0544E))
                    .clickable { removeRef.value() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    glyphPainter(GlyphKind.CLOSE),
                    contentDescription = "从 Dock 移除",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

/** 常驻页和功能键的图标；功能键查 [DockFunctions] 表 */
private fun iconOf(kind: DockKind): Pair<GlyphKind, String> = when (kind) {
    DockKind.HOME -> GlyphKind.HOUSE to "首页"
    DockKind.MUSIC -> GlyphKind.MUSIC to "音乐"
    DockKind.APPS -> GlyphKind.GRID to "应用"
    DockKind.SETTINGS -> GlyphKind.SETTINGS to "设置"
    else -> DockFunctions.of(kind)?.let { it.glyph to it.label }
        ?: (GlyphKind.SETTINGS to "设置")
}
