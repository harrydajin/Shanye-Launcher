package com.example.carlauncher.nav

import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.*
import com.example.carlauncher.nav.NavChoiceRules.Action
import com.example.carlauncher.net.CloudAccess
import com.example.carlauncher.plugin.IslandBridge
import com.example.carlauncher.service.NavPickOverlayService
import com.example.carlauncher.util.RootSplit
import com.example.carlauncher.util.RootShell
import com.example.carlauncher.voice.AiVoiceClient
import com.example.carlauncher.voice.VoiceBridge
import com.example.carlauncher.voice.VoiceLinkHub
import kotlinx.coroutines.*

/** 所有状态变更均在主线程。撤销、重新搜索和重新选点都会废弃上一轮回调。 */
object NavPick {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context
    private var search: Job? = null
    private var queryId = 0L
    internal val distanceTopic = com.example.carlauncher.voice.PickDistanceTopic()

    // 台架 logcat 约一分钟即被覆盖。仅保留最近 24 个阶段，不写关键词、坐标和识别文字。
    private fun trace(request: Long, event: String) {
        val line = "${System.currentTimeMillis()} id=$request $event"
        android.util.Log.i("NavPick", line)
        val prefs = app.getSharedPreferences("nav_trace", Context.MODE_PRIVATE)
        val slot = prefs.getInt("next", 0)
        prefs.edit().putString("event$slot", line).putInt("next", (slot + 1) % 24).apply()
    }
    private var timer: Job? = null
    private var expiry: Job? = null
    private var micTimeout: Job? = null
    internal var mic by mutableStateOf(NavMic.IDLE)
        private set
    private var promptId = -1L
    private var tail: Deferred<ByteArray?>? = null
    private var tailId = -1L
    private var countId = -1L
    private var notedLevel = false
    private var spoken by mutableStateOf(false)
    private var mapPackage: String? = null
    /** 只保留本进程内最近三次成功提交的地点名，不落盘也不缓存坐标。 */
    var recent by mutableStateOf<List<String>>(emptyList())
        private set
    fun clearRecent() { recent = emptyList() }

    var visible by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var items by mutableStateOf<List<GeoLookup.Hit>>(emptyList())
        private set
    // 预选只决定高亮和标点。确认出发只接受明确选择过的 selected。
    var focusedIndex by mutableStateOf(-1)
        private set
    internal val focusedItem get() = if (visible && !loading) items.getOrNull(focusedIndex) else null
    var portable by mutableStateOf(false)
        private set
    var estimating by mutableStateOf(false)
        private set
    internal var estimate by mutableStateOf<RoadEstimate?>(null)
        private set
    private var routeWork: Job? = null
    private val navigating get() = NavStateRepo.state.value.active || AmapStatus.ending()
    var planning by mutableStateOf(false)
        private set
    internal var route by mutableStateOf<RoutePreview?>(null)
        private set
    var routeNotice by mutableStateOf("")
        private set
    var manualRoute by mutableStateOf(false)
        private set
    private var describeWhenReady = false
    private var routeConfirm: Job? = null
    val showingRoute get() = portable || planning || route != null
    var selected by mutableStateOf<GeoLookup.Hit?>(null)
        private set
    var preview by mutableStateOf(false)
        private set
    var seconds by mutableStateOf(0)
        private set
    // 候选列表只会自动预览路线。seconds 专用于地点核对页手动开启的出发倒计时。
    var routeSeconds by mutableIntStateOf(0)
        private set
    internal val counting get() = routeSeconds > 0 || seconds > 0
    var page by mutableStateOf(0)
        private set
    var hint by mutableStateOf("")
        private set
    var showAddress by mutableStateOf(false)
        private set
    var routeFailed by mutableStateOf(false)
        private set
    var failure by mutableStateOf<GeoLookup.Failure?>(null)
        private set
    var feedback by mutableStateOf("")
        private set
    private var feedbackId = -1L
    val canCount get() = RootShell.isKnownRooted() && !showingRoute && preview && spoken && selected != null && !routeFailed
    val pageLabel get() = if (items.isEmpty()) "查找地点" else
        "选择目的地 · ${page * PAGE_SIZE + 1}–${minOf(items.size, (page + 1) * PAGE_SIZE)} / ${items.size}"
    private fun emptyCue() = when (failure) {
        GeoLookup.Failure.AUTH -> NavCue("请在云端服务中检查登录状态", "service_unavailable")
        GeoLookup.Failure.CONFIG -> NavCue("请检查地点搜索配置", "service_unavailable")
        GeoLookup.Failure.NETWORK -> NavCue("网络连接失败，请重试", "service_unavailable")
        GeoLookup.Failure.SERVICE -> NavCue("地点服务暂不可用，请重试", "service_unavailable")
        null -> NavCue.empty
    }
    const val PAGE_SIZE = 3
    val pages get() = (items.size + PAGE_SIZE - 1) / PAGE_SIZE

