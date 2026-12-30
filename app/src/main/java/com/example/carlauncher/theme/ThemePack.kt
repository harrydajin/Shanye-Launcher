package com.example.carlauncher.theme

import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.ui.home.CardSlot
import com.example.carlauncher.ui.home.CardsFlow
import com.example.carlauncher.ui.home.CardsSpec
import com.example.carlauncher.ui.home.HomeCard
import com.example.carlauncher.ui.home.HomeLayoutSpec
import com.example.carlauncher.ui.home.PaneSide
import com.example.carlauncher.ui.home.PaneSpec
import org.json.JSONObject
import java.io.File

/**
 * 主题包解析：把一份 JSON 变成运行时的 [AppTheme]。
 *
 * 这是"加主题不改代码"的第一层：色板、名字、音乐皮肤、角色都从数据里来，
 * 编译期不再需要 Kotlin 常量。[ThemeStore] 会先从 `assets/themes/` 读，
 * 再从 `/sdcard/CarLauncher/themes/` 读，两边格式一样 —— 所以别人想加一套
 * 配色，只要放一个 json 进去，重启桌面就能在设置里看到。
 *
 * 格式约定（第一版 schema，字段少但都稳定）。两种写法二选一：
 * ```
 * // 写法 A：显式三步色（想精确控制底色关系时用）
 * {
 *   "schemaVersion": 1,
 *   "id": "forest", "name": "森林", "role": "color", "builtin": false,
 *   "palette": {
 *     "day":   { "bg": "#E8EFE6", "surface": "#FFFFFF", "accent": "#3F7D3A" },
 *     "night": { "bg": "#060A07", "surface": "#131C14", "accent": "#72C46B" }
 *   }
 * }
 *
 * // 写法 B：只给关键色（Material 3 / Kvaesitso 的 color scheme 思路，
 * // 主色 + 中性色，日/夜底色由引擎按比例混出来，theme 只要一行）
 * {
 *   "schemaVersion": 1,
 *   "id": "rose", "name": "玫瑰", "role": "color",
 *   "keys": { "primary": "#C2417B", "neutral": "#8A7C84" }
 * }
 * ```
 *
 * 三个刻意的设计：
 *   - **未知字段忽略**：以后加 shape / layout / 壁纸字段时，老包照样能读；
 *   - **缺字段用默认**：surfaceAlpha 不给就是 0.78 / 0.80，和内置主题算法一致；
 *   - **单包失败不影响别人**：坏 json 只丢它自己，日志里记一条。
 *
 * 现在能表达的只有"色板型"主题。版式、壁纸、圆角这些要等第二层（版式注册表）
 * 落地后再往 schema 里加，加的时候保持向后兼容即可。
 */
object ThemePack {

    /** 当前支持的 schema 版本 */
    const val SCHEMA_VERSION = 1

    private const val TAG = "ThemePack"

    fun parse(text: String, from: String, baseDir: File? = null): AppTheme? =
        runCatching { parseOrThrow(text, baseDir) }
            .onFailure { Log.w(TAG, "$from 解析失败：${it.message}") }
            .getOrNull()

