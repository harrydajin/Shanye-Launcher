package com.example.carlauncher.voice

import android.content.Context
import com.example.carlauncher.Page
import com.example.carlauncher.nav.AmapBgWatch
import com.example.carlauncher.nav.NavEngine
import com.example.carlauncher.nav.NavPick
import com.example.carlauncher.music.MusicEngine
import com.shanoye.uikit.VoiceDisplay
import com.example.carlauncher.nav.AmapStatus
import com.example.carlauncher.nav.NavCommands
import com.example.carlauncher.nav.NavEnd
import com.example.carlauncher.data.MediaRepo
import android.media.AudioManager
import android.widget.Toast
import com.example.carlauncher.data.AppRepository
import com.example.carlauncher.data.SystemLiveWallpaper
import com.example.carlauncher.plugin.IslandBridge
import java.util.Calendar
import com.example.carlauncher.theme.ThemeMode
import com.example.carlauncher.theme.ThemePrefs
import com.example.carlauncher.theme.ThemeSignal

/**
 * 一句话 → 一个动作。
 *
 * 为什么不用大模型直接理解：车机这台 8 核处理器跑本地 LLM 不现实，云端又要
 * 联网和 Key。先把车载高频指令（导航、音乐、音量、页面）用关键词接住 ——
 * 这些占了日常用量的绝大部分，而且离线、几十毫秒就出结果，比等云端快得多。
 * 认不出来的句子后面再交给云端兜底。
 *
 * 匹配用"包含"而不是等值：Vosk 小模型对短句会有零星多字少字（"打开音乐"
 * 可能识成"打看音乐"），关键词命中即可，别因为一个字就整句作废。
 */
object VoiceIntent {

    /**
     * 一条回复三副面孔：
     *  - [text] 给屏幕看（Toast，可以带具体应用名、地名）；
     *  - [say] 给耳朵听，是语音 APK 里 assets/tts 下的预录片段名，也作为合成失败时的回退；
     *  - [speakText] 可选动态播报文字，非空时由 relay TTS 合成完整回复，不再只播固定短句。
     *
     * 固定短反馈（"已暂停""下一首"）继续走 [say]，避免每次操作都多等云端合成；
     * 只有 AI 的 answer / clarify 才填 [speakText]。
     */
    data class Reply(
        val text: String,
        val say: String? = null,
        val speakText: String? = null,
        /** 本轮回复播完就结束连续对话，不再自动续麦回到“请说话”状态 */
        val endSession: Boolean = false,
        val mediaCheck: MediaCheck? = null,
        val navPending: Boolean = false,
        val volumeCheck: VoiceVolume.Check? = null,
        val display: String = com.shanoye.uikit.VoiceDisplay.forClip(say),
        val batch: VoiceBatch? = null,
        val longAnswer: Boolean = false,
        /** 交给进程级接收器拉起桌面，确认首页获得焦点后再给出结果。 */
        val launcherPage: Page? = null,
        val pending: Pending? = null,
        val previousSlide: Boolean? = null,
        val scene: Boolean = false
    )

    /** 界面相关的动作交给 MainActivity 注册，这里不掺和页面状态 */
    var onNav: ((String) -> Boolean)? = null
    /** 带目的地的导航：抽到地名后回调，由上层交给地图搜索/导航 */
    var onNavTo: ((String) -> Unit)? = null
    /** 导航回家：真正走高德/地图的回家路线，而不是只把导航入口打开 */
    var onNavHome: (() -> Boolean)? = null

    /** null 继续等回执，false 明确失败。只由当前轮次在主线程轮询。 */
    class Pending(val status: String, val unconfirmed: String, val waitMs: Long,
                  val check: () -> Boolean?)

    private fun homeRequest() = Reply("正在返回桌面", launcherPage = Page.HOME)
    private fun appsRequest() = Reply("正在打开应用列表", launcherPage = Page.APPS)

