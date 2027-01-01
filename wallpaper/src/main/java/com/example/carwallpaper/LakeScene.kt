package com.example.carwallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.carshared.DayNightTransition
import kotlin.math.PI
import kotlin.math.sin

/** 栖湖直接从 APK 读取，不使用云端文件、已安装标记或其他场景的素材。 */
internal object LakeScene {
    const val PATH = "special:shanye_lake"
    const val TITLE = "山野 · 栖湖"
    val assets = listOf("day", "sunset", "night").map { "wallpapers/lake/$it.webp" }
    val backdrops = assets.map { it.replace("lake/", "lake/base_") }

    fun isLandscape(path: String?) = path == PATH || MtFujiScene.isMtFuji(path)

    fun decode(ctx: Context, index: Int, sample: Int = 1, backdrop: Boolean = false): Bitmap =
        ctx.assets.open((if (backdrop) backdrops else assets)[index]).use { stream ->
            checkNotNull(BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }))
        }

    private fun fade(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    // 日出反向走同一条曲线。两个端点也对应桌面强制日间、夜间。
    fun light(elevation: Float): Light {
        if (!elevation.isFinite()) return Light.DAY
        return Light(fade((elevation - 1f) / 9f), fade((-1f - elevation) / 8f))
    }

    fun current(ctx: Context, now: Long): Light =
        if (SceneClock.followSystem(ctx)) light(SceneClock.state(ctx, now).solarElevation)
        else Light.DAY

    data class Light(val day: Float, val night: Float) {
        val dusk get() = (1f - day - night).coerceIn(0f, 1f)
        val dominant get() = when {
            day >= .5f -> 0
            night >= .5f -> 2
            else -> 1
        }

        companion object {
            val DAY = Light(1f, 0f)
            val DUSK = Light(0f, 0f)
            val NIGHT = Light(0f, 1f)
        }
    }

    /** 同一盏炉火，窗内有细微火苗，草地和水面的散射光只随整体火势变化。 */
    class Hearth {
        var flame = .5f
            private set
        var drift = 0f
            private set
        var warmth = .5f
            private set

        private fun wave(ms: Long, period: Int, phase: Float = 0f) =
            sin((ms % period) * (2 * PI / period) + phase).toFloat()

        fun update(ms: Long) {
            // 火势有缓有急，避免各个波形相互抵消后连续数秒看不出变化。
            val swell = wave(ms, 6760, .36f * wave(ms, 16800))
            warmth = fade(.5f + .40f * swell + .087f * wave(ms + 1350, 11900) +
                .059f * wave(ms, 3760))
            flame = .10f + .8f * warmth + .064f * wave(ms, 1630) + .036f * wave(ms + 300, 1070)
            // 偏移不超过半格窗宽，只移动暖光中心，不移动窗框。
            drift = .0019f * wave(ms, 5280) + .0008f * wave(ms + 930, 2540)
        }
    }

    /** 预览快速连点时以当前混合颜色为起点。时钟跳变不会中断过渡。 */
    class Lighting {
        private var start = Light.DAY
        private var target = Light.DAY
        private var since = -1L
        var day = 1f
            private set
        var night = 0f
            private set

        fun update(now: Long, next: Light? = null) {
            if (since < 0L) {
                if (next == null) return
                target = next
                start = next
                since = now
            }
            val f = fade((now - since).toFloat() / DayNightTransition.DURATION_MS)
            day = start.day + (target.day - start.day) * f
            night = start.night + (target.night - start.night) * f
            if (next != null && next != target) {
                start = Light(day, night)
                target = next
                since = now
            }
        }
    }
}
