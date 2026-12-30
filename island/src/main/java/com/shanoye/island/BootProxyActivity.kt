package com.shanoye.island

import android.app.Activity
import android.os.Bundle
import android.util.Log

/**
 * 透明启动代理：只供同签名桌面在开机时拉起，用来把灵动岛进程带起来。
 * 不显示任何界面，启动前台服务后立刻结束自己。
 */
class BootProxyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i("IslandService", "BootProxyActivity 被桌面唤醒")
        if (Prefs.bootStart(this) && Prefs.enabled(this)) {
            DynamicIslandService.sync(this)
        }
        finish()
        overridePendingTransition(0, 0)
    }
}