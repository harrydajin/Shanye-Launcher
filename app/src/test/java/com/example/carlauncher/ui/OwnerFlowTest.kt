package com.example.carlauncher.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class OwnerFlowTest {
    @Test fun ownerSearchIsSpecific() {
        for ((query,target) in mapOf("顶栏透明度" to "顶栏不透明度", "底栏透明度" to "底栏不透明度",
            "图标大小" to "应用图标", "麦克风" to "语音麦克风", "天气" to "天气联网",
            "语音唤醒" to "语音唤醒", "离线模型" to "离线语音模型", "更新提醒" to "新版本提醒",
            "反馈" to "问题反馈", "版本下载" to "版本下载", "自启动" to "开机自动启动",
            "悬浮窗" to "山野桌面悬浮窗", "官网" to "山野官网"))
            assertEquals(query, target, SettingsIndex.find(query).first().name)
    }

    @Test fun realNotesAppearUnderEachTool() {
        val notes = File("../docs/release-v0.7.56.md").readText()
        assertTrue(ChangeLog.forTool(notes, "语音").any { "Vosk" in it.text })
        assertTrue(ChangeLog.forTool(notes, "壁纸").any { "水纹" in it.text })
        assertTrue(ChangeLog.forTool(notes, "车况").isEmpty())
        assertEquals("灵动岛", ChangeLog.forTool("- **灵动岛**　显示语音结果","灵动岛").single().title)
        assertTrue(ChangeLog.forTool("- **灵动岛**　显示语音结果","语音").isEmpty())
    }

    @Test fun publicFeedbackUsesOnlyKnownFields() {
        val report = PublicReport.render(29,1280,720,"private-abi",mapOf(
            "app" to "0.7.57", "voice" to "1.0.7\nprivate data", "unknown" to "private name"))
        assertTrue("0.7.57" in report && "1280×720" in report)
        assertFalse("private" in report)
    }
}
