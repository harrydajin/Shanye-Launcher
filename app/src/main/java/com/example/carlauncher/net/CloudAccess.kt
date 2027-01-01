package com.example.carlauncher.net

import android.content.Context
import com.example.carshared.ServiceConfigWire

/** 已配置的自建服务可直接访问。是否要求凭据由各个接口决定。 */
object CloudAccess {
    const val LOGIN_OR_SELF_HOSTED = ServiceConfigWire.LOGIN_OR_SELF_HOSTED

    fun blockedMessage(ctx: Context?): String? {
        val c = ctx?.applicationContext ?: AppEndpoints.appContext() ?: return null
        val mode = AppEndpoints.resolvedServices(c).mode
        return when (mode) {
            ServiceMode.OFFLINE -> ServiceConfigWire.SETUP_REQUIRED
            ServiceMode.OFFICIAL ->
                if (AppEndpoints.hasAccountCredential(c)) null else LOGIN_OR_SELF_HOSTED
            ServiceMode.CUSTOM -> null
        }
    }
}
