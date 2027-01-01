package com.example.carlauncher.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandBridgeLogicTest {
    @Test fun voiceAndAutomationKeepIndependentBoundedReplies() {
        val acks = IslandVerbAcks()
        acks.record(0L, true)
        acks.record(2L, false)
        acks.record(1L, true)
        acks.record(2L, true)
        assertTrue(acks.result(0L) == null)
        assertEquals(true, acks.result(1L))
        assertEquals(false, acks.result(2L))
        for (id in 3L..34L) acks.record(id, true)
        assertTrue(acks.result(1L) == null)
        assertTrue(acks.result(2L) == null)
        assertEquals(true, acks.result(34L))
    }

    @Test
    fun dispatch_legacyHelloStaysCompatible() {
        val d = HostDispatchState()
        assertTrue(d.peerCompatible)
        assertTrue(d.onHello(null, null, emptySet()))
        assertTrue(d.peerCompatible)
        assertEquals(IslandWireProtocol.LEGACY_VERSION, d.peerProtocolVersion)
        assertTrue(d.acceptIncomingCommand(null, null, null) == IslandGateResult.ACCEPT)
        // legacy 命令没有序号，重复下发仍应放行
        assertTrue(d.acceptIncomingCommand(0, null, 0L) == IslandGateResult.ACCEPT)
    }

    @Test
    fun dispatch_recordsCapabilitiesAndRejectsUnsupportedVersion() {
        val d = HostDispatchState()
        assertTrue(
            d.onHello(
                "s1",
                IslandWireProtocol.VERSION,
                setOf(IslandWireProtocol.CAP_STATE_ENVELOPE, IslandWireProtocol.CAP_ASYNC_DECODE)
            )
        )
        assertEquals(IslandWireProtocol.VERSION, d.peerProtocolVersion)
        assertTrue(d.supports(IslandWireProtocol.CAP_STATE_ENVELOPE))
        assertTrue(d.supports(IslandWireProtocol.CAP_ASYNC_DECODE))
        assertFalse(d.supports(IslandWireProtocol.CAP_BACKDROP_CAP))
        assertFalse(d.supports(IslandWireProtocol.CAP_BUBBLE))
        // 新版灵动岛在 HELLO 里声明 bubble 能力后，宿主才会启用气泡通道
        assertTrue(d.onHello("s1", IslandWireProtocol.VERSION, IslandWireProtocol.CAPABILITIES))
        assertTrue(d.supports(IslandWireProtocol.CAP_BUBBLE))
        assertEquals(1L, d.nextOutgoingSeq(IslandMessageKind.BUBBLE))
        assertEquals(2L, d.nextOutgoingSeq(IslandMessageKind.BUBBLE))

        assertFalse(d.onHello("s2", IslandWireProtocol.VERSION + 1, emptySet()))
        assertFalse(d.peerCompatible)
        assertEquals(
            IslandGateResult.UNSUPPORTED_PROTOCOL,
            d.acceptIncomingCommand(IslandWireProtocol.VERSION + 1, "s2", 1L)
        )
    }

    @Test
    fun dispatch_sequenceIsPerKindAndResetsOnNewSession() {
        val d = HostDispatchState()
        d.onHello("s1", 1, emptySet())
        assertEquals(1L, d.nextOutgoingSeq(IslandMessageKind.STATE))
        assertEquals(2L, d.nextOutgoingSeq(IslandMessageKind.STATE))
        assertEquals(1L, d.nextOutgoingSeq(IslandMessageKind.EVENT))
        assertEquals(1L, d.nextOutgoingSeq(IslandMessageKind.VOICE))
        assertEquals(1L, d.nextOutgoingSeq(IslandMessageKind.NAV_PICK))
        assertEquals(1L, d.nextOutgoingSeq(IslandMessageKind.BACKDROP))
        assertEquals(3L, d.nextOutgoingSeq(IslandMessageKind.STATE))

        // 同一会话心跳不能重置序号
        d.onHello("s1", 1, emptySet())
        assertEquals(4L, d.nextOutgoingSeq(IslandMessageKind.STATE))

        // 灵动岛重启换会话后两端序号都从 1 开始
        d.onHello("s2", 1, emptySet())
        assertEquals(1L, d.nextOutgoingSeq(IslandMessageKind.STATE))
        assertEquals(1L, d.nextOutgoingSeq(IslandMessageKind.BACKDROP))
        assertEquals(IslandGateResult.ACCEPT, d.acceptIncomingCommand(1, "s2", 1L))
        assertEquals(IslandGateResult.STALE, d.acceptIncomingCommand(1, "s2", 1L))
    }

    @Test
    fun dispatch_incomingCommandValidation() {
        val d = HostDispatchState()
        d.onHello("s1", 1, emptySet())
        assertEquals(IslandGateResult.WRONG_SESSION, d.acceptIncomingCommand(1, "old", 1L))
        assertEquals(IslandGateResult.WRONG_SESSION, d.acceptIncomingCommand(1, null, 1L))
        assertEquals(IslandGateResult.BAD_ENVELOPE, d.acceptIncomingCommand(1, "s1", null))
        assertEquals(IslandGateResult.BAD_ENVELOPE, d.acceptIncomingCommand(1, "s1", 0L))
        assertEquals(IslandGateResult.ACCEPT, d.acceptIncomingCommand(1, "s1", 2L))
        assertEquals(IslandGateResult.STALE, d.acceptIncomingCommand(1, "s1", 1L))
        assertEquals(IslandGateResult.STALE, d.acceptIncomingCommand(1, "s1", 2L))
        assertEquals(IslandGateResult.ACCEPT, d.acceptIncomingCommand(1, "s1", 3L))
    }

    @Test
    fun dispatch_rejectsNewProtocolCommandBeforeHandshake() {
        val d = HostDispatchState()
        // 本地会话尚未建立：带序号的新版命令不能放行
        assertEquals(
            IslandGateResult.WRONG_SESSION,
            d.acceptIncomingCommand(IslandWireProtocol.VERSION, "s1", 1L)
        )
        // 新版 HELLO 缺少会话号也不能握手成功
        assertFalse(d.onHello("", IslandWireProtocol.VERSION, emptySet()))
        assertEquals(
            IslandGateResult.WRONG_SESSION,
            d.acceptIncomingCommand(IslandWireProtocol.VERSION, "", 1L)
        )
        assertTrue(d.onHello("s1", IslandWireProtocol.VERSION, emptySet()))
        assertEquals(IslandGateResult.ACCEPT, d.acceptIncomingCommand(IslandWireProtocol.VERSION, "s1", 1L))
    }

    @Test
    fun dispatch_resetClearsSessionAndSequences() {
        val d = HostDispatchState()
        d.onHello("s1", 1, setOf("a"))
        d.nextOutgoingSeq(IslandMessageKind.STATE)
        d.acceptIncomingCommand(1, "s1", 5L)
        d.reset()
        assertEquals("", d.session)
        assertTrue(d.peerCapabilities.isEmpty())
        assertTrue(d.peerCompatible)
        assertEquals(1L, d.nextOutgoingSeq(IslandMessageKind.STATE))
        d.onHello("s1", 1, emptySet())
        assertEquals(IslandGateResult.ACCEPT, d.acceptIncomingCommand(1, "s1", 1L))
    }

    @Test
    fun positionThrottle_onlySendsOnIntervalOrJump() {
        val t = IslandPositionThrottle(refreshMs = 2000L, jumpToleranceMs = 1200L)
        assertTrue(t.shouldSend(0L, 1000L, true))
        t.onSent(0L, 1000L, true)
        // 700ms 后正常推进 700ms，不到刷新间隔也不跳变
        assertFalse(t.shouldSend(700L, 1700L, true))
        // 2 秒后正常推进到点，允许重发
        assertTrue(t.shouldSend(2000L, 3000L, true))
        t.onSent(2000L, 3000L, true)
        // 进度突然跳到 6000ms（切歌/拖动）立即发送
        assertTrue(t.shouldSend(2400L, 6000L, true))
        t.onSent(2400L, 6000L, true)
        // 暂停/播放切换立即发送
        assertTrue(t.shouldSend(2500L, 6000L, false))
        t.onSent(2500L, 6000L, false)
        // 暂停后位置不变，剩余 2 秒内不重复；到 2 秒心跳补发
        assertFalse(t.shouldSend(3000L, 6000L, false))
        assertTrue(t.shouldSend(4500L, 6000L, false))
    }

    @Test
    fun positionThrottle_resetForcesFirstSend() {
        val t = IslandPositionThrottle()
        t.onSent(1000L, 100L, true)
        t.reset()
        assertTrue(t.shouldSend(1100L, 150L, true))
    }

    @Test
    fun backdropSizing_keeps720pQuarterAndCapsHighRes() {
        val hd = IslandBackdropSizing.fit(1280, 720)
        assertEquals(320, hd.width)
        assertEquals(180, hd.height)

        for ((sw, sh) in listOf(1920 to 1080, 2560 to 1440, 3840 to 2160, 7680 to 4320)) {
            val s = IslandBackdropSizing.fit(sw, sh)
            assertTrue("side ${s.width}x${s.height}", maxOf(s.width, s.height) <= IslandBackdropSizing.MAX_SIDE)
            assertTrue("pixels ${s.width}x${s.height}", s.width.toLong() * s.height.toLong() <= IslandBackdropSizing.MAX_PIXELS)
            assertTrue(s.width > 0 && s.height > 0)
        }
        // 横竖屏方向保持比例特征
        val portrait = IslandBackdropSizing.fit(720, 1280)
        assertEquals(180, portrait.width)
        assertEquals(320, portrait.height)

        val degenerate = IslandBackdropSizing.fit(0, 720)
        assertEquals(1, degenerate.width)
        assertEquals(1, degenerate.height)
    }
}
