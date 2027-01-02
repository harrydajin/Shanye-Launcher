package com.example.carlauncher.plugin

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.example.carlauncher.util.VirtualPane
import com.example.carlauncher.voice.VoiceBridge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 插件卡片上的一个动作按钮（协议 v2，可选） */
data class PluginButton(
    val id: String,
    val label: String
)

/** 一张插件卡的声明（来自插件 manifest，不是数据） */
data class PluginCardSpec(
    val pkg: String,
    val id: String,
    val title: String,
    val hint: String,
    val w: Int,
    val h: Int,
    val ttlSec: Int,
    val buttons: List<PluginButton> = emptyList(),
    /** 是否声明支持深链打开（数据里带 link 时生效） */
    val deepLink: Boolean = false
) {
    val key: String get() = PluginProtocol.keyOf(pkg, id)
}

/** v3：卡片数据可选的收起态常驻位信息 */
data class PluginPinned(
    val title: String = "",
    val value: String = "",
    val badge: String = ""
)

/** v3：清单里声明的插件设置项，宿主管理页自动渲染 */
data class PluginSettingSpec(
    val key: String,
    val label: String,
    /** toggle / choice / text */
    val type: String = "toggle",
    val defaultValue: String = "",
    val options: List<String> = emptyList()
)

/** 一个插件包：展示名 + 版本 + 它声明的卡 */
data class PluginPack(
    val pkg: String,
    val name: String,
    val version: String,
    val cards: List<PluginCardSpec>,
    /** 可选：在状态栏挂一枚小图标（已经在插件侧渲染成白色，桌面按顶栏明暗 tint） */
    val statusIcon: Bitmap? = null,
    val statusLabel: String = "",
    /** 清单里声明 autostart=true：支持由桌面在开机/恢复时按配置唤醒 */
    val supportsAutostart: Boolean = false,
    /** 可选：同签名插件的常驻前台服务类名，桌面可直接拉起（清单广播在部分车机开机阶段不可靠） */
    val bootService: String = "",
    /** 可选：同签名插件的透明代理界面，用于广播/服务直启被车机策略拦住时把插件进程带起来 */
    val bootActivity: String = "",
    /** v3 可选：插件在清单里声明的设置项 */
    val settings: List<PluginSettingSpec> = emptyList()
) {
    // 新清单和从缓存还原的清单走同一个入口，保留完整 cards 供非桌面场景使用。
    val pageCards = cards.filter { PluginProtocol.isPageCard(it.key) }
}

/** 某张卡当前的数据。at 是收到这条数据的时间，用来判 TTL */
data class PluginCardData(
    val value: String,
    val unit: String,
    val label: String,
    val subtitle: String,
    val progress: Float?,
    val color: Long?,
    val icon: Bitmap?,
    val badge: String = "",
    val link: String = "",
    /** v3：可选收起态常驻位 */
    val pinned: PluginPinned? = null,
    val at: Long
)

/** 插件数据的一次实质变化：灵动岛等实时展示位可以直接消费，不用另加协议 */
data class PluginCardEvent(
    val pkg: String,
    val pack: PluginPack,
    val spec: PluginCardSpec,
    val data: PluginCardData
)

/**
 * 插件卡片注册表。
 *
 * 插件通过 [PluginProtocol] 广播报清单、推数据；这里只做三件事：
 * 认包（必须是已安装应用）、限长（字符串/字节数上限）、缓存（桌面重启先顶上）。
 * 卡片怎么画完全由桌面决定，见 `ui/PluginCard.kt`。
 */
/** 插件健康状态：卡片总数、当前在线（未过 TTL）的数据卡数量、最近一次数据更新时间 */
data class PluginHealth(
    val totalCards: Int,
    val freshCards: Int,
    val lastUpdateAt: Long
) {
    fun summary(): String {
        if (totalCards <= 0) return "未声明卡片"
        if (lastUpdateAt <= 0L) return "尚未收到数据（0/$totalCards）"
        val ageSec = ((System.currentTimeMillis() - lastUpdateAt) / 1000L).coerceAtLeast(0L)
        val age = if (ageSec < 60) "${ageSec} 秒前" else "${ageSec / 60} 分钟前"
        return if (freshCards <= 0) "数据已过期（0/$totalCards）· 最近 $age"
        else "数据在线（$freshCards/$totalCards）· 最近 $age"
    }
}

object CardPlugins {

    private const val TAG = "CardPlugins"
    private const val CACHE_FILE = "plugin_cards.json"

    /** 插件卡片/状态图标解码后的最大边长与原始头尺寸上限 */
    private const val MAX_PLUGIN_ICON_DIM = 256
    private const val MAX_ICON_SOURCE_DIM = 1024

    /** pkg → 插件包 */
    val packs = mutableStateMapOf<String, PluginPack>()

    /** 数据发生实质变化时发出的实时事件流（灵动岛实时活动、声音/语音状态提示） */
    val events = MutableSharedFlow<PluginCardEvent>(extraBufferCapacity = 24)

    /** `plugin:pkg/id` → 数据 */
    val data = mutableStateMapOf<String, PluginCardData>()

    /**
     * 被用户停用的插件包（pkg → true）。
     *
     * 停用只作用在桌面侧：不再接收它的 UPDATE、添加面板里不再出现它的卡，
     * 但首页已经摆上的卡不清掉，原位显示"插件已停用"——用户哪天再打开，
     * 数据和布局都还在，不用重新摆一遍。
     */
    private val disabled = mutableStateMapOf<String, Boolean>()

    /** 被用户关掉「开机自启」的插件包。只对清单声明 autostart=true 的插件生效，默认开启 */
    private val autostartDisabled = mutableStateMapOf<String, Boolean>()

    /** 本次桌面进程内等待首次上报的自启插件（pkg → 标记时间），上报成功后由灵动岛弹气泡提示 */
    private val bootPending = mutableMapOf<String, Long>()
    /** 本次桌面进程内已经真正弹出过启动气泡的插件（只在 pushBubble 成功后写入） */
    private val bootAnnounced = mutableSetOf<String>()
    private val BUBBLE_SELF_PKG = "com.shanoye.island"

