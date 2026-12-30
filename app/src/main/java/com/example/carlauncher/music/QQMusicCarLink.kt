package com.example.carlauncher.music

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/**
 * QQ 音乐车机版专用通道。
 *
 * 通用的 MediaSession 只能拿到歌名和歌手，封面、歌词都缺。QQ 音乐车机版
 * 额外开放了一套给桌面用的广播接口，走的是明文字段，不需要任何授权：
 *
 * 1. 先向它自己的接收器发一条 `qqmusiccar://asdasd?action=100`，等于告诉它
 *    "有人要听，开始推吧"；
 * 2. 之后它会把当前曲目信息以 JSON 推回来，一次一条，字段靠 `command.method` 区分：
 *    - `update_state`：曲名/歌手/进度/播放状态
 *    - `update_song`：换歌
 *    - `update_album`：封面图 URL
 *    - `update_lyric`：整首歌词（带时间轴的 LRC 文本）
 * 3. 播放控制也能走同一套：`qqmusiccar://asdasd?action=20&m0=<命令号>`。
 *
 * 关键点：它是**推送**的，只在换歌、暂停、拖进度时来一条，不会每秒刷。
 * 所以进度不能等它推，得用本地时钟按"收到时刻 + 当时的播放位置"往外推，
 * 这一点和系统 MediaSession 的 position 是同一个思路。
 */
object QQMusicCarLink {

    const val PKG = "com.tencent.qqmusiccar"

    private const val RECEIVER = "com.tencent.qqmusiccar.app.reciver.BroadcastReceiverCenterForThird"
    private const val ACTION_IN = "com.tencent.qqmusiccar.action.PLAY_COMMAND_SEND_FOR_THIRD"
    private const val ACTION_OUT = "com.tencent.qqmusiccar.action"
    private const val EXTRA = "com.tencent.qqmusiccar.EXTRA_COMMAND_DATA"

    /** 收到的、最近一次完整快照 */
    data class Snap(
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val coverUrl: String? = null,
        val lyric: String? = null,
        val playing: Boolean = false,
        /** 推送那一刻的播放位置（毫秒） */
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        /** 收到这条推送的时刻，用来把进度往外推 */
        val receivedAt: Long = 0L,
        // 封面和歌词刷新不能当作一次新的播放状态回执。
        val playbackAt: Long = 0L,
        /** 歌词对应的是哪首歌，避免新歌配旧词 */
        val lyricKey: String = "",
    ) {
        /** 把进度按本地时钟推到现在 */
        fun positionNow(): Long {
            if (durationMs <= 0) return 0L
            val grown = if (playing) positionMs + (System.currentTimeMillis() - receivedAt) else positionMs
            return grown.coerceIn(0L, durationMs)
        }
    }

    val snap = MutableStateFlow<Snap?>(null)

    private var registered = false

    private var appCtx: Context? = null

    /** 上次"请求开推"的时间。这条广播不能太密，10 秒一次足够续上 */
    private var lastAskAt = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_IN) return
            val body = intent.getStringExtra(EXTRA) ?: return
            runCatching { consume(body) }
        }
    }

    /**
     * 注册一次即可，之后常驻。用 applicationContext，跟着进程走，
     * 不绑界面 —— 用户在别的页面切歌，回到音乐页时数据已经是新的了。
     */
    fun ensure(ctx: Context) {
        appCtx = ctx.applicationContext
        if (registered) return
        registered = true
        runCatching {
            val f = IntentFilter(ACTION_IN)
            // targetSdk 34 起动态注册必须声明可见性；要收别的 App 发的广播，只能 EXPORTED
            ctx.applicationContext.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
        }
    }

    /** 请求对方开始推送（带节流） */
    fun ask(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - lastAskAt < 10_000) return
        lastAskAt = now
        send(ctx, "qqmusiccar://asdasd?action=100")
    }

    /**
     * 播放控制。命令号是照它的实现里那四个入口抄的：
     * 0 = 上一首，1 = 播放，2 = 暂停，3 = 下一首。
     */
    fun control(ctx: Context, cmd: Int) {
        send(ctx, "qqmusiccar://asdasd?action=20&m0=$cmd")
    }

    private fun send(ctx: Context, data: String) {
        runCatching {
            val i = Intent(ACTION_OUT).apply {
                component = ComponentName(PKG, RECEIVER)
                setData(Uri.parse(data))
            }
            ctx.sendBroadcast(i)
        }
    }

    private fun consume(body: String) {
        val root = JSONObject(body)
        val cmd = root.optJSONObject("command") ?: return
        val method = cmd.optString("method")
        val data = cmd.optJSONObject("data")
        val cur = snap.value ?: Snap()

        when (method) {
            "update_state" -> {
                val d = data ?: return
                val title = d.optString("key_title")
                val artist = firstArtist(d)
                val newKey = songKey(title, artist)
                val same = newKey.isNotEmpty() && newKey == songKey(cur.title, cur.artist)
                snap.value = cur.copy(
                    title = title.ifBlank { cur.title },
                    artist = artist.ifBlank { cur.artist },
                    album = d.optString("key_album", cur.album),
                    playing = d.optInt("state") == 2,
                    playbackAt = if (d.has("state")) android.os.SystemClock.elapsedRealtime() else 0L,
                    positionMs = d.optInt("curr_time").toLong(),
                    durationMs = d.optInt("total_time").toLong().let {
                        if (it > 0) it else cur.durationMs
                    },
                    receivedAt = System.currentTimeMillis(),
                    // 换歌了，上一首的封面和歌词立刻作废
                    coverUrl = if (same) cur.coverUrl else null,
                    lyric = if (same) cur.lyric else null,
                    lyricKey = if (same) cur.lyricKey else "",
                )
            }

            "update_song" -> {
                val d = data ?: return
                val title = d.optString("key_title")
                val artist = firstArtist(d)
                val newKey = songKey(title, artist)
                val same = newKey.isNotEmpty() && newKey == songKey(cur.title, cur.artist)
                snap.value = cur.copy(
                    title = title.ifBlank { cur.title },
                    artist = artist.ifBlank { cur.artist },
                    album = d.optString("key_album", cur.album),
                    receivedAt = System.currentTimeMillis(),
                    coverUrl = if (same) cur.coverUrl else null,
                    lyric = if (same) cur.lyric else null,
                    lyricKey = if (same) cur.lyricKey else "",
                )
            }

            "update_album" -> {
                val d = data ?: return
                val url = d.optString("album_url")
                if (url.isNotBlank()) {
                    snap.value = cur.copy(coverUrl = url, receivedAt = System.currentTimeMillis())
                }
            }

            "update_lyric" -> {
                val d = data ?: return
                val lrc = d.optString("lyric")
                if (lrc.isNotBlank()) {
                    snap.value = cur.copy(
                        lyric = lrc,
                        lyricKey = songKey(cur.title, cur.artist),
                        receivedAt = System.currentTimeMillis(),
                    )
                }
            }
        }
    }

    private fun firstArtist(d: JSONObject): String {
        val arr = d.optJSONArray("key_artist") ?: return ""
        for (i in 0 until arr.length()) {
            val name = arr.optJSONObject(i)?.optString("singer").orEmpty()
            if (name.isNotBlank()) return name
        }
        return ""
    }

    private fun songKey(title: String, artist: String) = "$title|$artist"
}
