package com.shanoye.island

import android.graphics.Bitmap
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/** 媒体页「切换音源」列表里的一项：宿主下发的已安装音乐应用（含 U 盘伪包名） */
data class IslandMediaSource(
    val pkg: String = "",
    val name: String = ""
)

data class IslandMedia(
    val available: Boolean = false,
    val pkg: String = "",
    val appName: String = "",
    /** 可切换的音源列表（宿主按已安装音乐应用整理；当前音源用 pkg 匹配） */
    val sources: List<IslandMediaSource> = emptyList(),
    val title: String = "",
    val artist: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val lyric: String = "",
    val lyricTranslation: String = "",
    val nextLyric: String = "",
    /** 当前句前后几行（含时间戳与翻译），用于媒体页多行歌词与点词跳转 */
    val lyricWindow: List<IslandLyricLine> = emptyList(),
    /** 当前句在 lyricWindow 中的下标，-1 表示前奏还没到第一句 */
    val lyricCurrent: Int = -1,
    val hasLyric: Boolean = false,
    /** 整首歌里最长的一句歌词，用于按 PC 端规则把有词胶囊拉宽 */
    val widestLyric: String = "",
    /** 整首歌完整时间轴歌词（host 单独随广播 extra 下发，用于媒体页完整滚动歌词与本地缓存） */
    val lyricLines: List<IslandLyricLine> = emptyList(),
    val lyricKey: String = "",
    /** 封面主色 ARGB（桌面从封面算好推来），用于柔光背景 */
    val coverColor: Long? = null,
    val art: Bitmap? = null,
    /** 播放来源应用图标（桌面单独作为广播 extra 推来） */
    val appIcon: Bitmap? = null,
    /** 收到这条时间线快照时的本地单调时钟，用于在两次推送之间平滑外推 */
    val receivedAtElapsedMs: Long = SystemClock.elapsedRealtime()
) {
    fun extrapolatedPosition(nowElapsedMs: Long): Long = MediaClock.extrapolate(
        positionMs = positionMs,
        durationMs = durationMs,
        isPlaying = isPlaying,
        receivedAtElapsedMs = receivedAtElapsedMs,
        nowElapsedMs = nowElapsedMs
    )

    /** 按当前本地时钟推进后的媒体快照；仅用于展示，不回写 state */
    fun withLocalPosition(nowElapsedMs: Long): IslandMedia {
        val p = extrapolatedPosition(nowElapsedMs)
        if (p == positionMs) return this
        return copy(positionMs = p)
    }

    /** 当前歌词下标：有时间轴时按本地推进位置计算，否则退回桌面推送值 */
    fun lyricIndexAt(nowElapsedMs: Long): Int {
        if (lyricWindow.isNotEmpty()) return MediaClock.activeLyricIndex(lyricWindow, extrapolatedPosition(nowElapsedMs))
        return lyricCurrent
    }

    val progress: Float
        get() = MediaClock.fraction(positionMs, durationMs)

    val durationKnown: Boolean
        get() = durationMs > 0L

    fun elapsedText(): String = MediaClock.formatDuration(positionMs)

    /** 没有有效总时长时不伪造 0:00，明确显示 --:-- */
    fun totalText(): String = if (durationMs > 0L) MediaClock.formatDuration(durationMs) else "--:--"
}

data class IslandLyricLine(
    val atMs: Long = 0L,
    val text: String = "",
    val translation: String = ""
)

data class IslandPerf(
    val cpu: Int = -1,
    val mem: Int = -1,
    val gpu: Int = -1
) {
    val hasAny: Boolean get() = cpu >= 0 || mem >= 0 || gpu >= 0
}

data class IslandWeather(
    val hasData: Boolean = false,
    val tempC: Int? = null,
    val text: String = "",
    val code: Int? = null,
    val place: String = "",
    val humidity: Int? = null,
    val windDir: String = "",
    val windScale: Int? = null,
    val aqi: Int? = null,
    val aqiText: String = "",
    val day0Max: Int? = null,
    val day0Min: Int? = null,
    val day1Max: Int? = null,
    val day1Min: Int? = null,
    val day1Code: Int? = null,
    val day2Max: Int? = null,
    val day2Min: Int? = null,
    val day2Code: Int? = null
)

