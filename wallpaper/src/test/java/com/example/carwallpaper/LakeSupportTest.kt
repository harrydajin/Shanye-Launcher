package com.example.carwallpaper

import org.junit.Assert.assertEquals
import org.junit.Test

class LakeSupportTest {
    @Test fun preferenceCannotExceedDeviceCapabilities() {
        assertEquals(LakeChoice.AUTO, LakeChoice.read(null))
        assertEquals(LakeChoice.AUTO, LakeChoice.read("other"))
        assertEquals(LakeChoice.STATIC, LakeChoice.read("STATIC"))
        for (choice in LakeChoice.values()) {
            assertEquals(LakeMode.STATIC, choice.resolve(LakeMode.STATIC))
        }
        assertEquals(LakeMode.COMPAT, LakeChoice.FULL.resolve(LakeMode.COMPAT))
        assertEquals(LakeMode.COMPAT, LakeChoice.COMPAT.resolve(LakeMode.FULL))
        assertEquals(LakeMode.STATIC, LakeChoice.STATIC.resolve(LakeMode.FULL))
        assertEquals(LakeMode.FULL, LakeChoice.FULL.resolve(LakeMode.FULL, true))
        assertEquals(LakeMode.COMPAT, LakeChoice.AUTO.resolve(LakeMode.FULL, true))
        assertEquals(LakeMode.FULL, LakeChoice.AUTO.resolve(LakeMode.FULL))
        assertEquals("3.1", LakeSupport.version(0x30001))
    }

    @Test fun autoRequiresThreeConsecutiveSlowWindows() {
        val speed = LakeSpeed()
        repeat(4) { org.junit.Assert.assertFalse(speed.sample(7f, false)) }
        for (fps in listOf(9f, 11f, 15f, 13f, 12f)) {
            org.junit.Assert.assertFalse(speed.sample(fps, true))
        }
        org.junit.Assert.assertTrue(speed.sample(9f, true))
        speed.reset()
        org.junit.Assert.assertFalse(speed.sample(8f, true))
    }
    @Test fun selectionDependsOnTheActualCapabilities() {
        assertEquals(LakeMode.FULL, LakeSupport.choose(0x30000, true, true, false))
        assertEquals(LakeMode.FULL, LakeSupport.choose(0, true, true, false))
        assertEquals(LakeMode.COMPAT, LakeSupport.choose(0x20000, true, true, false))
        assertEquals(LakeMode.STATIC, LakeSupport.choose(0x10001, true, true, false))
    }

    @Test fun missingPickerDoesNotDisableAnAlreadyActiveService() {
        assertEquals(LakeMode.COMPAT, LakeSupport.choose(0x20000, true, false, true))
        assertEquals(LakeMode.FULL, LakeSupport.choose(0x30002, true, false, true))
        assertEquals(LakeMode.STATIC, LakeSupport.choose(0x30002, true, false, false))
        assertEquals(LakeMode.STATIC, LakeSupport.choose(0x30002, false, true, false))
    }
}
