package com.shanoye.island

/** 眼睛的开度、弯曲和高低差在同一坐标系下过渡。负弯度是笑眼，正弯度是睡眼。 */
internal data class EyeStroke(
    val open: Float = 1f,
    val arch: Float = 0f,
    val lift: Float = 0f,
    val slant: Float = 0f
) {
    fun blend(other: EyeStroke, t: Float) = EyeStroke(
        mix(open, other.open, t), mix(arch, other.arch, t),
        mix(lift, other.lift, t), mix(slant, other.slant, t)
    )
}

private fun mix(a: Float, b: Float, t: Float) = if (t == 1f) b else a + (b - a) * t

internal data class Expression(
    val left: EyeStroke = EyeStroke(),
    val right: EyeStroke = left,
    val smile: Float = 5f,
    val width: Float = 8f,
    val tilt: Float = 0f,
    val shift: Float = 0f,
    val blush: Float = 0.48f,
    val gap: Float = 23f,
    val mouthOpen: Float = 0f
) {
    fun blend(other: Expression, t: Float) = Expression(
        left.blend(other.left, t), right.blend(other.right, t),
        mix(smile, other.smile, t), mix(width, other.width, t),
        mix(tilt, other.tilt, t), mix(shift, other.shift, t),
        mix(blush, other.blush, t), mix(gap, other.gap, t),
        mix(mouthOpen, other.mouthOpen, t)
    )
}

internal object XiaoYe {
    const val IDLE = 0
    const val HAPPY = 1
    const val MUSIC = 2
    const val WINK = 3
    const val THINKING = 4
    const val SHY = 5
    const val DOUBT = 6
    const val TALKING = 7
    const val LISTENING = 8
    const val ASLEEP = 9

    private val shapes = listOf(
        Expression(),
        Expression(EyeStroke(0f, -1f), smile = 6.5f, width = 9f, blush = 0.9f, gap = 24f, mouthOpen = 2f),
        Expression(EyeStroke(0f, 0.50f), smile = 5.5f, width = 7f, tilt = -4f, blush = 0.65f),
        Expression(EyeStroke(0.94f), EyeStroke(0f, -0.86f), smile = 6f, tilt = -6f, blush = 0.87f),
        Expression(EyeStroke(0.50f, lift = 1f, slant = 9f), EyeStroke(0.88f, lift = 4f),
            smile = 1f, width = 5f, tilt = -5f, shift = 2f, blush = 0f),
        Expression(EyeStroke(0f, -0.60f, -2f, -12f), smile = 3.5f, width = 5f, tilt = 5f, blush = 1f, gap = 20f),
        Expression(EyeStroke(0.84f, lift = 4f), EyeStroke(0.18f, slant = 9f),
            smile = -3f, width = 5.5f, tilt = 5f, shift = -2f, blush = 0.12f),
        Expression(EyeStroke(0.90f), smile = 3.6f, width = 8f, mouthOpen = 5.6f),
        Expression(EyeStroke(1.12f), EyeStroke(1.17f, lift = 1f),
            smile = 3f, width = 5f, tilt = -7f, gap = 21f, blush = 0.32f),
        Expression(EyeStroke(0f, 0.74f, -3f), smile = 1f, width = 3f, tilt = 6f,
            gap = 21f, mouthOpen = 3.8f, blush = 0.28f)
    )

    fun shape(id: Int) = shapes.getOrElse(id) { shapes[IDLE] }
    fun next(id: Int) = (id + 1) % shapes.size

    fun voiceMood(phase: String): Int? = when (phase) {
        "waking", "listening" -> LISTENING
        "processing", "preparing" -> THINKING
        "speaking" -> TALKING
        "done" -> HAPPY
        else -> null
    }
}
