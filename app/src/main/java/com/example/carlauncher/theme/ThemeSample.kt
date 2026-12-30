package com.example.carlauncher.theme

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 新主题模板 —— 复制这个文件改成自己的，然后在 CarApp.onCreate() 里
 * `ThemeStore.register(ThemeAurora)`，设置页"外观 → 主题"会自动多出一项。
 *
 * 这个主题目前**没有注册**，只是给你当骨架参考：颜色、形状、菜单栏、背景
 * 四组参数各示范一处，其余字段全走默认值（等同当前版本的样子）。
 *
 * 设计要点：
 *   - 颜色只给 bg / surface / accent 三个基准色，bg2、surface2、hairline 等派生色
 *     由 dayTokens/nightTokens 自动算，保证"同色系渐变"不会脏。
 *   - 菜单栏改成悬浮胶囊只动 ChromeTokens，页面代码一行不用改。
 *   - 圆角/描边改 ShapeTokens，前提是页面已经接入了该令牌（见《桌面主题开发指南》）。
 */
val ThemeAurora: AppTheme = AppTheme(
    id = "aurora",
    name = "极光",
    // 白天：冷白底 + 深蓝强调；夜间：近黑蓝底 + 亮蓝强调
    day = dayTokens(0xFFE7EEF7, 0xFFFFFFFF, 0xFF2E6BE6),
    night = nightTokens(0xFF04070F, 0xFF101A2A, 0xFF6FA8FF),

    // 上下列表栏：悬浮圆角条，两侧留白，和屏幕边缘脱开
    chrome = ChromeTokens(
        topFloating = true,
        topCorner = 22.dp,
        topInsetH = 14.dp,
        topInsetTop = 8.dp,
        topAlpha = 0.32f,
        bottomFloating = true,
        bottomCorner = 26.dp,
        bottomInsetH = 14.dp,
        bottomInsetBottom = 10.dp,
        bottomAlpha = 0.42f
    ),

    // 更圆的卡片、去掉描边（靠底色差分区，深色下更干净）
    shapes = ShapeTokens(
        cardCorner = 28.dp,
        cardCornerCompact = 22.dp,
        chipCorner = 18.dp,
        barCorner = 24.dp,
        cardBorder = false,
        borderWidth = 1.dp,
        pressScale = 0.97f
    ),

    // 背景：三段渐变但中间色更靠上，视觉上"顶部亮、下部沉"
    backdrop = BackdropTokens(
        gradient = true,
        midWeight = 0.32f,
        fogCount = 2,
        fogStrength = 0.8f
    ),

    // 翻页更利落一点
    motion = MotionTokens(pageSwitchMs = 260, pressMs = 80),

    type = TypeTokens(display = 42.sp, displayCompact = 34.sp),

    // 版式：导航卡略矮一点，天气/音乐两张卡抬高；抽屉一行 5 个
    layout = LayoutTokens(
        homeRowNav = 1.35f,
        homeRowWeather = 0.86f,
        homeRowMusic = 0.86f,
        settingsRail = 152.dp,
        drawerColumns = 5
    ),

    builtin = false
)
