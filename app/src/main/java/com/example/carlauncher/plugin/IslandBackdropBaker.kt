package com.example.carlauncher.plugin

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.example.carlauncher.ui.components.FrostedBackdropFrame
import com.example.carlauncher.ui.components.FrostedOverlay
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * 把桌面卡片磨砂用的整屏底图烘成一张低分辨率 JPEG，供独立进程的灵动岛当背景用。
 *
 * 这里完整复刻 [com.example.carlauncher.ui.components.frostedGlassSurface] 的合成顺序：
 * 日/夜底图交叉淡入 → 壁纸层的全局 veil → 卡片深色玻璃色调，最后只留一张不透明图。
 * 1280×720 级别保持 320×180；高分辨率屏幕由 [IslandBackdropSizing] 限制最长边和总像素，
 * 灵动岛按自己的屏幕位置裁一块铺进液态轮廓即可；桌面卡片本身不受影响。
 */
internal object IslandBackdropBaker {
    private var outW = 0
    private var outH = 0
    private var bitmap: Bitmap? = null
    private var canvas: Canvas? = null
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val rectPaint = Paint()

    fun bake(frame: FrostedBackdropFrame, darkValue: Float): ByteArray? {
        val sw = frame.screenW
        val sh = frame.screenH
        if (sw <= 0 || sh <= 0) return null
        val base = frame.base
        val night = frame.night
        if (base == null && night == null) return null
        val output = IslandBackdropSizing.fit(sw, sh)
        val tw = output.width
        val th = output.height
        val dark = darkValue.coerceIn(0f, 1f)
        return runCatching {
            synchronized(this) {
                if (bitmap == null || outW != tw || outH != th) {
                    bitmap = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                    canvas = Canvas(bitmap!!)
                    outW = tw
                    outH = th
                }
                val c = canvas!!
                val b = bitmap!!
                c.drawColor(android.graphics.Color.BLACK)
                val dst = Rect(0, 0, tw, th)
                bitmapPaint.alpha = 255
                if (base != null) {
                    c.drawBitmap(base.asAndroidBitmap(), null, dst, bitmapPaint)
                }
                if (night != null && dark > 0.001f) {
                    bitmapPaint.alpha = (dark * 255f).roundToInt().coerceIn(0, 255)
                    c.drawBitmap(night.asAndroidBitmap(), null, dst, bitmapPaint)
                    bitmapPaint.alpha = 255
                }
                val full = Rect(0, 0, tw, th)
                fun veil(color: Color) {
                    rectPaint.color = color.toArgb()
                    c.drawRect(full, rectPaint)
                }
                when (frame.overlay) {
                    FrostedOverlay.USER -> veil(Color.Black.copy(alpha = 0.18f + 0.18f * dark))
                    FrostedOverlay.THEME -> veil(
                        lerp(
                            Color.White.copy(alpha = 0.10f),
                            Color(0xFF03070C).copy(alpha = 0.16f),
                            dark
                        )
                    )
                    FrostedOverlay.BUILTIN -> {
                        if (dark > 0.01f) {
                            veil(Color(0xFF04070C).copy(alpha = 0.10f * dark))
                        }
                        veil(Color.Black.copy(alpha = 0.10f + 0.06f * dark))
                    }
                    FrostedOverlay.NONE -> Unit
                }
                // 卡片同款深色玻璃色调（与 FrostedBackdrop.kt 的 frostedTone/frostedAlpha 对齐）
                val tone = lerp(Color(0xFF101B27), Color(0xFF04080E), dark)
                veil(tone.copy(alpha = 0.58f + 0.04f * dark))
                val bos = ByteArrayOutputStream(16384)
                if (!b.compress(Bitmap.CompressFormat.JPEG, 76, bos)) null else bos.toByteArray()
            }
        }.getOrNull()
    }
}