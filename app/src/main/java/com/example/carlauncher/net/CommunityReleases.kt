package com.example.carlauncher.net

import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

/** Public Release assets only. Never attach self-hosted credentials or a custom TLS configuration. */
internal object CommunityReleases {
    private const val REPOSITORY = "/harrydajin/Shanye-Launcher"
    private const val ROOT = "$REPOSITORY/releases/"
    const val WEBSITE = "https://harrydajin.github.io/Shanye-Launcher/"
    const val PROJECT = "https://github.com$REPOSITORY"
    const val PAGE = "$PROJECT/releases/latest"
    const val ISSUES = "$PROJECT/issues"
    const val LICENSE = "$PROJECT/blob/main/LICENSE"
    private const val SUMS = "SHA256SUMS.txt"
    private const val LIMIT = 256 * 1024
    private val prefix = mapOf("app" to "Launcher", "voice" to "Voice", "wallpaper" to "Wallpaper",
        "island" to "Island", "obdbridge" to "OBDBridge")
    private val version = Regex("""[0-9]{1,8}(?:\.[0-9]{1,8}){2}""")
    private val apk = Regex("""Shanye-(Launcher|Voice|Wallpaper|Island|OBDBridge)-([0-9.]+)(?:-(armeabi-v7a|arm64-v8a|x86_64|x86|universal))?\.apk""")
    private val voiceUpdate = Regex("""Shanye-Voice-update-([0-9.]+)-(armeabi-v7a|arm64-v8a|x86_64|x86|universal)[.]apk""")
    private val checksum = Regex("""([0-9a-fA-F]{64})[ \t]+\*?([^\s]+)""")
    private val assetHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private val arm = setOf("arm64-v8a", "armeabi-v7a")
    private val intel = setOf("x86_64", "x86")

    data class Asset(val name: String, val versionName: String, val sha256: String, val abi: String) {
        val url get() = "$PAGE/download/$name"
    }
    class NoCompatibleVoice : IllegalStateException("GitHub 当前发布没有适合本机架构的语音包")

    /** The public checksum list has version names only. APK versionCode is always checked before install. */
    fun newer(remote: String, local: String): Boolean {
        if (!version.matches(remote) || !version.matches(local)) return false
        val a = remote.split('.').map { it.toInt() }
        val b = local.split('.').map { it.toInt() }
        val index = a.indices.firstOrNull { a[it] != b[it] } ?: return false
        return a[index] > b[index]
    }

    fun select(text: String, id: String, supported: List<String>, appOnly: Boolean = false): Asset {
        val full = selectFull(text, id, supported)
        if (!appOnly || id != "voice" || full.abi.isBlank()) return full
        // The full package always decides version and ABI. Never offer an orphan update for a new install.
        val name = "Shanye-Voice-update-" + full.versionName + "-" + full.abi + ".apk"
        val update = text.removePrefix("\uFEFF").lineSequence().mapNotNull {
            checksum.matchEntire(it.trim())?.takeIf { m -> m.groupValues[2] == name }
        }.singleOrNull() ?: return full
        return full.copy(name = name, sha256 = update.groupValues[1].lowercase(Locale.ROOT))
    }

    private fun selectFull(text: String, id: String, supported: List<String>): Asset {
        val kind = prefix.getValue(id)
        val matches = text.removePrefix("\uFEFF").lineSequence().mapNotNull { line ->
            val (hash, file) = checksum.matchEntire(line.trim())?.destructured ?: return@mapNotNull null
            val (product, number, abi) = apk.matchEntire(file)?.destructured ?: return@mapNotNull null
            if (product != kind || !version.matches(number) || (id != "voice" && abi != "")) return@mapNotNull null
            Asset(file, number, hash.lowercase(Locale.ROOT), abi)
        }.toList()
        require(matches.isNotEmpty()) { "GitHub 当前发布缺少对应安装包或校验值" }
        require(matches.map { it.versionName }.distinct().size == 1 &&
            matches.distinctBy { it.abi }.size == matches.size) { "GitHub 安装包有重复，请核对发布清单" }
        if (id != "voice") return matches.single()
        val family = when (supported.firstOrNull()) {
            in arm -> arm
            in intel -> intel
            else -> emptySet()
        }
        val packages = matches.associateBy { it.abi }
        supported.filter { it in family }.forEach { packages[it]?.let { found -> return found } }
        // The pre-split 1.0.71 APK includes ARM32 only, even though its filename has no ABI.
        if (family == arm && "armeabi-v7a" in supported) packages[""]?.let { return it }
        if (family.isNotEmpty()) packages["universal"]?.let { return it }
        throw NoCompatibleVoice()
    }

