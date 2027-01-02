package com.example.carlauncher.util

import android.content.Context

/** Retain diagnostics and the foreground query shared by navigation. Window actions live in WindowEngine. */
object RootSplit {
    /** 最近一次分屏脚本的完整输出，失败时给用户看现场 */
    @Volatile
    var lastLog: String? = null

    /**
     * 自检。
     *
     * 只打三件真正决定成败的事，且按重要性排在最前面 —— 前几版把 `am stack` 的
     * 异常堆栈打在最上面，一屏全是废话，最关键的栈列表被挤到了屏幕外。
     */
    fun diagnose(): String {
        val script = buildString {
            // su 的审计日志会污染 stdout，先整体掐掉
            append("exec 2>/dev/null\n")
            // 一、系统级分屏能力。false 的话 am 怎么调都白搭。
            append("echo '[cap] 系统分屏能力'; ")
            append("dumpsys activity 2>/dev/null | grep -i -m1 'SupportsSplitScreen' || echo '无该字段'\n")
            // 二、这台机器的 am 到底认不认 --windowingMode。
            // 不认的话，之前所有"带窗口模式启动"的打法全是空转，一行就能定性。
            append("echo '[wm] am 是否支持 --windowingMode'; ")
            append("am help start 2>/dev/null | grep -i -m1 'windowingMode' || echo '不支持(关键)'\n")
            // 三、自由窗口开关（另一条可能的替代路线）
            append("echo '[free] 自由窗口开关'; ")
            append("echo \"freeform=$(settings get global enable_freeform_support) resizable=$(settings get global force_resizable_activities)\"\n")
            // 四、真实的栈列表。Android 10 的栈 id 是动态分配的，不是固定 3/4。
            append("echo '[stacks] 栈 id / 模式'; ")
            append("am stack list 2>/dev/null | grep -E '^Stack id=|mWindowingMode=' ")
            append("| sed 's/.*mWindowingMode=\\([a-z-]*\\).*/      mode=\\1/' | head -12\n")
            // 五、前台是谁
            append("echo '[fg] 前台'; ")
            append("dumpsys activity activities 2>/dev/null | grep -m1 mResumedActivity | sed 's/.*u0 //'\n")
        }
        val out = RootShell.exec(script, 30)
        lastLog = out
        return out ?: "root 命令无返回：su 拒绝或超时"
    }

    /** 读当前前台包名（排除自己） */
    fun currentForeground(ctx: Context): String? {
        val out = RootShell.exec(
            "dumpsys activity activities | grep -m1 mResumedActivity",
            8
        ) ?: return null
        val pkg = Regex("""u0\s+([A-Za-z0-9_.]+)/""").find(out)?.groupValues?.get(1)
        return pkg?.takeIf { it != ctx.packageName }
    }
}
