package com.example.carlauncher.net

import com.example.carlauncher.net.ToolInstaller.Info
import com.example.carlauncher.net.ToolInstaller.VersionStatus
import org.junit.Assert.*
import org.junit.Test

class ToolVersionStatusTest {
    private val cloud = Info(versionCode = 77, versionName = "1.0.76", source = "https://example.org/tools", epoch = 0)
    private val public = Info(versionName = "0.2.90", url = CommunityReleases.CNB_PAGE + "/download/test.apk", epoch = 0)

    @Test fun olderCloudIsNotAnOffer() {
        assertEquals(VersionStatus.LOCAL_NEWER, cloud.versionStatus(79, "1.0.78"))
        assertFalse(cloud.isNewer(79, "1.0.78"))
        assertEquals("已安装 1.0.78，本机版本较新", cloud.versionMessage(79, "1.0.78"))
        assertEquals("云端 1.0.76 · 早于本机版本", cloud.noteTitle(79, "1.0.78"))
    }

    @Test fun cloudFollowsAndroidBuildNumberEvenOnRebuild() {
        assertEquals(VersionStatus.UPDATE, cloud.versionStatus(76, "1.0.76"))
        assertEquals(VersionStatus.CURRENT, cloud.versionStatus(77, "1.0.76"))
        assertFalse(cloud.isNewer(77, "1.0.76"))
        assertEquals(VersionStatus.LOCAL_NEWER, cloud.versionStatus(78, "1.0.76"))
        assertEquals(VersionStatus.UNKNOWN, cloud.copy(versionCode = 0).versionStatus(77, "1.0.76"))
    }

    @Test fun publicComparisonIsNumericAndReevaluatedAfterInstall() {
        assertEquals(VersionStatus.NOT_INSTALLED, public.versionStatus(0, ""))
        assertTrue(public.isNewer(0, ""))
        assertEquals("可安装 0.2.90", public.noteTitle(0, ""))
        assertEquals(VersionStatus.UPDATE, public.versionStatus(9, "0.2.9"))
        assertEquals("可更新到 0.2.90", public.noteTitle(89, "0.2.89"))
        assertEquals(VersionStatus.CURRENT, public.versionStatus(90, "0.2.90"))
        assertEquals(VersionStatus.LOCAL_NEWER, public.versionStatus(100, "0.2.100"))
        assertEquals("CNB 0.2.90 · 早于本机版本", public.noteTitle(100, "0.2.100"))
        assertEquals(VersionStatus.UNKNOWN, public.versionStatus(91, "0.2.91-test"))
        assertFalse(public.isNewer(91, ""))
    }
}
