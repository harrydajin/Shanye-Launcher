package com.example.carlauncher.ui.home

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.example.carlauncher.data.Prefs

/**
 * 一页的版式契约：这一页能放哪些元素、没改过时默认怎么摆、面板里怎么叫。
 *
 * 这是"任何页面都能编辑"的落点 —— 首页、音乐页、以后的每一页都只是
 * 一份 [PageLayoutSpec]，页面自己不再写死"左边多宽、右边多大"。
 *
 * 三件东西分层，跟 Launcher3 的 `DeviceProfile / ItemConfiguration / CellLayout`
 * 是一一对应的：
 *  - [PageLayouts] 管读写（一行文本进 Prefs，格式由 [FreeLayouts] 定义）
 *  - [PageLayoutsRuntime] 管内存里那份草稿（编辑时页面和编辑层读同一份）
 *  - [PageLayoutSpec] 管"这一页有什么"
 */
class PageLayoutSpec(
    val page: String,
    /** 添加面板里能挑的元素，按展示顺序 */
    val catalog: List<String>,
    val label: (String) -> String,
    val hint: (String) -> String
)

object PageLayouts {

    const val HOME = "home"
    const val MUSIC = "music"
    const val APPS = "apps"

    private val HomePage = PageLayoutSpec(
        page = HOME,
        catalog = FreeLayouts.CATALOG,
        label = FreeLayouts::label,
        hint = FreeLayouts::hint
    )

    /**
     * 音乐页和首页长得一模一样 —— 同一份元素表、同一套卡片、同一张网格。
     *
     * 一页与另一页的区别只是"默认摆了什么"和底栏上那个图标，不是"能放什么"。
     * 想往音乐页再加一张导航卡，跟往首页加是同一件事。
     */
    private val MusicPage = PageLayoutSpec(
        page = MUSIC,
        catalog = FreeLayouts.CATALOG,
        label = FreeLayouts::label,
        hint = FreeLayouts::hint
    )

    /**
     * 应用页：整块应用宫格。
     *
     * "所有应用 N 个"是这张卡的抬头，跟下面的图标是一个整体 —— 抬头和图标的
     * 关系是同一张卡里的布局，不是页面上两块能分开摆的东西。
     */
    private val AppsPage = PageLayoutSpec(
        page = APPS,
        catalog = listOf(AppPageLayouts.GRID),
        label = {
            when (it) {
                AppPageLayouts.GRID -> "应用宫格"
                else -> it
            }
        },
        hint = {
            when (it) {
                AppPageLayouts.GRID -> "所有应用 + 应用列表，一整块"
                else -> ""
            }
        }
    )

    fun spec(page: String): PageLayoutSpec = when (page) {
        MUSIC -> MusicPage
        APPS -> AppsPage
        else -> HomePage
    }

    // ---------------------------------------------------------------- 读写

    fun load(ctx: Context, page: String): List<FreeBox>? {
        val original = Prefs.pageLayoutRaw(ctx, page)
        val stored = FreeLayouts.withoutStatusCards(original)
        if (stored != original) Prefs.setPageLayoutRaw(ctx, page, stored)
        if (stored.isBlank()) return null
        val raw = FreeLayouts.parse(stored)
        // 元素表改过（比如音乐页原来的 deck / cover / controls 收成了通用的
        // music + lyrics）：盘上那份旧摆法里有些 key 现在已经不存在了。
        // 留着它就是"左边空一块"，用户还以为自己删过东西。整页作废回默认更干净。
        val known = spec(page).catalog
        // 插件卡是动态 key（plugin:<pkg>/<id>），不在固定元素表里，但一样是合法元素；
        // 只按 CATALOG 校验会把整页判废、悄悄退回主题版式。
        val valid = raw != null && raw.all {
            it.isPane || it.key in known ||
                com.example.carlauncher.plugin.PluginProtocol.isPageCard(it.key)
        }
        if (!valid) {
            // 损坏或来自更新版本的版式：原文归档到备份目录，再回退主题默认
            com.example.carlauncher.data.ConfigSnapshots.preserveCorrupt(ctx, "layout_$page", stored)
            Prefs.setPageLayoutRaw(ctx, page, "")
            return null
        }
        return raw
    }