    /**
     * 执行指令。返回 [Reply]；text 空串表示没听懂，由调用方决定提示文案。
     */
    fun handle(ctx: Context, raw: String): Reply {
        val t = raw.replace(" ", "").replace("，", "").replace("。", "")
            .replace("！", "").replace("？", "")
        if (t.isEmpty()) return Reply("")
        VoiceIntentRules.wallpaperStep(t)?.let {
            return Reply("正在切换壁纸", previousSlide = it == VoiceIntentRules.Slide.PREVIOUS)
        }
        VoiceShortcuts.compound(t)?.let { steps ->
            if (steps.any { it == "home" || it == "show_apps" }) NavPick.dismiss()
            return handleAi(ctx, AiVoiceClient.Result("execute", "好的", steps.map { AiVoiceClient.Action(it) }))
                ?: Reply("")
        }
        VoiceIntentRules.pauseDestination(t)?.let { dest ->
            if (!com.example.carlauncher.nav.NavEngine.hasAny(ctx)) return Reply("请先安装地图应用", "unsupported")
            val check = dispatchMedia(ctx, false)
            com.example.carlauncher.nav.NavPick.begin(ctx, dest)
            com.example.carlauncher.nav.NavPick.reportBatch(VoiceBatch(check, null))
            return Reply("正在查找$dest", navPending = true)
        }
        if (com.example.carlauncher.nav.NavPick.consume(t)) return Reply("选点", navPending = true)
        fun has(vararg keys: String) = keys.any { t.contains(it) } || keys.any { VoiceFuzzy.hit(t, it) }

        // 其余复合指令交由云端先规划，再校验动作和参数。
        if (t in setOf("撤销","撤销刚才的操作","撤销音量调整","恢复刚才的音量","恢复刚才的","调回去","算了恢复刚才的"))
            return VoiceVolume.dispatch(ctx, "undo")
        val mode = when (t) {
            "夜间模式","开启夜间模式","打开夜间模式","切换到夜间模式" -> ThemeMode.DARK
            "白天模式","日间模式","切换到日间模式","开启日间模式" -> ThemeMode.LIGHT
            "关闭夜间模式","自动切换主题","恢复自动模式" -> ThemeMode.AUTO
            else -> null
        }
        if (mode != null) {
            ThemePrefs.setMode(ctx, mode)
            ThemeSignal.notifyChanged()
            val label = when (mode) {
                ThemeMode.DARK -> "夜间模式"
                ThemeMode.LIGHT -> "日间模式"
                else -> "自动模式"
            }
            return Reply("已切换至$label", "ok", display = com.shanoye.uikit.VoiceDisplay.BRIEF)
        }
        if (NavCommands.stop(t)) {
            val result = AmapStatus.endGuidance(ctx)
            val accepted = result == NavEnd.SENT || result == NavEnd.DEMO
            return Reply(result.text, if (accepted) "ok" else "unsupported",
                speakText = result.text.takeUnless { accepted }, endSession = accepted,
                display = if (accepted) com.shanoye.uikit.VoiceDisplay.RECEIPT else com.shanoye.uikit.VoiceDisplay.PANEL)
        }
        if (t in setOf("不要出发", "取消出发", "别出发"))
            return Reply("暂无待确认地点", "unsupported")
        if (VoiceIntentRules.multiAction(t)) return Reply("")
        when (val action = VoiceShortcuts.action(t)) {
            "home" -> return homeRequest()
            "show_apps" -> return appsRequest()
            "open_music" -> return openMusic(ctx)
            "media_play" -> return Reply("好的，开始播放音乐", "play_music", mediaCheck = dispatchMedia(ctx, true))
            "media_pause" -> return Reply("好的，已暂停播放", "pause_music", mediaCheck = dispatchMedia(ctx, false))
            "media_next", "media_previous" -> return skip(ctx, next = action == "media_next")
            "volume_up", "volume_down", "mute", "unmute" -> return VoiceVolume.dispatch(ctx, action)
            "time" -> return timeReply()
        }
        if (VoiceIntentRules.keepsMusic(t)) return Reply("好的，保持当前播放状态", "ok")

        // ---- 唤醒/应答 ----
        // 语音端已把「小字 / 小志 / 小至」这类同音写法归一化成「小智」，这里只认这一种；
        // 「小野」是早先那版的唤醒词，留着兜旧录音和旧习惯
        if (VoiceIntentRules.isWakeOnly(t)) return Reply("我在", "wake")

        // ---- 壁纸音乐总开关：与山野壁纸设置里的「壁纸音乐」开关共用同一状态 ----
        // 放在普通媒体控制前面，否则「关闭壁纸音乐」会被「关闭音乐」同类规则抢走。
        if (t.contains("壁纸") && t.contains("音乐")) {
            if (VoiceIntentRules.isWallpaperMusicQuery(t)) return queryWallpaperMusic(ctx)
            val want = VoiceIntentRules.wallpaperMusicPower(t)
            if (want != null) {
                val actual = SystemLiveWallpaper.setOwnMusicEnabled(ctx, want)
                    ?: return Reply("没有找到山野壁纸", "unsupported")
                if (actual != want) return Reply("壁纸音乐设置失败", "reply_fail")
                return Reply(if (want) "好的，已打开壁纸音乐" else "好的，已关闭壁纸音乐", "ok")
            }
        }

        // ---- 查询类（放在控制指令前面，避免「导航到哪了」「音量多大」「暂停了吗」被动作规则抢走）----
        if (VoiceIntentRules.keepsVolume(t)) return Reply("保持当前音量", "ok")
        VoiceIntentRules.relativeVolume(t)?.let {
            return VoiceVolume.dispatch(ctx, if (it > 0) "volume_up" else "volume_down")
        }
        if (VoiceIntentRules.isVolumeQuery(t)) return VoiceVolume.query(ctx)

        if (VoiceIntentRules.isMediaQuery(t)) return queryMedia(ctx)

        VoiceQueryFormat.navigationDetail(t, com.example.carlauncher.nav.NavStateRepo.state.value,
            com.example.carlauncher.nav.TrafficRepo.state.value, System.currentTimeMillis())?.let { info ->
            return Reply(info, "status_on_screen", speakText = info, display = com.shanoye.uikit.VoiceDisplay.BRIEF)
        }
        if (VoiceIntentRules.isNavQuery(t)) return queryNav()

        if (VoiceIntentRules.isIslandStatusQuery(t)) return queryIsland()

        VoiceIntentRules.vehicleQueryKind(t)?.let { return queryVehicle(it) }

        if (VoiceIntentRules.isWeatherQuery(t)) return queryWeather(ctx)

        if (has("歌词是什么", "当前歌词", "现在歌词", "这句歌词", "下一句歌词", "歌词下一句", "什么歌词")) {
            return queryLyrics(ctx, wantNext = has("下一句", "下句"))
        }

        // 礼貌收尾（“没事儿了”“算了”“不用了”“再见”等）放这里，播完“好的”直接结束会话；
        // 必须放在灵动岛/导航/媒体/退出首页等规则之前，否则“退出语音”会被“退出”误判成回首页。
        if (VoiceIntentRules.isDismissal(t)) {
            android.util.Log.i("VoiceIntent", "结束对话指令")
            return Reply("好的", "ok", endSession = true)
        }

        // ---- 灵动岛 ----
        // 先判「取消保持展开」，否则会被「保持展开」误命中；控制指令经 HostBridge 广播交给灵动岛执行
        if (has("收起灵动岛", "隐藏灵动岛", "关闭灵动岛")) {
            return islandControl(ctx, IslandBridge.VERB_COLLAPSE, "好的，已收起灵动岛", "island_collapse")
        }
        // 唤醒语音本身就会自动撑开灵动岛，单独的「展开灵动岛」在语音态里几乎无可见效果，已移除；
        // 「打开灵动岛」仍走通用打开应用逻辑
        if (has("取消保持展开", "取消固定", "取消保持", "灵动岛自动收起")) {
            return islandControl(ctx, IslandBridge.VERB_PIN_OFF, "好的，灵动岛已恢复自动收起", "island_unpin")
        }
        if (has("保持展开", "固定灵动岛", "灵动岛别收")) {
            return islandControl(ctx, IslandBridge.VERB_PIN_ON, "好的，灵动岛已保持展开", "island_pin")
        }
        if (has("隐藏歌词", "关闭歌词", "不要歌词")) {
            return islandControl(ctx, IslandBridge.VERB_LYRICS_OFF, "好的，已隐藏歌词", "lyrics_off")
        }
        if (has("显示歌词", "打开歌词", "展示歌词")) {
            return islandControl(ctx, IslandBridge.VERB_LYRICS_ON, "好的，已显示歌词", "lyrics_on")
        }

        // ---- 导航 ----
        // 先认带目的地的：「导航到晋城」「带我去火车站」「去市政府」「导航去北京」。
        // 保留原始地名，裸导航和回家、公司等快捷口令另行处理。
        val dest = Nlu.extractNavDestination(raw)
        if (dest != null) {
            android.util.Log.i("VoiceIntent", "导航目的地抽取：命中（${dest.length} 字）")
            // onNavTo 只在 MainActivity 组合里注册，桌面退到后台（用户正看着
            // 高德、卡片弹着、页面切走）时是 null —— 以前这里就那么静默丢了，
            // 表现是"说了地点没反应"。导航不依赖页面状态，直接兜底。
            val cb = onNavTo
            if (cb != null) cb.invoke(dest)
            else com.example.carlauncher.nav.NavEngine.searchOrRoute(ctx.applicationContext, dest)
            return Reply("正在查找$dest", navPending = true)
        }
        if (t in setOf("去公司", "导航去公司", "导航到公司", "带我去公司")) {
            val ok = com.example.carlauncher.nav.NavEngine.goCompany(ctx)
            return if (ok) Reply("已发送去公司请求", "ok") else Reply("未能打开公司路线", "reply_fail")
        }
        if (has("回家") && !t.contains("不回家") && !t.contains("别回家")) {
            val cb = onNavHome
            val ok = cb?.invoke() ?: com.example.carlauncher.nav.NavEngine.goHome(ctx.applicationContext)
            return if (ok) Reply("已发送回家请求", "ok") else Reply("未能打开回家路线", "reply_fail")
        }
        if (t in setOf("打开导航","导航","出发","打开地图","开始导航","进入导航","启动导航")) {
            val pkg = NavEngine.current(ctx)?.let { NavEngine.pkgOf(ctx, it) }
                ?: return failure("导航应用不可用")
            com.example.carlauncher.util.UserLaunch.mark()
            return launchChecked(pkg, "导航", "nav") {
                val cb = onNav
                if (cb != null && com.example.carlauncher.data.AppPanes.desktopVisible) cb(pkg)
                else NavEngine.showMap(ctx)
            }
        }

        // ---- 媒体控制优先于“打开音乐” ----
        // 「暂停音乐」同时含有“暂停”和“音乐”。若先匹配音乐关键词，会打开播放器而不是暂停。
        if (has("下一首", "下首", "切歌", "换一首", "换首歌", "下一曲")) {
            return skip(ctx, next = true)
        }
        if (has("上一首", "上首")) {
            return skip(ctx, next = false)
        }
        if (VoiceIntentRules.isMediaPauseRequest(t)) {
            android.util.Log.i("VoiceIntent", "媒体暂停指令")
            return Reply("好的，已暂停播放", "pause_music", mediaCheck = dispatchMedia(ctx, false))
        }
        if (has("继续播", "接着播", "恢复播放", "继续播放", "继续放", "接着放", "恢复音乐")) {
            android.util.Log.i("VoiceIntent", "媒体继续播放指令")
            return Reply("好的，继续播放", "resume_music", mediaCheck = dispatchMedia(ctx, true))
        }
        if (has(
                "播放音乐", "播放歌曲", "开始播放", "开始放歌", "现在放歌", "放歌",
                "听歌", "来首歌", "播音乐", "播首歌", "唱歌", "播放"
            )
        ) {
            android.util.Log.i("VoiceIntent", "媒体开始播放指令")
            return Reply("好的，开始播放音乐", "play_music", mediaCheck = dispatchMedia(ctx, true))
        }

        // 明确说“打开某个音乐 App”时先按应用名找目标，不能被泛化的“音乐”关键词
        // 截走后总是打开用户默认音源（这会让“打开 QQ 音乐”误开酷我等默认 App）。
        val openIdx = listOf("打开", "启动", "进入").firstNotNullOfOrNull { verb ->
            t.indexOf(verb).takeIf { it >= 0 }
        }
        if (openIdx != null) {
            val verb = listOf("打开", "启动", "进入").first { t.indexOf(it) == openIdx }
            val want = t.substring(openIdx + verb.length).trim().removeSuffix("吧")
            if (want.isNotBlank()) {
                if (isGenericMusicTarget(want)) return openMusic(ctx)
                val installed = runCatching { AppRepository.namesForVoice(ctx) }.getOrDefault(emptyList())
                val compactWant = want.replace(Regex("\\s+"), "").lowercase()
                val exact = installed.filter {
                    it.label.replace(Regex("\\s+"), "").lowercase() == compactWant
                }
                val matches = if (exact.isNotEmpty()) exact else installed.filter {
                    val label = it.label.replace(Regex("\\s+"), "").lowercase()
                    label.isNotBlank() && (label.contains(compactWant) || (compactWant.contains(label) && !isGenericMusicTarget(label)))
                }
                val unique = matches.distinctBy { it.packageName }
                if (unique.size == 1) {
                    val app = unique.single()
                    return openApp(ctx, app.packageName, app.label)
                }
                if (want.contains("音乐") || want.contains("播放器") || want.contains("音源")) {
                    return failure(if (unique.size > 1) "找到多个播放器，请说完整名称" else "没有找到$want")
                }
            }
        }

        // 裸说“音乐”或“播放器”按用户当前音源打开；“听歌/放歌”在上面按播放处理。
        if (t in setOf("音乐", "播放器", "音乐播放器", "音乐软件") || has("打开音乐", "启动音乐", "进入音乐")) {
            return openMusic(ctx)
        }

        // ---- 音量 ----
        // 百分比音量优先于「调大/调小」，支持「音量调到50%」「音量百分之五十」等说法
        parseVolumePercent(t)?.let { return VoiceVolume.dispatch(ctx, "volume_set", it) }
        if (has(
                "提高音量", "增大音量", "调高音量", "音量加大", "音量升高",
                "声音调高", "声音大", "音量大", "大声", "大点声", "大一点", "大一些", "调大"
            )
        ) {
            return VoiceVolume.dispatch(ctx, "volume_up")
        }
        if (has(
                "降低音量", "减小音量", "调低音量", "音量减小", "音量降低",
                "声音调低", "声音小", "音量小", "小声", "小点声", "小一点", "小一些", "调小"
            )
        ) {
            return VoiceVolume.dispatch(ctx, "volume_down")
        }
        if (has("取消静音", "解除静音", "关闭静音", "退出静音", "关掉静音", "恢复声音", "恢复音量", "打开声音", "取消哑音")) {
            return VoiceVolume.dispatch(ctx, "unmute")
        }
        if (has("静音", "设为静音", "关闭声音", "别吵", "不要声音")) {
            return VoiceVolume.dispatch(ctx, "mute")
        }

        // ---- 页面 ----
        if (VoiceIntentRules.isHomeRequest(t)) return homeRequest()
        if (t in setOf("打开所有应用程序", "应用程序列表")) return appsRequest()

        // ---- 时间（和其他查询一致，文字与语音同步）----
        if (VoiceIntentRules.isTimeQuery(t)) return timeReply()

        return Reply("")
    }


