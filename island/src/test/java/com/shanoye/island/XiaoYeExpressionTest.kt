package com.shanoye.island

import org.junit.Assert.*
import org.junit.Test

class XiaoYeExpressionTest {
    @Test fun tapVisitsEachPoseOnce() {
        var id = XiaoYe.IDLE
        val poses = mutableSetOf<Expression>()
        repeat(10) {
            assertTrue(poses.add(XiaoYe.shape(id)))
            id = XiaoYe.next(id)
        }
        assertEquals(XiaoYe.IDLE, id)
        assertEquals(XiaoYe.shape(id), XiaoYe.shape(-1))
    }

    @Test fun voiceLeavesIdleToTheCurrentActivity() {
        assertNull(XiaoYe.voiceMood("idle"))
        assertEquals(XiaoYe.THINKING, XiaoYe.voiceMood("processing"))
        assertEquals(XiaoYe.THINKING, XiaoYe.voiceMood("preparing"))
        assertEquals(XiaoYe.LISTENING, XiaoYe.voiceMood("listening"))
        assertEquals(XiaoYe.TALKING, XiaoYe.voiceMood("speaking"))
        assertEquals(XiaoYe.HAPPY, XiaoYe.voiceMood("done"))
    }

    @Test fun switchingTargetsKeepsTheCurrentContour() {
        val start = XiaoYe.shape(XiaoYe.IDLE)
        val happy = XiaoYe.shape(XiaoYe.HAPPY)
        val middle = start.blend(happy, 0.5f)
        assertEquals(0.5f, middle.left.open, 0.001f)
        assertEquals(middle, middle.blend(XiaoYe.shape(XiaoYe.WINK), 0f))
        assertEquals(happy, start.blend(happy, 1f))
    }
}
