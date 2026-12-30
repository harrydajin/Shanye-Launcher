package com.example.carlauncher.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.ui.home.HomeLayouts

/**
 * 经典桌面（原 DiLink 7.0）。保留 byd 标识以沿用已保存的卡片布局。
 *
 * 和山野那套的区别不在配色，在**版式**：
 *   山野 = 时间挤在右上角一张卡里，左侧容器 + 右侧三张竖排卡；
 *   比亚迪 = 一枚很大的细体时钟压在左上，三张矮卡（音乐 / 快捷 / 天气）横排在
 *            底部功能栏上方，容器缩进到时钟下方，中间大片留白给壁纸。
 *
 * 卡面不论白天黑夜都是深色磨砂（DiLink 就是这个调子），所以卡片里的字一律
 * 白系，不跟 [Tokens.textPrimary] 走 —— 白天页面用的是深色字（时钟压在天光上），
 * 两套文字色各管各的。
 */
val ThemeByd: AppTheme = AppTheme(
    id = "byd",
    name = "经典桌面",

    // 白天：页面底色取壁纸天色，文字深；卡片自己压深，卡内文字写死白。
    // 夜里：整体转深，强调色换成 DiLink 蓝。
    day = dayTokens(0xFFBFD5E8, 0xFFFFFFFF, 0xFF1E6FE0, surfaceAlpha = 0.90f),
    night = nightTokens(0xFF05080C, 0xFF141A22, 0xFF3B82F6, surfaceAlpha = 0.85f),

    shapes = ShapeTokens(
        // 原厂那套卡：圆角小（贴进壁纸、不像气泡）、扁平单色磨砂、边只有一丝亮、没有投影。
        // 关键是"平" —— 不再往上堆渐变和高光，一块半透明深色直接压在壁纸上，
        // 靠底色比壁纸沉一档来拉区分度，而不是靠一圈光晕。
        cardCorner = 14.dp,
        cardCornerCompact = 12.dp,
        chipCorner = 12.dp,
        barCorner = 14.dp,
        cardBorder = false,
        borderWidth = 1.dp,
        pressScale = 0.985f,
        cardShadow = 0.dp,
        glassCard = true,
        // 不描边：1px 亮边在半透明深卡上是"一圈线"，凑近了能看出接线头，
        // 卡和壁纸的交界反而更硬。卡面靠自身的浓度站住，不靠线画出来。
        cardBorderColor = 0
    ),

    chrome = ChromeTokens(
        // 顶栏：压在壁纸上的细行，左"时间 + 日期 + 天气"，右一排小图标
        topHeight = 44.dp,
        topPaddingH = 22.dp,
        clockSize = 14.sp,
        iconSize = 26.dp,
        topAlpha = 0f,
        topLightBoost = 0f,
        topFloating = false,
        topShowDate = true,
        topDateSize = 13.sp,
        topIconGap = 8.dp,

        // 底栏：贴底一条，图标要"够大才点得住"。
        // 原来 62 高 / 26dp 图标，应用图标（= 图标 + 8，实心方图要等重）
        // 只有 34dp，在 1280 宽的屏上像两个贴纸；整条也跟着显矮。
        // 现在 76 高 / 34dp 图标，应用图标 42dp，触摸块 58，整条一起抬一档。
        bottomHeight = 76.dp,
        bottomHeightCompact = 66.dp,
        // 功能图标（返回/主页/网格/设置）是线性的，放大只会变粗变笨 —— 回到 28；
        // 真正需要大的是中间那两个应用图标，单独给 42。
        bottomIconSize = 28.dp,
        bottomIconSizeCompact = 26.dp,
        bottomAppIconSize = 42.dp,
        bottomTabSize = 58.dp,
        bottomTabSizeCompact = 52.dp,
        bottomAlpha = 0.62f,
        bottomLightBoost = 0f,
        bottomFloating = false,
        bottomCorner = 0.dp,
        bottomInsetH = 0.dp,
        bottomInsetBottom = 0.dp,
        bottomPaddingStart = 20.dp,
        bottomPaddingEnd = 20.dp,
        bottomGap = 16.dp,
        bottomGapCompact = 12.dp,
        bottomZoneWidth = 268.dp,
        bottomZoneDivider = true,
        bottomDividerHeight = 30.dp,
        bottomFlat = true,
        bottomAccentSelect = true,
        bottomSelectTint = 0xFF6FB6FF,
        // 白天也是深色通栏（原厂就是压在图上的一条深色条）
        bottomAlwaysDark = true
    ),

    backdrop = BackdropTokens(
        kind = BackdropKind.SKY,
        cardFlat = true,
        fogCount = 0,
        // 和山野共用同一组实景壁纸（雪山白天 / 星空夜里），版式不同就已经是两套观感
        wallDay = com.example.carlauncher.R.drawable.wall_sky_day,
        wallNight = com.example.carlauncher.R.drawable.wall_sky_night,
        paneDim = 0f,
        skyDay = SkyColors(
            top = 0xFFCFE3F1,
            mid = 0xFFEDF5F9,
            bottom = 0xFFB9D2E3,
            hillFar = 0xFFAAC4D6,
            hillMid = 0xFF82A3BB,
            hillNear = 0xFF5B7F97,
            hillNearest = 0xFF42657C,
            mist = 0x9EFFFFFF
        ),
        skyNight = SkyColors(
            top = 0xFF061020,
            mid = 0xFF0D1A2B,
            bottom = 0xFF16273C,
            hillFar = 0xFF28405A,
            hillMid = 0xFF1B2E42,
            hillNear = 0xFF101D2B,
            hillNearest = 0xFF08111B,
            mist = 0x295A8CB4
        )
    ),

    motion = MotionTokens(pageSwitchMs = 320, pressMs = 90),

    type = TypeTokens(
        // 左上那枚大时钟：DiLink 用的是很细的字重，靠字号撑气势
        display = 72.sp,
        displayCompact = 56.sp,
        title = 24.sp,
        titleCompact = 21.sp,
        subtitle = 13.sp,
        caption = 12.sp,
        clock = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium)
    ),

    layout = LayoutTokens(
        // 容器占左半边，右侧留白给壁纸和天气
        homeSplit = 1.78f,
        homeSplitCompact = 1.2f,
        homeGapH = 16.dp,
        homeGapV = 12.dp,
        // 顶部让给大时钟，底部让给三卡一排
        homePaneTop = 116.dp,
        homePaneBottom = 186.dp,
        pagePadH = 20.dp,
        pagePadTop = 4.dp,
        pagePadBottom = 4.dp,
        settingsRail = 268.dp,
        settingsRailCompact = 200.dp,
        drawerColumns = 6,
        drawerColumnsCompact = 4,
        // 宫格：左右 26（卡片贴边留一条 breathing 带）、上下 14 / 26、缝 14
        //
        // 格数从 13×6 提到 17×9：一行卡片的高度是"两行格"，13×6 时两行 = 176，
        // 卡片怎么调都是一块胖砖；17×9 时两行 = 117，配上 2.2:1 的卡宽才协调。
        // 一格 59×51，30dp 的图标放进去还留着呼吸位，没到"格比图标小"的地步。
        gridPadH = 26.dp,
        gridPadV = 14.dp,
        gridPadBottom = 26.dp,
        // 缝 16：卡片自己是 14 的圆角，缝比圆角略大一点，两张卡才不会"角对着角"粘住；
        // 再大（原厂 22）在 1280 上就散成几块了。
        gridGap = 16.dp,
        gridCols = 17,
        gridRows = 9
    ),

    // 底部音乐卡是矮条，走经典皮肤（黑胶唱盘留给山野）
    musicSkin = MusicSkin.CLASSIC,
    weatherStyle = "byd",
    // 默认布局 = 当前调好的这一版（2026-12 固化）：
    //   左上大时钟；底部整行横滑卡：应用卡片 / 迷你导航 / 音乐 / 天气；
    //   应用卡片里默认放「山野灵动岛」和「蓝牙」，之后可在版式编辑里调顺序或换应用。
    //   换到别的车机时，下面的包名没装会由 DefaultAppResolver 按功能找同类应用替代。
    defaultHome = "v2;clock|0.1063,0.1301,0.2444,0.3464;" +
        "row|0.0206,0.7699,0.9587,0.1864|app_card,nav_mini,music,weather|com.shanoye.island,com.syu.bt",
    // 底栏没有"翻页"：左边返回 / 主页 / 应用，中间是应用快捷格（高德 / QQ音乐 / 山野壁纸），右边设置
    dockSeed = "BACK:LEAD,HOME:LEAD,APPS:LEAD," +
        "APP:com.autonavi.amapauto:CENTER," +
        "APP:com.tencent.qqmusiccar:CENTER," +
        "APP:com.example.carwallpaper:CENTER," +
        "SETTINGS:TRAIL",
    // 原厂没有翻页：桌面就一屏，音乐在卡片里，应用列表点底栏进
    paging = false,
    cardStyle = "byd",
    // 图标与字体只在这套主题里换：线性图标 + Inter（山野仍是 Material 图标 + 系统字体）
    iconSet = IconSet.LINE,
    font = AppFont,
    homeLayout = HomeLayouts.Byd,
    role = ThemeRole.UI,
    colorPolicy = ColorPolicy.ACCENT,
    builtin = true
)