data class IslandLane(
    val number: Int = 0,
    /** 高德车道图标编码 0..23 */
    val icon: Int = 0,
    val advised: Boolean = false
)

data class IslandTrafficSegment(
    val congestion: String = "",
    val distanceM: Int = -1
)

data class IslandNav(
    val active: Boolean = false,
    /** 高德巡航态（不走路线、无剩余里程，只展示当前道路、车速、车道、红绿灯/电子眼等） */
    val cruising: Boolean = false,
    val destination: String = "",
    /** 高德 10001 广播 ICON 编码：1 直行 / 2 左转 / 3 右转 / … */
    val turnIcon: Int = 0,
    val turnRoad: String = "",
    val turnDistanceM: Int = -1,
    /** 次级引导：下下条道路与动作 */
    val nextNextRoad: String = "",
    val nextNextTurnIcon: Int = 0,
    /** 环岛出口序号，缺失为 -1 */
    val roundaboutNum: Int = -1,
    /** 高德 10001 全程/剩余路程与时间（秒） */
    val routeRemainMeters: Int = -1,
    val routeRemainSeconds: Int = -1,
    val routeAllMeters: Int = -1,
    val routeAllSeconds: Int = -1,
    val road: String = "",
    val remaining: String = "",
    /** 高德 13012 多车道引导信息，按车道从左到右排列 */
    val lanes: List<IslandLane> = emptyList(),
    /** 红绿灯/路况：来源跟随桌面默认导航应用，主机每秒刷新并带 updatedAt 供本地倒推 */
    val trafficColor: String = "",
    val trafficSeconds: Int = -1,
    val trafficUpdatedAt: Long = 0L,
    val trafficWaitRound: Int = -1,
    val trafficCongestion: String = "",
    val trafficRoadUpdatedAt: Long = 0L,
    val trafficCongestedMeters: Int = -1,
    val trafficSlowMeters: Int = -1,
    val trafficTotalMeters: Int = -1,
    val trafficSource: String = "",
    val remainTrafficLights: Int = -1,
    /** 高德在后台且仍有导航/巡航数据：满足条件时收起态自动进入导航速览中间态 */
    val amapBg: Boolean = false,
    /** 高德 10001 当前道路限速 / 车速 / 前方电子眼（km/h、米） */
    val limitedSpeed: Int = -1,
    val curSpeed: Int = -1,
    val cameraDist: Int = -1,
    val cameraSpeed: Int = -1,
    val cameraType: Int = -1,
    /** 高德 13011 前方路况顺序分段，供导航台画路况条 */
    val trafficSegments: List<IslandTrafficSegment> = emptyList(),
    val ending: Boolean = false,
    /** Wall time of the actual navigation measurement, absent from older launchers. */
    val lanesUntil: Long = 0L,
    val countUntil: Long = 0L,
    val measurementAt: Long = 0L,
    val quietLyricsSince: Long = 0L
)

/** The trip mask only changes presentation. The stored preference always belongs to the user. */
internal fun IslandNav.showLyrics(enabled: Boolean, editedAt: Long): Boolean =
    enabled && (!active || quietLyricsSince <= 0L || editedAt >= quietLyricsSince)

data class IslandPluginButton(
    val id: String,
    val label: String
)

data class IslandPluginCard(
    val key: String,
    val title: String,
    val value: String = "",
    val subtitle: String = "",
    val unit: String = "",
    val progress: Float? = null,
    val color: Long? = null,
    val badge: String = "",
    val link: String = "",
    val buttons: List<IslandPluginButton> = emptyList(),
    val stale: Boolean = false
)

/** v3：收起态/媒体态常驻胶囊位的数据（携带来源插件与卡片键，用于点击直达） */
data class IslandPluginPinned(
    val title: String = "",
    val value: String = "",
    val badge: String = "",
    val pkg: String = "",
    val pluginName: String = "",
    val cardKey: String = ""
)

data class IslandPluginPack(
    val pkg: String,
    val name: String,
    val cards: List<IslandPluginCard> = emptyList(),
    val pinned: IslandPluginPinned? = null,
    val pinnedList: List<IslandPluginPinned> = emptyList()
)

