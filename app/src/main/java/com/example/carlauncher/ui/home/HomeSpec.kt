package com.example.carlauncher.ui.home

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.carlauncher.theme.AppTheme

/**
 * 首页版式描述。
 *
 * 以前"首页怎么摆"是 `HomeDashboard` 里的两条硬分支：`if (id == "byd")` 走一套
 * Row/Column，否则走另一套。加了第三套版式就得再写一条 if，主题包更没法自己声明。
 *
 * 现在首页只做一件事：把这份描述渲染出来。描述里明确三类元素 ——
 *   1. **容器**（[PaneSpec]）：那块常驻的应用虚拟屏，放左边还是右边、
 *      占多少宽、上下留多少，是版式的一部分，不是页面的常量；
 *   2. **卡片**（[CardsSpec]）：哪几张卡、按什么顺序、是竖排一列还是底部横排一行，
 *      每张占多少权重；
 *   3. **菜单栏**：不在这里，走 [com.example.carlauncher.theme.ChromeTokens] ——
 *      高度、透明度、是否悬浮圆角条都是主题参数。
 *   另外还有可选的**大时钟**（[HomeLayoutSpec.bigClock]），比亚迪那套压在左上角。
 *
 * 数据来源有三个：主题对象里直接给（山野 / 比亚迪），主题包 JSON 里声明
 * （`home` 段），都没有就落 [Classic]。
 */
enum class PaneSide { LEFT, RIGHT }

/** 卡片怎么流：右侧一列 / 底部一行 */
enum class CardsFlow { SIDE, BOTTOM }

/** 首页能出现的卡片种类。真正的绘制在 HomeDashboard 的注册表里 */
enum class HomeCard { NAV, NAV_MINI, WEATHER, MUSIC, LYRICS, QUICK, APPS, APP_CARD }

/**
 * 一张卡在版式里的位置信息。
 *
 * [weight] 为 0 表示"按主题的 LayoutTokens 里那档权重"（竖排一列时用），
 * 底部横排这种版式没现成令牌，就直接写死在这里。
 */
data class CardSlot(val card: HomeCard, val weight: Float = 0f)

/**
 * 容器（虚拟屏）那一格。
 *
 * @param split 占宽权重（相对右栏/剩余空间）；compact 是设置里"紧凑"档的取值
 * @param reserveWhenOutside 容器由桌面外层常驻绘制时，页面里还要不要留出这块位置。
 *   山野要留（不留右栏会铺满整屏被容器盖住）；比亚迪不留（它底下那一行卡片自己
 *   有完整边距，留空反而把卡片挤窄）。
 */
data class PaneSpec(
    val side: PaneSide = PaneSide.LEFT,
    /** 和山野现在这版对齐；别的主题可以在包里自己给 */
    val split: Float = 1.52f,
    val splitCompact: Float = 1.05f,
    val gap: Dp = 12.dp,
    val topInset: Dp = 2.dp,
    val bottomInset: Dp = 4.dp,
    val reserveWhenOutside: Boolean = true,
)

/**
 * 卡片区。
 *
 * @param style 卡片实现集的名字："classic"（山野那套玻璃卡）/ "byd"（DiLink 矮卡）。
 *   页面按这个名字去注册表里取绘制函数，不再判断主题 id。
 * @param rowHeight 底部横排时的整行高度
 * @param bottomExtra 底部横排离底栏再留多少
 */
data class CardsSpec(
    val flow: CardsFlow = CardsFlow.SIDE,
    val style: String = "classic",
    val slots: List<CardSlot> = listOf(
        CardSlot(HomeCard.NAV),
        CardSlot(HomeCard.WEATHER),
        CardSlot(HomeCard.MUSIC)
    ),
    val gap: Dp = 10.dp,
    val rowHeight: Dp = 96.dp,
    val bottomExtra: Dp = 10.dp,
)

data class HomeLayoutSpec(
    val pane: PaneSpec = PaneSpec(),
    val cards: CardsSpec = CardsSpec(),
    /** 左上角压一个大时钟（比亚迪那套），页边距之外还要再进 16dp */
    val bigClock: Boolean = false,
)

object HomeLayouts {

    /** 山野：左容器 + 右栏三卡（导航 / 天气 / 音乐） */
    val Classic = HomeLayoutSpec()

    /** 比亚迪：大时钟压左上，容器缩进到时钟下方，底部横排音乐 / 快捷 / 天气 */
    val Byd = HomeLayoutSpec(
        pane = PaneSpec(
            split = 1.78f,
            splitCompact = 1.2f,
            gap = 16.dp,
            topInset = 116.dp,
            bottomInset = 186.dp,
            reserveWhenOutside = false
        ),
        cards = CardsSpec(
            flow = CardsFlow.BOTTOM,
            style = "byd",
            slots = listOf(
                CardSlot(HomeCard.MUSIC, weight = 1.12f),
                CardSlot(HomeCard.QUICK, weight = 1f),
                CardSlot(HomeCard.WEATHER, weight = 0.95f)
            ),
            rowHeight = 96.dp
        ),
        // 大时钟改成一枚可拖可缩的元素（FreeLayouts.CLOCK），不再由版式硬画一个叠层。
        // 硬画的那个和"时钟卡"会同时出现在左上，两块钱叠在一起。
        bigClock = false
    )

    /** 主题对象自带就用自己的；没有就回落到山野那套（绝大多数主题都这样） */
    fun of(theme: AppTheme): HomeLayoutSpec = theme.homeLayout ?: Classic
}