    private fun parseOrThrow(text: String, baseDir: File? = null): AppTheme {
        val o = JSONObject(text)

        val schema = o.optInt("schemaVersion", SCHEMA_VERSION)
        require(schema <= SCHEMA_VERSION) { "schemaVersion=$schema 比当前支持的 $SCHEMA_VERSION 新" }

        val id = o.getString("id").trim()
        require(id.isNotBlank()) { "id 不能为空" }

        val name = o.optString("name").ifBlank { id }
        val role = if (o.optString("role", "color").equals("ui", true)) {
            ThemeRole.UI
        } else {
            ThemeRole.COLOR
        }
        val skin = if (o.optString("musicSkin", "").equals("turntable", true)) {
            MusicSkin.TURNTABLE
        } else {
            MusicSkin.CLASSIC
        }

        // 配色策略：写什么用什么；没写的话，UI 主题包默认自己说了算（own），
        // 色板主题没这层逻辑（它本身就是被叠上来的那份）
        val policy = when (o.optString("colorPolicy", "").lowercase()) {
            "own" -> ColorPolicy.OWN
            "accent" -> ColorPolicy.ACCENT
            "follow" -> ColorPolicy.FOLLOW
            else -> if (role == ThemeRole.UI) ColorPolicy.OWN else ColorPolicy.FOLLOW
        }

        val day: Tokens
        val night: Tokens
        if (o.has("palette")) {
            val palette = o.getJSONObject("palette")
            day = palette(day = true, o = palette.getJSONObject("day"))
            night = palette(day = false, o = palette.getJSONObject("night"))
        } else {
            // 只给"关键色"的写法：和 Material 3 / Kvaesitso 的 color scheme 一个思路 ——
            // 主题只声明主色和一个中性色，日/夜两套底色由引擎按比例混出来。
            val keys = o.getJSONObject("keys")
            val primary = argb(keys.getString("primary"))
            val neutral = neutralOf(keys, primary)
            day = keyDay(primary, neutral)
            night = keyNight(primary, neutral)
        }

        return AppTheme(
            id = id,
            name = name,
            day = day,
            night = night,
            shapes = shapeOf(o.optJSONObject("shape")),
            chrome = chromeOf(o.optJSONObject("chrome")),
            motion = MotionTokens(),
            backdrop = BackdropTokens(),
            type = typeOf(o.optJSONObject("type")),
            layout = layoutOf(o.optJSONObject("layout")),
            homeLayout = homeOf(o.optJSONObject("home")),
            musicSkin = skin,
            weatherStyle = o.optString("weatherStyle", "classic").ifBlank { "classic" },
            images = imagesOf(o.optJSONObject("images"), baseDir),
            preview = o.optString("preview", "").ifBlank { null }?.let { rel ->
                baseDir?.let { resolveImage(it, rel) }
            },
            // 图标不用在 json 里声明：包里放一个 icons/ 目录就自动生效，
            // 少一个字段就少一处写错的机会
            icons = baseDir?.let { File(it, "icons") }?.takeIf { it.isDirectory }?.absolutePath,
            role = role,
            colorPolicy = policy,
            builtin = o.optBoolean("builtin", false)
        )
    }

    /* ============ 版式 / 菜单 / 形状（都能从包里给，缺省就用现默认） ============ */

    private fun shapeOf(o: JSONObject?): ShapeTokens {
        val d = ShapeTokens()
        if (o == null) return d
        return d.copy(
            cardCorner = o.dp("cardCorner", d.cardCorner),
            cardCornerCompact = o.dp("cardCornerCompact", d.cardCornerCompact),
            chipCorner = o.dp("chipCorner", d.chipCorner),
            barCorner = o.dp("barCorner", d.barCorner),
            cardBorder = if (o.has("cardBorder")) o.optBoolean("cardBorder") else d.cardBorder,
            borderWidth = o.dp("borderWidth", d.borderWidth),
            cardAlpha = o.f("cardAlpha", d.cardAlpha),
            pressScale = o.f("pressScale", d.pressScale),
            cardShadow = o.dp("cardShadow", d.cardShadow)
        )
    }

    private fun chromeOf(o: JSONObject?): ChromeTokens {
        val d = ChromeTokens()
        if (o == null) return d
        return d.copy(
            topHeight = o.dp("topHeight", d.topHeight),
            topAlpha = o.f("topAlpha", d.topAlpha),
            topLightBoost = o.f("topLightBoost", d.topLightBoost),
            topFloating = if (o.has("topFloating")) o.optBoolean("topFloating") else d.topFloating,
            topCorner = o.dp("topCorner", d.topCorner),
            topInsetH = o.dp("topInsetH", d.topInsetH),
            topInsetTop = o.dp("topInsetTop", d.topInsetTop),
            clockSize = o.sp("clockSize", d.clockSize),
            bottomHeight = o.dp("bottomHeight", d.bottomHeight),
            bottomHeightCompact = o.dp("bottomHeightCompact", d.bottomHeightCompact),
            bottomAlpha = o.f("bottomAlpha", d.bottomAlpha),
            bottomLightBoost = o.f("bottomLightBoost", d.bottomLightBoost),
            bottomFloating = if (o.has("bottomFloating")) o.optBoolean("bottomFloating") else d.bottomFloating,
            bottomCorner = o.dp("bottomCorner", d.bottomCorner),
            bottomInsetH = o.dp("bottomInsetH", d.bottomInsetH),
            bottomInsetBottom = o.dp("bottomInsetBottom", d.bottomInsetBottom),
            bottomAlwaysDark = if (o.has("bottomAlwaysDark")) o.optBoolean("bottomAlwaysDark") else d.bottomAlwaysDark
        )
    }

    private fun typeOf(o: JSONObject?): TypeTokens {
        val d = TypeTokens()
        if (o == null) return d
        return d.copy(
            display = o.sp("display", d.display),
            displayCompact = o.sp("displayCompact", d.displayCompact),
            title = o.sp("title", d.title),
            titleCompact = o.sp("titleCompact", d.titleCompact),
            subtitle = o.sp("subtitle", d.subtitle),
            caption = o.sp("caption", d.caption)
        )
    }

