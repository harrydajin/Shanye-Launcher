package com.shanoye.island

import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 灵动岛插件 ↔ 桌面的数据/控制桥。
 *
 * 桌面负责采集媒体、天气、导航和插件动态，插件负责悬浮窗的渲染与交互：
 *  - 插件每 3.5 秒发一次 HELLO 心跳，桌面在订阅有效期内推状态（ISLAND_STATE）
 *    与实时事件（ISLAND_EVENT）；
 *  - 插件把播放/切歌/打开音乐/点击插件组件等命令发回桌面（ISLAND_ACTION），
 *    复用桌面已有的媒体与会话逻辑。
 *
 * 每条消息都带 protocolVersion / session / msgSeq 信封；旧版宿主没有信封时按
 * legacy(0) 放行，保证两个 APK 分开升级仍能工作。
 */
object HostBridge {
    private const val TAG = "IslandHostBridge"
    const val LAUNCHER_PKG = "com.example.carlauncher"

    const val ACTION_HELLO = "com.example.carlauncher.ISLAND_HELLO"
    const val ACTION_STATE = "com.example.carlauncher.ISLAND_STATE"
    const val ACTION_EVENT = "com.example.carlauncher.ISLAND_EVENT"
    const val ACTION_BACKDROP = "com.example.carlauncher.ISLAND_BACKDROP"
    const val ACTION_VOICE = "com.example.carlauncher.ISLAND_VOICE"
    const val ACTION_NAV_PICK = "com.example.carlauncher.ISLAND_NAV_PICK"
    const val ACTION_BUBBLE = "com.example.carlauncher.ISLAND_BUBBLE"
    const val ACTION_HOST_VERB = "com.example.carlauncher.ISLAND_HOST_VERB"
    const val ACTION_HOST_HELLO = "com.example.carlauncher.ISLAND_HOST_HELLO"
    const val ACTION_CMD = "com.example.carlauncher.ISLAND_ACTION"

    const val VERB_COLLAPSE = "collapse"
    const val VERB_EXPAND = "expand"
    const val VERB_PIN_ON = "pin_on"
    const val VERB_PIN_OFF = "pin_off"
    const val VERB_LYRICS_ON = "lyrics_on"
    const val VERB_LYRICS_OFF = "lyrics_off"

    const val CMD_TOGGLE = "toggle"
    const val CMD_NEXT = "next"
    const val CMD_PREV = "prev"
    const val CMD_OPEN_MUSIC = "openMusic"
    const val CMD_SWITCH_SOURCE = "switchSource"
    const val CMD_OPEN_NAV = "openNav"
    const val CMD_SEEK = "seek"
    const val CMD_PLUGIN_CLICK = "pluginClick"
    const val CMD_PLUGIN_ACTION = "pluginAction"
    const val CMD_PLUGIN_OPEN = "pluginOpen"
    const val CMD_SEEK_MS = "seekMs"
    const val CMD_VOICE_CANCEL = "voiceCancel"
    const val CMD_SYSTEM = "system"
    const val CMD_OPEN_APP = "openApp"
    const val CMD_NAV_PICK = "navPick"
    const val CMD_NAV_PICK_CANCEL = "navPickCancel"

    private val commandSeqs = LongArray(IslandMessageKind.values().size)

    @Volatile
    private var activeSession: String = ""

    fun bindSession(session: String?) {
        if (!session.isNullOrBlank()) activeSession = session
    }

    fun currentSession(): String = activeSession

    @Synchronized
    private fun nextSeq(kind: IslandMessageKind): Long {
        val index = kind.ordinal
        commandSeqs[index] += 1L
        return commandSeqs[index]
    }

    fun acknowledgeVerb(ctx: Context, id: Long, ok: Boolean) =
        commandIntent(ctx, "verbAck", "verbAck") {
            putExtra("requestId", id)
            putExtra("ok", ok)
        }

