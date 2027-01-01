package com.example.carlauncher.plugin

/**
 * 桌面宿主 ↔ 灵动岛 的广播线协议约定。
 *
 * 这个对象是独立 APK 之间的契约，字段名和取值必须与灵动岛工程
 * `com.shanoye.island.IslandWireProtocol` 保持一致。
 * 旧版灵动岛没有信封字段，统一按 legacy(0) 放行，保证两个 APK 可以分开升级。
 */
object IslandWireProtocol {
    const val VERSION = 2
    const val MIN_SUPPORTED_VERSION = 1
    const val LEGACY_VERSION = 0

    const val CAP_STATE_ENVELOPE = "state_envelope"
    const val CAP_STATE_SEQUENCE = "state_sequence"
    const val CAP_INPUT_LIMITS = "input_limits"
    const val CAP_ASYNC_DECODE = "async_decode"
    const val CAP_BACKDROP_CAP = "backdrop_cap"
    const val CAP_MEDIA_EXTRAPOLATE = "media_extrapolate"
    const val CAP_BUBBLE = "bubble"
    /** 灵动岛支持接收宿主下发的界面控制指令（语音收起/展开/保持展开/歌词开关） */
    const val CAP_HOST_VERB = "host_verb"
    const val ACTION_PANEL_PROBE = "com.example.carlauncher.ISLAND_PANEL_PROBE"
    const val CAP_PANEL_PROBE = "panel_probe"
    const val CAP_TRIP_LYRICS = "trip_lyrics"
    /** 宿主在 HELLO 握手后主动下发实例号，灵动岛据此绑定唯一宿主实例 */
    const val CAP_HOST_BINDING = "host_binding"

    val CAPABILITIES: Set<String> = linkedSetOf(
        CAP_STATE_ENVELOPE,
        CAP_STATE_SEQUENCE,
        CAP_INPUT_LIMITS,
        CAP_ASYNC_DECODE,
        CAP_BACKDROP_CAP,
        CAP_MEDIA_EXTRAPOLATE,
        CAP_BUBBLE,
        CAP_HOST_VERB,
        CAP_TRIP_LYRICS,
        CAP_PANEL_PROBE,
        CAP_HOST_BINDING
    )

    /** 宿主收到灵动岛 HELLO 后回送的握手广播：绑定当前桌面进程实例号 */
    const val ACTION_HOST_HELLO = "com.example.carlauncher.ISLAND_HOST_HELLO"

    const val EXTRA_PROTOCOL_VERSION = "protocolVersion"
    const val EXTRA_SESSION = "session"
    const val EXTRA_MSG_SEQ = "msgSeq"
    /** 宿主进程实例号：桌面进程重启后序号会从 1 重来，灵动岛据此重置门卫序号而不是误判 STALE */
    const val EXTRA_HOST_ID = "hostId"
    const val EXTRA_CAPS = "caps"
    const val EXTRA_EXPANDED = "expanded"

    const val JSON_PROTOCOL_VERSION = "protocolVersion"
    const val JSON_SESSION = "session"
    const val JSON_MSG_SEQ = "msgSeq"

    fun isSupported(version: Int): Boolean =
        version == LEGACY_VERSION || version in MIN_SUPPORTED_VERSION..VERSION
}

enum class IslandMessageKind {
    STATE, EVENT, VOICE, NAV_PICK, BACKDROP, CMD, BUBBLE, HOST_VERB
}

/** 与灵动岛侧一致的校验结果，便于纯逻辑单测覆盖。 */
enum class IslandGateResult {
    ACCEPT,
    UNSUPPORTED_PROTOCOL,
    WRONG_SESSION,
    WRONG_HOST,
    STALE,
    BAD_ENVELOPE
}

/**
 * 桌面宿主侧的协议状态：
 * - 记录 HELLO 带来的对端协议版本、会话号和能力列表；
 * - 为每类下行消息生成递增序号；
 * - 校验灵动岛发来的命令，拒绝旧会话或乱序重放。
 *
 * 方法都做了同步，心跳在后台线程、状态推送在主线程都能安全读取。
 */
class HostDispatchState(
    private val supportedVersion: Int = IslandWireProtocol.VERSION,
    private val minSupportedVersion: Int = IslandWireProtocol.MIN_SUPPORTED_VERSION
) {
    @Volatile
    var session: String = ""
        private set

    @Volatile
    var peerProtocolVersion: Int = IslandWireProtocol.LEGACY_VERSION
        private set

    @Volatile
    var peerCapabilities: Set<String> = emptySet()
        private set

    @Volatile
    var peerCompatible: Boolean = true
        private set

    private val outgoingSeq = LongArray(IslandMessageKind.values().size)
    private var lastCommandSeq = 0L

    @Synchronized
    fun onHello(session: String?, protocolVersion: Int?, capabilities: Set<String>): Boolean {
        val version = protocolVersion ?: IslandWireProtocol.LEGACY_VERSION
        val normalizedSession = session?.trim().orEmpty()
        // 新版协议必须有有效会话号才能建立握手；缺会话的 HELLO 直接判为不兼容，
        // 避免宿主在 session 为空时放行任何新版命令。
        if (version != IslandWireProtocol.LEGACY_VERSION && normalizedSession.isBlank()) {
            peerProtocolVersion = version
            peerCapabilities = capabilities
            peerCompatible = false
            return false
        }
        val newSession = normalizedSession.isNotBlank() && normalizedSession != this.session
        if (normalizedSession.isNotBlank()) this.session = normalizedSession
        peerProtocolVersion = version
        peerCapabilities = capabilities
        if (newSession) {
            outgoingSeq.fill(0L)
            lastCommandSeq = 0L
        }
        peerCompatible = version == IslandWireProtocol.LEGACY_VERSION ||
            version in minSupportedVersion..supportedVersion
        return peerCompatible
    }

    fun supports(capability: String): Boolean = capability in peerCapabilities

    @Synchronized
    fun nextOutgoingSeq(kind: IslandMessageKind): Long {
        val index = kind.ordinal
        outgoingSeq[index] += 1L
        return outgoingSeq[index]
    }

    @Synchronized
    fun acceptIncomingCommand(protocolVersion: Int?, session: String?, msgSeq: Long?): IslandGateResult {
        val version = protocolVersion ?: IslandWireProtocol.LEGACY_VERSION
        if (version != IslandWireProtocol.LEGACY_VERSION &&
            version !in minSupportedVersion..supportedVersion
        ) {
            return IslandGateResult.UNSUPPORTED_PROTOCOL
        }
        if (version == IslandWireProtocol.LEGACY_VERSION) {
            return IslandGateResult.ACCEPT
        }
        // 新版协议必须已经通过 HELLO 建立本地会话，且命令会话号完全一致
        if (this.session.isBlank() || session != this.session) {
            return IslandGateResult.WRONG_SESSION
        }
        val seq = msgSeq ?: return IslandGateResult.BAD_ENVELOPE
        if (seq <= 0L) return IslandGateResult.BAD_ENVELOPE
        if (seq <= lastCommandSeq) return IslandGateResult.STALE
        lastCommandSeq = seq
        return IslandGateResult.ACCEPT
    }

    @Synchronized
    fun reset() {
        session = ""
        peerProtocolVersion = IslandWireProtocol.LEGACY_VERSION
        peerCapabilities = emptySet()
        peerCompatible = true
        outgoingSeq.fill(0L)
        lastCommandSeq = 0L
    }
}
