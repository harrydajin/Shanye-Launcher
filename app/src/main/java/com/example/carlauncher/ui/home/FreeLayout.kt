package com.example.carlauncher.ui.home

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.plugin.PluginProtocol
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 首页"自由版式"。
 *
 * 主题给的 [HomeLayoutSpec] 是**一套规则**（容器占 61.8%、卡片竖排三张、权重怎么分），
 * 它回答的是"默认长什么样"，回答不了"我想把天气卡拖到左边、再放一张快捷卡"。
 * 所以用户一旦动过手，就换成这套**盒子**：每个元素一块矩形，坐标是页面矩形里的
 * 0~1 比例，和屏幕分辨率无关。
 *
 * 两种表示是并存的，不是替换：
 *   - 没有盒子 → 按主题版式渲染（老路径，一行代码没动）；
 *   - 有盒子 → 按盒子渲染，主题只提供"卡片长什么样"，不再管位置。
 *
 * 盒子里的 `key` 只有五种：[PANE]（应用容器）、nav / weather / music / quick。
 * 容器和卡片都是盒子，区别只在 key —— 所以"删卡片 / 删容器 / 加卡片 / 加容器"
 * 是同一套动作，不需要为容器单独写一遍。
 */
data class FreeBox(
    val key: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    /**
     * 滚动容器里的子卡片（`row` / `col` 才有）。
     *
     * 普通卡片这一项是空的。原厂那套"单行卡片横向滚动"就是这个：容器本身
     * 只占一格矩形，里面的卡一张接一张排下去，超出容器宽度/高度时可滑。
     * 子项只存 key，尺寸由容器和子卡自身的最小格数决定 —— 换分辨率不用改存档。
     */
    val items: List<String> = emptyList(),
    /**
     * 应用卡片自己挑的应用包名，按用户选择的顺序排。
     *
     * 独立的应用卡片和滚动容器里那张 `app_card` 都用它：滚动容器最多只能有一张
     * `app_card`（子卡按 key 去重），所以容器自己的 apps 就是那张子卡的选择。
     */
    val apps: List<String> = emptyList()
) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h
    val isPane: Boolean get() = key == FreeLayouts.PANE
    val isScroll: Boolean get() = key == FreeLayouts.ROW || key == FreeLayouts.COL
    val horizontal: Boolean get() = key == FreeLayouts.ROW
}

/**
 * "现在正在编辑首页版式"。
 *
 * 放在全局是为了让两个入口共用：桌面上捏合（[com.example.carlauncher.MainActivity]）、
 * 设置页里的入口。页面本身只读这一个布尔值决定要不要叠编辑层。
 */
object LayoutEdit {
    val active = mutableStateOf(false)
    /** 进去之后有没有真动过：没动过就退出，不把"默认版式"也写进 Prefs */
    var dirty = false

    /** 正在编辑哪一页（[PageLayouts.HOME] / [PageLayouts.MUSIC] …），决定读写哪一份盒子 */
    var editingPage = androidx.compose.runtime.mutableStateOf(PageLayouts.HOME)

    /**
     * 进编辑那一刻的版式快照。「取消」就是把它原样还回去 ——
     * null 表示进来之前根本没有自定义（走的是主题版式），取消后要回到主题版式。
     */
    private var snapshot: List<FreeBox>? = null

    /**
     * 进出编辑的整体缩放脉冲：1 → 0.965 → 1（带过冲的回弹）。
     * 页面内容和编辑层都读这一个值，两边一起缩、一起弹，不然框和卡片会错位。
     */
    val pulse = Animatable(1f)

    /**
     * 二指缩放时页面（只有内容区，不含上下栏）的实时缩放值。
     *
     * 小幅度张合只是"看一眼"：页面跟着指头缩，松手弹回去；
     * 两指距离真正拉开/合上超过 [PINCH_ABS] 才算一次编辑意图 —— 弹回原大小并进版式编辑。
     */
    val pinch = mutableStateOf(1f)

    /** 缩放幅度上限：再大画面就失真了，手指拉过头也不跟着走 */
    const val PINCH_MIN = 0.90f
    const val PINCH_MAX = 1.10f