    private fun commandIntent(ctx: Context, cmd: String, label: String, block: Intent.() -> Unit) {
        runCatching {
            val i = Intent(ACTION_CMD).setPackage(LAUNCHER_PKG).putExtra("cmd", cmd)
            i.block()
            i.putExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION, IslandWireProtocol.VERSION)
            if (activeSession.isNotBlank()) {
                i.putExtra(IslandWireProtocol.EXTRA_SESSION, activeSession)
            }
            i.putExtra(IslandWireProtocol.EXTRA_MSG_SEQ, nextSeq(IslandMessageKind.CMD))
            ctx.applicationContext.sendBroadcast(i)
        }.onFailure { Log.w(TAG, "命令 $label 发送失败", it) }
    }

    // 展开内容的实际屏幕坐标，不包含外部点击代理区。
    var panelBounds: IntArray? = null

    fun panelDown(ctx: Context, session: String) {
        runCatching {
            ctx.sendBroadcast(Intent("com.example.carlauncher.ISLAND_PANEL_DOWN")
                .setPackage(LAUNCHER_PKG).putExtra(IslandWireProtocol.EXTRA_SESSION, session))
        }
    }

    fun hello(
        ctx: Context,
        needBackdrop: Boolean = Prefs.glassFrost(ctx),
        session: String? = null,
        refreshMs: Int = Prefs.backdropRefreshMs(ctx),
        expanded: Boolean = true
    ) {
        if (!DynamicIslandService.panelReady()) return
        bindSession(session)
        runCatching {
            val effectiveSession = session?.takeIf { it.isNotBlank() } ?: activeSession
            val i = Intent(ACTION_HELLO).setPackage(LAUNCHER_PKG)
                .putExtra("backdrop", needBackdrop)
                .putExtra("refreshMs", refreshMs)
                .putExtra(IslandWireProtocol.EXTRA_PROTOCOL_VERSION, IslandWireProtocol.VERSION)
                .putExtra(IslandWireProtocol.EXTRA_CAPS, ArrayList(IslandWireProtocol.CAPABILITIES))
                .putExtra(IslandWireProtocol.EXTRA_EXPANDED, expanded)
            if (expanded) panelBounds?.let { i.putExtra("panel_bounds_px", it) }
            if (effectiveSession.isNotBlank()) {
                i.putExtra(IslandWireProtocol.EXTRA_SESSION, effectiveSession)
            }
            ctx.applicationContext.sendBroadcast(i)
        }.onFailure { Log.w(TAG, "HELLO 发送失败", it) }
    }

    /** 系统控制：volume / brightness 用 value（0..1）；wifi / bt 用 on（目标开关状态） */
    fun systemValue(ctx: Context, key: String, value: Float) {
        commandIntent(ctx, CMD_SYSTEM, "system/$key") {
            putExtra("key", key)
            putExtra("value", value.coerceIn(0f, 1f))
        }
    }

    fun systemSwitch(ctx: Context, key: String, on: Boolean) {
        commandIntent(ctx, CMD_SYSTEM, "system/$key") {
            putExtra("key", key)
            putExtra("on", on)
        }
    }

    fun openApp(ctx: Context, pkg: String) {
        if (pkg.isNotBlank()) cmd(ctx, CMD_OPEN_APP, pkg)
    }

    /** 媒体页切换音源：把目标音源包名（或 U 盘伪包名）交给桌面执行切换 */
    fun switchSource(ctx: Context, pkg: String) {
        if (pkg.isNotBlank()) cmd(ctx, CMD_SWITCH_SOURCE, pkg)
    }

    fun cmd(ctx: Context, cmd: String, key: String? = null) {
        commandIntent(ctx, cmd, cmd) {
            if (key != null) putExtra("key", key)
        }
    }

    fun seek(ctx: Context, fraction: Float) {
        commandIntent(ctx, CMD_SEEK, "seek") {
            putExtra("fraction", fraction.coerceIn(0f, 1f))
        }
    }

    /** 按毫秒跳转（点歌词行用） */
    fun seekMs(ctx: Context, ms: Long) {
        commandIntent(ctx, CMD_SEEK_MS, "seekMs") {
            putExtra("ms", ms.coerceAtLeast(0L))
        }
    }

    /** 取消当前语音收音（点灵动岛外部 / 收起语音面板时） */
    fun cmdVoiceCancel(ctx: Context) {
        commandIntent(ctx, CMD_VOICE_CANCEL, "voiceCancel") {}
    }

    /** 语音导航候选：用户在岛内选中第 index 条 */
    fun pickNav(ctx: Context, index: Int) {
        commandIntent(ctx, CMD_NAV_PICK, "navPick") {
            putExtra("index", index)
        }
    }

    fun endGuidance(ctx: Context) {
        commandIntent(ctx, "endGuidance", "endGuidance") {}
    }

    fun cancelNavPick(ctx: Context) {
        commandIntent(ctx, CMD_NAV_PICK_CANCEL, "navPickCancel") {}
    }

    /** 协议 v2：触发插件卡片上的按钮动作 */
    fun cmdPluginAction(ctx: Context, key: String, action: String) {
        commandIntent(ctx, CMD_PLUGIN_ACTION, "pluginAction") {
            putExtra("key", key)
            putExtra("action", action)
        }
    }
}