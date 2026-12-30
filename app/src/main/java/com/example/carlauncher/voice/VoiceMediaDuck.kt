package com.example.carlauncher.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.data.SystemLiveWallpaper
import com.example.carlauncher.music.UsbPlayer
import com.example.carlauncher.util.RootShell
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 语音唤醒/会话期间把车机音乐压低，会话结束后恢复。
 *
 * 关键：不能动 com.syu.ms 的功放主音量，也不能去改被车机锁死的 STREAM_MUSIC：
 * - 主音量同时管着唤醒应答和回复播报，一压连语音自己也听不见；
 * - STREAM_MUSIC 一改就被 com.syu.ms 立刻锁回最大档，压不住。
 *
 * 用 Android 自带的 audio focus duck：桌面代语音向系统申请一个
 * `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` 焦点并一直持有到会话结束，
 * `PlaybackActivityMonitor` 会把**别的播放器**（QQ 音乐、酷狗等）的 AudioTrack
 * 自动压到 duck 音量（dumpsys audio 的 `ducked players piids`），语音端
 * Speaker 自己的播放器是焦点请求方/独立焦点，不受影响，保持原音量播报。
 * 桌面自家的 U 盘播放器同 uid 不在系统自动 duck 范围，另外调
 * [UsbPlayer.setVoiceDuck] 自己压；导航 NavGuard 的 duck 状态各用各的标记，
 * 互不覆盖。
 *
 * 一轮语音会话包含：唤醒预压低 → 唤醒应答 → 开麦识别 → AI 理解 → 回复播报。
 * 只有整轮真正结束（收音取消/静音结束/播报完成且不再续麦）才调用 [restore]；
 * 收音阶段的 STATE_END 只是收音结束，不代表整轮语音结束，由 VoiceLinkHub 判定。
 */
object VoiceMediaDuck {

    private const val TAG = "VoiceDuck"
    private const val MAX_FOCUS_RETRIES = 2
    private const val RETRY_DELAY_MS = 150L

    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var active = false
    @Volatile
    private var held = false
    @Volatile
    private var usbApplied = false
    /** 本轮会话是否由桌面暂时暂停了山野壁纸音乐（与壁纸音乐总开关独立） */
    @Volatile
    private var wallpaperPaused = false

    private var appCtx: Context? = null
    private var retryAttempts = 0
    private var focusRequest: AudioFocusRequest? = null

