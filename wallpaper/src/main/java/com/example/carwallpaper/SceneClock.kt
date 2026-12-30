package com.example.carwallpaper

import android.content.Context
import java.util.Calendar
import kotlin.math.pow

/** 壁纸的日夜色板与时间状态。所有颜色为线性 RGB，直接喂给 Filament uniform。 */
object SceneClock {
    const val PREFS = "wallpaper_scene"
    const val KEY_MODE = "mode"
    const val KEY_MINUTES = "manual_minutes"
    const val MODE_AUTO = "auto"
    const val MODE_MANUAL = "manual"

    /** 由桌面主题档位同步过来的显示模式：AUTO 按时段，LIGHT/DARK 强制日/夜 */
    const val KEY_THEME_MODE = "theme_mode"
    const val THEME_AUTO = "AUTO"
    const val THEME_LIGHT = "LIGHT"
    const val THEME_DARK = "DARK"

    /** 跟随系统日间/夜间；关闭后壁纸只按自己的太阳高度角逻辑走，不受桌面主题档位影响 */
    const val KEY_FOLLOW_SYSTEM = "follow_system"
    /** 桌面 AUTO 模式下实际处于日间还是夜间（由桌面每当前状态同步过来） */
    const val KEY_SYSTEM_NIGHT = "system_night"

