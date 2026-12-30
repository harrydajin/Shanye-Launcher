package com.example.carlauncher.theme

import android.content.Context
import android.os.Environment
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.example.carlauncher.ui.home.HomeLayoutSpec
import java.io.File

/** 一套主题在界面上的角色：换骨架的（山野 / 比亚迪）还是只换色板的 */
enum class ThemeRole { UI, COLOR }

/**
 * 界面图标用哪一支笔（见 `ui/components/Glyphs.kt`）。
 *
 * 两套图标不是新旧替换关系，是两种审美：Material 那套圆润饱满，配山野的暖色分层玻璃；
 * Lucide 那套是 1.8 描边的细线，配比亚迪的冷色哑光面。所以做成主题可选，
 * 换主题时整屏一起换笔，而不是全局一次换掉。
 */
enum class IconSet { MATERIAL, LINE }

/**
 * 当前 UI 主题和"颜色主题"叠在一起时，谁说了算。
 *
 * 主题包是一套完整的外观，不应该被另一个色板悄悄顶掉；但山野、比亚迪这类自带
 * 壁纸的骨架又确实只想借一个强调色。以前用 `if (id == "sky" || id == "byd")`
 * 写死，主题包一律被整份覆盖 —— 包里调的配色等于白写。改成显式声明：
 *
 * - `own`    自己说了算，颜色主题不参与（主题包的默认值）
 * - `accent` 只借强调色，底色卡面照旧（山野 / 比亚迪 / 老版经典骨架）
 * - `follow` 整套吃颜色主题的色板（纯骨架主题，换色就是换一整套）
 */
enum class ColorPolicy { OWN, ACCENT, FOLLOW }

/**
 * 主题包自带的壁纸：两个绝对路径，缺夜间那张就复用白天。
 *
 * 路径由 [ThemePack] 在解析时按"主题 json 所在目录"拼出来，所以包可以整体搬走
 * （换 SD 卡、换目录）只要 json 和 images/ 一起搬。
 */
data class ThemeImages(
    val day: String,
    val night: String = day,
)

/**
 * 一套主题＝一组白天色板 + 一组夜间色板。
 *
 * 只有一套青碧的时候，想换个心情只能改代码。这里把"改色"变成数据：每套主题只换
 * **底色和强调色**，文字的明暗关系保持不变，所以对比度不用每套重新验一遍 ——
 * 浅底永远是深字、深底永远是白字。
 *
 * 底色不是纯色：`bg2` 是同一底色调进一点强调色得到的渐变端。1280 宽的大屏上
 * 一块纯色背景太平了，拉开一点点层次，整页才有"光从上面打下来"的感觉；
 * 卡片同理，surface → surface2 只差一点点，不要做成玻璃。
 */