data class IslandSystem(
    /** 0..1，-1 表示还没拿到 */
    val volume: Float = -1f,
    /** 0..1，-1 表示还没拿到 */
    val brightness: Float = -1f,
    val wifiOn: Boolean = false,
    val wifiConnected: Boolean = false,
    /** 当前连接的 WLAN 名称（SSID） */
    val wifiName: String = "",
    val btOn: Boolean = false,
    val btConnected: Boolean = false,
    /** 当前连接的蓝牙设备名称 */
    val btName: String = ""
)

data class IslandCar(
    val connected: Boolean = false,
    val driving: Boolean = false,
    val speedKph: Float? = null,
    val rpm: Int? = null,
    val fuelPct: Float? = null,
    val socPct: Float? = null,
    val coolantC: Int? = null,
    val voltageV: Float? = null,
    val validUntilMs: Long = 0L,
    /** OBD speed expires independently, on elapsedRealtime. */
    val speedUntilMs: Long = 0L
) {
    fun freshSpeed(elapsedMs: Long): Float? {
        val until = speedUntilMs.takeIf { it > 0L } ?: validUntilMs
        return speedKph?.takeIf { connected && (until == 0L || elapsedMs < until) }
    }
}

data class IslandState(
    val night: Boolean = false,
    /** 桌面不在前台（当前是桌面以外的全屏应用） */
    val fullscreen: Boolean = false,
    /** 桌面设置页在前台。保留导航数据，只抑制自动展开的导航速览。 */
    val launcherSettings: Boolean = false,
    /** 桌面主题当前强调色 ARGB（跟随桌面颜色主题用） */
    val themeAccent: Long? = null,
    /** 桌面强调色上的文字/图标色 ARGB（由桌面主题按对比度统一算出） */
    val themeOnAccent: Long? = null,
    val media: IslandMedia = IslandMedia(),
    val weather: IslandWeather = IslandWeather(),
    val nav: IslandNav = IslandNav(),
    val plugins: List<IslandPluginPack> = emptyList(),
    val perf: IslandPerf = IslandPerf(),
    val system: IslandSystem = IslandSystem(),
    val car: IslandCar = IslandCar()
)

/** 语音控制导航时的目的地候选（原系统浮层卡片整体收进灵动岛） */
data class IslandNavPickItem(
    val name: String = "",
    val addr: String = "",
    val distM: Int = -1
)

data class IslandNavPick(
    val keyword: String = "",
    val items: List<IslandNavPickItem> = emptyList(),
    val side: Boolean = false,
    val seq: Long = 0L
)

/** 语音助手实时状态：桌面把唤醒/收音/识别/回复全过程推到灵动岛展开页 */
data class IslandVoice(
    val seq: Long = 0L,
    val phase: String = "idle",
    val partial: String = "",
    val text: String = "",
    val reply: String = "",
    val level: Float = 0f,
    val session: Boolean = false,
    /** 本轮回复来自云端 AI 解析；true 时面板角落显示“云端解析” */
    val cloud: Boolean = false,
    /** 本轮实际使用的语音识别服务："cloud_xfyun" / "local_sherpa" / "local_vosk" */
    val asrService: String = "",
    val micReady: Boolean = true,
    val display: String = "",
    val progress: String = ""
) {
    val active: Boolean get() = phase != "idle"

    /** 识别服务展示名，未知/空值返回空串 */
    val asrServiceLabel: String
        get() = when (asrService) {
            "cloud_xfyun" -> "讯飞云端"
            "local_sherpa" -> "Sherpa 本地"
            "local_vosk" -> "Vosk 本地"
            else -> ""
        }
}

/** 桌面推来的灵动岛气泡提示：显示在收起胶囊下方，自动消失，也可手动关闭 */
data class IslandBubbleMessage(
    val id: String,
    val title: String,
    val message: String,
    val pkg: String = "",
    val durationMs: Long = 4600L,
    val createdAt: Long = System.currentTimeMillis(),
    /** 0 普通 / 1 提醒 / 2 重要 / 3 紧急；数值越大越优先展示 */
    val priority: Int = 0
)

/** 桌面推来的临时活动（语音状态、导航转向、其它插件更新） */
data class IslandActivity(
    val key: String,
    val title: String,
    val subtitle: String = "",
    val progress: Float? = null,
    val colorArgb: Long? = null,
    /** 插件包名，用于决定默认图标（语音用麦克风） */
    val pkg: String = "",
    /** 点胶囊时回传给桌面的插件卡 key */
    val cardKey: String? = null,
    val isVoice: Boolean = false,
    val clear: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val durationMs: Long = 3600L
)

