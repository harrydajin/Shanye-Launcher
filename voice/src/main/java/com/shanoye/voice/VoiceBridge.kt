package com.shanoye.voice

import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 语音 APK ↔ 桌面的唯一广播通道。
 *
 * 语音 APK 只做收音 + Vosk 转文字，不做任何理解和动作。识别出的原始文字
 * （如「导航到晋城」）通过 [ACTION_TEXT] 显式发回桌面包名，由桌面自己做
 * 分词、关键词路由和执行。
 *
 * 收音期间要避免音乐声灌进麦克风：语音 APK 在开始收音时发 [ACTION_STATE] = BEGIN，
 * 桌面暂停正在播的音乐；收音结束、文字回传后发 [ACTION_STATE] = END，桌面恢复。
 *
 * 桌面 → 语音：[ACTION_LISTEN] 拉起 ListenService 听一句。
 * 语音 → 桌面：[ACTION_TEXT] 回传原始识别文字，extra [EXTRA_TEXT]；
 *           [ACTION_STATE] 回传收音起止，extra [EXTRA_STATE]。
 */
object VoiceBridge {

    const val TAG = "VoiceBridge"

    /** 桌面包名，回传广播显式投递用 */
    const val LAUNCHER_PKG = "com.example.carlauncher"

    /** 同签名生态 IPC 权限：桌面动态接收器只接受持有该权限的应用发来的广播 */
    const val PERM_IPC = "com.example.carlauncher.permission.ECOSYSTEM_IPC"

    /** 桌面 → 语音：唤起监听一句 */
    const val ACTION_LISTEN = "com.shanoye.voice.LISTEN"

    /** 语音 → 桌面：回传原始识别文字 */
    const val ACTION_TEXT = "com.shanoye.voice.TEXT"

    /** extra：识别出的原始文字 */
    const val EXTRA_TEXT = "text"

    /** 语音 → 桌面：收音起止状态，收音期间桌面暂停音乐、结束后恢复 */
    const val ACTION_STATE = "com.shanoye.voice.STATE"

    /** extra：收音状态，值见 [STATE_BEGIN] / [STATE_END] */
    const val EXTRA_STATE = "state"

    /**
     * extra：本次收音是不是连续对话中的一轮。
     *
     * 会话里浮层不该按"说完一句就收"的节奏自动消失，靠这个标记告诉桌面
     * 收音还会接着来，先别把浮层收掉。
     */
    const val EXTRA_SESSION = "session"

    /** 开始收音：桌面暂停正在播的音乐 */
    const val STATE_BEGIN = "begin"

    /** 收音结束：桌面恢复之前暂停的音乐 */
    const val STATE_END = "end"

    /** 语音 → 桌面：唤醒词命中（你好小野），桌面弹出麦克风浮层并开始收音 */
    const val ACTION_WAKE = "com.shanoye.voice.WAKE"

    /** 语音 → 桌面：唤醒刚命中，先暂停正在播的媒体（不带 UI 动作，面板另行对齐展开） */
    const val ACTION_WAKE_PRE = "com.shanoye.voice.WAKE_PRE"

    /** 桌面 → 语音：亮屏开始常驻唤醒监听；灭屏停止 */
    const val ACTION_SCREEN_ON = "com.shanoye.voice.SCREEN_ON"
    const val ACTION_SCREEN_OFF = "com.shanoye.voice.SCREEN_OFF"

    /**
     * 桌面 → 语音：正在放哪首歌、放到哪了。
     *
     * AEC 的参考信号不能靠麦克风猜，得用播放端自己的 PCM。桌面把曲目报过来，
     * 语音侧解码成 16k 单声道按位置切片当参考（不需要任何系统权限）。
     */
    const val ACTION_AEC_REF = "com.shanoye.voice.AEC_REF"

    /** extra：歌曲文件路径 */
    const val EXTRA_REF_PATH = "path"

    /** extra：当前播放位置（毫秒） */
    const val EXTRA_REF_POS = "pos"

    /** extra：是否正在播放 */
    const val EXTRA_REF_PLAYING = "playing"

    /** 桌面 → 语音：中止当前这一轮收音（用户点了浮层外面） */
    const val ACTION_STOP = "com.shanoye.voice.STOP"

    /**
     * 语音 → 桌面：实时收音电平，extra [EXTRA_LEVEL] = 0f..1f。
     *
     * 浮层声纹要跟着真实音量走：静音时轻微起伏，说话时幅度拉开。
     * 约 80ms 一发，只在收音期间发。
     */
    const val ACTION_LEVEL = "com.shanoye.voice.LEVEL"
    const val EXTRA_LEVEL = "level"

