package com.example.carlauncher.data

import kotlinx.coroutines.delay

internal object StopCheck {
    enum class Result(val message: String) {
        STOPPED("已结束"),
        DENIED("未获 Root 权限，请在系统应用设置中结束"),
        FAILED("结束失败，请在系统应用设置中操作"),
        UNKNOWN("未能确认应用已停止，请检查运行状态")
    }

    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+")
    fun allowed(pkg: String, self: String) = pkg != self && packageName.matches(pkg) &&
        pkg != "com.android.systemui" && pkg != "com.android.settings" &&
        listOf("com.syu.", "com.txznet.", "com.android.providers.", "com.android.inputmethod").none { pkg.startsWith(it) }

    // am 退出成功不代表停止成功。回读用户的包状态，不能凭空输出或进程列表判定。
    suspend fun verify(output: String?, stopped: () -> Boolean): Result {
        val reply = output?.trim() ?: return Result.UNKNOWN
        if (reply == "NO_PRIVILEGE" || reply.contains("Permission denied", true) ||
            reply.contains("SecurityException", true)) return Result.DENIED
        if (reply != "STOP_SENT") return Result.FAILED
        repeat(4) { i ->
            if (i > 0) delay(100)
            if (stopped()) return Result.STOPPED
        }
        return Result.UNKNOWN
    }
}
