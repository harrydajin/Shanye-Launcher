package com.example.carlauncher.ui

import com.example.carlauncher.net.CommunityReleases
import org.junit.Assert.*
import org.junit.Test

class ChangeLogTest {
    @Test fun currentThenOlderVersionsSortedNumerically() {
        val names = listOf("0.7.9", "0.7.10", "0.7.9", "0.7.54", "0.7.55", "0.8.0", "bad")
            .map { "release-v$it.md" }
        assertEquals(listOf("0.7.54", "0.7.10", "0.7.9"), ChangeLog.versions(names, "0.7.54"))
    }
    @Test fun rendersPublicReleaseNotesWithoutMarkupOrFooter() {
        val notes = "## 山野桌面 0.7.54\n### 日常使用\n- **语音选点**　请[设置](https://example.com/)\n[下载安装](https://example.com/)"
        assertEquals(listOf(ChangeLog.Line("日常使用", heading = true),
            ChangeLog.Line("请设置", "语音选点")), ChangeLog.lines(notes))
        assertEquals("请检查设置", ChangeLog.lines("请检查设置").single().text)
    }
    @Test fun notesAreBoundedAndReleaseHostCannotBeOverridden() {
        assertEquals(80, ChangeLog.lines("abc\n".repeat(90)).size)
        assertEquals(600, ChangeLog.lines("a".repeat(1000)).single().text.length)
        assertTrue(CommunityReleases.notesUrl("0.7.54").endsWith("/releases/tags/v0.7.54"))
        for (v in listOf("0.7.1?a", "../other", "1/2/3", "https://example.com/")) {
            assertTrue(runCatching { CommunityReleases.notesUrl(v) }.isFailure)
        }
        assertTrue(SettingsIndex.find("更新日志").any { it.sub == 2 })
    }
}