    /**
     * 触发编辑的判定用**两指距离的绝对变化**（触摸坐标，1024 长边）。

     * 一开始用的是"缩放比例 ≥5%"，但两指本来就挨得近时（比如只隔 60px），
     * 手指抖 3px 就超 5% —— 落手就是"进编辑"，这就是"一碰就编辑"的来源。
     * 60 大致是一根手指的宽度，抖不出来，真张合一定超。
     */
    const val PINCH_ABS = 60f

    fun request(page: String = PageLayouts.HOME) {
        if (active.value) return
        editingPage.value = page
        snapshot = PageLayoutsRuntime.boxes(page).value?.toList()
        com.example.carlauncher.ui.ScrollRowEdit.clearInteraction()
        LayoutDragVisual.clear()
        active.value = true
    }

    /** 播一次"整体缩一下再回弹"，只做视觉，不改数据 */
    suspend fun playPulse() {
        pulse.snapTo(1f)
        // 0.955 / 160ms：再小再快就只是一下闪烁，肉眼分辨不出来；
        // 回弹用低刚度长一点的弹簧，收尾那一下才看得出来"弹回来"。
        pulse.animateTo(0.955f, tween(160, easing = FastOutSlowInEasing))
        pulse.animateTo(1f, spring(dampingRatio = 0.34f, stiffness = Spring.StiffnessLow))
    }

    /** 完成：留着草稿，由调用方落盘 */
    fun close() {
        active.value = false
        dirty = false
        snapshot = null
        com.example.carlauncher.ui.ScrollRowEdit.clearInteraction()
        LayoutDragVisual.clear()
    }

    /** 取消：把快照还回去（可能还回"没有自定义"），不写盘 */
    fun cancel() {
        PageLayoutsRuntime.boxes(editingPage.value).value = snapshot
        dirty = false
        active.value = false
        snapshot = null
        com.example.carlauncher.ui.ScrollRowEdit.clearInteraction()
        LayoutDragVisual.clear()
    }

    /**
     * 重置：把这一轮改的全都丢掉，回到进编辑那一刻，但**还留在编辑态**。
     *
     * 跟 [cancel] 的区别只在结尾：这里不清 active、不清快照，
     * 所以用户可以"重置 → 看着复原的样子 → 接着改"，
     * 而退出编辑是靠点空白 / 完成（那时按 dirty 决定要不要落盘）。
     */
    fun reset() {
        PageLayoutsRuntime.boxes(editingPage.value).value = snapshot
        dirty = false
    }

    /**
     * 本页复原：把**这一页**退回主题默认版式，人还留在编辑里。
     *
     * 跟 [reset] 的区别：[reset] 回到"进编辑那一刻"（哪怕那一刻也是自定义的），
     * 这个是回到"出厂摆法"。盘上那份自定义也一起清掉 —— 否则退出后再进来，
     * 复原过的页面又被旧自定义顶回来。
     */
    fun restoreDefault(
        ctx: android.content.Context,
        page: String,
        pageW: Float,
        pageH: Float,
        density: Float,
        compact: Boolean
    ) {
        val m = Grid.metrics(pageW, pageH, density)
        val def = PageLayouts.defaultBoxes(ctx, page, pageW, pageH, density, compact)
            .map { Grid.quantize(it, m, page) }
        PageLayouts.clear(ctx, page)
        PageLayoutsRuntime.boxes(page).value = def
        snapshot = def
        dirty = true
    }
}

object FreeLayouts {

    /** 版式串格式版本：v2 起串首带 `v2;` 前缀，不带前缀的按旧版 v1 兼容解析 */
    const val FORMAT_VERSION = 2

    private const val PREFIX = "v$FORMAT_VERSION;"

    /** 这份原始串是不是已经带当前版本前缀 */
    fun isVersioned(raw: String): Boolean = raw.trimStart().startsWith(PREFIX)

    const val PANE = "pane"

    /** 单行卡片横向滚动容器 */
    const val ROW = "row"

    /** 纵向滚动卡片容器 */
    const val COL = "col"

    /**
     * 大时钟（贴在壁纸上、没有卡片底）。
     *
     * 比亚迪那套桌面上唯一"不是卡"的东西：时间 78sp 压在左上，底下一行日期。
     * 它没有卡面、不参与卡片交换，但位置和大小照样能拖能缩 —— 所以走同一套盒子。
     */
    const val CLOCK = "clock"