data class AppTheme(
    val id: String,
    val name: String,
    val day: Tokens,
    val night: Tokens,
    /** 形状语言：圆角、描边、卡片透明度、按压反馈 */
    val shapes: ShapeTokens = ShapeTokens(),
    /** 上下两条菜单栏：高度、内边距、图标尺寸、是否悬浮 */
    val chrome: ChromeTokens = ChromeTokens(),
    /** 动效节奏 */
    val motion: MotionTokens = MotionTokens(),
    /** 页面背景构成：渐变/雾 */
    val backdrop: BackdropTokens = BackdropTokens(),
    /** 字号档位 */
    val type: TypeTokens = TypeTokens(),
    /** 版面：分栏比例、卡片高度权重、左栏宽度、抽屉列数 */
    val layout: LayoutTokens = LayoutTokens(),
    /** 音乐页皮肤：经典双列 / 黑胶唱盘 */
    val musicSkin: MusicSkin = MusicSkin.CLASSIC,
    /**
     * 主题自带的首屏版式（[com.example.carlauncher.ui.home.FreeLayouts.format] 那种串）。
     *
     * 空 = 用通用默认（容器 + 导航 + 音乐那套）。比亚迪那版原厂是"左上大时钟 +
     * 底下一排可滑的功能卡、没有容器"，这是版式层面的差异，跟配色无关，
     * 所以它得由主题自己声明，而不是靠用户第一次进来手动摆一遍。
     */
    val defaultHome: String? = null,
    /**
     * 主题自带的底栏装法，形如 `BACK:LEAD,HOME:LEAD,APP:CENTER,APPS:TRAIL,SETTINGS:TRAIL`。
     *
     * 空 = 通用装法（常用应用在左、首页/音乐/应用三枚居中、工具在右）。比亚迪那版没有
     * "翻页"这回事：中间放的是应用快捷格，首页在左、应用列表和设置在右，音乐不再是
     * 一枚键（音乐是卡片）。这跟配色无关，所以由主题声明。
     * `APP` 会按常用的那几个应用展开成多格，其余 kind 各占一格。
     */
    val dockSeed: String? = null,
    /**
     * 有没有"翻页"这件事。
     *
     * 山野是三页横滑（首页 / 音乐 / 应用）；比亚迪原厂没有翻页手势，全靠底栏和
     * 卡片跳转。关掉只是禁掉横滑，页面本身还在（音乐页照样能从音乐卡进去）。
     */
    val paging: Boolean = true,
    /**
     * 卡片长相走哪一套实现（"classic" / "byd"）。
     *
     * 以前这个是版式里的 `CardsSpec.style` 字段，同一个主题可以声明不同卡面；
     * 现在收成"一个主题一种卡片样式" —— 卡面是主题的定义性特征，不该再被
     * 版式数据覆盖成另一套。
     */
    val cardStyle: String = "classic",
    /**
     * 界面图标走哪一支笔。
     *
     * [IconSet.MATERIAL] = 沿用原来的 Material 图标（山野那套暖色调、圆润的图标）；
     * [IconSet.LINE] = 换成 Lucide 线性图标（1.8 描边的细线，比亚迪那套冷色哑光界面配它）。
     * 只影响"界面自己的图标"（底栏、顶栏、卡片里的功能键），应用图标不动。
     */
    val iconSet: IconSet = IconSet.MATERIAL,
    /**
     * 这套主题的显示字体。null = 用系统默认（山野那套保持原样）。
     *
     * 只换"脸"，不动字号字重：字号在 [TypeTokens] 里，字重各组件自己定。
     * 中文字形由系统逐字回落，所以换的是数字和英文的骨架。
     */
    val font: androidx.compose.ui.text.font.FontFamily? = null,
    /** 天气卡外观：这张表在 HomeDashboard 里，主题只声明名字（classic / byd） */
    val weatherStyle: String = "classic",
    /**
     * 主题自带的壁纸（`.cltheme` 包里的图片）。
     *
     * 只给路径，不持有 Bitmap —— 解码还是走 [com.example.carlauncher.data.Wallpaper]，
     * 那边有降采样和 LRU，日/夜来回切不会反复解大图。
     */
    val images: ThemeImages? = null,
    /** 这套主题在哪一层被用：骨架还是色板（设置页按它分组） */
    val role: ThemeRole = ThemeRole.COLOR,
    /** 和颜色主题叠加时谁说了算（见 [ColorPolicy]） */
    val colorPolicy: ColorPolicy = ColorPolicy.FOLLOW,
    /** 主题包自带的效果图（16:9），设置页优先显示它，没有才退到色样 */
    val preview: String? = null,
    /** 主题包自带的图标目录（`<包目录>/icons`），按包名找图，缺的回落到系统图标 */
    val icons: String? = null,
    /** 首页版式（容器 / 卡片 / 大时钟）；null = 山野那套经典版式 */
    val homeLayout: HomeLayoutSpec? = null,
    /** true = 内置主题，设置页里不可删除（这一版所有主题都可选，仅作标记用） */
    val builtin: Boolean = true,
)

fun dayTokens(bg: Long, surface: Long, accent: Long, surfaceAlpha: Float = 0.78f): Tokens =
    ThemePalette.palette(day = true, bg = bg, surface = surface, accent = accent, surfaceAlpha = surfaceAlpha)

fun nightTokens(bg: Long, surface: Long, accent: Long, surfaceAlpha: Float = 0.80f): Tokens =
    ThemePalette.palette(day = false, bg = bg, surface = surface, accent = accent, surfaceAlpha = surfaceAlpha)

