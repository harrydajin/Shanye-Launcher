package com.shanoye.island

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

/**
 * 灵动岛插件的常驻悬浮窗服务。
 *
 * 自己负责悬浮窗、Compose 界面、偏好与与桌面的订阅心跳；只通过广播桥从桌面
 * 获取媒体/天气/导航/插件动态，并把播放、切歌、打开音乐、点击组件等命令回给桌面。
 */
class DynamicIslandService : Service(), LifecycleOwner, SavedStateRegistryOwner {

    companion object {
        private const val TAG = "IslandService"
        private const val CHANNEL_ID = "island_fg"
        private const val NOTIF_ID = 7301
        private const val STATE_TIMEOUT_MS = 10_000L

        @Volatile
        private var instance: DynamicIslandService? = null
        @Volatile
        private var settingsVisible = false
        @Volatile
        private var lastStateAtElapsed = 0L
        @Volatile
        private var lastFullscreen = false
        /** 主线程读写：上一次解析到的行驶态，仅在变化时打日志便于真机核对 */
        private var lastCarDriving: Boolean? = null

        /** 给设置页诊断面板读取的桌面桥状态 */
        data class Status(
            val running: Boolean,
            val online: Boolean,
            /** 距最后一次收到桌面状态多久；-1 表示还没有收到过 */
            val ageMs: Long,
            val fullscreen: Boolean
        )

        internal fun panelReady() = instance?.windowsReady() == true

        fun bridgeStatus(): Status {
            val running = instance != null
            val age = if (lastStateAtElapsed > 0L) {
                (SystemClock.elapsedRealtime() - lastStateAtElapsed).coerceAtLeast(0L)
            } else -1L
            return Status(
                running = running,
                online = panelReady() && age in 0..STATE_TIMEOUT_MS,
                ageMs = age,
                fullscreen = lastFullscreen
            )
        }

        /** 灵动岛设置页在前台时临时隐藏悬浮窗，避免盖住标题和调节项 */
        fun setSettingsVisible(visible: Boolean) {
            settingsVisible = visible
            instance?.applyRootVisibility()
        }

        fun canDraw(ctx: Context): Boolean =
            runCatching { Settings.canDrawOverlays(ctx) }.getOrDefault(false)

        fun start(ctx: Context) {
            if (!Prefs.enabled(ctx)) return
            if (!canDraw(ctx)) {
                Log.w(TAG, "没有悬浮窗权限，跳过灵动岛")
                return
            }
            runCatching {
                ContextCompat.startForegroundService(
                    ctx.applicationContext,
                    Intent(ctx, DynamicIslandService::class.java)
                )
            }.onFailure { Log.w(TAG, "拉起灵动岛服务失败", it) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.applicationContext.stopService(Intent(ctx, DynamicIslandService::class.java)) }
        }

        fun sync(ctx: Context) {
            if (Prefs.enabled(ctx) && canDraw(ctx)) start(ctx) else stop(ctx)
        }

        /** 设置页修改了玻璃挡位/刷新频率后立刻通知运行中的服务 */
        fun refreshConfig(ctx: Context) {
            instance?.sendHello()
        }
    }

    private lateinit var wm: WindowManager
    private var root: ComposeView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    /** 收起态贴在胶囊位置的透明触摸代理窗口：主窗口此时不可触摸，由它接住点击再展开 */
    private var touchProxy: View? = null
    private var proxyParams: WindowManager.LayoutParams? = null
    private var islandExpanded = false
    private var islandEdge = false
    private var panelRect: IntArray? = null
    private var mainBaseFlags = 0
    private val expandTick = mutableIntStateOf(0)
    /** 收起态向下滑时直接展开面板（与点击的语义分开：极细边点击只回常规胶囊） */
    private val swipeExpandTick = mutableIntStateOf(0)
    /** 收起态在胶囊上向上滑动时触发极细边 */
    private val edgeTick = mutableIntStateOf(0)
    /** 面板外点击 / 屏幕熄灭时让 Compose 侧收起 */
    private val collapseTick = mutableStateOf(IslandCollapse())
    private fun requestCollapse(fromVoice: Boolean = false) {
        collapseTick.value = IslandCollapse(collapseTick.value.seq + 1, fromVoice)
    }
    /** 透明代理被按下时同步给 Compose，用于恢复收起态的挤压回弹动画 */
    private val proxyPressed = mutableStateOf(false)
    /** 息屏期间暂停时钟、流光与心跳，避免常驻空耗 */
    private val screenOn = mutableStateOf(true)

