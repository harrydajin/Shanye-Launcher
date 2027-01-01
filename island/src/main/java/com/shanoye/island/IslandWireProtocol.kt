package com.shanoye.island

/**
 * 灵动岛 ↔ 桌面宿主的广播线协议约定。
 *
 * 这个对象是独立 APK 之间的契约，字段名和取值必须与主工程
 * `com.example.carlauncher.plugin.IslandWireProtocol` 保持一致。
 * 旧版宿主没有信封字段，统一按 legacy(0) 放行，保证两个 APK 可以分开升级。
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

    /** 灵动岛在 HELLO 里声明的能力；宿主据此决定后续是否启用对应优化。 */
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

/** 每一类广播独立记消息序号：底图高频消息不会挤掉状态/事件的顺序判断。 */
enum class IslandMessageKind {
    STATE, EVENT, VOICE, NAV_PICK, BACKDROP, CMD, BUBBLE, HOST_VERB
}

enum class IslandGateResult {
    ACCEPT,
    UNSUPPORTED_PROTOCOL,
    WRONG_SESSION,
    WRONG_HOST,
    STALE,
    BAD_ENVELOPE
}

/**
 * 灵动岛侧的消息门卫：校验协议版本、会话号和递增序号。
 *
 * - protocolVersion 缺省或为 0：旧版宿主，放行且不做会话/序号校验；
 * - 显式版本不在支持范围：拒绝；
 * - 会话号与当前服务不一致：拒绝（服务重启后旧广播不会覆盖新状态）；
 * - 同一类消息的 msgSeq 不递增：拒绝（延迟到达的旧广播直接丢弃）。
 *
 * 只由主线程的 BroadcastReceiver 调用，方法加锁便于服务生命周期收尾时安全读取统计。
 */
class IslandMessageGate(
    private val localSession: String,
    private val supportedVersion: Int = IslandWireProtocol.VERSION,
    private val minSupportedVersion: Int = IslandWireProtocol.MIN_SUPPORTED_VERSION
) {
    private val lastSeq = LongArray(IslandMessageKind.values().size) { Long.MIN_VALUE }
    /** 当前会话绑定的宿主实例号；空表示尚未见过宿主实例号（兼容旧宿主） */
    private var boundHostId: String = ""
    /** 是否已经收到过 HELLO 握手的宿主实例号；确认后不再接受普通状态包自行切换实例 */
    private var hostBindingConfirmed: Boolean = false

    var accepted: Long = 0L
        private set
    var rejected: Long = 0L
        private set

    /**
     * 宿主收到本端 HELLO 后回送的握手：只在会话一致时更新绑定实例号。
     * 新桌面进程重启会换 hostId，由这里清一次序号；普通状态包不能再任意触发重置。
     */
    @Synchronized
    fun onHostHello(protocolVersion: Int?, session: String?, hostId: String?): Boolean {
        val version = protocolVersion ?: IslandWireProtocol.LEGACY_VERSION
        if (version == IslandWireProtocol.LEGACY_VERSION ||
            version !in minSupportedVersion..supportedVersion
        ) return false
        val hid = hostId?.trim().orEmpty()
        if (hid.isBlank() || hid.length > 128) return false
        if (session != localSession) return false
        hostBindingConfirmed = true
        if (hid != boundHostId) {
            boundHostId = hid
            lastSeq.fill(Long.MIN_VALUE)
        }
        return true
    }

    @Synchronized
    fun accept(
        kind: IslandMessageKind,
        protocolVersion: Int?,
        session: String?,
        msgSeq: Long?,
        hostId: String? = null
    ): IslandGateResult {
        val version = protocolVersion ?: IslandWireProtocol.LEGACY_VERSION
        if (version != IslandWireProtocol.LEGACY_VERSION &&
            version !in minSupportedVersion..supportedVersion
        ) {
            rejected++
            return IslandGateResult.UNSUPPORTED_PROTOCOL
        }
        if (version == IslandWireProtocol.LEGACY_VERSION) {
            accepted++
            return IslandGateResult.ACCEPT
        }
        if (localSession.isNotBlank() && session != localSession) {
            rejected++
            return IslandGateResult.WRONG_SESSION
        }
        val seq = msgSeq ?: run {
            rejected++
            return IslandGateResult.BAD_ENVELOPE
        }
        if (seq <= 0L) {
            rejected++
            return IslandGateResult.BAD_ENVELOPE
        }
        val hid = hostId?.trim().orEmpty()
        if (boundHostId.isBlank()) {
            if (hid.isNotBlank()) boundHostId = hid
        } else if (hid.isNotBlank() && hid != boundHostId) {
            // 旧宿主没有 HOST_HELLO 握手：只允许“新进程首包 seq=1”切换一次；
            // 已通过握手指定的宿主则完全以握手为准，迟到的旧宿主广播不会再重置序号。
            if (!hostBindingConfirmed && seq == 1L) {
                boundHostId = hid
                lastSeq.fill(Long.MIN_VALUE)
            } else {
                rejected++
                return IslandGateResult.WRONG_HOST
            }
        }
        val index = kind.ordinal
        if (seq <= lastSeq[index]) {
            rejected++
            return IslandGateResult.STALE
        }
        lastSeq[index] = seq
        accepted++
        return IslandGateResult.ACCEPT
    }
}