    fun begin(ctx: Context, keyword: String) {
        com.example.carlauncher.scene.SceneHabits.cancel()
        app = ctx.applicationContext
        dismiss()
        query = keyword.trim().take(80)
        if (query.isBlank() || !NavEngine.hasAny(app)) {
            VoiceLinkHub.navPrompt(app, if (query.isBlank()) "请告诉我目的地" else "请先安装地图应用", true)
            return
        }
        val request = ++queryId
        trace(request, "start chars=${query.length}")
        // 语音与点按图标一样，属于用户明确启动地图。不要被开机静默守护退回桌面。
        com.example.carlauncher.util.UserLaunch.mark()
        if (CloudAccess.blockedMessage(app) != null ||
            com.example.carlauncher.net.AppEndpoints.geoBase(app).isBlank()) {
            explainFallback("geo", "要使用山野语音选点，请在桌面「设置 → 云端服务」配置地理查询")
            return fallback()
        }
        if (!android.provider.Settings.canDrawOverlays(app)) {
            explainFallback("overlay", "要使用语音选点，请在「设置 → 常用 → 首次设置与权限」给山野桌面开启悬浮窗")
            return fallback()
        }
        visible = true
        loading = true
        status("查找中")
        if (!NavPickOverlayService.start(app)) return fallback()
        VoiceLinkHub.acknowledgeNavSearch(app)
        val term = query
        // 与地点查询并行准备地名，只放在本次选点会话中。未查到结果时不会播放它。
        prepareTail(term)
        val started = android.os.SystemClock.elapsedRealtime()
        search = scope.launch {
            val result = NavSearch.find { attempt ->
                val response = withContext(Dispatchers.IO) {
                    try {
                        GeoLookup.lookupList(term, limit = 5, retry = attempt > 1)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        GeoLookup.Results(failure = GeoLookup.Failure.SERVICE)
                    }
                }
                trace(request, "try=$attempt hits=${response.hits.size} error=${response.failure ?: "-"} ms=${android.os.SystemClock.elapsedRealtime() - started}")
                response
            }
            if (request != queryId || !visible) return@launch
            failure = result.failure
            items = result.hits
            loading = false
            trace(request, "shown=${items.size} error=${failure ?: "-"}")
            if (items.isEmpty()) {
                status(if (failure == null) "换个地名" else "请重试")
                prompt(emptyCue())
            } else showPage(0, NavCue.found(term))
        }
        NavEngine.showMap(app)
    }

    var actionNote by mutableStateOf("")
        private set

    internal fun reportBatch(batch: com.example.carlauncher.voice.VoiceBatch) {
        if (!visible) return
        val request = queryId
        actionNote = "正在核对操作结果"
        batch.verify(app, { visible && request == queryId }) { result ->
            actionNote = result
            scope.launch {
                delay(4800L)
                if (request == queryId) actionNote = ""
            }
        }
    }

