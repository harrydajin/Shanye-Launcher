package com.example.carlauncher.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 桌面与灵动岛是两个独立 APK，协议对象和数组上限各有一份源码副本。
 * 这个测试直接读取灵动岛侧的 Kotlin 源文件，把常量逐项对齐，防止两边手工复制后漂移。
 */
class CrossApkProtocolContractTest {

    private fun islandFile(relative: String): File {
        val candidates = listOf(
            File("../island/src/main/java/com/shanoye/island/$relative"),
            File("island/src/main/java/com/shanoye/island/$relative")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("找不到灵动岛协议文件：$relative（cwd=${File(".").absolutePath}）")
    }

    private fun stringConst(text: String, name: String): String {
        val m = Regex("""const val $name\s*=\s*"([^"]*)"""").find(text)
            ?: error("缺少常量 $name")
        return m.groupValues[1]
    }

    private fun intConst(text: String, name: String): Int {
        val m = Regex("""const val $name\s*=\s*(\d+)""").find(text)
            ?: error("缺少常量 $name")
        return m.groupValues[1].toInt()
    }

    @Test
    fun wireProtocol_constantsAndCapabilitiesMatch() {
        val text = islandFile("IslandWireProtocol.kt").readText()
        assertEquals(IslandWireProtocol.VERSION, intConst(text, "VERSION"))
        assertEquals(IslandWireProtocol.MIN_SUPPORTED_VERSION, intConst(text, "MIN_SUPPORTED_VERSION"))
        assertEquals(IslandWireProtocol.LEGACY_VERSION, intConst(text, "LEGACY_VERSION"))

        assertEquals(IslandWireProtocol.EXTRA_PROTOCOL_VERSION, stringConst(text, "EXTRA_PROTOCOL_VERSION"))
        assertEquals(IslandWireProtocol.EXTRA_SESSION, stringConst(text, "EXTRA_SESSION"))
        assertEquals(IslandWireProtocol.EXTRA_MSG_SEQ, stringConst(text, "EXTRA_MSG_SEQ"))
        assertEquals(IslandWireProtocol.EXTRA_HOST_ID, stringConst(text, "EXTRA_HOST_ID"))
        assertEquals(IslandWireProtocol.EXTRA_CAPS, stringConst(text, "EXTRA_CAPS"))
        assertEquals(IslandWireProtocol.EXTRA_EXPANDED, stringConst(text, "EXTRA_EXPANDED"))
        assertEquals(IslandWireProtocol.JSON_PROTOCOL_VERSION, stringConst(text, "JSON_PROTOCOL_VERSION"))
        assertEquals(IslandWireProtocol.JSON_SESSION, stringConst(text, "JSON_SESSION"))
        assertEquals(IslandWireProtocol.JSON_MSG_SEQ, stringConst(text, "JSON_MSG_SEQ"))
        assertEquals(IslandWireProtocol.ACTION_HOST_HELLO, stringConst(text, "ACTION_HOST_HELLO"))

        // 能力列表：按名称逐个取灵动岛源码里的字符串值，与宿主 CAPABILITIES 完全一致
        val block = Regex("""val CAPABILITIES: Set<String> = linkedSetOf\(([\s\S]*?)\)""")
            .find(text)?.groupValues?.get(1) ?: error("缺少 CAPABILITIES 定义")
        val islandCaps = Regex("""\bCAP_[A-Z_]+""").findAll(block)
            .map { stringConst(text, it.value) }.toSet()
        assertEquals(IslandWireProtocol.CAPABILITIES, islandCaps)

        // HostBridge 侧接收的动作名也要和宿主发送端一致
        val hostBridge = islandFile("HostBridge.kt").readText()
        assertEquals(IslandWireProtocol.ACTION_HOST_HELLO, stringConst(hostBridge, "ACTION_HOST_HELLO"))
        assertEquals(IslandBridge.ACTION_HELLO, stringConst(hostBridge, "ACTION_HELLO"))
        assertEquals(IslandBridge.ACTION_CMD, stringConst(hostBridge, "ACTION_CMD"))
    }

    @Test
    fun stateLimits_matchIslandReceiverLimits() {
        val limits = islandFile("IslandWireLimits.kt").readText()
        assertEquals(IslandStateLimits.MAX_PLUGIN_PACKS, intConst(limits, "MAX_PLUGIN_PACKS"))
        assertEquals(IslandStateLimits.MAX_CARDS_PER_PACK, intConst(limits, "MAX_CARDS_PER_PACK"))
        assertEquals(IslandStateLimits.MAX_BUTTONS_PER_CARD, intConst(limits, "MAX_BUTTONS_PER_CARD"))
        assertEquals(IslandStateLimits.MAX_PINNED_PER_PACK, intConst(limits, "MAX_PINNED_PER_PACK"))
        assertEquals(IslandStateLimits.MAX_SOURCES, intConst(limits, "MAX_SOURCES"))
        assertEquals(IslandStateLimits.MAX_LYRIC_WINDOW, intConst(limits, "MAX_LYRIC_WINDOW"))
        assertTrue(IslandStateLimits.MAX_PLUGIN_PACKS > 0 && IslandStateLimits.MAX_SOURCES > 0)
    }
}