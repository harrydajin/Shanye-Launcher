package com.example.carlauncher.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusBackgroundTest {
    @Test fun manualSliderIsAbsoluteAcrossLightAndDarkThemes() {
        for (night in listOf(0f,.35f,.65f,1f)) {
            for (i in 0..100) {
                val requested = i / 100f
                assertEquals(requested,statusBackgroundAlpha(requested,.25f,.55f,night),0f)
            }
        }
    }

    @Test fun onlyAutomaticChromeUsesTheThemeBoost() {
        assertEquals(.8f,statusBackgroundAlpha(-1f,.25f,.55f,0f),.0001f)
        assertEquals(.25f,statusBackgroundAlpha(-1f,.25f,.55f,1f),.0001f)
        assertEquals(0f,statusBackgroundAlpha(-1f,0f,.55f,0f),0f)
    }
}
