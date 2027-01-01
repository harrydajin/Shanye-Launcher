package com.example.carlauncher.voice

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.carlauncher.util.AppForeground
import com.example.carlauncher.util.RootShell
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 桌面 ↔ 语音 APK（com.shanoye.voice）的广播协议，和语音端 VoiceBridge 对齐。
 *
 * 语音 APK 只收音 + Vosk 转文字，不做理解和执行：
 *  - [ACTION_TEXT]：回传原始识别文字，extra [EXTRA_TEXT]，桌面拿到后跑
 *    Nlu 分词 + VoiceIntent 关键词路由执行。
 *  - [ACTION_STATE]：收音起止，extra [EXTRA_STATE] = [STATE_BEGIN]/[STATE_END]，
 *    桌面据此暂停正在播的音乐、结束后恢复，避免音乐灌进麦克风。
 *
 * 桌面 → 语音：[ACTION_LISTEN] 显式拉起 ListenService 听一句。
 */
object VoiceBridge {

    const val TAG = "VoiceBridge"

    /** 语音 APK 包名 */
    const val VOICE_PKG = "com.shanoye.voice"

    private const val REQ_WAKE_LISTEN = 3001
    private const val REQ_LISTEN = 3002

    /** 语音服务拉起串行执行，避免主线程被 root 探测/命令阻塞 */
    private val voiceStartExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "voice-start").apply { isDaemon = true }
    }

    /** 桌面 → 语音：唤起监听一句 */
    const val ACTION_LISTEN = "com.shanoye.voice.LISTEN"

    /** 语音 → 桌面：回传原始识别文字 */
    const val ACTION_TEXT = "com.shanoye.voice.TEXT"

    /** extra：识别出的原始文字 */
    const val EXTRA_TEXT = "text"

    /** 语音 → 桌面：收音起止状态 */
    const val ACTION_STATE = "com.shanoye.voice.STATE"

    /** extra：收音状态，值见 [STATE_BEGIN] / [STATE_END] */
    const val EXTRA_STATE = "state"

    /** extra：本次收音属于连续对话（语音端会接着续麦，浮层先别收） */
    const val EXTRA_SESSION = "session"

    const val STATE_BEGIN = "begin"
    const val STATE_END = "end"

    /** 语音 → 桌面：唤醒词命中（你好小野），桌面弹出麦克风浮层并开始收音 */
    const val ACTION_WAKE = "com.shanoye.voice.WAKE"

    /** 语音 → 桌面：唤醒刚命中，先暂停正在播的媒体（不带 UI 动作） */
    const val ACTION_WAKE_PRE = "com.shanoye.voice.WAKE_PRE"

    /** 桌面 → 语音：亮屏启动常驻唤醒监听；灭屏停止 */
    const val ACTION_SCREEN_ON = "com.shanoye.voice.SCREEN_ON"
    const val ACTION_SCREEN_OFF = "com.shanoye.voice.SCREEN_OFF"

    /** 桌面 → 语音：中止当前这一轮收音（用户点了浮层外面） */
    const val ACTION_STOP = "com.shanoye.voice.STOP"

    /** 语音 → 桌面：实时收音电平，extra [EXTRA_LEVEL] = 0f..1f */
    const val ACTION_LEVEL = "com.shanoye.voice.LEVEL"
    const val EXTRA_LEVEL = "level"

    /** 语音 → 桌面：流式识别的中间结果，extra [EXTRA_TEXT]，只用于气泡显示 */
    const val ACTION_PARTIAL = "com.shanoye.voice.PARTIAL"

    /** 语音 → 桌面：本轮实际使用的语音识别服务变化，extra [EXTRA_ASR_SERVICE] */
    const val ACTION_ASR_SERVICE = "com.shanoye.voice.ASR_SERVICE"

    /** extra：语音识别服务标识，值见 [ASR_CLOUD_XFYUN] / [ASR_LOCAL_SHERPA] / [ASR_LOCAL_VOSK] */
    const val EXTRA_ASR_SERVICE = "asr_service"

    /** 云端识别：CarCloud /asr 转发讯飞听写 */
    const val ASR_CLOUD_XFYUN = "cloud_xfyun"

    /** 本地识别：sherpa-onnx 流式 Zipformer（优先） */
    const val ASR_LOCAL_SHERPA = "local_sherpa"

    /** 本地识别：Vosk 离线识别（未安装 Sherpa 模型或加载失败时的兜底） */
    const val ASR_LOCAL_VOSK = "local_vosk"

    fun asrServiceLabel(service: String): String = when (service) {
        ASR_CLOUD_XFYUN -> "讯飞云端"
        ASR_LOCAL_SHERPA -> "Sherpa 本地"
        ASR_LOCAL_VOSK -> "Vosk 本地"
        else -> ""
    }

    /** 唤醒词原文，桌面提示与状态显示共用 */
    const val WAKE_WORD = "你好小野"

    /** 拉起唤醒监听时把当前唤醒词带过去，语音端据此重写 keyword.txt */
    const val EXTRA_WAKE_WORD = "wake_word"

    /** 桌面 → 语音：让语音端说一句话，extra [EXTRA_PHRASE] 是预录音频的 key */
    const val ACTION_SPEAK = "com.shanoye.voice.SPEAK"

    /** 1.0.62 起随语音包提供选点提示。旧插件仍能播完整的动态句。 */
    @Suppress("DEPRECATION")
    fun supportsNavClips(ctx: Context): Boolean = runCatching {
        ctx.packageManager.getPackageInfo(VOICE_PKG, 0).versionCode >= 63
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    fun supportsAnswerTail(ctx: Context): Boolean = runCatching {
        ctx.packageManager.getPackageInfo(VOICE_PKG, 0).versionCode >= 67
    }.getOrDefault(false)

    fun sendNavTail(ctx: Context, speechId: Long, audio: ByteArray?) {
        val i = Intent("com.shanoye.voice.NAV_TAIL").setPackage(VOICE_PKG)
            .putExtra(EXTRA_SPEECH_ID, speechId)
        if (audio != null && audio.isNotEmpty()) i.putExtra(EXTRA_AUDIO, audio)
        runCatching { ctx.sendBroadcast(i) }
            .onFailure { Log.w(TAG, "地点补充播报投递失败 sid=$speechId", it) }
    }
    const val EXTRA_PHRASE = "phrase"

    /** extra：动态 TTS 合成好的 MP3 字节；存在时优先播放它，失败回退 [EXTRA_PHRASE] */
    const val EXTRA_AUDIO = "audio"

    /** 语音 → 桌面：本轮回复播报实际开始出声，携带 [EXTRA_SPEECH_ID] */
    const val ACTION_SPEAK_STARTED = "com.shanoye.voice.SPEAK_STARTED"

    /** 语音 → 桌面：本轮回复播报真正结束（或失败/超时兜底），携带 [EXTRA_SPEECH_ID] */
    const val ACTION_SPEAK_DONE = "com.shanoye.voice.SPEAK_DONE"

    /** extra：本轮播报结束后直接结束对话，不再自动续麦（如“没事儿了”“算了”） */
    const val EXTRA_END_SESSION = "end_session"

    /** extra：一轮播报的递增编号，用来丢弃上一轮迟到的完成回调 */
    const val EXTRA_SPEECH_ID = "speech_id"

    /** 语音 → 桌面：识别阶段额外压低媒体（只针对正在播放音乐的 AudioTrack session） */
    const val ACTION_EXTRA_DUCK = "com.shanoye.voice.EXTRA_DUCK"
    const val EXTRA_DUCK_PERCENT = "percent"

    /** 语音 → 桌面：语音会话与壁纸音乐联动开关变化 */
    const val ACTION_WALLPAPER_LINK = "com.shanoye.voice.WALLPAPER_LINK"
    const val EXTRA_ENABLED = "enabled"

    /** 桌面 → 语音：进程启动时查询一次当前联动开关 */
    const val ACTION_QUERY_WALLPAPER_LINK = "com.shanoye.voice.QUERY_WALLPAPER_LINK"

    /** 桌面进程启动时向语音 App 询问当前联动开关，结果由 ACTION_WALLPAPER_LINK 回传 */
    fun queryVoiceWallpaperLink(ctx: Context) {
        runCatching {
            ctx.sendBroadcast(Intent(ACTION_QUERY_WALLPAPER_LINK).setPackage(VOICE_PKG))
        }.onFailure { Log.w(TAG, "查询壁纸音乐联动开关失败", it) }
    }

    /**
     * 说一句预录短句。语音端从 assets 里取预录片段播出来。
     * key 不存在时语音端自己跳过，不会报错。
     *
     * @return 是否成功把播报请求投递给语音服务
     */
    fun speak(
        ctx: Context,
        phrase: String,
        speechId: Long = 0L,
        endSession: Boolean = false
    ): Boolean {
        if (phrase.isBlank()) return false
        val intent = Intent(ACTION_SPEAK).setPackage(VOICE_PKG)
            .putExtra(EXTRA_PHRASE, phrase)
            .putExtra(EXTRA_SPEECH_ID, speechId)
            .putExtra("nav_pick", com.example.carlauncher.nav.NavPick.visible)
        if (endSession) intent.putExtra(EXTRA_END_SESSION, true)
        return runCatching {
            ctx.startService(intent) != null
        }.onFailure { Log.w(TAG, "播报失败: $phrase", it) }.getOrDefault(false)
    }

    /**
     * 播放 relay 合成好的动态回复 MP3。音频直接通过 Intent 传给语音端（短回复只有几十 KB，
     * 远低于 Binder 事务上限）；语音端失败时回退 [fallbackKey] 对应的预录通用提示音。
     */
    fun speakAudio(
        ctx: Context,
        audio: ByteArray,
        fallbackKey: String? = null,
        speechId: Long = 0L,
        endSession: Boolean = false,
        hasTail: Boolean = false
    ): Boolean {
        if (audio.isEmpty()) return false
        val intent = Intent(ACTION_SPEAK).setPackage(VOICE_PKG)
            .putExtra(EXTRA_AUDIO, audio)
            .putExtra("answer_tail", hasTail)
            .putExtra(EXTRA_SPEECH_ID, speechId)
            .putExtra("nav_pick", com.example.carlauncher.nav.NavPick.visible)
        if (!fallbackKey.isNullOrBlank()) intent.putExtra(EXTRA_PHRASE, fallbackKey)
        if (endSession) intent.putExtra(EXTRA_END_SESSION, true)
        return runCatching {
            ctx.startService(intent) != null
        }.onFailure { Log.w(TAG, "动态播报发送失败 bytes=${audio.size}", it) }.getOrDefault(false)
    }

    /** 中止当前语音会话里的播报（连同 ListenService/WakeService 的收音一起取消） */
    fun stopSpeaking(ctx: Context): Boolean = stopListening(ctx)

    /**
     * 启动语音 APK 的麦克风前台服务（唤醒监听 / 单次收音）。
     *
     * 桌面 Activity 不可见时一律跳过：Android 12+ 有官方的后台启动限制，本机 Android 10
     * 车机 ROM 还会拦截跨应用拉起，把请求留在 app=null 的 ServiceRecord 里——之后不管
     * 是从语音助手手动开启还是保活重试，系统都只复用这条记录而不会真正启动语音进程。
     *
     * 因此拿到 root 后优先用 `am start-foreground-service` 以 shell 身份拉起（车机上实测
     * 可以覆盖卡住的 app=null 记录）；还没确认 root 时先走应用身份，延迟再用 root 检查补拉。
     * 桌面可见时 API 34+ 的官方路径仍保留 PendingIntent，其他版本走 startForegroundService。
     */
    private fun startVoiceForegroundService(ctx: Context, intent: Intent, requestCode: Int): Boolean {
        val app = ctx.applicationContext
        if (!VoiceStartPolicy.canStartMicrophoneFgs(Build.VERSION.SDK_INT, AppForeground.isVisible)) {
            Log.i(TAG, "桌面不在前台，暂缓启动语音前台服务: ${intent.action}")
            return false
        }
        if (RootShell.isKnownRooted()) {
            voiceStartExecutor.execute { startViaRootOrFallback(app, intent, requestCode) }
            return true
        }
        startVoiceForegroundDirect(app, intent, requestCode)
        // 应用身份发起后，正常设备此时已拉起；若被车机 ROM 拦住，root 兜底补拉
        voiceStartExecutor.schedule({
            if (!RootShell.isRooted(app)) return@schedule
            if (isVoiceForegroundViaRoot()) return@schedule
            startViaRootOrFallback(app, intent, requestCode)
        }, 800, TimeUnit.MILLISECONDS)
        return true
    }

    private fun startVoiceForegroundDirect(app: Context, intent: Intent, requestCode: Int) {
        if (VoiceStartPolicy.shouldUsePendingIntent(Build.VERSION.SDK_INT)) {
            val pi = PendingIntent.getForegroundService(
                app,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            pi.send()
        } else {
            app.startForegroundService(intent)
        }
    }

    /** root 通道拉起语音服务；命令失败时退回应用身份，保证普通设备不受影响 */
    private fun startViaRootOrFallback(app: Context, intent: Intent, requestCode: Int) {
        val cmd = buildRootStartCommand(intent)
        val out = runCatching { RootShell.execFast(cmd, 2500) }.getOrNull()
            ?: runCatching { RootShell.exec(cmd, 8) }.getOrNull()
        val failed = out.isNullOrBlank() ||
            out.contains("Error", ignoreCase = true) ||
            out.contains("not found", ignoreCase = true)
        if (!failed) {
            Log.i(TAG, "root 拉起语音服务: ${intent.action}")
            return
        }
        Log.w(TAG, "root 拉起语音服务失败，回退应用身份: ${out?.trim()?.take(160)}")
        runCatching { startVoiceForegroundDirect(app, intent, requestCode) }
            .onFailure { Log.w(TAG, "回退拉起语音服务失败", it) }
    }

    private fun isVoiceForegroundViaRoot(): Boolean = runCatching {
        RootShell.execFast(
            "dumpsys activity services $VOICE_PKG | grep -m1 'isForeground=true'",
            1800
        )?.isNotBlank() == true
    }.getOrDefault(false)

    private fun buildRootStartCommand(intent: Intent): String {
        val sb = StringBuilder("/system/bin/am start-foreground-service -a ")
            .append(intent.action)
            .append(" -p ")
            .append(VOICE_PKG)
        val word = intent.getStringExtra(EXTRA_WAKE_WORD)
        if (!word.isNullOrBlank()) {
            val safe = word.trim().take(64).replace('\n', ' ')
            sb.append(" --es ").append(EXTRA_WAKE_WORD).append(' ').append(shellQuote(safe))
        }
        return sb.toString()
    }

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /** 亮屏：通知语音 APK 开始常驻唤醒监听。关掉桌面“开机自动启动”或没装时静默跳过 */
    fun startWakeListen(ctx: Context): Boolean = runCatching {
        if (!com.example.carlauncher.data.Prefs.voiceAutoStart(ctx)) {
            Log.i(TAG, "语音开机自动启动已关闭，跳过唤醒监听")
            return@runCatching false
        }
        val prefs = com.example.carlauncher.data.Prefs
        // 新版本唤醒词由语音 App 自己持有；桌面只在升级后首次拉起时迁移一次旧配置，
        // 之后不再下发，避免覆盖用户在语音 App 里改过的新词。
        val migrate = !prefs.wakeWordMigrated(ctx)
        val intent = Intent(ACTION_SCREEN_ON).setClassName(VOICE_PKG, "$VOICE_PKG.WakeService")
        if (migrate) {
            intent.putExtra(EXTRA_WAKE_WORD, prefs.wakeWord(ctx))
        }
        val started = startVoiceForegroundService(
            ctx,
            intent,
            REQ_WAKE_LISTEN
        )
        if (started) {
            if (migrate) prefs.setWakeWordMigrated(ctx)
            // 语音卡片每 30 秒保活都会刷新时间戳，不能靠“数据新鲜”推断进程已活着；
            // 每次桌面进程首次拉起成功后挂一条待确认气泡，等语音真正上报待命再弹出。
            com.example.carlauncher.plugin.CardPlugins.expectStartAnnouncement(
                VOICE_PKG,
                skipFreshCheck = true
            )
        }
        started
    }.onFailure { Log.w(TAG, "拉起唤醒监听失败", it) }.getOrDefault(false)

    /** 回到桌面时补启唤醒监听：后台期间暂缓的启动在这里接上，已运行时幂等 */
    fun resumeWakeIfNeeded(ctx: Context) {
        if (!isInstalled(ctx)) return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager ?: return
        if (pm.isInteractive) startWakeListen(ctx)
    }

    /** 灭屏：通知语音 APK 停止常驻唤醒监听，释放麦克风 */
    fun stopWakeListen(ctx: Context): Boolean = runCatching {
        ctx.startService(Intent(ACTION_SCREEN_OFF).setPackage(VOICE_PKG))
        true
    }.onFailure { Log.w(TAG, "停止唤醒监听失败", it) }.getOrDefault(false)

    /** 普通服务请求可能只留下 app=null。每次开机补启前重新检查用户选择和权限。 */
    fun tryBootEntry(ctx: Context, start: (String, String) -> Unit) {
        val elapsed = android.os.SystemClock.elapsedRealtime()
        if (Build.VERSION.SDK_INT !in 26..29 || elapsed > 120_000L) return
        val pm = ctx.packageManager
        val activity = "$VOICE_PKG.WakeBootActivity"
        runCatching {
            if (!VoiceStartPolicy.allowBootEntry(Build.VERSION.SDK_INT, elapsed,
                    com.example.carlauncher.data.Prefs.voiceAutoStart(ctx),
                    com.example.carlauncher.util.DeviceProfile.isDefaultHome(ctx),
                    ctx.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true,
                    pm.checkPermission(android.Manifest.permission.RECORD_AUDIO, VOICE_PKG) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED)) return
            if (pm.checkSignatures(ctx.packageName, VOICE_PKG) !=
                android.content.pm.PackageManager.SIGNATURE_MATCH) return
            val entry = pm.getActivityInfo(android.content.ComponentName(VOICE_PKG, activity), 0)
            if (entry.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_STOPPED != 0) return
            start(VOICE_PKG, activity)
            Log.i(TAG, "已请求语音开机入口")
        }.onFailure { Log.i(TAG, "语音开机入口不可用 ${it.javaClass.simpleName}") }
    }

    /** 语音 APK 是否已安装 */
    fun isInstalled(ctx: Context): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(VOICE_PKG, 0) }.isSuccess

    /** 拉起语音服务听一句。没装/起不来/后台受限时静默失败，调用方自行提示 */
    fun startListening(ctx: Context): Boolean = runCatching {
        startVoiceForegroundService(
            ctx,
            Intent(ACTION_LISTEN).setPackage(VOICE_PKG),
            REQ_LISTEN
        )
    }.onFailure { Log.w(TAG, "拉起语音服务失败", it) }.getOrDefault(false)

    /**
     * 中止当前收音：语音端会立刻停掉录音循环，且不回传任何文字。
     *
     * 用显式广播而不是 startService —— 服务本来就是活着的（正在录音），
     * 广播一定投递得到；启动服务在这台车机上会被后台限制静默吞掉。
     */
    fun stopListening(ctx: Context): Boolean = runCatching {
        ctx.sendBroadcast(Intent(ACTION_STOP).setPackage(VOICE_PKG))
        Log.i(TAG, "发送取消收音广播")
        true
    }.onFailure { Log.w(TAG, "取消收音失败", it) }.getOrDefault(false)
}
