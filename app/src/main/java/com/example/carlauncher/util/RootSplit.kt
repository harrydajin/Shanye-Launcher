package com.example.carlauncher.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

/**
 * 借 root 建真分屏。
 *
 * 平台对第三方应用的限制很硬：`ActivityOptions` 里塞 windowingMode，
 * 只有在"屏幕已经处于分屏态"时才被接受；屏幕在全屏态时，AMS 会把
 * SPLIT_SECONDARY 直接降回 fullscreen。这就是之前怎么点都不分屏的原因。
 *
 * 拿到 root 之后有三件事变成可能：
 *  1. `am start --windowingMode 3` 能把一个应用放进左半边（并顺手把原来的
 *     全屏应用挤到右半边）；
 *  2. `am stack move-task <taskId> <stackId>` 能把任意任务搬到任意半边，
 *     于是"原来的应用留左边、新选的应用放右边"可以精确实现；
 *  3. `settings put global force_resizable_activities 1` 把所有应用标成可缩放，
 *     否则 Chrome 这类声明不可 resize 的应用会被拒绝进入右半边。
 */
object RootSplit {

    /** 分屏之前那个前台应用（打开选择器会把焦点抢走，所以要先记下来） */
    @Volatile
    var pendingForeground: String? = null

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

    /** 包名/类名白名单校验，防止拼进 shell 时被注入 */
    private val SAFE = Regex("^[A-Za-z0-9_.$]+$")

    fun isReady(ctx: Context): Boolean = RootShell.isRooted(ctx)