    private fun layoutOf(o: JSONObject?): LayoutTokens {
        val d = LayoutTokens()
        if (o == null) return d
        return d.copy(
            homeSplit = o.f("homeSplit", d.homeSplit),
            homeSplitCompact = o.f("homeSplitCompact", d.homeSplitCompact),
            homeGapH = o.dp("homeGapH", d.homeGapH),
            homeRowNav = o.f("homeRowNav", d.homeRowNav),
            homeRowWeather = o.f("homeRowWeather", d.homeRowWeather),
            homeRowMusic = o.f("homeRowMusic", d.homeRowMusic),
            homeGapV = o.dp("homeGapV", d.homeGapV),
            pagePadH = o.dp("pagePadH", d.pagePadH),
            pagePadTop = o.dp("pagePadTop", d.pagePadTop),
            pagePadBottom = o.dp("pagePadBottom", d.pagePadBottom),
            homePaneTop = o.dp("homePaneTop", d.homePaneTop),
            homePaneBottom = o.dp("homePaneBottom", d.homePaneBottom),
            settingsRail = o.dp("settingsRail", d.settingsRail),
            settingsRailCompact = o.dp("settingsRailCompact", d.settingsRailCompact),
            drawerColumns = o.optInt("drawerColumns", d.drawerColumns),
            drawerColumnsCompact = o.optInt("drawerColumnsCompact", d.drawerColumnsCompact)
        )
    }

    /**
     * 主题自带壁纸：`images.day` 必填，`images.night` 可省（省了复用白天）。
     *
     * 路径是相对"theme.json 所在目录"的，所以 `.cltheme` 解出来的
     * `themes/<id>/theme.json` + `images/` 是一个自洽的单元，整个目录搬走也不散。
     * 文件不存在就整段当没写 —— 与其展示一张破图，不如退回渐变底。
     */
    private fun imagesOf(o: JSONObject?, base: File?): ThemeImages? {
        if (o == null || base == null) return null
        val day = o.optString("day", "").ifBlank { null }?.let { resolveImage(base, it) }
        if (day == null) {
            Log.w(TAG, "images.day 解不出来：${o.optString("day")}（base=$base）")
            return null
        }
        val night = o.optString("night", "").ifBlank { null }?.let { resolveImage(base, it) } ?: day
        return ThemeImages(day = day, night = night)
    }

    private fun resolveImage(base: File, rel: String): String? {
        val f = File(base, rel)
        return if (f.isFile) f.absolutePath else null
    }

