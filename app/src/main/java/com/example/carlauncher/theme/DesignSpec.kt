package com.example.carlauncher.theme

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 桌面风格的"骨架参数"。
 *
 * 这里放的是**和颜色无关**的东西：圆角、栏高、内边距、动效时长、背景构成。
 * 换一套主题时，颜色由 Tokens 给，风格由这里给 —— 两者分开，才能做出
 * "同一套色板、两种气质"的主题（比如同样的冰蓝，一个圆润一个硬朗）。
 *
 * 所有默认值都等于 v280 这一版的实际取值，所以不改任何字段时，画面和现在
 * 一个像素都不差。
 */

/** 卡片与控件的形状语言 */
data class ShapeTokens(
    /** 大卡片圆角：首页天气卡、导航卡、音乐卡 */
    val cardCorner: Dp = 24.dp,
    /** 紧凑卡 / 小格子的圆角 */
    val cardCornerCompact: Dp = 18.dp,
    /** 胶囊、chip、小块按钮 */
    val chipCorner: Dp = 16.dp,
    /** 搜索条那种整条圆角 */
    val barCorner: Dp = 21.dp,
    /** 卡片描边开关与粗细 */
    val cardBorder: Boolean = true,
    val borderWidth: Dp = 1.dp,
    /** 卡片底色额外透明度（乘在 Tokens.surface 的 alpha 上）：1 = 保持色板给的透明度 */
    val cardAlpha: Float = 1f,
    /** 按钮/卡片的按压缩放，1f = 不做缩放动画。只作用于 PressableBox 一类按钮 */
    val pressScale: Float = 0.96f,
    /**
     * 卡片投影高度（0 = 不投）。实景照片当底时，半透明卡片和背景同色，
     * 不压一点影子就"分不出哪是卡、哪是图"—— 原型里靠 --shadow 干这件事。
     */
    val cardShadow: Dp = 0.dp,
    /**
     * 卡面自绘玻璃渐变（ARGB，0 = 不用，仍走 [Tokens.cardBrush]）。
     *
     * 比亚迪那套原厂视觉是"深色玻璃压在实景上"：左上角一层白光晕、
     * 再往下压深，配 1px 亮描边和一条顶部高光线。这三件事色板（surface）
     * 表达不了 —— surface 还要给面板、输入框用，所以单独开两个色位。
     * 给了 [cardTintTop] 就整张卡改用这组渐变，透明度全写在 alpha 里。
     */
    val cardTintTop: Long = 0,
    val cardTintBottom: Long = 0,
    /** 卡面描边色（0 = 用 Tokens.hairline）。玻璃卡需要更亮的边才立得住 */
    val cardBorderColor: Long = 0,
    /**
     * 玻璃卡：卡面按"白天白玻璃 / 夜里深玻璃"跟日夜走，颜色取色板的 surface，
     * 只有透明度在变。
     *
     * 原厂那种卡的关键不是"深"，是"薄"——壁纸要透得出来，卡才像浮在上面。
     * 写死一组 RGBA 做不到：白天是白玻璃（浅色壁纸上面压深色会像补丁），
     * 夜里是深玻璃，两者色相相反，只能让卡面跟着 surface 的日夜过渡走。
     */
    val glassCard: Boolean = false,
)

/**
 * 上下两条菜单栏。
 *
 * 默认是"贴边通栏 + 半透明渐变"，和卡片同色系。想做悬浮胶囊式的主题，
 * 把 floating 打开、给 corner 一个圆角、再加左右留白即可，页面代码不用动。
 */
