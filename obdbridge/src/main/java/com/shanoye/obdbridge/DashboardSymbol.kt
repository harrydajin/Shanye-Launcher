package com.shanoye.obdbridge

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** 24 单位网格上的车况线图标。 */
internal class DashboardSymbol(context: Context, private val key: String, ink: Int) : View(context) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shape = Path().apply {
        when (key) {
            "fuel_pct" -> {
                moveTo(2f, 21f); lineTo(15f, 21f)
                moveTo(4f, 21f); lineTo(4f, 5f); quadTo(4f, 3f, 6f, 3f)
                lineTo(11f, 3f); quadTo(13f, 3f, 13f, 5f); lineTo(13f, 21f)
                moveTo(4f, 10f); lineTo(13f, 10f)
                moveTo(13f, 13f); lineTo(15f, 13f); quadTo(17f, 13f, 17f, 15f)
                lineTo(17f, 17f); cubicTo(17f, 20f, 21f, 20f, 21f, 17f)
                lineTo(21f, 8f); lineTo(17f, 4f)
                moveTo(18f, 6f); lineTo(18f, 9f); lineTo(21f, 10f)
            }
            "coolant_c" -> {
                moveTo(9f, 14f); lineTo(9f, 5f); cubicTo(9f, 1f, 14f, 1f, 14f, 5f); lineTo(14f, 14f)
                moveTo(14f, 6f); lineTo(18f, 6f); moveTo(14f, 10f); lineTo(17f, 10f)
                for (y in listOf(16f, 20f)) {
                    moveTo(2f, y); quadTo(4.5f, y - 2.5f, 7f, y); quadTo(9.5f, y + 2.5f, 12f, y)
                    quadTo(14.5f, y - 2.5f, 17f, y); quadTo(19.5f, y + 2.5f, 22f, y)
                }
            }
            "voltage_v" -> {
                addRoundRect(2f, 7f, 22f, 20f, 2f, 2f, Path.Direction.CW)
                moveTo(6f, 4f); lineTo(9f, 4f); moveTo(15f, 4f); lineTo(18f, 4f)
                moveTo(5f, 13.5f); lineTo(9f, 13.5f); moveTo(14f, 13.5f); lineTo(18f, 13.5f)
                moveTo(16f, 11.5f); lineTo(16f, 15.5f)
            }
            else -> {
                addArc(2f, 4f, 22f, 24f, 154f, 232f)
                moveTo(12f, 15f); lineTo(17f, 9f); moveTo(9f, 19f); lineTo(15f, 19f)
            }
        }
    }
    override fun onDraw(canvas: Canvas) {
        canvas.scale(width / 24f, height / 24f)
        canvas.drawPath(shape, line)
    }
}
