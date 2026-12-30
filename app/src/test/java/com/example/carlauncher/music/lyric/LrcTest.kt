package com.example.carlauncher.music.lyric

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcTest {

    @Test
    fun parse_handlesDifferentTimestampPrecisions() {
        val lines = Lrc.parse(
            """
            [00:00.00]作词 : 张三
            [00:12.34]第一句
            [01:02.5]第二句
            [02:03:07]第三句
            [03:04]第四句
            """.trimIndent()
        )
        assertEquals(listOf("第一句", "第二句", "第三句", "第四句"), lines.map { it.text })
        assertEquals(listOf(12_340L, 62_500L, 123_070L, 184_000L), lines.map { it.at })
    }

    @Test
    fun parse_expandsMultipleTagsOnOneLineAndSorts() {
        val lines = Lrc.parse("[00:05.00][00:01.00]副歌\n[00:03.00]主歌")
        assertEquals(listOf("副歌", "主歌", "副歌"), lines.map { it.text })
        assertEquals(listOf(1_000L, 3_000L, 5_000L), lines.map { it.at })
    }

    @Test
    fun parse_dropsCreditsInstrumentalAndDuplicates() {
        val lines = Lrc.parse(
            """
            作曲：李四
            [00:01.00]纯音乐，请欣赏
            [00:02.00]你好
            [00:02.00]你好
            [00:04.00]
            """.trimIndent()
        )
        assertEquals(1, lines.size)
        assertEquals("你好", lines.first().text)
        assertEquals(2_000L, lines.first().at)
    }

    @Test
    fun parse_blankReturnsEmpty() {
        assertTrue(Lrc.parse("  \n ").isEmpty())
    }

    @Test
    fun plain_evenlyDividesDurationAndSkipsCredits() {
        val lines = Lrc.plain("第一句\n第二句\n作词：某人\n第三句\n第四句", 40_000L)
        assertEquals(4, lines.size)
        // 40000 * 0.94 / 4 = 9400
        assertEquals(listOf(0L, 9_400L, 18_800L, 28_200L), lines.map { it.at })
        assertTrue(lines.none { it.text.contains("作词") })
    }

    @Test
    fun plain_withoutDurationFallsBackToFourSecondsPerLine() {
        val lines = Lrc.plain("一\n二\n三", 0L)
        assertEquals(3, lines.size)
        // total = 12000, step = 12000 * 0.94 / 3 = 3760
        assertEquals(listOf(0L, 3_760L, 7_520L), lines.map { it.at })
    }

    @Test
    fun merge_pairsTranslationsByTimeWithinTolerance() {
        val main = Lrc.parse("[00:01.00]Hello\n[00:05.00]World")
        val trans = Lrc.parse("[00:01.40]你好\n[00:06.00]世界")
        val merged = Lrc.merge(main, trans)
        assertEquals("你好", merged[0].translation)
        // 第二句差 1 秒，超过 0.7 秒容差，宁可不要译文也不挂错
        assertEquals(null, merged[1].translation)
    }

    @Test
    fun merge_sameCountPairsByIndexWhenTimesClose() {
        val main = Lrc.parse("[00:01.00]A\n[00:05.00]B")
        val trans = Lrc.parse("[00:01.80]甲\n[00:05.20]乙")
        val merged = Lrc.merge(main, trans)
        assertEquals(listOf("甲", "乙"), merged.map { it.translation })
    }
}