object IslandJson {
    private fun optIntOrNull(o: JSONObject, key: String): Int? =
        if (!o.has(key) || o.isNull(key)) null else o.optInt(key)

    private fun optFloatOrNull(o: JSONObject, key: String): Float? =
        if (!o.has(key) || o.isNull(key)) null else o.optDouble(key, 0.0).toFloat()

    private fun optLongOrNull(o: JSONObject, key: String): Long? =
        if (!o.has(key) || o.isNull(key)) null else o.optLong(key)

    fun parseState(raw: String, elapsedNow: Long = SystemClock.elapsedRealtime()): IslandState? {
        if (raw.length > IslandWireLimits.MAX_STATE_JSON_CHARS) return null
        return runCatching {
            val o = JSONObject(raw)
            val receivedAt = elapsedNow
            val m = o.optJSONObject("media") ?: JSONObject()
            val w = o.optJSONObject("weather") ?: JSONObject()
            val n = o.optJSONObject("nav") ?: JSONObject()
            val pf = o.optJSONObject("perf") ?: JSONObject()
            val sys = o.optJSONObject("system") ?: JSONObject()
            val car = o.optJSONObject("car")
            val lyricWindow = ArrayList<IslandLyricLine>()
            m.optJSONArray("lyricWindow")?.let { la ->
                // 单个字段超限只截断该字段，不能让整份状态（媒体/导航/天气）一起失效
                val limit = minOf(la.length(), IslandWireLimits.MAX_LYRIC_WINDOW)
                for (i in 0 until limit) {
                    val lo = la.optJSONObject(i) ?: continue
                    val t = lo.optString("text").take(IslandWireLimits.MAX_MEDIUM_TEXT)
                    if (t.isBlank()) continue
                    lyricWindow += IslandLyricLine(
                        atMs = lo.optLong("at", 0L),
                        text = t,
                        translation = lo.optString("tr").take(IslandWireLimits.MAX_MEDIUM_TEXT)
                    )
                }
            }
            val sources = ArrayList<IslandMediaSource>()
            m.optJSONArray("sources")?.let { sa ->
                val limit = minOf(sa.length(), IslandWireLimits.MAX_SOURCES)
                for (i in 0 until limit) {
                    val so = sa.optJSONObject(i) ?: continue
                    val pkg = so.optString("pkg").trim().take(IslandWireLimits.MAX_SHORT_TEXT)
                    if (pkg.isBlank()) continue
                    sources += IslandMediaSource(
                        pkg = pkg,
                        name = so.optString("name").take(IslandWireLimits.MAX_SHORT_TEXT).ifBlank { pkg }
                    )
                }
            }
            val packs = ArrayList<IslandPluginPack>()
            val arr = o.optJSONArray("plugins") ?: JSONArray()
            val packLimit = minOf(arr.length(), IslandWireLimits.MAX_PLUGIN_PACKS)
            for (i in 0 until packLimit) {
                val po = arr.optJSONObject(i) ?: continue
                val cards = ArrayList<IslandPluginCard>()
                val ca = po.optJSONArray("cards") ?: JSONArray()
                val cardLimit = minOf(ca.length(), IslandWireLimits.MAX_CARDS_PER_PACK)
                for (j in 0 until cardLimit) {
                    val co = ca.optJSONObject(j) ?: continue
                    val buttons = ArrayList<IslandPluginButton>()
                    val ba = co.optJSONArray("buttons")
                    if (ba != null) {
                        val buttonLimit = minOf(ba.length(), IslandWireLimits.MAX_BUTTONS_PER_CARD)
                        for (k in 0 until buttonLimit) {
                            val bo = ba.optJSONObject(k) ?: continue
                            val bid = bo.optString("id").take(IslandWireLimits.MAX_SHORT_TEXT)
                            if (bid.isBlank()) continue
                            buttons += IslandPluginButton(
                                bid,
                                bo.optString("label").take(IslandWireLimits.MAX_SHORT_TEXT).ifBlank { bid }
                            )
                        }
                    }
                    cards += IslandPluginCard(
                        key = co.optString("key").take(IslandWireLimits.MAX_SHORT_TEXT),
                        title = co.optString("title").take(IslandWireLimits.MAX_SHORT_TEXT),
                        value = co.optString("value").take(256),
                        subtitle = co.optString("subtitle").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                        unit = co.optString("unit").take(64),
                        progress = optFloatOrNull(co, "progress"),
                        color = optLongOrNull(co, "color"),
                        badge = co.optString("badge").take(64),
                        link = co.optString("link").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                        buttons = buttons,
                        stale = co.optBoolean("stale", false)
                    )
                }
                val packPkg = po.optString("pkg").take(IslandWireLimits.MAX_SHORT_TEXT)
                val packName = po.optString("name").take(IslandWireLimits.MAX_SHORT_TEXT)
                val pinned = po.optJSONObject("pinned")?.let { pno ->
                    val t = pno.optString("title").take(256)
                    val v = pno.optString("value").take(256)
                    if (t.isBlank() && v.isBlank()) null
                    else IslandPluginPinned(
                        t, v, pno.optString("badge").take(64), packPkg, packName
                    )
                }
                val pinnedList = ArrayList<IslandPluginPinned>()
                po.optJSONArray("pinnedList")?.let { pa ->
                    val pinLimit = minOf(pa.length(), IslandWireLimits.MAX_PINNED_PER_PACK)
                    for (k in 0 until pinLimit) {
                        val pno = pa.optJSONObject(k) ?: continue
                        val t = pno.optString("title").take(256)
                        val v = pno.optString("value").take(256)
                        if (t.isBlank() && v.isBlank()) continue
                        pinnedList += IslandPluginPinned(
                            title = t,
                            value = v,
                            badge = pno.optString("badge").take(64),
                            pkg = pno.optString("pkg").take(IslandWireLimits.MAX_SHORT_TEXT).ifBlank { packPkg },
                            pluginName = pno.optString("pluginName").take(IslandWireLimits.MAX_SHORT_TEXT).ifBlank { packName },
                            cardKey = pno.optString("cardKey").take(IslandWireLimits.MAX_SHORT_TEXT)
                        )
                    }
                }
                if (pinnedList.isEmpty() && pinned != null) pinnedList += pinned
                packs += IslandPluginPack(
                    pkg = packPkg,
                    name = packName,
                    cards = cards,
                    pinned = pinned,
                    pinnedList = pinnedList
                )
            }
            IslandState(
                night = o.optBoolean("night", false),
                fullscreen = o.optBoolean("fullscreen", false),
                launcherSettings = o.optBoolean("launcherSettings", false),
                themeAccent = optLongOrNull(o, "themeAccent"),
                themeOnAccent = optLongOrNull(o, "themeOnAccent"),
                media = IslandMedia(
                    available = m.optBoolean("available", false),
                    pkg = m.optString("pkg").take(IslandWireLimits.MAX_SHORT_TEXT),
                    appName = m.optString("appName").take(IslandWireLimits.MAX_SHORT_TEXT),
                    sources = sources,
                    title = m.optString("title").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                    artist = m.optString("artist").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                    isPlaying = m.optBoolean("isPlaying", false),
                    positionMs = m.optLong("positionMs", 0L).coerceAtLeast(0L),
                    durationMs = m.optLong("durationMs", 0L).coerceAtLeast(0L),
                    lyric = m.optString("lyric").take(IslandWireLimits.MAX_LONG_TEXT),
                    lyricTranslation = m.optString("lyricTranslation").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                    nextLyric = m.optString("nextLyric").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                    lyricWindow = lyricWindow,
                    lyricCurrent = m.optInt("lyricCurrent", -1),
                    hasLyric = m.optBoolean("hasLyric", false),
                    widestLyric = m.optString("widestLyric").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                    lyricKey = m.optString("lyricKey").take(IslandWireLimits.MAX_SHORT_TEXT),
                    coverColor = optLongOrNull(m, "coverColor"),
                    receivedAtElapsedMs = receivedAt
                ),
                weather = IslandWeather(
                    hasData = w.optBoolean("hasData", false),
                    tempC = optIntOrNull(w, "tempC"),
                    text = w.optString("text").take(IslandWireLimits.MAX_SHORT_TEXT),
                    code = optIntOrNull(w, "code"),
                    place = w.optString("place").take(IslandWireLimits.MAX_SHORT_TEXT),
                    humidity = optIntOrNull(w, "humidity"),
                    windDir = w.optString("windDir").take(64),
                    windScale = optIntOrNull(w, "windScale"),
                    aqi = optIntOrNull(w, "aqi"),
                    aqiText = w.optString("aqiText").take(64),
                    day0Max = optIntOrNull(w, "day0Max"),
                    day0Min = optIntOrNull(w, "day0Min"),
                    day1Max = optIntOrNull(w, "day1Max"),
                    day1Min = optIntOrNull(w, "day1Min"),
                    day1Code = optIntOrNull(w, "day1Code"),
                    day2Max = optIntOrNull(w, "day2Max"),
                    day2Min = optIntOrNull(w, "day2Min"),
                    day2Code = optIntOrNull(w, "day2Code")
                ),
                nav = IslandNav(
                    active = n.optBoolean("active", false),
                    ending = n.optBoolean("ending", false),
                    lanesUntil = n.optLong("lanesUntil", 0L),
                    countUntil = n.optLong("countUntil", 0L),
                    measurementAt = n.optLong("measurementAt", 0L),
                    quietLyricsSince = n.optLong("quietLyricsSince", 0L),
                    cruising = n.optBoolean("cruising", false),
                    destination = n.optString("destination").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                    turnIcon = n.optInt("turnIcon", 0).coerceIn(0, 99),
                    turnRoad = n.optString("turnRoad").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                    turnDistanceM = n.optInt("turnDistanceM", -1),
                    nextNextRoad = n.optString("nextNextRoad").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                    nextNextTurnIcon = n.optInt("nextNextTurnIcon", 0).coerceIn(0, 99),
                    roundaboutNum = n.optInt("roundaboutNum", -1).coerceIn(-1, 20),
                    routeRemainMeters = n.optInt("routeRemainMeters", -1).coerceIn(-1, 5_000_000),
                    routeRemainSeconds = n.optInt("routeRemainSeconds", -1).coerceIn(-1, 259_200),
                    routeAllMeters = n.optInt("routeAllMeters", -1).coerceIn(-1, 5_000_000),
                    routeAllSeconds = n.optInt("routeAllSeconds", -1).coerceIn(-1, 259_200),
                    road = n.optString("road").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                    remaining = n.optString("remaining").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                    lanes = run {
                        val list = ArrayList<IslandLane>()
                        val la = n.optJSONArray("lanes")
                        if (la != null) {
                            val limit = minOf(la.length(), 12)
                            for (i in 0 until limit) {
                                val lo = la.optJSONObject(i) ?: continue
                                val icon = lo.optInt("icon", -1)
                                if (icon !in 0..255) continue
                                list += IslandLane(
                                    number = lo.optInt("number", i + 1).coerceIn(0, 99),
                                    icon = icon,
                                    advised = lo.optBoolean("advised", false)
                                )
                            }
                        }
                        list
                    },
                    trafficColor = n.optString("trafficColor").take(16),
                    trafficSeconds = n.optInt("trafficSeconds", -1).coerceIn(-1, 999),
                    trafficUpdatedAt = n.optLong("trafficUpdatedAt", 0L).coerceAtLeast(0L),
                    trafficWaitRound = n.optInt("trafficWaitRound", -1).coerceIn(-1, 99),
                    trafficCongestion = n.optString("trafficCongestion").take(16),
                    trafficRoadUpdatedAt = n.optLong("trafficRoadUpdatedAt", 0L).coerceAtLeast(0L),
                    trafficCongestedMeters = n.optInt("trafficCongestedMeters", -1).coerceIn(-1, 10_000_000),
                    trafficSlowMeters = n.optInt("trafficSlowMeters", -1).coerceIn(-1, 10_000_000),
                    trafficTotalMeters = n.optInt("trafficTotalMeters", -1).coerceIn(-1, 10_000_000),
                    trafficSource = n.optString("trafficSource").take(32),
                    remainTrafficLights = n.optInt("remainTrafficLights", -1).coerceIn(-1, 99),
                    amapBg = n.optBoolean("amapBg", false),
                    limitedSpeed = n.optInt("limitedSpeed", -1).coerceIn(-1, 300),
                    curSpeed = n.optInt("curSpeed", -1).coerceIn(-1, 300),
                    cameraDist = n.optInt("cameraDist", -1).coerceIn(-1, 100_000),
                    cameraSpeed = n.optInt("cameraSpeed", -1).coerceIn(-1, 300),
                    cameraType = n.optInt("cameraType", -1).coerceIn(-1, 10_000),
                    trafficSegments = run {
                        val list = ArrayList<IslandTrafficSegment>()
                        val sa = n.optJSONArray("trafficSegments")
                        if (sa != null) {
                            val limit = minOf(sa.length(), 16)
                            for (i in 0 until limit) {
                                val so = sa.optJSONObject(i) ?: continue
                                val c = so.optString("congestion").take(16)
                                if (c != "clear" && c != "slow" && c != "congested" && c != "severe") continue
                                val dist = so.optInt("distanceM", -1)
                                if (dist <= 0) continue
                                list += IslandTrafficSegment(c, dist.coerceAtMost(10_000_000))
                            }
                        }
                        list
                    }
                ),
                plugins = packs,
                perf = IslandPerf(
                    cpu = pf.optInt("cpu", -1),
                    mem = pf.optInt("mem", -1),
                    gpu = pf.optInt("gpu", -1)
                ),
                system = IslandSystem(
                    volume = sys.optDouble("volume", -1.0).toFloat(),
                    brightness = sys.optDouble("brightness", -1.0).toFloat(),
                    wifiOn = sys.optBoolean("wifiOn", false),
                    wifiConnected = sys.optBoolean("wifiConnected", false),
                    wifiName = sys.optString("wifiName").take(IslandWireLimits.MAX_SHORT_TEXT),
                    btOn = sys.optBoolean("btOn", false),
                    btConnected = sys.optBoolean("btConnected", false),
                    btName = sys.optString("btName").take(IslandWireLimits.MAX_SHORT_TEXT)
                ),
                car = IslandCar(
                    validUntilMs = car?.optLong("validUntilMs", 0L) ?: 0L,
                    speedUntilMs = car?.optLong("speedUntilMs", 0L) ?: 0L,
                    connected = car?.optBoolean("connected", false) ?: false,
                    driving = car?.optBoolean("driving", false) ?: false,
                    speedKph = car?.let { optFloatOrNull(it, "speedKph") }?.coerceIn(0f, 300f),
                    rpm = car?.let { optIntOrNull(it, "rpm") }?.coerceIn(0, 12000),
                    fuelPct = car?.let { optFloatOrNull(it, "fuelPct") }?.takeIf { it in 0f..100f },
                    socPct = car?.let { optFloatOrNull(it, "socPct") }?.takeIf { it in 0f..100f },
                    coolantC = car?.let { optIntOrNull(it, "coolantC") }?.takeIf { it in -40..160 },
                    voltageV = car?.let { optFloatOrNull(it, "voltageV") }?.takeIf { it in 6f..36f }
                )
            )
        }.getOrNull()
    }

