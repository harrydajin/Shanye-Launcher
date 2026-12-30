package com.example.carshared

import android.content.Context
import android.content.pm.PackageManager

/** 仅接受与当前应用同签名的山野桌面提供的服务配置。 */
object ServiceHost {
    fun trusted(context: Context): Boolean = runCatching {
        val pm = context.packageManager
        val owner = pm.resolveContentProvider("com.example.carlauncher.serverconfig", 0)?.packageName
        owner == "com.example.carlauncher" &&
            pm.checkSignatures(context.packageName, owner) == PackageManager.SIGNATURE_MATCH
    }.getOrDefault(false)
}
