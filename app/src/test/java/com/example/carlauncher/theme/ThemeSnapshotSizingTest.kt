package com.example.carlauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeSnapshotSizingTest {

    @Test
    fun fit_keeps720pUnchangedAndCapsHighRes() {
        assertEquals(1280 to 720, ThemeSnapshotSizing.fit(1280, 720))
        assertEquals(720 to 1280, ThemeSnapshotSizing.fit(720, 1280))

        for ((w, h) in listOf(1920 to 1080, 2560 to 1440, 3840 to 2160, 7680 to 4320, 3440 to 1440)) {
            val (sw, sh) = ThemeSnapshotSizing.fit(w, h)
            assertTrue("$w x $h -> $sw x $sh side", maxOf(sw, sh) <= ThemeSnapshotSizing.MAX_SIDE)
            assertTrue("$w x $h -> $sw x $sh pixels", sw.toLong() * sh.toLong() <= ThemeSnapshotSizing.MAX_PIXELS)
            assertTrue(sw > 0 && sh > 0)
            // 保持横竖屏方向
            assertEquals(w >= h, sw >= sh)
        }
    }

    @Test
    fun fit_degenerateSizeFallsBackTo1x1() {
        assertEquals(1 to 1, ThemeSnapshotSizing.fit(0, 720))
        assertEquals(1 to 1, ThemeSnapshotSizing.fit(720, -1))
    }
}