    /**
     * 插件进程存活状态（pkg → 是否在跑）。
     *
     * 插件清单会落盘缓存，但缓存不代表插件进程还活着：
     * 进程被系统停掉后，状态栏小图标不应该继续显示。
     */
    private val alivePkgs = mutableStateMapOf<String, Boolean>()
    @Volatile
    private var aliveProbing = false
    private val aliveTick = object : Runnable {
        override fun run() {
            probeAlive()
            handler.postDelayed(this, 3_000L)
        }
    }

    /** 30 秒一跳，只为了让过期数据在界面上按时变回"等待数据" */
    var now by mutableStateOf(System.currentTimeMillis())
        private set

    private var appCtx: Context? = null
    private var registered = false
    private val handler = Handler(Looper.getMainLooper())
    private var saveScheduled = false
    private var voiceBootConfirmed = false
    // 语音的前台服务会通过同签名广播主动应答。普通应用往往看不到其他 UID 的进程，
    // 而打开语音设置也会创建进程，不能用进程表判断唤醒服务是否在运行。
    private val voicePresence = VoicePresence(handler) {
        val app = appCtx
        if (app != null && isEnabled(VoiceBridge.VOICE_PKG)) {
            // 仅探测已经应答过的旧语音，不能像用户手动刷新那样唤起被强停的应用。
            runCatching {
                app.sendBroadcast(Intent(PluginProtocol.ACTION_QUERY)
                    .setClassName(VoiceBridge.VOICE_PKG, VoiceBridge.VOICE_PKG + ".PluginQueryReceiver")
                    .addFlags(Intent.FLAG_EXCLUDE_STOPPED_PACKAGES))
            }
        }
    }

