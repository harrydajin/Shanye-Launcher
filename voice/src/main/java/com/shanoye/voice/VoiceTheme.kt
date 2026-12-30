package com.shanoye.voice

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.util.Log
import kotlin.math.pow

/**
 * 语音 App 主题配色，与灵动岛 IslandTheme 保持同一套设计：
 *   - desktop 跟随桌面：同步桌面当前颜色主题的强调色与日夜状态；
 *   - light / dark：浅色 / 深色玻璃，强调色同样同步桌面颜色主题；
 *   - rouge 胭脂、sky 晴空、car 车机强光：独立配色；
 * 跟随数据通过山野桌面已导出的只读 ContentProvider（theme 端点）获取，
 * 拿不到桌面数据时回落到系统 uiMode 日夜，离线/仅本地场景也能正常切换。
 */
object VoiceTheme {

    private const val TAG = "VoiceTheme"
    private const val PREFS = "voice_prefs"
    private const val KEY_MODE = "theme_mode"
    private const val KEY_HOST_NIGHT = "host_theme_night"
    private const val KEY_HOST_ACCENT = "host_theme_accent"
    private const val KEY_HOST_ON_ACCENT = "host_theme_on_accent"
    private const val THEME_URI =
        "content://com.example.carlauncher.serverconfig/theme"

    const val MODE_DESKTOP = "desktop"
    const val MODE_LIGHT = "light"
    const val MODE_DARK = "dark"
    const val MODE_ROUGE = "rouge"
    const val MODE_SKY = "sky"
    const val MODE_CAR = "car"

    data class HostTheme(
        val night: Boolean,
        val accent: Int,
        val onAccent: Int
    )

    data class ThemeChoice(
        val mode: String,
        val title: String,
        val desc: String,
        val dot: Int
    )

    data class VoicePalette(
        val mode: String,
        val dark: Boolean,
        val bgTop: Int,
        val bgBottom: Int,
        val rail: Int,
        val card: Int,
        val surface: Int,
        val input: Int,
        val stroke: Int,
        val divider: Int,
        val text: Int,
        val text2: Int,
        val text3: Int,
        val accent: Int,
        val accentAlt: Int,
        val onAccent: Int,
        val accentSoft: Int,
        val accentLine: Int,
        val ripple: Int,
        val warning: Int,
        val warningBg: Int,
        val warningStroke: Int,
        val track: Int,
        val neutralBadge: Int,
        val switchOffThumb: Int,
        val switchOffTrack: Int
    )

    private data class Base(
        val dark: Boolean,
        val bgTop: Int,
        val bgBottom: Int,
        val rail: Int,
        val card: Int,
        val surface: Int,
        val input: Int,
        val stroke: Int,
        val divider: Int,
        val text: Int,
        val text2: Int,
        val text3: Int,
        val defaultAccent: Int,
        val warning: Int,
        val track: Int,
        val neutralBadge: Int,
        val switchOffThumb: Int,
        val switchOffTrack: Int
    )

    private val DARK = Base(
        dark = true,
        bgTop = 0xFF1E2028.toInt(),
        bgBottom = 0xFF14161C.toInt(),
        rail = 0xFF171A22.toInt(),
        card = 0x1EFFFFFF,
        surface = 0x26FFFFFF,
        input = 0xCC0E1117.toInt(),
        stroke = 0x33FFFFFF,
        divider = 0x1FFFFFFF,
        text = 0xFFFFFFFF.toInt(),
        text2 = 0xA8FFFFFF.toInt(),
        text3 = 0x73FFFFFF.toInt(),
        defaultAccent = 0xFF3B82F6.toInt(),
        warning = 0xFFF2C879.toInt(),
        track = 0x22FFFFFF,
        neutralBadge = 0x26FFFFFF,
        switchOffThumb = 0xFFA9BABF.toInt(),
        switchOffTrack = 0xFF3A4754.toInt()
    )

