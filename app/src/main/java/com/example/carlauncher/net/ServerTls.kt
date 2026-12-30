package com.example.carlauncher.net

import android.content.Context
import java.net.HttpURLConnection
import javax.net.ssl.HttpsURLConnection

/** 所有自建服务使用 Android 系统证书链和主机名校验。禁止重定向带走登录信息。 */
object ServerTls {
    @Suppress("UNUSED_PARAMETER")
    fun configure(ctx: Context?, conn: HttpURLConnection) {
        conn.instanceFollowRedirects = false
        require(conn is HttpsURLConnection) { "自建服务需要有效的 HTTPS 证书" }
    }
}
