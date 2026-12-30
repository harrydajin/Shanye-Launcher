package com.example.carlauncher.music

import android.content.Context
import android.util.Log
import java.util.concurrent.TimeUnit

/**
 * 车机音源独占：开播前把其它播放器全部停掉。
 *
 * 只有一个喇叭，两路同时出声就是混播。Android 的标准做法是 requestAudioFocus，
 * 但那只对"守规矩的 app"有效 —— 实测这台车机上：
 *
 * - 通用暂停广播 `com.android.music.musicservicecommand`（command=pause）：Luna 无反应
 * - 媒体暂停键 KEYCODE_MEDIA_PAUSE：Luna 无反应
 * - 桌面自己请求 AUDIOFOCUS_GAIN 拿到手了，Luna 的 AudioTrack 依然是 started
 *
 * 所以只能强制停进程。桌面进程早就被授权过 root（参考信号那条链路就是它代跑 su），
 * 这里复用同一条通道，一条 shell 把所有竞争播放器 force-stop 掉。
 *
 * 为什么不逐个判断"它是不是正在播"：AudioManager.getActivePlaybackConfigurations()
 * 在部分 ROM 上只返回本应用自己的配置，拿不全；而车机场景下用户点了 U 盘音乐，
 * 本来就该进入"只听 U 盘"的模式，把别的音乐 app 清掉是符合预期的。
 */
object AudioSolo {

    private const val TAG = "AudioSolo"

    /**
     * 车机上常见的音乐/音频类应用。
     * 不在列表里也不影响 —— 它们只要守焦点规矩，自己就会让；不守的再加进来。
     */
    private val RIVALS = listOf(
        "com.tencent.qqmusiccar",      // QQ音乐车机版
        "com.tencent.qqmusic",         // QQ音乐手机版
        "com.luna.music",              // Luna 音乐（这台车上实测最顽固）
        "com.netease.cloudmusic",      // 网易云音乐
        "com.kugou.android",           // 酷狗
        "com.kuwo.kwmusiccar",         // 酷我车机版
        "com.ximalaya.ting.android",   // 喜马拉雅
        "com.spotify.music"
    )

    @Volatile private var lastEvictAt = 0L

    /**
     * 清场。同步等待但有时限（默认 600ms），超时就先放着继续播，
     * 免得 su 万一没响应把播放按钮卡死。
     *
     * @return true 表示命令跑完了；false 表示失败或超时
     */
    fun evictAndWait(ctx: Context, timeoutMs: Long = 900): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        // 1 秒内重复调用合并：切歌/连点播放没必要反复清场
        if (now - lastEvictAt < 1000) return true
        lastEvictAt = now

        val self = ctx.packageName
        // 并行执行：每条 am force-stop 都要起一个 app_process（一两百毫秒），
        // 串行跑六个就超过一秒了，用户点播放到出声明显发木。& 加 wait 后总耗时约等于一条。
        val cmds = RIVALS.filter { it != self }
            .joinToString(" ") { "am force-stop $it >/dev/null 2>&1 &" } + " wait"
        if (cmds.isBlank()) return true

        return try {
            val p = ProcessBuilder("su", "-c", cmds)
                .redirectErrorStream(true)
                .start()
            val done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (done) {
                Log.i(TAG, "清场完成 rc=${p.exitValue()}")
                true
            } else {
                Log.w(TAG, "清场超时 ${timeoutMs}ms，先继续播")
                false
            }
        } catch (t: Throwable) {
            Log.w(TAG, "清场失败：${t.message}")
            false
        }
    }
}