    /** 查询前刷新一次媒体快照，避免刚切歌/暂停后读到旧状态；超时或失败回退现有缓存。 */
    private fun refreshMediaForQuery(ctx: Context) {
        runCatching {
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeoutOrNull(450L) {
                    com.example.carlauncher.data.MediaRepo.refresh(ctx.applicationContext)
                }
            }
        }
    }

    private fun queryWallpaperMusic(ctx: Context): Reply {
        val st = SystemLiveWallpaper.readOwnMusicState(ctx, assumeActive = true)
            ?: return Reply("没有找到山野壁纸", "unsupported")
        val said = when {
            !st.enabled -> "壁纸音乐已关闭"
            !st.active -> "壁纸音乐已开启，当前壁纸未在运行"
            !st.hasMusic -> "壁纸音乐已开启，当前壁纸没有音乐"
            st.playing -> "壁纸音乐正在播放"
            else -> "壁纸音乐已开启，当前已暂停"
        }
        return Reply(said, "ok")
    }

    /** 查询当前歌曲和播放/暂停状态。 */
    private fun queryMedia(ctx: Context): Reply {
        refreshMediaForQuery(ctx)
        val st = com.example.carlauncher.data.MediaRepo.state.value
        if (!st.available || st.title.isBlank()) {
            return Reply("当前没有正在播放的音乐", "media_none")
        }
        val title = st.title.trim().take(60)
        val artist = st.artist.trim().take(40)
        val said = buildString {
            append(if (st.isPlaying) "正在播放" else "当前暂停在")
            append("《").append(title).append("》")
            if (artist.isNotBlank()) append("，歌手").append(artist)
        }
        val clipped = clipSpeech(said)
        return Reply(clipped, "status_on_screen", speakText = clipped)
    }

    /** 查询当前歌词或下一句歌词。 */
    private fun queryLyrics(ctx: Context, wantNext: Boolean): Reply {
        refreshMediaForQuery(ctx)
        val st = com.example.carlauncher.data.MediaRepo.state.value
        if (!st.available || st.title.isBlank()) {
            return Reply("当前没有正在播放的音乐", "media_none")
        }
        if (!st.hasLyric) return Reply("当前没有歌词信息", "lyrics_none")
        val line = if (wantNext) {
            st.lyricLines.getOrNull(st.lyricIndex + 1)?.text.orEmpty()
        } else {
            st.lyric
        }.trim()
        if (line.isBlank()) {
            val said = if (wantNext) "已经是最后一句歌词了" else "当前还没有到歌词段落"
            return Reply(said, "lyrics_none", speakText = said)
        }
        val said = clipSpeech((if (wantNext) "下一句歌词是：" else "当前歌词是：") + line)
        return Reply(said, "status_on_screen", speakText = said)
    }

    /** 查询当前天气：优先用桌面已缓存的实时天气，读不到就明确告知。 */
    private fun queryWeather(ctx: Context): Reply {
        val repo = com.example.carlauncher.data.WeatherRepo
        if (!repo.state.value.hasData) {
            runCatching { repo.primeFromCache(ctx.applicationContext) }
            runCatching { repo.refreshAsync(ctx.applicationContext) }
        }
        val w = repo.state.value
        val temp = w.tempC
        if (!w.hasData || temp == null) {
            return Reply("暂时读取不到天气信息", "query_fail", speakText = "暂时读取不到天气信息")
        }
        val parts = ArrayList<String>(5)
        if (w.place.isNotBlank()) parts += w.place
        if (w.text.isNotBlank()) parts += w.text
        parts += "气温${temp}度"
        w.humidity?.let { parts += "湿度${it}%" }
        if (w.windDir.isNotBlank() || w.windScale > 0) {
            val wind = buildString {
                if (w.windDir.isNotBlank()) append(w.windDir)
                if (w.windScale > 0) append("${w.windScale}级")
            }
            parts += "风力$wind"
        }
        val lead = when {
            !w.ok && w.updatedAt > 0 -> "上次更新于${w.timeLabel}，"
            !w.ok -> "上次获取的天气，"
            w.source == com.example.carlauncher.data.WeatherSource.IP -> "按网络估算的位置，"
            w.source == com.example.carlauncher.data.WeatherSource.RECENT -> "按上次位置，"
            else -> "当前"
        }
        val said = clipSpeech(lead + parts.joinToString("，"))
        return Reply(said, "status_on_screen", speakText = said)
    }

    /** 查询灵动岛连接状态：只报真实握手结果，不编造展示内容。 */
    private fun queryIsland(): Reply {
        val online = IslandBridge.isIslandOnline()
        val said = VoiceQueryFormat.islandSpeech(online, IslandBridge.canSendToPeer())
        return Reply(said, if (online) "status_on_screen" else "query_fail", speakText = said)
    }

    /** 查询车况读数：数据来自车况桥最近 12 秒内的真实上报，缺失或过期明确告知。 */
    private fun queryVehicle(kind: VehicleQueryKind): Reply {
        val snap = com.example.carlauncher.plugin.BuiltinPlugin.currentVehicle()
        val found = VoiceQueryFormat.vehicleSpeech(kind, snap)
        val said = found ?: VoiceQueryFormat.vehicleMissingSpeech(kind)
        return Reply(said, if (found != null) "status_on_screen" else "query_fail", speakText = said)
    }

    /** 查询当前导航目的地与剩余距离/时间。 */
    private fun queryNav(): Reply {
        val nav = com.example.carlauncher.nav.NavStateRepo.state.value
        if (!nav.active) return Reply(VoiceQueryFormat.NAV_NONE, "nav_none")
        val said = clipSpeech(VoiceQueryFormat.navSpeech(nav))
        return Reply(said, "status_on_screen", speakText = said)
    }

    /** 动态 TTS 单次文本上限 120 字；超长时裁一下，避免整段合成被拒。 */
    private fun clipSpeech(text: String, max: Int = 118): String =
        if (text.length <= max) text else text.take(max)

    /** 本地与云端 time 动作共用同一套报时文案，避免一边播报、一边静默只有文字。 */
    private fun timeReply(): Reply {
        val said = currentTimeSpeech()
        return Reply(said, "status_on_screen", speakText = said)
    }

    private fun currentTimeSpeech(): String {
        val now = Calendar.getInstance()
        val minute = now.get(Calendar.MINUTE).toString().padStart(2, '0')
        return "现在${now.get(Calendar.HOUR_OF_DAY)}点${minute}分"
    }

    /**
     * 执行服务端返回的有限动作。整个动作列表先校验完，再按顺序执行，避免一条复合指令
     * 只执行前半截。模型返回的文字只作为反馈，不能改变动作类型或参数边界。
     */
    fun handleAi(ctx: Context, result: AiVoiceClient.Result): Reply? {
        if (result.reply.isBlank() || result.reply.length > 120) return null
        if (result.status == "answer" || result.status == "clarify") {
            return if (result.actions.isEmpty()) {
                Reply(result.reply, "status_on_screen", speakText = result.reply, longAnswer = result.status == "answer")
            } else null
        }
        if (result.status != "execute" || result.actions.isEmpty() || result.actions.size > 3) return null

        if (!VoiceResponse.coherent(result.actions.map { it.type })) {
            val message = "这几项操作可能互相影响，请分开说。"
            return Reply(message, "unsupported", speakText = message)
        }
        val installed = if (result.actions.any { it.type == "open_app" })
            runCatching { AppRepository.namesForVoice(ctx) }.getOrDefault(emptyList()) else emptyList()
        val apps = mutableMapOf<Int, Pair<String, String>>()
        result.actions.forEachIndexed { index, action ->
            when (action.type) {
                "navigate" -> if (action.target.isNullOrBlank() || action.target.length > 80) return null
                "navigate_home" -> Unit
                "open_music", "show_apps", "home" -> Unit
                "open_app" -> {
                    val target = action.target?.trim().orEmpty()
                    if (target.isBlank() || target.length > 40) return null
                    val exact = installed.filter { it.label.equals(target, ignoreCase = true) }
                    val matches = if (exact.isNotEmpty()) exact else installed.filter {
                        it.label.contains(target, ignoreCase = true) || (!isGenericMusicTarget(it.label) && target.contains(it.label, ignoreCase = true))
                    }
                    val unique = matches.distinctBy { it.packageName }
                    if (unique.size != 1) return null
                    apps[index] = unique[0].packageName to unique[0].label
                }
                "volume_set" -> if (action.value == null || action.value !in 0..100) return null
                "media_play", "media_pause", "media_next", "media_previous",
                "volume_up", "volume_down", "mute", "unmute", "time" -> Unit
                else -> return null
            }
        }

        val notes = mutableListOf<String>()
        var volumeReply: Reply? = null
        var check: MediaCheck? = null
        val outcomes = mutableListOf<Reply>()
        result.actions.forEachIndexed { index, action ->
            when (action.type) {
                "navigate" -> {
                    val destination = action.target!!.trim()
                    val callback = onNavTo
                    if (callback != null) callback.invoke(destination)
                    else com.example.carlauncher.nav.NavEngine.searchOrRoute(ctx.applicationContext, destination)
                }
                "navigate_home" -> {
                    val callback = onNavHome
                    if (!(callback?.invoke() ?: com.example.carlauncher.nav.NavEngine.goHome(ctx.applicationContext)))
                        return Reply("未能打开回家路线", "reply_fail")
                }
                "open_music" -> outcomes.add(openMusic(ctx))
                "show_apps", "home" -> Unit
                "open_app" -> apps[index]?.let { outcomes.add(openApp(ctx, it.first, it.second)) }
                "media_play" -> check = dispatchMedia(ctx, true)
                "media_pause" -> check = dispatchMedia(ctx, false)
                "media_next" -> outcomes.add(skip(ctx, true))
                "media_previous" -> outcomes.add(skip(ctx, false))
                 "volume_up", "volume_down", "mute", "unmute", "volume_set" ->
                    volumeReply = VoiceVolume.dispatch(ctx, action.type, action.value)
                "time" -> Unit
            }
        }

        if (result.actions.size > 1) {
            for (action in result.actions) when (action.type) {
                "time" -> notes.add(currentTimeSpeech())
                "navigate_home" -> notes.add("已请求回家路线")
            }
            val batch = VoiceBatch(check, volumeReply, notes, outcomes)
            if (result.actions.any { it.type == "navigate" }) {
                com.example.carlauncher.nav.NavPick.reportBatch(batch)
                return Reply("选点", navPending = true)
            }
            return Reply("正在核对操作结果", batch = batch,
                launcherPage = when {
                    result.actions.any { it.type == "home" } -> Page.HOME
                    result.actions.any { it.type == "show_apps" } -> Page.APPS
                    else -> null
                })
        }
        if (result.actions.single().type == "home") return homeRequest()
        if (result.actions.single().type == "show_apps") return appsRequest()
        if (result.actions.single().type == "navigate_home") return Reply("已请求回家路线", "ok")
        outcomes.singleOrNull()?.let { return it }
        if (result.actions.any { it.type == "navigate" }) return Reply("选点", navPending = true)
        volumeReply?.let { return it.copy(mediaCheck = check) }
        val hasTime = result.actions.any { it.type == "time" }
        if (hasTime && result.actions.size == 1) {
            val said = currentTimeSpeech()
            return Reply(said, "status_on_screen", speakText = said)
        }
        val sound = aiFallbackSound(result.actions)
        val resolvedApp = apps.values.singleOrNull()
        val display = if (result.actions.size == 1 && resolvedApp != null) {
            "正在打开${resolvedApp.second}"
        } else result.reply
        val genericReply = result.reply.trim().trimEnd('。', '！', '!', '.').trim()
        val spoken = when {
            result.actions.size == 1 && resolvedApp != null -> display
            genericReply in setOf("好的", "好", "完成", "好了", "已执行", "已为您执行") ->
                aiActionSpeech(result.actions)
            else -> result.reply
        }
        // 动态播报完整回复，真正说出“做了什么”；合成或播放失败时回退到对应动作的预录短句
        return Reply(display, sound, speakText = spoken, mediaCheck = check)
    }

    /** AI 动作对应的一句明确播报，用于兜底提示或模型只回了“好的”时补全语义。 */
    private fun aiActionSpeech(actions: List<AiVoiceClient.Action>): String {
        if (actions.size > 1) return "好的，已为您完成这些操作"
        val action = actions.single()
        return when (action.type) {
            "navigate" -> "好的，已为您规划去${action.target?.trim().orEmpty()}的路线"
            "navigate_home" -> "好的，已为您规划回家路线"
            "open_music" -> "好的，已为您打开音乐"
            "show_apps" -> "好的，已为您打开应用列表"
            "home" -> "好的，已为您回到首页"
            "open_app" -> "好的，已为您打开${action.target?.trim().orEmpty()}"
            "media_play" -> "好的，已为您继续播放"
            "media_pause" -> "好的，已为您暂停播放"
            "media_next" -> "好的，已为您切换到下一首"
            "media_previous" -> "好的，已为您切换到上一首"
            "volume_up" -> "好的，已为您调大音量"
            "volume_down" -> "好的，已为您调小音量"
            "mute" -> "好的，已为您静音"
            "unmute" -> "好的，已为您恢复声音"
            "volume_set" -> "好的，已为您把音量调到${action.value}%"
            "time" -> currentTimeSpeech()
            else -> "好的，已为您执行"
        }
    }

    /** 动态 TTS 失败时的预录兜底 key，优先尽量具体地说出动作。 */
    private fun aiFallbackSound(actions: List<AiVoiceClient.Action>): String {
        if (actions.size > 1) return "done_multi"
        val action = actions.single()
        return when (action.type) {
            "navigate" -> PlaceSay.key(action.target) ?: "nav_route"
            "navigate_home" -> "nav_home"
            "open_music" -> "music"
            "show_apps" -> "apps"
            "home" -> "home"
            "open_app" -> "open"
            "media_play" -> "play_music"
            "media_pause" -> "pause_music"
            "media_next" -> "next"
            "media_previous" -> "prev"
            "volume_up" -> "vol_up"
            "volume_down" -> "vol_down"
            "mute" -> "mute"
            "unmute" -> "unmute"
            "volume_set" -> "volume_set"
            else -> "done_multi"
        }
    }

    private fun failure(message: String) =
        Reply(message, "reply_fail", speakText = message, display = VoiceDisplay.BRIEF)

    private fun launchChecked(pkg: String, label: String, clip: String, launch: () -> Boolean): Reply {
        val at = System.currentTimeMillis()
        if (!runCatching(launch).getOrDefault(false)) return failure("无法打开$label")
        com.example.carlauncher.scene.SceneTips.manualApp(pkg)
        // 标准模式无法读取其他应用的前台窗口。只确认启动请求，不等一个不会到达的回执。
        if (!com.example.carlauncher.util.RootShell.isKnownRooted()) {
            return Reply("已请求打开$label", "ok", display = VoiceDisplay.BRIEF)
        }
        return Reply("已打开$label", clip, display = VoiceDisplay.BRIEF,
            pending = Pending("正在打开$label", "已请求打开$label，暂未确认", 1800L) {
                AmapBgWatch.confirmLaunch(pkg, at)
            })
    }

    private fun openApp(ctx: Context, pkg: String, label: String) =
        launchChecked(pkg, label, "open") { AppRepository.launch(ctx, pkg) }

    private fun openMusic(ctx: Context): Reply {
        val app = MusicEngine.currentSource(ctx) ?: return failure("未找到可用的音乐播放器")
        mediaSerial++
        return launchChecked(app.pkg, "音乐", "music") { MusicEngine.open(ctx, app) }
    }

    private fun skip(ctx: Context, next: Boolean): Reply {
        val before = MediaRepo.state.value
        val serial = ++mediaSerial
        if (next) MediaRepo.next(ctx) else MediaRepo.prev(ctx)
        val label = if (next) "下一首" else "上一首"
        return Reply(label, if (next) "next" else "prev", display = VoiceDisplay.BRIEF,
            pending = Pending("正在切换到$label", "已请求切歌，暂未确认", 1600L) {
                val now = MediaRepo.state.value
                when {
                    serial != mediaSerial -> false
                    now.title.isNotBlank() && before.title.isNotBlank() && before.pkg == now.pkg &&
                        (now.title != before.title || now.artist != before.artist) -> true
                    else -> null
                }
            })
    }

    private fun islandControl(ctx: Context, verb: String, message: String, clip: String): Reply {
        val id = IslandBridge.sendHostVerb(ctx, verb) ?: return failure("灵动岛暂未连接")
        return Reply(message, clip, endSession = verb == IslandBridge.VERB_COLLAPSE, display = VoiceDisplay.BRIEF,
            pending = Pending("正在更新灵动岛", "灵动岛暂未确认操作", 1150L) { IslandBridge.verbResult(id) })
    }

    private fun isGenericMusicTarget(want: String): Boolean =
        want.lowercase() in setOf("音乐", "音乐软件", "音乐播放器", "播放器", "音源", "音乐app", "音乐应用")

    class MediaCheck(
        val serial: Long, val pkg: String, val play: Boolean,
        private val systemKey: Boolean, private val sent: Boolean,
        private val before: Boolean?, private val started: Long,
        private var retry: (() -> Unit)?
    ) {
        val waitMs = 1450L
        private val confirmation = MediaConfirmation(play)

        fun observe(ctx: Context): Boolean? {
            if (!sent || !currentMedia(this)) return null
            val current = MediaRepo.sessionPackage()
            val usb = com.example.carlauncher.music.UsbPlayer.state.value.active
            if (systemKey && (usb || (current != null && current != pkg))) return null
            val reported = MediaRepo.actualPlaying(pkg, started)
            val active = if (systemKey) musicActive(ctx) else null
            val now = android.os.SystemClock.elapsedRealtime()
            if (usb || current != pkg || reported == play) retry = null
            if (reported == !play && now - started in 650L..1050L) {
                val send = retry
                retry = null
                send?.invoke()
            }
            return confirmation.observe(now, reported, before, active)
        }
    }

    private var mediaSerial = 0L
    fun currentMedia(check: MediaCheck) = mediaSerial == check.serial
    fun invalidateMedia() { mediaSerial++ }

    private fun musicActive(ctx: Context): Boolean? =
        runCatching { ctx.getSystemService(AudioManager::class.java)?.isMusicActive }.getOrNull()

    private fun dispatchMedia(ctx: Context, play: Boolean): MediaCheck {
        val serial = ++mediaSerial
        val usb = com.example.carlauncher.music.UsbPlayer.state.value.active
        val controller = MediaRepo.sessionPackage()
        val systemKey = !usb && controller == null
        val pkg = if (usb) com.example.carlauncher.music.UsbPlayer.PKG else controller ?: MediaRepo.state.value.pkg
        val before = if (systemKey) musicActive(ctx) else null
        val started = android.os.SystemClock.elapsedRealtime()
        // “播放”只恢复当前系统音源；只有明确说“打开音乐”才启动播放器界面。
        val sent = runCatching {
            if (play) MediaRepo.play(ctx) else MediaRepo.pause(ctx)
        }.getOrDefault(false)
        android.util.Log.i("VoiceIntent", "媒体请求 play=$play usb=$usb systemKey=$systemKey sent=$sent")
        return MediaCheck(serial, pkg, play, systemKey, sent, before, started,
            if (sent && !usb && controller != null) MediaRepo.retryForSession(pkg,play) else null)
    }

    /** 「音量调到50%」「声音百分之五十」等百分比说法；识别不到返回 null。 */
    private fun parseVolumePercent(text: String): Int? {
        val patterns = listOf(
            Regex("(?:音量|声音).*?(\\d{1,3})\\s*(?:%|％)"),
            Regex("(?:音量|声音).*?百分之\\s*([零〇一二两三四五六七八九十百]+)"),
            Regex("(?:音量|声音).*?(?:调到|调至|设为|设置为|到|为)\\s*(\\d{1,3})"),
            Regex("(?:音量|声音).*?(?:调到|调至|设为|设置为|到|为)\\s*([零〇一二两三四五六七八九十百]+)"),
            Regex("(?:音量|声音).*?([零〇一二两三四五六七八九十百]+)\\s*(?:%|％)")
        )
        for (pattern in patterns) {
            val token = pattern.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (token.isBlank()) continue
            val value = token.toIntOrNull() ?: parseChineseNumber(token) ?: continue
            if (value in 0..100) return value
        }
        return null
    }

    private fun parseChineseNumber(src: String): Int? {
        if (src.isEmpty()) return null
        val digits = mapOf(
            '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
            '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
        )
        var total = 0
        var current = 0
        var hasDigit = false
        for (ch in src) {
            when {
                ch == '百' -> {
                    total += (if (hasDigit) current else 1) * 100
                    current = 0
                    hasDigit = false
                }
                ch == '十' -> {
                    total += (if (hasDigit) current else 1) * 10
                    current = 0
                    hasDigit = false
                }
                digits.containsKey(ch) -> {
                    current = digits[ch]!!
                    hasDigit = true
                }
                else -> return null
            }
        }
        return total + current
    }

    fun toast(ctx: Context, msg: String) {
        // 灵动岛在线时所有语音提示都收进岛内，不再弹系统 Toast
        if (msg.isNotBlank() && !com.example.carlauncher.plugin.IslandBridge.isIslandOnline()) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
