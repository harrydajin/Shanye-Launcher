package com.example.carlauncher.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeControllerPolicyTest {

    @Test
    fun skipAutoRestore_onlyWhenAnotherHomeIsPinned() {
        // 没固定过：允许开机自愈把桌面设回本应用
        assertFalse(HomeController.shouldSkipAutoRestore("", "com.example.carlauncher"))
        // 固定的就是本应用：允许（或视为已固定本应用）
        assertFalse(HomeController.shouldSkipAutoRestore("com.example.carlauncher", "com.example.carlauncher"))
        // 固定了原厂/其他桌面：开机不再抢回
        assertTrue(HomeController.shouldSkipAutoRestore("com.android.launcher3", "com.example.carlauncher"))
    }
}