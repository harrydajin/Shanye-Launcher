package com.shanye.scene

/** Short history in output pixels. Each effect projects the contacts into its own transformed UV space. */
internal class RippleTrail {
    private val positions = FloatArray(CAPACITY*3)
    private val times = LongArray(CAPACITY)
    private var head = -1
    private var count = 0
    val projected = FloatArray(CAPACITY*4)

    fun clear() {
        head = -1
        count = 0
        projected.fill(0f)
    }

    fun push(now: Long, x: Float, y: Float, force: Float) {
        if (!x.isFinite() || !y.isFinite() || !force.isFinite()) return
        // Coalesce nearby moves without dropping independent hits on other layers.
        val dx = if (head < 0) 0f else x-positions[head*3]
        val dy = if (head < 0) 0f else y-positions[head*3+1]
        if (head < 0 || now-times[head] >= 60L || dx*dx+dy*dy >= 64f*64f) {
            head = (head+1)%CAPACITY
            count = minOf(count+1,CAPACITY)
            times[head] = now
        }
        positions[3*head] = x
        positions[3*head+1] = y
        positions[3*head+2] = force.coerceIn(.15f,1.25f)
    }

    fun project(now: Long, u: Float, v: Float, dudx: Float, dudy: Float, dvdx: Float, dvdy: Float) {
        projected.fill(0f)
        for (i in 0 until count) {
            val index = (head+CAPACITY-i)%CAPACITY
            val age = (now-times[index])*.001f
            if (age !in 0f..1.4f) continue
            val x = positions[index*3]-positions[head*3]
            val y = positions[index*3+1]-positions[head*3+1]
            val tu = u + x*dudx + y*dudy
            val tv = v + x*dvdx + y*dvdy
            if (tu !in 0f..1f || tv !in 0f..1f) continue
            projected[i*4] = tu
            projected[i*4+1] = tv
            projected[i*4+2] = age
            projected[i*4+3] = positions[index*3+2]*(1f-age/1.4f)
        }
    }

    companion object { const val CAPACITY = 6 }
}
