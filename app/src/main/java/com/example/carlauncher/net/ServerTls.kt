package com.example.carlauncher.net

import android.content.Context
import java.net.HttpURLConnection
import com.example.carshared.LocalServiceTls

/** 默认使用系统信任链。已安装的签名扩展只作用于对应的 HTTPS 服务。 */
object ServerTls {
    fun configure(ctx: Context?, conn: HttpURLConnection) {
        LocalServiceTls.configure(ctx ?: AppEndpoints.appContext(), conn)
    }
}
