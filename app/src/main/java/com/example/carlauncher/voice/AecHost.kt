package com.example.carlauncher.voice

import android.content.Context
import android.util.Log
import com.example.carlauncher.util.RootShell

/**
 * 替语音插件拉起"AEC 参考流抓取"进程。
 *
 * 语音是独立 APK，普通应用身份调 su 在这台机器上会一直挂住等授权（实测 10 秒超时
 * 都不返回），所以它只能请桌面代跑 —— 桌面进程早就被授权过 root。
 *
 * 安全上不接受任何外部传入的路径：jar、FIFO 都固定拼到语音的私有目录下，
 * 脚本本身也只做"检查 → 拉起 → 记 pid"，即使有人伪造这条广播也只能重复拉起同一个
 * 程序，不构成任意命令执行。
 */
object AecHost {

    private const val TAG = "AecHost"

    const val ACTION_SPAWN = "com.shanoye.voice.AEC_TAP"

    private const val VOICE_DIR = "/data/user/0/com.shanoye.voice/files"
    /** AecLab 启动时自己把 pid 写在这里（不能用 $!，setsid 会 fork 后自己退出） */
    private const val PID_FILE = "/data/local/tmp/aec_lab.pid"

    @Volatile
    private var lastTry = 0L

    fun ensure(ctx: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        // 语音侧断流会退避重试，这里做个节流，别把 su 刷爆
        if (now - lastTry < 3000) return
        lastTry = now
        val script = buildString {
            append("D=").append(VOICE_DIR).append("; ")
            append("J=\$D/aectap.jar; F=\$D/aec_ref.fifo; P=").append(PID_FILE).append("; ")
            append("[ -f \$J ] || exit 1; ")
            append("[ -p \$F ] || mkfifo \$F; chmod 666 \$F; ")
            // 只看 pid 文件指向的那个进程：不做全表扫描，也不信 $!。
            // 之前用 pgrep -f 会匹配到脚本自己，用 $! 会拿到已经退出的 setsid，
            // 两种都导致"存活判断永远失败 → 每隔几秒杀掉重来"，参考流一直断。
            append("V=\$(cat \$P 2>/dev/null); ")
            if (!force) {
                append("if [ -n \"\$V\" ] && [ -d /proc/\$V ] && ")
                append("grep -qa AecLab /proc/\$V/cmdline 2>/dev/null; then exit 0; fi; ")
            }
            append("[ -n \"\$V\" ] && kill -9 \$V 2>/dev/null; ")
            // 必须 setsid：su 退出会把同会话子进程一起收走，nohup 挡不住（实测 2 秒后消失）
            append("CLASSPATH=\$J setsid app_process /system/bin AecLab \$F ")
            append("/data/local/tmp/aec_test_loud.pcm ")
            append("</dev/null >/data/local/tmp/aec_lab.log 2>&1 &")
        }
        val out = RootShell.exec(script, 10)
        Log.i(TAG, "参考抓取：${out?.trim()?.ifBlank { "已在运行" } ?: "拉起失败"}")
    }
}