    fun setThemeMode(ctx: Context, mode: String) {
        val clean = when (mode.uppercase()) {
            THEME_LIGHT -> THEME_LIGHT
            THEME_DARK -> THEME_DARK
            else -> THEME_AUTO
        }
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_THEME_MODE, clean).apply()
    }

    fun themeMode(ctx: Context): String =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_THEME_MODE, THEME_AUTO) ?: THEME_AUTO

    fun setSystemNight(ctx: Context, night: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SYSTEM_NIGHT, night).apply()
    }

    fun followSystem(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_FOLLOW_SYSTEM, true)

    fun setFollowSystem(ctx: Context, follow: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FOLLOW_SYSTEM, follow).apply()
    }

    private fun systemNight(ctx: Context): Boolean? {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (sp.contains(KEY_SYSTEM_NIGHT)) sp.getBoolean(KEY_SYSTEM_NIGHT, false) else null
    }

    /** 桌面当前实际是日间还是夜间；用于原生模式下向桌面回报状态 */
    fun systemNightState(ctx: Context): Boolean? = when (themeMode(ctx)) {
        THEME_LIGHT -> false
        THEME_DARK -> true
        else -> systemNight(ctx)
    }

    // 晋城（约 35.49N, 112.85E, UTC+8）
    private const val LAT = 35.49
    private const val LON = 112.85

    data class SceneState(
        val mode: String,
        val minutes: Int,
        val solarElevation: Float,
        val solarAzimuth: Float,
        val zenith: FloatArray,
        val horizon: FloatArray,
        val ground: FloatArray,
        val fog: FloatArray,
        val sunDir: FloatArray,
        val sunColor: FloatArray,
        val sunAlpha: Float,
        val moonDir: FloatArray,
        val moonColor: FloatArray,
        val moonAlpha: Float,
        val cloudColor: FloatArray,
        val cloudShadow: FloatArray,
        val cloudCover: Float,
        val starAlpha: Float,
        val fogDensity: Float,
        val nightMix: Float,
        val mistColor: FloatArray,
        val mistDensity: Float,
    )

    private class Stop(
        val el: Float,
        val zenith: Int,
        val horizon: Int,
        val ground: Int,
        val fog: Int,
        val sun: Int,
        val cloud: Int,
        val cloudShadow: Int,
        val star: Float,
        val fogDensity: Float,
        val cover: Float,
        val mist: Int,
        val mistDensity: Float,
    )

    private val stops = arrayOf(
        Stop(-18f, 0x070B1C, 0x16233C, 0x060A12, 0x0A1422, 0x6E86B8, 0x1C2438, 0x070B13, 1.0f, 0.0085f, 0.32f, 0x26364A, 0.30f),
        Stop(-7f, 0x091228, 0x1B2742, 0x0A0F18, 0x172235, 0x9C7E8E, 0x2C3650, 0x0B1220, 0.72f, 0.0100f, 0.38f, 0x3C4C60, 0.42f),
        Stop(-1f, 0x1B3562, 0xD17352, 0x201A22, 0x8C5E58, 0xFF7A45, 0xE88470, 0x4A3248, 0.14f, 0.0112f, 0.45f, 0xD0A48E, 0.58f),
        Stop(6f, 0x35649E, 0xF0A066, 0x3A3238, 0xB88A78, 0xFFB66E, 0xFFC291, 0x7A5A66, 0.0f, 0.0095f, 0.46f, 0xEAD6C0, 0.50f),
        Stop(16f, 0x4A85C7, 0xC5DCEF, 0x6A7886, 0xB8CFE0, 0xFFF1D6, 0xF6F8FC, 0x9DB2C8, 0.0f, 0.0068f, 0.40f, 0xF0F4F8, 0.38f),
    )

    private class Segment(val a: Stop, val b: Stop, val t: Float)

    private fun segment(el: Float): Segment {
        val first = stops.first()
        val last = stops.last()
        if (el <= first.el) return Segment(first, first, 0f)
        if (el >= last.el) return Segment(last, last, 0f)
        var i = 0
        while (i < stops.size - 1 && el > stops[i + 1].el) i++
        val s0 = stops[i]
        val s1 = stops[i + 1]
        val raw = ((el - s0.el) / (s1.el - s0.el)).coerceIn(0f, 1f)
        val t = raw * raw * (3f - 2f * raw)
        return Segment(s0, s1, t)
    }

    fun state(ctx: Context, nowMs: Long): SceneState {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mode = sp.getString(KEY_MODE, MODE_AUTO) ?: MODE_AUTO
        val cal = Calendar.getInstance()
        var minutes: Int
        if (mode == MODE_MANUAL) {
            minutes = sp.getInt(KEY_MINUTES, 14 * 60 + 30).coerceIn(0, 1439)
            cal.set(Calendar.HOUR_OF_DAY, minutes / 60)
            cal.set(Calendar.MINUTE, minutes % 60)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
        } else {
            minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        }
        var solar = Solar.position(LAT, LON, cal.timeInMillis)
        if (followSystem(ctx)) {
            when (themeMode(ctx)) {
                // 打开「日夜调色（总开关）」后才启用太阳高度角调色：
                // 桌面手动切日间/夜间时壁纸跟着走；桌面自动档时按真实太阳高度角过渡
                THEME_LIGHT -> solar = Solar.Pos(30f, solar.azimuthDeg)
                THEME_DARK -> solar = Solar.Pos(-20f, solar.azimuthDeg)
            }
        }
        return stateFor(mode, minutes, solar)
    }

    fun stateFor(mode: String, minutes: Int, solar: Solar.Pos): SceneState {
        val el = solar.elevationDeg
        val seg = segment(el)
        val t = seg.t

        val zenith = mixColor(seg.a.zenith, seg.b.zenith, t)
        val horizon = mixColor(seg.a.horizon, seg.b.horizon, t)
        val ground = mixColor(seg.a.ground, seg.b.ground, t)
        val fog = mixColor(seg.a.fog, seg.b.fog, t)
        val sun = mixColor(seg.a.sun, seg.b.sun, t)
        val cloud = mixColor(seg.a.cloud, seg.b.cloud, t)
        val cloudShadow = mixColor(seg.a.cloudShadow, seg.b.cloudShadow, t)
        val star = mix(seg.a.star, seg.b.star, t)
        val fogDensity = mix(seg.a.fogDensity, seg.b.fogDensity, t)
        val cover = mix(seg.a.cover, seg.b.cover, t)
        val mist = mixColor(seg.a.mist, seg.b.mist, t)
        val mistDensity = mix(seg.a.mistDensity, seg.b.mistDensity, t)

        val azRad = Math.toRadians(solar.azimuthDeg.toDouble())
        val elRad = Math.toRadians(el.toDouble())
        val ce = kotlin.math.cos(elRad).toFloat()
        val sunDir = normalize(
            floatArrayOf(
                kotlin.math.sin(azRad).toFloat() * ce,
                kotlin.math.sin(elRad).toFloat(),
                kotlin.math.cos(azRad).toFloat() * ce,
            )
        )

        // 月亮放在太阳对面、高度约 24°
        val moonDir = normalize(floatArrayOf(-sunDir[0], 0.42f, -sunDir[2]))

        val sunAlpha = smooth(-12f, -2f, el)
        val moonAlpha = (1f - smooth(-8f, 5f, el)) * 0.62f
        val nightMix = 1f - smooth(-12f, 4f, el)

        return SceneState(
            mode = mode,
            minutes = minutes,
            solarElevation = el,
            solarAzimuth = solar.azimuthDeg,
            zenith = zenith,
            horizon = horizon,
            ground = ground,
            fog = fog,
            sunDir = sunDir,
            sunColor = sun,
            sunAlpha = sunAlpha,
            moonDir = moonDir,
            moonColor = Col(0xBFD2FF).copyOf(),
            moonAlpha = moonAlpha,
            cloudColor = cloud,
            cloudShadow = cloudShadow,
            cloudCover = cover,
            starAlpha = star,
            fogDensity = fogDensity,
            nightMix = nightMix,
            mistColor = mist,
            mistDensity = mistDensity,
        )
    }

    private fun mixColor(a: Int, b: Int, t: Float): FloatArray {
        val ca = Col(a)
        val cb = Col(b)
        return floatArrayOf(
            mix(ca[0], cb[0], t),
            mix(ca[1], cb[1], t),
            mix(ca[2], cb[2], t),
        )
    }

    fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun smooth(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun normalize(v: FloatArray): FloatArray {
        val len = kotlin.math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (len < 1e-6f) return floatArrayOf(0f, 1f, 0f)
        return floatArrayOf(v[0] / len, v[1] / len, v[2] / len)
    }

    private val colorCache = HashMap<Int, FloatArray>()

    fun Col(hex: Int): FloatArray = colorCache.getOrPut(hex) {
        floatArrayOf(
            srgbToLinear(((hex shr 16) and 0xFF) / 255f),
            srgbToLinear(((hex shr 8) and 0xFF) / 255f),
            srgbToLinear((hex and 0xFF) / 255f),
        )
    }

    private fun srgbToLinear(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)

    fun hhmm(minutes: Int): String {
        val m = ((minutes % 1440) + 1440) % 1440
        return "%02d:%02d".format(m / 60, m % 60)
    }

    fun phaseLabel(el: Float): String = when {
        el >= 10f -> "白天"
        el >= -1f -> "晨昏"
        el >= -8f -> "暮光"
        else -> "夜晚"
    }
}
