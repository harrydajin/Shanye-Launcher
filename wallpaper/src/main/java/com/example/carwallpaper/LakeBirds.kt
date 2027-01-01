package com.example.carwallpaper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 各自独立穿过镜头，夜间有月光轮廓，远处以滑翔为主。 */
internal object LakeBirds {
    const val COLS = 8
    const val ROWS = 4
    private const val TILE = 96
    private const val TAU = 2 * PI
    data class Flight(val offset: Int, val period: Int, val crossing: Int, val height: Float,
                      val span: Float, val opacity: Float, val beats: Float, val direction: Int)
    val flights = listOf(
        Flight(8, 47, 31, .225f, .016f, .68f, 2.1f, 1),
        Flight(3, 53, 34, .18f, .012f, .52f, 2.5f, 1),
        Flight(41, 59, 25, .28f, .021f, .75f, 1.8f, -1),
        Flight(6, 67, 43, .105f, .0095f, .43f, 2.9f, -1),
        Flight(19, 52, 33, .143f, .014f, .63f, 2.3f, 1),
        Flight(22, 43, 27, .261f, .017f, .71f, 2.0f, -1),
        Flight(33, 61, 40, .202f, .011f, .54f, 2.6f, 1),
        Flight(31, 47, 33, .294f, .019f, .74f, 1.9f, 1),
        Flight(30, 53, 37, .082f, .012f, .59f, 2.4f, 1),
        Flight(11, 59, 38, .152f, .015f, .61f, 2.3f, -1),
        Flight(39, 67, 47, .234f, .010f, .49f, 2.7f, -1),
        Flight(45, 52, 31, .192f, .020f, .76f, 1.9f, 1),
        Flight(1, 43, 28, .326f, .022f, .77f, 1.7f, -1)
    )

    fun visibility(day: Float, night: Float) = .93f + .07f * day - .10f * night

    fun frame(time: Float, bird: Flight): Int {
        // 一轮包含数次拍翅和一段滑翔，收翅与展翼用不同的节奏。
        val beat = time * bird.beats
        val pulse = beat % 8f
        if (pulse >= 4f) return 0
        return ((beat % 1f) * COLS * ROWS).toInt()
    }

    // 程序绘制透明图集。肘关节先摆动，翼尖跟随，展翼宽度随倾角缩短。
    fun atlas(): Bitmap {
        val bitmap = Bitmap.createBitmap(TILE * COLS, TILE * ROWS, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff0d1b2c.toInt() }
        for (frame in 0 until COLS * ROWS) {
            canvas.save()
            canvas.translate((frame % COLS + .5f) * TILE, (frame / COLS + .5f) * TILE)
            val phase = TAU * frame / (COLS * ROWS)
            val elbow = (-9 - 11 * sin(phase)).toFloat()
            val tip = (-5 - 28 * sin(phase - .22) - 4 * cos(phase)).toFloat()
            val reach = (45 - 9 * sin(phase) * sin(phase)).toFloat()
            for (side in intArrayOf(-1, 1)) {
                canvas.save()
                canvas.scale(side.toFloat(), 1f)
                val wing = Path().apply {
                    moveTo(0f, -1f)
                    quadTo(11f, elbow - 3f, 21f, elbow)
                    quadTo(30f, elbow + 1f, reach, tip)
                    quadTo(34f, elbow + 9f, 20f, elbow + 6f)
                    quadTo(12f, elbow + 6f, 2f, 6f)
                    close()
                }
                canvas.drawPath(wing, ink)
                canvas.restore()
            }
            canvas.drawOval(-4.5f, -3.5f, 5.5f, 7f, ink)
            canvas.restore()
        }
        return bitmap
    }
}
