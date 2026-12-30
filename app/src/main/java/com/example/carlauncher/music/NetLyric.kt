package com.example.carlauncher.music

import android.content.Context
import android.util.Log
import com.example.carlauncher.data.LyricLine
import com.example.carlauncher.music.lyric.Lrc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

/**
 * 联网取歌词 —— 给"自己不提供歌词"的播放器兜底。
 *
 * 汽水音乐（`com.luna.music`）的 MediaSession 只有歌名/歌手/封面，通知栏、
 * 缓存目录、会话事件里都没有一句歌词（实测），但它播的歌在网易云曲库里基本
 * 都有，所以按"歌名 + 歌手"去网易云公开接口查一次就行，还能顺带拿到译文。
 *
 * 这是异步的：调用方每次刷新都会问一句，第一次必然返回空（同时后台去取），
 * 取到之后自己触发一次刷新，界面就有了 —— 绝不阻塞每秒一次的刷新。
 */
object NetLyric {

    private const val TAG = "NetLyric"

    private val mem = object : LinkedHashMap<String, List<LyricLine>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<LyricLine>>) =
            size > 24
    }
    private val pending = HashSet<String>()

    /**
     * 搜索入口，按"能用"的顺序排。同一个域名下不同入口的限流是分开算的，
     * 一个报 405（操作频繁）就换下一个；三个都不行才认输。
     */
    private val SEARCH = listOf(
        "https://music.163.com/api/search/get?s=%s&type=1&limit=10",
        "https://music.163.com/api/search/get/web?s=%s&type=1&offset=0&limit=10",
        "https://music.163.com/api/cloudsearch/pc?s=%s&type=1&limit=10",
    )


    /** 查不到的也记一笔，两分钟内不再去撞 —— 刷新是每秒一次，不拦会一直打接口 */
    private val failed = HashMap<String, Long>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 拿歌词：命中缓存立即给，否则返回空并在后台去取 */
    fun get(
        ctx: Context,
        title: String,
        artist: String,
        durationMs: Long,
        /** 用户手动点了"重试"：绕开"两分钟内不再查"的退避，马上再撞一次 */
        force: Boolean = false
    ): List<LyricLine> {
        if (title.isBlank()) return emptyList()
        val key = keyOf(title, artist)
        mem[key]?.let { if (!force) return it }
        if (force) {
            synchronized(failed) { failed.remove(key) }
        } else {
            val lastFail = failed[key] ?: 0L
            if (System.currentTimeMillis() - lastFail < 120_000) return emptyList()
        }
        synchronized(pending) { if (!pending.add(key)) return emptyList() }
        val app = ctx.applicationContext
        scope.launch {
            try {
                val got = runCatching { fetch(app, key, title, artist, durationMs) }
                    .onFailure { Log.w(TAG, "fetch fail: $it") }
                    .getOrDefault(emptyList())
                if (got.isNotEmpty()) {
                    mem[key] = got
                    com.example.carlauncher.data.MediaRepo.refreshAsync(app)
                } else {
                    failed[key] = System.currentTimeMillis()
                }
                Log.i(TAG, "fetch '$title - $artist' -> ${got.size} lines")
            } finally {
                synchronized(pending) { pending.remove(key) }
            }
        }
        return emptyList()
    }

    private fun keyOf(title: String, artist: String) =
        "${norm(title)}|${norm(artist)}"

    private fun fetch(
        ctx: Context,
        key: String,
        title: String,
        artist: String,
        durationMs: Long,
    ): List<LyricLine> {
        readDisk(ctx, key, durationMs)?.let { return it }

        val q = URLEncoder.encode("$title $artist".trim(), "UTF-8")
        var songs: JSONArray? = null
        for (url in SEARCH) {
            val resp = http(url.format(q)) ?: continue
            val arr = runCatching {
                JSONObject(resp).optJSONObject("result")?.optJSONArray("songs")
            }.getOrNull()
            if (arr != null && arr.length() > 0) {
                songs = arr
                break
            }
            // 405 = 这个出口被限流了（同一 IP 请求太密），换下一个入口
            Log.i(TAG, "search miss len=${resp.length} head=${resp.take(120)}")
        }

        if (songs == null) return emptyList()
        val hit = best(songs, title, artist, durationMs) ?: run {
            Log.i(TAG, "no match for '$title - $artist'")
            return emptyList()
        }
        val id = hit.optLong("id")
        if (id <= 0) return emptyList()

        val raw = http("https://music.163.com/api/song/lyric?id=$id&lv=-1&tv=-1&kv=-1")
            ?: return emptyList()
        val obj = JSONObject(raw)
        val lrc = obj.optJSONObject("lrc")?.optString("lyric").orEmpty()
        if (lrc.isBlank()) return emptyList()
        val tlrc = obj.optJSONObject("tlyric")?.optString("lyric").orEmpty()

        // 有时间轴就用时间轴；一串纯文本（网易云不少网络歌曲就是这样）就按行均分
        val main = Lrc.parse(lrc).ifEmpty { Lrc.plain(lrc, durationMs) }
        val trans = Lrc.parse(tlrc).ifEmpty {
            if (tlrc.isBlank()) emptyList() else Lrc.plain(tlrc, durationMs)
        }
        val lines = Lrc.merge(main, trans)
        // 两分钟的歌唱出两行词，基本是挂错了（或者那首本身就是纯音乐），不如不要
        if (lines.size < 4 && durationMs > 90_000) {
            Log.i(TAG, "hit '${hit.optString("name")}' id=$id 只有 ${lines.size} 行，判为误配")
            return emptyList()
        }
        Log.i(TAG, "hit '${hit.optString("name")}' id=$id lines=${lines.size} trans=${trans.isNotEmpty()}")
        if (lines.isNotEmpty()) writeDisk(ctx, key, lrc, tlrc, durationMs)
        return lines
    }

    /**
     * 从搜索结果里挑一条。
     *
     * 判据只有三条：歌名像、歌手对、时长接近。**歌名对上还不够** —— 同名的
     * 翻唱、伴奏、DJ 版满地都是，只靠歌名会挂错歌词，所以还要求"歌手对"或
     * "时长差 8 秒以内"至少中一条，两个都不中就不要。
     */
    private fun best(songs: JSONArray, title: String, artist: String, durationMs: Long): JSONObject? {
        val nt = norm(title)
        val na = norm(artist)
        var best: JSONObject? = null
        var bestScore = 0.0
        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i) ?: continue
            val name = norm(s.optString("name"))
            val sc = when {
                name == nt -> 60.0
                name.contains(nt) || nt.contains(name) -> 35.0
                else -> continue
            }
            var score = sc

            val arts = buildString {
                val arr = s.optJSONArray("artists") ?: s.optJSONArray("ar")
                if (arr != null) for (j in 0 until arr.length()) {
                    append(arr.optJSONObject(j)?.optString("name").orEmpty())
                }
            }
            val narts = norm(arts)
            val artistHit = na.isNotBlank() && narts.isNotBlank() &&
                (narts.contains(na) || na.contains(narts))
            if (artistHit) score += 25.0

            val d = s.optLong("duration").let { if (it > 0) it else s.optLong("dt") }
            var durHit = false
            if (durationMs > 0 && d > 0) {
                val diff = abs(d - durationMs)
                durHit = diff < 8000
                when {
                    diff < 3000 -> score += 20.0
                    diff < 8000 -> score += 8.0
                    diff > 20000 -> continue   // 时长差太多，基本是另一首
                }
            }
            if (!artistHit && !durHit) continue

            if (score > bestScore) {
                bestScore = score
                best = s
            }
        }
        return if (bestScore >= 55.0) best else null
    }


    private fun http(url: String): String? = runCatching {
        if (com.example.carlauncher.net.AppEndpoints.contentBase().isBlank() ||
            !com.example.carlauncher.net.AppEndpoints.hasAccountCredential()) return null
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 4000
        conn.readTimeout = 5000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0 Safari/537.36"
        )
        conn.setRequestProperty("Referer", "https://music.163.com/")
        conn.inputStream.bufferedReader().use { it.readText() }
    }.onFailure { Log.w(TAG, "http ${url.take(90)}: $it") }.getOrNull()

    private fun dir(ctx: Context) = File(ctx.filesDir, "netlyric").apply { if (!exists()) mkdirs() }

    private fun file(ctx: Context, key: String) =
        File(dir(ctx), Integer.toHexString(key.hashCode()) + ".txt")

    private fun readDisk(ctx: Context, key: String, durationMs: Long): List<LyricLine>? = runCatching {
        val f = file(ctx, key)
        if (!f.exists()) return null
        val all = f.readText()
        val head = all.lineSequence().firstOrNull().orEmpty()
        // 文件头记着这条歌词对应多长的歌。时长对不上就是同名不同版本，作废重查
        if (head.startsWith("#")) {
            val cachedDur = head.removePrefix("#").toLongOrNull() ?: 0L
            if (cachedDur > 0 && durationMs > 0 && abs(cachedDur - durationMs) > 12_000) {
                f.delete()
                return null
            }
        }
        val body = all.substringAfter('\n', all)
        val parts = body.split("\n@@@\n", limit = 2)
        val lrcRaw = parts[0]
        val tlRaw = parts.getOrElse(1) { "" }
        val main = Lrc.parse(lrcRaw).ifEmpty { Lrc.plain(lrcRaw, durationMs) }
        val trans = Lrc.parse(tlRaw).ifEmpty {
            if (tlRaw.isBlank()) emptyList() else Lrc.plain(tlRaw, durationMs)
        }
        Lrc.merge(main, trans).ifEmpty { null }
    }.getOrNull()

    private fun writeDisk(
        ctx: Context,
        key: String,
        lrc: String,
        tlrc: String,
        durationMs: Long,
    ) = runCatching {
        val f = file(ctx, key)
        // 一个目录别无限长：歌词文件不大，但曲库刷起来也会攒，超过 200 个清一次
        val d = dir(ctx)
        if (d.listFiles()?.size ?: 0 > 200) d.listFiles()?.forEach { it.delete() }
        f.writeText("#$durationMs\n" + lrc + "\n@@@\n" + tlrc)
    }.getOrNull()


    private fun norm(s: String): String = s.lowercase()
        .replace(Regex("\\s+"), "")
        .replace(Regex("[\\-—_()（）\\[\\]【】,.、·'\"!?？！/&+]"), "")
}