    /** 语音 → 桌面：边说边出的中间识别结果，extra [EXTRA_TEXT]，只在收音中发 */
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

    /** 给界面和日志用的识别服务名 */
    fun asrServiceLabel(service: String): String = when (service) {
        ASR_CLOUD_XFYUN -> "讯飞云端"
        ASR_LOCAL_SHERPA -> "Sherpa 本地"
        ASR_LOCAL_VOSK -> "Vosk 本地"
        else -> ""
    }

    /** 唤醒词原文，KWS 词表与桌面提示共用（可被桌面下发的自定义词覆盖） */
    const val WAKE_WORD = "你好小野"

    /** extra：桌面下发当前唤醒词（旧版本兼容，新版本以语音 App 本地配置为准） */
    const val EXTRA_WAKE_WORD = "wake_word"

    /** 语音 → 桌面：语音会话与壁纸音乐联动开关变化，extra [EXTRA_ENABLED] */
    const val ACTION_WALLPAPER_LINK = "com.shanoye.voice.WALLPAPER_LINK"
    const val EXTRA_ENABLED = "enabled"

    /** 桌面 → 语音：进程启动时查询一次当前联动开关 */
    const val ACTION_QUERY_WALLPAPER_LINK = "com.shanoye.voice.QUERY_WALLPAPER_LINK"

    /** AEC 方案：开源 SpeexDSP（默认） / 云知声（可选，libaec.so 由本地自行提供） */
    const val AEC_SPEEX = "speex"
    const val AEC_UNISOUND = "unisound"

    private const val PREFS = "voice_prefs"
    internal const val EXTRA_INTERRUPT = "com.shanoye.voice.interrupt_id"
    internal fun directInterrupt(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("direct_interrupt", true)

    internal fun setDirectInterrupt(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("direct_interrupt", enabled).apply()
    }

    private const val KEY_AEC = "aec_engine"
    private const val KEY_DUCK_PERCENT = "duck_extra_percent"
    private const val KEY_WAKE_WORD = "wake_word"
    private const val KEY_SHERPA_FALLBACK = "sherpa_wake_fallback"
    private const val KEY_WALLPAPER_LINK = "wallpaper_link"

    /**
     * 语音识别（开麦收音）期间在系统 duck 基础上“再压低”的比例，滑条 5..80。
     *
     * 系统 audio focus duck 把其它播放器压到约 20%；这里表示在此基础上再压低多少，
     * 例如 80% 表示再压掉 80%（音乐约剩原来的 4%，几乎听不到）。只作用在开麦识别
     * 时段，唤醒应答、回复播报和会话结束后的音乐恢复都不受影响。
     */
    const val DUCK_MIN_PERCENT = 5
    const val DUCK_MAX_PERCENT = 80
    const val DUCK_DEFAULT_PERCENT = 60

    fun normalizeDuckPercent(value: Int): Int =
        value.coerceIn(DUCK_MIN_PERCENT, DUCK_MAX_PERCENT)

    fun duckPercent(ctx: Context): Int = normalizeDuckPercent(
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_DUCK_PERCENT, DUCK_DEFAULT_PERCENT)
    )