    /** 首页版式：容器、卡片流、大时钟三块，都从包里读 */
    private fun homeOf(o: JSONObject?): HomeLayoutSpec? {
        if (o == null) return null
        val d = HomeLayoutSpec()
        val paneObj = o.optJSONObject("pane")
        val pane = if (paneObj == null) d.pane else PaneSpec(
            side = if (paneObj.optString("side").equals("right", true)) PaneSide.RIGHT else PaneSide.LEFT,
            split = paneObj.f("split", d.pane.split),
            splitCompact = paneObj.f("splitCompact", d.pane.splitCompact),
            gap = paneObj.dp("gap", d.pane.gap),
            topInset = paneObj.dp("topInset", d.pane.topInset),
            bottomInset = paneObj.dp("bottomInset", d.pane.bottomInset),
            reserveWhenOutside = if (paneObj.has("reserveWhenOutside")) {
                paneObj.optBoolean("reserveWhenOutside")
            } else {
                d.pane.reserveWhenOutside
            }
        )
        val cardsObj = o.optJSONObject("cards")
        val cards = if (cardsObj == null) d.cards else CardsSpec(
            flow = if (cardsObj.optString("flow").equals("bottom", true)) CardsFlow.BOTTOM else CardsFlow.SIDE,
            style = cardsObj.optString("style").ifBlank { d.cards.style },
            slots = cardsObj.optJSONArray("items")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val item = arr.optJSONObject(i) ?: return@mapNotNull null
                    val card = when (item.optString("card").lowercase()) {
                        "weather" -> HomeCard.WEATHER
                        "music" -> HomeCard.MUSIC
                        "quick" -> HomeCard.QUICK
                        "nav" -> HomeCard.NAV
                        else -> return@mapNotNull null
                    }
                    CardSlot(card, item.f("weight", 0f))
                }
            } ?: d.cards.slots,
            gap = cardsObj.dp("gap", d.cards.gap),
            rowHeight = cardsObj.dp("rowHeight", d.cards.rowHeight),
            bottomExtra = cardsObj.dp("bottomExtra", d.cards.bottomExtra)
        )
        return HomeLayoutSpec(
            pane = pane,
            cards = cards,
            bigClock = if (o.has("bigClock")) o.optBoolean("bigClock") else d.bigClock
        )
    }

    private fun palette(day: Boolean, o: JSONObject): Tokens {
        val bg = argb(o.getString("bg"))
        val surface = argb(o.getString("surface"))
        val accent = argb(o.getString("accent"))
        val alpha = o.optDouble("surfaceAlpha", if (day) 0.78 else 0.80).toFloat()
        return if (day) {
            dayTokens(bg, surface, accent, surfaceAlpha = alpha)
        } else {
            nightTokens(bg, surface, accent, surfaceAlpha = alpha)
        }
    }

    /* ============ 只给关键色的写法（Material 3 那套：主色 + 中性色推整套） ============ */

    private const val WHITE = 0xFFFFFFFFL
    private const val BLACK = 0xFF000000L

    /** 关键色里的主色 / 中性色；中性色不给就直接拿主色当基色 */
    private fun neutralOf(o: JSONObject, primary: Long): Long =
        o.optString("neutral").takeIf { it.isNotBlank() }?.let { argb(it) } ?: primary

    /**
     * 从两个关键色直接造一套主题。
     *
     * 外面的"从壁纸取色"就是走这条：拿到一个种子色，剩下日/夜底色、卡面、
     * 强调色的明度关系全由这里的比例算，和手写 `keys` 的主题完全同源。
     */
    fun keyTheme(id: String, name: String, primary: Long, neutral: Long? = null): AppTheme {
        val n = neutral ?: primary
        return AppTheme(
            id = id,
            name = name,
            day = keyDay(primary, n),
            night = keyNight(primary, n),
            role = ThemeRole.COLOR,
            builtin = false,
        )
    }

    /**
     * 日/夜各给一个种子的版本（"跟随系统"用）：白天图和夜间图主色不同，
     * 各自生成对应色板，不再让同一颗种子硬适配两套亮度。
     */
    fun keyThemeDual(
        id: String,
        name: String,
        dayPrimary: Long,
        nightPrimary: Long,
        dayNeutral: Long,
        nightNeutral: Long,
    ): AppTheme = AppTheme(
        id = id,
        name = name,
        day = keyDay(dayPrimary, dayNeutral),
        night = keyNight(nightPrimary, nightNeutral),
        role = ThemeRole.COLOR,
        builtin = true,
    )

    private fun keyDay(primary: Long, neutral: Long): Tokens {
        val bg = mix(WHITE, neutral, 0.13f)       // 白底上一层很淡的中性色，避免死白
        val accent = mix(primary, BLACK, 0.18f)   // 白天压暗，白卡上才立得住
        return dayTokens(bg, WHITE, accent, surfaceAlpha = 0.82f)
    }

    private fun keyNight(primary: Long, neutral: Long): Tokens {
        val bg = mix(BLACK, neutral, 0.08f)       // 近黑但带一点色相
        val surface = mix(BLACK, neutral, 0.16f)
        val accent = mix(primary, WHITE, 0.30f)   // 夜里提亮，深底上才跳出来
        return nightTokens(bg, surface, accent, surfaceAlpha = 0.80f)
    }

    private fun mix(a: Long, b: Long, t: Float): Long =
        lerp(Color(a.toInt()), Color(b.toInt()), t).toArgb().toLong() and 0xFFFFFFFFL

    /* ============ JSON 读数的小工具：没写这个键就用默认值 ============ */

    private fun JSONObject.dp(key: String, def: Dp): Dp =
        if (has(key)) optDouble(key).toFloat().dp else def

    private fun JSONObject.f(key: String, def: Float): Float =
        if (has(key)) optDouble(key).toFloat() else def

    private fun JSONObject.sp(key: String, def: TextUnit): TextUnit =
        if (has(key)) optDouble(key).toFloat().sp else def

    /** "#RRGGBB" 或 "#AARRGGBB" → 0xAARRGGBB 的 Long（dayTokens/nightTokens 吃这个） */
    private fun argb(s: String): Long {
        val v = s.trim().removePrefix("#")
        require(v.length == 6 || v.length == 8) { "颜色格式不对：$s" }
        val rgb = v.toLong(16)
        return if (v.length == 6) 0xFF000000L or rgb else rgb
    }
}
