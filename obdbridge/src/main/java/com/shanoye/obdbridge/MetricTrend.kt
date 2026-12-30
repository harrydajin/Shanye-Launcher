package com.shanoye.obdbridge

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import java.util.Locale

/** 油量使用绝对比例。温度、电压使用带时间与幅度说明的折线。 */
internal class MetricTrend(context: Context, private val key: String, private val ink: Int) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
    private val curve = Path()
    private var series = emptyList<TrendSample>()
    private var fuel = -1f
    private var caption = ""

    fun show(value: Number, samples: List<TrendSample>) {
        if (key == "fuel_pct") {
            if (value.toFloat() == fuel) return
            fuel = value.toFloat().coerceIn(0f, 100f)
        } else {
            if (samples === series && caption.isNotEmpty()) return
            series = samples
            caption = if (samples.size < 2) "正在采集趋势…" else {
                val seconds = ((samples.last().time - samples.first().time) / 1000).coerceAtLeast(1)
                val min = samples.minOf { it.value }
                val max = samples.maxOf { it.value }
                val range = if (key == "coolant_c") "${min.toInt()} – ${max.toInt()} °C"
                    else String.format(Locale.US, "%.2f – %.2f V", min, max)
                "近 $seconds 秒    $range"
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height - 24f * density
        val baseline = height - 3f * density
        paint.style = Paint.Style.FILL
        paint.textSize = density * 13f
        paint.color = 0xFFB8C7DB.toInt()
        if (key == "fuel_pct") {
            canvas.drawText("0", 0f, baseline, paint)
            canvas.drawText("100%", w - paint.measureText("100%"), baseline, paint)
            val gap = density * 3
            val stride = (w + gap) / 20
            for (i in 0..19) {
                val x = i * stride
                val y = h * .22f
                val r = density * 2
                paint.color = 0xFF324960.toInt()
                canvas.drawRoundRect(x, y, x + stride - gap, h, r, r, paint)
                val filled = (fuel / 5 - i).coerceIn(0f, 1f)
                paint.color = ink
                if (filled > 0) canvas.drawRoundRect(x, y, x + (stride - gap) * filled, h, r, r, paint)
            }
            return
        }
        canvas.drawText(caption, 0f, baseline, paint)
        if (series.size < 2) return
        val min = series.minOf { it.value }
        val max = series.maxOf { it.value }
        val span = (max - min).coerceAtLeast(if (key == "coolant_c") 5f else .5f)
        val start = series.first().time
        val duration = (series.last().time - start).coerceAtLeast(1L)
        paint.color = ink
        paint.strokeWidth = density * 2
        paint.style = Paint.Style.STROKE
        curve.rewind()
        series.forEachIndexed { i, sample ->
            val x = (w - 8 * density) * (sample.time - start) / duration + 4 * density
            val y = h * (.5f - .74f * (sample.value - (max + min) / 2) / span)
            if (i == 0) curve.moveTo(x, y) else curve.lineTo(x, y)
            if (i == series.lastIndex) canvas.drawCircle(x, y, 2 * density, paint)
        }
        canvas.drawPath(curve, paint)
    }
}