    fun setDuckPercent(ctx: Context, value: Int): Int {
        val p = normalizeDuckPercent(value)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_DUCK_PERCENT, p).apply()
        return p
    }

    /** 额外压低比例换算成相对当前音量的增益（dB），仅用于日志与提示 */
    fun extraDuckDb(percent: Int): Float {
        val p = normalizeDuckPercent(percent)
        val gain = (1f - p / 100f).coerceAtLeast(0.01f)
        return (20.0 * kotlin.math.log10(gain.toDouble())).toFloat()
    }

    /** 只认两个已知值；当前构建未配置 libaec.so 时一律回落到 Speex */
    fun normalizeEngine(value: String?): String =
        if (BuildConfig.HAS_UNISOUND_AEC && value == AEC_UNISOUND) AEC_UNISOUND else AEC_SPEEX

    /** 当前 AEC 方案（存在语音 APP 自己的偏好里，不依赖桌面配置） */
    fun aecEngine(ctx: Context): String =
        normalizeEngine(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_AEC, null))

    /** 保存 AEC 方案并返回归一化后的值 */
    fun setAecEngine(ctx: Context, value: String): String {
        val e = normalizeEngine(value)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_AEC, e).apply()
        return e
    }

    /** 让常驻唤醒服务按新的 AEC 方案重启监听；屏幕亮着时立即生效 */
    fun reloadWake(ctx: Context): Boolean = runCatching {
        ctx.startForegroundService(
            Intent(ctx, WakeService::class.java)
                .setAction(ACTION_SCREEN_ON)
                .putExtra(EXTRA_WAKE_WORD, wakeWord(ctx))
        )
        true
    }.onFailure { Log.w(TAG, "重启唤醒监听失败", it) }.getOrDefault(false)

    /** extra：开头跳过多少毫秒音频，避开唤醒应答自己的声音 */
    const val EXTRA_MUTE_MS = "mute_ms"

    /**
     * 桌面 → 语音：让语音端说一句话。
     *
     * extra [EXTRA_PHRASE] 是 assets/tts 下的文件名（不含扩展名），
     * 由桌面按执行结果选好；语音端只管播，不关心语义。
     */
    const val ACTION_SPEAK = "com.shanoye.voice.SPEAK"

    /** extra：要播的短语 key（也是动态音频播放失败时的回退 key） */
    const val EXTRA_PHRASE = "phrase"

    /** extra：桌面 relay 合成好的 MP3 字节；有值时优先播它，失败退回 [EXTRA_PHRASE] */
    const val EXTRA_AUDIO = "audio"

    /** extra：桌面给本轮播报分配的递增编号，完成回调原样带回 */
    const val EXTRA_SPEECH_ID = "speech_id"

    /** extra：本轮回复播完直接结束会话，不再自动续麦 */
    const val EXTRA_END_SESSION = "end_session"

    /** 语音 → 桌面：本轮播报实际起播（播放器成功 start），用于对齐灵动岛“正在说”状态 */
    const val ACTION_SPEAK_STARTED = "com.shanoye.voice.SPEAK_STARTED"

    /** 语音 → 桌面：本轮播报真正结束（正常播完、失败兜底或超时） */
    const val ACTION_SPEAK_DONE = "com.shanoye.voice.SPEAK_DONE"

    /** 语音 → 桌面：识别阶段额外压低媒体（桌面只压音乐 session，不动语音/导航） */
    const val ACTION_EXTRA_DUCK = "com.shanoye.voice.EXTRA_DUCK"
    const val EXTRA_DUCK_PERCENT = "percent"

    fun sendExtraDuck(ctx: Context, percent: Int) {
        val i = Intent(ACTION_EXTRA_DUCK).apply {
            setPackage(LAUNCHER_PKG)
            putExtra(EXTRA_DUCK_PERCENT, percent)
        }
        runCatching { ctx.sendBroadcast(i) }
            .onFailure { Log.w(TAG, "额外压低广播失败", it) }
    }

    fun sendSpeakStarted(ctx: Context, speechId: Long) {
        val i = Intent(ACTION_SPEAK_STARTED).apply {
            setPackage(LAUNCHER_PKG)
            putExtra(EXTRA_SPEECH_ID, speechId)
        }
        runCatching {
            ctx.sendBroadcast(i)
            Log.i(TAG, "播报起播回传 id=$speechId")
        }.onFailure { Log.w(TAG, "播报起播回传失败", it) }
    }

    fun sendSpeakDone(ctx: Context, speechId: Long) {
        val i = Intent(ACTION_SPEAK_DONE).apply {
            setPackage(LAUNCHER_PKG)
            putExtra(EXTRA_SPEECH_ID, speechId)
        }
        runCatching {
            ctx.sendBroadcast(i)
            Log.i(TAG, "播报完成回传 id=$speechId")
        }.onFailure { Log.w(TAG, "播报完成回传失败", it) }
    }

    /** 当前生效的唤醒词：以语音 App 本地保存的配置为准，空值回落默认词 */
    fun wakeWord(ctx: Context): String {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return resolveWakeWord(prefs.getString(KEY_WAKE_WORD, null), prefs.getBoolean("wake_word_explicit", false))
    }

    // Older launchers persisted the previous default when migrating settings.
    internal fun resolveWakeWord(saved: String?, explicit: Boolean): String {
        val word = saved?.trim().orEmpty()
        return if (word.isEmpty() || (!explicit && word == "你好小智")) WAKE_WORD else word
    }

    /** 保存唤醒词；调用方负责校验字数，这里只做 trim 与空值回落 */
    fun setWakeWord(ctx: Context, raw: String): String {
        val w = raw.trim().ifBlank { WAKE_WORD }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_WAKE_WORD, w).putBoolean("wake_word_explicit", true).apply()
        return w
    }

    /** 语音会话期间是否自动暂停壁纸音乐（独立于壁纸音乐总开关） */
    fun wallpaperLinkEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_WALLPAPER_LINK, true)

    /** 保存联动开关并通知桌面，桌面据此在整轮语音会话期间暂停/恢复壁纸音乐 */
    fun setWallpaperLinkEnabled(ctx: Context, enabled: Boolean): Boolean {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_WALLPAPER_LINK, enabled).apply()
        sendWallpaperLinkState(ctx)
        return enabled
    }

    /** 把当前联动开关回传给桌面（切换开关或响应启动查询时调用） */
    fun sendWallpaperLinkState(ctx: Context) {
        val enabled = wallpaperLinkEnabled(ctx)
        val i = Intent(ACTION_WALLPAPER_LINK).apply {
            setPackage(LAUNCHER_PKG)
            putExtra(EXTRA_ENABLED, enabled)
        }
        runCatching { ctx.sendBroadcast(i) }
            .onFailure { Log.w(TAG, "壁纸音乐联动开关广播失败", it) }
    }

    /** 通知桌面唤醒已命中，先尽快暂停正在播的音乐 */
    fun sendWakePre(ctx: Context) {
        val i = Intent(ACTION_WAKE_PRE).apply { setPackage(LAUNCHER_PKG) }
        runCatching {
            ctx.sendBroadcast(i)
            Log.i(TAG, "唤醒预暂停媒体")
        }.onFailure { Log.w(TAG, "唤醒预暂停广播失败", it) }
    }

    /** 通知桌面唤醒词已命中，桌面弹浮层并进入一轮收音 */
    fun sendWake(ctx: Context) {
        val i = Intent(ACTION_WAKE).apply { setPackage(LAUNCHER_PKG) }
        runCatching {
            ctx.sendBroadcast(i)
            Log.i(TAG, "唤醒词命中: ${wakeWord(ctx)}")
        }.onFailure { Log.w(TAG, "唤醒广播失败", it) }
    }

    /** 把识别文字发回桌面。桌面没装/没在跑也不报错，静默失败 */
    fun sendText(ctx: Context, text: String, asrService: String = "") {
        val i = Intent(ACTION_TEXT).apply {
            setPackage(LAUNCHER_PKG)
            putExtra(EXTRA_TEXT, text)
            if (asrService.isNotEmpty()) putExtra(EXTRA_ASR_SERVICE, asrService)
        }
        runCatching {
            ctx.sendBroadcast(i)
            Log.i(TAG, "回传文字（${text.length} 字，识别服务=${asrServiceLabel(asrService)}）")
        }.onFailure { Log.w(TAG, "回传文字失败", it) }
    }

    /** 实时电平回传。桌面没在跑也不报错，每 80ms 一次，不做日志 */
    fun sendLevel(ctx: Context, level: Float) {
        val i = Intent(ACTION_LEVEL).apply {
            setPackage(LAUNCHER_PKG)
            putExtra(EXTRA_LEVEL, level.coerceIn(0f, 1f))
        }
        runCatching { ctx.sendBroadcast(i) }
    }

    /** 边说边出的中间结果。只给浮层显示用，桌面不会拿它去执行指令 */
    fun sendPartial(ctx: Context, text: String, asrService: String = "") {
        if (text.isEmpty()) return
        val i = Intent(ACTION_PARTIAL).apply {
            setPackage(LAUNCHER_PKG)
            putExtra(EXTRA_TEXT, text)
            if (asrService.isNotEmpty()) putExtra(EXTRA_ASR_SERVICE, asrService)
        }
        runCatching { ctx.sendBroadcast(i) }
    }

    /** 通知桌面本轮实际使用的识别服务（云端失败回退本地时更新） */
    fun sendAsrService(ctx: Context, service: String) {
        if (service.isEmpty()) return
        val i = Intent(ACTION_ASR_SERVICE).apply {
            setPackage(LAUNCHER_PKG)
            putExtra(EXTRA_ASR_SERVICE, service)
        }
        runCatching {
            ctx.sendBroadcast(i)
            Log.i(TAG, "识别服务: ${asrServiceLabel(service)}")
        }.onFailure { Log.w(TAG, "识别服务广播失败", it) }
    }

    /** 通知桌面收音起止，桌面据此暂停/恢复音乐 */
    fun sendState(
        ctx: Context,
        state: String,
        session: Boolean = false,
        asrService: String = ""
    ) {
        val i = Intent(ACTION_STATE).apply {
            setPackage(LAUNCHER_PKG)
            putExtra(EXTRA_STATE, state)
            putExtra(EXTRA_SESSION, session)
            if (asrService.isNotEmpty()) putExtra(EXTRA_ASR_SERVICE, asrService)
        }
        runCatching {
            ctx.sendBroadcast(i)
            Log.i(TAG, "收音状态: $state session=$session 识别服务=${asrServiceLabel(asrService)}")
        }.onFailure { Log.w(TAG, "状态回传失败", it) }
    }
}
