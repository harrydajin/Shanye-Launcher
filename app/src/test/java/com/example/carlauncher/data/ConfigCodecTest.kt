package com.example.carlauncher.data

import com.example.carlauncher.ui.home.FreeLayouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigCodecTest {

    @Test
    fun valueCodec_roundTripsSupportedTypes() {
        assertEquals("hello", ConfigCodec.decodeValue(ConfigCodec.encodeValue("hello")!!))
        assertEquals(42, ConfigCodec.decodeValue(ConfigCodec.encodeValue(42)!!))
        assertEquals(1234567890123L, ConfigCodec.decodeValue(ConfigCodec.encodeValue(1234567890123L)!!))
        assertEquals(1.5f, ConfigCodec.decodeValue(ConfigCodec.encodeValue(1.5f)!!))
        assertEquals(true, ConfigCodec.decodeValue(ConfigCodec.encodeValue(true)!!))
        assertEquals(setOf("a", "b"), ConfigCodec.decodeValue(ConfigCodec.encodeValue(setOf("a", "b"))!!))
        assertNull(ConfigCodec.encodeValue(null))
        assertNull(ConfigCodec.decodeValue("x:unknown"))
    }

    @Test
    fun export_hasSchemaHeaderAndDecodes() {
        val entries = mapOf("home_free_layout" to "s:v2;pane|0,0,1,1", "theme:mode" to "s:AUTO")
        val text = ConfigCodec.encodeExport(entries, ConfigCodec.CURRENT_SCHEMA, "test")
        assertTrue(text.contains("# schema=2"))
        val dec = ConfigCodec.decodeExport(text)
        assertTrue(dec is ConfigCodec.DecodeResult.Ok)
        dec as ConfigCodec.DecodeResult.Ok
        assertEquals(ConfigCodec.CURRENT_SCHEMA, dec.schema)
        assertEquals(entries, dec.entries)
        assertEquals("test", dec.reason)
    }

    @Test
    fun export_acceptsLegacyFileWithoutSchemaHeader() {
        val legacy = """
            # 山野桌面 配置备份
            # 一行一项：key=类型:值
            font_scale=i:2
            theme:theme=s:sky
        """.trimIndent()
        val dec = ConfigCodec.decodeExport(legacy)
        assertTrue(dec is ConfigCodec.DecodeResult.Ok)
        dec as ConfigCodec.DecodeResult.Ok
        assertEquals(0, dec.schema)
        assertEquals("i:2", dec.entries["font_scale"])
        assertEquals("s:sky", dec.entries["theme:theme"])
    }

    @Test
    fun export_rejectsFutureSchemaAndEmpty() {
        val future = ConfigCodec.decodeExport("# schema=99\nfont_scale=i:2")
        assertTrue(future is ConfigCodec.DecodeResult.TooNew)
        assertEquals(99, (future as ConfigCodec.DecodeResult.TooNew).schema)

        assertTrue(ConfigCodec.decodeExport("# schema=2\n# 只有注释") is ConfigCodec.DecodeResult.Empty)
        assertTrue(ConfigCodec.decodeExport("") is ConfigCodec.DecodeResult.Empty)
    }

    @Test
    fun fingerprint_isStableRegardlessOfOrder() {
        val a = ConfigCodec.fingerprint(linkedMapOf("a" to "s:1", "b" to "s:2"))
        val b = ConfigCodec.fingerprint(linkedMapOf("b" to "s:2", "a" to "s:1"))
        val c = ConfigCodec.fingerprint(linkedMapOf("b" to "s:2", "a" to "s:3"))
        assertEquals(a, b)
        assertTrue(a != c)
    }

    @Test
    fun migrations_rewriteLegacyLayoutsAndDropBrokenOnes() {
        val legacyLayout = "pane|0.0,0.0,0.5,1.0;nav|0.5,0.0,0.5,0.5"
        val entries = mapOf(
            "home_free_layout" to "s:$legacyLayout",
            "music_free_layout" to "s:v2;music|0,0,1,1",
            "apps_free_layout" to "s:not-a-layout",
            "font_scale" to "i:1",
            "theme:theme" to "s:sky",
        )
        val migrated = ConfigMigrations.migrateEntries(entries, schema = 0)
        assertEquals("s:" + FreeLayouts.format(FreeLayouts.parse(legacyLayout)!!), migrated["home_free_layout"])
        assertEquals(
            "s:" + FreeLayouts.format(FreeLayouts.parse("v2;music|0,0,1,1")!!),
            migrated["music_free_layout"]
        )
        // 损坏的版式丢掉，导入后回退默认
        assertEquals(null, migrated["apps_free_layout"])
        assertEquals("i:1", migrated["font_scale"])
        assertEquals("s:sky", migrated["theme:theme"])
        // 已经是当前 schema 时原样返回
        assertEquals(entries, ConfigMigrations.migrateEntries(entries, ConfigCodec.CURRENT_SCHEMA))
    }

    @Test
    fun layoutKeyRecognition() {
        assertTrue(ConfigMigrations.isLayoutKey("home_free_layout"))
        assertTrue(ConfigMigrations.isLayoutKey("home_free_layout_byd"))
        assertTrue(ConfigMigrations.isLayoutKey("music_free_layout"))
        assertTrue(ConfigMigrations.isLayoutKey("apps_free_layout"))
        assertTrue(!ConfigMigrations.isLayoutKey("dock_layout"))
    }
}