private fun theme(
    id: String, name: String,
    dayBg: Long, daySurface: Long, dayAccent: Long,
    nightBg: Long, nightSurface: Long, nightAccent: Long,
    shapes: ShapeTokens = ShapeTokens(),
    chrome: ChromeTokens = ChromeTokens(),
    motion: MotionTokens = MotionTokens(),
    backdrop: BackdropTokens = BackdropTokens(),
    type: TypeTokens = TypeTokens(),
    layout: LayoutTokens = LayoutTokens(),
    dayAlpha: Float = 0.78f,
    nightAlpha: Float = 0.80f,
    musicSkin: MusicSkin = MusicSkin.CLASSIC,
    weatherStyle: String = "classic",
): AppTheme = AppTheme(
    id = id,
    name = name,
    day = dayTokens(dayBg, daySurface, dayAccent, dayAlpha),
    night = nightTokens(nightBg, nightSurface, nightAccent, nightAlpha),
    shapes = shapes,
    chrome = chrome,
    motion = motion,
    backdrop = backdrop,
    type = type,
    layout = layout,
    musicSkin = musicSkin,
    weatherStyle = weatherStyle,
)

/**
 * 兜底色板。
 *
 * 正常情况下用不到它：assets/themes/jade.json 里有一份同 id 的定义，加载时先命中。
 * 留着是为了"主题包全读失败"时界面还能起来 —— 比崩在启动那一刻强。
 */
private val FallbackTheme: AppTheme =
    theme("jade", "青碧", 0xFFE4EBEE, 0xFFFFFFFF, 0xFF0E9F6E, 0xFF06090D, 0xFF161D26, 0xFF35D0A5)

/**
 * 主题注册表。
 *
 * 主题不再写死在代码里：内置的走 `assets/themes` 目录里的 json，用户放的走
 * `/sdcard/CarLauncher/themes` 目录里的 json，运行期还能 `register()` 从代码塞进来
 * （两套内置桌面与色板一起加载，优先于同名外部主题包）。
 *
 * 加载顺序：assets → 外置目录 → 兜底。同 id 只保留第一个（内置优先，
 * 免得用户误放一份同名包把内置主题顶掉）。解析失败的单个包直接丢掉，
 * 不影响其它包 —— 一个坏 json 不该让整台桌面换不了主题。
 *
 * 必须在第一次读 [AppThemes] 之前调 [init]，最稳的位置是 `CarApp.onCreate()`。
 */
object ThemeStore {

    private const val TAG = "ThemeStore"
    private const val ASSET_DIR = "themes"

    private val loaded = mutableListOf<AppTheme>()
    private val extras = mutableListOf<AppTheme>()
    private var inited = false

    fun init(ctx: Context) {
        if (inited) return
        inited = true
        load(ctx)
    }

    /** 导入主题包之后不用重启桌面：清掉已加载的，重新扫一遍目录 */
    fun reload(ctx: Context) {
        inited = true
        load(ctx)
    }

    private fun load(ctx: Context) {
        val app = ctx.applicationContext
        val list = (readAssets(app) + ThemeByd + ThemeSky + readExternal(app))
            .distinctBy { it.id }.toMutableList()
        if (list.none { it.id == FallbackTheme.id }) list += FallbackTheme
        loaded.clear()
        loaded += list
        Log.i(TAG, "主题加载完成 ${loaded.size} 套：" + loaded.joinToString { "${it.id}(${it.role})" })
    }

    fun register(t: AppTheme) {
        if (all().any { it.id == t.id }) return
        extras += t
    }

    fun all(): List<AppTheme> = if (loaded.isEmpty()) listOf(FallbackTheme) else loaded + extras

    fun contains(id: String?): Boolean = id != null && all().any { it.id == id }

    /** 只换色板的主题（设置页"颜色主题"那排）；"跟随系统"固定排第一 */
    fun colorThemes(): List<AppTheme> = all()
        .filter { it.role == ThemeRole.COLOR }
        .sortedBy { if (it.id == WallpaperSeed.FOLLOW_ID) 0 else 1 }

    /** 换版式的主题（设置页"界面主题"那排）：内置的排前面，主题包带来的排后面 */
    fun uiThemes(): List<AppTheme> = orderedUiThemes(all())

    internal fun orderedUiThemes(themes: List<AppTheme>): List<AppTheme> =
        themes.filter { it.role == ThemeRole.UI }
            .sortedWith(compareByDescending<AppTheme> { it.builtin }
                .thenByDescending { it.id == ThemeByd.id }
                .thenBy { it.name })

    private fun readAssets(ctx: Context): List<AppTheme> = runCatching {
        val am = ctx.assets
        am.list(ASSET_DIR).orEmpty()
            .filter { it.endsWith(".json") }
            .sorted()
            .mapNotNull { name ->
                val text = am.open("$ASSET_DIR/$name").use { it.readBytes().toString(Charsets.UTF_8) }
                // assets 里的就是内置的，不管 json 里写没写 builtin ——
                // 内置主题不该出现在"已装主题包"列表里，也不该能被卸掉
                ThemePack.parse(text, "assets/$ASSET_DIR/$name")?.copy(builtin = true)
            }
    }.getOrElse {
        Log.w(TAG, "读内置主题失败", it)
        emptyList()
    }

