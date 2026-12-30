package com.example.carlauncher.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaneParsersTest {

    @Test
    fun parseDriveWay_parsesStringAndNumberFieldsAndSorts() {
        val raw = """
            {"drive_way_enabled":"true","drive_way_size":3,"drive_way_info":[
              {"drive_way_number":"3","drive_way_lane_Back_icon":"4","trafficLaneAdvised":false,"drive_way_lane_Extended":"0"},
              {"drive_way_number":1,"drive_way_lane_Back_icon":1,"trafficLaneAdvised":true},
              {"drive_way_number":2,"drive_way_lane_Back_icon":"0","trafficLaneAdvised":"true","drive_way_lane_Extended":"1"}
            ]}
        """.trimIndent()
        val lanes = LaneParsers.parseDriveWay(raw)!!
        assertEquals(listOf(1, 2, 3), lanes.map { it.number })
        assertEquals(listOf(1, 0, 4), lanes.map { it.icon })
        assertTrue(lanes[0].advised)
        assertTrue(lanes[1].advised)
        assertFalse(lanes[2].advised)
    }

    @Test
    fun parseDriveWay_disabledOrEmptyReturnsEmptyList() {
        assertEquals(0, LaneParsers.parseDriveWay("""{"drive_way_enabled":false,"drive_way_info":[{"drive_way_number":1,"drive_way_lane_Back_icon":0}]}""")!!.size)
        assertEquals(0, LaneParsers.parseDriveWay("""{"drive_way_enabled":true,"drive_way_info":[]}""")!!.size)
        assertEquals(0, LaneParsers.parseDriveWay("""{"drive_way_enabled":true}""")!!.size)
    }

    @Test
    fun parseDriveWay_rejectsBadOrOversizedPayload() {
        assertNull(LaneParsers.parseDriveWay("not-json"))
        assertNull(LaneParsers.parseDriveWay("x".repeat(LaneParsers.MAX_JSON_CHARS + 1)))
        assertTrue(LaneParsers.parseDriveWay("""{"drive_way_enabled":true,"drive_way_info":[{"drive_way_number":1,"drive_way_lane_Back_icon":999}]}""")!!.isEmpty())
    }
}