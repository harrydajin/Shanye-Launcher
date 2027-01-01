package com.shanoye.voice

import java.net.URI
import java.security.PublicKey
import java.security.Signature
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

/** A model revision has its own signature and release tag, independent of any APK version. */
internal data class SpeechModelRelease(
    val key: String, val revision: Int, val size: Long, val sha256: String,
    val lengths: Map<String, Long>,
) {
    val urls: List<String> get() {
        val tag = "model-$key-r$revision"
        return bases.map { "$it/releases/download/$tag/$tag.zip" }
    }

    companion object {
        const val VOSK_URL = "https://alphacephei.com/vosk/models/vosk-model-small-cn-0.22.zip"
        const val VOSK_SIZE = 43898754L
        const val VOSK_SHA = "3af8b0e7e0f835ae9d414ce5df580237a3cfb08d586c9fbbb0f7ff29ad5b14ba"
        private const val CNB = "https://cnb.cool/shanye-launcher/Shanye-Launcher/-"
        private val bases = listOf(CNB, "https://github.com/harrydajin/Shanye-Launcher")
        fun manifests(key: String) = listOf(
            "$CNB/git/raw/main/docs/models/$key.txt",
            "https://harrydajin.github.io/Shanye-Launcher/models/$key.txt",
        )

        fun verify(text: String, expected: String, signer: PublicKey): SpeechModelRelease {
            val lines = text.trim().lines()
            require(lines.size == 2)
            val algorithm = when (signer.algorithm) {
                "RSA" -> "SHA256withRSA"
                "EC" -> "SHA256withECDSA"
                else -> error("不支持的签名证书")
            }
            require(Signature.getInstance(algorithm).run {
                initVerify(signer)
                update(lines.first().toByteArray(Charsets.UTF_8))
                verify(Base64.getDecoder().decode(lines.last()))
            }) { "模型清单签名不匹配" }
            val parts = lines.first().split('|')
            require(parts.size == 6 && parts[0] == "shanye-asr-v1" && parts[1] == expected)
            val primary = expected == "sherpa"
            require(primary || expected == "vosk")
            val base = if (primary) OfflineModelFiles.sherpa else OfflineModelFiles.vosk
            val sizes = parts[5].split(',').map(String::toLong)
            require(sizes.size == base.size)
            val limit = (if (primary) 256L else 120L) * 1024 * 1024
            val lengths = base.keys.sorted().zip(sizes).toMap()
            require(lengths.all { (name, size) ->
                size in (if (base[name] == 0L) 0L else 1L)..(if (primary) limit else limit.coerceAtMost(64L shl 20))
            } && sizes.sum() <= limit)
            val revision = parts[2].toInt()
            val size = parts[3].toLong()
            require(revision > 0 && size in 1..limit && parts[4].matches(Regex("[a-f0-9]{64}")))
            return SpeechModelRelease(expected, revision, size, parts[4], lengths)
        }
    }
}

/** HTTPS only. No account, cloud token, custom trust manager or automatic redirects. */
internal object ModelHttp {
    fun allowed(uri: URI): Boolean {
        val host = uri.host ?: return false
        if (uri.scheme != "https" || uri.rawAuthority != host || uri.fragment != null) return false
        return host in setOf("alphacephei.com", "github.com", "harrydajin.github.io",
            "release-assets.githubusercontent.com", "objects.githubusercontent.com", "cnb.cool") ||
            listOf(".myqcloud.com", ".tencentcos.cn", ".cnb.cool").any(host::endsWith)
    }

    fun <T> read(url: String, offset: Long = 0, receive: (HttpsURLConnection) -> T): T {
        var uri = URI(url)
        repeat(5) {
            require(allowed(uri)) { "模型来源不受信任" }
            val conn = uri.toURL().openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 12_000
                conn.readTimeout = 30_000
                conn.useCaches = false
                conn.setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) conn.setRequestProperty("Range", "bytes=$offset-")
                when (conn.responseCode) {
                    200 -> return receive(conn)
                    206, 416 -> if (offset > 0) return receive(conn) else throw java.io.IOException("模型响应不完整")
                    301, 302, 303, 307, 308 -> uri = uri.resolve(conn.getHeaderField("Location") ?: error("跳转地址无效"))
                    else -> throw java.io.IOException("模型源暂不可用")
                }
            } finally { conn.disconnect() }
        }
        error("模型源跳转次数过多")
    }
}