    /** 解析随广播 extra 下发的整首歌词数组；空串表示无歌词。 */
    fun parseLyricLines(raw: String?): List<IslandLyricLine> {
        if (raw.isNullOrBlank() || raw.length > IslandWireLimits.MAX_LYRIC_JSON_CHARS) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            require(arr.length() <= IslandWireLimits.MAX_LYRIC_LINES)
            val out = ArrayList<IslandLyricLine>(arr.length())
            for (i in 0 until arr.length()) {
                val lo = arr.optJSONObject(i) ?: continue
                val t = lo.optString("text").take(IslandWireLimits.MAX_MEDIUM_TEXT)
                if (t.isBlank()) continue
                out += IslandLyricLine(
                    atMs = lo.optLong("at", 0L),
                    text = t,
                    translation = lo.optString("tr").take(IslandWireLimits.MAX_MEDIUM_TEXT)
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    /** 解析导航目的地候选广播：visible=false 或空 items 表示关闭候选面板 */
    fun parseNavPick(raw: String?): IslandNavPick? {
        if (raw.isNullOrBlank() || raw.length > IslandWireLimits.MAX_NAV_PICK_JSON_CHARS) return null
        return runCatching {
            val o = JSONObject(raw)
            if (!o.optBoolean("visible", false)) return null
            val arr = o.optJSONArray("items") ?: JSONArray()
            require(arr.length() <= IslandWireLimits.MAX_NAV_ITEMS)
            val list = ArrayList<IslandNavPickItem>(arr.length())
            for (i in 0 until arr.length()) {
                val io = arr.optJSONObject(i) ?: continue
                val name = io.optString("name").take(IslandWireLimits.MAX_SHORT_TEXT)
                if (name.isBlank()) continue
                list += IslandNavPickItem(
                    name = name,
                    addr = io.optString("addr").take(IslandWireLimits.MAX_SHORT_TEXT),
                    distM = io.optInt("dist", -1)
                )
            }
            val side = o.optBoolean("side", false)
            if (list.isEmpty() && !side) return null
            IslandNavPick(
                side = side,
                keyword = o.optString("keyword").take(IslandWireLimits.MAX_SHORT_TEXT),
                items = list,
                seq = o.optLong("seq", System.currentTimeMillis())
            )
        }.getOrNull()
    }

    fun parseVoice(raw: String): IslandVoice? {
        if (raw.length > IslandWireLimits.MAX_VOICE_JSON_CHARS) return null
        return runCatching {
            val o = JSONObject(raw)
            IslandVoice(
                seq = o.optLong("seq", 0L),
                phase = o.optString("phase", "idle").take(32).ifBlank { "idle" },
                partial = o.optString("partial").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                text = o.optString("text").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                reply = o.optString("reply").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                level = o.optDouble("level", 0.0).toFloat().coerceIn(0f, 1f),
                session = o.optBoolean("session", false),
                cloud = o.optBoolean("cloud", false),
                asrService = o.optString("asrService").take(IslandWireLimits.MAX_SHORT_TEXT),
                micReady = o.optBoolean("micReady", true),
                display = o.optString("display").take(16),
                progress = o.optString("progress").take(48)
            )
        }.getOrNull()
    }

    fun parseEvent(raw: String): IslandActivity? {
        if (raw.length > IslandWireLimits.MAX_EVENT_JSON_CHARS) return null
        return runCatching {
            val o = JSONObject(raw)
            IslandActivity(
                key = o.optString("key").take(IslandWireLimits.MAX_SHORT_TEXT),
                title = o.optString("title").take(IslandWireLimits.MAX_SHORT_TEXT),
                subtitle = o.optString("subtitle").take(IslandWireLimits.MAX_MEDIUM_TEXT),
                progress = optFloatOrNull(o, "progress"),
                colorArgb = optLongOrNull(o, "color"),
                pkg = o.optString("pkg").take(IslandWireLimits.MAX_SHORT_TEXT),
                cardKey = o.optString("cardKey").take(IslandWireLimits.MAX_SHORT_TEXT).takeIf { it.isNotBlank() },
                isVoice = o.optBoolean("isVoice", false),
                clear = o.optBoolean("clear", false),
                durationMs = o.optLong("durationMs", if (o.optBoolean("isVoice", false)) 3200L else 3600L)
                    .coerceIn(1L, 30_000L)
            )
        }.getOrNull()
    }

    fun parseBubble(raw: String): IslandBubbleMessage? {
        if (raw.length > IslandWireLimits.MAX_BUBBLE_JSON_CHARS) return null
        return runCatching {
            val o = JSONObject(raw)
            val title = o.optString("title").trim().take(IslandWireLimits.MAX_BUBBLE_TITLE_CHARS)
            val message = o.optString("message").trim().take(IslandWireLimits.MAX_BUBBLE_MESSAGE_CHARS)
            if (title.isBlank() && message.isBlank()) return null
            val id = o.optString("id").trim().take(IslandWireLimits.MAX_SHORT_TEXT)
                .ifBlank { "bubble:${System.currentTimeMillis()}" }
            IslandBubbleMessage(
                id = id,
                title = title,
                message = message,
                pkg = o.optString("pkg").trim().take(IslandWireLimits.MAX_SHORT_TEXT),
                durationMs = o.optLong("durationMs", 4600L).coerceIn(2200L, 8000L),
                priority = o.optInt("priority", 0).coerceIn(0, 3)
            )
        }.getOrNull()
    }
}
