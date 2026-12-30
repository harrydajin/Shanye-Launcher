package com.example.carlauncher.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.ui.home.HomeLayouts

/**
 * 旧版桌面（原山野经典布局）。保留 sky 标识以沿用已保存的卡片布局。
 *
 * 和内置五套的根本区别不在颜色，在**背景**：
 *   内置五套 = 同色系渐变底 + 卡面半透明；
 *   山野     = 日/夜两套实景壁纸（雪山云海 / 星空湖面）+ 单色 rgba 卡面（cardFlat）；
 *              壁纸解码不出来才退回"天色 + 四层山 + 雾"的矢量兜底。
 * 卡面能降到 0.75 / 0.78 还不显脏，全靠底下那层真山。
 *
 * 菜单栏：顶栏透明（字直接压在天色上），底栏做悬浮胶囊（32dp 圆角、左右 20、底 16）。
 * 音乐页换皮肤：黑胶唱盘 + 唱臂 + 环形进度 + 波形条（MusicSkin.TURNTABLE）。
 */
val ThemeSky: AppTheme = AppTheme(
    id = "sky",
    name = "旧版桌面",

    // 卡片：日 82% 白、夜 78% 深灰。
    // 原型 --card 是 .75，但原型的底是纯色渐变，这里是雪山云海照片：
    // 0.75 会把云海"透"到卡片上来，白卡和背景糊成一片（v292 截图里就这毛病），
    // 提到 0.82 才立得住，云海只剩一层很淡的明暗起伏。
    day = dayTokens(0xFFCFE3F1, 0xFFFFFFFF, 0xFF0E9F6E, surfaceAlpha = 0.82f),
    night = nightTokens(0xFF061020, 0xFF141B24, 0xFF35D0A5, surfaceAlpha = 0.78f),

    shapes = ShapeTokens(
        cardCorner = 20.dp,
        cardCornerCompact = 16.dp,
        chipCorner = 12.dp,
        barCorner = 12.dp,
        cardBorder = true,
        borderWidth = 1.dp,
        pressScale = 0.96f,
        // 不留投影：半透明卡面 + shadow 时，投影会从卡面底下透出来，看着像
        // "卡片里又叠了一张白卡"（用户在首页三张卡上看到的就是它）。
        // 玻璃片靠 1dp 描边和自身透明度立起来，比投影干净。
        cardShadow = 0.dp
    ),

    chrome = ChromeTokens(
        // 顶栏：不铺底，时间直接压在天色上
        topHeight = 44.dp,
        topPaddingH = 24.dp,
        clockSize = 22.sp,
        iconSize = 30.dp,
        topAlpha = 0f,
        topLightBoost = 0f,
        topFloating = false,

        // 底栏：悬浮胶囊
        bottomHeight = 64.dp,
        bottomHeightCompact = 56.dp,
        bottomIconSize = 24.dp,
        bottomIconSizeCompact = 22.dp,
        bottomTabSize = 44.dp,
        bottomTabSizeCompact = 40.dp,
        bottomAlpha = 0.76f,
        bottomLightBoost = 0f,
        bottomFloating = true,
        bottomCorner = 32.dp,
        bottomInsetH = 20.dp,
        bottomInsetBottom = 16.dp,
        bottomPaddingStart = 14.dp,
        bottomPaddingEnd = 14.dp
    ),

    backdrop = BackdropTokens(
        kind = BackdropKind.SKY,
        cardFlat = true,
        fogCount = 0,
        // 原型里真正当背景的就是这两张照片（assets/wall-day.jpg / wall-night.jpg）：
        // 白天雪山云海，夜里雪山星空湖面。矢量山只在图没加载出来时兜底。
        wallDay = com.example.carlauncher.R.drawable.wall_sky_day,
        wallNight = com.example.carlauncher.R.drawable.wall_sky_night,

        // 高德这类应用不跟系统的深浅。压暗这条路试过 0.38 / 0.42 / 0.50：
        // 白底图压完是中灰，路名发虚，跟旁边的深色卡还是差一档，观感不如不压。
        // 所以默认 0（不压），能力留着 —— 想让地图在深色下暗一点，把它填成 0.35~0.40。
        // 真正的夜间图面只能高德自己给（设置 → 导航设置 → 日夜模式）。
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

    motion = MotionTokens(pageSwitchMs = 380, pressMs = 90),

    type = TypeTokens(
        display = 56.sp,
        displayCompact = 44.sp,
        title = 27.sp,
        titleCompact = 22.sp,
        subtitle = 13.sp,
        caption = 12.sp,
        clock = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    ),

    layout = LayoutTokens(
        homeSplit = 1.52f,
        homeSplitCompact = 1.05f,
        homeGapH = 14.dp,
        homeGapV = 14.dp,
        // 天气卡要给四行字（定位 / 时间 / 日期 / 明天后天）留够高度。
        // 0.80 时最后一行被卡片下缘切掉半行，0.88 只够"按 1.0 的字号"刚好放下；
        // 系统把字号放大到 1.25 之后又不够了，所以再往上抬到 0.96 ——
        // 这 0.08 是从导航卡借的：导航卡里那两块"回家/公司"改成横排之后，
        // 剩下的高度本来就富余。
        homeRowNav = 1.30f,
        homeRowWeather = 0.96f,
        homeRowMusic = 0.82f,
        pagePadH = 20.dp,
        pagePadTop = 4.dp,
        pagePadBottom = 4.dp,
        settingsRail = 268.dp,
        settingsRailCompact = 200.dp,
        drawerColumns = 6,
        drawerColumnsCompact = 4
    ),

    musicSkin = MusicSkin.TURNTABLE,
    weatherStyle = "classic",
    homeLayout = HomeLayouts.Classic,
    role = ThemeRole.UI,
    colorPolicy = ColorPolicy.ACCENT,
    builtin = true
)
