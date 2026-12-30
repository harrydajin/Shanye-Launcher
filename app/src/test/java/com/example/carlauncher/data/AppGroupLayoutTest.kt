package com.example.carlauncher.data

import org.junit.Assert.*
import org.junit.Test

class AppGroupLayoutTest {
    private val map = AppInfo("高德地图", "com.autonavi.amapauto", null)
    private val radio = AppInfo("收音机", "com.syu.radio", null)
    private val music = AppInfo("本地音乐", "com.syu.music", null)
    private val tool = AppInfo("New", "test.new", null)
    private val all = listOf(map, radio, music, tool)
    private val layout = AppGroupLayout()

    @Test fun oldAppAssignmentsSurviveUpgradeAndBadSettings() {
        val old = setOf("com.syu.music:map", "test.new:gone", "invalid")
        for (raw in listOf(null, "bad", """{"groups":[],"overrides":{}}""")) {
            val migrated = AppGroupLayout.restore(raw, old)
            assertEquals(listOf(map, music), migrated.sections(all).first().apps)
            assertEquals(mapOf(music.packageName to "map"), migrated.overrides)
            val reset = migrated.assign(music.packageName, null)
            assertEquals(layout, AppGroupLayout.restore(reset.encode(), old))
        }
    }

    @Test fun customGroupKeepsNameWidthOrderAndAssignmentsAfterReload() {
        val draft = layout.create("  常用  ")
        val id = draft.groups.first().id
        assertEquals("常用", draft.groups.first().title)
        val changed = draft.assign(radio.packageName, id).assign(map.packageName, id)
            .rename(id, "每日通勤").resize(id, 4).move(id, 2)
        val restored = AppGroupLayout.restore(changed.encode(), emptySet())
        assertEquals(changed, restored)
        assertEquals(id, restored.groups[2].id)
        assertEquals("每日通勤", restored.groups[2].title)
        val target = restored.sections(all).single { it.folder.id == id }
        assertEquals(listOf(map, radio), target.apps)
        assertEquals(4, target.span(12))
        assertEquals(1, target.span(1))
        assertEquals(4, target.span(8))
        assertEquals(9, layout.groups.size)
        assertTrue(layout.overrides.isEmpty())
    }

    @Test fun duplicateNamesAndUnknownTargetsDoNotChangeLayout() {
        val draft = layout.create("Car")
        assertEquals(draft, draft.create(" car "))
        assertEquals(draft, draft.rename("map", " CAR"))
        assertEquals(draft, draft.rename("map", "  "))
        assertEquals(draft, draft.create("这是一个非常非常非常长的名字"))
        assertEquals(draft, draft.assign(map.packageName, "missing"))
        assertEquals(draft, draft.move("other", 1))
        assertEquals(draft, draft.remove("other"))
    }

    @Test fun removingCustomAndAutomaticGroupsNeverHidesOrDuplicatesApps() {
        val draft = layout.create("常用")
        val id = draft.groups.first().id
        val moved = all.fold(draft) { value, app -> value.assign(app.packageName, id) }
        assertEquals(all, moved.sections(all).single().apps)
        assertEquals(layout, moved.remove(id))
        val noMap = moved.remove("map").remove(id)
        assertEquals("other", noMap.automatic(map).id)
        val restored = AppGroupLayout.restore(noMap.encode(), emptySet())
        assertEquals(noMap, restored)
        val shown = restored.sections(all).flatMap { it.apps }
        assertEquals(all.size, shown.size)
        assertEquals(all.toSet(), shown.toSet())
        assertEquals("audio", restored.automatic(music).id)
    }

    @Test fun reorderIsStableWhenFilteredAndPinnedItemsStayAtTheFront() {
        val draft = layout.assign(tool.packageName, "audio")
        val pinned = setOf(tool.packageName)
        val audio = draft.sections(all, pinned).last()
        assertEquals(listOf(tool, radio, music), audio.apps)
        assertEquals(draft, draft.placeApp(radio, audio, 0, pinned))
        val changed = draft.placeApp(radio, audio, 2, pinned)
        val restored = AppGroupLayout.restore(changed.encode(), emptySet())
        assertEquals(listOf(tool, music, radio), restored.sections(all, pinned).last().apps)
        assertEquals(listOf(music, radio), restored.sections(listOf(radio, music), pinned).single().apps)
        val next = restored.assign(radio.packageName, "map")
        assertFalse(radio.packageName in next.groups.first { it.id == "audio" }.order)
        assertEquals(listOf(map, radio), next.sections(all, pinned).first().apps)
    }

    @Test fun draggingAcrossSeveralRowsInsertsRatherThanSwapsAndPreservesHiddenSlots() {
        val apps = List(6) { AppInfo("音乐$it", "music.$it", null) }
        val start = layout.sections(apps).single()
        val sorted = layout.placeApp(apps[0], start, 4, emptySet())
        val order = listOf(1, 2, 3, 4, 0, 5).map { apps[it] }
        assertEquals(order, sorted.sections(apps).single().apps)
        val filtered = sorted.sections(apps - apps[2]).single()
        val result = sorted.placeApp(apps[5], filtered, 0, emptySet())
        assertEquals(listOf(5, 2, 1, 3, 4, 0).map { apps[it] }, result.sections(apps).single().apps)
        assertEquals(result, AppGroupLayout.restore(result.encode(), emptySet()))
        assertEquals(sorted, sorted.placeApp(filtered.apps.first(), filtered, -1, emptySet()))
    }

    @Test fun crossGroupDragIntoEmptyAndPopulatedFoldersAlwaysMovesExactlyOneIcon() {
        val draft = layout.create("常用")
        val empty = draft.sections(all, showEmptyCustom = true).first()
        assertTrue(empty.apps.isEmpty())
        val first = draft.placeApp(map, empty, 0, emptySet())
        val audio = first.sections(all).first { it.folder.id == "audio" }
        val second = first.placeApp(map, audio, 1, emptySet())
        val after = AppGroupLayout.restore(second.encode(), emptySet()).sections(all)
        assertEquals(listOf(radio, map, music), after.first().apps)
        assertEquals(all.size, after.flatMap { it.apps }.distinct().size)
        assertEquals(all.size, after.sumOf { it.apps.size })
        assertEquals("audio", second.overrides[map.packageName])
        assertTrue(second.groups.first().order.isEmpty())
        val reset = second.assign(map.packageName, null)
        assertEquals(map, reset.sections(all).first().apps.single())
    }

    @Test fun emptyGroupsRemainEditableAndWidthsAdaptToThePage() {
        val draft = layout.create("空分类").resize("audio", AppGroup.FULL)
        val restored = AppGroupLayout.restore(draft.encode(), emptySet())
        assertEquals("空分类", restored.groups.first().title)
        val audio = restored.sections(listOf(radio, music)).single()
        assertEquals(6, audio.span(6))
        assertEquals(12, audio.span(12))
        assertEquals(2, audio.folder.copy(columns = AppGroup.AUTO).span(1, 8))
        assertEquals(1, audio.span(1))
    }
}