    fun allowed(uri: URI, name: String, redirect: Boolean): Boolean {
        if (uri.scheme != "https" || uri.rawUserInfo != null || uri.rawFragment != null ||
            uri.port != -1 || uri.host == null || uri.rawAuthority != uri.host) return false
        if (redirect && uri.host in assetHosts) return true
        if (uri.host != "github.com" || uri.rawQuery != null) return false
        val path = uri.rawPath
        if (path == "${ROOT}latest/download/$name") return true
        if (!redirect || !path.startsWith("${ROOT}download/v")) return false
        val tag = path.removePrefix("${ROOT}download/v").substringBefore('/')
        return version.matches(tag) && path == "${ROOT}download/v$tag/$name"
    }

    /** GitHub redirects latest -> tagged release -> signed asset URL. Check every hop before opening. */
    fun open(url: String, offset: Long = 0): HttpURLConnection {
        var uri = URI(url)
        val file = uri.rawPath.substringAfterLast('/')
        require(file == SUMS || apk.matches(file) || voiceUpdate.matches(file)) { "GitHub 文件名无效" }
        for (step in 0..4) {
            require(allowed(uri, file, step > 0)) { "GitHub 下载地址不受信任" }
            val conn = (uri.toURL().openConnection() as HttpsURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = if (file == SUMS) 12_000 else 35_000
                useCaches = false
                setRequestProperty("User-Agent", "Shanye-Launcher")
                setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
            }
            try {
                when (val code = conn.responseCode) {
                    200 -> return conn
                    206, 416 -> if (offset > 0L) return conn else error("GitHub 返回了不完整的文件")
                    301, 302, 303, 307, 308 -> uri = uri.resolve(conn.getHeaderField("Location") ?: error("GitHub 重定向缺少地址"))
                    else -> error("GitHub 下载失败（HTTP $code）")
                }
            } catch (failure: Exception) {
                conn.disconnect()
                throw failure
            }
            conn.disconnect()
        }
        error("GitHub 重定向次数过多")
    }

    fun fetch(): String = readText(open("$PAGE/download/$SUMS"), "校验清单")

    /** Fetch only the public tag selected by the user. Do not reuse the cloud session or trust store. */
    fun notesUrl(number: String): String {
        require(version.matches(number))
        return "https://api.github.com/repos$REPOSITORY/releases/tags/v$number"
    }

    fun releaseNotes(number: String): String {
        val connection = URI(notesUrl(number)).toURL().openConnection() as HttpsURLConnection
        connection.apply {
            instanceFollowRedirects = false
            connectTimeout = 6_000
            readTimeout = 8_000
            useCaches = false
            setRequestProperty("User-Agent", "Shanye-Launcher")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        val release = org.json.JSONObject(readText(connection, "更新日志"))
        require(release.optString("tag_name") == "v$number" && !release.optBoolean("draft") &&
            !release.optBoolean("prerelease"))
        return (release.opt("body") as? String).orEmpty()
    }

    private fun readText(conn: HttpURLConnection, label: String): String {
        try {
            require(conn.responseCode == 200 && conn.contentLengthLong <= LIMIT) { "GitHub ${label}不可用" }
            return conn.inputStream.use { stream ->
                val data = ByteArray(LIMIT + 1)
                var length = 0
                while (length < data.size) {
                    val read = stream.read(data, length, data.size - length)
                    if (read < 0) break
                    length += read
                }
                require(length in 1..LIMIT) { "GitHub ${label}大小无效" }
                String(data, 0, length, Charsets.UTF_8)
            }
        } finally {
            conn.disconnect()
        }
    }

    fun errorMessage(error: Throwable?) = error?.message?.takeIf { it.startsWith("GitHub ") }
        ?: "无法连接 GitHub，可重试或在电脑下载后用 U 盘安装"
}
