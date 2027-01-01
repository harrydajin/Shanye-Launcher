package com.example.carlauncher.scene

import com.example.carlauncher.data.PortableSettings
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class ManualPatternTest {
    private val start = LocalDateTime.of(2026,12,14,22,15)
    private fun sample(offset:Long, v:String="35", changed:Boolean = false): ManualSample {
        val day = BoardDay.at(start.plusDays(offset))
        return ManualSample(day.date, ManualPattern(PatternKind.DIM,day.time,v),changed)
    }
    @Test fun finalValuePerDayAndThreeDifferentDays() {
        val today = sample(4).day
        var rows = ManualSample.put(emptySet(), sample(0,"40",true))
        repeat(12) { rows = ManualSample.put(rows,sample(0)) }
        assertTrue(rows.single().override)
        rows += sample(1)
        assertTrue(ManualSample.suggestions(rows,today).isEmpty())
        rows += sample(2)
        rows += sample(3,"40")
        assertEquals(3,ManualSample.suggestions(rows,today).values.single())
        assertTrue(ManualSample.suggestions(rows+sample(4,"40"),today).isEmpty())
        assertTrue(ManualSample.suggestions(rows,today+28).isEmpty())
    }
    @Test fun splitWeekendAndIgnoreCorruption() {
        val day = sample(6).day
        assertTrue(ManualSample.suggestions(setOf(sample(0),sample(1),sample(5)),day).isEmpty())
        val row = sample(0)
        assertEquals(row,ManualSample.decode(row.key,day))
        assertNull(ManualSample.decode(row.key,day+30))
        assertNull(ManualPattern.parse(row.pattern.copy(value="0").key))
        assertNull(ManualPattern.parse(row.pattern.copy(kind=PatternKind.VOLUME,value="system:100").key))
        assertNull(ManualPattern.parse(row.pattern.copy(kind=PatternKind.MAP,value="@next>com.map").key))
    }
    @Test fun exportExcludesObservationsAndRequiresCorrectType() {
        assertTrue(PortableSettings.valid("scene_tips","patterns","t:"))
        assertTrue(PortableSettings.valid("app_drawer_ui","grouped","b:true"))
        assertFalse(PortableSettings.valid("scene_tips","board_learning","b:true"))
        assertFalse(PortableSettings.valid("scene_tips","observed","t:"))
        assertFalse(PortableSettings.valid("driving_scenes","history","s:hello"))
        assertFalse(PortableSettings.valid("app_drawer_ui","grouped","b:invalid"))
        assertFalse(PortableSettings.valid("app_drawer_ui","grouped","s:true"))
    }
}
