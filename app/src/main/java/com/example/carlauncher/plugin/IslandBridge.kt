package com.example.carlauncher.plugin

import com.shanoye.uikit.DrivingSamples
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.compose.ui.graphics.luminance
import androidx.core.content.ContextCompat
import androidx.compose.ui.graphics.toArgb
import com.example.carlauncher.data.AppPanes
import com.example.carlauncher.data.AppRepository
import com.example.carlauncher.data.CarBt
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.data.SystemStatus
import com.example.carlauncher.data.UsbStorage
import com.example.carlauncher.data.WeatherRepo
import com.example.carlauncher.music.MusicApp
import com.example.carlauncher.music.MusicEngine
import com.example.carlauncher.music.QQMusicCarLink
import com.example.carlauncher.music.UsbPlayer
import com.example.carlauncher.nav.AmapBgWatch
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.nav.NavText
import com.example.carlauncher.nav.TrafficRepo
import com.example.carlauncher.theme.currentTokens
import com.example.carlauncher.ui.components.FrostedBackdrop
import com.example.carlauncher.util.RootShell
import com.example.carlauncher.util.SysLoadHub
import com.example.carlauncher.util.SyuAudio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.example.carlauncher.ui.components.FrostedBackdropFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 桌面侧的灵动岛数据桥。
 *
 * 灵动岛本身是独立插件（com.shanoye.island），桌面不渲染它的界面、不存它的配置；
 * 这里只负责把桌面已有的媒体 / 天气 / 导航 / 插件动态推给它，并代它执行
 * 播放控制、打开音乐、点击组件等动作，避免插件重复申请权限或重复实现一套采集逻辑。
 *
 * 订阅协议：插件启动后每 3.5 秒发一次 ISLAND_HELLO，桌面在 15 秒有效期内
 * 每 ~700ms 推一次 ISLAND_STATE（有变化才推）；插件停止心跳后自动收手并 unwatch 媒体。
 */
object IslandBridge {
    private const val TAG = "IslandBridge"
    private const val PLUGIN_PKG = "com.shanoye.island"

    const val ACTION_PANEL_DOWN = "com.example.carlauncher.ISLAND_PANEL_DOWN"
    const val ACTION_HELLO = "com.example.carlauncher.ISLAND_HELLO"
    const val ACTION_CMD = "com.example.carlauncher.ISLAND_ACTION"
    const val ACTION_STATE = "com.example.carlauncher.ISLAND_STATE"
    const val ACTION_EVENT = "com.example.carlauncher.ISLAND_EVENT"
    const val ACTION_BACKDROP = "com.example.carlauncher.ISLAND_BACKDROP"
    const val ACTION_NAV_PICK = "com.example.carlauncher.ISLAND_NAV_PICK"
    const val ACTION_BUBBLE = "com.example.carlauncher.ISLAND_BUBBLE"
    const val ACTION_HOST_VERB = "com.example.carlauncher.ISLAND_HOST_VERB"

    const val VERB_COLLAPSE = "collapse"
    const val VERB_EXPAND = "expand"
    const val VERB_PIN_ON = "pin_on"
    const val VERB_PIN_OFF = "pin_off"
    const val VERB_LYRICS_ON = "lyrics_on"
    const val VERB_LYRICS_OFF = "lyrics_off"

    private const val SUBSCRIBE_TIMEOUT_MS = 15_000L
    private const val TICK_MS = 700L
    private const val IDLE_TICK_MS = 1800L
    private const val SYSTEM_POLL_MS = 1500L
    private const val BACKDROP_POLL_MS = 40L
    private const val BACKDROP_INTERVAL_MS = 150L
    private const val BACKDROP_COLLAPSED_INTERVAL_MS = 320L

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** 与灵动岛之间的协议版本/会话/序号状态 */
    private val dispatch = HostDispatchState()
    private val positionThrottle = IslandPositionThrottle()

    private var appCtx: Context? = null
    private var active = false
    private var lastEnsureStartAt = 0L
    private var lastSystemPollAt = 0L
    private var cachedSystemJson: JSONObject? = null
    private var cachedWidestKey = ""
    private var cachedWidest = ""
    @Volatile
    var pushCount: Long = 0L
        private set
    @Volatile
    var skipCount: Long = 0L
        private set
    private val _pluginActive = MutableStateFlow(false)
    /** 灵动岛插件是否在线订阅；桌面状态栏据此把日期/天气/负载读数让给灵动岛 */
    val pluginActive: StateFlow<Boolean> = _pluginActive.asStateFlow()
    private var activeUntil = 0L
    private var lastHelloAt = 0L
    private var mediaWatched = false
    private var lastStableJson = ""
    private var lastSentArtKey = ""
    private var lastSentAppKey = "\u0000"
    private var lastSentLyricKey = ""
    private var preparedArtKey = ""
    private var artPreparingKey = ""
    private var preparedArtBytes: ByteArray? = null
    private var preparedCoverColor: Long? = null
    private var artPrepareJob: Job? = null
    private var cachedAppPkg = "\u0000"
    private var cachedAppName = ""
    private var cachedAppIcon: ByteArray? = null
    private var appMetaJob: Job? = null
    private var appMetaLoadingPkg = ""
    private var eventJob: Job? = null
    private var nightJob: Job? = null
    private var sourcesJob: Job? = null
    /** 灵动岛媒体页「切换音源」用的已安装音乐应用缓存（后台刷新，不在推送主线程查包） */
    @Volatile private var cachedMusicSources: List<MusicApp> = emptyList()
    @Volatile private var night = false
    private var backdropWanted = false
    private var backdropExpanded = true
    private var backdropIntervalMs = BACKDROP_INTERVAL_MS
    private var backdropJob: Job? = null
    private var lastBackdropFrame: FrostedBackdropFrame? = null
    private var lastBackdropDark = -1f
    private var lastBackdropSentAt = 0L
    /** 灵动岛尚未就绪（开机早期）时暂存气泡，等 HELLO 表明支持 bubble 能力后补发 */
    private data class PendingBubble(
        val id: String,
        val title: String,
        val message: String,
        val pkg: String,
        val durationMs: Long,
        val queuedAt: Long,
        val priority: Int
    )
    private val pendingBubbles = ArrayDeque<PendingBubble>()
    private var islandSupportsBubble = false

    private val hostInstanceId = java.util.UUID.randomUUID().toString()

    internal fun canSendToPeer(): Boolean = dispatch.peerCompatible