    private val state = mutableStateOf(IslandState(night = false))
    private val voice = mutableStateOf(IslandVoice())
    private val navPick = mutableStateOf<IslandNavPick?>(null)
    val events = MutableSharedFlow<IslandActivity>(extraBufferCapacity = 12)
    val bubbles = MutableSharedFlow<IslandBubbleMessage>(extraBufferCapacity = 8)
    private var artBmp: Bitmap? = null
    private var appIconBmp: Bitmap? = null
    private var appIconPkg: String = ""
    /** 本进程包图标兜底也查不到时的包名，避免每个状态广播都重复查 PackageManager */
    private var iconMissPkg: String = ""
    /** 整首歌词按 lyricKey 做 LRU 缓存，广播丢帧/过期时继续用上一次拿到的完整时间轴 */
    private val lyricCache = object : LinkedHashMap<String, List<IslandLyricLine>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<IslandLyricLine>>?): Boolean =
            size > 8
    }
    /** 每次服务实例启动生成一个新会话号，桌面据此判断插件重装/重启并强制重推一次状态 */
    private val sessionId: String = java.util.UUID.randomUUID().toString()
    private val messageGate = IslandMessageGate(sessionId)
    @Volatile private var destroyed = false
    @Volatile private var lastGateLogAt = 0L

    // 壁纸磨砂底图：只在绘制阶段读取，避免每帧状态更新触发整棵界面重组
    private val backdropState = mutableStateOf<IslandBackdrop?>(null)
    private val backdropChannel = Channel<BackdropPacket>(Channel.CONFLATED)
    @Volatile private var backdropEpoch = 0L
    @Volatile private var backdropRecvSeq = 0L
    @Volatile private var backdropLatestSeq = 0L

    private data class BackdropPacket(
        val bytes: ByteArray,
        val screenW: Int,
        val screenH: Int,
        val seq: Long,
        val epoch: Long
    )

    private data class StateExtras(
        val art: ByteArray? = null,
        val artClear: Boolean = false,
        val appIcon: ByteArray? = null,
        val appIconClear: Boolean = false,
        val lyricAll: String? = null,
        val lyricKey: String? = null
    )

    private data class PendingState(val raw: String, val extras: StateExtras)

    private val stateLock = Any()
    private var pendingState: PendingState? = null
    private var pendingClear = false
    /** 合并后的状态只唤醒一次串行后台 worker，解析/解码/查图标都在 IO/Default 完成 */
    private val stateWake = Channel<Unit>(Channel.CONFLATED)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private var bridgeRx: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        destroyed = false
        HostBridge.bindSession(sessionId)
        screenOn.value = runCatching {
            (getSystemService(PowerManager::class.java)?.isInteractive) ?: true
        }.getOrDefault(true)
        state.value = state.value.copy(night = systemNight())
        startAsForeground()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        registerBridgeReceiver()
        startStateWorker()
        startBackdropDecoder()
        BubbleSoundPlayer.preload(applicationContext)
        PluginReport.push(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 桌面宿主按「开机自启」配置直接拉起本服务时会带这个 action；插件内开关被关掉时立即退出
        if (intent?.action == "com.shanoye.island.action.BOOT_START" && !Prefs.bootStart(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Prefs.enabled(this) || !canDraw(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!heartbeatStarted) {
            heartbeatStarted = true
            attachPanel()
            startHeartbeat()
        } else if (windowsReady()) sendHello() else repairPanel()
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val cfgNight = (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (state.value.night != cfgNight) state.value = state.value.copy(night = cfgNight)
        // 分辨率/密度变化后主窗口仍是旧尺寸会偏移，这里同步更新整屏画布大小
        val dm = resources.displayMetrics
        layoutParams?.let { lp ->
            if (lp.width != dm.widthPixels || lp.height != dm.heightPixels) {
                lp.width = dm.widthPixels
                lp.height = dm.heightPixels
                root?.let { v -> runCatching { wm.updateViewLayout(v, lp) } }
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        mainHandler.removeCallbacks(checkPanel)
        mainHandler.removeCallbacks(retryPanel)
        reportDown()
        if (instance === this) {
            instance = null
            lastStateAtElapsed = 0L
            lastFullscreen = false
        }
        bridgeRx?.let { runCatching { unregisterReceiver(it) } }
        bridgeRx = null
        backdropChannel.close()
        stateWake.close()
        synchronized(stateLock) {
            pendingState = null
            pendingClear = false
        }
        backdropState.value = null
        proxyPressed.value = false
        scope.cancel()
        removePanel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        runCatching { stopForeground(true) }
        PluginReport.push(applicationContext)
        super.onDestroy()
    }

    private fun buildNotification(): android.app.Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle("灵动岛运行中")
            .setContentText("顶部胶囊 · 歌词与组件动态")
            .setContentIntent(pi)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    /** 常驻悬浮窗挂在系统上，按前台服务运行，更新/开机后才能被系统允许自启 */
    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        runCatching {
            val ch = NotificationChannel(CHANNEL_ID, "灵动岛", NotificationManager.IMPORTANCE_LOW).apply {
                description = "顶部胶囊常驻运行提示"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            nm.createNotificationChannel(ch)
        }
        val n = buildNotification()
        runCatching { startForeground(NOTIF_ID, n) }
            .onFailure { Log.w(TAG, "startForeground 失败", it) }
    }

    private fun systemNight(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun applyRootVisibility() {
        mainHandler.post {
            val visible = !settingsVisible && screenOn.value
            root?.visibility = if (visible) View.VISIBLE else View.GONE
            // 主窗口常驻整屏但始终不接收触摸，交互全部由透明代理窗口转发
            touchProxy?.visibility = if (visible) View.VISIBLE else View.GONE
        }
    }

    private fun gate(kind: IslandMessageKind, i: Intent): Boolean {
        val hasProto = i.hasExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION)
        val proto = if (hasProto) i.getIntExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION, 0) else null
        val session = i.getStringExtra(IslandWireProtocol.EXTRA_SESSION)
        val seq = if (i.hasExtra(IslandWireProtocol.EXTRA_MSG_SEQ)) {
            i.getLongExtra(IslandWireProtocol.EXTRA_MSG_SEQ, 0L)
        } else null
        val hostId = i.getStringExtra(IslandWireProtocol.EXTRA_HOST_ID)
        val result = messageGate.accept(kind, proto, session, seq, hostId)
        if (result == IslandGateResult.ACCEPT) return true
        val now = SystemClock.elapsedRealtime()
        if (now - lastGateLogAt >= 3000L) {
            lastGateLogAt = now
            Log.w(TAG, "丢弃广播 kind=$kind result=$result accepted=${messageGate.accepted} rejected=${messageGate.rejected}")
        }
        return false
    }

    private fun logOversize(kind: String, actual: Int, max: Int) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastGateLogAt >= 3000L) {
            lastGateLogAt = now
            Log.w(TAG, "丢弃超限广播 kind=$kind size=$actual max=$max")
        }
    }

    private fun registerBridgeReceiver() {
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val i = intent ?: return
                when (i.action) {
                    HostBridge.ACTION_HOST_HELLO -> {
                        val proto = if (i.hasExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION)) {
                            i.getIntExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION, 0)
                        } else null
                        val session = i.getStringExtra(IslandWireProtocol.EXTRA_SESSION)
                        val hostId = i.getStringExtra(IslandWireProtocol.EXTRA_HOST_ID)
                        if (messageGate.onHostHello(proto, session, hostId)) {
                            Log.i(TAG, "宿主实例握手完成 hostId=${hostId.orEmpty().take(8)}")
                        }
                    }
                    IslandWireProtocol.ACTION_PANEL_PROBE -> {
                        if (windowsReady()) sendHello() else repairPanel()
                    }
                    HostBridge.ACTION_STATE -> handleState(i)
                    HostBridge.ACTION_EVENT -> {
                        if (!gate(IslandMessageKind.EVENT, i)) return
                        val raw = i.getStringExtra("event") ?: return
                        if (raw.length > IslandWireLimits.MAX_EVENT_JSON_CHARS) {
                            logOversize("event", raw.length, IslandWireLimits.MAX_EVENT_JSON_CHARS)
                            return
                        }
                        IslandJson.parseEvent(raw)?.let { events.tryEmit(it) }
                    }
                    HostBridge.ACTION_VOICE -> {
                        if (!gate(IslandMessageKind.VOICE, i)) return
                        val raw = i.getStringExtra("voice") ?: return
                        if (raw.length > IslandWireLimits.MAX_VOICE_JSON_CHARS) {
                            logOversize("voice", raw.length, IslandWireLimits.MAX_VOICE_JSON_CHARS)
                            return
                        }
                        IslandJson.parseVoice(raw)?.let {
                            val prevPhase = voice.value.phase
                            if (prevPhase != it.phase) {
                                Log.i(TAG, "语音状态 $prevPhase→${it.phase} seq=${it.seq}")
                            }
                            voice.value = it
                        }
                    }
                    HostBridge.ACTION_NAV_PICK -> {
                        if (!gate(IslandMessageKind.NAV_PICK, i)) return
                        val raw = i.getStringExtra("navPick")
                        if (raw != null && raw.length > IslandWireLimits.MAX_NAV_PICK_JSON_CHARS) {
                            logOversize("navPick", raw.length, IslandWireLimits.MAX_NAV_PICK_JSON_CHARS)
                            return
                        }
                        navPick.value = IslandJson.parseNavPick(raw)
                    navPick.value?.takeIf { it.side }?.let { current ->
                        android.os.Handler(mainLooper).postDelayed({
                            if (navPick.value === current) navPick.value = null
                        }, 55000L)
                    }
                    }
                    HostBridge.ACTION_BUBBLE -> {
                        if (!gate(IslandMessageKind.BUBBLE, i)) return
                        val raw = i.getStringExtra("bubble") ?: return
                        if (raw.length > IslandWireLimits.MAX_BUBBLE_JSON_CHARS) {
                            logOversize("bubble", raw.length, IslandWireLimits.MAX_BUBBLE_JSON_CHARS)
                            return
                        }
                        IslandJson.parseBubble(raw)?.let {
                            Log.i(TAG, "收到气泡 id=${it.id} title=${it.title} prio=${it.priority}")
                            bubbles.tryEmit(it)
                        }
                    }
                    HostBridge.ACTION_HOST_VERB -> {
                        if (!gate(IslandMessageKind.HOST_VERB, i)) return
                        handleHostVerb(i.getStringExtra("verb").orEmpty(), i.getLongExtra("requestId", 0L))
                    }
                    HostBridge.ACTION_BACKDROP -> handleBackdrop(i)
                    Intent.ACTION_SCREEN_OFF -> {
                        screenOn.value = false
                        if (!Prefs.pinned(this@DynamicIslandService)) requestCollapse()
                        applyRootVisibility()
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        screenOn.value = true
                        applyRootVisibility()
                        if (windowsReady()) sendHello() else repairPanel()
                    }
                }
            }
        }
        // 桌面状态/事件只接受同签名生态应用（桌面）发来的广播，避免第三方伪造状态/命令。
        // 系统亮灭屏属于系统保护广播，单独用无权限 filter 注册，避免被签名权限挡住。
        val hostFilter = IntentFilter().apply {
            addAction(IslandWireProtocol.ACTION_PANEL_PROBE)
            addAction(HostBridge.ACTION_STATE)
            addAction(HostBridge.ACTION_EVENT)
            addAction(HostBridge.ACTION_VOICE)
            addAction(HostBridge.ACTION_NAV_PICK)
            addAction(HostBridge.ACTION_BUBBLE)
            addAction(HostBridge.ACTION_HOST_VERB)
            addAction(HostBridge.ACTION_HOST_HELLO)
            addAction(HostBridge.ACTION_BACKDROP)
        }
        val systemFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        val perm = "com.example.carlauncher.permission.ECOSYSTEM_IPC"
        val hostOk = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(rx, hostFilter, perm, null, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(rx, hostFilter, perm, null)
            }
        }.onFailure { Log.w(TAG, "注册桌面状态监听失败", it) }.isSuccess
        val sysOk = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(rx, systemFilter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(rx, systemFilter)
            }
        }.onFailure { Log.w(TAG, "注册亮灭屏监听失败", it) }.isSuccess
        if (hostOk || sysOk) bridgeRx = rx
    }

    /** 宿主下发的界面控制：语音助手可直接收起/展开灵动岛、切换保持展开与歌词显示 */
    private fun handleHostVerb(verb: String, id: Long) {
        Log.i(TAG, "收到宿主控制 verb=$verb expanded=$islandExpanded")
        when (verb) {
            HostBridge.VERB_COLLAPSE -> {
                        // 即使服务侧记录已是收起态也照样通知界面，并强制重绘一帧，
                        // 防止界面层残留旧面板时收不回去。
                        requestCollapse(fromVoice = id > 0L)
                        kickComposeRedraw()
                    }
            HostBridge.VERB_EXPAND -> expandTick.intValue += 1
            HostBridge.VERB_PIN_ON -> Prefs.setPinned(this, true)
            HostBridge.VERB_PIN_OFF -> Prefs.setPinned(this, false)
            HostBridge.VERB_LYRICS_ON -> Prefs.setLyrics(this, true)
            HostBridge.VERB_LYRICS_OFF -> Prefs.setLyrics(this, false)
            else -> return
        }
        if (id <= 0L) return
        fun checkResult(remaining: Int) {
            if (destroyed) return
            val ok = when (verb) {
                HostBridge.VERB_COLLAPSE -> !islandExpanded
                HostBridge.VERB_EXPAND -> islandExpanded
                HostBridge.VERB_PIN_ON -> Prefs.pinned(this)
                HostBridge.VERB_PIN_OFF -> !Prefs.pinned(this)
                HostBridge.VERB_LYRICS_ON -> Prefs.lyrics(this)
                else -> !Prefs.lyrics(this)
            }
            if (ok || remaining == 0) HostBridge.acknowledgeVerb(this, id, ok)
            else mainHandler.postDelayed({ checkResult(remaining - 1) }, 60L)
        }
        checkResult(11)
    }

    /** 只做门卫/大小检查并入队，JSON 解析、图片解码、查包图标全部交给后台串行 worker */
    private fun handleState(i: Intent) {
        if (!gate(IslandMessageKind.STATE, i)) return
        val raw = i.getStringExtra("state") ?: return
        if (raw.length > IslandWireLimits.MAX_STATE_JSON_CHARS) {
            logOversize("state", raw.length, IslandWireLimits.MAX_STATE_JSON_CHARS)
            return
        }
        val incoming = extractStateExtras(i)
        synchronized(stateLock) {
            val merged = mergeExtras(pendingState?.extras ?: StateExtras(), incoming)
            pendingState = PendingState(raw, merged)
            pendingClear = false
        }
        stateWake.trySend(Unit)
    }

    private fun extractStateExtras(i: Intent): StateExtras {
        var art = i.getByteArrayExtra("art")
        var artClear = i.getBooleanExtra("artClear", false)
        if (art != null && (art.isEmpty() || art.size > IslandWireLimits.MAX_ART_BYTES)) {
            logOversize("art", art.size, IslandWireLimits.MAX_ART_BYTES)
            art = null
            // 封面已更换但本次图片超限/不可用：清掉旧封面，避免封面与歌曲错配
            artClear = true
        }
        var appIcon = i.getByteArrayExtra("appIcon")
        var appIconClear = i.getBooleanExtra("appIconClear", false)
        if (appIcon != null && (appIcon.isEmpty() || appIcon.size > IslandWireLimits.MAX_ICON_BYTES)) {
            logOversize("appIcon", appIcon.size, IslandWireLimits.MAX_ICON_BYTES)
            appIcon = null
            appIconClear = true
        }
        var lyricAll = i.getStringExtra("lyricAll")
        var lyricKey = i.getStringExtra("lyricKey")?.take(IslandWireLimits.MAX_MEDIUM_TEXT)
        if (lyricAll != null && lyricAll.length > IslandWireLimits.MAX_LYRIC_JSON_CHARS) {
            logOversize("lyricAll", lyricAll.length, IslandWireLimits.MAX_LYRIC_JSON_CHARS)
            lyricAll = null
            lyricKey = null
        }
        return StateExtras(art, artClear, appIcon, appIconClear, lyricAll, lyricKey)
    }

    private fun mergeExtras(old: StateExtras, new: StateExtras): StateExtras {
        val artSpecified = new.art != null || new.artClear
        val iconSpecified = new.appIcon != null || new.appIconClear
        val lyricSpecified = new.lyricAll != null || new.lyricKey != null
        return StateExtras(
            art = if (artSpecified) new.art else old.art,
            artClear = if (artSpecified) new.artClear else old.artClear,
            appIcon = if (iconSpecified) new.appIcon else old.appIcon,
            appIconClear = if (iconSpecified) new.appIconClear else old.appIconClear,
            lyricAll = if (lyricSpecified) new.lyricAll else old.lyricAll,
            lyricKey = if (lyricSpecified) new.lyricKey else old.lyricKey
        )
    }

    private fun startStateWorker() {
        scope.launch(Dispatchers.Default) {
            for (wake in stateWake) {
                while (isActive) {
                    var job: PendingState? = null
                    var clear = false
                    synchronized(stateLock) {
                        val p = pendingState
                        if (p != null) {
                            job = p
                            pendingState = null
                            pendingClear = false
                        } else if (pendingClear) {
                            pendingClear = false
                            clear = true
                        }
                    }
                    val current = job
                    if (current != null) {
                        runCatching { processState(current.raw, current.extras) }
                            .onFailure { Log.w(TAG, "后台状态处理失败", it) }
                    } else if (clear) {
                        artBmp = null
                        appIconBmp = null
                        appIconPkg = ""
                        iconMissPkg = ""
                        lyricCache.clear()
                    } else {
                        break
                    }
                }
            }
        }
    }

    private fun processState(raw: String, extras: StateExtras) {
        val parsed = IslandJson.parseState(raw) ?: return
        val pkg = parsed.media.pkg

        extras.art?.let { bytes ->
            artBmp = IslandImageDecoder.decodeBounded(
                bytes,
                IslandWireLimits.MAX_ART_BYTES,
                IslandWireLimits.MAX_ART_SIDE,
                IslandWireLimits.MAX_ART_PIXELS
            )
        }
        if (extras.artClear) artBmp = null

        var iconSetThisRound = false
        if (extras.appIcon != null || extras.appIconClear) iconMissPkg = ""
        extras.appIcon?.let { bytes ->
            appIconBmp = IslandImageDecoder.decodeBounded(
                bytes,
                IslandWireLimits.MAX_ICON_BYTES,
                IslandWireLimits.MAX_ICON_SIDE,
                IslandWireLimits.MAX_ICON_PIXELS
            )
            appIconPkg = pkg
            iconSetThisRound = true
        }
        if (extras.appIconClear) {
            appIconBmp = null
            appIconPkg = ""
            iconSetThisRound = true
        }
        // 桌面只在切歌/切源时发图标 extra；服务重启、广播丢失或目标应用未带图标时，
        // 直接在本进程按包名补一次，确保来源角标不会因为错过一次广播而消失。
        if (pkg.isBlank()) {
            appIconBmp = null
            appIconPkg = ""
        } else {
            if (!iconSetThisRound && appIconPkg != pkg) {
                // 来源换了但这次没带新图标：不要沿用上一个应用的图标
                appIconBmp = null
                iconMissPkg = ""
            }
            appIconPkg = pkg
            if (appIconBmp == null && iconMissPkg != pkg) {
                appIconBmp = loadPackageIcon(pkg)
                if (appIconBmp == null) iconMissPkg = pkg
            }
        }

        val lKey = parsed.media.lyricKey
        if (extras.lyricAll != null && lKey.isNotBlank()) {
            val extraKey = extras.lyricKey
            if (extraKey.isNullOrBlank() || extraKey == lKey) {
                val full = IslandJson.parseLyricLines(extras.lyricAll)
                if (full.isNotEmpty()) lyricCache[lKey] = full else lyricCache.remove(lKey)
            }
        }
        val fullLyrics = if (lKey.isNotBlank()) lyricCache[lKey] ?: emptyList() else emptyList()
        val next = parsed.copy(
            media = parsed.media.copy(
                art = artBmp,
                appIcon = appIconBmp,
                lyricLines = fullLyrics
            )
        )
        val parsedAt = SystemClock.elapsedRealtime()
        mainHandler.post {
            if (destroyed) return@post
            // 把桌面颜色主题的强调色存一份给设置页：灵动岛设置里的高亮按钮与桌面颜色主题统一
            parsed.themeAccent?.let { accent ->
                Prefs.setHostThemeColors(
                    applicationContext,
                    accent,
                    parsed.themeOnAccent ?: accent
                )
            }
            lastStateAtElapsed = parsedAt
            lastFullscreen = parsed.fullscreen
            if (lastCarDriving != next.car.driving) {
                lastCarDriving = next.car.driving
                Log.i(TAG, "carScene driving=${next.car.driving} speed=${next.car.speedKph}")
            }
            state.value = next
        }
    }

    private fun loadPackageIcon(pkg: String): Bitmap? = runCatching {
        val d = packageManager.getApplicationIcon(pkg)
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        d.setBounds(0, 0, 64, 64)
        d.draw(c)
        bmp
    }.getOrNull()

    private fun handleBackdrop(i: Intent) {
        if (!gate(IslandMessageKind.BACKDROP, i)) return
        if (i.getBooleanExtra("clear", false)) {
            backdropEpoch += 1L
            val clearSeq = backdropRecvSeq + 1L
            backdropRecvSeq = clearSeq
            backdropLatestSeq = clearSeq
            backdropState.value = null
            return
        }
        val bytes = i.getByteArrayExtra("frame") ?: return
        if (bytes.isEmpty() || bytes.size > IslandWireLimits.MAX_BACKDROP_BYTES) {
            logOversize("backdrop", bytes.size, IslandWireLimits.MAX_BACKDROP_BYTES)
            return
        }
        val w = i.getIntExtra("screenW", 0)
        val h = i.getIntExtra("screenH", 0)
        if (w <= 0 || h <= 0 || w > IslandWireLimits.MAX_SCREEN_SIDE || h > IslandWireLimits.MAX_SCREEN_SIDE) return
        val seq = backdropRecvSeq + 1L
        backdropRecvSeq = seq
        backdropLatestSeq = seq
        backdropChannel.trySend(BackdropPacket(bytes, w, h, seq, backdropEpoch))
    }

    private fun startBackdropDecoder() {
        scope.launch {
            for (p in backdropChannel) {
                if (p.epoch != backdropEpoch || p.seq < backdropLatestSeq) continue
                val bmp = withContext(Dispatchers.Default) {
                    IslandImageDecoder.decodeBounded(
                        p.bytes,
                        IslandWireLimits.MAX_BACKDROP_BYTES,
                        IslandWireLimits.MAX_BACKDROP_SIDE,
                        IslandWireLimits.MAX_BACKDROP_PIXELS
                    )
                } ?: continue
                // 解码期间可能已经收到更新的帧或 clear：过期帧直接丢弃，避免旧画面盖回新画面
                if (p.epoch != backdropEpoch || p.seq < backdropLatestSeq) continue
                backdropState.value = IslandBackdrop(bmp.asImageBitmap(), p.screenW, p.screenH)
            }
        }
    }

    private fun startHeartbeat() {
        scope.launch {
            var tick = 0
            while (isActive) {
                val app = applicationContext
                if (screenOn.value) {
                    if (windowsReady()) sendHello() else repairPanel()
                    // 状态卡 TTL 是 2 分钟，顺便定期续期，避免桌面组件页显示成“等待插件数据”
                    if (tick % 6 == 0) PluginReport.push(app)
                }
                checkBridgeStale()
                tick++
                delay(3500L)
            }
        }
    }

    /** 桌面桥超过 10 秒没有任何状态时清掉媒体/导航/插件等易过期数据，避免停留在旧画面 */
    private fun checkBridgeStale() {
        val last = lastStateAtElapsed
        if (last <= 0L) return
        if (SystemClock.elapsedRealtime() - last <= STATE_TIMEOUT_MS) return
        val cur = state.value
        val empty = IslandState(night = cur.night)
        if (cur != empty) {
            state.value = empty
            voice.value = IslandVoice(seq = voice.value.seq)
            navPick.value = null
            lastFullscreen = false
            synchronized(stateLock) {
                if (pendingState == null) pendingClear = true
            }
            stateWake.trySend(Unit)
        }
    }

    private var heartbeatStarted = false
    private var attempts = 0
    private var checkingWindow = false
    private var reportedReady = false
    private val retryPanel = Runnable { attachPanel() }
    private val checkPanel = Runnable {
        if (destroyed) return@Runnable
        if (windowsReady()) {
            attempts = 0
            checkingWindow = false
            sendHello()
        } else {
            reportDown()
            removePanel()
            val wait = PanelPolicy.retryMs(attempts++)
            if (wait == null || !screenOn.value || !canDraw(this)) {
                checkingWindow = false
                if (screenOn.value) stopSelf()
            } else mainHandler.postDelayed(retryPanel, wait)
        }
    }

    private fun windowsReady() = !destroyed &&
        PanelPolicy.ready(root?.isAttachedToWindow == true, touchProxy?.isAttachedToWindow == true)

    private fun sendHello() {
        if (!windowsReady() || !screenOn.value) return
        reportedReady = true
        HostBridge.hello(applicationContext, Prefs.glassFrost(this), sessionId,
            Prefs.backdropRefreshMs(this), expanded = islandExpanded)
    }

    private fun reportDown() {
        if (reportedReady) HostBridge.panelDown(applicationContext, sessionId)
        reportedReady = false
    }

    private fun removePanel() {
        touchProxy?.let { runCatching { wm.removeViewImmediate(it) } }
        touchProxy = null
        proxyParams = null
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
        layoutParams = null
        HostBridge.panelBounds = null
        proxyPressed.value = false
    }

    private fun repairPanel() {
        if (!heartbeatStarted || checkingWindow || destroyed || !screenOn.value) return
        reportDown()
        attachPanel()
    }

    private fun attachPanel() {
        if (destroyed) return
        if (!Prefs.enabled(this) || !canDraw(this)) {
            checkingWindow = false
            stopSelf()
            return
        }
        checkingWindow = true
        removePanel()
        show()
        // addView 返回时可能尚未完成挂载，等两个窗口均就绪再上报。
        mainHandler.postDelayed(checkPanel, 350L)
        root?.post {
            if (checkingWindow && windowsReady()) {
                mainHandler.removeCallbacks(checkPanel)
                checkPanel.run()
            }
        }
    }

    private fun show() {
        if (root != null) return
        val dm = resources.displayMetrics
        mainBaseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        islandExpanded = false
        HostBridge.panelBounds = null
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@DynamicIslandService)
            setViewTreeSavedStateRegistryOwner(this@DynamicIslandService)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                DynamicIslandContent(
                    ctx = this@DynamicIslandService,
                    state = state.value,
                    backdrop = backdropState,
                    events = events,
                    bubbles = bubbles,
                    voice = voice.value,
                    navPick = navPick.value,
                    expandSignal = expandTick,
                    swipeExpandSignal = swipeExpandTick,
                    edgeSignal = edgeTick,
                    collapseSignal = collapseTick,
                    screenOn = screenOn.value,
                    proxyPressed = proxyPressed,
                    onExpandedChange = { exp -> applyExpandedState(exp) },
                    onEdgeStateChange = { edge -> islandEdge = edge },
                    onNavPickDismiss = { navPick.value = null },
                    onCollapsedRect = { l, t, r, b -> updateProxyRect(l, t, r, b) }
                )
            }
        }
        // 主视觉窗口全程铺满整屏，尺寸和位置永不变化，并且始终不可触摸；所有交互由透明代理窗口
        // 转发给主窗口的 Compose 树。这样展开面板外、收起胶囊外和极细边细条外的触摸都能穿透到下层应用，
        // 也不会触发部分车机 ROM 对整屏窗口缩放时的位移动画。
        val lp = WindowManager.LayoutParams(
            dm.widthPixels,
            dm.heightPixels,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            mainBaseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val proxy = View(this).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            isClickable = true
            var downX = 0f
            var downY = 0f
            var triggered = false
            var rootTouchActive = false
            var gestureForward = false
            var edgeTapAllowed = true
            val edgeSlop = dp(10)
            val expandSlop = dp(12)
            val tapSlop = dp(14)
            fun cancelRootTouch(e: MotionEvent) {
                if (rootTouchActive) {
                    cancelTouchToRoot(e)
                    rootTouchActive = false
                }
            }
            setOnTouchListener { v, e ->
                if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    // 面板外的触摸默认透传给下层应用；未开启保持展开时同时让面板收起。
                    // 不再以服务侧 islandExpanded 为前提，界面层残留展开面板时也借此恢复。
                    if (!Prefs.pinned(this@DynamicIslandService)) {
                        requestCollapse()
                        kickComposeRedraw()
                    }
                    return@setOnTouchListener true
                }
                if (islandExpanded) {
                    // 面板外点击「仅收起」模式：代理临时铺满全屏，面板外的第一下只负责收起并消费，
                    // 不再穿透点到下层应用；「收起并透传」模式仍保持面板大小的代理，让 ACTION_OUTSIDE 后触摸直落。
                    val consumeOutside = Prefs.outsideTapMode(this@DynamicIslandService) == Prefs.OUTSIDE_CONSUME &&
                        !Prefs.pinned(this@DynamicIslandService)
                    val r = panelRect
                    val inside = r != null && e.rawX >= r[0] && e.rawX <= r[2] && e.rawY >= r[1] && e.rawY <= r[3]
                    if (consumeOutside && !inside) {
                        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                            requestCollapse()
                        }
                        return@setOnTouchListener true
                    }
                    // 面板内触摸转发给整屏主窗口里的 Compose 面板
                    forwardTouchToRoot(e)
                    return@setOnTouchListener true
                }
                // 常规收起态也把触摸转发给 Compose：播放/暂停、导航、活动卡等胶囊内按钮直接响应，
                // 上滑进极细边、下滑展开和横向滑动仍由代理窗口的手势判定接管（触发时给 Compose 发 CANCEL）。
                // 极细边细条本身由代理窗口处理点击与手势；气泡显示时代理区域向下扩展，气泡内的触摸
                // （包括关闭按钮）转发给 Compose。极细边上方 30dp 内仅中间细条区域响应点击/手势，
                // 避免气泡把代理横向撑宽后，顶部状态栏区域的点击被误判成展开。
                val inEdgeBubbleArea = islandEdge && e.rawY > dp(30)
                val forward = !islandEdge || inEdgeBubbleArea
                gestureForward = forward
                edgeTapAllowed = !islandEdge ||
                    (e.rawY <= dp(30) && abs(e.rawX - dm.widthPixels / 2f) <= dp(96))
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX
                        downY = e.rawY
                        triggered = !forward && !edgeTapAllowed
                        proxyPressed.value = true
                        if (forward) {
                            forwardTouchToRoot(e)
                            rootTouchActive = true
                        }
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!triggered) {
                            val dx = e.rawX - downX
                            val dy = e.rawY - downY
                            val ax = abs(dx)
                            val ay = abs(dy)
                            // 上滑：只要垂直分量占优、位移过阈值就立即进极细边；不必等旧版 18dp 才识别
                            if (dy <= -edgeSlop && ay >= ax * 0.75f) {
                                triggered = true
                                proxyPressed.value = false
                                if (gestureForward) cancelRootTouch(e)
                                edgeTick.intValue += 1
                            } else if (dy >= expandSlop && ay >= ax * 0.75f) {
                                triggered = true
                                proxyPressed.value = false
                                if (gestureForward) cancelRootTouch(e)
                                swipeExpandTick.intValue += 1
                            } else if (ax >= dp(24) && ax > ay * 1.3f) {
                                // 明显横向滑动：吞掉手势，避免抬手时被当成点击展开
                                triggered = true
                                proxyPressed.value = false
                                if (gestureForward) cancelRootTouch(e)
                            } else if (gestureForward) {
                                forwardTouchToRoot(e)
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        proxyPressed.value = false
                        if (!triggered) {
                            val dx = e.rawX - downX
                            val dy = e.rawY - downY
                            val ax = abs(dx)
                            val ay = abs(dy)
                            // 快速轻扫可能只收到很少 MOVE 事件：抬手时按总位移兜底，上滑不再误判成点击展开
                            if (dy <= -dp(9) && ay >= ax * 0.75f) {
                                if (gestureForward) cancelRootTouch(e)
                                edgeTick.intValue += 1
                            } else if (dy >= dp(9) && ay >= ax * 0.75f) {
                                if (gestureForward) cancelRootTouch(e)
                                swipeExpandTick.intValue += 1
                            } else if (ax <= tapSlop && ay <= tapSlop) {
                                if (gestureForward) {
                                    forwardTouchToRoot(e)
                                    rootTouchActive = false
                                } else if (edgeTapAllowed) {
                                    v.performClick()
                                }
                            } else if (gestureForward) {
                                cancelRootTouch(e)
                            }
                            triggered = true
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        proxyPressed.value = false
                        if (gestureForward) cancelRootTouch(e)
                        true
                    }
                    else -> false
                }
            }
            setOnClickListener {
                expandTick.intValue += 1
            }
        }
        val proxyW = dm.widthPixels
        val plp = WindowManager.LayoutParams(
            dp(320),
            dp(70),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            mainBaseFlags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = ((proxyW - dp(320)) / 2).coerceAtLeast(0)
            y = 0
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // 先把主窗口挂上，再挂透明代理窗口（同一窗口类型，后添加在上面）；展开/收起都保持代理可见
        runCatching { wm.addView(view, lp) }
            .onSuccess {
                root = view
                layoutParams = lp
                runCatching { wm.addView(proxy, plp) }
                    .onSuccess {
                        touchProxy = proxy
                        proxyParams = plp
                    }
                    .onFailure { Log.w(TAG, "添加灵动岛触摸代理失败", it) }
                applyRootVisibility()
            }
            .onFailure { Log.w(TAG, "添加灵动岛窗口失败", it) }
    }

    /** 主窗口始终不可触摸；展开态由面板代理把触摸转发到主窗口 Compose 树 */
    private fun applyExpandedState(expanded: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { applyExpandedState(expanded) }
            return
        }
        val changed = islandExpanded != expanded
        islandExpanded = expanded
        if (expanded) proxyPressed.value = false
        // 即使状态值没变也重新套一次窗口可见性与代理几何：避免历史遗留的代理尺寸和界面状态不一致。
        applyRootVisibility()
        applyProxyLayout()
        // 展开/收起影响底图刷新频率：立刻把 expanded 告知桌面，收起态自动降频
        if (changed && screenOn.value) {
            sendHello()
        }
    }

    /** 请求主视觉窗口重绘一帧，用于状态回调丢失/旧画面残留时自愈 */
    private fun kickComposeRedraw() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { kickComposeRedraw() }
            return
        }
        val v = root ?: return
        runCatching {
            v.requestLayout()
            v.invalidate()
        }
    }

    /** 把代理窗口内的触摸坐标加上代理窗口原点后转发给整屏主窗口 */
    private fun forwardTouchToRoot(e: MotionEvent) {
        val v = root ?: return
        val lp = proxyParams
        val copy = MotionEvent.obtain(e)
        copy.offsetLocation((lp?.x ?: 0).toFloat(), (lp?.y ?: 0).toFloat())
        runCatching { v.dispatchTouchEvent(copy) }
        copy.recycle()
    }

    /** 取消转发到 Compose 的按压序列（手势被代理窗口识别为上滑/下滑/横滑时调用） */
    private fun cancelTouchToRoot(e: MotionEvent) {
        val v = root ?: return
        val lp = proxyParams
        val copy = MotionEvent.obtain(e)
        copy.action = MotionEvent.ACTION_CANCEL
        copy.offsetLocation((lp?.x ?: 0).toFloat(), (lp?.y ?: 0).toFloat())
        runCatching { v.dispatchTouchEvent(copy) }
        copy.recycle()
    }

    private fun updateProxyRect(left: Int, top: Int, right: Int, bottom: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { updateProxyRect(left, top, right, bottom) }
            return
        }
        if (right <= left || bottom <= top) return
        val bounds = intArrayOf(left, top, right, bottom)
        val changed = panelRect?.contentEquals(bounds) != true
        panelRect = bounds
        HostBridge.panelBounds = bounds
        applyProxyLayout()
        if (changed && islandExpanded && screenOn.value) {
            sendHello()
        }
    }

    /** 按当前状态应用代理窗口几何：仅收起模式展开时铺满全屏消费外点，其余状态贴合面板/胶囊 */
    private fun applyProxyLayout() {
        val p = touchProxy ?: return
        val lp = proxyParams ?: return
        val dmNow = resources.displayMetrics
        val full = islandExpanded && !Prefs.pinned(this) &&
            Prefs.outsideTapMode(this) == Prefs.OUTSIDE_CONSUME
        val l: Int
        val t: Int
        val r: Int
        val b: Int
        if (full) {
            l = 0; t = 0; r = dmNow.widthPixels; b = dmNow.heightPixels
        } else {
            val rect = panelRect ?: return
            l = rect[0]; t = rect[1]; r = rect[2]; b = rect[3]
        }
        val w = (r - l).coerceAtLeast(1)
        val h = (b - t).coerceAtLeast(1)
        if (lp.x == l && lp.y == t && lp.width == w && lp.height == h) return
        lp.x = l
        lp.y = t
        lp.width = w
        lp.height = h
        runCatching { wm.updateViewLayout(p, lp) }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
}

/** 主动语音收起保留当前回执，触屏收起仍然取消本轮语音。 */
data class IslandCollapse(val seq: Int = 0, val fromVoice: Boolean = false)