    /** 自选应用卡片：里面放用户挑的几个应用，最小一格 = 一个应用大小 */
    const val APP_CARD = "app_card"

    /** 版本号：改过版式就自增，让读 Prefs 的地方（首页 / 容器窗口）重新取一次 */
    val version = mutableStateOf(0)

    private val CARD_BY_KEY: Map<String, HomeCard> = mapOf(
        "nav" to HomeCard.NAV,
        "nav_mini" to HomeCard.NAV_MINI,
        "weather" to HomeCard.WEATHER,
        "music" to HomeCard.MUSIC,
        "lyrics" to HomeCard.LYRICS,
        "apps" to HomeCard.APPS,
        APP_CARD to HomeCard.APP_CARD,
        "quick" to HomeCard.QUICK
    )

    /**
     * 可以往首页上摆的东西，按"加元素"面板里的顺序。
     *
     * 同一类卡可以有多个 key（导航两版、音乐靠尺寸分三档），key 不同就是两个
     * 独立的元素，可以同时摆在页面上 —— 用户想两个导航入口各放一个也成立。
     */
    val CATALOG: List<String> =
        listOf(CLOCK, PANE, ROW, COL, "nav", "nav_mini", "weather", "music", "lyrics", "apps", APP_CARD, "quick")

    /** 可以塞进滚动容器的子卡（容器不能套容器，一行卡里再套一行就说不清了） */
    val SCROLL_ITEMS: List<String> =
        listOf("nav", "nav_mini", "weather", "music", "lyrics", "apps", APP_CARD, "quick")

    /** 新加一个滚动容器时默认塞进去的几张卡：有得滑才看得出这是"可滑的" */
    fun defaultItems(horizontal: Boolean): List<String> =
        if (horizontal) listOf("nav_mini", "weather", "music", "lyrics")
        else listOf("weather", "music", "lyrics")

    fun cardOf(key: String): HomeCard? = CARD_BY_KEY[key]

    fun keyOf(card: HomeCard): String = when (card) {
        HomeCard.NAV -> "nav"
        HomeCard.NAV_MINI -> "nav_mini"
        HomeCard.WEATHER -> "weather"
        HomeCard.MUSIC -> "music"
        HomeCard.LYRICS -> "lyrics"
        HomeCard.APPS -> "apps"
        HomeCard.APP_CARD -> APP_CARD
        HomeCard.QUICK -> "quick"
    }

    fun label(key: String): String = when (key) {
        CLOCK -> "大时钟"
        PANE -> "应用容器"
        ROW -> "横滑卡片行"
        COL -> "纵滑卡片列"
        "nav" -> "导航卡"
        "nav_mini" -> "导航简卡"
        "weather" -> "天气卡"
        "music" -> "音乐卡"
        "lyrics" -> "歌词卡"
        "apps" -> "应用宫格"
        APP_CARD -> "应用卡片"
        "quick" -> "快捷卡"
        else -> if (com.example.carlauncher.plugin.PluginProtocol.isPluginKey(key)) {
            com.example.carlauncher.plugin.CardPlugins.label(key)
        } else key
    }

    /** 添加面板里那一行小字：一句话说清这张卡能干什么 */
    fun hint(key: String): String = when (key) {
        CLOCK -> "大字时间 + 日期，直接压壁纸"
        PANE -> "嵌一个应用画面，放地图最合适"
        ROW -> "一张接一张的卡片，横向滑动看更多"
        COL -> "上下叠放的卡片，纵向滑动看更多"
        "nav" -> "完整导航：状态、回家、公司、加油站"
        "nav_mini" -> "只要三个键：搜索、回家、加油站"
        "weather" -> "时间、天气、空气质量"
        "music" -> "正在放的歌，拖高一格就是大黑胶"
        "lyrics" -> "跟着唱到哪一句"
        "apps" -> "整个应用列表，能拖能缩"
        APP_CARD -> "自己挑几个应用，最小一格放一个"
        "quick" -> "常用功能，一屏直达"
        else -> if (com.example.carlauncher.plugin.PluginProtocol.isPluginKey(key)) {
            com.example.carlauncher.plugin.CardPlugins.hint(key)
        } else ""
    }

