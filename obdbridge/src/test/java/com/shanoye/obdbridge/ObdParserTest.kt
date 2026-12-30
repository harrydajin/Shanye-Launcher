package com.shanoye.obdbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObdParserTest {
    @Test fun supportedPidMapsUseAllEcus() {
        assertEquals(setOf(5, 12, 13, 32), ObdParser.supported("41 00 08 18 00 00\r41 00 00 00 00 01", 0))
        assertEquals(setOf(47), ObdParser.supported("412000020000", 32))
        assertNull(ObdParser.supported("NO DATA", 0))
    }


    @Test fun parsesCanFrameWithHeader() {
        assertEquals(1726, ObdParser.rpm("7E8 04 41 0C 1A F8\r\r>"))
        assertEquals(83, ObdParser.coolant("7E8 03 41 05 7B\r>"))
        assertEquals(13.9f, ObdParser.voltage("7E8 04 41 42 36 4C\r>")!!, 0.001f)
        assertEquals(60f, ObdParser.speed("7E8 03 41 0D 3C\r>")!!, 0.001f)
        assertEquals(61.96f, ObdParser.fuel("7E8 03 41 2F 9E\r>")!!, 0.05f)
    }

    @Test fun parsesWithoutHeaderAndIgnoresEchoText() {
        val raw = "SEARCHING...\r\n41 0C 0F A0\r\n\r\n>"
        assertEquals(1000, ObdParser.rpm(raw))
        val raw2 = "41 05 5A\r>"
        assertEquals(50, ObdParser.coolant(raw2))
    }

    @Test fun noDataAndNegativeResponseReturnNull() {
        assertNull(ObdParser.rpm("NO DATA\r>"))
        assertNull(ObdParser.coolant("7F 01 12\r>"))
        assertNull(ObdParser.fuel("7E8 03 7F 01 11\r>"))
        assertNull(ObdParser.voltage(""))
    }

    @Test fun handlesMultipleResponsesAndPicksTargetPid() {
        val raw = "7E8 04 41 0C 0A F0\r7E9 03 41 05 64\r>"
        assertEquals(700, ObdParser.rpm(raw))
        assertEquals(60, ObdParser.coolant(raw))
    }

    @Test fun cleanHexFiltersNonHexLines() {
        val s = ObdParser.cleanHex("BUS INIT: OK\r7E8 04 41 0C 1A F8\r>")
        assertEquals("7E804410C1AF8", s)
    }
}