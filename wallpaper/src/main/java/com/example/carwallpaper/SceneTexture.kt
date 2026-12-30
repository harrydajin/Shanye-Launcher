package com.example.carwallpaper

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The first mip of a mobile texture. Format 5 stays compressed on the GPU. */
internal data class SceneTexture(
    val format: Int, val width: Int, val height: Int,
    val contentWidth: Int, val contentHeight: Int, val data: ByteArray
) {
    companion object {
        fun decode(src: ByteArray): SceneTexture {
            val input = ByteBuffer.wrap(src).order(ByteOrder.LITTLE_ENDIAN)
            fun signature(key: String): Int {
                val name = ByteArray(9).also { input.get(it) }.toString(Charsets.US_ASCII)
                require(name.startsWith(key) && name.last() == '\u0000')
                return name.substring(4,8).toInt()
            }
            signature("TEXV")
            signature("TEXI")
            val format = input.int
            input.int
            input.int
            input.int
            val contentW = input.int
            val contentH = input.int
            input.int
            val version = signature("TEXB")
            require(version in 2..4 && input.int in 1..4096)
            if (version >= 3) require(input.int == -1)
            if (version >= 4) require(input.int == 0)
            require(input.int in 1..18)
            val w = input.int
            val h = input.int
            require(w in 1..8192 && h in 1..8192 && contentW in 1..32768 && contentH in 1..32768)
            val kind = input.int
            val raw = input.int
            val size = input.int
            val expected = when (format) {
                0 -> w * h * 4
                5 -> ((w + 3) / 4) * ((h + 3) / 4) * 16
                8 -> w * h * 2
                9 -> w * h
                else -> error("不支持此 TEX 纹理格式")
            }
            require(raw == expected && size in 1..input.remaining())
            if (format == 0 && raw > 16 * 1024 * 1024) {
                require(raw <= 67108864 && kind in 0..1)
                val step = if (maxOf(w,h) >= 3072) 4 else 2
                val small = reduced(src,input.position(),size,w,h,step,kind == 1)
                return SceneTexture(0,(w+step-1)/step,(h+step-1)/step,contentW,contentH,small)
            }
            require(raw in 1..33554432)
            val at = input.position()
            val bytes = when (kind) {
                0 -> { require(size == raw); src.copyOfRange(at, at + size) }
                1 -> expand(src, at, size, raw)
                else -> error("不支持此压缩方式")
            }
            return SceneTexture(format,w,h,contentW,contentH,bytes)
        }

        /** Keep only a 64 KiB match window for large RGBA sprites. Preserve thin, opaque details. */
        internal fun reduced(src: ByteArray, start: Int, size: Int, w: Int, h: Int, step: Int, compressed: Boolean): ByteArray {
            val stride = (w+step-1) / step
            val output = ByteArray(stride * ((h+step-1)/step) * 4)
            // First half is history, second half accumulates the next 16K pixels.
            val window = ByteArray(131072)
            var i = start
            val end = start + size
            val expected = w*h*4
            var written = 0
            var at = 65536
            fun next(): Int {
                require(i < end)
                return src[i++].toInt() and 255
            }
            fun count(base: Int): Int {
                var n = base
                if (base == 15) do {
                    val b = next()
                    n += b
                    require(n <= expected)
                } while (b == 255)
                return n
            }
            fun flush() {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val firstPixel = (written - (at - 65536)) / 4
                var x = firstPixel % w
                var row = firstPixel / w
                var line = row / step * stride
                for (p in 65536 until at step 4) {
                    val a = window[p+3].toInt() and 255
                    if (a != 0) {
                        val to = (line + x/step) * 4
                        if (a >= (output[to+3].toInt() and 255)) window.copyInto(output,to,p,p+4)
                    }
                    if (++x == w) {
                        x = 0
                        line = ++row / step * stride
                    }
                }
                if (at == window.size) window.copyInto(window,0,65536)
                at = 65536
            }
            while (i < end) {
                val tag = if (compressed) next() else 0
                var literal = if (compressed) count(tag ushr 4) else size
                require(literal <= end - i && literal <= expected - written)
                while (literal > 0) {
                    val n = minOf(literal,window.size-at)
                    src.copyInto(window,at,i,i+n)
                    i += n
                    written += n
                    literal -= n
                    at += n
                    if (at == window.size) flush()
                }
                if (i == end) break
                val distance = next() + next()*256
                require(distance in 1..written)
                var left = count(tag and 15) + 4
                require(left <= expected - written)
                while (left > 0) {
                    val n = minOf(left,window.size-at)
                    if (distance == 1) window.fill(window[at-1],at,at+n)
                    else {
                        var copied = minOf(distance,n)
                        window.copyInto(window,at,at-distance,at-distance+copied)
                        while (copied < n) {
                            val more = minOf(copied,n-copied)
                            window.copyInto(window,at+copied,at,at+more)
                            copied += more
                        }
                    }
                    at += n
                    written += n
                    left -= n
                    if (at == window.size) flush()
                }
            }
            require(written == expected)
            if (at > 65536) flush()
            return output
        }

        /** Bounded LZ4 block. Match runs may overlap the bytes being written. */
        internal fun expand(src: ByteArray, start: Int, size: Int, expected: Int): ByteArray {
            require(expected in 1..33554432 && start >= 0 && size in 1..(src.size - start))
            val end = start + size
            val dst = ByteArray(expected)
            var i = start
            var pos = 0
            fun next(): Int {
                require(i < end)
                return src[i++].toInt() and 255
            }
            fun length(base: Int): Int {
                var n = base
                if (base == 15) do {
                    val extra = next()
                    n += extra
                    require(n <= expected)
                } while (extra == 255)
                return n
            }
            while (i < end) {
                val tag = next()
                if (pos and 65535 == 0 && Thread.currentThread().isInterrupted) throw InterruptedException()
                val count = length(tag ushr 4)
                require(count <= end - i && count <= expected - pos)
                src.copyInto(dst,pos,i,i + count)
                pos += count
                i += count
                if (i == end) break
                val distance = next() + next() * 256
                require(distance in 1..pos)
                val run = length(tag and 15) + 4
                require(run <= expected - pos)
                if (distance == 1) {
                    dst.fill(dst[pos - 1],pos,pos + run)
                    pos += run
                } else if (distance >= run) {
                    dst.copyInto(dst,pos,pos - distance,pos - distance + run)
                    pos += run
                } else {
                    var copied = distance
                    dst.copyInto(dst,pos,pos-distance,pos)
                    while (copied < run) {
                        val more = minOf(copied,run-copied)
                        dst.copyInto(dst,pos+copied,pos,pos+more)
                        copied += more
                    }
                    pos += run
                }
            }
            require(pos == expected)
            return dst
        }
    }
}
