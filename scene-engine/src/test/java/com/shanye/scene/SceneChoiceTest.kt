package com.shanye.scene

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SceneChoiceTest {
    private fun property() = JSONObject("""{"type":"combo","value":"2",
        "options":[{"label":"Auto","value":"1"},{"label":"Night","value":"4"},{"label":"Day","value":"2"}]}""")

    @Test fun nonSequentialValuesAndUnknownSettingsUseAuthoredBranch() {
        val choice = requireNotNull(SceneChoice.parse("timeofday",property()))
        val day = SceneChoice.Gate(choice,"2")
        val night = SceneChoice.Gate(choice,"4")
        val state = JSONObject()
        assertTrue(day.matches(state))
        assertFalse(night.matches(state))
        assertEquals(2,choice.control().initial)
        choice.control().put(state,1)
        assertTrue(night.matches(state))
        assertFalse(day.matches(state))
        state.put("timeofday","unknown")
        assertTrue(day.matches(state))
    }

    @Test fun rejectRepeatedValuesAndReservedInputs() {
        val p = property()
        assertNull(SceneChoice.parse("car_night",p))
        assertNull(SceneChoice.parse("@media",p))
        p.getJSONArray("options").getJSONObject(1).put("value",1)
        assertNull(SceneChoice.parse("timeofday",p))
        assertNull(SceneChoice.parse("clock",property().put("value","9")))
    }

    @Test fun rejectSkeletonCyclesAndInvalidWeights() {
        val rig = JSONObject("""{"duration":1,"bones":[{"keys":[{"time":0}]}],"weights":[[0]]}""")
        assertNotNull(SceneRig.parse(rig,1))
        assertNull(SceneRig.parse(rig,2))
        rig.getJSONArray("bones").getJSONObject(0).put("parent",0)
        assertNull(SceneRig.parse(rig,1))
        rig.getJSONArray("bones").getJSONObject(0).put("parent",-1)
        rig.getJSONArray("weights").getJSONArray(0).put(0,2)
        assertNull(SceneRig.parse(rig,1))
    }
}