data class ChromeTokens(
    // ---- 顶栏 ----
    val topHeight: Dp = 44.dp,
    val topPaddingH: Dp = 32.dp,
    /** 时钟字号 */
    val clockSize: TextUnit = 22.sp,
    /** 顶栏右侧每个图标的触摸块尺寸 */
    val iconSize: Dp = 30.dp,
    /** 顶栏底色不透明度（0 = 全透，1 = 完全遮住） */
    val topAlpha: Float = 0.25f,
    /** 浅底时的补偿量：浅色主题栏底太透会糊不住字，默认往上抬一点 */
    val topLightBoost: Float = 0.55f,
    /** true = 顶栏变成浮起的圆角条，两侧留白 */
    val topFloating: Boolean = false,
    val topCorner: Dp = 0.dp,
    val topInsetH: Dp = 0.dp,
    val topInsetTop: Dp = 0.dp,
    /**
     * 顶栏左侧改成一枚日期（"12月15日 周一"）而不是时间。
     *
     * 比亚迪原厂的时间是压在桌面左上的大时钟（[TypeTokens.display]），顶栏
     * 那一行只留日期和天气，时间再放一次就重复了。
     */
    val topShowDate: Boolean = false,
    /** 日期字号（topShowDate 打开时生效） */
    val topDateSize: TextUnit = 14.sp,
    /** 顶栏右侧图标的间距 */
    val topIconGap: Dp = 8.dp,

    // ---- 底栏 ----
    val bottomHeight: Dp = 70.dp,
    val bottomHeightCompact: Dp = 60.dp,
    /** 底栏主图标尺寸（线性图标） */
    val bottomIconSize: Dp = 34.dp,
    val bottomIconSizeCompact: Dp = 30.dp,
    /**
     * 底栏里"真应用图标"（高德、QQ 音乐那种实心方图）的尺寸，0 = 按线性图标 + 8dp 推。
     *
     * 这两类图标不该绑在一起：线性图标是描边，放大就变粗、变笨；应用图标是
     * 实心方图，太小又认不出。比亚迪那套底栏就是"功能图标小、应用图标大"。
     */
    val bottomAppIconSize: Dp = 0.dp,
    /** 中间三个常驻页的点击块 */
    val bottomTabSize: Dp = 58.dp,
    val bottomTabSizeCompact: Dp = 52.dp,
    /** 底栏底色不透明度 */
    val bottomAlpha: Float = 0.55f,
    val bottomLightBoost: Float = 0.45f,
    val bottomFloating: Boolean = false,
    val bottomCorner: Dp = 0.dp,
    val bottomInsetH: Dp = 0.dp,
    val bottomInsetBottom: Dp = 0.dp,
    /** 底栏两端内边距 */
    val bottomPaddingStart: Dp = 14.dp,
    val bottomPaddingEnd: Dp = 12.dp,
    /**
     * 底栏永远是深色。
     *
     * 默认底栏跟着主题走：白天浅色条 + 深色图标，夜里深色条 + 白图标。
     * 有的版式（比亚迪那套）白天也是一条深色通栏，压在图底下更像车机原厂，
     * 打开这个开关就不再按昼夜翻转。
     */
    val bottomAlwaysDark: Boolean = false,
    /** 底栏格间距（原厂那套是 22dp，格与格之间松一点才不挤） */
    val bottomGap: Dp = 10.dp,
    /** 底栏格间距（紧凑屏） */
    val bottomGapCompact: Dp = 6.dp,
    /**
     * 左右两段的固定宽度（0 = 不固定，按内容从两端排）。
     *
     * 原厂是"两侧各 232px 的固定段 + 中间弹性段"，三段之间还有一根竖分隔线。
     * 固定宽度以后中间那段永远真实居中，不会因为两侧塞了几个应用而偏移。
     */
    val bottomZoneWidth: Dp = 0.dp,
    /** 段间竖分隔线（配合 [bottomZoneWidth] 用） */
    val bottomZoneDivider: Boolean = false,
    /**
     * 段间竖线的长度。
     *
     * 原厂那根线**不通栏高**：一条 62 高的底栏里，线只占中间一小段，
     * 用来"点出三段"，而不是把底栏切成三块。0 表示沿用旧行为（56dp）。
     */
    val bottomDividerHeight: Dp = 0.dp,
    /**
     * 底栏/顶栏走扁平磨砂：单色半透明，不叠渐变、不打高光。
     * 深色通栏（[bottomAlwaysDark]）的主题靠这个把"渐变玻璃条"压成"一块磨砂片"。
     */
    val bottomFlat: Boolean = false,
    /** 选中态用主题强调色（淡底 + 亮图标），而不是白底 */
    val bottomAccentSelect: Boolean = false,
    /**
     * 选中态固定色（0 = 用强调色）。
     *
     * 比亚迪原厂那颗选中键是固定的 #6FB6FF —— 它不跟色板走：用户把整体换成
     * 绿色系时，底栏那颗"当前页"还是蓝的。写死在这个位子上，别的主题不受影响。
     */
    val bottomSelectTint: Long = 0,
)