    // ---- 识别阶段“额外压低”的媒体专属实现 ----
    // 以前语音端挂全局 Equalizer(0,0)，会把语音/导航/提示音一起压掉。现在由桌面进程
    // 从音频服务里找出正在播放音乐的 AudioTrack session，只给这些 session 挂均衡器。
    private val extraLock = Any()
    private val extraExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "voice-extra-duck").apply { isDaemon = true }
    }
    @Volatile
    private var extraPercent = 0
    @Volatile
    private var extraGeneration = 0L
    private var extraBoundPercent = -1
    private val extraEffects = HashMap<Int, Equalizer>()
    /** 当前这一代额外压低是否已经真正落到音轨上；用来和系统 duck 对齐成一次降档 */
    private var extraAppliedGen = -1L
    private var pendingFocusReason: String? = null
    private var extraWaitFallback: Runnable? = null

    private fun clearExtraWait() {
        extraWaitFallback?.let { main.removeCallbacks(it) }
        extraWaitFallback = null
        pendingFocusReason = null
    }

    private fun isExtraPendingLocked(): Boolean = synchronized(extraLock) {
        extraPercent > 0 && extraAppliedGen != extraGeneration
    }

    /** 语音端识别开始/结束时通过广播调用；percent=0 表示立刻释放全部媒体效果器。 */
    fun setExtraDuck(ctx: Context, percent: Int, reason: String) {
        val app = ctx.applicationContext
        val p = percent.coerceIn(0, 80)
        val gen = synchronized(extraLock) {
            extraGeneration++
            extraPercent = p
            extraAppliedGen = if (p <= 0) extraGeneration else -1L
            extraGeneration
        }
        Log.i(TAG, "[$reason] 额外压低请求 ${p}%（媒体专属，不影响语音/导航）")
        extraExecutor.execute { applyExtraNow(app, gen, reason) }
        if (p > 0) {
            // 音乐刚切歌/刚起播时音频服务里的轨道可能还没进入 started；补查两次兜底
            extraExecutor.schedule({ applyExtraNow(app, gen, "$reason-补查") }, 550, TimeUnit.MILLISECONDS)
            extraExecutor.schedule({ applyExtraNow(app, gen, "$reason-补查2") }, 1500, TimeUnit.MILLISECONDS)
        }
    }

    private fun applyExtraNow(app: Context, gen: Long, reason: String) {
        val p: Int
        synchronized(extraLock) {
            if (gen != extraGeneration) return
            p = extraPercent
        }
        if (p <= 0) {
            releaseExtra("$reason")
            return
        }
        val dump = runCatching {
            RootShell.execFast("dumpsys audio; echo __AF__; dumpsys media.audio_flinger", 2400)
        }.getOrNull()
        if (dump.isNullOrBlank()) {
            Log.w(TAG, "[$reason] 读取音频轨道失败，跳过媒体专属压低")
            markExtraApplied(gen)
            return
        }
        val split = dump.indexOf("__AF__")
        val audioDump = if (split >= 0) dump.substring(0, split) else dump
        val flingerDump = if (split >= 0) dump.substring(split) else ""
        val pids = MediaDuckSessions.startedMusicPids(audioDump)
        // 桌面自家 U 盘播放器已走 UsbPlayer.setVoiceDuck，这里不再重复挂效果器
        val sessions = MediaDuckSessions.activeMusicSessions(flingerDump, pids, setOf(Process.myPid()))
        synchronized(extraLock) {
            if (gen != extraGeneration || extraPercent <= 0) return
            // 先释放已经不在播放的 session
            val it = extraEffects.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.key !in sessions) {
                    runCatching { e.value.enabled = false }
                    runCatching { e.value.release() }
                    Log.i(TAG, "[$reason] 释放媒体 session=${e.key}")
                    it.remove()
                }
            }
            for (session in sessions) {
                val existing = extraEffects[session]
                if (existing != null) {
                    if (extraBoundPercent != p) applyExtraLevel(existing, p)
                    continue
                }
                val eq = runCatching { Equalizer(0, session) }
                    .onFailure { Log.w(TAG, "[$reason] session=$session 挂 Equalizer 失败", it) }
                    .getOrNull() ?: continue
                val ok = runCatching {
                    eq.enabled = false
                    applyExtraLevel(eq, p)
                    eq.enabled = true
                    true
                }.onFailure { Log.w(TAG, "[$reason] session=$session 启用 Equalizer 失败", it) }
                    .getOrDefault(false)
                if (ok) {
                    extraEffects[session] = eq
                    Log.i(TAG, "[$reason] 媒体专属压低 session=$session 档位=$p%")
                } else {
                    runCatching { eq.release() }
                }
            }
            extraBoundPercent = p
            if (sessions.isEmpty()) {
                Log.i(TAG, "[$reason] 当前没有活跃音乐轨道（pids=$pids），仅保留系统 duck")
            }
        }
        markExtraApplied(gen)
    }

    /** 本代额外压低已经尽力落完（成功、无音轨或失败都算结束），通知等待中的系统 duck 一起生效 */
    private fun markExtraApplied(gen: Long) {
        val notify = synchronized(extraLock) {
            if (gen != extraGeneration || extraAppliedGen == gen) return@synchronized false
            extraAppliedGen = gen
            true
        }
        if (!notify) return
        main.post {
            synchronized(lock) {
                val current = synchronized(extraLock) { extraGeneration }
                if (active && !held && pendingFocusReason != null && gen == current) {
                    val app = appCtx
                    if (app != null) {
                        val reason = pendingFocusReason!!
                        clearExtraWait()
                        requestFocusLocked(app, "$reason（与额外压低对齐）")
                    }
                }
            }
        }
    }

    private fun applyExtraLevel(eq: Equalizer, percent: Int) {
        val range = eq.bandLevelRange
        val minLevel = range[0].toInt().coerceAtMost(-1)
        val level = (minLevel * (percent.coerceIn(0, 80) / 80f)).toInt().coerceIn(minLevel, 0)
        val bands = eq.numberOfBands.toInt()
        for (i in 0 until bands) eq.setBandLevel(i.toShort(), level.toShort())
        Log.i(TAG, "媒体 Equalizer 档位 $percent% -> 每频段 $level mB（最低 $minLevel mB，共 $bands 段）")
    }

    private fun releaseExtra(reason: String) {
        synchronized(extraLock) {
            extraGeneration++
            extraPercent = 0
            extraBoundPercent = -1
            if (extraEffects.isEmpty()) return
            val sessions = extraEffects.keys.toList()
            for ((_, eq) in extraEffects) {
                runCatching { eq.enabled = false }
                runCatching { eq.release() }
            }
            extraEffects.clear()
            Log.i(TAG, "[$reason] 关闭媒体专属额外压低（释放 sessions=$sessions）")
        }
    }

    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        Log.i(TAG, "音频焦点变化: $change")
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            // 语音端 Speaker 自己申请焦点播报时会顶掉桌面的 duck 请求（实测收到 -1）。
            // 播报期间由 Speaker 自己的 MAY_DUCK 焦点负责压音乐；这里把状态改回“未持有”，
            // 下一阶段（续麦 BEGIN / 新会话）再调用 duck() 时会重新申请，避免误以为还持有。
            synchronized(lock) {
                if (active) {
                    held = false
                    focusRequest = null
                    Log.i(TAG, "duck 焦点被语音播报抢占，标记为未持有，后续阶段会重新申请")
                }
            }
        }
        // 其余变化只记录，不在这里主动放开：整轮会话结束由 restore 统一收口。
    }

    private val retry = Runnable {
        synchronized(lock) {
            if (!active || held) return@Runnable
            val app = appCtx ?: return@Runnable
            requestFocusLocked(app, "焦点重试")
        }
    }

    /** 进程启动时调用：清理旧版音量压制遗留的偏好文件 */
    fun init(ctx: Context) {
        val app = ctx.applicationContext
        synchronized(lock) {
            main.removeCallbacks(retry)
            clearExtraWait()
            active = false
            held = false
            usbApplied = false
            wallpaperPaused = false
            retryAttempts = 0
            appCtx = null
            focusRequest = null
            runCatching {
                app.getSharedPreferences("voice_volume_duck", Context.MODE_PRIVATE).edit().clear().apply()
            }
        }
        releaseExtra("进程初始化")
    }

    /**
     * 唤醒命中或开始收音/进入处理/播报时调用；同一轮会话内幂等。
     * 立刻申请 duck 焦点，持续到整轮结束调用 [restore]。
     *
     * 注意：如果上一次焦点请求失败，但会话仍是 active，这里不能直接 return，
     * 必须允许再次尝试；否则唤醒预压低偶发失败后，后续 WAKE/BEGIN 都补不回来。
     */
    fun duck(ctx: Context, reason: String) {
        val app = ctx.applicationContext
        val shouldPauseWallpaper: Boolean
        synchronized(lock) {
            appCtx = app
            active = true
            if (!usbApplied) {
                usbApplied = true
                runCatching { UsbPlayer.setVoiceDuck(true) }
                Log.i(TAG, "[$reason] 已压低桌面 U 盘播放器（独立于系统焦点）")
            }
            // 壁纸音乐不走系统 duck：按语音 App 的联动开关直接通知壁纸临时暂停，
            // 整轮会话只暂停一次，结束后由 restore 统一恢复。
            shouldPauseWallpaper = !wallpaperPaused && Prefs.voiceWallpaperLink(app)
            if (shouldPauseWallpaper) wallpaperPaused = true
        }
        if (shouldPauseWallpaper) {
            val paused = runCatching { SystemLiveWallpaper.pauseOwnMusicForVoice(app) }
                .getOrDefault(false)
            Log.i(TAG, "[$reason] 壁纸音乐联动：暂停壁纸音乐 paused=$paused")
        }
        synchronized(lock) {
            if (held) return
            // 唤醒时语音端会先发额外压低档位，再发唤醒预压低。
            // 等 Equalizer 真正挂到音乐音轨后再申请系统 duck，两层衰减同一刻生效，
            // 避免先被系统压一点、半秒后再被额外压低猛降一截。
            if (isExtraPendingLocked()) {
                pendingFocusReason = reason
                if (extraWaitFallback == null) {
                    val fallback = Runnable {
                        synchronized(lock) {
                            if (!active || held || pendingFocusReason == null) return@Runnable
                            extraWaitFallback = null
                            pendingFocusReason = null
                            val app2 = appCtx ?: return@Runnable
                            Log.w(TAG, "等待额外压低应用超时，直接申请 duck 焦点")
                            requestFocusLocked(app2, "额外压低超时兜底")
                        }
                    }
                    extraWaitFallback = fallback
                    main.postDelayed(fallback, 900L)
                }
                Log.i(TAG, "[$reason] 等待额外压低落轨后与系统 duck 一起生效")
                return
            }
            requestFocusLocked(app, reason)
        }
    }

    private fun requestFocusLocked(app: Context, reason: String) {
        main.removeCallbacks(retry)
        clearExtraWait()
        val mgr = app.getSystemService(AudioManager::class.java)
        if (mgr == null) {
            Log.w(TAG, "[$reason] 没有 AudioManager，跳过系统焦点压低")
            return
        }
        // 失败/旧请求先归还，避免在焦点栈里堆多条重复请求。
        focusRequest?.let { old ->
            runCatching { mgr.abandonAudioFocusRequest(old) }
        }
        focusRequest = null
        val req = buildRequest()
        focusRequest = req
        val r = runCatching { mgr.requestAudioFocus(req) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            held = true
            retryAttempts = 0
            Log.i(TAG, "[$reason] 已申请 duck 焦点，系统压低其它音乐，语音音量不变")
        } else {
            focusRequest = null
            Log.w(TAG, "[$reason] 申请 duck 焦点失败 result=$r")
            if (retryAttempts < MAX_FOCUS_RETRIES) {
                retryAttempts++
                main.postDelayed(retry, RETRY_DELAY_MS)
            }
        }
    }

    /** 整轮语音会话结束时调用；幂等，可重复收到收尾请求。 */
    fun restore(ctx: Context, reason: String) {
        val app = ctx.applicationContext
        val resumeWallpaper: Boolean
        synchronized(lock) {
            main.removeCallbacks(retry)
            clearExtraWait()
            active = false
            retryAttempts = 0
            val hadUsb = usbApplied
            val hadFocus = focusRequest != null || held
            usbApplied = false
            held = false
            val req = focusRequest
            focusRequest = null
            resumeWallpaper = wallpaperPaused
            wallpaperPaused = false
            if (hadUsb) {
                runCatching { UsbPlayer.setVoiceDuck(false) }
            }
            if (req != null) {
                val mgr = app.getSystemService(AudioManager::class.java)
                if (mgr != null) {
                    runCatching { mgr.abandonAudioFocusRequest(req) }
                }
            }
            if (hadUsb || hadFocus) {
                Log.i(TAG, "[$reason] 放开 duck 焦点并恢复 U 盘播放器音量")
            }
        }
        if (resumeWallpaper) {
            val resumed = runCatching { SystemLiveWallpaper.resumeOwnMusicForVoice(app) }
                .getOrDefault(false)
            Log.i(TAG, "[$reason] 壁纸音乐联动：恢复壁纸音乐 resumed=$resumed")
        }
        // 语音识别阶段的媒体专属额外压低也必须随整轮结束收掉
        setExtraDuck(ctx.applicationContext, 0, reason)
    }

    /** 当前是否处于语音会话压低状态（仅日志/诊断用） */
    fun isActive(): Boolean = active

    private fun buildRequest(): AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener(listener, main)
            .build()
}