    private val LIGHT = Base(
        dark = false,
        bgTop = 0xFFF2F4F9.toInt(),
        bgBottom = 0xFFE7EBF2.toInt(),
        rail = 0xFFEEF2F8.toInt(),
        card = 0xCCFFFFFF.toInt(),
        surface = 0xFFF8FAFD.toInt(),
        input = 0xE6FFFFFF.toInt(),
        stroke = 0x28000000,
        divider = 0x1F000000,
        text = 0xFF101218.toInt(),
        text2 = 0xBD101218.toInt(),
        text3 = 0x8F101218.toInt(),
        defaultAccent = 0xFF2F6FE0.toInt(),
        warning = 0xFF9A5B00.toInt(),
        track = 0x1E000000,
        neutralBadge = 0x12000000,
        switchOffThumb = 0xFF97A3AE.toInt(),
        switchOffTrack = 0xFFC9D2DC.toInt()
    )

    private val ROUGE = Base(
        dark = true,
        bgTop = 0xFF1A0A12.toInt(),
        bgBottom = 0xFF0E0509.toInt(),
        rail = 0xFF160A10.toInt(),
        card = 0x22FFFFFF,
        surface = 0xFF26141F.toInt(),
        input = 0xCC14080E.toInt(),
        stroke = 0x33FFA8C2,
        divider = 0x2BFFFFFF,
        text = 0xFFFFFFFF.toInt(),
        text2 = 0xB3FFFFFF.toInt(),
        text3 = 0x80FFFFFF.toInt(),
        defaultAccent = 0xFFFF7CA2.toInt(),
        warning = 0xFFFFB86B.toInt(),
        track = 0x33FFFFFF,
        neutralBadge = 0x24FFFFFF,
        switchOffThumb = 0xFFB8A6AD.toInt(),
        switchOffTrack = 0xFF4A2B39.toInt()
    )

    private val SKY = Base(
        dark = false,
        bgTop = 0xFF32ABFD.toInt(),
        bgBottom = 0xFFF7EFE1.toInt(),
        rail = 0xB3FFFFFF.toInt(),
        card = 0x7AFFFFFF,
        surface = 0xCCFFFFFF.toInt(),
        input = 0xE6FFFFFF.toInt(),
        stroke = 0x3C0C2038,
        divider = 0x220C2038,
        text = 0xFF0C2038.toInt(),
        text2 = 0xC70C2038.toInt(),
        text3 = 0x990C2038.toInt(),
        defaultAccent = 0xFF1667C9.toInt(),
        warning = 0xFF8A4B00.toInt(),
        track = 0x220C2038,
        neutralBadge = 0x140C2038,
        switchOffThumb = 0xFFFFFFFF.toInt(),
        switchOffTrack = 0xFF9FC4E8.toInt()
    )

    private val CAR = Base(
        dark = true,
        bgTop = 0xFF0A1018.toInt(),
        bgBottom = 0xFF05080D.toInt(),
        rail = 0xFF080C13.toInt(),
        card = 0x2EFFFFFF,
        surface = 0x33FFFFFF,
        input = 0xE60D141C.toInt(),
        stroke = 0x66FFB020,
        divider = 0x33FFFFFF,
        text = 0xFFFFFFFF.toInt(),
        text2 = 0xE0FFFFFF.toInt(),
        text3 = 0xB3FFFFFF.toInt(),
        defaultAccent = 0xFFFFB020.toInt(),
        warning = 0xFFFFD27A.toInt(),
        track = 0x38FFFFFF,
        neutralBadge = 0x2EFFFFFF,
        switchOffThumb = 0xFFFFFFFF.toInt(),
        switchOffTrack = 0xFF4A3A1F.toInt()
    )

