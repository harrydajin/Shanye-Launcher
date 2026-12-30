package com.shanoye.island

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandProtocolTest {

    private val session = "session-a"

    private fun gate() = IslandMessageGate(session)

    @Test
    fun gate_legacyWithoutEnvelopeAlwaysAccepted() {
        val g = gate()
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, null, null, null))
        // 旧版宿主没有序号，重复广播不能被当成 STALE
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, 0, null, null))
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.EVENT, null, "other", 0L))
        assertTrue(g.accepted >= 3L)
        assertEquals(0L, g.rejected)
    }

    @Test
    fun gate_rejectsUnsupportedVersion() {
        val g = gate()
        assertEquals(
            IslandGateResult.UNSUPPORTED_PROTOCOL,
            g.accept(IslandMessageKind.STATE, IslandWireProtocol.VERSION + 1, session, 1L)
        )
        assertEquals(1L, g.rejected)
    }

    @Test
    fun gate_rejectsWrongSession() {
        val g = gate()
        assertEquals(
            IslandGateResult.WRONG_SESSION,
            g.accept(IslandMessageKind.STATE, IslandWireProtocol.VERSION, "old-session", 1L)
        )
        // 缺少会话号也要拒绝（新版宿主必须带会话）
        assertEquals(
            IslandGateResult.WRONG_SESSION,
            g.accept(IslandMessageKind.STATE, IslandWireProtocol.VERSION, null, 1L)
        )
    }

    @Test
    fun gate_rejectsDuplicateAndBackwardSequence() {
        val g = gate()
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, 1, session, 3L))
        assertEquals(IslandGateResult.STALE, g.accept(IslandMessageKind.STATE, 1, session, 3L))
        assertEquals(IslandGateResult.STALE, g.accept(IslandMessageKind.STATE, 1, session, 2L))
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, 1, session, 4L))
    }

    @Test
    fun gate_sequenceIsIndependentPerKind() {
        val g = gate()
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, 1, session, 10L))
        // 底图/事件各自从 1 开始，不被状态的大序号卡掉
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.BACKDROP, 1, session, 1L))
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.BACKDROP, 1, session, 2L))
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.EVENT, 1, session, 1L))
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, 1, session, 11L))
    }

    @Test
    fun gate_resetsSequencesWhenHostInstanceChanges() {
        val g = gate()
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, 1, session, 100L, "host-a"))
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.BACKDROP, 1, session, 50L, "host-a"))
        assertEquals(IslandGateResult.STALE, g.accept(IslandMessageKind.STATE, 1, session, 99L, "host-a"))
        // 桌面进程重启：同一灵动岛会话会话号不变，但宿主实例号变化，序号从 1 重新开始
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, 1, session, 1L, "host-b"))
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.BACKDROP, 1, session, 1L, "host-b"))
        assertEquals(IslandGateResult.STALE, g.accept(IslandMessageKind.STATE, 1, session, 1L, "host-b"))
        // 同一宿主实例内仍严格递增
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, 1, session, 2L, "host-b"))
    }

    @Test
    fun gate_rejectsMissingOrNonPositiveSequence() {
        val g = gate()
        assertEquals(
            IslandGateResult.BAD_ENVELOPE,
            g.accept(IslandMessageKind.STATE, IslandWireProtocol.VERSION, session, null)
        )
        assertEquals(
            IslandGateResult.BAD_ENVELOPE,
            g.accept(IslandMessageKind.STATE, IslandWireProtocol.VERSION, session, 0L)
        )
        assertEquals(
            IslandGateResult.BAD_ENVELOPE,
            g.accept(IslandMessageKind.STATE, IslandWireProtocol.VERSION, session, -5L)
        )
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, IslandWireProtocol.VERSION, session, 1L))
    }

    @Test
    fun gate_hostHelloBindsHostAndRejectsInterleavedOldHost() {
        val g = gate()
        assertTrue(g.onHostHello(IslandWireProtocol.VERSION, session, "host-b"))
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, 2, session, 1L, "host-b"))
        // 握手绑定后不允许普通状态包（哪怕 seq=1）切换宿主实例，旧宿主迟到的广播直接拒绝
        assertEquals(
            IslandGateResult.WRONG_HOST,
            g.accept(IslandMessageKind.STATE, 2, session, 2L, "host-a")
        )
        assertEquals(
            IslandGateResult.WRONG_HOST,
            g.accept(IslandMessageKind.STATE, 2, session, 1L, "host-a")
        )
        assertFalse(g.onHostHello(2, "other-session", "host-c"))
        // 新桌面进程通过 HELLO 握手后，序号重新从 1 开始
        assertTrue(g.onHostHello(2, session, "host-c"))
        assertEquals(IslandGateResult.ACCEPT, g.accept(IslandMessageKind.STATE, 2, session, 1L, "host-c"))
    }

    @Test
    fun parseState_truncatesOversizeCollectionsButKeepsCoreState() {
        assertNull(IslandJson.parseState("x".repeat(IslandWireLimits.MAX_STATE_JSON_CHARS + 1), elapsedNow = 0L))

        // 音源超限：只截断 sources，媒体标题和导航状态继续生效
        val tooManySources = JSONObject().apply {
            val arr = JSONArray()
            repeat(IslandWireLimits.MAX_SOURCES + 5) {
                arr.put(JSONObject().put("pkg", "p$it").put("name", "n$it"))
            }
            put(
                "media",
                JSONObject().put("available", true).put("title", "歌").put("sources", arr)
            )
            put("nav", JSONObject().put("active", true).put("road", "主路"))
        }.toString()
        val stSources = IslandJson.parseState(tooManySources, elapsedNow = 0L)!!
        assertEquals(IslandWireLimits.MAX_SOURCES, stSources.media.sources.size)
        assertEquals("歌", stSources.media.title)
        assertTrue(stSources.nav.active)
        assertEquals("主路", stSources.nav.road)

        // 插件包超限：只截断 plugins，天气等核心字段照常解析
        val tooManyPacks = JSONObject().apply {
            val arr = JSONArray()
            repeat(IslandWireLimits.MAX_PLUGIN_PACKS + 3) {
                arr.put(JSONObject().put("pkg", "p$it").put("name", "n$it"))
            }
            put("plugins", arr)
            put("weather", JSONObject().put("hasData", true).put("tempC", 21))
        }.toString()
        val stPacks = IslandJson.parseState(tooManyPacks, elapsedNow = 0L)!!
        assertEquals(IslandWireLimits.MAX_PLUGIN_PACKS, stPacks.plugins.size)
        assertTrue(stPacks.weather.hasData)
        assertEquals(21, stPacks.weather.tempC)

        // 歌词窗口超限：只截断窗口并保留当前歌词
        val tooManyLyricWindow = JSONObject().apply {
            val win = JSONArray()
            repeat(IslandWireLimits.MAX_LYRIC_WINDOW + 3) {
                win.put(JSONObject().put("at", it.toLong()).put("text", "line $it"))
            }
            put("media", JSONObject().put("lyric", "当前").put("lyricWindow", win))
            put("nav", JSONObject().put("active", true).put("destination", "家"))
        }.toString()
        val stLyric = IslandJson.parseState(tooManyLyricWindow, elapsedNow = 0L)!!
        assertEquals(IslandWireLimits.MAX_LYRIC_WINDOW, stLyric.media.lyricWindow.size)
        assertEquals("当前", stLyric.media.lyric)
        assertEquals("家", stLyric.nav.destination)

        // 单个插件包内的卡片/按钮/常驻位超限：各自截断，不影响其它包和媒体
        val packArr = JSONArray()
        val cards = JSONArray()
        repeat(IslandWireLimits.MAX_CARDS_PER_PACK + 2) { j ->
            val btns = JSONArray()
            repeat(IslandWireLimits.MAX_BUTTONS_PER_CARD + 2) {
                btns.put(JSONObject().put("id", "b$it").put("label", "L$it"))
            }
            cards.put(JSONObject().put("key", "c$j").put("title", "T$j").put("buttons", btns))
        }
        val pins = JSONArray()
        repeat(IslandWireLimits.MAX_PINNED_PER_PACK + 2) {
            pins.put(JSONObject().put("title", "p").put("value", "v"))
        }
        packArr.put(
            JSONObject().put("pkg", "big").put("name", "大插件")
                .put("cards", cards).put("pinnedList", pins)
        )
        packArr.put(JSONObject().put("pkg", "second").put("name", "第二个"))
        val bigPackRaw = JSONObject().apply {
            put("plugins", packArr)
            put("media", JSONObject().put("available", true).put("title", "标题"))
        }.toString()
        val stBig = IslandJson.parseState(bigPackRaw, elapsedNow = 0L)!!
        assertEquals(2, stBig.plugins.size)
        assertEquals(IslandWireLimits.MAX_CARDS_PER_PACK, stBig.plugins[0].cards.size)
        assertEquals(IslandWireLimits.MAX_BUTTONS_PER_CARD, stBig.plugins[0].cards[0].buttons.size)
        assertEquals(IslandWireLimits.MAX_PINNED_PER_PACK, stBig.plugins[0].pinnedList.size)
        assertEquals("标题", stBig.media.title)
    }

    @Test
    fun parseState_truncatesOversizeStrings() {
        val hugeTitle = "歌".repeat(5000)
        val hugeSubtitle = "副".repeat(3000)
        val raw = JSONObject().apply {
            put(
                "media",
                JSONObject().put("title", hugeTitle).put("artist", hugeTitle)
            )
            put(
                "weather",
                JSONObject().put("text", hugeSubtitle).put("place", hugeSubtitle)
            )
        }.toString()
        val st = IslandJson.parseState(raw, elapsedNow = 0L)!!
        assertEquals(IslandWireLimits.MAX_MEDIUM_TEXT, st.media.title.length)
        assertEquals(IslandWireLimits.MAX_MEDIUM_TEXT, st.media.artist.length)
        assertEquals(IslandWireLimits.MAX_SHORT_TEXT, st.weather.text.length)
        assertEquals(IslandWireLimits.MAX_SHORT_TEXT, st.weather.place.length)
    }

    @Test
    fun parseLyricLines_rejectsTooManyLinesAndOversizePayload() {
        val arr = JSONArray()
        repeat(IslandWireLimits.MAX_LYRIC_LINES + 1) {
            arr.put(JSONObject().put("at", it.toLong()).put("text", "x"))
        }
        assertTrue(IslandJson.parseLyricLines(arr.toString()).isEmpty())
        assertTrue(IslandJson.parseLyricLines("x".repeat(IslandWireLimits.MAX_LYRIC_JSON_CHARS + 1)).isEmpty())

        val okArr = JSONArray()
        repeat(IslandWireLimits.MAX_LYRIC_LINES) {
            okArr.put(JSONObject().put("at", it.toLong()).put("text", "x"))
        }
        assertEquals(IslandWireLimits.MAX_LYRIC_LINES, IslandJson.parseLyricLines(okArr.toString()).size)
    }

    @Test
    fun sidePickAllowsAnEmptyStatusButLegacyStillRequiresItems() {
        val raw = """{"visible":true,"side":true,"keyword":"确认地点","items":[],"seq":9}"""
        val status = IslandJson.parseNavPick(raw)
        assertEquals(true, status?.side)
        assertEquals("确认地点", status?.keyword)
        assertEquals(0, status?.items?.size)
        assertNull(IslandJson.parseNavPick("""{"visible":true,"items":[]}"""))
        assertNull(IslandJson.parseNavPick("""{"visible":false,"side":true}"""))
    }

    @Test
    fun parseNavPick_rejectsTooManyItemsAndOversizePayload() {
        val arr = JSONArray()
        repeat(IslandWireLimits.MAX_NAV_ITEMS + 1) {
            arr.put(JSONObject().put("name", "P$it").put("addr", "A$it").put("dist", it))
        }
        val raw = JSONObject().put("visible", true).put("keyword", "k").put("items", arr).toString()
        assertNull(IslandJson.parseNavPick(raw))
        assertNull(IslandJson.parseNavPick("x".repeat(IslandWireLimits.MAX_NAV_PICK_JSON_CHARS + 1)))

        val ok = JSONArray()
        repeat(IslandWireLimits.MAX_NAV_ITEMS) {
            ok.put(JSONObject().put("name", "P$it").put("addr", "A$it").put("dist", it))
        }
        val okRaw = JSONObject().put("visible", true).put("items", ok).toString()
        assertEquals(IslandWireLimits.MAX_NAV_ITEMS, IslandJson.parseNavPick(okRaw)?.items?.size)
    }

    @Test
    fun parseVoiceAndEvent_rejectOversizeAndClampEventDuration() {
        assertNull(IslandJson.parseVoice("x".repeat(IslandWireLimits.MAX_VOICE_JSON_CHARS + 1)))
        assertNull(IslandJson.parseEvent("x".repeat(IslandWireLimits.MAX_EVENT_JSON_CHARS + 1)))

        val voice = IslandJson.parseVoice("""{"phase":"listening","asrService":"cloud_xfyun"}""")
        assertEquals("cloud_xfyun", voice?.asrService)
        assertEquals("讯飞云端", voice?.asrServiceLabel)
        val localSherpa = IslandJson.parseVoice("""{"phase":"listening","asrService":"local_sherpa"}""")
        assertEquals("local_sherpa", localSherpa?.asrService)
        assertEquals("Sherpa 本地", localSherpa?.asrServiceLabel)

        val ev = IslandJson.parseEvent("""{"key":"k","title":"t","durationMs":999999}""")
        assertEquals(30_000L, ev?.durationMs)
        val evShort = IslandJson.parseEvent("""{"key":"k","title":"t","durationMs":0}""")
        assertEquals(1L, evShort?.durationMs)
    }

    @Test
    fun parseState_readsCarSceneAndDefaultsWhenMissing() {
        val st = IslandJson.parseState(
            """{"car":{"connected":true,"driving":true,"speedKph":62,"rpm":1600,"fuelPct":42,"coolantC":88,"voltageV":13.6,"validUntilMs":16200}}""",
            elapsedNow = 0L
        )!!
        assertTrue(st.car.connected)
        assertTrue(st.car.driving)
        assertEquals(62f, st.car.speedKph)
        assertEquals(16200L, st.car.validUntilMs)
        assertEquals(42f, st.car.fuelPct)
        assertEquals(88, st.car.coolantC)
        // 旧版桌面不发 car 字段时保持默认安全值，不影响旧协议兼容
        val legacy = IslandJson.parseState("""{"media":{"title":"t"}}""", elapsedNow = 0L)!!
        assertEquals(IslandCar(), legacy.car)
    }

    @Test
    fun imageLimitPolicy_checksBytesDimensionsAndPixels() {
        assertFalse(IslandImageLimitPolicy.validDimensions(0, 10, 100, 1000))
        assertFalse(IslandImageLimitPolicy.validDimensions(10, -1, 100, 1000))
        assertFalse(IslandImageLimitPolicy.validDimensions(101, 10, 100, 10000))
        assertFalse(IslandImageLimitPolicy.validDimensions(100, 100, 100, 9999))
        assertTrue(IslandImageLimitPolicy.validDimensions(100, 100, 100, 10000))
        assertTrue(IslandImageLimitPolicy.validDimensions(320, 180, 1024, 1_000_000))
    }
}