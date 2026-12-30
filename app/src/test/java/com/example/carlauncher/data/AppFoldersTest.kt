package com.example.carlauncher.data

import org.junit.Assert.*
import org.junit.Test

class AppFoldersTest {
    private fun detect(pkg: String, name: String = pkg, category: Int = -1) =
        AppFolder.detect(AppInfo(name, pkg, null, category))

    @Test fun vehicleSpecificPackagesOverrideAndroidCategories() {
        assertEquals(AppFolder.CAR, detect("com.ovz.carscanner", "Car Scanner", 1))
        assertEquals(AppFolder.CAR, detect("com.syu.camera360"))
        assertEquals(AppFolder.AUDIO, detect("cn.kuwo.kwmusiccar"))
        assertEquals(AppFolder.MAP, detect("com.baidu.naviauto"))
        assertEquals(AppFolder.LINK, detect("com.syu.bt"))
        assertEquals(AppFolder.THEME, detect("com.shanoye.island"))
    }

    @Test fun platformAndOemLaunchersUseTheSameRulesOnOlderDevices() {
        assertEquals(AppFolder.AUDIO, detect("com.google.android.apps.youtube.music", "YT Music", 2))
        assertEquals(AppFolder.MEDIA, detect("com.google.android.youtube"))
        assertEquals(AppFolder.LINK, detect("com.android.dialer", "Phone"))
        assertEquals(AppFolder.MEDIA, detect("com.android.camera2", "Camera"))
        assertEquals(AppFolder.TOOLS, detect("com.google.android.deskclock", "Clock"))
    }

    @Test fun handlesNewPackagesWithoutFurtherQueries() {
        assertEquals(AppFolder.MAP, detect("com.vendor.a", "地图"))
        assertEquals(AppFolder.MEDIA, detect("com.vendor.b", category = 2))
        assertEquals(AppFolder.OTHER, detect("com.vendor.c"))
    }

    @Test fun restoresOverridesIgnoringObsoleteValues() {
        val result = AppFolder.decode(setOf("a:map", "b:audio", "c:noSuchFolder", ":tools", "bad"))
        assertEquals(mapOf("a" to AppFolder.MAP, "b" to AppFolder.AUDIO), result)
    }

    @Test fun expandedSectionsKeepEveryAppInItsOriginalPinnedOrder() {
        val visible = listOf(
            AppInfo("置顶电台", "com.syu.radio", null),
            AppInfo("地图", "com.autonavi.amapauto", null),
            AppInfo("音乐", "com.syu.music", null),
            AppInfo("手动指定", "custom", null)
        )
        val sections = AppGroupLayout().assign("custom", AppFolder.AUDIO.id).sections(visible)
        assertEquals(listOf("map", "audio"), sections.map { it.folder.id })
        assertEquals(listOf("com.syu.radio", "com.syu.music", "custom"),
            sections[1].apps.map { it.packageName })
        assertEquals(visible.size, sections.sumOf { it.apps.size })
        assertTrue(AppGroupLayout().sections(emptyList()).isEmpty())
    }

    @Test fun largeSectionsWrapWithoutDiscardingIconsAndSmallOnesShareARow() {
        val apps = List(17) { AppInfo("音乐$it", "music.$it", null) }
        val section = AppGroupLayout().sections(apps).single()
        assertEquals(6, section.span(6))
        assertEquals(listOf(6, 6, 5), section.apps.chunked(section.span(6)).map { it.size })
        assertEquals(apps, section.apps)
        assertEquals(1, section.span(1))
        val small = section.copy(apps = apps.take(3))
        assertEquals(3, small.span(12))
        assertEquals(2, small.copy(apps = apps.take(1)).span(12))
    }
}
