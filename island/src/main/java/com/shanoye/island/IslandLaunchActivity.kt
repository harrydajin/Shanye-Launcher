package com.shanoye.island

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log

/**
 * 灵动岛的桌面入口：灵动岛本身是后台常驻悬浮胶囊。
 *
 * 从桌面/应用列表点开时不再直接进入全屏设置页，只拉起常驻服务显示胶囊并立刻退出；
 * 需要改配置时，点击胶囊里的设置入口（或通知）再打开 [MainActivity]。
 * 悬浮窗权限/总开关还没就绪时仍回落到设置页，避免用户点了没反应。
 */
class IslandLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ready = Prefs.enabled(this) && DynamicIslandService.canDraw(this)
        if (ready) {
            Log.i("IslandService", "桌面入口启动：只显示灵动岛胶囊")
            DynamicIslandService.sync(this)
            PluginReport.push(this)
        } else {
            Log.i("IslandService", "桌面入口启动：未开启或缺少悬浮窗权限，转入设置页")
            runCatching { startActivity(Intent(this, MainActivity::class.java)) }
        }
        finish()
        overridePendingTransition(0, 0)
    }
}