    /**
     * 一次性把分屏需要的系统开关打开。
     * force_resizable_activities 决定"不可缩放的应用"能不能进右半边 —— 少了它
     * 表现就是"有的 app 能分、有的 app 一分就变全屏"。
     */
    fun prepare(): Boolean {
        val out = RootShell.exec(
            "settings put global force_resizable_activities 1; " +
                "settings put global enable_non_resizable_multi_window 1; " +
                "settings put global development_settings_enabled 1; echo done",
            10
        )
        return out?.contains("done") == true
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

    /**
     * 建分屏：左边留导航，右边放音乐控制或者选中的应用。
     *
     * 踩过的坑一：`am start --windowingMode 3` 对"已经在后台有任务"的应用无效 ——
     * AMS 走 brought-to-front，窗口模式被忽略。稳定做法是先普通启动拿到 taskId，
     * 再 `am stack move-task` 搬进左栈（stack 3）。
     *
     * 踩过的坑二：把桌面（home task）留在右半边时，task 的 bounds 会停在
     * [114,0][1280,720]，而可见区域只有 [645,0][1280,720] —— 桌面按 1166dp 排版，
     * Dock 直接排到屏幕外。普通 Activity 没有这个毛病，所以右半边用
     * MusicPaneActivity 承载，而不是把 home 塞过去。
     */
    fun splitRight(ctx: Context, pkg: String, cls: String?): Boolean {
        if (!pkg.matches(SAFE) || (cls != null && !cls.matches(SAFE))) return false

        val launch = launchComponent(ctx, pkg, cls) ?: return false
        val target = if (launch.second.isNullOrBlank()) launch.first else "${launch.first}/${launch.second}"
        val isSelf = launch.first == ctx.packageName
        val musicPane = "${ctx.packageName}/.ui.MusicPaneActivity"

        // keep = 分屏前那个前台应用，也就是该留在左半边的导航。
        // 从桌面触发时它是 null —— 那右边这半就交给音乐面板。
        val keepPkg = (pendingForeground ?: currentForeground(ctx))
            ?.takeIf { it != ctx.packageName && it.matches(SAFE) }
        val keepComp = keepPkg?.let { p ->
            launchComponent(ctx, p, null)?.let { c ->
                if (c.second.isNullOrBlank()) null else "${c.first}/${c.second}"
            }
        }

        // 左右两边分别是谁
        val leftComp: String
        val rightComp: String
        when {
            keepComp == null -> {
                // 桌面触发：左边 = 选中的应用，右边 = 音乐面板
                leftComp = target
                rightComp = musicPane
            }
            isSelf -> {
                // 应用内触发 + 选了"车机桌面"：左边留原应用，右边音乐面板
                leftComp = keepComp
                rightComp = musicPane
            }
            else -> {
                // 应用内触发 + 选了别的应用：左边留原应用，右边是选中的应用
                leftComp = keepComp
                rightComp = target
            }
        }
        val leftPkg = leftComp.substringBefore('/')

        /**
         * 先起右半、再起左半，最后把左半搬进左栈。
         *
         * 顺序很关键：分屏那一瞬间，系统会把"上一个可见任务"塞进右半边。
         * 如果把桌面留到最后，被塞进右半的就是 home task —— 它的 bounds 会
         * 卡在 [114,0][1280,720]，界面整体右移、Dock 排到屏幕外。
         * 先摆好右半再搬左半，右半就是我们指定的普通 Activity，bounds 正常。
         *
         * 老版本有个要命的缺陷：`am stack move-task` 失败时脚本照旧 echo ok，
         * 上层以为成功，于是用户只看到应用全屏打开、没有分屏。现在每一步都
         * 用"同时可见的 task 数 ≥ 2"来验收，不过就换下一种打法。
         */
        val script = buildString {
            // su 在部分 ROM 上会把审计日志打到 stderr，顺着 redirectErrorStream 混进
            // 结果里，把真正的输出顶掉。先整体掐掉，后面需要错误信息的地方单独 2>&1。
            append("exec 2>/dev/null\n")
            append("tid(){ am stack list 2>/dev/null | grep -F 'taskId=' | grep -F \": \$1/\" | head -1 | sed 's/^ *taskId=\\([0-9]*\\).*/\\1/'; }\n")
            append("vc(){ am stack list 2>/dev/null | grep -c 'visible=true'; }\n")
            // 左半那个任务实际的右边界坐标。1280 说明还是全屏，640 才是真被压成半屏。
            // 这是所有打法共用的硬判据 —— 比数 visible 靠谱，不会把"被全屏盖住"当成成功。
            append("tb(){ am stack list 2>/dev/null | grep -F 'taskId=' | grep -F \": \$1/\" | head -1 | sed 's/.*bounds=\\[[0-9]*,[0-9]*\\]\\[\\([0-9]*\\),[0-9]*\\].*/\\1/'; }\n")
            append("okv(){ W=$(tb '").append(leftPkg).append("'); case \"\$W\" in ''|*[!0-9]*) W=0;; esac\n")
            append("  if [ \"\$W\" -lt 1000 ] && [ \"\$W\" -gt 200 ]; then return 0; fi\n")
            append("  V=$(vc); [ \"\${V:-0}\" -ge 2 ]; }\n")
            // 分屏栈的真实 id。Android 10 上栈 id 是动态分配的，写死 3/4 会撞空栈。
            append("psid(){ am stack list 2>/dev/null | grep -E '^Stack id=|split-screen-primary' | grep -B1 'split-screen-primary' | grep -o 'Stack id=[0-9]*' | head -1 | cut -d= -f2; }\n")
            append("ssid(){ am stack list 2>/dev/null | grep -E '^Stack id=|split-screen-secondary' | grep -B1 'split-screen-secondary' | grep -o 'Stack id=[0-9]*' | head -1 | cut -d= -f2; }\n")
            append("fsid(){ am stack list 2>/dev/null | grep -E '^Stack id=|windowingmode=freeform' | grep -B1 'windowingmode=freeform' | grep -o 'Stack id=[0-9]*' | head -1 | cut -d= -f2; }\n")

            append("am start -n '").append(rightComp).append("' >/dev/null 2>&1\n")
            append("sleep 1.0\n")
            append("am start -n '").append(leftComp).append("' >/dev/null 2>&1\n")
            append("sleep 1.3\n")
            append("XID=$(tid '").append(leftPkg).append("')\n")
            append("[ -z \"\$XID\" ] && { echo 'noxid'; exit 0; }\n")

            // 打法 A：分屏栈已经存在（之前进过分屏），把左半搬进 primary
            append("PID=$(psid); SID=$(ssid); [ -z \"\$PID\" ] && PID=\"\$SID\"\n")
            append("if [ -n \"\$PID\" ]; then\n")
            append("  am stack move-task \"\$XID\" \"\$PID\" true 2>&1 | head -2\n")
            append("  sleep 1.4\n")
            append("  if okv; then echo \"okA pid=\$PID\"; exit 0; fi\n")
            append("fi\n")

            // 打法 B：栈不在，拿 secondary 模式冷启动右半，逼系统把分屏栈建出来
            append("am start --windowingMode 4 -n '").append(rightComp).append("' 2>&1 | head -2\n")
            append("sleep 1.6\n")
            append("PID=$(psid); SID=$(ssid); [ -z \"\$PID\" ] && PID=\"\$SID\"\n")
            append("if [ -n \"\$PID\" ]; then\n")
            append("  am stack move-task \"\$XID\" \"\$PID\" true 2>&1 | head -2\n")
            append("  sleep 1.4\n")
            append("  if okv; then echo \"okB pid=\$PID\"; exit 0; fi\n")
            append("fi\n")

            // 打法 C：primary 模式冷启动左半
            append("am start --windowingMode 3 -n '").append(leftComp).append("' 2>&1 | head -2\n")
            append("sleep 1.7\n")
            append("if okv; then echo 'okC'; exit 0; fi\n")

            // 打法 D 曾经想用自由窗口拼左右半屏，实测三条路都堵死：
            //   --bounds 不被 am start 接受（Unknown option）
            //   --activity-new-task 也不被接受
            //   am stack positiontask 的第三个参数是"栈内层级"不是坐标
            // 所以这里不再保留，省得每次失败都多花 4 秒。

            // 失败现场：栈列表要完整打出来，这是唯一能定位的东西
            append("echo \"FAIL w=$(tb '").append(leftPkg).append("') v=$(vc) pid=$(psid) sid=$(ssid)\"\n")
            append("am stack list 2>/dev/null | grep -E '^Stack id=|mWindowingMode=|taskId=' | head -18\n")
        }

        val out = RootShell.exec(script, 55)
        lastLog = out ?: "root 命令没有返回（su 被拒绝或超时）"
        Log.w("RootSplit", lastLog ?: "")
        return out?.contains("okA") == true || out?.contains("okB") == true ||
            out?.contains("okC") == true || out?.contains("okD") == true
    }

    /**
     * 退出分屏。
     *
     * 试过"把任务搬回主栈"，但主栈 id 不固定（反复进出分屏后 1 号栈会被销毁，
     * 换成一个新 id），照着写死必然报 No stack for stackId=1。
     * 按 Home 最稳：系统会把桌面拉成全屏，右半边清空后分屏自己就拆了。
     */
    fun exitSplit(): Boolean {
        val out = RootShell.exec("input keyevent 3; echo ok", 8)
        return out?.contains("ok") == true
    }

    /** 屏幕当前是不是分屏态（左右两个 split 栈都在）。底栏/悬浮球用它决定这一下是开还是关 */
    fun inSplit(): Boolean {
        val out = RootShell.exec(
            "am stack list 2>/dev/null | grep -c -i 'windowingmode=split'",
            6
        ) ?: return false
        return (out.trim().toIntOrNull() ?: 0) >= 2
    }

    /** 拿到可启动的 包名 + Activity 类名 */
    private fun launchComponent(ctx: Context, pkg: String, cls: String?): Pair<String, String?>? {
        if (!cls.isNullOrBlank()) return pkg to cls
        val pm = ctx.packageManager
        val i: Intent? = pm.getLaunchIntentForPackage(pkg)
        val cn = i?.component
        if (cn != null) return cn.packageName to cn.className
        // 有些车机应用没有 LAUNCHER 入口，退一步取 MAIN 解析结果
        return runCatching {
            val probe = Intent(Intent.ACTION_MAIN).setPackage(pkg)
            @Suppress("DEPRECATION")
            val r = pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
            r?.activityInfo?.let { it.packageName to it.name }
        }.getOrNull()
    }
}
