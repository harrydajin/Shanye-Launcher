package com.example.carwallpaper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlideshowConfigTest {
    private val slides = listOf("a", "b", "c", "d")
    private val seq = WallpaperSlideshow.Config(enabled = true, anchorMs = 1000L, seed = 5)

    private fun pick(prev: WallpaperSlideshow.PlayState?, now: Long, step: Int = 0,
                     cfg: WallpaperSlideshow.Config = seq, pool: List<String> = slides) =
        WallpaperSlideshow.select(cfg, pool, "day", prev, now, 10000L, step)

    @Test fun manualSwitchRestartsTimerAndAutoAdvancesFromTheNewImage() {
        val first = pick(null, 1000L)
        assertEquals("a", first.path)
        val last = pick(first, 10999L, -1)
        assertEquals("d", last.path)
        assertEquals(last, pick(last.copy(), 20998L))
        assertEquals("a", pick(last, 20999L).path)
        val second = pick(first, 11001L, 1)
        assertEquals("b", second.path)
        assertEquals("c", pick(second, 21001L).path)
        assertEquals("d", pick(second, 31001L).path)
        assertEquals("a", pick(last, 11000L, 1).path)
    }

    @Test fun randomSwitchCanReturnToRealHistoryAcrossRestart() {
        val cfg = seq.copy(order = WallpaperSlideshow.Order.RANDOM)
        var state = pick(null, 1000L, cfg = cfg)
        val paths = mutableListOf(state.path)
        repeat(20) {
            val new = pick(state, 2000L + it, 1, cfg)
            assertTrue(new.path != state.path)
            assertEquals(new, pick(new.copy(), 4000L, 0, cfg))
            assertTrue(new.history.size <= 12)
            paths.add(new.path)
            state = new
        }
        repeat(12) {
            state = pick(state, 5000L + it, -1, cfg)
            assertEquals(paths[paths.lastIndex - it - 1], state.path)
        }
        assertTrue(pick(state, 15012L, 0, cfg).path != state.path)
    }

    @Test fun removedOrUnavailableSlidesAreSkipped() {
        val cfg = seq.copy(order = WallpaperSlideshow.Order.RANDOM)
        val state = WallpaperSlideshow.PlayState(0, "night", "a", "night", history = listOf("b", "gone"))
        assertEquals("b", pick(state, 2000L, -1, cfg, listOf("a", "b")).path)
        assertEquals("a", pick(state, 2000L, 1, cfg, listOf("a")).path)
        assertEquals("a", pick(state, 2000L, 0, cfg, listOf("b", "a")).path)
        assertTrue(pick(state, 2000L, 1, cfg, listOf("b", "d")).path in listOf("b", "d"))
    }


    @Test
    fun parseConfig_blankGivesDefaultAtCurrentSchema() {
        val p = WallpaperSlideshow.parseConfig("")
        assertNotNull(p)
        assertEquals(WallpaperSlideshow.CONFIG_SCHEMA, p!!.schema)
        assertEquals(false, p.config.enabled)
        assertEquals(WallpaperSlideshow.Order.SEQUENTIAL, p.config.order)
    }

    @Test
    fun parseConfig_readsLegacyWithoutSchemaAndKeepsDusk() {
        val raw = """
            {"enabled":true,"order":"random","interval_sec":5,
             "shared":["a"],"day":["d1","d1","d2"],"dusk":["k1"],
             "night":["n1"],"anchor_ms":123,"seed":456}
        """.trimIndent()
        val p = WallpaperSlideshow.parseConfig(raw)
        assertNotNull(p)
        assertEquals(0, p!!.schema)
        val c = p.config
        assertTrue(c.enabled)
        assertEquals(WallpaperSlideshow.Order.RANDOM, c.order)
        // 越界间隔被夹回最小 10 秒
        assertEquals(WallpaperSlideshow.MIN_INTERVAL_SEC, c.intervalSec)
        assertEquals(listOf("d1", "d2"), c.day) // 单列表内去重
        assertEquals(listOf("k1"), c.dusk)
        assertEquals(123L, c.anchorMs)
        assertEquals(456L, c.seed)
    }

    @Test
    fun parseConfig_rejectsCorruptOrFutureSchema() {
        assertNull(WallpaperSlideshow.parseConfig("{not json"))
        assertNull(WallpaperSlideshow.parseConfig("{\"schema\":99,\"enabled\":true}"))
    }

    @Test
    fun encodeConfig_roundTripsWithCurrentSchema() {
        val cfg = WallpaperSlideshow.Config(
            enabled = true,
            order = WallpaperSlideshow.Order.RANDOM,
            intervalSec = 60,
            shared = listOf("s1"),
            day = listOf("d1", "d2"),
            dusk = listOf("k1"),
            night = listOf("n1"),
            anchorMs = 1000L,
            seed = 77L,
        )
        val raw = WallpaperSlideshow.encodeConfig(cfg)
        assertTrue(raw.contains("\"schema\":${WallpaperSlideshow.CONFIG_SCHEMA}"))
        val p = WallpaperSlideshow.parseConfig(raw)
        assertEquals(WallpaperSlideshow.CONFIG_SCHEMA, p!!.schema)
        assertEquals(cfg, p.config)
    }

    @Test
    fun pickIndexSticky_keepsSharedWallpaperWhenSlotChangesMidTick() {
        val pool = listOf("fuji", "night1", "night2")
        // 同一个时间片内从 DAY 切到 NIGHT，当前是日夜通用的 fuji：保留
        val idx = WallpaperSlideshow.pickIndexSticky(
            order = WallpaperSlideshow.Order.RANDOM,
            seed = 99L,
            tick = 7L,
            slotKey = "night",
            pool = pool,
            prevTick = 7L,
            prevPath = "fuji",
        )
        assertEquals("fuji", pool[idx])
    }

    @Test
    fun pickIndexSticky_switchesWhenCurrentNotInNewPool() {
        val pool = listOf("night1", "night2", "fuji")
        val idx = WallpaperSlideshow.pickIndexSticky(
            order = WallpaperSlideshow.Order.SEQUENTIAL,
            seed = 99L,
            tick = 3L,
            slotKey = "night",
            pool = pool,
            prevTick = 3L,
            prevPath = "day-only",
        )
        assertEquals("night1", pool[idx])
    }

    @Test
    fun pickIndexSticky_advancesAtNextTickAndNeverRepeatsPrevious() {
        val pool = listOf("a", "b", "c")
        for (tick in 1L..30L) {
            val prev = WallpaperSlideshow.pickIndexSticky(
                WallpaperSlideshow.Order.RANDOM, 123L, tick - 1, "night", pool, null, null
            )
            val next = WallpaperSlideshow.pickIndexSticky(
                WallpaperSlideshow.Order.RANDOM, 123L, tick, "night", pool, tick - 1, pool[prev]
            )
            assertTrue("跨时间片不应连续同一张", pool[next] != pool[prev])
        }
    }

    @Test
    fun pickIndex_sequentialCyclesInOrder() {
        val order = WallpaperSlideshow.Order.SEQUENTIAL
        assertEquals(0, WallpaperSlideshow.pickIndex(order, 1L, 0L, "DAY", 3))
        assertEquals(1, WallpaperSlideshow.pickIndex(order, 1L, 1L, "DAY", 3))
        assertEquals(2, WallpaperSlideshow.pickIndex(order, 1L, 2L, "DAY", 3))
        assertEquals(0, WallpaperSlideshow.pickIndex(order, 1L, 3L, "DAY", 3))
        assertEquals(0, WallpaperSlideshow.pickIndex(order, 1L, 5L, "DAY", 1))
    }

    @Test
    fun pickIndex_randomIsDeterministicAndNeverRepeatsConsecutively() {
        val order = WallpaperSlideshow.Order.RANDOM
        for (size in 2..6) {
            for (tick in 0L..50L) {
                val a = WallpaperSlideshow.pickIndex(order, 99L, tick, "DAY", size)
                val b = WallpaperSlideshow.pickIndex(order, 99L, tick, "DAY", size)
                assertEquals(a, b)
                assertTrue(a in 0 until size)
                if (tick > 0L && size > 1) {
                    val prev = WallpaperSlideshow.pickIndex(order, 99L, tick - 1, "DAY", size)
                    assertTrue("相邻两个时间片不应连续同一张", a != prev)
                }
            }
        }
    }
}