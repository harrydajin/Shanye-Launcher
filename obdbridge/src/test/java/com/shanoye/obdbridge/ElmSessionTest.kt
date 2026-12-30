package com.shanoye.obdbridge

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class ElmSessionTest {
    private class Script(val responses: Map<String, String>) : ElmLink {
        val sent = mutableListOf<String>()
        override fun connect() = Unit
        override fun close() = Unit
        override fun request(command: String, timeoutMs: Long): String {
            sent += command
            return responses[command] ?: when (command) {
                "ATZ" -> "ELM327 v1.5"
                "ATDP" -> "AUTO, ISO 15765-4 (CAN 11/500)"
                "ATRV" -> "12.6V"
                else -> if (command.startsWith("AT")) "OK" else "NO DATA"
            }
        }
    }

    @Test fun fragmentedReplyRequiresPromptAndExcludesFollowingBytes() {
        val reply = ElmReply()
        assertNull(reply.add("410C1".toByteArray()))
        assertNull(reply.add("AF8\r".toByteArray()))
        assertEquals("410C1AF8\r", reply.add(">noise".toByteArray()))
        assertThrows(IOException::class.java) { ElmReply().add("A".repeat(4097).toByteArray()) }
    }

    @Test fun handlesCanAndNeverBorrowsBytesBetweenEcus() {
        assertNull(ObdParser.rpm("7E8 04 41 0C 1A\r7E9 03 41 05 7B"))
        assertNull(ObdParser.rpm("41 0C\r1A F8"))
        assertEquals(1726, ObdParser.rpm("18 DA F1 10 04 41 0C 1A F8\r>"))
        assertEquals(1000, ObdParser.rpm("41 0C 01\r41 0C 0F A0"))
        assertNull(ObdParser.voltage("7E8 03 41 42 36 4C"))
        assertEquals(12.6f, ObdParser.adapterVoltage("ATRV\r12,6V\r>")!!, .01f)
        assertNull(ObdParser.adapterVoltage("ATE0\r?"))
    }

    @Test fun monitorRequiresFourBytesAndDoesNotSumRepeats() {
        assertEquals(0, ObdParser.monitor("410100000000"))
        assertNull(ObdParser.monitor("41018100\r41010102"))
        assertEquals(131, ObdParser.monitor("410101000000\r410183000000\r410183000000"))
        assertEquals(130, ObdParser.monitor("410180000000\r410102000000"))
    }

    @Test fun selectsKnownAndSingleChannelSerialGattOnly() {
        fun uuid(id: String) = "0000$id-0000-1000-8000-00805f9b34fb"
        val tx = ElmPort(uuid("fff0"), uuid("fff2"), true, false)
        val rx = ElmPort(uuid("fff0"), uuid("fff1"), false, true)
        val uart = ElmPort(uuid("ffe0"), uuid("ffe1"), true, true)
        assertEquals(ElmPair(2, 0), ElmPorts.choose(listOf(rx, uart, tx)))
        assertEquals(ElmPair(0, 0), ElmPorts.choose(listOf(uart)))
        assertNull(ElmPorts.choose(listOf(tx, rx.copy(service = "other"))))
        assertNull(ElmPorts.choose(listOf(uart.copy(service = "one"), uart.copy(service = "two"))))
        assertNull(ElmPorts.choose(listOf(uart.copy(service = uuid("180f")))))
    }

    @Test fun readsCapabilityPagesAndAcceptsMissingBitmapEntriesOnlyWithData() {
        val script = Script(mapOf("0100" to "410008180001", "0120" to "412000000001",
            "0140" to "414040000000", "010C" to "410C0FA0", "012F" to "412F00",
            "0142" to "4142364C", "0105" to "41057B", "010D" to "410D00"))
        val session = ElmSession(script)
        session.initialize {}
        assertEquals(listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0", "ATRV", "0100",
            "0120", "0140", "ATDP"), script.sent)
        assertEquals(12.6f, session.adapterVolts)
        val live = mutableMapOf<String, Number>()
        repeat(6) { assertTrue(session.poll { m, v -> live[m.key] = v }) }
        assertEquals(1000, live["rpm"])
        assertEquals(0f, live["speed_kph"])
        assertEquals(0f, live["fuel_pct"])
        assertEquals(13.9f, live["voltage_v"])
        assertEquals(2, script.sent.count { it == "012F" })
        assertEquals(1, script.sent.count { it == "010F" })
        assertTrue(script.sent.all { it.startsWith("AT") || it.matches(Regex("01[0-9A-F]{2}")) })
    }

    @Test fun supplyVoltageAloneIsNotAVehicleConnection() {
        val session = ElmSession(Script(emptyMap()))
        session.initialize {}
        val published = mutableListOf<Number>()
        assertThrows(IOException::class.java) { repeat(3) { session.poll { _, v -> published += v } } }
        assertTrue(published.isEmpty())
    }

    @Test fun missingBitmapStillAllowsFuelOnlyVehicle() {
        val script = Script(mapOf("012F" to "412F7F"))
        val session = ElmSession(script)
        session.initialize {}
        repeat(15) {
            session.poll { m, _ -> assertEquals("fuel_pct", m.key) }
        }
        assertEquals(3, script.sent.count { it == "012F" })
    }

    @Test fun prioritizesOwnerReadingsAndAdaptsToLimitedVehicles() {
        val layout = VehicleOverview.arrange(setOf("rpm", "load_pct", "fuel_pct", "coolant_c", "adapter_v", "monitor"))
        assertEquals(listOf("fuel_pct", "coolant_c"), layout.primary)
        assertEquals(listOf("rpm"), layout.secondary)
        assertEquals(listOf("load_pct", "adapter_v"), layout.details)
        assertTrue(layout.monitor)
        assertEquals(listOf("speed_kph"), VehicleOverview.arrange(setOf("speed_kph")).primary)
        assertTrue(VehicleOverview.arrange(setOf("adapter_v")).primary.isEmpty())
    }

    @Test fun boundedHistoryResetsOnDiscontinuityAndDoesNotMutatePublishedLists() {
        val history = ReadingHistory()
        history.record("rpm", 1L, 400)
        assertTrue(history.snapshot().isEmpty())
        history.record("coolant_c", 0L, 60)
        val start = history.snapshot()
        for (s in 1..100) history.record("coolant_c", s * 1000L, 70)
        assertEquals(1, start.getValue("coolant_c").size)
        assertEquals(61, history.snapshot().getValue("coolant_c").size)
        history.record("coolant_c", 112_000L, 68)
        assertEquals(1, history.snapshot().getValue("coolant_c").size)
    }
}
