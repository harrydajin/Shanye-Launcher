package com.example.carlauncher.music

/** 音乐卡、语音和独占播放共用同一套会话范围，导航、通话和语音助手不属于音乐。 */
internal object MusicSessions {
    val navigation = setOf(
        "com.autonavi.amapauto", "com.autonavi.amapautp", "com.autonavi.amapauto.car",
        "com.autonavi.carmini", "com.autonavi.minimap", "com.baidu.navi.car",
        "com.baidu.naviauto", "com.baidu.BaiduMap", "com.tencent.map", "com.tencent.wecarnavi",
        "com.mapbar.android.mapbarcar"
    )
    private val excluded = setOf(
        "app.nectarlink", "android", "com.android.systemui", "com.android.server.telecom",
        "com.shanoye.voice"
    )
    fun eligible(pkg: String) = pkg.isNotBlank() && pkg !in navigation && pkg !in excluded

    // 先查显式选定的音源，在切换保护期内宁可显示空卡，也不把旧会话送回桌面。
    inline fun <T> choose(
        sessions: List<T>, selected: String, switching: Boolean, holder: String?,
        pkg: (T) -> String, playing: (T) -> Boolean
    ): T? {
        var selectedSession: T? = null
        var firstPlaying: T? = null
        for (session in sessions) {
            val name = pkg(session)
            if (!eligible(name)) continue
            val matches = name == selected
            if (matches && selectedSession == null) selectedSession = session
            if (switching && !matches) continue
            if (!playing(session)) continue
            if (name == holder || switching) return session
            if (firstPlaying == null) firstPlaying = session
        }
        return firstPlaying ?: selectedSession ?: if (selected.isBlank()) {
            sessions.firstOrNull { eligible(pkg(it)) }
        } else null
    }
}

/** 一次用户操作使旧的续播/切源重试失效。切回同一个包也属于新操作。 */
internal class PlaybackActions {
    private val serial = java.util.concurrent.atomic.AtomicLong()
    fun begin() = serial.incrementAndGet()
    fun current() = serial.get()
    fun valid(ticket: Long) = serial.get() == ticket
}