    fun init(ctx: Context) {
        if (registered) return
        registered = true
        val app = ctx.applicationContext
        appCtx = app
        loadCache(app)
        handler.post(aliveTick)

        val f = IntentFilter().apply {
            addAction(PluginProtocol.ACTION_PLUGIN)
            addAction(PluginProtocol.ACTION_SETTING)
        }
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                i ?: return
                runCatching {
                    when (i.action) {
                        PluginProtocol.ACTION_SETTING -> handleSetting(c ?: app, i)
                        else -> handle(c ?: app, i)
                    }
                }.onFailure { Log.w(TAG, "处理插件广播失败", it) }
            }
        }
        com.example.carlauncher.util.EcosystemIpc.registerReceiver(app, rx, f)

        // 装/卸/更新插件后重新问一遍，不用重启桌面
        val pf = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        val prx = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val pkg = i?.data?.schemeSpecificPart ?: return
                when (i.action) {
                    Intent.ACTION_PACKAGE_REMOVED -> {
                        // 覆盖安装也会先来一条 REMOVED（EXTRA_REPLACING=true），别误删
                        if (!i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) drop(pkg)
                    }
                    Intent.ACTION_PACKAGE_ADDED,
                    Intent.ACTION_PACKAGE_REPLACED -> queryOne(c ?: app, pkg)
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(prx, pf, Context.RECEIVER_EXPORTED)
        } else {
            app.registerReceiver(prx, pf)
        }

        handler.postDelayed({ queryAll(app) }, 1_200)
        // 与灵动岛的 2.4s / 8s 错开。部分车机在开机切换音源时会丢掉第一次请求。
        // 语音有独立开关，不增加第二个插件开关。即便尚无插件缓存也能启动。
        fun checkVoice(attempt: Int) {
            val delay = com.example.carlauncher.voice.VoiceStartPolicy.bootCheckDelay(
                Build.VERSION.SDK_INT, android.os.SystemClock.elapsedRealtime(), attempt, voiceBootConfirmed
            ) ?: return
            handler.postDelayed({
                if (!voiceBootConfirmed) {
                    VoiceBridge.tryBootEntry(app) { pkg, activity -> startBootEntry(app, pkg, activity) }
                    checkVoice(attempt + 1)
                }
            }, delay)
        }
        checkVoice(0)
        // 等首轮清单/缓存就绪后，按插件管理页的「开机自启」配置唤醒支持自启的插件
        handler.postDelayed({ startAutostart(app) }, 2_400)
        // 开机阶段系统仍在派发 BOOT_COMPLETED，广播可能撞上开机洪峰被延迟丢弃；开机两分钟内补发一次
        if (android.os.SystemClock.elapsedRealtime() < 120_000L) {
            handler.postDelayed({ startAutostart(app) }, 8_000)
        }
        handler.post(object : Runnable {
            override fun run() {
                now = System.currentTimeMillis()
                handler.postDelayed(this, 30_000)
            }
        })
        BuiltinPlugin.start(app)
        TrafficPlugin.start(app)
    }

    /** 内置插件走与外部插件完全相同的清单解析/注册/数据推送路径，方便当协议样板 */
    fun registerInternal(pkg: String, manifestJson: String) {
        val pack = parseManifest(pkg, manifestJson) ?: return
        register(pack)
    }

    fun pushInternalData(pkg: String, cardJson: String, silent: Boolean = true) {
        updateCard(pkg, cardJson, emitEvent = !silent)
    }

    // ---------------------------------------------------------------- 发现

    /** 向所有声明了 QUERY 接收器的插件要一遍清单 */
    fun queryAll(ctx: Context) {
        val pm = ctx.packageManager
        val packs = runCatching {
            pm.queryBroadcastReceivers(Intent(PluginProtocol.ACTION_QUERY), 0)
                .mapNotNull { it.activityInfo?.packageName }
                .distinct()
        }.getOrElse { emptyList() }
        packs.forEach { queryOne(ctx, it) }
    }

    fun queryOne(ctx: Context, pkg: String) {
        runCatching {
            sendToPlugin(ctx, pkg, Intent(PluginProtocol.ACTION_QUERY))
        }.onFailure { Log.w(TAG, "QUERY 发不出去：$pkg", it) }
    }

    /**
     * 发给插件清单接收器：优先按解析出的接收器组件显式发送。
     * 部分车机 ROM 会拦截纯 setPackage 的清单广播（尤其是后台/刚开机时），走显式组件更稳。
     */
    private fun sendToPlugin(ctx: Context, pkg: String, intent: Intent) {
        val comps = runCatching {
            ctx.packageManager.queryBroadcastReceivers(Intent(intent).setPackage(pkg), 0)
                .mapNotNull { it.activityInfo?.let { ai -> ComponentName(ai.packageName, ai.name) } }
                .distinct()
        }.getOrElse { emptyList() }
        if (comps.isEmpty()) {
            ctx.sendBroadcast(
                Intent(intent).setPackage(pkg).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            )
        } else {
            comps.forEach { c ->
                ctx.sendBroadcast(
                    Intent(intent).setComponent(c).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                )
            }
        }
    }

    // ---------------------------------------------------------------- 收消息

    private fun handle(ctx: Context, i: Intent) {
        if (i.action != PluginProtocol.ACTION_PLUGIN) return
        val op = i.getStringExtra(PluginProtocol.EXTRA_OP) ?: return
        val pkg = i.getStringExtra(PluginProtocol.EXTRA_PKG) ?: return
        // 内置插件走 registerInternal，不接受外部广播冒充本应用
        if (pkg == ctx.packageName) return
        if (!isInstalled(ctx, pkg)) {
            // 包已经不在了：把残留的卡和数据一起清掉
            drop(pkg)
            return
        }
        if (pkg == VoiceBridge.VOICE_PKG && i.hasExtra("wake_service_alive") &&
            (op == PluginProtocol.OP_REGISTER || op == PluginProtocol.OP_UPDATE)) {
            val started = i.getBooleanExtra("wake_service_alive", false)
            if (started && !voiceBootConfirmed) {
                voiceBootConfirmed = true
                Log.i(TAG, "语音服务已应答，停止开机补启")
            }
            if (isEnabled(pkg)) voicePresence.report(started, i.extras?.getBinder("wake_service_token"))
        }
        when (op) {
            PluginProtocol.OP_REGISTER -> {
                val raw = i.getStringExtra(PluginProtocol.EXTRA_MANIFEST) ?: return
                if (raw.toByteArray().size > PluginProtocol.MAX_MANIFEST_BYTES) {
                    Log.w(TAG, "manifest 超长，丢弃：$pkg")
                    return
                }
                val pack = parseManifest(pkg, raw) ?: return
                register(pack)
            }
            PluginProtocol.OP_UPDATE -> {
                val raw = i.getStringExtra(PluginProtocol.EXTRA_CARD) ?: return
                if (raw.toByteArray().size > PluginProtocol.MAX_CARD_BYTES) {
                    Log.w(TAG, "card 数据超长，丢弃：$pkg")
                    return
                }
                updateCard(pkg, raw)
            }
            PluginProtocol.OP_BYE -> drop(pkg)
        }
    }

    private fun handleSetting(ctx: Context, i: Intent) {
        val pkg = i.getStringExtra(PluginProtocol.EXTRA_PKG) ?: return
        if (pkg.isBlank() || pkg == ctx.packageName || !isInstalled(ctx, pkg)) return
        when (i.getStringExtra(PluginProtocol.EXTRA_KEY)) {
            PluginProtocol.KEY_AUTOSTART -> {
                val on = i.getBooleanExtra(PluginProtocol.EXTRA_VALUE, true)
                if (on) autostartDisabled.remove(pkg) else autostartDisabled[pkg] = true
                save()
            }
        }
    }

    private fun isInstalled(ctx: Context, pkg: String): Boolean = runCatching {
        ctx.packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)

    /** 插件进程是否还在运行；桌面自己的内置插件永远算在线 */
    fun isAlive(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        if (pkg == appCtx?.packageName) return true
        if (pkg == VoiceBridge.VOICE_PKG) return voicePresence.running
        return alivePkgs[pkg] == true
    }

    /** 刚收到插件上报时立刻探一次，不用等 3 秒的巡检间隔 */
    private fun pokeAliveProbe() {
        handler.removeCallbacks(aliveTick)
        handler.post(aliveTick)
    }

    /**
     * 用 pidof/ps 在后台线程查插件进程是否活着（[VirtualPane.isRunning] 已经做了
     * 应用身份查询和精简 ROM 兜底）。查到结果再回主线程更新状态，界面只读状态。
     */
    private fun probeAlive() {
        val app = appCtx ?: return
        val targets = buildSet {
            packs.values.forEach { if (it.statusIcon != null && it.pkg != VoiceBridge.VOICE_PKG) add(it.pkg) }
        }
        if (targets.isEmpty()) {
            if (alivePkgs.isNotEmpty()) alivePkgs.clear()
            return
        }
        if (aliveProbing) return
        aliveProbing = true
        Thread({
            val result = targets.associateWith { pkg ->
                pkg == app.packageName || VirtualPane.isRunning(pkg)
            }
            handler.post {
                aliveProbing = false
                alivePkgs.keys.filter { it !in result }.forEach { alivePkgs.remove(it) }
                result.forEach { (pkg, live) ->
                    if (alivePkgs[pkg] != live) alivePkgs[pkg] = live
                }
            }
        }, "plugin-alive").apply { isDaemon = true }.start()
    }

    private fun parseManifest(pkg: String, raw: String): PluginPack? = runCatching {
        val o = JSONObject(raw)
        val proto = o.optInt("protocol", 0)
        if (proto < PluginProtocol.MIN_PROTOCOL_VERSION || proto > PluginProtocol.PROTOCOL_VERSION) {
            Log.w(TAG, "协议版本不认识：$proto / $pkg")
            return null
        }
        val name = o.optString("name").trim().take(24).ifBlank { pkg }
        val ver = o.optString("version").trim().take(16)
        val arr = o.optJSONArray("cards") ?: JSONArray()
        val cards = ArrayList<PluginCardSpec>()
        for (i in 0 until minOf(arr.length(), PluginProtocol.MAX_CARDS_PER_PLUGIN)) {
            val c = arr.optJSONObject(i) ?: continue
            val id = c.optString("id").trim()
            if (!VALID_ID.matches(id)) {
                Log.w(TAG, "卡片 id 不合法，跳过：$id")
                continue
            }
            val buttons = ArrayList<PluginButton>()
            val ba = c.optJSONArray("buttons")
            if (ba != null) {
                for (j in 0 until minOf(ba.length(), PluginProtocol.MAX_BUTTONS_PER_CARD)) {
                    val bo = ba.optJSONObject(j) ?: continue
                    val bid = bo.optString("id").trim()
                    if (!VALID_ID.matches(bid) || buttons.any { it.id == bid }) continue
                    val label = bo.optString("label").trim().take(8).ifBlank { bid.take(8) }
                    buttons += PluginButton(bid, label)
                }
            }
            cards += PluginCardSpec(
                pkg = pkg,
                id = id,
                title = c.optString("title").trim().take(24).ifBlank { id },
                hint = c.optString("hint").trim().take(40),
                w = c.optInt("w", 3).coerceIn(1, 8),
                h = c.optInt("h", 2).coerceIn(1, 6),
                ttlSec = c.optInt("ttl", 900).coerceIn(60, 86_400),
                buttons = buttons,
                deepLink = c.optBoolean("deepLink", false)
            )
        }
        if (cards.isEmpty()) {
            Log.w(TAG, "插件没声明卡：$pkg")
            return null
        }
        // 可选的状态栏图标：manifest 里 "status":{"icon":"<base64 png>","label":"语音"}
        val st = o.optJSONObject("status")
        val stIcon = st?.optString("icon").orEmpty().takeIf { it.isNotBlank() }?.let { decodeIcon(it) }
        val stLabel = st?.optString("label").orEmpty().trim().take(16)
        val autoStart = o.optBoolean("autostart", false)
        val bootService = o.optString("bootService").trim().take(120)
        val bootActivity = o.optString("bootActivity").trim().take(120)
        // v3 可选：settings:[{key,label,type,default,options:[...]}]
        val settings = ArrayList<PluginSettingSpec>()
        o.optJSONArray("settings")?.let { sa ->
            for (i in 0 until minOf(sa.length(), PluginProtocol.MAX_SETTINGS_PER_PLUGIN)) {
                val so = sa.optJSONObject(i) ?: continue
                val sk = so.optString("key").trim()
                if (!VALID_ID.matches(sk) || settings.any { it.key == sk }) continue
                val rawType = so.optString("type").trim().lowercase()
                val type = when (rawType) {
                    "choice", "text" -> rawType
                    else -> "toggle"
                }
                val opts = ArrayList<String>()
                so.optJSONArray("options")?.let { oa ->
                    for (j in 0 until minOf(oa.length(), 6)) {
                        val v = oa.optString(j).trim().take(16)
                        if (v.isNotEmpty() && v !in opts) opts += v
                    }
                }
                if (type == "choice" && opts.isEmpty()) continue
                settings += PluginSettingSpec(
                    key = sk,
                    label = so.optString("label").trim().take(20).ifBlank { sk },
                    type = type,
                    defaultValue = so.optString("default").trim().take(24).let { d ->
                        when {
                            type == "toggle" -> if (d == "true" || d == "1" || d == "on") "true" else "false"
                            type == "choice" -> if (d in opts) d else opts.first()
                            else -> d
                        }
                    },
                    options = opts
                )
            }
        }
        PluginPack(pkg, name, ver, cards, stIcon, stLabel, autoStart, bootService, bootActivity, settings)
    }.getOrElse {
        Log.w(TAG, "manifest 解析失败：$pkg", it)
        null
    }

    private fun register(pack: PluginPack) {
        val old = packs[pack.pkg]
        packs[pack.pkg] = pack
        // 新清单里没有的卡，数据也一起清掉
        val alive = pack.cards.map { it.key }.toSet()
        data.keys.filter { it.startsWith("plugin:${pack.pkg}/") && it !in alive }
            .forEach { data.remove(it) }
        save()
        pokeAliveProbe()
        Log.i(TAG, "插件注册：${pack.pkg} / ${pack.cards.size} 张卡" +
            if (old == null) "" else "（更新）")
    }

    private fun updateCard(pkg: String, raw: String, emitEvent: Boolean = true) {
        val pack = packs[pkg] ?: run {
            // 没见过这个插件的清单：让它补报一次，这次数据先丢
            appCtx?.let { queryOne(it, pkg) }
            Log.w(TAG, "收到未注册插件的数据，已请求清单：$pkg")
            return
        }
        // 用户停用了这个插件：数据照旧丢弃，等启用时再问一遍
        if (!isEnabled(pkg)) return
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val id = o.optString("id").trim()
        val spec = pack.cards.firstOrNull { it.id == id } ?: run {
            Log.w(TAG, "清单里没有这张卡：$pkg/$id")
            return
        }
        val d = PluginCardData(
            value = o.optString("value").trim().take(24),
            unit = o.optString("unit").trim().take(8),
            label = o.optString("label").trim().take(16),
            subtitle = o.optString("subtitle").trim().take(60),
            progress = if (o.has("progress") && !o.isNull("progress")) {
                o.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f)
            } else null,
            color = parseColor(o.optString("color")),
            icon = decodeIcon(o.optString("icon")),
            badge = o.optString("badge").trim().take(PluginProtocol.MAX_BADGE_CHARS),
            link = sanitizeLink(o.optString("link")),
            pinned = o.optJSONObject("pinned")?.let { po ->
                val t = po.optString("title").trim().take(PluginProtocol.MAX_PINNED_CHARS)
                val v = po.optString("value").trim().take(PluginProtocol.MAX_PINNED_CHARS)
                val b = po.optString("badge").trim().take(PluginProtocol.MAX_BADGE_CHARS)
                if (t.isBlank() && v.isBlank()) null else PluginPinned(t, v, b)
            },
            at = System.currentTimeMillis()
        )
        val old = data[spec.key]
        data[spec.key] = d
        if (bootPending.remove(pkg) != null) {
            bootAnnounced.add(pkg)
            val packName = pack.name.ifBlank { pkg }
            Log.i(TAG, "启动气泡触发：$pkg")
            appCtx?.let { ctx ->
                IslandBridge.pushBubble(
                    ctx,
                    id = "boot:$pkg",
                    title = packName,
                    message = "已启动，正在后台运行",
                    pkg = pkg
                )
            }
        }
        val changed = old == null ||
            old.value != d.value ||
            old.unit != d.unit ||
            old.label != d.label ||
            old.subtitle != d.subtitle ||
            old.progress != d.progress ||
            old.color != d.color ||
            old.badge != d.badge ||
            old.link != d.link ||
            old.pinned != d.pinned
        if (changed && emitEvent) {
            events.tryEmit(PluginCardEvent(pkg, pack, spec, d))
        }
        save()
    }

    private fun parseColor(s: String): Long? {
        if (s.isBlank()) return null
        val hex = s.removePrefix("#")
        if (!Regex("[0-9a-fA-F]{6,8}").matches(hex)) return null
        val v = hex.toLongOrNull(16) ?: return null
        // 只写 6 位时补满不透明
        return if (hex.length == 6) v or 0xFF000000L else v
    }

    /** 深链只接受带 scheme 的 URI（http/https/自定义 scheme），过滤空白与超长串 */
    private fun sanitizeLink(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty() || s.length > PluginProtocol.MAX_LINK_CHARS) return ""
        return if (Regex("^[A-Za-z][A-Za-z0-9+.-]*://").containsMatchIn(s)) s else ""
    }

    private fun base64Of(b: Bitmap): String {
        val bos = java.io.ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, bos)
        return Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }

    private fun decodeIcon(s: String): Bitmap? {
        if (s.isBlank()) return null
        val bytes = runCatching { Base64.decode(s, Base64.DEFAULT) }.getOrNull() ?: return null
        if (bytes.size > PluginProtocol.MAX_ICON_BYTES) {
            Log.w(TAG, "图标超过 48KB，忽略")
            return null
        }
        return decodeBounded(bytes, PluginProtocol.MAX_ICON_BYTES, MAX_PLUGIN_ICON_DIM)
    }

    /**
     * 带字节数与像素尺寸上限的位图解码。
     *
     * 外部广播给的图标可能只有几十 KB、但头部声明成几万乘几万像素，
     * 直接 decodeByteArray 会按原始尺寸申请内存。先只读边界拒绝异常尺寸，
     * 再用 inSampleSize 缩小到显示所需尺寸，避免解压炸弹拖垮桌面。
     */
    private fun decodeBounded(bytes: ByteArray, maxBytes: Int, maxDim: Int): Bitmap? {
        if (bytes.isEmpty() || bytes.size > maxBytes) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        if (w > MAX_ICON_SOURCE_DIM || h > MAX_ICON_SOURCE_DIM) {
            Log.w(TAG, "图标尺寸异常（${w}x${h}），忽略")
            return null
        }
        var sample = 1
        while (w / sample > maxDim || h / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
            ?: return null
        if (bmp.width <= 0 || bmp.height <= 0 || bmp.width > maxDim * 2 || bmp.height > maxDim * 2) {
            bmp.recycle()
            return null
        }
        return bmp
    }

    private fun drop(pkg: String) {
        if (pkg == VoiceBridge.VOICE_PKG) voicePresence.clear()
        alivePkgs.remove(pkg)
        bootPending.remove(pkg)
        if (packs.remove(pkg) == null) return
        data.keys.filter { it.startsWith("plugin:$pkg/") }.forEach { data.remove(it) }
        save()
        Log.i(TAG, "插件撤下：$pkg")
    }

    // ---------------------------------------------------------------- 查询给 UI

    fun specOf(key: String): PluginCardSpec? {
        val (pkg, id) = PluginProtocol.parseKey(key) ?: return null
        return packs[pkg]?.cards?.firstOrNull { it.id == id }
    }

    fun packOf(key: String): PluginPack? =
        PluginProtocol.parseKey(key)?.let { packs[it.first] }

    /** TTL 过了就当没数据（界面显示"等待插件数据"） */
    fun dataOf(key: String): PluginCardData? {
        val d = data[key] ?: return null
        val spec = specOf(key) ?: return null
        return if (now - d.at <= spec.ttlSec * 1000L) d else null
    }

    /** 有缓存数据但已超过该卡 TTL：界面显示"数据已过期"而不是"等待插件数据" */
    fun isDataStale(key: String): Boolean {
        val d = data[key] ?: return false
        val spec = specOf(key) ?: return false
        return now - d.at > spec.ttlSec * 1000L
    }

    fun label(key: String): String = specOf(key)?.title ?: "插件组件"

    /** 设置页/诊断用：插件当前有多少卡在线、最近一次何时上报 */
    fun healthOf(pkg: String): PluginHealth? {
        val pack = packs[pkg] ?: return null
        val t = now
        var fresh = 0
        var last = 0L
        pack.cards.forEach { c ->
            val d = data[c.key] ?: return@forEach
            if (d.at > last) last = d.at
            if (t - d.at <= c.ttlSec * 1000L) fresh++
        }
        return PluginHealth(pack.cards.size, fresh, last)
    }

    fun isEnabled(pkg: String): Boolean = disabled[pkg] != true

    /** 设置页里开关一个插件；开了立刻重扫它，省得等下一轮 */
    fun setEnabled(ctx: Context, pkg: String, on: Boolean) {
        if (on) disabled.remove(pkg) else disabled[pkg] = true
        if (!on && pkg == VoiceBridge.VOICE_PKG) voicePresence.clear()
        save()
        if (on) queryOne(ctx, pkg) else data.keys.filter { it.startsWith("plugin:$pkg/") }.forEach { data.remove(it) }
        Log.i(TAG, "插件${if (on) "启用" else "停用"}：$pkg")
    }

    /** v3：插件清单声明的设置项 */
    fun settingsOf(pkg: String): List<PluginSettingSpec> = packs[pkg]?.settings ?: emptyList()

    private fun settingsPrefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("plugin_settings", Context.MODE_PRIVATE)

    /** v3：当前设置值（按 package:key 持久化，默认取清单里的 default） */
    fun settingValue(ctx: Context, pkg: String, spec: PluginSettingSpec): String =
        settingsPrefs(ctx).getString("$pkg:${spec.key}", null) ?: spec.defaultValue

    fun setSettingValue(ctx: Context, pkg: String, spec: PluginSettingSpec, value: String) {
        val v = when (spec.type) {
            "toggle" -> if (value == "true") "true" else "false"
            "choice" -> if (value in spec.options) value else spec.defaultValue
            else -> value.trim().take(24)
        }
        settingsPrefs(ctx).edit().putString("$pkg:${spec.key}", v).apply()
        runCatching {
            sendToPlugin(
                ctx,
                pkg,
                Intent(PluginProtocol.ACTION_CONFIG)
                    .putExtra(PluginProtocol.EXTRA_KEY, spec.key)
                    .putExtra(PluginProtocol.EXTRA_VALUE, v)
            )
        }.onFailure { Log.w(TAG, "插件设置发不出去：$pkg/${spec.key}", it) }
    }

    /** 清单是否声明支持开机自启 */
    fun supportsAutostart(pkg: String): Boolean = packs[pkg]?.supportsAutostart == true

    /** 当前是否允许开机自启（声明支持后默认开启，用户可单独关闭） */
    fun isAutostart(pkg: String): Boolean = autostartDisabled[pkg] != true

    /** 设置页切换开机自启：保存配置并通知插件同步自己的开机接收开关 */
    fun setAutostart(ctx: Context, pkg: String, on: Boolean) {
        if (on) autostartDisabled.remove(pkg) else autostartDisabled[pkg] = true
        save()
        runCatching {
            sendToPlugin(
                ctx,
                pkg,
                Intent(PluginProtocol.ACTION_CONFIG)
                    .putExtra(PluginProtocol.EXTRA_KEY, PluginProtocol.KEY_AUTOSTART)
                    .putExtra(PluginProtocol.EXTRA_VALUE, on)
            )
        }.onFailure { Log.w(TAG, "自启配置发不出去：$pkg", it) }
        Log.i(TAG, "插件开机自启${if (on) "开启" else "关闭"}：$pkg")
    }

    /** 标记某个插件正在被桌面拉起：等它首次上报数据后，由灵动岛弹一条启动气泡 */
    fun expectStartAnnouncement(pkg: String, skipFreshCheck: Boolean = false) {
        if (pkg == BUBBLE_SELF_PKG) return
        // 已经真正弹过就不再重复
        if (pkg in bootAnnounced) return
        val fresh = isPluginFresh(pkg)
        if (!skipFreshCheck && fresh) return
        // 同一轮等待未结束时不重复挂；但等待超时只清 pending、不写 announced，
        // 下次拉起仍可重试，避免首次上报没赶在同一进程阶段时把后续气泡永久吞掉
        if (pkg in bootPending) return
        val token = System.currentTimeMillis()
        bootPending[pkg] = token
        handler.postDelayed({
            if (bootPending[pkg] == token) bootPending.remove(pkg)
        }, 30_000L)
        Log.i(TAG, "等待启动气泡：$pkg fresh=$fresh")
    }

    private fun startBootEntry(ctx: Context, pkg: String, activity: String) {
        val intent = Intent().setClassName(pkg, activity)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        ctx.startActivity(intent)
    }

    /** 开机/桌面恢复时唤醒所有已启用且开启自启的插件 */
    fun startAutostart(ctx: Context, staleOnly: Boolean = false) {
        val targets = packs.values.filter {
            it.supportsAutostart && isEnabled(it.pkg) && isAutostart(it.pkg) &&
                (!staleOnly || (!isPluginFresh(it.pkg) && !isAlive(it.pkg)))
        }
        targets.forEach { p ->
            // 已确认活着不算本次启动；只有真正需要唤醒且首次上报数据后，才让灵动岛弹一条气泡
            if (!isPluginFresh(p.pkg)) expectStartAnnouncement(p.pkg, skipFreshCheck = true)
            runCatching {
                sendToPlugin(ctx, p.pkg, Intent(PluginProtocol.ACTION_BOOT))
            }.onFailure { Log.w(TAG, "自启广播发不出去：${p.pkg}", it) }
            // 兜底：清单广播在部分车机开机阶段投递不到（0 接收者），同签名插件允许桌面直接拉起前台服务
            if (p.bootService.isNotBlank()) {
                runCatching {
                    val si = Intent()
                        .setClassName(p.pkg, p.bootService)
                        .setAction("${p.pkg}.action.BOOT_START")
                    ctx.startForegroundService(si)
                }.onFailure { Log.w(TAG, "自启服务拉不起：${p.pkg}", it) }
            }
            // 兜底：部分车机后台策略会拦跨应用广播/服务（ServiceRecord app=null 长时间不拉起进程），
            // 桌面持有悬浮窗权限可后台启动 Activity，用插件的透明代理界面把进程带起来
            // 灵动岛服务启动时会立即上报一次状态，35 秒内还有心跳续期；数据新鲜说明进程已经活着，不再多拉起一次透明界面
            if (p.bootActivity.isNotBlank() && !isPluginFresh(p.pkg)) {
                runCatching {
                    startBootEntry(ctx, p.pkg, p.bootActivity)
                }.onFailure { Log.w(TAG, "自启代理界面拉不起：${p.pkg}", it) }
            }
        }
        if (targets.isNotEmpty()) Log.i(TAG, "已尝试唤醒自启插件：${targets.joinToString { it.pkg }}")
    }

    /** 插件最近 35 秒内是否上报过数据（用来判断进程是否已活着，避免重复拉起自启代理） */
    private fun isPluginFresh(pkg: String): Boolean {
        val t = System.currentTimeMillis()
        return data.entries.any { (k, v) -> k.startsWith("plugin:$pkg/") && t - v.at in 0..35_000L }
    }

    /** 重新向所有插件要一遍清单（设置页的"重新扫描"） */
    fun refresh(ctx: Context) = queryAll(ctx)

    /** 打开插件自己的界面或执行内置卡的动作；没有启动入口就返回 false */
    fun openInPlugin(ctx: Context, keyOrPkg: String): Boolean = runCatching {
        val parsed = PluginProtocol.parseKey(keyOrPkg)
        val pkg = parsed?.first ?: keyOrPkg
        val cardId = parsed?.second
        // 内置插件没有独立 APK：路况卡片跳转默认导航，其它内置卡交给各自处理器
        if (pkg == TrafficPlugin.PKG) {
            return@runCatching TrafficPlugin.openCard(ctx, cardId ?: TrafficPlugin.CARD_ID)
        }
        if (pkg == ctx.packageName && cardId != null) {
            if (BuiltinPlugin.onCardClick(ctx, cardId)) return@runCatching true
        }
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        true
    }.getOrDefault(false)

    fun hint(key: String): String {
        val spec = specOf(key)
        if (spec == null) {
            return if (packOf(key) == null) "插件未连接" else "插件里已经没有这张卡"
        }
        val pack = packs[spec.pkg]
        val base = spec.hint.ifBlank { "来自 ${pack?.name ?: spec.pkg}" }
        return base
    }

    /** 只向布局暴露能放在页面上的插件卡。 */
    fun keys(): List<String> =
        packs.values.sortedBy { it.name }.flatMap { p -> p.pageCards.map { it.key } }

    /** 只列出启用中的插件卡：添加面板用这个，keys() 给布局白名单用 */
    fun enabledKeys(): List<String> =
        packs.values.filter { isEnabled(it.pkg) }.sortedBy { it.name }
            .flatMap { p -> p.pageCards.map { it.key } }

    /** 在状态栏挂了小图标的插件（只算启用中、且插件进程还在运行的） */
    fun statusPacks(): List<PluginPack> =
        packs.values.filter { isEnabled(it.pkg) && it.statusIcon != null && isAlive(it.pkg) }
            .sortedBy { it.name }

    /** 点了状态栏那枚图标：交给插件自己决定（语音是打开自己的界面） */
    fun clickStatus(ctx: Context, pkg: String) {
        runCatching {
            // 顶栏点击来自可见桌面，直接打开设置，避免系统拦截后台广播拉起界面。
            if (pkg == VoiceBridge.VOICE_PKG) {
                ctx.startActivity(Intent().setClassName(pkg, "$pkg.VoiceActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            ctx.sendBroadcast(
                Intent(PluginProtocol.ACTION_CLICK)
                    .setPackage(pkg)
                    .putExtra(PluginProtocol.EXTRA_CARD_ID, "status")
            )
        }.onFailure { Log.w(TAG, "状态栏 CLICK 发不出去：$pkg", it) }
    }

    fun defaultSpans(key: String): Pair<Int, Int> {
        val s = specOf(key) ?: return 3 to 2
        return s.w to s.h
    }

    /** 用户点了卡片：告诉插件，具体做什么由插件自己决定（v2 可附带按钮 action 与深链 uri） */
    fun click(ctx: Context, key: String, action: String? = null, uri: String? = null) {
        val (pkg, id) = PluginProtocol.parseKey(key) ?: return
        if (pkg == VoiceBridge.VOICE_PKG && id == "status") {
            openInPlugin(ctx, key)
            return
        }
        if (pkg == TrafficPlugin.PKG) {
            TrafficPlugin.openCard(ctx, id)
            return
        }
        if (pkg == ctx.packageName) {
            BuiltinPlugin.onCardClick(ctx, id, action, uri)
            return
        }
        val link = uri?.trim()?.takeIf { it.isNotEmpty() } ?: dataOf(key)?.link.orEmpty()
        val act = action?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (link.isNotBlank()) "open" else null
        runCatching {
            val i = Intent(PluginProtocol.ACTION_CLICK)
                .setPackage(pkg)
                .putExtra(PluginProtocol.EXTRA_CARD_ID, id)
            if (act != null) i.putExtra(PluginProtocol.EXTRA_ACTION, act)
            if (link.isNotBlank()) i.putExtra(PluginProtocol.EXTRA_URI, link)
            ctx.sendBroadcast(i)
        }.onFailure { Log.w(TAG, "CLICK 发不出去：$pkg", it) }
    }

    // ---------------------------------------------------------------- 缓存

    /** 缓存 JSON 的 schema 版本：0 = 老缓存；2 = 协议 v2；3 = 插件开机自启；4 = 自启服务类名；5 = 自启代理界面；6 = 协议 v3 常驻位与设置声明 */
    private const val CACHE_SCHEMA = 6
    private const val CACHE_BAK = "$CACHE_FILE.bak"
    private const val CACHE_CORRUPT = "$CACHE_FILE.corrupt"

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, CACHE_FILE)

    /** 回滚配置后重新读取缓存文件，并把插件清单重问一遍 */
    fun reload(ctx: Context) {
        val app = appCtx ?: ctx.applicationContext.also { appCtx = it }
        packs.clear()
        data.clear()
        disabled.clear()
        autostartDisabled.clear()
        alivePkgs.clear()
        voicePresence.clear()
        loadCache(app)
        handler.post { queryAll(app) }
        pokeAliveProbe()
    }

    private fun save() {
        if (saveScheduled) return
        saveScheduled = true
        handler.postDelayed({
            saveScheduled = false
            runCatching { writeCache() }.onFailure { Log.w(TAG, "缓存写失败", it) }
        }, 1_500)
    }

    private fun writeCache() {
        val root = JSONObject()
        root.put("schema", CACHE_SCHEMA)
        val arr = JSONArray()
        packs.values.forEach { p ->
            arr.put(JSONObject().apply {
                put("pkg", p.pkg)
                put("name", p.name)
                put("version", p.version)
                p.statusIcon?.let { put("status_icon", base64Of(it)) }
                if (p.statusLabel.isNotBlank()) put("status_label", p.statusLabel)
                if (p.supportsAutostart) put("autostart", true)
                if (p.bootService.isNotBlank()) put("boot_service", p.bootService)
                if (p.bootActivity.isNotBlank()) put("boot_activity", p.bootActivity)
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
                put("cards", JSONArray().apply {
                    p.cards.forEach { c ->
                        put(JSONObject().apply {
                            put("id", c.id)
                            put("title", c.title)
                            put("hint", c.hint)
                            put("w", c.w)
                            put("h", c.h)
                            put("ttl", c.ttlSec)
                            if (c.buttons.isNotEmpty()) {
                                put("buttons", JSONArray().apply {
                                    c.buttons.forEach { b ->
                                        put(JSONObject().apply {
                                            put("id", b.id)
                                            put("label", b.label)
                                        })
                                    }
                                })
                            }
                            if (c.deepLink) put("deepLink", true)
                        })
                    }
                })
            })
        }
        root.put("plugins", arr)
        root.put("disabled", JSONArray(disabled.keys.toList()))
        root.put("autostart_disabled", JSONArray(autostartDisabled.keys.toList()))
        root.put("data", JSONObject().apply {
            data.forEach { (k, d) ->
                put(k, JSONObject().apply {
                    put("value", d.value)
                    put("unit", d.unit)
                    put("label", d.label)
                    put("subtitle", d.subtitle)
                    d.progress?.let { put("progress", it.toDouble()) }
                    d.color?.let { put("color", it) }
                    if (d.badge.isNotBlank()) put("badge", d.badge)
                    if (d.link.isNotBlank()) put("link", d.link)
                    d.pinned?.let { pn ->
                        put("pinned", JSONObject().apply {
                            put("title", pn.title)
                            put("value", pn.value)
                            if (pn.badge.isNotBlank()) put("badge", pn.badge)
                        })
                    }
                    put("at", d.at)
                })
            }
        })
        val f = cacheFile(appCtx ?: return)
        val tmp = File(f.parentFile, "$CACHE_FILE.tmp")
        tmp.writeText(root.toString())
        // 新缓存覆盖前把上一份留成 .bak，当前文件坏了还能退回去
        if (f.isFile) runCatching { f.copyTo(File(f.parentFile, CACHE_BAK), overwrite = true) }
        if (!tmp.renameTo(f)) {
            f.writeText(root.toString())
            tmp.delete()
        }
    }

    private fun loadCache(ctx: Context) {
        val f = cacheFile(ctx)
        if (!f.exists()) return
        val raw = runCatching { f.readText() }.getOrNull() ?: return
        val root = runCatching { JSONObject(raw) }.getOrNull()
        val schema = root?.optInt("schema", 0) ?: -1
        if (root == null || schema > CACHE_SCHEMA) {
            // 损坏或来自更新版本：原文归档，再尝试上一份 .bak；都没有就保持空注册表
            runCatching { File(f.parentFile, CACHE_CORRUPT).writeText(raw) }
            Log.w(TAG, "插件缓存损坏或版本过新（schema=$schema），尝试回退备份")
            val bak = File(f.parentFile, CACHE_BAK)
            val bakRoot = if (bak.isFile) {
                runCatching { JSONObject(bak.readText()) }.getOrNull()
            } else null
            val bakSchema = bakRoot?.optInt("schema", 0) ?: -1
            if (bakRoot != null && bakSchema <= CACHE_SCHEMA) {
                runCatching { restoreRoot(ctx, bakRoot) }.onFailure { Log.w(TAG, "备份缓存读失败", it) }
                save()
            }
            return
        }
        runCatching { restoreRoot(ctx, root) }.onFailure { Log.w(TAG, "缓存读失败", it) }
        if (schema < CACHE_SCHEMA) save() // 老缓存补上 schema 标记
    }

    private fun restoreRoot(ctx: Context, root: JSONObject) {
        val arr = root.optJSONArray("plugins") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val pkg = o.optString("pkg")
            if (pkg.isBlank() || !isInstalled(ctx, pkg)) continue
            val cards = ArrayList<PluginCardSpec>()
            val ca = o.optJSONArray("cards") ?: JSONArray()
            for (j in 0 until ca.length()) {
                val c = ca.optJSONObject(j) ?: continue
                val id = c.optString("id")
                if (!VALID_ID.matches(id)) continue
                val buttons = ArrayList<PluginButton>()
                c.optJSONArray("buttons")?.let { ba ->
                    for (k in 0 until minOf(ba.length(), PluginProtocol.MAX_BUTTONS_PER_CARD)) {
                        val bo = ba.optJSONObject(k) ?: continue
                        val bid = bo.optString("id")
                        if (!VALID_ID.matches(bid) || buttons.any { it.id == bid }) continue
                        buttons += PluginButton(bid, bo.optString("label").take(8).ifBlank { bid.take(8) })
                    }
                }
                cards += PluginCardSpec(
                    pkg = pkg,
                    id = id,
                    title = c.optString("title").ifBlank { id },
                    hint = c.optString("hint"),
                    w = c.optInt("w", 3).coerceIn(1, 8),
                    h = c.optInt("h", 2).coerceIn(1, 6),
                    ttlSec = c.optInt("ttl", 900).coerceIn(60, 86_400),
                    buttons = buttons,
                    deepLink = c.optBoolean("deepLink", false)
                )
            }
            if (cards.isNotEmpty()) {
                val stIcon = o.optString("status_icon").takeIf { it.isNotBlank() }?.let { decodeIcon(it) }
                val settings = ArrayList<PluginSettingSpec>()
                o.optJSONArray("settings")?.let { sa ->
                    for (si in 0 until minOf(sa.length(), PluginProtocol.MAX_SETTINGS_PER_PLUGIN)) {
                        val so = sa.optJSONObject(si) ?: continue
                        val sk = so.optString("key")
                        if (!VALID_ID.matches(sk) || settings.any { it.key == sk }) continue
                        val opts = ArrayList<String>()
                        so.optJSONArray("options")?.let { oa ->
                            for (oi in 0 until minOf(oa.length(), 6)) opts += oa.optString(oi)
                        }
                        val type = so.optString("type", "toggle").let {
                            if (it == "choice" || it == "text") it else "toggle"
                        }
                        settings += PluginSettingSpec(
                            sk,
                            so.optString("label").ifBlank { sk },
                            type,
                            so.optString("default"),
                            opts
                        )
                    }
                }
                packs[pkg] = PluginPack(
                    pkg,
                    o.optString("name").ifBlank { pkg },
                    o.optString("version"),
                    cards,
                    stIcon,
                    o.optString("status_label"),
                    o.optBoolean("autostart", false),
                    o.optString("boot_service"),
                    o.optString("boot_activity"),
                    settings
                )
            }
        }
        val dis = root.optJSONArray("disabled") ?: JSONArray()
        for (i in 0 until dis.length()) {
            val pkg = dis.optString(i)
            if (pkg.isNotBlank()) disabled[pkg] = true
        }
        val adis = root.optJSONArray("autostart_disabled") ?: JSONArray()
        for (i in 0 until adis.length()) {
            val pkg = adis.optString(i)
            if (pkg.isNotBlank()) autostartDisabled[pkg] = true
        }
        val d = root.optJSONObject("data") ?: JSONObject()
        d.keys().forEach { k ->
            val o = d.optJSONObject(k) ?: return@forEach
            specOf(k) ?: return@forEach
            data[k] = PluginCardData(
                value = o.optString("value"),
                unit = o.optString("unit"),
                label = o.optString("label"),
                subtitle = o.optString("subtitle"),
                progress = if (o.has("progress")) o.optDouble("progress").toFloat().coerceIn(0f, 1f) else null,
                color = if (o.has("color")) o.optLong("color") else null,
                icon = null,
                badge = o.optString("badge"),
                link = sanitizeLink(o.optString("link")),
                pinned = o.optJSONObject("pinned")?.let { po ->
                    val t = po.optString("title")
                    val v = po.optString("value")
                    if (t.isBlank() && v.isBlank()) null
                    else PluginPinned(t, v, po.optString("badge"))
                },
                at = o.optLong("at")
            )
        }
    }

    private val VALID_ID = Regex("[A-Za-z0-9_.-]{1,32}")
}
