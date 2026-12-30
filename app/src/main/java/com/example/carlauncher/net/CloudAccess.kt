package com.example.carlauncher.net

import android.content.Context
import com.example.carshared.ServiceConfigWire

/** 未配置或未登录时保留本地功能，不触发云请求。 */
object CloudAccess {
    const val LOGIN_OR_SELF_HOSTED = ServiceConfigWire.LOGIN_OR_SELF_HOSTED

    fun blockedMessage(ctx: Context?): String? {
        val c = ctx?.applicationContext ?: AppEndpoints.appContext() ?: return null
        val mode = AppEndpoints.serviceMode(c)
        return when (mode) {
            ServiceMode.OFFLINE -> LOGIN_OR_SELF_HOSTED
            ServiceMode.OFFICIAL ->
                if (AppEndpoints.hasAccountCredential(c)) null else LOGIN_OR_SELF_HOSTED
            ServiceMode.CUSTOM -> if (AppEndpoints.hasAccountCredential(c)) null else LOGIN_OR_SELF_HOSTED
        }
    }
}