    fun save(ctx: Context, page: String, boxes: List<FreeBox>) {
        com.example.carlauncher.data.ConfigSnapshots.capture(ctx, "before_layout_$page")
        Prefs.setPageLayoutRaw(ctx, page, FreeLayouts.format(boxes))
        FreeLayouts.version.value++
    }

    fun clear(ctx: Context, page: String) {
        com.example.carlauncher.data.ConfigSnapshots.capture(ctx, "before_layout_clear_$page")
        Prefs.setPageLayoutRaw(ctx, page, "")
        FreeLayouts.version.value++
    }

    /**
     * 当前首页版式里是不是真的有一个"应用容器"格子。
     *
     * 不是每个主题都有容器：比亚迪那套首屏是"大时钟 + 横滑卡片行"，压根没留容器。
     * 首页版式被改成没有 pane 格时，应用容器也没有地方可画 —— 此时还去恢复/搬运
     * 容器应用，只会把任务塞进一块看不见的屏，用户点图标就像没反应。
     *
     * boxes 为 null 表示没有自定义/主题首屏，页面会按 HomeLayouts 的默认 spec 画，
     * 那条默认路一定有容器格，所以这里返回 true。
     */
    fun homeHasPane(ctx: Context): Boolean {
        if (HomeLayoutsRuntime.boxes.value == null) {
            PageLayoutsRuntime.reload(ctx, HOME)
        }
        val boxes = HomeLayoutsRuntime.boxes.value
        return boxes == null || boxes.any { it.isPane }
    }

    /**
     * 这一页"没改过"时长什么样。
     *
     * 设置里的「恢复主题版式」和编辑层的「本页复原」都要立刻把画面摆回来，
     * 不能只清盘等下次重进 —— 所以默认版式得能在任何地方算出来，而不只活在
     * 各页自己的 Composable 里。这也是"每页都是同一套模型"的一部分：
     * 默认摆法是一份数据，不是某一页的私有逻辑。
     */
    fun defaultBoxes(
        ctx: Context,
        page: String,
        pageW: Float,
        pageH: Float,
        density: Float,
        compact: Boolean
    ): List<FreeBox> {
        if (pageW <= 0f || pageH <= 0f) return emptyList()
        val m = Grid.metrics(pageW, pageH, density)
        return when (page) {
            MUSIC -> MusicDefaultLayout.boxes(m)
            APPS -> AppPageLayouts.boxes(m)
            else -> {
                // 主题自带版式优先：比亚迪那版是"大时钟 + 一排可滑卡片、没有容器"，
                // 跟通用的"容器 + 导航 + 音乐"是两种版式，不该让用户自己摆一遍。
                themeHome(ctx) ?: FreeLayouts.fromSpec(
                    spec = HomeLayouts.of(com.example.carlauncher.theme.resolvedTheme(ctx)),
                    compact = compact,
                    pageW = pageW,
                    pageH = pageH,
                    density = density,
                    padTopPx = 0f,
                    padBottomPx = 0f,
                    bottomBarPx = 0f
                )
            }
        }
    }

    /**
     * 主题声明的首屏版式，并把里面点名的默认应用按本机已装应用解析一遍。
     *
     * 目标应用在本机没装时，用同功能应用替代；连替代都没有就丢掉该位。
     * 用户自己保存的版式不走这里，避免改动用户的手动选择。
     */
    fun themeHome(ctx: Context): List<FreeBox>? {
        val boxes = com.example.carlauncher.theme.resolvedTheme(ctx)
            .defaultHome
            ?.let { FreeLayouts.parse(it) }
            ?: return null
        return boxes.map { box ->
            if (box.apps.isEmpty()) box
            else box.copy(
                apps = box.apps
                    .mapNotNull { com.example.carlauncher.data.DefaultAppResolver.resolve(ctx, it) }
                    .distinct()
            )
        }
    }
}

