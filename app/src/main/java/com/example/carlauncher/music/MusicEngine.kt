package com.example.carlauncher.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.carlauncher.data.AppRepository
import com.example.carlauncher.data.Prefs

/** 一个可用于播放的音乐应用 */
data class MusicApp(val pkg: String, val label: String)

/**
 * 音乐入口。
 *
 * 桌面点"音乐"就该进用户真正在用的那个播放器 —— QQ音乐、网易云、酷狗、
 * 本地播放器，装哪个开哪个。桌面自己不负责播歌。
 *
 * 原来的做法是在页面里画一个遥控器（封面、进度、上一首下一首），
 * 看着热闹，但那是我们编的界面，不是用户的音乐 App：用户在那儿点开
 * 曲库、搜索、收藏全都没有。所以现在只做一件事 —— 把 App 拉起来。
 */
object MusicEngine {

    /**
     * 常见音乐 App，顺序即优先级。
     * 车机版排在手机版前面：车机上装了车机版就用它，界面更适合横屏和方控。
     */
    private val KNOWN = listOf(
        // 车机版
        "com.tencent.qqmusiccar",
        "com.kugou.android.auto",
        "cn.kuwo.kwmusiccar",
        // 网易云车机版的真实包名是 .iot，.car 是手机版/别的渠道，留着不碍事
        "com.netease.cloudmusic.iot",
        // 汽水音乐（抖音系），车机上就是手机上这个包
        "com.luna.music",
        "com.netease.cloudmusic.car",
        // 手机版主流
        "com.tencent.qqmusic",
        "com.netease.cloudmusic",
        "com.kugou.android",
        "cn.kuwo.player",
        "cmccwm.mobilemusic",
        "com.google.android.apps.youtube.music",
        "com.spotify.music",
        // 本地播放器
        "com.maxmpz.audioplayer",
        "com.ximalaya.ting.android.car",
        "com.ximalaya.ting.android",
        // 系统自带
        "com.android.music",
        "com.miui.player",
        "com.oppo.music",
        "com.huawei.music",
        "com.sec.android.app.music",
        "com.sonyericsson.music",
    )

    /**
     * 自动识别新装音源的兜底关键词：
     * 主流音乐/有声/电台应用的名字或包名里基本都会带这些词；
     * 再排除视频、文件管理、录音机等不是音乐播放器的应用。
     */
    private val MUSIC_WORDS = Regex(
        "(music|player|radio|podcast|spotify|kugou|kuwo|qqmusic|netease|cloudmusic|ximalaya|xmly|" +
            "音乐|听书|电台|收音|播客|唱|酷狗|酷我|网易云|汽水|喜马|蜻蜓)",
        RegexOption.IGNORE_CASE
    )
    private val NON_MUSIC_WORDS = Regex(
        "(video|movie|影视|视频|直播|camera|相机|录音机|recorder|filemanager|文件|browser|浏览器|" +
            "market|商店|launcher|桌面|map|地图|设置|settings|calculator|计算器|bluetooth|蓝牙)",
        RegexOption.IGNORE_CASE
    )

    /**
     * 这台机器上装了的音乐 App，按上面的优先级排序。
     *
     * 识别顺序：已知白名单 → 系统音乐分类 → 能打开音频文件的 → 声明
     * MediaBrowserService 的 → 名称/包名带音乐语义的启动器应用。
     * 这样后面新装一个白名单外的音乐 App，不需要改代码也会自动出现在音源列表里。
     *
     * 缓存 30 秒：白名单里 20 多个包名，每个都要 getApplicationInfo +
     * getApplicationLabel + getLaunchIntentForPackage，再加一次
     * queryIntentActivities —— 六十来次 binder 调用，在这台车机上要 300ms 上下。
     * 以前首页点音乐卡、进音乐页都会跑一遍，主线程就卡在那儿，
     * 表现成"点了半天没动静"。装/卸载后调 [invalidate] 打掉。
     */
    @Volatile private var cacheAt = 0L
    @Volatile private var cacheApps: List<MusicApp>? = null
    private const val CACHE_MS = 30_000L

