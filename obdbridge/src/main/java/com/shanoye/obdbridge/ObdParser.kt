package com.shanoye.obdbridge

/**
 * ELM327 文本响应解析（纯 Kotlin，无 Android 依赖，便于 JVM 单测）。
 * 支持常见单帧 CAN/ISO 响应，例如：
 *   7E8 04 41 0C 1A F8
 *   41 0C 1A F8
 * 多 ECU 响应会取第一条匹配到 41+PID 的数据；NO DATA / 否定响应返回 null。
 */
object ObdParser {

    /** 0100/0120/0140 位图。多个 ECU 的能力取并集，无有效响应时保持未知。 */
    fun supported(raw: String, base: Int): Set<Int>? {
        val bits = mutableSetOf<Int>()
        var found = false
        for (line in raw.lines()) {
            val bytes = parsePid(line, "%02X".format(base), 4) ?: continue
            found = true
            for (i in 0 until 32) {
                if (bytes[i / 8] and (128 shr (i % 8)) != 0) bits += base + i + 1
            }
        }
        return if (found) bits else null
    }


    /** 0101 A7 为故障灯，A6..0 为已确认的排放相关故障码数。
     * 多模块只取每个模块所报数量的最大值，不能把可能重复的故障相加。 */
    fun monitor(raw: String): Int? {
        val values = raw.lineSequence().mapNotNull { parsePid(it, "01", 4)?.first() }.toList()
        val count = values.maxOfOrNull { it and 127 } ?: return null
        return count or (if (values.any { it and 128 != 0 }) 128 else 0)
    }

    /** 只保留纯十六进制行，过滤 SEARCHING... / BUS INIT / 提示符等文本 */
    fun cleanHex(raw: String): String {
        return raw.replace(">", "").replace(":", "").lines()
            .map { it.replace(" ", "").replace("\t", "").trim().uppercase() }
            .filter { line -> line.length >= 4 && line.all { it in '0'..'9' || it in 'A'..'F' } }
            .joinToString("")
    }

    /** 每个 ECU 单独匹配，禁止残缺的上一行借用下一行的数据。 */
    fun parsePid(raw: String, pid: String, dataBytes: Int): IntArray? {
        if (pid.length != 2 || dataBytes !in 1..4) return null
        val prefix = "41" + pid.uppercase()
        for (line in raw.lineSequence()) {
            val text = line.trim().uppercase().removePrefix("SEARCHING...").removePrefix("BUS INIT: OK")
            val s = cleanHex(text)
            if (s.isEmpty()) continue
            // 不在任意载荷中搜索 41xx。兼容裸数据、单帧长度、11/29 位 CAN 和 ISO 三字节头。
            for (offset in offsets) {
                if (!s.startsWith(prefix, offset) || s.length < offset + 4 + 2 * dataBytes) continue
                if (offset == 2 || offset == 5 || offset == 10) {
                    val length = s.substring(offset - 2, offset).toInt(16)
                    if (length !in (dataBytes + 2)..7) continue
                }
                if ((offset == 3 || offset == 5) && s.substring(0, 3).toInt(16) > 0x7FF) continue
                if ((offset == 8 || offset == 10) && !s.startsWith("18")) continue
                if (offset == 6 && !(s.startsWith("48") || s.startsWith("68") ||
                        s.startsWith("8") || s.startsWith("C"))) continue
                val start = offset + 4
                return IntArray(dataBytes) { j ->
                    s.substring(start + 2 * j, start + 2 * j + 2).toInt(16)
                }
            }
        }
        return null
    }

    private val offsets = intArrayOf(0, 2, 5, 10, 6, 3, 8)
    private val voltageLine = Regex("""(?i)^([0-9]{1,2}(?:[.,][0-9]{1,3})?)\s*V$""")

    fun adapterVoltage(raw: String): Float? = raw.lineSequence().mapNotNull {
        voltageLine.matchEntire(it.trim().trimEnd('>').trim())?.groupValues?.get(1)
            ?.replace(',', '.')?.toFloatOrNull()?.takeIf { v -> v in 6f..36f }
    }.firstOrNull()

    fun percent(raw: String, pid: String): Float? = parsePid(raw, pid, 1)?.let { it[0] * 100f / 255f }

    fun intake(raw: String): Int? = parsePid(raw, "0F", 1)?.get(0)?.minus(40)

    /** PID 0C：发动机转速 = (A*256+B)/4 r/min */
    fun rpm(raw: String): Int? {
        val b = parsePid(raw, "0C", 2) ?: return null
        return (b[0] * 256 + b[1]) / 4
    }

    /** PID 05：冷却液温度 = A-40 ℃ */
    fun coolant(raw: String): Int? {
        val b = parsePid(raw, "05", 1) ?: return null
        return b[0] - 40
    }

    /** PID 42：控制模块电压 = (A*256+B)/1000 V */
    fun voltage(raw: String): Float? {
        val b = parsePid(raw, "42", 2) ?: return null
        return (b[0] * 256 + b[1]) / 1000f
    }

    /** PID 0D：车速 = A km/h */
    fun speed(raw: String): Float? {
        val b = parsePid(raw, "0D", 1) ?: return null
        return b[0].toFloat()
    }

    /** PID 2F：油箱液位 = A*100/255 % */
    fun fuel(raw: String): Float? {
        val b = parsePid(raw, "2F", 1) ?: return null
        return b[0] * 100f / 255f
    }
}