    /**
     * 给下行广播补齐信封：Intent extras 用于接收侧在解析 JSON 前做门卫校验，
     * JSON 根字段用于日志/诊断与旧版接收端兼容（未知字段会被忽略）。
     */
    internal fun decorateOutgoing(intent: Intent, kind: IslandMessageKind, payload: JSONObject? = null): Boolean {
        if (!dispatch.peerCompatible) return false
        val session = dispatch.session
        // 还没收到新版 HELLO（对端是旧版灵动岛，或桌面刚重启、心跳尚未到）：按 legacy 直接发，避免被会话校验误拒
        if (session.isBlank()) return true
        val seq = dispatch.nextOutgoingSeq(kind)
        intent.putExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION, IslandWireProtocol.VERSION)
        intent.putExtra(IslandWireProtocol.EXTRA_SESSION, session)
        intent.putExtra(IslandWireProtocol.EXTRA_MSG_SEQ, seq)
        intent.putExtra(IslandWireProtocol.EXTRA_HOST_ID, hostInstanceId)
        if (payload != null) {
            payload.put(IslandWireProtocol.JSON_PROTOCOL_VERSION, IslandWireProtocol.VERSION)
            payload.put(IslandWireProtocol.JSON_SESSION, session)
            payload.put(IslandWireProtocol.JSON_MSG_SEQ, seq)
        }
        return true
    }

    fun hello(
        ctx: Context,
        needBackdrop: Boolean = false,
        session: String? = null,
        refreshMs: Int = BACKDROP_INTERVAL_MS.toInt(),
        protocolVersion: Int? = null,
        capabilities: Set<String> = emptySet(),
        expanded: Boolean = true
    ) {
        val app = ctx.applicationContext
        appCtx = app
        val now = SystemClock.uptimeMillis()
        val gap = now - lastHelloAt
        lastHelloAt = now
        activeUntil = now + SUBSCRIBE_TIMEOUT_MS
        backdropWanted = needBackdrop
        backdropExpanded = expanded
        backdropIntervalMs = refreshMs.coerceIn(50, 1000).toLong()
        val newSession = !session.isNullOrBlank() && session != dispatch.session
        val wasIncompatible = !dispatch.peerCompatible
        val compatible = dispatch.onHello(session, protocolVersion, capabilities)
        if (!compatible) {
            if (gap > 4200L) {
                Log.w(
                    TAG,
                    "灵动岛协议版本不兼容: peer=${protocolVersion ?: 0} host=${IslandWireProtocol.VERSION}，暂停下发"
                )
            }
            stopBackdrop()
            return
        }
        // 握手确认后把当前桌面进程实例号回送给灵动岛：普通状态包只接受这一实例，
        // 避免新旧桌面进程广播交错时旧 hostId 又把序号重置一遍。
        val hostSession = dispatch.session
        if (hostSession.isNotBlank()) {
            runCatching {
                val hi = Intent(IslandWireProtocol.ACTION_HOST_HELLO)
                    .setPackage(PLUGIN_PKG)
                    .putExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION, IslandWireProtocol.VERSION)
                    .putExtra(IslandWireProtocol.EXTRA_SESSION, hostSession)
                    .putExtra(IslandWireProtocol.EXTRA_HOST_ID, hostInstanceId)
                app.sendBroadcast(hi)
            }
        }
        islandSupportsBubble = dispatch.supports(IslandWireProtocol.CAP_BUBBLE)
        if (islandSupportsBubble) {
            flushPendingBubbles(app)
        } else {
            synchronized(pendingBubbles) { pendingBubbles.clear() }
        }
        if (!active) {
            start(app)
        } else {
            if (gap > 4200L || newSession || wasIncompatible) {
                // 插件重装/进程重启后虽然桌面订阅还没超时，也要把当前状态、封面、来源图标和磨砂底图重新补发一次
                lastStableJson = ""
                lastSentArtKey = ""
                lastSentAppKey = "\u0000"
                lastSentLyricKey = ""
                preparedArtKey = ""
                artPreparingKey = ""
                preparedArtBytes = null
                preparedCoverColor = null
                artPrepareJob?.cancel()
                appMetaLoadingPkg = ""
                appMetaJob?.cancel()
                positionThrottle.reset()
                resetBackdrop()
            }
            if (needBackdrop) ensureBackdrop(app) else stopBackdrop()
        }
        // 语音进行中每次收到 HELLO 都补发当前语音态并复核备用面板：
        // 只在订阅刚建立/心跳断档时补发不够——开机时备用面板可能在两次心跳之间被误激活，
        // 而常规 3.5 秒心跳不满足「断档 > 4.2 秒」条件，会一直和灵动岛同时显示。
        IslandVoiceBridge.replayIfActive(app)
    }

    internal fun panelDown(app: Context, session: String?) {
        if (session.isNullOrBlank() || session != dispatch.session || !active) return
        lastHelloAt = 0L
        stop(app)
        IslandVoiceBridge.panelLost(app)
    }

    /** 灵动岛是否在线；在线时语音/导航相关浮层统一收进灵动岛 */
    fun isIslandOnline(): Boolean = active && _pluginActive.value && dispatch.peerCompatible
    internal fun supportsTripLyrics() = isIslandOnline() && canSendToPeer() &&
        dispatch.supports(IslandWireProtocol.CAP_TRIP_LYRICS)

    /** 订阅状态可能滞后到 15 秒才超时；语音拉起面板前用 4.5 秒心跳新鲜度判断进程是否真的活着 */
    private fun isIslandHeartbeatFresh(now: Long = SystemClock.uptimeMillis()): Boolean =
        isIslandOnline() && lastHelloAt > 0L && now - lastHelloAt < 4500L

    /** 灵动岛进程当前是否确认在线；备用面板据此判断是否切回自己的面板 */
    fun isIslandAlive(): Boolean = isIslandHeartbeatFresh()
    internal fun readyForTip() = AppPanes.desktopVisible && !launcherSettings && isIslandAlive() && dispatch.peerCompatible &&
        dispatch.supports(IslandWireProtocol.CAP_BUBBLE)

    /** 在某次拉起尝试之后是否真的收到了灵动岛的新心跳（用于排除强停前残留的旧心跳） */
    fun hasHeartbeatSince(ts: Long): Boolean =
        ts > 0L && lastHelloAt > ts && isIslandHeartbeatFresh()

    fun isIslandInstalled(ctx: Context): Boolean =
        runCatching { ctx.applicationContext.packageManager.getPackageInfo(PLUGIN_PKG, 0) }.isSuccess

    /** 已安装且未被系统禁用；未安装或被停用时语音直接走桌面自带面板，不必等拉起超时 */
    fun isIslandUsable(ctx: Context): Boolean {
        val info = runCatching {
            ctx.applicationContext.packageManager.getApplicationInfo(PLUGIN_PKG, 0)
        }.getOrNull() ?: return false
        return info.enabled
    }

    /**
     * 语音会话开始时如果灵动岛没在运行，主动把它的常驻前台服务拉起来（不打开设置页）。
     * 桌面有悬浮窗权限可后台启动；若被 ROM 拦截，短暂等待后再用 root 通道兜底。
     */
    fun ensureStarted(ctx: Context, reason: String = "", force: Boolean = false): Long {
        val app = ctx.applicationContext
        val now = SystemClock.uptimeMillis()
        if (!force && isIslandHeartbeatFresh(now)) return 0L
        if (now - lastEnsureStartAt < 1000L) return 0L
        lastEnsureStartAt = now
        if (!isIslandInstalled(app)) {
            Log.w(TAG, "语音需要灵动岛面板，但未安装 $PLUGIN_PKG")
            return 0L
        }
        // 新版向已挂窗的进程请求即时心跳，避免每次语音阶段切换都启动前台服务。
        if (isIslandOnline() && dispatch.supports(IslandWireProtocol.CAP_PANEL_PROBE)) {
            val sent = runCatching {
                app.sendBroadcast(Intent(IslandWireProtocol.ACTION_PANEL_PROBE).setPackage(PLUGIN_PKG))
            }.isSuccess
            if (sent) {
                handler.postDelayed({
                    if (lastEnsureStartAt == now && !hasHeartbeatSince(now)) startServiceForPanel(app, reason, now)
                }, 300L)
                return now
            }
        }
        startServiceForPanel(app, reason, now)
        return now
    }

    private fun startServiceForPanel(app: Context, reason: String, now: Long) {
        val i = Intent().setClassName(PLUGIN_PKG, "com.shanoye.island.DynamicIslandService")
        val started = runCatching {
            ContextCompat.startForegroundService(app, i)
            true
        }.onFailure { Log.w(TAG, "拉起灵动岛服务失败", it) }.getOrDefault(false)
        Log.i(TAG, "语音需要面板，请求拉起灵动岛 ok=$started${if (reason.isNotBlank()) "（$reason）" else ""}")
        handler.postDelayed({
            // 必须看到“本次拉起之后的新心跳”才算真正活了；只看到旧心跳新鲜度不够，
            // 刚被强停的进程在 4.5 秒窗口内仍可能被误判为在线
            val gotFreshBeat = lastHelloAt > now && isIslandHeartbeatFresh()
            if (!gotFreshBeat && RootShell.isKnownRooted()) {
                val ok = RootShell.fire("/system/bin/am start-foreground-service -n $PLUGIN_PKG/.DynamicIslandService")
                Log.i(TAG, "root 兜底拉起灵动岛服务 ok=$ok")
            }
        }, 650L)
    }

    /** 宿主 → 灵动岛的界面控制指令（语音收起/展开/保持展开/歌词开关）；旧版灵动岛不支持时静默忽略 */
    fun sendHostVerb(ctx: Context, verb: String): Long? {
        if (!active || !canSendToPeer() || !dispatch.supports(IslandWireProtocol.CAP_HOST_VERB)) return null
        return runCatching {
            val i = Intent(ACTION_HOST_VERB).setPackage(PLUGIN_PKG)
            if (!decorateOutgoing(i, IslandMessageKind.HOST_VERB)) return null
            val id = android.os.SystemClock.elapsedRealtimeNanos()
            i.putExtra("verb", verb).putExtra("requestId", id)
            ctx.applicationContext.sendBroadcast(i)
            id
        }.onFailure { Log.w(TAG, "灵动岛控制发送失败", it) }.getOrNull()
    }

    private val verbAcks = IslandVerbAcks()
    fun verbResult(id: Long): Boolean? = verbAcks.result(id)

    /**
     * 给灵动岛推一条气泡提示（收起胶囊下方展示，自动消失，可手动关闭）。
     * 同 id 的消息在灵动岛侧原位刷新，不会重复堆叠。
     * 灵动岛尚未上线时先暂存，待其 HELLO 声明支持 bubble 能力后补发。
     */
    fun pushBubble(
        ctx: Context,
        id: String,
        title: String,
        message: String,
        pkg: String = "",
        durationMs: Long = 4600L,
        priority: Int = 0
    ) {
        val t = title.trim().take(40)
        val m = message.trim().take(160)
        if (t.isBlank() && m.isBlank()) return
        val pb = PendingBubble(
            id = id.trim().take(128).ifBlank { "bubble:${SystemClock.uptimeMillis()}" },
            title = t,
            message = m,
            pkg = pkg.trim().take(128),
            durationMs = durationMs.coerceIn(2200L, 8000L),
            queuedAt = SystemClock.uptimeMillis(),
            priority = priority.coerceIn(0, 3)
        )
        val now = active && dispatch.peerCompatible && dispatch.supports(IslandWireProtocol.CAP_BUBBLE)
        if (now) {
            Log.i(TAG, "气泡即时发送 id=${pb.id}")
            sendBubbleNow(ctx.applicationContext, pb)
            return
        }
        // 已经确认对端是不支持气泡能力的旧版灵动岛，不再攒队列
        if (dispatch.peerCapabilities.isNotEmpty() && !dispatch.supports(IslandWireProtocol.CAP_BUBBLE)) {
            Log.w(TAG, "对端不支持气泡能力，忽略 id=${pb.id} caps=${dispatch.peerCapabilities}")
            return
        }
        Log.i(TAG, "气泡暂存 id=${pb.id} active=$active compatible=${dispatch.peerCompatible} caps=${dispatch.peerCapabilities}")
        synchronized(pendingBubbles) {
            pendingBubbles.removeAll { it.id == pb.id }
            pendingBubbles.addLast(pb)
            while (pendingBubbles.size > 6) pendingBubbles.removeFirst()
        }
    }

    private fun flushPendingBubbles(app: Context) {
        val now = SystemClock.uptimeMillis()
        val due = ArrayList<PendingBubble>()
        synchronized(pendingBubbles) {
            while (pendingBubbles.isNotEmpty()) {
                val p = pendingBubbles.removeFirst()
                if (now - p.queuedAt <= 20_000L) due += p
            }
        }
        due.forEach { sendBubbleNow(app, it) }
    }

    private fun sendBubbleNow(app: Context, b: PendingBubble) {
        runCatching {
            val payload = JSONObject().apply {
                put("id", b.id)
                put("title", b.title)
                put("message", b.message)
                put("pkg", b.pkg)
                put("durationMs", b.durationMs)
                put("priority", b.priority)
            }
            val i = Intent(ACTION_BUBBLE).setPackage(PLUGIN_PKG)
            if (!decorateOutgoing(i, IslandMessageKind.BUBBLE, payload)) return
            i.putExtra("bubble", payload.toString())
            app.sendBroadcast(i)
            Log.i(TAG, "已发送气泡 id=${b.id} session=${dispatch.session}")
        }.onFailure { Log.w(TAG, "气泡提示发送失败", it) }
    }

    /** 桌面负责侧卡，顶部仅接收短状态，不传地址和坐标 */
    fun pushNavPick(ctx: Context, keyword: String) {
        if (!isIslandOnline() || !canSendToPeer()) return
        runCatching {
            val payload = JSONObject().apply {
                put("visible", true)
                put("side", true)
                put("keyword", keyword.take(6))
                put("seq", System.currentTimeMillis())
                put("items", JSONArray())
            }
            val i = Intent(ACTION_NAV_PICK).setPackage(PLUGIN_PKG)
            decorateOutgoing(i, IslandMessageKind.NAV_PICK, payload)
            // payload 加信封后重新序列化，避免把装饰前的旧串发给灵动岛
            i.putExtra("navPick", payload.toString())
            ctx.applicationContext.sendBroadcast(i)
        }.onFailure { Log.w(TAG, "导航候选下发失败", it) }
    }

    fun clearNavPick(ctx: Context) {
        if (!canSendToPeer()) return
        runCatching {
            val payload = JSONObject().apply { put("visible", false) }
            val i = Intent(ACTION_NAV_PICK).setPackage(PLUGIN_PKG)
            decorateOutgoing(i, IslandMessageKind.NAV_PICK, payload)
            i.putExtra("navPick", payload.toString())
            ctx.applicationContext.sendBroadcast(i)
        }.onFailure { Log.w(TAG, "导航候选清除失败", it) }
    }

    // 页面状态独立保存，导航数据刷新或插件重新订阅时也要沿用当前页面。
    private var launcherSettings = false

    fun syncLauncherPage(ctx: Context, settingsOpen: Boolean) {
        launcherSettings = settingsOpen
        syncNow(ctx)
    }

    /** 桌面进入/退出前台时立即补推一次，让全屏应用自动极细边的计时从切屏当下开始 */
    fun syncNow(ctx: Context) {
        if (!active) return
        val app = ctx.applicationContext
        handler.post {
            if (active) runCatching { pushState(app) }
        }
    }

    private fun start(app: Context) {
        active = true
        _pluginActive.value = true
        // 负载读数改由可见顶栏按需订阅（SysLoadHub.acquire），不再随灵动岛启动常驻采样
        lastStableJson = ""
        lastSentArtKey = ""
        lastSentAppKey = "\u0000"
        lastSentLyricKey = ""
        lastSystemPollAt = 0L
        cachedSystemJson = null
        cachedAppPkg = "\u0000"
        cachedAppName = ""
        cachedAppIcon = null
        appMetaLoadingPkg = ""
        appMetaJob?.cancel()
        preparedArtKey = ""
        artPreparingKey = ""
        preparedArtBytes = null
        preparedCoverColor = null
        artPrepareJob?.cancel()
        positionThrottle.reset()
        cachedWidestKey = ""
        cachedWidest = ""
        night = runCatching { currentTokens(app).bg.luminance() < 0.5f }.getOrDefault(false)
        if (!mediaWatched) {
            MediaRepo.watch(app)
            mediaWatched = true
        }
        runCatching {
            WeatherRepo.primeFromCache(app)
            WeatherRepo.refreshAsync(app, false)
        }
        eventJob?.cancel()
        eventJob = scope.launch {
            CardPlugins.events.collect { ev -> forwardEvent(app, ev) }
        }
        nightJob?.cancel()
        nightJob = scope.launch {
            while (isActive) {
                delay(2000L)
                night = withContext(Dispatchers.Default) {
                    runCatching { currentTokens(app).bg.luminance() < 0.5f }.getOrDefault(night)
                }
            }
        }
        sourcesJob?.cancel()
        sourcesJob = scope.launch {
            // 一次安装会连发多个广播。合并变化，漏掉包广播时五分钟补查一次。
            snapshotFlow { AppRepository.version.intValue }.collectLatest {
                delay(250L)
                while (isActive) {
                    val apps = withContext(Dispatchers.IO) {
                        MusicEngine.invalidate()
                        runCatching { MusicEngine.installed(app) }.getOrDefault(emptyList())
                    }
                    if (apps != cachedMusicSources) {
                        cachedMusicSources = apps
                        if (active) runCatching { pushState(app) }
                    }
                    delay(300_000L)
                }
            }
        }
        handler.removeCallbacks(tick)
        handler.post(tick)
        if (backdropWanted) ensureBackdrop(app)
        Log.i(TAG, "灵动岛订阅开始")
    }

    private fun stop(app: Context) {
        if (!active) return
        active = false
        _pluginActive.value = false
        handler.removeCallbacks(tick)
        eventJob?.cancel()
        eventJob = null
        nightJob?.cancel()
        nightJob = null
        sourcesJob?.cancel()
        sourcesJob = null
        stopBackdrop()
        if (mediaWatched) {
            MediaRepo.unwatch()
            mediaWatched = false
        }
        Log.i(TAG, "灵动岛订阅超时结束")
    }

    private fun resetBackdrop() {
        backdropJob?.cancel()
        backdropJob = null
        lastBackdropFrame = null
        lastBackdropDark = -1f
        lastBackdropSentAt = 0L
    }

    private fun stopBackdrop() {
        resetBackdrop()
    }

    /** 仅在插件选了「壁纸磨砂」时跟随桌面磨砂底图推送低帧率帧；半透明玻璃模式完全不跑 */
    private fun ensureBackdrop(app: Context) {
        if (backdropJob?.isActive == true) return
        lastBackdropFrame = null
        lastBackdropDark = -1f
        lastBackdropSentAt = 0L
        backdropJob = scope.launch {
            val power = app.getSystemService(android.os.PowerManager::class.java)
            while (isActive) {
                if (!active || !backdropWanted || !canSendToPeer()) break
                if (SystemClock.uptimeMillis() > activeUntil) {
                    stop(app)
                    break
                }
                // 息屏期间直接暂停烘焙与广播，亮屏后从当前帧继续
                if (power != null && !power.isInteractive) {
                    delay(200L)
                    continue
                }
                val f = FrostedBackdrop.frame.value
                val d = FrostedBackdrop.dark.value
                val now = SystemClock.elapsedRealtime()
                if (f == null) {
                    if (lastBackdropFrame != null) {
                        lastBackdropFrame = null
                        lastBackdropDark = -1f
                        lastBackdropSentAt = now
                        runCatching {
                            val i = Intent(ACTION_BACKDROP).setPackage(PLUGIN_PKG).putExtra("clear", true)
                            if (decorateOutgoing(i, IslandMessageKind.BACKDROP)) app.sendBroadcast(i)
                        }
                    }
                } else {
                    val changed = (f !== lastBackdropFrame) ||
                        kotlin.math.abs(d - lastBackdropDark) > 0.015f
                    // 展开态跟随用户刷新挡位；收起胶囊只需要静态观感，降到最多 ~3fps
                    val interval = if (backdropExpanded) backdropIntervalMs
                        else maxOf(backdropIntervalMs, BACKDROP_COLLAPSED_INTERVAL_MS)
                    if (changed && now - lastBackdropSentAt >= interval) {
                        lastBackdropFrame = f
                        lastBackdropDark = d
                        lastBackdropSentAt = now
                        val bytes = withContext(Dispatchers.Default) {
                            IslandBackdropBaker.bake(f, d)
                        }
                        if (bytes != null && active && backdropWanted) {
                            runCatching {
                                val i = Intent(ACTION_BACKDROP).setPackage(PLUGIN_PKG)
                                    .putExtra("frame", bytes)
                                    .putExtra("screenW", f.screenW)
                                    .putExtra("screenH", f.screenH)
                                if (decorateOutgoing(i, IslandMessageKind.BACKDROP)) app.sendBroadcast(i)
                            }
                        }
                    }
                }
                delay(BACKDROP_POLL_MS)
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val app = appCtx ?: return
            if (SystemClock.uptimeMillis() > activeUntil) {
                stop(app)
                return
            }
            runCatching { pushState(app) }
            // 播放中/导航中保持 700ms 实时刷新；纯待机画面变化少，降到 1.8 秒一次，减少 JSON 组装与广播唤醒
            // 行驶中车速/转速持续变化，也需要 700ms 档位及时切换驾驶精简态
            val driving = IslandScenePolicy.from(BuiltinPlugin.currentVehicle()).driving
            val trafficActive = TrafficRepo.hasVisualData(System.currentTimeMillis())
            val busy = MediaRepo.state.value.isPlaying || NavStateRepo.state.value.active || driving || trafficActive
            handler.postDelayed(this, if (busy) TICK_MS else IDLE_TICK_MS)
        }
    }

    private fun pushState(app: Context) {
        if (!active || !canSendToPeer()) return
        // 桌面可见时由容器和自由窗口状态直接判定，避免周期性启动 dumpsys。
        // 语音启动应用的独立确认路径仍可主动刷新前台信息。
        if (!AppPanes.desktopVisible && (NavStateRepo.state.value.active ||
            TrafficRepo.hasVisualData(System.currentTimeMillis()))) AmapBgWatch.refreshAsync()
        val m = MediaRepo.state.value
        val w = WeatherRepo.state.value
        val nav = NavStateRepo.state.value
        val tokens = runCatching { currentTokens(app) }.getOrNull()
        val art = m.art
        val artKey = if (art == null) "" else "${m.title}|${m.artist}|${System.identityHashCode(art)}|${art.width}x${art.height}"
        if (art == null && preparedArtKey.isNotBlank()) {
            preparedArtKey = ""
            artPreparingKey = ""
            preparedArtBytes = null
            preparedCoverColor = null
            artPrepareJob?.cancel()
        }
        // 封面缩放/颜色提取/JPEG 编码放到后台，避免切歌瞬间卡主线程；准备好后再推这一拍
        if (art != null && artKey != preparedArtKey) {
            prepareArtAsync(app, art, artKey)
            skipCount++
            return
        }
        val appKey = m.pkg
        val appChanged = appKey != lastSentAppKey
        val appInfo = appMeta(appCtx ?: app, appKey)
        val coverColor = if (preparedArtKey == artKey) preparedCoverColor else null
        val lyricKey = if (m.lyricLines.isEmpty()) "" else
            "${m.pkg}|${m.title}|${m.artist}|${m.lyricLines.size}|${m.lyricLines.first().at}|${m.lyricLines.first().text}"

        val root = JSONObject()
        root.put("night", night)
        // host 声明支持的能力列表，供灵动岛按能力决定后续行为（未知能力直接忽略）
        root.put("hostCaps", JSONArray(IslandWireProtocol.CAPABILITIES))
        // 桌面 Activity 退到后台即视为进入了桌面以外的全屏应用（容器内嵌/自由窗口时桌面仍在前台，不触发）
        root.put("fullscreen", !AppPanes.desktopVisible)
        root.put("launcherSettings", AppPanes.desktopVisible && launcherSettings)
        tokens?.let { tk ->
            root.put("themeAccent", tk.accent.toArgb().toLong() and 0xFFFFFFFFL)
            root.put("themeOnAccent", tk.onAccent.toArgb().toLong() and 0xFFFFFFFFL)
        }
        root.put("artKey", artKey)

        val mediaJson = JSONObject().apply {
            put("available", m.available)
            put("pkg", appKey)
            put("appName", appInfo.second)
            put("title", m.title)
            put("artist", m.artist)
            put("isPlaying", m.isPlaying)
            put("durationMs", m.durationMs)
            put("lyric", m.lyric)
            val curIdx = m.lyricIndex
            put("lyricTranslation", m.lyricLines.getOrNull(curIdx)?.translation.orEmpty())
            put("nextLyric", m.lyricLines.getOrNull(curIdx + 1)?.text.orEmpty())
            if (m.lyricLines.isNotEmpty()) {
                val from = (curIdx - 1).coerceAtLeast(0)
                val to = (curIdx + 2).coerceAtMost(m.lyricLines.lastIndex)
                val win = JSONArray()
                for (i in from..to) {
                    val line = m.lyricLines[i]
                    win.put(JSONObject().apply {
                        put("at", line.at)
                        put("text", line.text)
                        put("tr", line.translation)
                    })
                }
                put("lyricWindow", win)
                put("lyricCurrent", curIdx - from)
            }
            put("hasLyric", m.hasLyric)
            put("lyricKey", lyricKey)
            if (lyricKey != cachedWidestKey) {
                cachedWidestKey = lyricKey
                cachedWidest = m.lyricLines.maxByOrNull { it.text.length }?.text.orEmpty()
            }
            put("widestLyric", cachedWidest)
            if (coverColor != null) put("coverColor", coverColor)
            // 媒体页「切换音源」候选：已安装音乐应用 + 插入且扫到歌曲的 U 盘
            val sourcesArr = JSONArray()
            val usb = UsbStorage.state.value
            if (usb.attached && usb.trackCount > 0) {
                sourcesArr.put(JSONObject().apply {
                    put("pkg", UsbPlayer.PKG)
                    put("name", "U盘音乐")
                })
            }
            for (src in cachedMusicSources) {
                if (sourcesArr.length() >= IslandStateLimits.MAX_SOURCES) break
                sourcesArr.put(JSONObject().apply {
                    put("pkg", src.pkg)
                    put("name", src.label)
                })
            }
            put("sources", sourcesArr)
        }
        root.put("media", mediaJson)

        root.put("weather", JSONObject().apply {
            put("hasData", w.hasData)
            put("tempC", w.tempC ?: JSONObject.NULL)
            put("text", if (w.hasData) w.summary else w.text)
            put("code", w.code ?: JSONObject.NULL)
            put("place", if (w.hasData) w.locationLabel else w.place)
            put("humidity", w.humidity ?: JSONObject.NULL)
            put("windDir", w.windDir)
            put("windScale", w.windScale)
            put("aqi", w.aqi ?: JSONObject.NULL)
            put("aqiText", w.aqiText)
            put("day0Max", w.day0Max ?: JSONObject.NULL)
            put("day0Min", w.day0Min ?: JSONObject.NULL)
            put("day1Max", w.day1Max ?: JSONObject.NULL)
            put("day1Min", w.day1Min ?: JSONObject.NULL)
            put("day1Code", w.day1Code ?: JSONObject.NULL)
            put("day2Max", w.day2Max ?: JSONObject.NULL)
            put("day2Min", w.day2Min ?: JSONObject.NULL)
            put("day2Code", w.day2Code ?: JSONObject.NULL)
        })

        val load = SysLoadHub.state.value
        root.put("perf", JSONObject().apply {
            put("cpu", load.cpu)
            put("mem", load.mem)
            put("gpu", load.gpu)
        })

        // 车况摘要：灵动岛据此进入行驶精简模式（减少动画、放大触控区），不重复传整份插件卡片
        val vehicle = BuiltinPlugin.currentVehicle()
        val car = IslandScenePolicy.from(vehicle).toJson()
        if (vehicle?.speedKph != null) {
            val at = vehicle.speedAtMs.takeIf { it > 0L } ?: vehicle.receivedAtMs
            if (nav.demo || !DrivingSamples.fresh(at, android.os.SystemClock.elapsedRealtime(), DrivingSamples.SPEED_MS)) {
                car.remove("speedKph")
            } else {
                car.put("speedUntilMs", at + DrivingSamples.SPEED_MS)
            }
        }
        root.put("car", car)

        // 音量 / 亮度 / WLAN / 蓝牙实时状态：1.5 秒轮询一次并缓存，避免每跳都跨系统服务查询
        val nowElapsed = SystemClock.elapsedRealtime()
        var sysJson = cachedSystemJson
        if (sysJson == null || nowElapsed - lastSystemPollAt >= SYSTEM_POLL_MS) {
            lastSystemPollAt = nowElapsed
            sysJson = JSONObject().apply {
                SyuAudio.ensure(app)
                val am = app.getSystemService(AudioManager::class.java)
                val volMax = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1
                val vol = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                val syuFrac = SyuAudio.fractionOrNull()
                put("volume", (syuFrac ?: (vol.toFloat() / volMax)).coerceIn(0f, 1f).toDouble())
                val brightRaw = runCatching {
                    Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
                }.getOrDefault(-1)
                put("brightness", if (brightRaw < 0) -1.0 else (brightRaw / 255f).coerceIn(0f, 1f).toDouble())
                val wm = app.getSystemService(android.net.wifi.WifiManager::class.java)
                val wifiOn = runCatching { wm?.isWifiEnabled == true }.getOrDefault(false)
                val wifiConnected = wifiOn && SystemStatus.isWifiConnected(app)
                put("wifiOn", wifiOn)
                put("wifiConnected", wifiConnected)
                put("wifiName", if (wifiConnected) wifiSsid(app, wm) else "")
                val btOn = runCatching {
                    val bm = app.getSystemService(android.bluetooth.BluetoothManager::class.java)
                    bm?.adapter?.isEnabled == true
                }.getOrDefault(false)
                val btConnected = btOn && (CarBt.connected || SystemStatus.isBluetoothConnected(app))
                put("btOn", btOn)
                put("btConnected", btConnected)
                put("btName", if (btConnected) BtLink.connectedName(app) else "")
            }
            cachedSystemJson = sysJson
        }
        root.put("system", sysJson)

        val trafficNow = System.currentTimeMillis()
        val traffic = TrafficRepo.pruned(trafficNow)
        val trafficLight = traffic.light.takeIf { it.fresh(trafficNow) }
        val trafficRoad = traffic.road.takeIf { it.fresh(trafficNow) }
        root.put("nav", JSONObject().apply {
            put("active", nav.active)
            if (nav.active && !nav.demo && supportsTripLyrics()) {
                val since = com.example.carlauncher.scene.SceneAssistant.quietLyricsSince
                if (since > 0L) put("quietLyricsSince", since)
            }
            put("ending", com.example.carlauncher.nav.AmapStatus.ending())
            put("cruising", nav.cruising)
            put("destination", nav.destination)
            // 高德 10001 的 ICON 编码：灵动岛据此画出真实转向箭头，不再只显示通用导航图标
            put("turnIcon", nav.turnIcon)
            put("turnRoad", nav.turnRoad)
            put("turnDistanceM", nav.turnDistanceM)
            put("nextNextRoad", nav.nextNextRoad)
            put("nextNextTurnIcon", nav.nextNextTurnIcon)
            put("roundaboutNum", nav.roundaboutNum)
            put("routeRemainMeters", nav.routeRemainMeters)
            put("routeRemainSeconds", nav.routeRemainSeconds)
            put("routeAllMeters", nav.routeAllMeters)
            put("routeAllSeconds", nav.routeAllSeconds)
            put("road", nav.road)
            put("remaining", if (nav.active) NavText.remaining(nav) else "")
            val driving = nav.active || nav.cruising
            // 60021 只更新巡航路名，不能用它刷新 10001 读数的有效期。
            val sampled = if (nav.demo) nav.lastFrameAt else nav.measurementAt
            val roadFresh = driving && DrivingSamples.fresh(sampled, trafficNow, DrivingSamples.ROAD_MS)
            val speedFresh = driving && DrivingSamples.fresh(sampled, trafficNow, DrivingSamples.SPEED_MS)
            if (roadFresh) put("measurementAt", sampled)
            put("limitedSpeed", if (roadFresh) nav.limitedSpeed else -1)
            put("curSpeed", if (speedFresh) nav.curSpeed else -1)
            put("cameraDist", if (roadFresh) nav.cameraDist else -1)
            put("cameraSpeed", if (roadFresh) nav.cameraSpeed else -1)
            put("cameraType", if (roadFresh) nav.cameraType else -1)
            val lanesArr = JSONArray()
            val lanesFresh = driving &&
                com.example.carlauncher.nav.AmapStatusRules.lanesVisible(nav, System.currentTimeMillis())
            if (lanesFresh) {
                for (lane in nav.lanes.take(com.example.carlauncher.nav.AmapStatusRules.MAX_LANES)) {
                    lanesArr.put(JSONObject().apply {
                        put("number", lane.number)
                        put("icon", lane.icon)
                        put("advised", lane.advised)
                    })
                }
            }
            put("lanes", lanesArr)
            // 无引导路段可供核对，巡航箭头只保留近期真实上报的帧。灵动岛断更也要撤下。
            if (!nav.active && lanesFresh) put("lanesUntil", nav.lanesAt + 20_000L)
            if (traffic.remainLightsFresh(trafficNow)) {
                put("countUntil", traffic.remainLightsAt + com.example.carlauncher.nav.TrafficTtl.REMAIN_LIGHTS_MS)
            }
            // 红绿灯/路况：数据源跟随默认导航（AmapStatus 采集），灵动岛本地按 trafficUpdatedAt 1Hz 倒推秒数
            put("trafficColor", trafficLight?.color?.wire.orEmpty())
            put("trafficSeconds", trafficLight?.seconds ?: -1)
            put("trafficUpdatedAt", trafficLight?.updatedAt ?: 0L)
            put("trafficWaitRound", trafficLight?.waitRound ?: -1)
            put("trafficCongestion", trafficRoad?.congestion?.wire.orEmpty())
            put("trafficRoadUpdatedAt", trafficRoad?.updatedAt ?: 0L)
            put("trafficCongestedMeters", trafficRoad?.congestedMeters ?: -1)
            put("trafficSlowMeters", trafficRoad?.slowMeters ?: -1)
            put("trafficTotalMeters", trafficRoad?.totalMeters ?: -1)
            val trafficSegs = JSONArray()
            trafficRoad?.segments
                ?.take(com.example.carlauncher.nav.TrafficParsers.MAX_TRAFFIC_SEGMENTS)
                ?.forEach { seg ->
                    trafficSegs.put(JSONObject().apply {
                        put("congestion", seg.congestion.wire)
                        put("distanceM", seg.distanceM)
                    })
                }
            put("trafficSegments", trafficSegs)
            put("trafficSource", traffic.sourceId)
            put("remainTrafficLights", if (traffic.remainLightsFresh(trafficNow)) traffic.remainLights else -1)
            // 高德在后台且有导航/巡航数据：灵动岛据此在收起态自动进入隐藏的导航速览中间态
            put("amapBg", nav.demo || AmapBgWatch.isAmapBackgroundData(app, nav, traffic, trafficNow))
        })

        val packsArr = JSONArray()
        CardPlugins.packs.values
            .filter { CardPlugins.isEnabled(it.pkg) }
            .sortedBy { it.name }
            .take(IslandStateLimits.MAX_PLUGIN_PACKS)
            .forEach { p ->
                val cardsArr = JSONArray()
                p.cards.take(IslandStateLimits.MAX_CARDS_PER_PACK).forEach { c ->
                    val d = CardPlugins.dataOf(c.key)
                    cardsArr.put(JSONObject().apply {
                        put("key", c.key)
                        put("title", c.title)
                        put("value", d?.value ?: "")
                        put("subtitle", d?.subtitle ?: "")
                        put("unit", d?.unit ?: "")
                        put("progress", d?.progress ?: JSONObject.NULL)
                        put("color", d?.color ?: JSONObject.NULL)
                        put("badge", d?.badge.orEmpty())
                        put("link", d?.link.orEmpty())
                        put("stale", d == null && CardPlugins.isDataStale(c.key))
                        if (c.buttons.isNotEmpty()) {
                            put("buttons", JSONArray().apply {
                                c.buttons.take(IslandStateLimits.MAX_BUTTONS_PER_CARD).forEach { b ->
                                    put(JSONObject().apply {
                                        put("id", b.id)
                                        put("label", b.label)
                                    })
                                }
                            })
                        }
                    })
                }
                packsArr.put(JSONObject().apply {
                    put("pkg", p.pkg)
                    put("name", p.name)
                    put("cards", cardsArr)
                    // v3：常驻位（收起/媒体态）——收集该插件所有带 pinned 的实时卡片，支持多插件轮播与点击直达
                    val pinsArr = JSONArray()
                    for (c in p.cards) {
                        if (pinsArr.length() >= IslandStateLimits.MAX_PINNED_PER_PACK) break
                        val pn = CardPlugins.dataOf(c.key)?.pinned ?: continue
                        if (pn.title.isBlank() && pn.value.isBlank()) continue
                        pinsArr.put(JSONObject().apply {
                            put("title", pn.title)
                            put("value", pn.value)
                            put("badge", pn.badge)
                            put("pkg", p.pkg)
                            put("pluginName", p.name)
                            put("cardKey", c.key)
                        })
                    }
                    if (pinsArr.length() > 0) {
                        put("pinnedList", pinsArr)
                        val pn0 = pinsArr.getJSONObject(0)
                        put("pinned", JSONObject().apply {
                            put("title", pn0.optString("title"))
                            put("value", pn0.optString("value"))
                            put("badge", pn0.optString("badge"))
                        })
                    }
                    if (p.settings.isNotEmpty()) {
                        put("settings", JSONArray().apply {
                            p.settings.forEach { s ->
                                put(JSONObject().apply {
                                    put("key", s.key)
                                    put("label", s.label)
                                    put("type", s.type)
                                    put("default", s.defaultValue)
                                    if (s.options.isNotEmpty()) put("options", JSONArray(s.options))
                                })
                            }
                        })
                    }
                })
            }
        root.put("plugins", packsArr)

        // 先不把播放位置放进稳定键：只变位置时交给本地节流器，灵动岛用本地时钟继续外推进度
        val stableJson = root.toString()
        val artChanged = artKey != lastSentArtKey
        val lyricChanged = lyricKey != lastSentLyricKey
        val stableChanged = stableJson != lastStableJson || artChanged || appChanged || lyricChanged
        if (!stableChanged &&
            !positionThrottle.shouldSend(nowElapsed, m.positionMs, m.isPlaying)
        ) {
            skipCount++
            return
        }
        mediaJson.put("positionMs", m.positionMs)
        val i = Intent(ACTION_STATE).setPackage(PLUGIN_PKG)
        if (!decorateOutgoing(i, IslandMessageKind.STATE, root)) {
            skipCount++
            return
        }
        val json = root.toString()
        i.putExtra("state", json)
        pushCount++
        lastStableJson = stableJson
        if (artChanged) {
            if (art != null) {
                val bytes = preparedArtBytes
                if (bytes != null) i.putExtra("art", bytes) else i.putExtra("artClear", true)
                lastSentArtKey = artKey
            } else {
                i.putExtra("artClear", true)
                lastSentArtKey = ""
            }
        }
        if (appChanged) {
            val icon = appInfo.first
            if (icon != null && icon.isNotEmpty()) i.putExtra("appIcon", icon)
            else i.putExtra("appIconClear", true)
            lastSentAppKey = appKey
        }
        // 整首歌词只在换歌/歌词就绪时下发一次，避免每 700ms 重复塞进状态 JSON
        if (lyricChanged) {
            val arr = JSONArray()
            for (line in m.lyricLines) {
                arr.put(JSONObject().apply {
                    put("at", line.at)
                    put("text", line.text)
                    if (!line.translation.isNullOrBlank()) put("tr", line.translation)
                })
            }
            i.putExtra("lyricAll", arr.toString())
            i.putExtra("lyricKey", lyricKey)
            lastSentLyricKey = lyricKey
        }
        positionThrottle.onSent(nowElapsed, m.positionMs, m.isPlaying)
        app.sendBroadcast(i)
    }

    /** 当前播放来源的包名、展示名和 64px 图标（PNG）。包名没变走缓存，首次解析放后台线程 */
    private fun appMeta(ctx: Context, pkg: String): Pair<ByteArray?, String> {
        if (pkg == cachedAppPkg) return cachedAppIcon to cachedAppName
        cachedAppPkg = pkg
        cachedAppIcon = null
        cachedAppName = when {
            pkg.isBlank() -> ""
            pkg == UsbPlayer.PKG -> "U盘音乐"
            else -> cachedMusicSources.firstOrNull { it.pkg == pkg }?.label?.trim()?.take(24).orEmpty().ifBlank { pkg }
        }
        if (pkg.isNotBlank() && pkg != UsbPlayer.PKG) loadAppMetaAsync(ctx, pkg)
        return cachedAppIcon to cachedAppName
    }

    private fun loadAppMetaAsync(ctx: Context, pkg: String) {
        val app = ctx.applicationContext
        appMetaLoadingPkg = pkg
        appMetaJob?.cancel()
        appMetaJob = scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val pm = app.packageManager
                    val info = pm.getApplicationInfo(pkg, 0)
                    val name = pm.getApplicationLabel(info).toString().trim().take(24)
                    val drawable = pm.getApplicationIcon(pkg)
                    val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    drawable.setBounds(0, 0, 64, 64)
                    drawable.draw(canvas)
                    val bos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.PNG, 90, bos)
                    bmp.recycle()
                    name to bos.toByteArray()
                }.getOrNull()
            }
            if (cachedAppPkg == pkg) {
                appMetaLoadingPkg = ""
                loaded?.let { (name, icon) ->
                    if (name.isNotBlank()) cachedAppName = name
                    cachedAppIcon = icon
                }
                // 图标/名称晚到时强制补发一次来源信息
                lastSentAppKey = "\u0000"
                if (active) runCatching { pushState(app) }
            }
        }
    }

    /** 后台准备当前封面：缩放、主色提取和 JPEG 编码都离开主线程，完成后回调主线程补发状态 */
    private fun prepareArtAsync(app: Context, art: Bitmap, artKey: String) {
        if (artPreparingKey == artKey && artPrepareJob?.isActive == true) return
        artPrepareJob?.cancel()
        artPreparingKey = artKey
        artPrepareJob = scope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    ArtPrepared(encodeArt(art), computeCoverColor(art))
                }.getOrDefault(ArtPrepared(null, null))
            }
            if (artPreparingKey == artKey) {
                preparedArtKey = artKey
                preparedArtBytes = result.bytes
                preparedCoverColor = result.coverColor
                artPreparingKey = ""
            }
            if (active) runCatching { pushState(app) }
        }
    }

    private data class ArtPrepared(val bytes: ByteArray?, val coverColor: Long?)

    /** 从封面里取一个带饱和度的主色（ARGB 无符号值） */
    private fun computeCoverColor(art: Bitmap?): Long? = if (art == null) null else runCatching {
        val small = Bitmap.createScaledBitmap(art, 16, 16, true)
        val px = IntArray(16 * 16)
        small.getPixels(px, 0, 16, 0, 0, 16, 16)
        if (small !== art) small.recycle()
        var wr = 0.0; var wg = 0.0; var wb = 0.0; var ws = 0.0
        for (c in px) {
            val a = (c ushr 24) and 0xFF
            if (a < 32) continue
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
            val sat = (mx - mn) / 255f
            val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            // 太黑太白的像素压权重，避免主色被封面留白拖成灰色
            val mid = 1f - kotlin.math.abs(lum - 0.5f) * 1.1f
            val w = (0.12f + sat * 1.6f) * mid.coerceAtLeast(0.15f)
            wr += r * w; wg += g * w; wb += b * w; ws += w
        }
        if (ws <= 0.0) return@runCatching null
        var r = (wr / ws).toInt().coerceIn(0, 255)
        var g = (wg / ws).toInt().coerceIn(0, 255)
        var b = (wb / ws).toInt().coerceIn(0, 255)
        // 稍微提饱和，作为低透明度柔光时才看得出封面色调
        val avg = (r + g + b) / 3
        val boost = 1.18f
        r = (avg + (r - avg) * boost).toInt().coerceIn(0, 255)
        g = (avg + (g - avg) * boost).toInt().coerceIn(0, 255)
        b = (avg + (b - avg) * boost).toInt().coerceIn(0, 255)
        (0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong())
    }.getOrNull()

    private fun encodeArt(art: Bitmap): ByteArray? = runCatching {
        val max = 160
        val scale = min(1f, min(max.toFloat() / art.width, max.toFloat() / art.height))
        val bw = (art.width * scale).roundToInt().coerceAtLeast(1)
        val bh = (art.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(art, bw, bh, true) else art
        try {
            val bos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 86, bos)
            bos.toByteArray()
        } finally {
            if (scaled !== art) runCatching { scaled.recycle() }
        }
    }.getOrNull()

    private fun forwardEvent(app: Context, ev: PluginCardEvent) {
        val d = ev.data
        val isVoice = ev.pkg == "com.shanoye.voice"
        val payload = JSONObject()
        payload.put("key", ev.spec.key)
        if (isVoice && d.value == "待命") {
            payload.put("clear", true)
            sendEvent(app, payload)
            return
        }
        val title: String
        val subtitle: String
        if (isVoice) {
            title = "语音助手"
            subtitle = listOf(d.value, d.subtitle).filter { it.isNotBlank() }.joinToString(" · ")
        } else {
            title = ev.pack.name.ifBlank { ev.spec.title }.take(12)
            val parts = ArrayList<String>(3)
            if (d.value.isNotBlank()) parts += d.value + d.unit
            else if (d.label.isNotBlank()) parts += d.label
            if (d.subtitle.isNotBlank()) parts += d.subtitle
            subtitle = parts.joinToString(" · ")
        }
        if (subtitle.isBlank()) return
        payload.put("clear", false)
        payload.put("title", title)
        payload.put("subtitle", subtitle.take(32))
        payload.put("pkg", ev.pkg)
        payload.put("cardKey", ev.spec.key)
        payload.put("isVoice", isVoice)
        payload.put("progress", d.progress ?: JSONObject.NULL)
        payload.put("color", d.color ?: JSONObject.NULL)
        payload.put("durationMs", if (isVoice) 3200L else 3600L)
        sendEvent(app, payload)
    }

    private fun sendEvent(app: Context, payload: JSONObject) {
        runCatching {
            val i = Intent(ACTION_EVENT).setPackage(PLUGIN_PKG)
            if (!decorateOutgoing(i, IslandMessageKind.EVENT, payload)) return
            i.putExtra("event", payload.toString())
            app.sendBroadcast(i)
        }.onFailure { Log.w(TAG, "事件发送失败", it) }
    }

    fun handleCommand(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        val hasProto = intent.hasExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION)
        val protocolVersion = if (hasProto) intent.getIntExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION, 0) else null
        val session = intent.getStringExtra(IslandWireProtocol.EXTRA_SESSION)
        val msgSeq = if (intent.hasExtra(IslandWireProtocol.EXTRA_MSG_SEQ)) {
            intent.getLongExtra(IslandWireProtocol.EXTRA_MSG_SEQ, 0L)
        } else null
        val gateResult = dispatch.acceptIncomingCommand(protocolVersion, session, msgSeq)
        if (gateResult != IslandGateResult.ACCEPT) {
            Log.w(TAG, "忽略灵动岛命令: $gateResult cmd=${intent.getStringExtra("cmd")}")
            return
        }
        when (intent.getStringExtra("cmd")) {
            "verbAck" -> {
                val id = intent.getLongExtra("requestId", 0L)
                verbAcks.record(id, intent.getBooleanExtra("ok", false))
            }
            "toggle" -> MediaRepo.toggle(app)
            "next" -> MediaRepo.next(app)
            "prev" -> MediaRepo.prev(app)
            "openMusic" -> {
                if (!MusicEngine.openNowPlaying(app)) MusicEngine.openDefault(app)
            }
            "switchSource" -> {
                val pkg = intent.getStringExtra("key")?.trim().orEmpty()
                if (pkg.isNotBlank()) switchMusicSource(app, pkg)
            }
            "seek" -> {
                val f = intent.getFloatExtra("fraction", -1f)
                val dur = MediaRepo.state.value.durationMs
                if (f in 0f..1f && dur > 0L) MediaRepo.seek(app, (dur * f).toLong())
            }
            "endGuidance" -> {
                if (!com.example.carlauncher.nav.NavPick.visible && NavStateRepo.state.value.active) {
                    val result = com.example.carlauncher.nav.AmapStatus.endGuidance(app, fromPanel = true)
                    if (result != com.example.carlauncher.nav.NavEnd.SENT) {
                        android.widget.Toast.makeText(app, result.text, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            "openNav" -> {
                AppRepository.findNavigator(app)?.let { AppRepository.launch(app, it) }
            }
            "openApp" -> {
                val pkg = intent.getStringExtra("key")?.trim().orEmpty()
                if (pkg.isNotBlank()) {
                    runCatching {
                        val launch = app.packageManager.getLaunchIntentForPackage(pkg)
                            ?: app.packageManager.getLeanbackLaunchIntentForPackage(pkg)
                        launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { app.startActivity(it) }
                    }.onFailure { Log.w(TAG, "打开应用 $pkg 失败", it) }
                }
            }
            "pluginClick" -> intent.getStringExtra("key")?.let { CardPlugins.click(app, it) }
            "pluginAction" -> {
                val key = intent.getStringExtra("key")
                val action = intent.getStringExtra("action")
                if (!key.isNullOrBlank() && !action.isNullOrBlank()) {
                    CardPlugins.click(app, key, action = action)
                }
            }
            "pluginOpen" -> intent.getStringExtra("key")?.let { CardPlugins.openInPlugin(app, it) }
            "seekMs" -> {
                val ms = intent.getLongExtra("ms", -1L)
                if (ms >= 0L) MediaRepo.seek(app, ms)
            }
            "voiceCancel" -> {
                com.example.carlauncher.voice.VoiceLinkHub.cancel(app, "灵动岛取消")
            }
            "system" -> handleSystemCommand(app, intent)
            "navPick", "navPickCancel" -> Unit // 旧版顶部面板的迟到事件不能操作新卡片
        }
    }

    /** 灵动岛媒体页切换音源：与桌面音乐页的「默认音乐软件」选择保持一致 */
    private fun switchMusicSource(app: Context, pkg: String) {
        Log.i(TAG, "切换音源 -> $pkg")
        if (pkg == UsbPlayer.PKG) {
            val action = MediaRepo.noteSourceSwitch(pkg)
            scope.launch {
                runCatching {
                    // 先掐掉外面那一路，避免两路声音叠在一起；再接着上次听到的位置放
                    MediaRepo.pauseOthers(app, action)
                    val list = withContext(Dispatchers.IO) { UsbStorage.trackList(app) }
                    if (list.isNotEmpty() && action == MediaRepo.playbackAction()) UsbPlayer.resume(app, list)
                }.onFailure { Log.w(TAG, "切换到 U 盘音源失败", it) }
                runCatching { pushState(app) }
            }
            return
        }
        val action = MediaRepo.userAction()
        scope.launch {
            val target = withContext(Dispatchers.IO) {
                MusicEngine.installed(app).firstOrNull { it.pkg == pkg }
            }
            if (action != MediaRepo.playbackAction()) return@launch
            if (target == null) {
                Log.w(TAG, "切换音源失败：未找到 $pkg")
                return@launch
            }
            UsbPlayer.stop()
            Prefs.setMusicApp(app, pkg)
            // 不打开目标 App 的界面：直接让目标音源在后台继续播放（有暂停会话则恢复，
            // QQ 这类走专用广播），同时把旧音源压停并立刻刷新灵动岛来源与曲目
            MediaRepo.switchToSource(app, pkg)
        }
    }

    /** 灵动岛「控制」页回传：音量、亮度、WLAN、蓝牙 */
    private fun handleSystemCommand(app: Context, intent: Intent) {
        val key = intent.getStringExtra("key") ?: return
        when (key) {
            "volume" -> {
                val f = intent.getFloatExtra("value", -1f)
                if (f < 0f) return
                // 车机实际音量由 com.syu.ms 的功放主音量控制（0..36），Android 媒体流被锁在最大档
                val syuOk = runCatching { SyuAudio.setFraction(app, f) }.getOrDefault(false)
                if (syuOk) com.example.carlauncher.scene.ManualHabits.volume(true)
                Log.i(TAG, "system volume f=$f -> syu=$syuOk")
                if (!syuOk) {
                    val result = runCatching {
                        val am = app.getSystemService(AudioManager::class.java) ?: error("no AudioManager")
                        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                        val target = (f.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                        val after = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                        if (after == target) com.example.carlauncher.scene.ManualHabits.volume(false)
                        "target=$target after=$after"
                    }
                    Log.i(TAG, "system volume fallback -> ${result.getOrNull() ?: result.exceptionOrNull()}")
                }
            }
            "brightness" -> {
                val f = intent.getFloatExtra("value", -1f)
                if (f < 0f) return
                val v = (f.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
                val direct = runCatching {
                    Settings.System.putInt(
                        app.contentResolver,
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                    )
                    Settings.System.putInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS, v)
                    Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1) == v
                }.getOrDefault(false)
                Log.i(TAG, "system brightness f=$f -> direct=$direct")
                if (!direct) {
                    scope.launch(Dispatchers.IO) {
                        val out = runCatching {
                            RootShell.execFast(
                                "settings put system screen_brightness_mode 0; settings put system screen_brightness $v",
                                2500
                            )
                        }.getOrNull()
                        Log.i(TAG, "system brightness root v=$v -> $out")
                        val bad = out == null || out.contains("Permission denied") ||
                            out.contains("Security exception") || out.contains("Error")
                        if (bad) {
                            // 没有 root 也拿不到 WRITE_SETTINGS 时，引导去系统页授权，
                            // 授权后上面的 direct 通道即可生效，不必依赖 root。
                            withContext(Dispatchers.Main) {
                                runCatching {
                                    val uri = android.net.Uri.parse("package:${app.packageName}")
                                    val it = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                                        .setData(uri)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    app.startActivity(it)
                                    android.widget.Toast.makeText(
                                        app, "请允许「修改系统设置」以调节亮度", android.widget.Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    }
                }
            }
            "wifi" -> {
                val on = intent.getBooleanExtra("on", false)
                val direct = runCatching {
                    val wm = app.getSystemService(WifiManager::class.java) ?: error("no WifiManager")
                    wm.setWifiEnabled(on)
                }.getOrDefault(false)
                Log.i(TAG, "system wifi on=$on -> direct=$direct")
                if (!direct) {
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            val out = RootShell.execFast("/system/bin/svc wifi ${if (on) "enable" else "disable"}", 3500)
                            Log.i(TAG, "system wifi root on=$on -> $out")
                            val bad = out == null || out.contains("Permission denied") ||
                                out.contains("Security exception") || out.contains("Error")
                            if (bad) {
                                withContext(Dispatchers.Main) {
                                    runCatching {
                                        val it = Intent(Settings.ACTION_WIFI_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        app.startActivity(it)
                                        android.widget.Toast.makeText(
                                            app, "请在系统设置中切换 WLAN", android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                        }.onFailure { Log.w(TAG, "切换 WLAN 失败", it) }
                    }
                }
            }
            "bt" -> {
                val on = intent.getBooleanExtra("on", false)
                val direct = runCatching {
                    val bm = app.getSystemService(android.bluetooth.BluetoothManager::class.java)
                    val adapter = bm?.adapter ?: error("no BluetoothAdapter")
                    if (android.os.Build.VERSION.SDK_INT >= 31 &&
                        app.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                        return@runCatching false
                    if (on) adapter.enable() else adapter.disable()
                }.getOrDefault(false)
                Log.i(TAG, "system bt on=$on -> direct=$direct")
                if (!direct) {
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            val out = RootShell.execFast("/system/bin/svc bluetooth ${if (on) "enable" else "disable"}", 3500)
                            Log.i(TAG, "system bt root on=$on -> $out")
                        }.onFailure { Log.w(TAG, "切换蓝牙失败", it) }
                    }
                }
            }
        }
    }

    /** 读取当前连接的 WLAN 名称（去掉系统返回的引号与未知占位） */
    private fun wifiSsid(app: Context, wm: WifiManager?): String {
        return runCatching {
            val raw = wm?.connectionInfo?.ssid?.trim()?.trim('"').orEmpty()
            if (raw.isBlank() || raw == "<unknown ssid>" || raw.equals("0x", true)) "" else raw.take(24)
        }.getOrDefault("")
    }
}

/** 当前连接的蓝牙设备名：优先 A2DP / HFP 代理里的已连接设备，兜底取唯一已配对设备 */
private object BtLink {
    @Volatile private var name: String = ""
    private var app: Context? = null
    private var started = false
    private val profiles = HashMap<Int, BluetoothProfile>()

    private fun update() {
        val ctx = app ?: return
        if (android.os.Build.VERSION.SDK_INT >= 31 &&
            ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            name = ""
            return
        }
        val connected = runCatching {
            val names = profiles.values.flatMap { p ->
                runCatching { p.connectedDevices }.getOrDefault(emptyList())
            }.mapNotNull { it?.name?.trim()?.takeIf { n -> n.isNotBlank() } }
            names.firstOrNull()
        }.getOrNull()
        if (!connected.isNullOrBlank()) {
            name = connected.take(24)
            return
        }
        val linked = CarBt.connected || SystemStatus.isBluetoothConnected(ctx)
        if (!linked) {
            name = ""
            return
        }
        name = runCatching {
            val bm = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java)
            val bonded = bm?.adapter?.bondedDevices.orEmpty()
            if (bonded.size == 1) bonded.first().name?.trim().orEmpty().take(24) else ""
        }.getOrDefault("")
    }

    private val listener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (proxy != null) {
                profiles[profile] = proxy
                update()
            }
        }
        override fun onServiceDisconnected(profile: Int) {
            profiles.remove(profile)
            update()
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            update()
        }
    }

    @SuppressLint("MissingPermission", "UnspecifiedRegisterReceiverFlag")
    fun connectedName(ctx: Context): String {
        val appCtx = ctx.applicationContext
        if (!started) {
            started = true
            app = appCtx
            runCatching {
                val filter = IntentFilter().apply {
                    addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
                    addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                    addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED")
                    addAction("android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED")
                }
                appCtx.registerReceiver(receiver, filter)
            }
            runCatching {
                val adapter = appCtx.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
                adapter?.getProfileProxy(appCtx, listener, BluetoothProfile.A2DP)
                adapter?.getProfileProxy(appCtx, listener, BluetoothProfile.HEADSET)
            }
        }
        runCatching { update() }
        return name
    }
}

/** Voice and scene requests can overlap. Preserve the first reply to each recent request. */
internal class IslandVerbAcks {
    private val replies = linkedMapOf<Long, Boolean>()
    @Synchronized fun record(id: Long, ok: Boolean) {
        if (id <= 0L || id in replies) return
        replies[id] = ok
        if (replies.size > 32) replies.remove(replies.keys.first())
    }
    @Synchronized fun result(id: Long) = replies[id]
}

/** 桌面清单里注册的桥梁入口：接收灵动岛插件的心跳与操作命令 */
class IslandHostReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val app = context?.applicationContext ?: return
        when (intent?.action) {
            IslandBridge.ACTION_PANEL_DOWN ->
                IslandBridge.panelDown(app, intent.getStringExtra(IslandWireProtocol.EXTRA_SESSION))
            IslandBridge.ACTION_HELLO -> {
                val i = intent
                val caps = i.getStringArrayListExtra(IslandWireProtocol.EXTRA_CAPS)
                    ?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
                val proto = if (i.hasExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION)) {
                    i.getIntExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION, 0)
                } else null
                val expanded = if (i.hasExtra(IslandWireProtocol.EXTRA_EXPANDED)) {
                    i.getBooleanExtra(IslandWireProtocol.EXTRA_EXPANDED, true)
                } else true
                IslandBridge.hello(
                    app,
                    i.getBooleanExtra("backdrop", false),
                    i.getStringExtra(IslandWireProtocol.EXTRA_SESSION),
                    i.getIntExtra("refreshMs", 150),
                    protocolVersion = proto,
                    capabilities = caps,
                    expanded = expanded
                )
            }
            IslandBridge.ACTION_CMD -> IslandBridge.handleCommand(app, intent)
        }
    }
}