/**
 * 音乐页的默认摆法：左边一张音乐卡、右边一张歌词卡。
 *
 * 跟首页一样是格子算出来的，只是条目不同 —— 所以它不是"音乐页专属版式"，
 * 只是这一页默认放哪两张卡。
 */
object MusicDefaultLayout {
    const val MUSIC = "music"
    const val LYRICS = "lyrics"

    fun boxes(m: Grid.Metrics): List<FreeBox> {
        // 左卡占 5 个整格 = 10 个单位；其余全给歌词卡（单位坐标，见 Grid.SUB）
        val leftUnits = minOf(5 * Grid.SUB, m.unitsX)
        val rightUnits = (m.unitsX - leftUnits).coerceAtLeast(1)
        return listOf(
            Grid.boxOf(Slot(MUSIC, 0, 0, leftUnits, m.unitsY), m),
            Grid.boxOf(Slot(LYRICS, leftUnits, 0, rightUnits, m.unitsY), m)
        )
    }
}

/**
 * 每一页当前生效的盒子（`null` = 没改过，页面按主题默认版式走）。
 *
 * 编辑时这里就是草稿：拖动、缩放直接改这一份，页面和编辑层读同一份，
 * 所以框跟着手走、卡片也跟着框走。按「完成」才落盘。
 */
object PageLayoutsRuntime {

    private val states = HashMap<String, MutableState<List<FreeBox>?>>()

    fun boxes(page: String): MutableState<List<FreeBox>?> =
        states.getOrPut(page) { mutableStateOf(null) }

    fun reload(ctx: Context, page: String) {
        // 盘上没有自定义时不能直接留 null —— 那会退回"按主题 spec 比例铺"的老画法，
        // 主题自己声明的首屏（比亚迪：大时钟 + 一排可滑卡片）就没机会生效。
        // 这里把主题默认当成"未改过时的版式"喂进去，两者是同一种数据。
        boxes(page).value = PageLayouts.load(ctx, page) ?: themeSeed(ctx, page)
    }

    /**
     * 主题自带的首屏版式（没有就是 null）。
     *
     * 只首页有这一说：音乐页、应用页的默认摆法本来就是按格子算出来的固定两三种，
     * 主题没必要再声明一遍。
     */
    private fun themeSeed(ctx: Context, page: String): List<FreeBox>? =
        if (page == PageLayouts.HOME) PageLayouts.themeHome(ctx) else null

    fun update(page: String, list: List<FreeBox>) {
        boxes(page).value = list
        LayoutEdit.dirty = true
    }
}

/**
 * 跨页跳转请求。
 *
 * 设置页要能"直接去某一页并开始编辑"，但设置页自己切不了页（页在 MainActivity 的
 * pager 里）。这里放一个待办，MainActivity 看到就切页、顺手拉编辑层。
 */
object PageNav {
    val pending = mutableStateOf<String?>(null)

    fun request(page: String) {
        pending.value = page
    }
}

/**
 * 应用页的默认版式：整页一块宫格（抬头已经在卡里了）。
 *
 * 用格算而不是比例算 —— 换分辨率时格子表自己会变，这里跟着变，
 * 不需要再写一套比例。
 */
object AppPageLayouts {
    const val GRID = "apps"

    val CATALOG = listOf(GRID)

    fun boxes(m: Grid.Metrics): List<FreeBox> = listOf(
        Grid.boxOf(Slot(GRID, 0, 0, m.unitsX, m.unitsY), m)
    )
}

/**
 * 首页那份的旧入口。
 *
 * 首页是第一个接进来的页面，外面还有一堆调用点写着 `HomeLayoutsRuntime`；
 * 现在它只是 [PageLayoutsRuntime] 的一个别名，不再自己存状态。
 */
object HomeLayoutsRuntime {
    val boxes: MutableState<List<FreeBox>?>
        get() = PageLayoutsRuntime.boxes(PageLayouts.HOME)

    fun reload(ctx: Context) = PageLayoutsRuntime.reload(ctx, PageLayouts.HOME)

    fun update(list: List<FreeBox>) = PageLayoutsRuntime.update(PageLayouts.HOME, list)
}