    private fun explainFallback(key: String, text: String) {
        val p = app.getSharedPreferences("nav_guidance", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - p.getLong(key,0L) in 0L until 86400000L) return
        android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_LONG).show()
        p.edit().putLong(key, now).apply()
    }

    fun fallback() {
        trace(queryId, "fallback")
        val ok = runCatching { NavEngine.searchByKeyword(app, query) }.getOrDefault(false)
        if (!ok && visible) {
            status("请重试")
            prompt(NavCue("地图搜索暂时不可用", "reply_fail"))
            return
        }
        dismiss()
        VoiceLinkHub.navPrompt(app, if (ok) "请在地图上选择目的地" else "地图搜索暂时不可用", true)
    }

    private fun status(label: String) {
        IslandBridge.pushNavPick(app, label)
        expiry?.cancel()
        expiry = scope.launch {
            delay(45000L)
            VoiceLinkHub.cancel(app, "选点超时")
        }
    }

    private fun prepareTail(text: String) {
        clearTail()
        if (!VoiceBridge.supportsNavClips(app)) return
        tail = scope.async(Dispatchers.IO) {
            runCatching { AiVoiceClient.synthesizeSpeech(app, text) }.getOrNull()
        }
    }

    private fun clearTail() {
        tailId = -1L
        tail?.cancel()
        tail = null
    }

    private fun prompt(cue: NavCue) {
        pause()
        spoken = false
        feedback = ""
        feedbackId = -1L
        trace(queryId, "cue=${cue.clip}")
        hint = cue.text
        cancelPendingMic()
        updateMic(NavMic.REPLY)
        if (cue.tail == null) clearTail()
        promptId = VoiceLinkHub.navPrompt(app, cue.text, clip = cue.clip.takeIf { it.isNotBlank() })
        if (cue.tail != null) tailId = promptId
    }

    /** 前半句起播回调同时表明语音端接收器已经就绪。换页、重搜、取消后旧地名失效。 */
    fun onSpeaking(id: Long) {
        if (!visible || id != promptId || id != tailId) return
        val pending = tail ?: return
        scope.launch {
            val audio = pending.await()
            if (visible && id == promptId && id == tailId && pending === tail) {
                VoiceBridge.sendNavTail(app, id, audio)
                clearTail()
            }
        }
    }

    internal fun keepCountOnBegin(session: Boolean, done: Boolean, id: Long) =
        NavCountdown.keepOnBegin(session, routeSeconds, done && seconds > 0 && id == countId)

    internal fun micLevel(level: Float) {
        micAudio()
        if (NavCountdown.stopOnLevel(seconds, level)) pause()
        if (routeSeconds > 0 && !notedLevel && level > 0.30f) {
            notedLevel = true
            android.util.Log.i("NavPick", "route countdown ignored level left=$routeSeconds")
        }
    }

    private fun updateMic(value: NavMic) {
        micTimeout?.cancel()
        micTimeout = null
        mic = value
    }

    internal fun micOpening() {
        if (visible) updateMic(NavMic.STARTING)
    }

    internal fun micAudio() {
        if (!visible || mic.onAudio() == mic) return
        updateMic(NavMic.LISTENING)
        if (seconds == 0) status(if (selected == null) "选地点" else "确认地点")
    }

    internal fun micClosed() {
        if (visible) updateMic(mic.onEnd())
    }

    private fun cancelPendingMic() {
        if (mic == NavMic.REQUESTED) runCatching { VoiceBridge.stopListening(app) }
    }

    fun resumeVoice() {
        if (!visible || loading || seconds > 0 || mic !in listOf(NavMic.IDLE, NavMic.UNAVAILABLE)) return
        if (routeSeconds > 0) pause()
        status(if (selected == null) "选地点" else "确认地点")
        updateMic(NavMic.REQUESTED)
        val request = android.content.Intent("com.shanoye.voice.NAV_LISTEN").setPackage(VoiceBridge.VOICE_PKG)
            .putExtra("requestedAt", android.os.SystemClock.elapsedRealtime())
        if (runCatching { app.sendBroadcast(request) }.isFailure) {
            updateMic(NavMic.UNAVAILABLE)
            return
        }
        micTimeout = scope.launch {
            delay(3500L)
            if (visible && mic == NavMic.REQUESTED) {
                updateMic(NavMic.UNAVAILABLE)
                VoiceBridge.stopListening(app)
            }
        }
    }

    fun temporaryReply(id: Long, text: String) {
        if (!visible || promptId == id) return
        feedbackId = id
        feedback = text
        updateMic(NavMic.REPLY)
        status(if (selected == null) "选地点" else "待确认")
    }

    fun onSpoken(id: Long, started: Boolean) {
        if (visible && id == feedbackId) {
            if (mic == NavMic.REPLY) updateMic(NavMic.IDLE)
            scope.launch {
                delay(3000)
                if (feedbackId == id) feedback = ""
            }
        }
        if (!visible || id != promptId) return
        if (id == tailId) clearTail()
        spoken = started
        if (mic == NavMic.REPLY) updateMic(NavMic.IDLE)
    }

    private fun showPage(index: Int, cue: NavCue) {
        if (!visible || items.isEmpty()) return
        showAddress = false
        routeFailed = false
        val oldFocus = focusedIndex
        clearRoute()
        selected = null
        preview = false
        page = index.coerceIn(0, pages - 1)
        prompt(cue)
        val first = page * PAGE_SIZE
        val keepFocus = cue == NavCue.back || cue.clip == "pick_read"
        val indexOnPage = oldFocus.takeIf { keepFocus && it in first until first + PAGE_SIZE && it in items.indices }
        preselect(indexOnPage ?: first)
    }

    fun listPage(index: Int) {
        showPage(index, when {
            selected != null || index == page -> NavCue.back
            index > page -> NavCue.next
            else -> NavCue.previous
        })
    }

    fun readPage() {
        if (!visible || items.isEmpty() || selected != null) return
        val start = page * PAGE_SIZE
        val cue = NavCue.readPage(items.drop(start).take(PAGE_SIZE).map { it.name }, start)
        prepareTail(requireNotNull(cue.tail))
        showPage(page, cue)
    }

    private val previewGate = AmapPreviewGate()

    internal fun preselect(index: Int, cue: NavCue? = null) {
        val target = items.getOrNull(index) ?: return
        if (!visible || loading) return
        if (showingRoute || selected != null) previewGate.reset()
        clearRoute()
        selected = null
        preview = false
        routeFailed = false
        showAddress = false
        page = index / PAGE_SIZE
        focusedIndex = index
        status("选地点")
        if (cue != null) prompt(cue)
        else if (feedbackId >= 0) {
            feedbackId = -1
            feedback = ""
        }
        if (!NavStateRepo.state.value.active && !AmapStatus.ending()) {
            previewGate.send(queryId.toLong(), index, android.os.SystemClock.elapsedRealtime()) {
                NavEngine.preview(app, target)
            }
        }
    }

    private fun clearRoute(resetMap: Boolean = true) {
        distanceTopic.clear()
        pause()
        describeWhenReady = false
        manualRoute = false
        routeWork?.cancel()
        routeWork = null
        portable = false
        estimating = false
        estimate = null
        AmapRoutePreview.close(resetMap)
        planning = false
        route = null
        routeNotice = ""
    }

    /** 语音明确选中一项才计时。默认高亮、触摸、问距离、仅预选都不启动。 */
    internal fun selectByVoice(item: GeoLookup.Hit) {
        val index = items.indexOfFirst { it === item }
        if (!visible || loading || index < 0) return
        preselect(index, NavCue.acknowledge)
        val request = queryId
        fun stillHere() = visible && queryId == request && selected == null && !showingRoute &&
            focusedIndex == index && focusedItem === item &&
            !NavStateRepo.state.value.active && !AmapStatus.ending()
        if (!stillHere()) return
        val pkg = currentMapPackage() ?: return
        countId = promptId
        notedLevel = false
        trace(request, "route countdown index=$index")
        timer = scope.launch {
            val ready = NavCountdown.await(android.os.SystemClock::elapsedRealtime, valid = {
                stillHere() && currentMapPackage() == pkg && app.getSystemService(PowerManager::class.java).isInteractive
            }, tick = { routeSeconds = it })
            if (!ready || !stillHere()) {
                pause("preview_guard")
                if (visible && request == queryId && focusedItem === item && selected == null)
                    routeNotice = "自动预览已暂停，请手动确认路线"
                return@launch
            }
            routeSeconds = 0
            trace(request, "route countdown elapsed index=$index")
            confirmRoute(index)
        }
    }

    /** 将当前页的高亮项带到路线页。出发仍需单独确认。 */
    fun confirmRoute(index: Int) {
        if (!visible || loading || index != focusedIndex || index / PAGE_SIZE != page) return
        seeRoute(index)
    }

    fun seeRoute(index: Int = focusedIndex, describe: Boolean = false) {
        val item = items.getOrNull(index) ?: return
        if (!visible || loading) return
        if (showingRoute && index == focusedIndex) {
            prompt(NavCue("请说确认出发，或重新选择。", ""))
            return
        }
        if (navigating) {
            routeMessage("请先结束当前导航，再确认新路线")
            return
        }
        pause()
        clearRoute()
        selected = item
        page = index / PAGE_SIZE
        focusedIndex = index
        mapPackage = currentMapPackage()
        preview = false
        planning = true
        routeFailed = false
        showAddress = false
        status("算路中")
        describeWhenReady = describe
        // 只有验证过的前台高德版本可以调用带自动出发倒计时的私有协议。
        // 其他地图通过侧卡预览，不请求 su，不向地图发送算路指令。
        if (!RootShell.isKnownRooted() || !AmapRoutePreview.supported(app)) {
            openPortable(item)
            return
        }
        prompt(NavCue.preview)
        routeWork = scope.launch {
            val foreground = withContext(Dispatchers.IO) { runCatching { RootSplit.currentForeground(app) }.getOrNull() }
            if (!visible || !planning || selected !== item) return@launch
            routeWork = null
            if (mapPackage == null || foreground != mapPackage || !AmapRoutePreview.start(app, item)) {
                routeUnavailable(item)
            }
        }
    }

    private fun currentMapPackage() = NavEngine.current(app)?.let { NavEngine.pkgOf(app, it) }

    private fun openPortable(item: GeoLookup.Hit) {
        if (selected !== item || !visible) return
        clearRoute()
        portable = true
        status("核对路线")
        prompt(NavCue.selected)
    }

    /** 每次请求单独授权。取消、换点和重搜会丢弃旧请求，绝不沿用上一个地点的结果。 */
    fun requestEstimate() {
        val target = selected ?: return
        if (!visible || !portable) return
        if (navigating) return routeMessage("请先结束当前导航")
        if (estimating) return prompt(NavCue("正在规划路线，请稍候", ""))
        pause()
        val request = queryId
        estimate = null
        estimating = true
        routeNotice = ""
        status("路线预览")
        prompt(NavCue.acknowledge)
        routeWork = scope.launch {
            val (hasFix, result) = withContext(Dispatchers.IO) {
                val start = RoadEstimate.origin(app)
                ensureActive()
                (start != null) to start?.let { runCatching { GeoLookup.drive(it, target) }.getOrNull() }
            }
            if (request != queryId || !visible || !portable || selected !== target) return@launch
            routeWork = null
            estimating = false
            if (navigating) return@launch routeMessage("请先结束当前导航")
            estimate = result
            if (result != null) {
                status("看路线")
                prompt(NavCue("预计" + result.info.travel + "，请确认出发。", ""))
            } else routeMessage(if (!hasFix) "未获定位，请检查定位权限或确认出发后由地图规划" else "预览暂不可用，可确认出发后由地图规划")
        }
    }

    internal fun routeReady(item: GeoLookup.Hit, value: RoutePreview) {
        if (!visible || !planning || selected !== item) return
        route = value
        planning = false
        status("看路线")
        if (describeWhenReady) prompt(NavCue("预计${value.travel}。", ""))
        describeWhenReady = false
    }

    internal fun mapChanged() {
        if (route == null) return
        manualRoute = true
        routeConfirm?.cancel()
        routeNotice = ""
    }

    private fun routeMessage(text: String) {
        status("看路线")
        routeNotice = text
        prompt(NavCue(text, ""))
    }

    /** 优先于云端问答与地点编号解析。未确认的候选永远不能在这里发车。 */
    internal fun routeDialogue(text: String): Boolean {
        val item = focusedItem ?: return false
        val duration = RouteDialogue.travel(text)
        if (!showingRoute) {
            if (!duration || NavStateRepo.state.value.active) return false
            seeRoute(describe = true)
            return true
        }
        val change = RouteDialogue.destinationIndex(text)
        if (change != null) {
            if (change in items.indices) preselect(change, NavCue.preview) else prompt(NavCue.number)
            return true
        }
        if (portable) {
            val command = com.example.carshared.SpokenControls.clean(text)
            val path = RouteDialogue.path(text, 1, 1)
            val result = estimate
            when {
                command in setOf("在线预览", "在线预览路线", "允许在线预览", "允许本次预览") -> requestEstimate()
                duration || RouteDialogue.mileage(text) || path != null || command == "重新规划路线" -> when {
                    estimating -> prompt(NavCue("正在规划路线，请稍候", ""))
                    path != null && path != 1 -> routeMessage("仅提供一条参考路线，可在地图里切换")
                    result == null || command == "重新规划路线" -> routeMessage("说“在线预览”可将起终点发给地理服务和高德")
                    else -> prompt(NavCue("预计" + result.info.travel + "，请确认出发。", ""))
                }
                else -> return false
            }
            return true
        }
        val current = route
        val total = AmapRoutePreview.pending?.result?.size ?: 0
        val path = RouteDialogue.path(text, current?.number ?: 1, total)
        val replan = com.example.carshared.SpokenControls.clean(text) == "重新规划路线"
        if (path == null && !duration && !RouteDialogue.mileage(text) && !replan) return false
        when {
            current == null -> {
                describeWhenReady = duration || RouteDialogue.mileage(text)
                prompt(NavCue("正在算路，请稍候", "pick_wait"))
            }
            replan -> {
                clearRoute(false)
                seeRoute()
            }
            manualRoute -> routeMessage("请在高德中核对手选路线")
            path == null -> {
                routeNotice = ""
                status("看路线")
                prompt(NavCue("路线${current.number}，${current.travel}。", ""))
            }
            path !in 1..total -> routeMessage("当前有${total}条路线，请重新选择")
            else -> {
                routeConfirm?.cancel()
                val value = AmapRoutePreview.select(item, path, false)
                if (value == null) routeMessage("请在高德中选择路线")
                else {
                    route = value
                    routeNotice = ""
                    trace(queryId, "preview path=$path")
                    status("看路线")
                    prompt(NavCue.preview)
                }
            }
        }
        return true
    }

    internal fun routeUnavailable(item: GeoLookup.Hit) {
        if (!visible || items.none { it === item }) return
        if (selected !== item) return
        if (!navigating) return openPortable(item)
        clearRoute()
        routeMessage("导航中，暂不切换路线")
    }

    internal fun onMapStarted() {
        if (!visible || !showingRoute) return
        clearRoute(resetMap = false)
        VoiceLinkHub.cancel(app, "高德已开始引导")
    }

    private fun choose(item: GeoLookup.Hit) {
        if (!visible || items.none { it === item }) return
        clearRoute()
        focusedIndex = items.indexOf(item)
        showAddress = false
        routeFailed = false
        selected = item
        page = items.indexOf(item) / PAGE_SIZE
        // 先播固定句，地图切屏、预览和地址渲染不在声音的等待路径上。
        prompt(NavCue.selected)
        status("确认地点")
        val map = NavEngine.current(app)
        mapPackage = map?.let { NavEngine.pkgOf(app, it) }
        preview = NavEngine.preview(app, item)
    }

    fun showAgain() {
        val target = selected ?: return
        if (showingRoute) {
            clearRoute()
            preview = true
        }
        if (!preview) {
            prompt(NavCue.clarify)
            return
        }
        prompt(NavCue.preview)
        status("确认地点")
        preview = NavEngine.preview(app, target)
    }

    fun address(expand: Boolean, byVoice: Boolean = false) {
        val point = selected ?: return
        if (!visible) return
        if (showingRoute) {
            clearRoute()
            preview = NavEngine.preview(app, point)
        }
        pause()
        showAddress = expand
        status("确认地点")
        if (byVoice) prompt(when {
            point.addr.isBlank() -> NavCue("暂无详细地址", "query_fail")
            !expand -> NavCue.wait
            else -> NavCue.preview
        })
        // 地图可能已自动回到车位。用户明确要求核对时再刷新标点。
        if (expand && preview) preview = NavEngine.preview(app, point)
    }

    fun pauseByUser() {
        if (counting) prompt(NavCue.paused)
    }

    fun pause(reason: String = "interaction") {
        if (routeSeconds > 0) trace(queryId, "route countdown stopped left=$routeSeconds cause=$reason")
        routeConfirm?.cancel()
        routeConfirm = null
        if (visible && counting) status(if (routeSeconds > 0) "选地点" else "待确认")
        countId = -1L
        routeSeconds = 0
        timer?.cancel()
        timer = null
        seconds = 0
    }

    private suspend fun waitForCount(pkg: String, current: () -> Boolean, tick: (Int) -> Unit): Boolean =
        NavCountdown.await(android.os.SystemClock::elapsedRealtime, valid = {
            val foreground = withContext(Dispatchers.IO) { runCatching { RootSplit.currentForeground(app) }.getOrNull() }
            val blocked = when {
                foreground == null -> "unknown_foreground"
                foreground != pkg -> "map_background"
                !app.getSystemService(PowerManager::class.java).isInteractive -> "screen_off"
                !current() -> "selection_changed"
                else -> null
            }
            if (blocked != null && routeSeconds > 0) trace(queryId, "route countdown guard=$blocked")
            blocked == null
        }, tick = tick)

    /** 单次主动开启。地图失去前台、触屏或插话时停止，不自动恢复。 */
    fun countdown() {
        if (!visible || !canCount || seconds > 0) return
        val pkg = mapPackage ?: return
        val target = selected ?: return
        // 高德会自行回到车位，倒计时前再定位一次，绝不把路线请求当预览。
        preview = NavEngine.preview(app, target)
        if (!preview) {
            prompt(NavCue.clarify)
            return
        }
        showAddress = false
        prompt(NavCue.count)
        countId = promptId
        status("待出发")
        timer = scope.launch {
            val ready = waitForCount(pkg, { visible && selected === target && !showingRoute }) { seconds = it }
            if (ready) confirm()
            else {
                pause()
                hint = "无法确认地图在前台，请手动确认"
                status("确认地点")
            }
        }
    }

    fun confirm() {
        val item = selected ?: return
        if (!visible || routeConfirm?.isActive == true) return
        if (navigating) return routeMessage("请先结束当前导航")
        if (planning) {
            prompt(NavCue("正在规划路线，请稍候", "pick_wait"))
            return
        }
        if (mapPackage == null || currentMapPackage() != mapPackage) {
            choose(item)
            return
        }
        pause()
        val path = route
        if (path != null) {
            if (manualRoute) return routeMessage("请在高德中开始导航")
            val req = AmapRoutePreview.pending
            routeConfirm = scope.launch {
                val foreground = withContext(Dispatchers.IO) { runCatching { RootSplit.currentForeground(app) }.getOrNull() }
                if (!visible || selected !== item || route !== path || req !== AmapRoutePreview.pending || manualRoute) return@launch
                routeConfirm = null
                if (foreground != mapPackage || AmapRoutePreview.select(item, path.number, true) == null) {
                    routeMessage("请回到高德核对路线")
                    return@launch
                }
                clearRoute(resetMap = false)
                submitted(item, true)
            }
            return
        }
        submitted(item, runCatching { NavEngine.routeTo(app, item.lat, item.lon, item.name) }.getOrDefault(false))
    }

    private fun submitted(item: GeoLookup.Hit, ok: Boolean) {
        trace(queryId, "submit=$ok")
        if (!ok) {
            routeFailed = true
            if (portable) routeNotice = "路线未提交，请重试或重新选择"
            status("路线未提交")
            prompt(NavCue.retry)
            return
        }
        if (NavEngine.current(app) == NavApp.AMAP_AUTO) AmapStatus.routeSubmitted()
        recent = (listOf(item.name) + recent).distinct().take(3)
        // 先切到短反馈，再撤侧卡。不能让上一帧“正在识别/确认地点”抢先撑开语音面板。
        VoiceLinkHub.navPrompt(app, NavCue.sent.text, true, NavCue.sent.clip)
        dismiss()
    }

    fun dismiss() {
        if (!visible) return
        trace(queryId, "dismiss loading=$loading")
        visible = false
        actionNote = ""
        clearRoute()
        focusedIndex = -1
        cancelPendingMic()
        updateMic(NavMic.IDLE)
        search?.cancel()
        clearTail()
        countId = -1L
        expiry?.cancel()
        pause()
        loading = false
        preview = false
        spoken = false
        selected = null
        items = emptyList()
        feedbackId = -1L
        feedback = ""
        failure = null
        showAddress = false
        routeFailed = false
        page = 0
        hint = ""
        promptId = -1L
        IslandBridge.clearNavPick(app)
    }

    fun cancel() {
        if (!visible) return
        VoiceLinkHub.navPrompt(app, NavCue.cancel.text, true, NavCue.cancel.clip)
        dismiss()
    }

    fun consume(text: String): Boolean {
        if (!visible) return false
        pause()
        val choice = NavChoiceRules.parse(text, items.map { NavChoiceRules.Place(it.name, it.addr, it.dist) }, selected != null, focusedIndex, page, PAGE_SIZE, routeView = showingRoute)
        when (choice.action) {
            Action.CANCEL -> {
                if (NavChoiceRules.stopGuidance(text, navigating)) {
                    dismiss()
                    return false // 交由 VoiceIntent 结束已在运行的引导。
                }
                cancel()
            }
            Action.REPLACE -> { dismiss(); return false }
            Action.OTHER -> {
                status(if (selected == null) "选地点" else "待确认")
                return false
            }
            Action.MAP -> fallback()
            Action.ADDRESS -> address(!text.contains("收起"), true)
            Action.COUNTDOWN -> if (canCount) countdown() else prompt(NavCue.clarify)
            Action.SEARCH -> begin(app, choice.query.ifBlank { query })
            Action.WAIT -> { status(if (selected != null) "等你确认" else "等你选择"); prompt(NavCue.wait) }
            else -> when {
                loading -> hint = "正在查找地点"
                items.isEmpty() -> prompt(emptyCue())
                else -> when (choice.action) {
                    Action.SELECT -> selectByVoice(items[choice.index])
                    Action.PRESELECT -> preselect(choice.index, NavCue.preview)
                    Action.CONFIRM_ROUTE -> confirmRoute(choice.index)
                    Action.ROUTE -> seeRoute(choice.index)
                    Action.BACK -> listPage(page)
                    Action.CONFIRM -> confirm()
                    Action.PREVIEW -> showAgain()
                    Action.NEXT -> if (pages > 1) showPage((page + 1) % pages, NavCue.next) else prompt(NavCue.singlePage)
                    Action.PREVIOUS -> showPage(if (page > 0) page - 1 else pages - 1, NavCue.previous)
                    Action.REPEAT -> when {
                        portable -> prompt(NavCue(estimate?.info?.travel ?: "请核对目的地，说确认出发或重选", ""))
                        showingRoute -> prompt(NavCue(route?.summary ?: "正在规划路线", ""))
                        else -> selected?.let { choose(it) } ?: readPage()
                    }
                    Action.NO_FIX -> prompt(NavCue.noDistance)
                    else -> prompt(if (selected != null) NavCue.clarify else NavCue.number)
                }
            }
        }
        return true
    }
}