    // ---------------------------------------------------------------- 读写

    fun load(ctx: Context): List<FreeBox>? = parse(Prefs.homeFreeLayoutRaw(ctx))

    fun save(ctx: Context, boxes: List<FreeBox>) {
        Prefs.setHomeFreeLayoutRaw(ctx, format(boxes))
        version.value++
    }

    fun clear(ctx: Context) {
        Prefs.setHomeFreeLayoutRaw(ctx, "")
        version.value++
    }

    fun paneBox(ctx: Context): FreeBox? =
        load(ctx)?.firstOrNull { it.isPane }

    /** `v2;pane|0.000,0.056,0.472,0.860;row|…|nav_mini,weather;app_card|…||com.foo,com.bar` */
    fun format(boxes: List<FreeBox>): String = PREFIX + boxes.joinToString(";") { b ->
        val head = "%s|%.4f,%.4f,%.4f,%.4f".format(java.util.Locale.ROOT, b.key, b.x, b.y, b.w, b.h)
        val sb = StringBuilder(head)
        if (b.items.isNotEmpty() || b.apps.isNotEmpty()) {
            sb.append('|')
            if (b.items.isNotEmpty()) sb.append(b.items.joinToString(","))
            if (b.apps.isNotEmpty()) {
                sb.append('|')
                sb.append(b.apps.joinToString(","))
            }
        }
        sb.toString()
    }

    // 旧布局可能来自本机、主题或备份。只重写含已移除卡片的已知格式。
    internal fun withoutStatusCards(raw: String): String {
        if (PluginProtocol.KEY_PREFIX !in raw) return raw
        val text = raw.trimStart()
        if (text.startsWith('v') && !isVersioned(text) && !text.startsWith("v1;")) return raw
        if (text.splitToSequence(';', '|', ',').none { PluginProtocol.isStatusOnly(it.trim()) }) return raw
        return parse(raw)?.let(::format).orEmpty()
    }

    fun parse(raw: String): List<FreeBox>? {
        var body = raw.trim()
        if (body.isBlank()) return null
        // 版本前缀：v2; 开头的按当前格式；不认识的版本直接判无效，由调用方回退默认并留档
        if (body.startsWith("v")) {
            val semi = body.indexOf(';')
            if (semi <= 1) return null
            val ver = body.substring(1, semi).toIntOrNull() ?: return null
            if (ver !in 1..FORMAT_VERSION) return null
            body = body.substring(semi + 1)
        }
        val out = ArrayList<FreeBox>()
        body.split(";").forEach { seg ->
            val bar = seg.indexOf('|')
            if (bar <= 0) return@forEach
            val key = seg.substring(0, bar)
            // 已退役的卡不再占位；其余插件即使暂未安装，也保留原位置。
            if (key !in CATALOG && !PluginProtocol.isPageCard(key)) return@forEach
            val parts = seg.substring(bar + 1).split("|")
            val nums = parts[0].split(",").mapNotNull { it.trim().toFloatOrNull() }
            if (nums.size != 4) return@forEach
            val items = if (parts.size > 1) {
                val keys = parts[1].split(",").map { it.trim() }
                val kept = keys.filter { it in SCROLL_ITEMS || PluginProtocol.isPageCard(it) }.distinct()
                // 清空后的滚动行/列要一起删除，否则空列表会重新填入天气、音乐等默认卡。
                if ((key == ROW || key == COL) && kept.isEmpty() &&
                    keys.any { it == "drive" || PluginProtocol.isStatusOnly(it) }) return@forEach
                kept
            } else emptyList()
            val apps = if (parts.size > 2) {
                parts[2].split(",").map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            } else emptyList()
            out += FreeBox(
                key = key,
                x = nums[0].coerceIn(0f, 1f),
                y = nums[1].coerceIn(0f, 1f),
                w = nums[2].coerceIn(0.05f, 1f),
                h = nums[3].coerceIn(0.05f, 1f),
                items = items,
                apps = apps
            )
        }
        return out.takeIf { it.isNotEmpty() }
    }

    // ---------------------------------------------------------------- 从主题版式落成盒子

