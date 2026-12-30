package com.example.carlauncher.music

import com.example.carlauncher.data.LyricLine
import com.example.carlauncher.music.lyric.Krc
import com.example.carlauncher.music.lyric.Lrc
import java.io.File
import java.net.URLEncoder

/**
 * 酷狗歌词适配（本地缓存 + 嘟嘟那套线上接口）。
 *
 * 两段：
 * 1. **本地 krc**：酷狗会把放过的歌的歌词按 `<歌曲id>-0.krc` 缓存在自己的
 *    沙盒目录里，而它在 MediaSession 上报的 MEDIA_ID 就是同一个 id。这条路
 *    免流量、行级时间戳最准，命中就直接用。
 * 2. **线上**：没缓存（换设备、刚装的歌、清过缓存）就走酷狗自己的歌词站，
 *    和嘟嘟桌面用的是同一套接口 ——
 *    `lyrics.kugou.com/search` 用「歌名-歌手 + 时长」搜到候选（含 id、accesskey），
 *    再 `lyrics.kugou.com/download` 拿 base64 的 LRC。
 *    以前只有第 1 段，没缓存的歌就永远显示"暂无歌词"，曲库覆盖差一截。
 *
 * 目录在别的 App 的 Android/data 下，targetSdk 34 的普通文件访问读不到，
 * 所以先试直接读，读不到再用 root 提权 cat。车机已经 root，这条路稳定。
 */
object KugouLink {

    const val PKG = "com.kugou.android.auto"

    private const val DIR = "/storage/emulated/0/Android/data/$PKG/files/lyric"
    private const val SEARCH = "https://lyrics.kugou.com/search"
    private const val DOWNLOAD = "https://lyrics.kugou.com/download"

    /** 解码结果缓存：同一首反复刷新不要重复解压 / 重复请求 */
    private val cache = object : LinkedHashMap<String, List<LyricLine>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<LyricLine>>?) =
            size > 12
    }

    /** 负缓存：明确没有歌词的 key 记一下，免得每秒都去敲一次 root / 打一次网络 */
    private val missing = HashSet<String>()

    /**
     * @param mediaId 酷狗在 MediaSession 里给的 MEDIA_ID，一般就是纯数字歌曲 id
     * @param title   歌名（本地缓存没命中时用来搜线上）
     * @param artist  歌手
     * @param durationMs 时长，跟搜索结果比对，能挡掉一大半同名错配
     */
    fun lyric(
        mediaId: String,
        title: String = "",
        artist: String = "",
        durationMs: Long = 0L
    ): List<LyricLine> {
        val key = if (mediaId.isNotBlank()) "id:$mediaId" else "q:$title|$artist|$durationMs"
        if (key == "q:||0") return emptyList()
        cache[key]?.let { return it }
        if (key in missing) return emptyList()

        // ---- 1. 本地 krc ----
        if (mediaId.isNotBlank()) {
            val bytes = readFile("$DIR/$mediaId-0.krc")
                ?: listShards(mediaId).firstNotNullOfOrNull { readFile("$DIR/$it") }
            if (bytes != null) {
                val lines = Krc.parse(bytes)
                if (lines.isNotEmpty()) {
                    cache[key] = lines
                    return lines
                }
            }
        }

        // ---- 2. 线上（嘟嘟同款） ----
        if (title.isNotBlank()) {
            val lines = fetchOnline(title, artist, durationMs)
            if (lines.isNotEmpty()) {
                cache[key] = lines
                return lines
            }
        }

        if (missing.size > 200) missing.clear()
        missing.add(key)
        return emptyList()
    }

    /** 清掉负缓存（换歌时不必调，用户手动"重新取歌词"时才用得上） */
    fun reset() {
        missing.clear()
    }

    /** 搜 → 取第一条候选 → 下 LRC（base64）→ 解析 */
    private fun fetchOnline(title: String, artist: String, durationMs: Long): List<LyricLine> {
        return runCatching {
            val kw = if (artist.isBlank()) title else "$title-$artist"
            val searchUrl = "$SEARCH?" + listOf(
                "ver=1",
                "man=yes",
                "client=pc",
                "keyword=" + URLEncoder.encode(kw, "UTF-8"),
                "duration=${if (durationMs > 0) durationMs else 0}"
            ).joinToString("&")

            val searchJson = http(searchUrl) ?: return emptyList()
            // 只要 id / accesskey，不引 JSON 库：这两个字段结构固定
            val id = firstString(searchJson, "\"id\"") ?: return emptyList()
            val accessKey = firstString(searchJson, "\"accesskey\"") ?: return emptyList()

            val dlUrl = "$DOWNLOAD?" + listOf(
                "ver=1",
                "client=pc",
                "id=" + URLEncoder.encode(id, "UTF-8"),
                "accesskey=" + URLEncoder.encode(accessKey, "UTF-8"),
                "charset=utf8",
                "fmt=lrc"
            ).joinToString("&")

            val dlJson = http(dlUrl) ?: return emptyList()
            val b64 = firstString(dlJson, "\"content\"") ?: return emptyList()
            val raw = String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
            val parsed = Lrc.parse(raw)
            if (parsed.isNotEmpty()) parsed
            else Lrc.plain(raw, durationMs)
        }.getOrDefault(emptyList())
    }

    /** 取 JSON 里第一个 `"key":"value"` 的 value，处理了转义引号 */
    private fun firstString(json: String, keyToken: String): String? {
        val i = json.indexOf(keyToken)
        if (i < 0) return null
        var j = json.indexOf('"', i + keyToken.length)
        // 冒号后面可能就是字符串
        if (j < 0) return null
        val sb = StringBuilder()
        var k = j + 1
        while (k < json.length) {
            val c = json[k]
            when {
                c == '\\' && k + 1 < json.length -> {
                    sb.append(json[k + 1]); k += 2
                }
                c == '"' -> return sb.toString()
                else -> {
                    sb.append(c); k++
                }
            }
        }
        return null
    }

    private fun http(url: String): String? = runCatching {
        if (com.example.carlauncher.net.AppEndpoints.contentBase().isBlank() ||
            !com.example.carlauncher.net.AppEndpoints.hasAccountCredential()) return null
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 6000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        conn.disconnect()
        text?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun readFile(path: String): ByteArray? {
        // 先按普通文件读（同一存储卷上的公共目录，某些系统版本是允许的）
        runCatching {
            val f = File(path)
            if (f.canRead()) {
                val b = f.readBytes()
                if (b.size > 16) return b
            }
        }
        // 再走 root
        return runCatching {
            val p = ProcessBuilder("su", "-c", "cat '$path'").redirectErrorStream(false).start()
            val out = p.inputStream.use { it.readBytes() }
            p.waitFor()
            if (out.size > 16) out else null
        }.getOrNull()
    }

    /** 同一首歌拆成多个分片时（-0、-1…），列一下目录挑一个 */
    private fun listShards(mediaId: String): List<String> {
        val raw = runCatching {
            val p = ProcessBuilder("su", "-c", "ls '$DIR'").start()
            val text = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor()
            text
        }.getOrNull().orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("$mediaId-") && it.endsWith(".krc") }
            .toList()
    }
}
