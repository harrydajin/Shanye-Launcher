package com.example.carlauncher.data

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MirrorChangeGateTest {
    private val w = 48
    private val h = 28
    private val base = w*h*4
    private val buf = ByteBuffer.allocate(base*2)
    private val gate = MirrorChangeGate(w,h)
    private fun paint(value: Int) {
        for (n in 0 until w*h) buf.putInt(base+n*4, value)
    }
    private fun draw(at: Long, force: Boolean = false) = gate.needsCopy(buf,base,at,force)

    @Test fun neverSuppressStartupForcedOrStaleFrames() {
        assertTrue(draw(10))
        gate.commit(10)
        assertFalse(draw(409))
        assertTrue(draw(409,true))
        assertTrue(draw(410))
        assertTrue(draw(9))
    }
    @Test fun comparesWithPublishedOnlyAndRetainsSmallChanges() {
        paint(0x000000FF)
        assertTrue(draw(0))
        gate.commit(0)
        paint(0x020202FF)
        assertFalse(draw(20))
        paint(0x030303FF)
        assertTrue(draw(60))
        assertTrue(draw(62))
        gate.commit(62)
        assertFalse(draw(71))
    }
    @Test fun localMotionAndBufferPosition() {
        buf.order(ByteOrder.LITTLE_ENDIAN).position(25)
        paint(0)
        assertTrue(draw(0))
        gate.commit(0)
        for (x in 1..11 step 2) buf.putInt(base+(w+x)*4,0x7F000000)
        assertTrue(draw(55))
        assertEquals(25,buf.position())
    }
}