    /**
     * 把当前主题版式"拍平"成盒子。
     *
     * 这一步必须精确：用户捏合进来时画面不能跳。所以每个位置都照抄
     * [com.example.carlauncher.ui.HomeDashboard] 里那两条排版分支的算法
     * （竖排一列 / 底部一行），不是另算一套。
     *
     * @param pageW/pageH 页面矩形的像素尺寸（等于 HomeCanvas 的 Box 尺寸）
     */
    fun fromSpec(
        spec: HomeLayoutSpec,
        compact: Boolean,
        pageW: Float,
        pageH: Float,
        density: Float,
        padTopPx: Float,
        padBottomPx: Float,
        bottomBarPx: Float
    ): List<FreeBox> {
        if (pageW <= 0f || pageH <= 0f) return emptyList()
        val m = Grid.metrics(pageW, pageH, density)
        val out = ArrayList<FreeBox>()

        // 容器占几列：主题给的比例（61.8%）换成格数，再夹到"能放应用"的下限
        // 这一段全按**整格**算（好读），落成盒子时再乘 SUB 换成半格单位。
        val split = if (compact) spec.pane.splitCompact else spec.pane.split
        val paneCols = (m.cols * split / (split + 1f)).roundToInt()
            .coerceIn(Grid.minSpans(PANE).first, m.cols - 1)
        val cardCols = m.cols - paneCols
        val sideLeft = spec.pane.side == PaneSide.LEFT
        val paneCol = if (sideLeft) 0 else m.cols - paneCols
        val cardCol = if (sideLeft) paneCols else 0
        val u = Grid.SUB

        if (spec.cards.flow == CardsFlow.SIDE) {
            out += Grid.boxOf(PANE, paneCol * u, 0, paneCols * u, m.unitsY, m)

            // 竖排那一列怎么分行：先保底（每张卡的最小跨度），余下的行按权重补给大的。
            // 以前是按比例一直分到底，权重差一点就滑到下一格，天气卡会被压成 1 行、
            // 内容直接裁掉 —— 现在是"先够用，再变大"。
            val slots = spec.cards.slots
            val minRows = slots.map { Grid.minSpans(keyOf(it.card)).second }
            val rowsPer = IntArray(slots.size) { minRows[it].coerceAtLeast(1) }
            var extra = m.rows - rowsPer.sum()
            if (extra > 0) {
                val order = slots.indices.sortedByDescending { slots[it].weight }
                var i = 0
                while (extra > 0) {
                    rowsPer[order[i % order.size]]++
                    extra--
                    i++
                }
            } else if (extra < 0) {
                // 屏太矮，装不下所有卡片的保底尺寸：从最后一张往前压，绝不越界
                var total = rowsPer.sum()
                var i = rowsPer.size - 1
                while (total > m.rows && i >= 0) {
                    if (rowsPer[i] > 1) {
                        rowsPer[i]--
                        total--
                    } else {
                        i--
                    }
                }
            }
            var row = 0
            slots.forEachIndexed { i, slot ->
                val rh = rowsPer[i].coerceAtMost(m.rows - row)
                if (rh <= 0) return@forEachIndexed
                out += Grid.boxOf(keyOf(slot.card), cardCol * u, row * u, cardCols * u, rh * u, m)
                row += rh
            }
        } else {
            // 底部一行：容器缩在上面，卡片贴着底栏排一行
            val cardRows = (spec.cards.rowHeight.value * density / m.cellH)
                .roundToInt().coerceIn(1, 3)
            val paneRows = (m.rows - cardRows)
                .coerceAtLeast(Grid.minSpans(PANE).second)
            out += Grid.boxOf(PANE, paneCol * u, 0, paneCols * u, paneRows * u, m)

            val slots = spec.cards.slots
            val weights = slots.map { if (it.weight > 0f) it.weight else 1f }
            val sum = weights.sum().takeIf { it > 0f } ?: 1f
            var col = 0
            slots.forEachIndexed { i, slot ->
                val want = (m.cols * weights[i] / sum).roundToInt().coerceAtLeast(1)
                val cw = want.coerceAtMost(m.cols - col).coerceAtLeast(1)
                out += Grid.boxOf(
                    keyOf(slot.card), col * u, (m.rows - cardRows) * u, cw * u, cardRows * u, m
                )
                col += cw
            }
        }
        return out
    }