    fun themeMode(ctx: Context): String {
        val saved = ctx.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, MODE_DESKTOP)
        return validMode(saved) ?: MODE_DESKTOP
    }

    fun setThemeMode(ctx: Context, mode: String) {
        val valid = validMode(mode) ?: MODE_DESKTOP
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, valid).apply()
    }

    fun validMode(mode: String?): String? = when (mode) {
        MODE_DESKTOP, MODE_LIGHT, MODE_DARK, MODE_ROUGE, MODE_SKY, MODE_CAR -> mode
        else -> null
    }

    fun modeLabel(mode: String): String = when (mode) {
        MODE_DESKTOP -> "跟随桌面"
        MODE_LIGHT -> "浅色"
        MODE_DARK -> "深色"
        MODE_ROUGE -> "胭脂"
        MODE_SKY -> "晴空"
        MODE_CAR -> "车机强光"
        else -> "跟随桌面"
    }

    fun choices(paletteAccent: Int): List<ThemeChoice> = listOf(
        ThemeChoice(MODE_DESKTOP, "跟随桌面", "完整同步桌面配色", paletteAccent),
        ThemeChoice(MODE_LIGHT, "浅色", "浅色玻璃 · 同色高亮", 0xFFB7C2D0.toInt()),
        ThemeChoice(MODE_DARK, "深色", "深色玻璃 · 同色高亮", 0xFF262A36.toInt()),
        ThemeChoice(MODE_ROUGE, "胭脂", "红粉撞色", 0xFFFF7CA2.toInt()),
        ThemeChoice(MODE_SKY, "晴空", "天空蓝渐变", 0xFF32ABFD.toInt()),
        ThemeChoice(MODE_CAR, "车机强光", "高对比 · 琥珀强调", 0xFFFFB020.toInt())
    )

    fun cachedHostTheme(ctx: Context): HostTheme? {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!sp.contains(KEY_HOST_ACCENT)) return null
        val accent = sp.getInt(KEY_HOST_ACCENT, 0)
        val onAccent = sp.getInt(KEY_HOST_ON_ACCENT, onAccentFor(accent))
        return HostTheme(sp.getBoolean(KEY_HOST_NIGHT, systemNight(ctx)), accent, onAccent)
    }

    /**
     * 从桌面读取当前主题状态并写入本地缓存；返回缓存是否发生变化。
     * 只做一次轻量 ContentProvider 查询，不唤醒桌面 Activity；失败静默回落缓存/系统日夜。
     */
    fun refreshHostTheme(ctx: Context): Boolean {
        val host = queryHostTheme(ctx) ?: return false
        val app = ctx.applicationContext
        val sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val prev = cachedHostTheme(app)
        if (prev == host) return false
        sp.edit()
            .putBoolean(KEY_HOST_NIGHT, host.night)
            .putInt(KEY_HOST_ACCENT, host.accent)
            .putInt(KEY_HOST_ON_ACCENT, host.onAccent)
            .apply()
        return true
    }

    private fun queryHostTheme(ctx: Context): HostTheme? = runCatching {
        val uri = Uri.parse(THEME_URI)
        ctx.applicationContext.contentResolver.query(
            uri,
            arrayOf("night", "accent", "on_accent"),
            null,
            null,
            null
        )?.use { c ->
            if (!c.moveToFirst()) return@use null
            val ni = c.getColumnIndex("night")
            val ai = c.getColumnIndex("accent")
            val oi = c.getColumnIndex("on_accent")
            if (ni < 0 || ai < 0 || oi < 0 || c.isNull(ni) || c.isNull(ai)) return@use null
            val nightRaw = c.getString(ni).orEmpty().trim().lowercase()
            val night = nightRaw == "1" || nightRaw == "true" || nightRaw == "night"
            val accent = parseArgb(c.getString(ai)) ?: return@use null
            val onAccent = parseArgb(c.getString(oi)) ?: onAccentFor(accent)
            HostTheme(night, accent, onAccent)
        }
    }.onFailure {
        Log.d(TAG, "读取桌面主题失败，使用缓存/系统日夜：${it.message}")
    }.getOrNull()

    private fun parseArgb(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim()
        return s.toLongOrNull()?.toInt()
            ?: runCatching { android.graphics.Color.parseColor(s) }.getOrNull()
    }

    fun systemNight(ctx: Context): Boolean {
        val mode = ctx.applicationContext.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    fun palette(ctx: Context): VoicePalette =
        paletteFor(themeMode(ctx), cachedHostTheme(ctx), systemNight(ctx))

    fun defaultPalette(): VoicePalette = paletteFor(MODE_DARK, null, true)

    fun paletteFor(mode: String, host: HostTheme?, systemNight: Boolean): VoicePalette {
        val kind = when (mode) {
            MODE_LIGHT, MODE_DARK, MODE_ROUGE, MODE_SKY, MODE_CAR -> mode
            else -> if (host?.night ?: systemNight) MODE_DARK else MODE_LIGHT
        }
        val base = when (kind) {
            MODE_DARK -> DARK
            MODE_ROUGE -> ROUGE
            MODE_SKY -> SKY
            MODE_CAR -> CAR
            else -> LIGHT
        }
        val themedAccent = when (kind) {
            MODE_ROUGE -> 0xFFFF7CA2.toInt()
            MODE_SKY -> 0xFF1667C9.toInt()
            MODE_CAR -> 0xFFFFB020.toInt()
            else -> null
        }
        val rawAccent = when {
            themedAccent != null -> themedAccent
            host != null -> host.accent
            else -> base.defaultAccent
        }
        val accent = tuneAccent(rawAccent, base.dark)
        val onAccent = when {
            themedAccent != null || accent != rawAccent -> onAccentFor(accent)
            host != null -> host.onAccent
            else -> onAccentFor(accent)
        }
        val accentAlt = blend(accent, if (base.dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), 0.16f)
        val accentSoft = if (base.dark) blend(base.bgTop, accent, 0.24f)
        else blend(0xFFFFFFFF.toInt(), accent, 0.16f)
        val accentLine = if (base.dark) blend(base.bgTop, accent, 0.58f)
        else blend(0xFFFFFFFF.toInt(), accent, 0.52f)
        val ripple = withAlpha(accent, 0x38)
        val warningBg = if (base.dark) blend(base.bgTop, base.warning, 0.18f)
        else blend(0xFFFFFFFF.toInt(), base.warning, 0.16f)
        val warningStroke = blend(warningBg, base.warning, 0.55f)
        return VoicePalette(
            mode = mode,
            dark = base.dark,
            bgTop = base.bgTop,
            bgBottom = base.bgBottom,
            rail = base.rail,
            card = base.card,
            surface = base.surface,
            input = base.input,
            stroke = base.stroke,
            divider = base.divider,
            text = base.text,
            text2 = base.text2,
            text3 = base.text3,
            accent = accent,
            accentAlt = accentAlt,
            onAccent = onAccent,
            accentSoft = accentSoft,
            accentLine = accentLine,
            ripple = ripple,
            warning = base.warning,
            warningBg = warningBg,
            warningStroke = warningStroke,
            track = base.track,
            neutralBadge = base.neutralBadge,
            switchOffThumb = base.switchOffThumb,
            switchOffTrack = base.switchOffTrack
        )
    }

    private fun onAccentFor(accent: Int): Int =
        if (luminance(accent) > 0.32f) 0xFF0C1018.toInt() else 0xFFFFFFFF.toInt()

    /**
     * 桌面颜色主题的强调色原本是对着桌面的浅色/深色底调过的；语音页允许用户
     * 独立选浅色或深色，深色底上遇到墨蓝这类低亮强调色会看不清文字，
     * 这里按背景明暗做一次保底提亮 / 压暗（和灵动岛 tuneAccent 同思路，幅度更保守）。
     */
    private fun tuneAccent(accent: Int, darkBg: Boolean): Int {
        val lum = luminance(accent)
        return when {
            darkBg && lum < 0.30f -> blend(accent, 0xFFFFFFFF.toInt(), 0.55f)
            !darkBg && lum > 0.72f -> blend(accent, 0xFF000000.toInt(), 0.35f)
            else -> accent
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)

    private fun blend(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(shift: Int): Int {
            val ca = (a ushr shift) and 0xFF
            val cb = (b ushr shift) and 0xFF
            return (ca + (cb - ca) * k).toInt().coerceIn(0, 255)
        }
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun luminance(color: Int): Float {
        fun lin(v: Int): Float {
            val s = v / 255f
            return if (s <= 0.03928f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f)
        }
        return 0.2126f * lin((color ushr 16) and 0xFF) +
            0.7152f * lin((color ushr 8) and 0xFF) +
            0.0722f * lin(color and 0xFF)
    }
}