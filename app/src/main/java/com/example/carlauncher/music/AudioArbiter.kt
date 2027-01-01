package com.example.carlauncher.music

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import com.example.carlauncher.service.NavNotificationListener

/**
 * 独占播放仲裁：任何时刻只让一路音源出声。
 *
 * 车机上装了 QQ 音乐车机版、网易云、酷狗、还有桌面自己的 U 盘播放器。
 * 这些应用不一定都老老实实抢音频焦点 —— 有的收到 LOSS 只 duck 不暂停，
 * 有的干脆不理，于是会出现两首歌叠在一起。系统层面没有"只允许一个播放器"
 * 的开关，只能在桌面这边当裁判。
 *
 * 判定依据是 MediaSession 的播放状态：谁最后进入 STATE_PLAYING，谁拿到独占权，
 * 其余正在播的一律 pause。权限来自 NavNotificationListener 的通知监听授权
 * （getActiveSessions 需要它，没有 MEDIA_CONTENT_CONTROL 也能读）。
 *
 * 三段兜底：
 *   1. transportControls.pause()  正常应用都吃这一套
 *   2. 700ms 后复查，还在播就补发一次 KEYCODE_MEDIA_PAUSE
 *   3. 桌面自己的 U 盘播放器不绕 MediaSession，直接调 pauseForOther()
 */
object AudioArbiter {

    private const val TAG = "AudioArbiter"

    private val handoffs = PlaybackActions()

    /** 复查延迟与次数 */
    private const val RETRY_DELAY = 700L
    private const val RETRY_MAX = 2

    private val main = Handler(Looper.getMainLooper())
    private val controllers = HashMap<String, MediaController>()
    /** 已注册的回调要留住，重建列表时先摘掉，否则一个状态变化会回调好几次 */
    private val registered = ArrayList<Pair<MediaController, MediaController.Callback>>()
    private val retryCount = HashMap<String, Int>()

    @Volatile private var appCtx: Context? = null
    @Volatile private var holder: String? = null
    @Volatile private var started = false

    /** 幂等；重复调只是刷新一下 context */
    fun start(c: Context) {
        appCtx = c.applicationContext
        if (started) return
        val ctx = c.applicationContext
        val m = runCatching {
            ctx.getSystemService(MediaSessionManager::class.java)
        }.getOrNull()
        if (m == null) {
            Log.w(TAG, "拿不到 MediaSessionManager")
            return
        }
        val cn = ComponentName(ctx, NavNotificationListener::class.java)
        runCatching {
            m.addOnActiveSessionsChangedListener({ list -> onSessions(list) }, cn, main)
            started = true
            Log.i(TAG, "仲裁已启动")
        }.onFailure {
            Log.w(TAG, "注册会话监听失败（通知监听可能没授权）: $it")
            return
        }
        onSessions(runCatching { m.getActiveSessions(cn) }.getOrNull())
    }

    /** 桌面要点开某个音乐 App 时先叫一声，把别的提前压掉，少等一个来回 */
    fun handOverTo(pkg: String) {
        if (!MusicSessions.eligible(pkg)) return
        if (Looper.myLooper() != main.looper) {
            main.post { handOverTo(pkg) }
            return
        }
        com.example.carlauncher.data.MediaRepo.noteSourceSwitch(pkg)
        pauseOthers(pkg)
    }

    fun release() {
        handoffs.begin()
        retryCount.clear()
        controllers.clear()
        registered.forEach { (c, fn) -> runCatching { c.unregisterCallback(fn) } }
        registered.clear()
        holder = null
    }

