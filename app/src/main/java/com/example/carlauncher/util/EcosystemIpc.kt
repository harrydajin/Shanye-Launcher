package com.example.carlauncher.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Build

/**
 * 同签名生态应用之间的 IPC 边界。
 *
 * 桌面、语音、灵动岛、山野壁纸、车况桥以及内置插件都使用同一张签名证书，
 * 因此统一声明一条 signature 级权限：动态接收器注册时把它作为
 * broadcastPermission，Manifest 中导出的接收器/服务/Provider 把它作为
 * android:permission。普通第三方应用（没有同签名证书）无法持有该权限，
 * 也就无法伪造语音识别结果、灵动岛操作命令、车况数据或插件卡片。
 *
 * 注意：Android 10 的普通广播拿不到可靠的发送方 UID/包名，所以这里不靠
 * "校验广播里自报的 pkg"，而是靠系统在派发时做签名权限校验。
 */
object EcosystemIpc {
    const val PERMISSION = "com.example.carlauncher.permission.ECOSYSTEM_IPC"

    /**
     * 注册只接受同签名生态应用（持有 [PERMISSION]）广播的动态接收器。
     * Android 13+ 必须显式声明 EXPORTED；接收方仍由系统按 broadcastPermission 拦截。
     */
    @Suppress("UnspecifiedRegisterReceiverFlag")
    fun registerReceiver(app: Context, receiver: BroadcastReceiver, filter: IntentFilter) {
        val ctx = app.applicationContext
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, filter, PERMISSION, null, Context.RECEIVER_EXPORTED)
        } else {
            ctx.registerReceiver(receiver, filter, PERMISSION, null)
        }
    }
}