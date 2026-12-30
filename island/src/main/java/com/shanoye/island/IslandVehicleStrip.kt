package com.shanoye.island

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

internal enum class VehicleMetric(val label: String) {
    FUEL("剩余油量"), CHARGE("动力电池电量"), COOLANT("冷却液温度"), VOLTAGE("控制模块电压"), RPM("发动机转速")
}

internal data class VehicleReading(val metric: VehicleMetric, val value: String)

internal object IslandVehicleSummary {
    // 只匹配内置车况卡，外部插件可使用相同短 ID。
    private const val PREFIX = "plugin:${HostBridge.LAUNCHER_PKG}/"
    fun metricFor(key: String): VehicleMetric? = when (key) {
        "${PREFIX}fuel" -> VehicleMetric.FUEL
        "${PREFIX}soc" -> VehicleMetric.CHARGE
        "${PREFIX}coolant" -> VehicleMetric.COOLANT
        "${PREFIX}voltage" -> VehicleMetric.VOLTAGE
        "${PREFIX}rpm" -> VehicleMetric.RPM
        else -> null
    }

    fun readings(car: IslandCar): List<VehicleReading> {
        if (!car.connected) return emptyList()
        return listOfNotNull(
            car.fuelPct?.takeIf { it in 0f..100f }?.let {
                VehicleReading(VehicleMetric.FUEL, "${it.roundToInt()}%")
            },
            car.socPct?.takeIf { it in 0f..100f }?.let {
                VehicleReading(VehicleMetric.CHARGE, "${it.roundToInt()}%")
            },
            car.coolantC?.takeIf { it in -40..160 }?.let {
                VehicleReading(VehicleMetric.COOLANT, "$it°C")
            },
            car.voltageV?.takeIf { it in 6f..36f }?.let {
                VehicleReading(VehicleMetric.VOLTAGE, String.format(Locale.US, "%.1f V", it))
            }
        )
    }
}

// 与车况桥同一套仪表符号。动力电池用闪电，控制模块电压用正负极，避免两个百分比混淆。
private val symbols by lazy {
    VehicleMetric.entries.associateWith { metric ->
        ImageVector.Builder(metric.name, 24.dp, 24.dp, 24f, 24f).apply {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                when (metric) {
                    VehicleMetric.FUEL -> {
                        moveTo(2f,21f); horizontalLineTo(15f)
                        moveTo(4f,21f); verticalLineTo(5f); quadTo(4f,3f,6f,3f)
                        horizontalLineTo(11f); quadTo(13f,3f,13f,5f); verticalLineTo(21f)
                        moveTo(4f,10f); horizontalLineTo(13f)
                        moveTo(13f,13f); horizontalLineTo(15f); quadTo(17f,13f,17f,15f)
                        verticalLineTo(17f); curveTo(17f,20f,21f,20f,21f,17f)
                        verticalLineTo(8f); lineTo(17f,4f)
                        moveTo(18f,5f); verticalLineTo(9f); lineTo(21f,10f)
                    }
                    VehicleMetric.CHARGE -> {
                        moveTo(10f,2f); horizontalLineTo(14f)
                        moveTo(8f,5f); horizontalLineTo(16f); quadTo(18f,5f,18f,7f)
                        verticalLineTo(20f); quadTo(18f,22f,16f,22f)
                        horizontalLineTo(8f); quadTo(6f,22f,6f,20f)
                        verticalLineTo(7f); quadTo(6f,5f,8f,5f)
                        moveTo(13f,9f); lineTo(10f,14f); horizontalLineTo(14f); lineTo(11f,18f)
                    }
                    VehicleMetric.COOLANT -> {
                        moveTo(9f,14f); verticalLineTo(5f); curveTo(9f,1f,14f,1f,14f,5f); verticalLineTo(14f)
                        moveTo(14f,6f); horizontalLineTo(18f); moveTo(14f,10f); horizontalLineTo(17f)
                        for (y in listOf(16f,20f)) {
                            moveTo(2f,y); quadTo(4.5f,y-2.5f,7f,y); quadTo(9.5f,y+2.5f,12f,y)
                            quadTo(14.5f,y-2.5f,17f,y); quadTo(19.5f,y+2.5f,22f,y)
                        }
                    }
                    VehicleMetric.RPM -> {
                        moveTo(3f,18f); curveTo(-1f,10f,5f,4f,12f,4f)
                        curveTo(19f,4f,25f,10f,21f,18f)
                        moveTo(12f,15f); lineTo(17f,9f)
                        moveTo(9f,19f); horizontalLineTo(15f)
                        moveTo(6f,11f); lineTo(7f,12f)
                        moveTo(11f,8f); lineTo(11f,9f)
                    }
                    VehicleMetric.VOLTAGE -> {
                        moveTo(4f,7f); horizontalLineTo(20f); quadTo(22f,7f,22f,9f)
                        verticalLineTo(18f); quadTo(22f,20f,20f,20f)
                        horizontalLineTo(4f); quadTo(2f,20f,2f,18f)
                        verticalLineTo(9f); quadTo(2f,7f,4f,7f)
                        moveTo(6f,4f); horizontalLineTo(9f); moveTo(15f,4f); horizontalLineTo(18f)
                        moveTo(5f,13.5f); horizontalLineTo(9f); moveTo(14f,13.5f); horizontalLineTo(18f)
                        moveTo(16f,11.5f); verticalLineTo(15.5f)
                    }
                }
            }
        }.build()
    }
}

private fun VehicleMetric.ink(dark: Boolean) = when (this) {
    VehicleMetric.FUEL, VehicleMetric.RPM -> if (dark) Color(0xFF87C8FF) else Color(0xFF125F9D)
    VehicleMetric.CHARGE -> if (dark) Color(0xFFFFD18B) else Color(0xFF8B5109)
    VehicleMetric.COOLANT -> if (dark) Color(0xFF75DDD8) else Color(0xFF006C74)
    VehicleMetric.VOLTAGE -> if (dark) Color(0xFFC1AFFF) else Color(0xFF6544A9)
}

@Composable
internal fun VehicleGlyph(metric: VehicleMetric, skin: IslandPalette, size: Int) {
    Icon(symbols.getValue(metric), contentDescription = metric.label,
        tint = metric.ink(skin.dark), modifier = Modifier.size(size.dp))
}

/** 仅在手动展开的概览页中出现，整行可点。 */
@Composable
internal fun VehicleStrip(skin: IslandPalette, values: List<VehicleReading>, onOpen: () -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(40.dp).padding(vertical = 2.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(skin.readableAccent.copy(alpha = .09f))
            .clickNoRipple { onOpen() }.padding(horizontal = 8.dp)
    ) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val compact = maxWidth.value < 360 * scale
        val room = ((maxWidth.value - 18) / (32 + (if (compact) 48 else 59) * scale)).toInt()
        val count = minOf(values.size, room.coerceAtLeast(1))
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            repeat(count) { index ->
                if (index > 0) Spacer(Modifier.width(1.dp).height(16.dp).background(skin.text.copy(alpha = .14f)))
                val item = values[index]
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    VehicleGlyph(item.metric, skin, if (compact) 18 else 21)
                    Spacer(Modifier.width(if (compact) 5.dp else 8.dp))
                    Text(item.value, color = skin.text, fontWeight = FontWeight.SemiBold,
                        fontSize = if (compact) 13.sp else 15.sp, maxLines = 1)
                }
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = "打开车况桥", tint = skin.text2,
                modifier = Modifier.size(18.dp))
        }
    }
}
