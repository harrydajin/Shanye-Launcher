package com.example.carlauncher.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginProtocolTest {

    @Test
    fun keyRoundTrips() {
        val key = PluginProtocol.keyOf("com.shanoye.voice", "status")
        assertEquals("plugin:com.shanoye.voice/status", key)
        assertTrue(PluginProtocol.isPluginKey(key))
        assertEquals("com.shanoye.voice" to "status", PluginProtocol.parseKey(key))
    }

    @Test
    fun parseKey_rejectsMalformed() {
        assertNull(PluginProtocol.parseKey("nav"))
        assertNull(PluginProtocol.parseKey("plugin:"))
        assertNull(PluginProtocol.parseKey("plugin:/status"))
        assertNull(PluginProtocol.parseKey("plugin:com.foo/"))
        assertNull(PluginProtocol.parseKey("plugin:com.foo/a/b"))
    }

    @Test
    fun nonPluginKey_isRejected() {
        assertFalse(PluginProtocol.isPluginKey("music"))
        assertFalse(PluginProtocol.isPluginKey("pluginx:com.foo/bar"))
    }
}