    /** 竖排一列时的默认权重（主题没写就用这套），和 HomeDashboard 的档位一致 */
    private fun defaultWeight(card: HomeCard): Float = when (card) {
        HomeCard.NAV -> 1.30f
        HomeCard.NAV_MINI -> 1.10f
        HomeCard.WEATHER -> 0.96f
        HomeCard.MUSIC -> 0.82f
        HomeCard.LYRICS -> 0.86f
        HomeCard.APPS -> 1.40f
        HomeCard.APP_CARD -> 1f
        HomeCard.QUICK -> 1f
    }

    // ---------------------------------------------------------------- 吸附

    /**
     * 把一条边吸到"页面边 / 中线 / 其它元素的边"上。
     *
     * 只在 [tol] 以内才吸（同样是比例），否则原样返回 —— 不吸的时候必须让手
     * 走得动。以前这里还顺手往网格上对，结果是每一帧都被拉回同一格，拖起来
     * 像被粘住；网格吸附改成松手时再做。
     */
    fun snapEdge(value: Float, candidates: List<Float>, tol: Float): Float {
        var best = value
        var bestD = tol
        candidates.forEach { c ->
            val d = abs(c - value)
            if (d < bestD) {
                best = c
                bestD = d
            }
        }
        return best
    }

    /** 松手以后往 8dp 的网格上对一下，让几个元素之间有共同的边线 */
    fun snapToGrid(value: Float, stepPx: Float, page: Float, tolPx: Float): Float {
        if (page <= 0f) return value
        val step = stepPx / page
        val tol = tolPx / page
        val grid = (value / step).roundToInt() * step
        return if (abs(grid - value) <= tol) grid else value
    }

    /** 拖动时的吸附候选：页面中线、两条边、其它盒子的四边 */
    fun snapCandidates(boxes: List<FreeBox>, moving: FreeBox, axis: Int): List<Float> {
        val list = ArrayList<Float>()
        list += if (axis == 0) listOf(0.5f, 0f, 1f) else listOf(0.5f, 0f, 1f)
        boxes.forEach { b ->
            if (b.key == moving.key) return@forEach
            if (axis == 0) {
                list += b.x; list += b.right
            } else {
                list += b.y; list += b.bottom
            }
        }
        return list
    }

    fun clampBox(b: FreeBox): FreeBox = b.copy(
        x = b.x.coerceIn(0f, max(0f, 1f - b.w)),
        y = b.y.coerceIn(0f, max(0f, 1f - b.h)),
        w = b.w.coerceIn(0.08f, 1f),
        h = b.h.coerceIn(0.06f, 1f)
    )

    fun clampSize(b: FreeBox): FreeBox = b.copy(
        w = min(b.w, 1f - b.x),
        h = min(b.h, 1f - b.y)
    )
}

/**
 * 首页现在用的是哪一套卡片集（classic / byd）。
 *
 * style 本来是版式数据的一部分，只有渲染那一刻知道。但"添加元素"面板要按同一套
 * 外观画预览，所以画首页时把名字记在这里。没渲染过就是 classic —— 预览宁可保守，
 * 也不能拿一套主题的外观去冒充另一套。
 */
object HomeStyleRuntime {
    val style = androidx.compose.runtime.mutableStateOf("classic")
}

/**
 * 顶块被拖动时，让页面里的真实内容跟着手指走。
 *
 * 编辑层是一个独立覆盖层：它拖动边框的时候，底下的卡片/滚动行如果不知道这件事，
 * 就会出现"框走了、卡片还在原地"的错位。这里把位移（页面比例，和 FreeBox 同一套坐标）
 * 暴露给 [com.example.carlauncher.ui.HomeDashboard] 里的内容层，用 graphicsLayer 的
 * lambda 读取 —— 每帧只更新绘制层，不触发整页重组。
 */
object LayoutDragVisual {
    val key = mutableStateOf<String?>(null)
    val dx = mutableFloatStateOf(0f)
    val dy = mutableFloatStateOf(0f)

    fun start(k: String) {
        key.value = k
        dx.value = 0f
        dy.value = 0f
    }

    fun move(x: Float, y: Float) {
        dx.value = x
        dy.value = y
    }

    fun clear() {
        key.value = null
        dx.value = 0f
        dy.value = 0f
    }
}
