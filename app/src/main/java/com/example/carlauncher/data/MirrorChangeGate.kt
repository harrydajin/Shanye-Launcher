package com.example.carlauncher.data

import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * 仅用于低分辨率磨砂镜像。对比最后实际发布的帧，慢慢变化也会累积到阈值。
 * 单个读取协程独占，最多延后 400ms。场景原图和输入帧率不受此过滤影响。
 */
internal class MirrorChangeGate(private val width: Int, private val height: Int) {
    private val offsets = IntArray(24 * 14) { i ->
        val x = (i % 24 * 2 + 1) * width / 48
        val y = (i / 24 * 2 + 1) * height / 28
        (y * width + x) * 4
    }
    private var last = IntArray(offsets.size)
    private var next = IntArray(offsets.size)
    private var published = -1L

    fun needsCopy(buf: ByteBuffer, start: Int, now: Long, force: Boolean): Boolean {
        var sum = 0
        var large = 0
        for (i in offsets.indices) {
            val a = buf.getInt(start + offsets[i])
            next[i] = a
            val b = last[i]
            if (a == b) continue
            // 不假定共享缓冲区的字节序，固定不透明的 alpha 通道差值为零。
            val d = abs((a ushr 24) - (b ushr 24)) +
                abs(((a ushr 16) and 255) - ((b ushr 16) and 255)) +
                abs(((a ushr 8) and 255) - ((b ushr 8) and 255)) +
                abs((a and 255) - (b and 255))
            sum += d
            if (d >= 60) large++
        }
        return force || published < 0L || now - published !in 0L..399L ||
            sum >= offsets.size * 8 || large >= 6
    }

    /** 复制成功且三缓冲帧头复核通过后才提交。 */
    fun commit(now: Long) {
        val tmp = last
        last = next
        next = tmp
        published = now
    }
}
