package com.example.carlauncher.music

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.example.carlauncher.data.LyricLine
import com.example.carlauncher.music.lyric.Lrc

/**
 * 网易云音乐（车机版 `com.netease.cloudmusic.iot`）歌词通道。
 *
 * 它不把歌词往 metadata.extras 里塞，而是走 MediaSession 的自定义事件
 * （反编译 `module/player/m/e.java` 确认）：
 *
 *  - `get_lyric_action`     整首歌词。Bundle 里 `lyric` 是 String[]
 *  - `lyric_message_action` 当前这一句。`lyric_message` 是 String
 *  - `lyric_loading_action` 歌词加载中
 *
 * 两个前提：一是它默认**不往会话里送歌词**（`show_media_session_lyric` 默认
 * false），要发一条它自己注册的广播 `SHOW_MEDIA_SESSION_LYRIC` 把开关打开，
 * 这个开关只存在内存里（`B(boolean)` 只改字段，不落盘），进程重启就丢了，
 * 所以要定期补发；二是整首歌词只在**换歌时**推一次，我们注册回调要早于换歌。
 */
object NeteaseLink {

    const val PKG = "com.netease.cloudmusic.iot"

    private const val ACTION_OPEN = "com.netease.cloudmusic.action.SHOW_MEDIA_SESSION_LYRIC"
    private const val TAG = "NeteaseLink"

    /** 已经解析好的歌词；时间轴不可用时会由"当前句"回推，逐句长出来 */
    private var lines: List<LyricLine> = emptyList()

    /** 没有时间标签时的纯文本行 */
    private var plain: List<String> = emptyList()

    /** 纯文本行 → 第一次唱到的播放位置 */
    private val times = HashMap<Int, Long>()

    /** 它每句推一次的"当前这句"，攒成一份自带时间轴的歌词（text → 位置） */
    private val live = LinkedHashMap<String, Long>()

    /** 收到整首歌词的时刻，用来判断是不是当前这首歌的 */
    private var receivedAt = 0L

    private var openedAt = 0L
    private var attachedAt = 0L
    private var lastToken: android.media.session.MediaSession.Token? = null

    /** 打开它的"歌词进媒体会话"开关。只存内存，所以按分钟补一次 */
    fun ensure(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - openedAt < 3 * 60_000) return
        openedAt = now
        runCatching {
            val i = Intent(ACTION_OPEN).apply {
                setPackage(PKG)
                putExtra("show_media_session_lyric", true)
            }
            ctx.applicationContext.sendBroadcast(i)
            Log.i(TAG, "broadcast $ACTION_OPEN")
        }.onFailure { Log.w(TAG, "open failed: $it") }
    }

    /**
     * 挂上会话之后要做的事：**让网易云开始往会话里推歌词**。
     *
     * 这一步是嘟嘟桌面那套官方 `mediacontrollersdk` 的做法（`j.java:672`）：
     * 发一个自定义动作 `show_lyric_action`，参数 `show_lyric = true`。
     * 它比广播 `SHOW_MEDIA_SESSION_LYRIC` 更直接 —— 广播只是改它的内部开关，
     * 要等下一首才生效；这个动作是当面告诉播放器"现在就开始推"。
     * 顺手再要一次 `update_music_info_action`，让它立刻把当前这首的信息推一遍。
     */
    fun attach(c: android.media.session.MediaController) {
        val now = System.currentTimeMillis()
        val token = c.sessionToken
        if (token == lastToken && now - attachedAt < 60_000) return
        lastToken = token
        attachedAt = now
        runCatching {
            c.transportControls.sendCustomAction(
                "show_lyric_action",
                Bundle().apply { putBoolean("show_lyric", true) }
            )
            c.transportControls.sendCustomAction("update_music_info_action", null)
            Log.i(TAG, "show_lyric_action sent")
        }.onFailure { Log.w(TAG, "attach failed: $it") }
    }

    /**
     * 会话事件入口。`posMs` 是收到事件那一刻的播放位置 —— 网易云的真实歌词
     * 若不带时间轴，就靠"第几句 + 当时唱到哪"反推每一句的开始时间。
     */
    fun onSessionEvent(event: String, extras: Bundle?, posMs: Long) {
        // 这两个每秒都来，不记；剩下的事件都记一行，出问题时能看出它到底给了什么
        if (event != "play_position_change_action" && event != "is_background_action") {
            Log.i(TAG, "event=$event keys=${extras?.keySet()?.joinToString(",")}")
        }
        when (event) {
            "get_lyric_action" -> {
                val arr = extras?.getStringArray("lyric") ?: return
                receivedAt = System.currentTimeMillis()
                times.clear()
                val timed = Lrc.parse(arr.joinToString("\n"))
                if (timed.isNotEmpty()) {
                    plain = emptyList()
                    lines = timed
                } else {
                    // 纯文本：先把整首摆好，等"当前句"事件把时间补上
                    plain = arr.map { it.trim() }.filter { it.isNotEmpty() }
                    lines = emptyList()
                }
                Log.i(
                    TAG,
                    "get_lyric_action n=${arr.size} timed=${timed.isNotEmpty()} " +
                        "head=${arr.take(2).joinToString(" / ").take(120)}"
                )
            }

            "lyric_message_action" -> {
                val s = extras?.getString("lyric_message")?.trim().orEmpty()
                if (s.isBlank()) return
                // 它每一句都会推一次"当前这句"，边唱边记，等于自己攒出一份带时间轴的歌词
                live.putIfAbsent(s, posMs.coerceAtLeast(0L))
                if (plain.isEmpty()) return
                val idx = plain.indexOfFirst { it == s } .let {
                    if (it >= 0) it else plain.indexOfFirst { it.contains(s) || s.contains(it) }
                }
                if (idx < 0) return
                if (!times.containsKey(idx)) {
                    times[idx] = posMs.coerceAtLeast(0L)
                    lines = plain.indices
                        .filter { times.containsKey(it) }
                        .map { LyricLine(times.getValue(it), plain[it]) }
                    Log.i(TAG, "line $idx @ ${posMs}ms -> ${plain[idx].take(40)}")
                }
            }

            "lyric_loading_action" -> Log.i(TAG, "lyric loading")
        }
    }

    /** 上一首的歌词不要串到下一首；换歌时清干净，等它推新的 */
    fun reset() {
        lines = emptyList()
        plain = emptyList()
        times.clear()
        live.clear()
        receivedAt = 0L
    }

    fun lyric(): List<LyricLine> = lines

    /**
     * 边唱边攒出来的那一份。
     *
     * 它从不给整首，只给"当前这一句"，但每句都带得到当时的播放位置，
     * 所以唱过一遍之后这里就有一份完整且对齐的歌词 —— 联网也查不到时的兜底。
     */
    fun liveLyric(): List<LyricLine> =
        live.entries.sortedBy { it.value }.map { LyricLine(it.value, it.key) }

    /** 收到整首歌词的时刻；换歌时用它判断手里的歌词是不是上一首的 */
    fun stamp(): Long = receivedAt
}