/** 页面切换、按压的节奏 */
data class MotionTokens(
    /** 左右翻页动画时长 */
    val pageSwitchMs: Int = 320,
    /** 卡片/按钮按下反馈时长 */
    val pressMs: Int = 90,
)

/**
 * 页面背景的构成。
 *
 * [BackdropKind.GRADIENT] 是同色系三段渐变（内置五套都用这个）。
 * [BackdropKind.SKY] 是"天色 + 层叠山峦 + 雾"的实景底（home-v3 那套），
 * 卡片做成半透明浮在上面才有意义。
 */
enum class BackdropKind { GRADIENT, SKY }

/** 音乐页的版式皮肤 */
enum class MusicSkin { CLASSIC, TURNTABLE }

/** 实景底的一组颜色（天空三段 + 四层山 + 雾） */
data class SkyColors(
    val top: Long,
    val mid: Long,
    val bottom: Long,
    val hillFar: Long,
    val hillMid: Long,
    val hillNear: Long,
    val hillNearest: Long,
    /** 带 alpha 的 ARGB，雾的浓度写在 alpha 里 */
    val mist: Long,
)

/**
 * 页面背景的构成。
 *
 * [BackdropKind.GRADIENT] 是同色系三段渐变（内置五套都用这个）。
 * [BackdropKind.SKY] 是"天色 + 层叠山峦 + 雾"的实景底（home-v3 那套），
 * 卡片做成半透明浮在上面才有意义；日/夜各给一组色，由背景按当前明暗挑选。
 */
data class BackdropTokens(
    val kind: BackdropKind = BackdropKind.GRADIENT,
    val gradient: Boolean = true,
    /** 渐变三段的中间那一档的比重：0 = 两段直上直下，1 = 中间色占满 */
    val midWeight: Float = 0.5f,
    /** 音乐页雾团数量，0 = 不要雾 */
    val fogCount: Int = 3,
    /** 雾的强度 0..1 */
    val fogStrength: Float = 1f,

    /** SKY 用的两套实景色 */
    val skyDay: SkyColors? = null,
    val skyNight: SkyColors? = null,

    /** 卡片用单色 rgba，而不是上下渐变（HTML 版就是纯 rgba） */
    val cardFlat: Boolean = false,
    /**
     * 实景底用的两套真壁纸（drawable 资源 id，0 = 没有）。
     * 给了图就画图（日间那张常驻、夜间那张按 darkness 叠上来），
     * 没给才退回 [SkyBackdrop] 那套矢量天色 + 山 —— 图是主菜，矢量只是兜底。
     */
    val wallDay: Int = 0,
    val wallNight: Int = 0,

    /**
     * 深色下给应用容器画面压多暗（0 = 不压，1 = 全黑）。
     *
     * 只对"不跟系统深浅"的第三方应用有意义：高德车机版就属于这类 —— 它按大灯信号 /
     * 日出日落自己切日夜，不读 Android 的 uiMode，桌面切深色时它还是白底图。
     * 给它压一层冷调暗幕，视觉上和周围的深色卡才是一套。
     *
     * 这是**视觉对齐**，不是应用的原生夜间配色（原生夜间是深底 + 亮路）；
     * 压过头会发灰、字发虚，所以别超过 0.45。
     */
    val paneDim: Float = 0f,
)

