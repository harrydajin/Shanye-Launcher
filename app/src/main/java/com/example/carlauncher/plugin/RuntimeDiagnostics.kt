package com.example.carlauncher.plugin

import android.content.Context
import com.example.carlauncher.net.AppEndpoints
import com.example.carlauncher.net.ToolInstaller

/** 只收集版本、进程和心跳，无消息正文、账号和定位信息。 */
object RuntimeDiagnostics {
    fun snapshot(ctx: Context): String = buildString {
        appendLine("服务模式 · " + AppEndpoints.serviceMode(ctx).label)
        for ((id, label) in mapOf("voice" to "语音", "island" to "灵动岛", "wallpaper" to "壁纸")) {
            val tool = ToolInstaller.tool(id) ?: continue
            val version = ToolInstaller.installedName(ctx, tool.pkg)
            val health = CardPlugins.healthOf(tool.pkg)
            val status = when {
                version.isBlank() -> "未安装"
                !CardPlugins.isEnabled(tool.pkg) -> "已禁用"
                id == "island" && IslandBridge.isIslandOnline() -> "已连接"
                health != null && health.totalCards > 0 -> health.summary()
                CardPlugins.isAlive(tool.pkg) -> "进程运行中"
                else -> "未收到运行状态"
            }
            appendLine("$label $version · $status")
        }
    }.trimEnd()
}
