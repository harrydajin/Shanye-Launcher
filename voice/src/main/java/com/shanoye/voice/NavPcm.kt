package com.shanoye.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 仅接受发布工具生成的标准 PCM WAV。其它格式仍交给 MediaPlayer 解码。 */
internal object NavPcm {
    const val HEADER = 44
    const val MAX_BYTES = HEADER + 48000 * 4 * 6

    data class Clip(val rate: Int, val channels: Int, val frames: Int) {
        val size get() = frames * 2 * channels
        val durationMs get() = frames * 1000L / rate
    }

    fun parse(bytes: ByteArray): Clip? {
        if (bytes.size !in HEADER + 2..MAX_BYTES || bytes.size % 2 != 0) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val channels = buf.getShort(22).toInt()
        val rate = buf.getInt(24)
        if (channels !in 1..2 || rate !in 8000..48000) return null
        if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(bytes, 8, 8, Charsets.US_ASCII) != "WAVEfmt " ||
            String(bytes, 36, 4, Charsets.US_ASCII) != "data" ||
            buf.getInt(4) != bytes.size - 8 || buf.getInt(16) != 16 ||
            buf.getShort(20).toInt() != 1 || buf.getInt(28) != rate * channels * 2 ||
            buf.getShort(32).toInt() != channels * 2 || buf.getShort(34).toInt() != 16 ||
            buf.getInt(40) != bytes.size - HEADER
        ) return null
        val frames = (bytes.size - HEADER) / (2 * channels)
        val clip = Clip(rate, channels, frames)
        return clip.takeIf { it.size == bytes.size - HEADER && it.durationMs in 1..6000 }
    }
}