    private fun onSessions(list: List<MediaController>?) {
        val arr = list ?: emptyList()
        // 先摘掉上一轮的监听，否则同一个 session 会被挂多个回调，
        // 一次状态变化触发好几遍抢占
        registered.forEach { (c, fn) -> runCatching { c.unregisterCallback(fn) } }
        registered.clear()
        controllers.clear()
        retryCount.clear()
        arr.forEach { c ->
            val pkg = runCatching { c.packageName }.getOrNull() ?: return@forEach
            if (!MusicSessions.eligible(pkg)) return@forEach
            controllers[pkg] = c
            val fn = watcher(c)
            runCatching {
                c.registerCallback(fn, main)
                registered.add(c to fn)
            }.onFailure { Log.w(TAG, "$pkg 注册回调失败 $it") }
        }

        // 上次的独占者可能还保留一条暂停会话。只有正在播放时才继续给它优先权。
        val playing = arr.filter { c ->
            MusicSessions.eligible(c.packageName) &&
                runCatching { c.playbackState?.state }.getOrNull() == PlaybackState.STATE_PLAYING
        }
        val keep = playing.firstOrNull { it.packageName == holder } ?: playing.firstOrNull()
        holder = keep?.packageName
        if (keep != null) pauseOthers(keep.packageName) else handoffs.begin()
    }

    private fun watcher(c: MediaController) = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val pkg = runCatching { c.packageName }.getOrNull() ?: return
            when (state?.state) {
                PlaybackState.STATE_PLAYING -> claim(pkg)
                PlaybackState.STATE_PAUSED,
                PlaybackState.STATE_STOPPED,
                PlaybackState.STATE_NONE,
                PlaybackState.STATE_ERROR -> if (pkg == holder) holder = null
            }
        }
    }

    /**
     * 某个包开始播了：把独占权交给它，其余一律压掉。
     *
     * 这里不做"被压过的包又弹起来就再压"的防抖 —— 试过，副作用是用户
     * 从 A 切回 B 时，B 刚出声就被判成反弹压掉，三路全静音。
     * 现在按"最后动的人赢"处理：谁进入 PLAYING，谁就是独占者。
     * 真出现两个应用互相自动恢复的死循环，日志里会连续刷"独占交给"，
     * 那时再单独针对那个包做处理。
     */
    private fun claim(pkg: String) {
        if (!MusicSessions.eligible(pkg)) return
        if (pkg == holder) return

        retryCount.remove(pkg)
        holder = pkg
        Log.i(TAG, "独占交给 $pkg，暂停其它音源")
        pauseOthers(pkg)
    }

    private fun pauseOthers(keep: String) {
        handoffs.begin()
        val own = appCtx?.packageName
        controllers.forEach { (pkg, c) ->
            if (pkg == keep || pkg == own) return@forEach
            if (runCatching { c.playbackState?.state }.getOrNull() == PlaybackState.STATE_PLAYING) {
                pausePkg(pkg)
            }
        }
        // U 盘播放器是桌面自己起的，不绕 MediaSession
        if (keep != own) {
            if (runCatching { UsbPlayer.pauseForOther() }.getOrDefault(false)) {
                Log.i(TAG, "U 盘音乐已暂停")
            }
        }
    }

    private fun pausePkg(pkg: String) {
        val own = appCtx?.packageName
        if (pkg == own) {
            runCatching { UsbPlayer.pauseForOther() }
            return
        }
        val c = controllers[pkg] ?: return

        runCatching { c.transportControls.pause() }
            .onFailure { Log.w(TAG, "$pkg pause 异常 $it") }

        val n = retryCount[pkg] ?: 0
        if (n >= RETRY_MAX) return
        retryCount[pkg] = n + 1
        val generation = handoffs.current()
        val action = com.example.carlauncher.data.MediaRepo.playbackAction()
        main.postDelayed({
            // 快速 A→B→A，旧任务绝不能再暂停 A，已换掉的控制器也不再操作。
            if (!handoffs.valid(generation) || controllers[pkg] !== c ||
                action != com.example.carlauncher.data.MediaRepo.playbackAction()) return@postDelayed
            val still = runCatching { c.playbackState?.state }.getOrNull()
            if (still == PlaybackState.STATE_PLAYING) {
                Log.w(TAG, "$pkg 没理 pause，补发媒体键")
                runCatching {
                    c.dispatchMediaButtonEvent(
                        KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE)
                    )
                    c.dispatchMediaButtonEvent(
                        KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE)
                    )
                }
            } else {
                retryCount.remove(pkg)
            }
        }, RETRY_DELAY)
    }

    /** 给界面用：现在谁在独占 */
    fun currentHolder(): String? = holder
}
