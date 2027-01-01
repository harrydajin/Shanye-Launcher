package com.example.carlauncher.scene

import org.junit.Assert.assertEquals
import org.junit.Test

class TripVolumeTest {
    private val trip = TripVolume(20,12,36,true)
    @Test fun waitForCallOrNavigationPromptAndThenRestore() {
        assertEquals(TripVolume.Action.WAIT, trip.decision(12,36,true,0))
        assertEquals(TripVolume.Action.WAIT, trip.decision(null,null,false,500))
        assertEquals(TripVolume.Action.RESTORE, trip.decision(12,36,false,3000))
    }
    @Test fun aManualOverrideOrNewVolumeScaleWins() {
        assertEquals(TripVolume.Action.DROP, trip.decision(10,36,true,1400))
        assertEquals(TripVolume.Action.DROP, trip.decision(12,15,false,2500))
        assertEquals(TripVolume.Action.DROP, trip.decision(0,36,false,100))
    }
    @Test fun neverRaiseTheVolumeUnexpectedlyMuchLater() {
        assertEquals(TripVolume.Action.DROP, trip.decision(12,36,false,120001))
    }
}