    private fun readExternal(ctx: Context): List<AppTheme> = runCatching {
        val dir = File(Environment.getExternalStorageDirectory(), "CarLauncher/themes")
        if (!dir.isDirectory) return@runCatching emptyList()
        // 两种放法都认：
        //   1) 散装 json：`themes/xxx.json`，图片目录跟它同级（base = themes/）
        //   2) 主题包目录：`themes/<id>/theme.json` + `themes/<id>/images/`（base = themes/<id>/）
        val loose = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            .orEmpty()
            .sortedBy { it.name }
            .mapNotNull { f -> ThemePack.parse(f.readText(), f.name, dir) }
        val pkg = dir.listFiles { f -> f.isDirectory }
            .orEmpty()
            .filter { File(it, "theme.json").isFile }
            .sortedBy { it.name }
            .mapNotNull { d -> ThemePack.parse(File(d, "theme.json").readText(), "${d.name}/theme.json", d) }
        loose + pkg
    }.getOrElse {
        Log.w(TAG, "读外置主题失败", it)
        emptyList()
    }
}

/** 全部可选主题：内置（JSON）+ 运行时注册 */
val AppThemes: List<AppTheme> get() = ThemeStore.all()

fun themeById(id: String?): AppTheme =
    AppThemes.firstOrNull { it.id == id } ?: AppThemes[0]

/** 给设置页做色点预览用的强调色 */
fun AppTheme.swatch(night: Boolean): Color = if (night) this.night.accent else this.day.accent

/* ==================== UI 主题 / 颜色主题 两层拆分 ==================== */

/** UI 主题 id：现在由主题包里的 role 决定，不再写白名单 */
val UiThemeIds: List<String> get() = ThemeStore.uiThemes().map { it.id }

/** 颜色主题 id：同上 */
val ColorThemeIds: List<String> get() = ThemeStore.colorThemes().map { it.id }

/**
 * 把"骨架"和"色板"拼成最终主题，按 [AppTheme.colorPolicy] 分三种走法：
 *
 * - `OWN`：骨架自己说了算，颜色主题整个不参与。主题包默认走这条 —— 包里的
 *   配色是作者定的，不该被用户在设置里随手点的色板顶掉；
 * - `ACCENT`：只借强调色。山野雪山、比亚迪卡面都是设计的一部分，换个强调色
 *   让按钮和进度条变个色调就够了，底色和卡面照旧；
 * - `FOLLOW`：整套吃色板，等于老版"单选一套主题"的行为。
 */
fun mergeTheme(ui: AppTheme, color: AppTheme): AppTheme {
    if (ui.id == color.id) return ui
    return when (ui.colorPolicy) {
        ColorPolicy.OWN -> ui
        ColorPolicy.FOLLOW -> ui.copy(day = color.day, night = color.night)
        ColorPolicy.ACCENT -> {
            // 借来的强调色要落在当前骨架的卡片面上重新校验对比度；
            // 不同色板的卡片明暗不同，直接套用可能在新卡面上发虚。
            val dayFlat = ThemePalette.flatten(ui.day.bg, ui.day.surface)
            val nightFlat = ThemePalette.flatten(ui.night.bg, ui.night.surface)
            val dayAccent = ThemePalette.accentOn(color.day.accent, dayFlat)
            val nightAccent = ThemePalette.accentOn(color.night.accent, nightFlat)
            ui.copy(
                day = ui.day.copy(
                    accent = dayAccent,
                    accentSoft = dayAccent.copy(alpha = 0.10f),
                    bg2 = lerp(ui.day.bg, dayAccent, 0.22f),
                    surface2 = lerp(ui.day.surface, dayAccent, 0.16f),
                    onAccent = ThemePalette.onAccent(dayAccent),
                ),
                night = ui.night.copy(
                    accent = nightAccent,
                    accentSoft = nightAccent.copy(alpha = 0.15f),
                    bg2 = lerp(ui.night.bg, nightAccent, 0.28f),
                    surface2 = lerp(ui.night.surface, nightAccent, 0.14f),
                    onAccent = ThemePalette.onAccent(nightAccent),
                )
            )
        }
    }
}