/** 标题/正文/小字三档字号，页面代码只引用档位，不写死数值 */
data class TypeTokens(
    /** 首页时间那种超大数字 */
    val display: TextUnit = 40.sp,
    val displayCompact: TextUnit = 34.sp,
    val title: TextUnit = 24.sp,
    val titleCompact: TextUnit = 21.sp,
    val subtitle: TextUnit = 13.sp,
    val caption: TextUnit = 12.sp,
    /** 顶栏时钟用 TextStyle，方便主题换字重 */
    val clock: TextStyle = TextStyle(fontSize = 22.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
)

/**
 * 版面尺寸：卡片怎么摆。
 *
 * 这里放"改了就换版式"的数：分栏比例、三张卡各占多高、左栏多宽、抽屉一行几个。
 * 全是比例或容器尺寸，页面用 weight/width 引用，不用重写布局代码。
 * 默认值等于 v283 的实际取值。
 */
data class LayoutTokens(
    // ---- 首页：左容器 / 右卡片列 ----
    /** 左区与右区的宽度比 */
    val homeSplit: Float = 1.62f,
    val homeSplitCompact: Float = 1.1f,
    /** 左右栏之间的间隙 */
    val homeGapH: Dp = 12.dp,
    /** 右列三张卡的高度权重：导航 / 天气 / 音乐 */
    val homeRowNav: Float = 1.44f,
    val homeRowWeather: Float = 0.80f,
    val homeRowMusic: Float = 0.84f,
    /** 右列卡片之间的间隙 */
    val homeGapV: Dp = 10.dp,
    /** 首页四周留白 */
    val pagePadH: Dp = 8.dp,
    val pagePadTop: Dp = 2.dp,
    val pagePadBottom: Dp = 4.dp,

    /**
     * 首页应用容器格的上下留白。
     *
     * 默认跟页面留白一致（容器顶到页面边）。有的版式要让位：大时钟压在左上、
     * 底部还要一排卡片时，容器得往下缩一截、往上收一截，否则和它们叠在一起。
     * 容器位置在桌面外层按这两个值算，页面里按同一组值排版，两边才对得齐。
     */
    val homePaneTop: Dp = 2.dp,
    val homePaneBottom: Dp = 4.dp,

    // ---- 设置页左栏 ----
    val settingsRail: Dp = 146.dp,
    val settingsRailCompact: Dp = 112.dp,

    // ---- 应用抽屉 ----
    /** 每行几个图标 */
    val drawerColumns: Int = 6,
    val drawerColumnsCompact: Int = 4,

    // ---- 宫格 ----
    /**
     * 宫格的留白与缝。网格本身按屏宽分档（[com.example.carlauncher.ui.home.Grid]），
     * 但"卡与卡之间松不松"是版式气质的一半：山野 16/12/12，比亚迪原厂是
     * 左右 26、上 14、下 26（卡片离底栏留一条呼吸带）、缝 22。
     */
    val gridPadH: Dp = 16.dp,
    val gridPadV: Dp = 12.dp,
    val gridPadBottom: Dp = 12.dp,
    val gridGap: Dp = 12.dp,
    /**
     * 强制列数 / 行数（0 = 按屏幕 dp 自动分档）。
     *
     * 分档表（[com.example.carlauncher.ui.home.Grid.BANDS]）是按"一格 = 一个图标"
     * 定的，1280×614 落到 13×6。但格数不是纯几何问题：卡片多高、一排露几张，
     * 才算比例协调，这是版式的事，得让主题自己说。比亚迪那套一排小卡是扁的
     * （2.2:1），13×6 的话一行就是 176 高，怎么改都"胖"；改 17×9 之后一行 117 高，
     * 卡片宽高才落到 2.2:1 附近，图标 30dp 在 59×51 的格里也放得开。
     */
    val gridCols: Int = 0,
    val gridRows: Int = 0,
)

/** 页面里取形状令牌的简写：`RoundedCornerShape(themeShapes().cardCorner)` */
@Composable
@ReadOnlyComposable
fun themeShapes(): ShapeTokens = LocalTheme.current.shapes

/** 页面里取字号令牌的简写 */
@Composable
@ReadOnlyComposable
fun themeType(): TypeTokens = LocalTheme.current.type

/**
 * 卡片描边：宽与开关由主题给。
 *
 * 主题把 [ShapeTokens.cardBorder] 关掉、或把 [ShapeTokens.borderWidth] 设成 0，
 * 这里就返回不带描边的 Modifier，页面代码不用改。
 */
@Composable
fun Modifier.cardStroke(shape: Shape, color: Color): Modifier {
    val s = LocalTheme.current.shapes
    return if (s.cardBorder && s.borderWidth > 0.dp) border(s.borderWidth, color, shape) else this
}

/** 页面里取版面令牌的简写 */
@Composable
@ReadOnlyComposable
fun themeLayout(): LayoutTokens = LocalTheme.current.layout