    fun invalidate() {
        cacheApps = null
        cacheAt = 0L
    }

    fun installed(ctx: Context): List<MusicApp> {
        val now = android.os.SystemClock.elapsedRealtime()
        cacheApps?.let { if (now - cacheAt < CACHE_MS) return it }

        val pm = ctx.packageManager
        val found = LinkedHashMap<String, MusicApp>()

        fun tryAdd(pkg: String) {
            if (pkg.isEmpty() || pkg == ctx.packageName || found.containsKey(pkg)) return
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrNull() ?: return
            // 有启动入口的才算，装了但拉不起来的（纯服务/插件）不要
            if (pm.getLaunchIntentForPackage(pkg) == null) return
            // 蓝牙、视频、文件管理器这类即便声明了音频能力也不是音乐音源
            if (NON_MUSIC_WORDS.containsMatchIn("$pkg $label")) return
            found[pkg] = MusicApp(pkg, label)
        }

        KNOWN.forEach { tryAdd(it) }

        // 系统"音乐"分类里可能还有白名单之外的，比如某些车机自带的播放器
        val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC)
        runCatching { pm.queryIntentActivities(probe, 0) }
            .getOrNull()
            ?.forEach { tryAdd(it.activityInfo.packageName) }

        // 能打开音频文件的（本地播放器、车机自带音乐 App）
        runCatching {
            val audio = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse("file:///storage/emulated/0/Music/probe.mp3"), "audio/mpeg")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            pm.queryIntentActivities(audio, 0)
        }.getOrNull()?.forEach {
            val p = it.activityInfo.packageName
            if (!NON_MUSIC_WORDS.containsMatchIn(p)) tryAdd(p)
        }

        // 声明 MediaBrowserService 的流媒体/音乐服务
        runCatching {
            pm.queryIntentServices(Intent("android.media.browse.MediaBrowserService"), 0)
        }.getOrNull()?.forEach {
            val p = it.serviceInfo.packageName
            if (!NON_MUSIC_WORDS.containsMatchIn(p)) tryAdd(p)
        }

        // 兜底：启动器里名字或包名带音乐语义的（排除视频/文件/录音等）
        runCatching {
            pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                0
            )
        }.getOrNull()?.forEach { ri ->
            val pkg = ri.activityInfo.packageName
            if (found.containsKey(pkg)) return@forEach
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault("")
            val hay = "$pkg $label"
            if (MUSIC_WORDS.containsMatchIn(hay) && !NON_MUSIC_WORDS.containsMatchIn(hay)) {
                tryAdd(pkg)
            }
        }

        val list = found.values.toList()
        cacheApps = list
        cacheAt = now
        return list
    }

    /** 当前选中的那个：用户选过且还在就尊重，否则取优先级最高的 */
    fun current(ctx: Context): MusicApp? {
        val apps = installed(ctx)
        if (apps.isEmpty()) return null
        return apps.firstOrNull { it.pkg == Prefs.getMusicApp(ctx) } ?: apps.first()
    }

    /** 用户刚切源时优先跟随选择，随后以实际播放会话为准，暂停后保留媒体卡。 */
    fun currentSource(ctx: Context): MusicApp? {
        val apps = installed(ctx)
        if (apps.isEmpty()) return null
        val repo = com.example.carlauncher.data.MediaRepo
        val selected = repo.recentSource()
        apps.firstOrNull { it.pkg == selected }?.let { return it }
        val media = repo.state.value
        val card = apps.firstOrNull { it.pkg == media.pkg }
        if (card != null && media.isPlaying) return card
        val playing = playingPackage(ctx)
        return apps.firstOrNull { it.pkg == playing }
            ?: card
            ?: apps.firstOrNull { it.pkg == Prefs.getMusicApp(ctx) }
            ?: apps.first()
    }

    fun open(ctx: Context, app: MusicApp): Boolean {
        // 先把这个音源定为唯一出声的：别的正在放的一律压掉。
        // 不等它自己开始播再抢，是因为有的 App 启动后要缓冲两三秒，
        // 那几秒里上一首还在响，听起来就是两首歌混在一起。
        runCatching { AudioArbiter.handOverTo(app.pkg) }
        // 统一走 AppRepository.launch —— 容器模式开着时它会把音乐放进虚拟屏，
        // 底下那条功能栏保留；关着时才是普通全屏启动。
        // 以前这里直接 startActivity，所以桌面其它图标都进容器、唯独点音乐
        // 全屏铺满、底栏消失，就是这个原因。
        if (runCatching { AppRepository.launch(ctx, app.pkg) }.getOrDefault(false)) return true

        val pm = ctx.packageManager
        val launch = pm.getLaunchIntentForPackage(app.pkg)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            if (runCatching { ctx.startActivity(launch) }.isSuccess) return true
        }
        // 兜底：直接拉它的 LAUNCHER Activity
        val fallback = Intent(Intent.ACTION_MAIN).apply {
            setPackage(app.pkg)
            addCategory(Intent.CATEGORY_LAUNCHER)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { ctx.startActivity(fallback) }.isSuccess
    }

    /**
     * 点「音乐」时调这里。
     *
     * 有记录就用记录，没记录就自动挑优先级最高的那个并记下来 ——
     * 不要每次点都弹个选择框，车机上多一步就多一分分神。
     */
    fun openDefault(ctx: Context): Boolean {
        val app = current(ctx) ?: return false
        Prefs.setMusicApp(ctx, app.pkg)
        return open(ctx, app)
    }

    /** 给设置页显示的名字 */
    fun label(ctx: Context): String = current(ctx)?.label ?: "未找到音乐应用"

    /**
     * 某个包名对外的名字。
     *
     * "设置里绑定的是哪个"和"现在真在放的是哪个"是两件事：用户可能早换成了
     * QQ 音乐，绑定项还停在酷狗。界面上的音源标签要按**正在播的包名**来，
     * 这里就负责把包名翻成人看的名字；翻不出来给 null，让调用方退回绑定项。
     */
    fun labelOf(ctx: Context, pkg: String): String? {
        if (pkg.isBlank() || pkg == ctx.packageName) return null
        if (pkg == UsbPlayer.PKG) return "U盘音乐"
        installed(ctx).firstOrNull { it.pkg == pkg }?.let { return it.label }
        return runCatching {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrNull()
    }

    fun hasAny(ctx: Context): Boolean = installed(ctx).isNotEmpty()

    /** 有没有哪个 App 正在播（用于"正在播放"这类提示） */
    fun playingPackage(ctx: Context): String? =
        runCatching {
            val msm = ctx.getSystemService(android.media.session.MediaSessionManager::class.java)
                ?: return null
            val cn = android.content.ComponentName(
                ctx,
                com.example.carlauncher.service.NavNotificationListener::class.java
            )
            @Suppress("DEPRECATION")
            msm.getActiveSessions(cn).firstOrNull {
                MusicSessions.eligible(it.packageName) && it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
            }?.packageName
        }.getOrNull()

    /** 打开正在播歌的那个 App；没有就退到默认的 */
    fun openNowPlaying(ctx: Context): Boolean {
        // 暂停后系统的 playingPackage 可能为空，仍打开当前媒体卡上显示的音源。
        return open(ctx, currentSource(ctx) ?: return false)
    }

    /** 打开某个包的搜索页不行，不同 App 协议不同，这里只留一个通用语音搜索兜底 */
    fun search(ctx: Context, keyword: String): Boolean {
        val probe = Intent(Intent.ACTION_SEARCH).apply {
            putExtra(android.app.SearchManager.QUERY, keyword)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { ctx.startActivity(probe) }.isSuccess) return true
        val view = Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=$keyword")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { ctx.startActivity(view) }.isSuccess
    }
}
