package com.example.carshared

import android.content.Context
import java.net.HttpURLConnection
import java.net.URI
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

/** Private trust anchor scoped to one signed service profile. Hostname verification remains enabled. */
object LocalServiceTls {
    fun sameOrigin(base: String, target: String): Boolean = runCatching {
        val source = URI(LocalExtensions.endpoint(base) ?: return false)
        val remote = URI(target)
        source.host.equals(remote.host, ignoreCase = true) && remote.rawUserInfo == null &&
            (remote.scheme == "https" || remote.scheme == "wss") &&
            (if (source.port < 0) 443 else source.port) == (if (remote.port < 0) 443 else remote.port)
    }.getOrDefault(false)

    fun factory(ctx: Context, target: String): SSLSocketFactory? {
        val assets = LocalExtensions.assets(ctx, LocalExtensions.Module.CLOUD) ?: return null
        val root = assets.open("shanye/service.txt").bufferedReader().use { it.readText() }
        if (!sameOrigin(root, target)) return null
        val input = try {
            assets.open("shanye/trust.der")
        } catch (_: java.io.FileNotFoundException) {
            return null // A URL-only extension uses normal Android trust.
        }
        val cert = input.use { CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate }
        cert.checkValidity()
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("service", cert)
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        return SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }.socketFactory
    }

    fun configure(ctx: Context?, connection: HttpURLConnection) {
        require(connection is HttpsURLConnection) { "服务仅支持 HTTPS" }
        connection.instanceFollowRedirects = false
        if (ctx != null) factory(ctx, connection.url.toString())?.let { connection.sslSocketFactory = it }
    }
}
