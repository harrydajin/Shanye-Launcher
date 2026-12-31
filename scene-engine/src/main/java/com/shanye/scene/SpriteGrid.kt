package com.shanye.scene

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Uniform TEXS0003 sheets. Only accept a single texture, equal durations and row-major cells. */
internal data class SpriteGrid(val columns: Int, val count: Int, val u: Float, val v: Float,
                               val fps: Float, val aspect: Float) {
    companion object {
        val SINGLE = SpriteGrid(1,1,1f,1f,0f,1f)
        private val dimensions = Regex("""(?:^|[_ -])(\d{1,4})x(\d{1,4})[_x](\d{1,3})$""")

        // Some mobile exports retain the animation flag but drop the frame table.
        // Infer only a uniquely fitting, uniform sheet from its declared dimensions
        // or a known layout. Never guess a grid for an arbitrary image.
        fun resolve(path: String, bytes: ByteArray, width: Int, height: Int): SpriteGrid? {
            parse(bytes,width,height)?.let { return it }
            if (width !in 1..8192 || height !in 1..8192) return null
            val name = path.substringAfterLast('/').lowercase().removeSuffix(".tex")
            val match = dimensions.find(name)
            val (w,h,n) = when {
                match != null -> Triple(match.groupValues[1].toInt(),match.groupValues[2].toInt(),
                    match.groupValues[3].toInt())
                name == "bird sprite sheet" -> Triple(200,205,24)
                name == "birdspritesheet1" -> Triple(129,129,16)
                else -> return null
            }
            if (w < 1 || h < 1 || n !in 2..128) return null
            var fit: SpriteGrid? = null
            for (cols in 1..n) {
                if (n%cols != 0) continue
                val rows = n/cols
                val actualW = width.toFloat()/cols
                val actualH = height.toFloat()/rows
                val ratio = (actualW/w)/(actualH/h)
                if (actualW < 2 || actualH < 2 || ratio !in .88f..1.12f) continue
                if (fit != null) return null
                fit = SpriteGrid(cols,n,1f/cols,1f/rows,if (n <= 8) 4f else n.toFloat().coerceAtMost(30f),
                    actualW/actualH)
            }
            return fit
        }

        fun parse(bytes: ByteArray, width: Int, height: Int): SpriteGrid? {
            if (width <= 0 || height <= 0) return null
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (size in 1..128) {
                val start = bytes.size - 21 - size*32
                if (start < 0) break
                if (b.getInt(start) != 0x53584554 || b.getInt(start+4) != 0x33303030 ||
                    b.get(start+8).toInt() != 0 || b.getInt(start+9) != size) continue
                val nominalW = b.getInt(start+13)
                val nominalH = b.getInt(start+17)
                if (nominalW !in 1..32768 || nominalH !in 1..32768) return null
                // Mobile exports sometimes keep the original cell header but write the frame
                // rectangles at reduced resolution, including half-pixel heights.
                val w = b.getFloat(start+37)
                val h = b.getFloat(start+49)
                val reduction = nominalW / w
                if (reduction != 1f && reduction != 2f && reduction != 4f && reduction != 8f) return null
                if (nominalH/reduction != h || w < 1f || h < 1f) return null
                // Derive the row length from the rectangles. A single-row atlas can carry
                // reduced coordinates even when its first mip still has the full dimensions.
                var row = size
                for (i in 1 until size) {
                    if (b.getFloat(start+33+i*32) != 0f) { row = i; break }
                }
                val rows = (size+row-1)/row
                val fullSize = reduction > 1f && width >= nominalW*row && height >= nominalH*rows
                val frameW = if (fullSize) nominalW.toFloat() else w
                val frameH = if (fullSize) nominalH.toFloat() else h
                val cols = (width/frameW).toInt()
                if (cols < row || (rows > 1 && cols != row) || rows*frameH > height) return null
                val interval = b.getFloat(start+25)
                if (interval !in (1f/120f)..10f) return null
                for (i in 0 until size) {
                    val p = start+21+i*32
                    if (b.getInt(p) != 0 || b.getFloat(p+4) != interval ||
                        b.getFloat(p+8) != (i%cols*w).toFloat() || b.getFloat(p+12) != (i/cols*h).toFloat() ||
                        b.getFloat(p+16) != w || b.getFloat(p+20) != 0f ||
                        b.getFloat(p+24) != 0f || b.getFloat(p+28) != h) return null
                }
                return SpriteGrid(cols,size,frameW/width,frameH/height,1f/interval,w/h)
            }
            return null
        }
    }
}
