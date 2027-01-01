package com.example.carlauncher.voice

/**
 * 本地意图里最容易互相打架的判定，单独抽成纯函数方便做 JVM 回归测试。
 * 尤其是音量查询：「当前音量是多少」是查询，「把当前音量调到30」是设置，
 * 不能因为都带「当前音量」就被查询分支截走。
 */
internal object VoiceIntentRules {
    // 只认带明确对象的整句，避免抢走“下一首”、相册翻页和壁纸音乐指令。
    private const val WALLPAPER = "(?:山野|桌面|动态|桌面动态)?(?:壁纸|背景图|背景图片)"
    private const val REQUEST = "(?:请)?(?:帮我|给我|麻烦你)?(?:把)?"
    private const val CHANGE = "(?:切换|更换|切|换|改)(?:成|到|为|一下|个|一个|一张|张)?"
    private val prevSlide = Regex("${REQUEST}(?:(?:切换|换回|换|切|回|返回)?(?:到|成)?上(?:一|1)?张$WALLPAPER|" +
        "$WALLPAPER(?:切换|换回|换|切|回|返回)?(?:到|成)?上(?:一|1)?张)(?:吧|一下)?")
    private val nextSlide = Regex("${REQUEST}(?:${CHANGE}$WALLPAPER|$WALLPAPER$CHANGE|" +
        "(?:$CHANGE)?下(?:一|1)?张$WALLPAPER|$WALLPAPER(?:$CHANGE)?下(?:一|1)?张)(?:吧|一下)?")

    enum class Slide { PREVIOUS, NEXT }

    fun wallpaperStep(text: String): Slide? = when {
        prevSlide.matches(text) -> Slide.PREVIOUS
        nextSlide.matches(text) -> Slide.NEXT
        else -> null
    }

    private val keepVolume = Regex("(?:不要|不用|别|不想)(?:再|把|给我|将|声音|音量|继续)*(?:调|降|升|减|提高|增|静音|大点|小点|大一点|小一点)")
    fun keepsVolume(text: String) = keepVolume.containsMatchIn(text)

    fun relativeVolume(text: String): Int? = when (text.removeSuffix("了").removePrefix("小野")) {
        "声音还是太小", "声音太小", "音量太低", "有点听不清", "再大点", "再大一点", "再高一点",
        "大点儿", "调高一点", "再响一点", "再大一档", "声音不够大" -> 1
        "声音还是太大", "声音太大", "音量太高", "有点吵", "再小点", "再小一点", "再低一点",
        "小点儿", "调低一点", "再轻一点", "再小一档", "声音太响" -> -1
        else -> null
    }

    private val VOLUME_QUERY_KEYS = arrayOf(
        "音量多大", "音量是多少", "音量多少", "音量几格", "几格音量", "声音多大", "声音是多少",
        "音量大小", "音量百分比", "音量百分之多少", "声音几格", "当前音量是多少", "现在音量是多少",
        "当前音量多少", "现在音量多少", "当前音量有多大", "现在音量有多大"
    )

    private val VOLUME_ACTION_KEYS = arrayOf(
        "调到", "调成", "设为", "设置到", "设置成", "调大", "调小", "调高", "调低",
        "大一点", "小一点", "大点", "小点", "增大", "减小", "静音", "恢复声音"
    )

    private fun hit(text: String, vararg keys: String): Boolean =
        keys.any { text.contains(it) } || keys.any { VoiceFuzzy.hit(text, it) }

    /**
     * 山野壁纸「壁纸音乐」总开关语音指令：true=打开，false=关闭，null=不是开关指令。
     * 必须同时出现「壁纸」和「音乐」，避免把普通的「关闭音乐」抢成关壁纸音乐。
     * 「关闭壁纸音乐播放」这类带「播放」但主体是否定动作的说法也归到关闭。
     */
    fun wallpaperMusicPower(text: String): Boolean? {
        val t = text.trim()
        if (!t.contains("壁纸") || !t.contains("音乐")) return null
        val off = listOf(
            "关闭", "关掉", "关了", "关一下", "停用", "禁用", "停止", "暂停",
            "别放", "别播", "不要放", "不要播", "取消"
        ).any { t.contains(it) }
        val on = listOf("打开", "开启", "启用", "恢复").any { t.contains(it) }
        if (off && !on) return false
        if (on && !off) return true
        if (!off && t.contains("播放")) return true
        return null
    }

    fun isWallpaperMusicQuery(text: String): Boolean {
        val t = text.trim()
        if (!t.contains("壁纸") || !t.contains("音乐")) return false
        return hit(
            t,
            "壁纸音乐开着吗", "壁纸音乐开了吗", "壁纸音乐关了吗", "壁纸音乐关闭了吗",
            "壁纸音乐开启了吗", "壁纸音乐状态", "壁纸音乐什么状态", "壁纸音乐是不是开着",
            "壁纸音乐还开着", "壁纸音乐有没有开"
        )
    }

    fun isVolumeQuery(text: String): Boolean =
        hit(text, *VOLUME_QUERY_KEYS) && !hit(text, *VOLUME_ACTION_KEYS)

    fun isTimeQuery(text: String): Boolean = hit(text, "几点", "什么时间", "现在时间")

    fun isMediaQuery(text: String): Boolean = hit(
        text,
        "放的什么歌", "放的是什么歌", "放的什么音乐", "在放什么", "现在播放什么", "正在播放什么",
        "什么歌", "谁唱的", "歌手是谁", "歌曲叫什么", "歌名叫什么", "这首歌叫什么", "音乐叫什么",
        "当前歌曲是什么", "当前音乐是什么", "现在放的", "音乐暂停了吗", "音乐在播放吗", "音乐在放吗",
        "播放状态", "音乐状态", "暂停了吗", "播放了吗", "暂停了没", "还在播放吗", "音乐停了吗", "音乐还在放吗"
    )

    private val wakeOnly = Regex("(?:你好|嗨|嘿|喂)?(?:小智|小野)(?:你好|在吗|在不在|同学|啊|呀)?")
    fun isWakeOnly(text: String) = wakeOnly.matches(text)

    private val stopPlayback = Regex("(?:别|不要|不用|不想|不再)(?:再|继续)?(?:放歌|放音乐|播|听歌|听音乐)")
    private val stopMusicVerb = Regex("(?:音乐|歌曲?|音源|媒体)(?:给我|先|快|帮我)?(?:停|关)(?:了|掉|一下|一会|一会儿|吧|啊|呀)*$")
    private val keepMusic = Regex("(别|不要|不用|不许|不想)(再|把)?(音乐|歌|歌曲|播放)?(给我)?(暂停|停下|停止|停掉|停|关掉|关闭|关)")
    fun keepsMusic(text: String): Boolean =
        keepMusic.containsMatchIn(text) && (hit(text, "音乐", "播放", "歌曲", "歌", "媒体") ||
            text in setOf("别停", "不要停", "不要暂停", "别暂停"))

    // 支持离线的高频组合，只在两段都明确、且第二段只有一个目的地时执行。
    private val pauseThenRoute = Regex("""^(?:先)?(?:把音乐暂停(?:一下)?|暂停音乐|停止播放音乐|暂停播放)(?:然后|再|接着)(?:帮我)?(?:导航到|带我去|导航去)(.{2,60})$""")
    fun pauseDestination(text: String): String? {
        val place = pauseThenRoute.matchEntire(text)?.groupValues?.get(1) ?: return null
        return place.takeUnless {
            it == "回家" || it == "公司" || it.startsWith("不") ||
                Regex("然后|再帮我|接着|同时|并且|取消|暂停|播放音乐|不要|改成|不是|我说错").containsMatchIn(it)
        }
    }

    private val sequence = Regex("然后|之后|并且|同时|接着|再|后")
    private val action = Regex("导航|回家|打开|播放|放歌|暂停|停止|音量|调大|调小|下一首|上一首|静音|关闭|关掉|听歌|切歌|(?:回到?|返回|退回)(?:桌面|首页|主页|主界面|主屏幕?)")
    fun multiAction(text: String): Boolean = sequence.findAll(text).any {
        action.containsMatchIn(text.substring(0, it.range.first)) &&
            action.containsMatchIn(text.substring(it.range.last + 1))
    }

    fun isMediaPauseRequest(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || isMediaQuery(t) || keepsMusic(t)) return false
        // 音量调节不是暂停音乐，例如“播放音乐音量关小”
        if (hit(t, "音量", "调大", "调小", "大一点", "小一点", "大点", "小点", "大声", "小声", "静音")) {
            return false
        }
        val media = hit(t, "音乐", "音源", "歌曲", "放歌", "播放", "媒体", "歌")
        if (stopPlayback.containsMatchIn(t) || t.startsWith("不播放") || t.startsWith("不放歌")) return true
        if (!media) {
            return t in SHORT_PAUSE_COMMANDS || t.startsWith("暂停") || t.startsWith("停一下")
        }
        // 带媒体词的口语说法统一归到暂停：如“把音乐停了”“歌关了”“停止播放音乐”
        return hit(
            t,
            "暂停", "停止", "停下", "停掉", "停播", "别放", "不要放", "别播", "不要播",
            "关掉", "关闭", "关了", "关一下"
        ) || stopMusicVerb.containsMatchIn(t) ||
            t.startsWith("停音乐") || t.startsWith("关音乐") || t.startsWith("停歌") || t.startsWith("关歌")
    }

    private val SHORT_PAUSE_COMMANDS = setOf(
        "暂停", "暂停吧", "暂停一下", "暂停播放", "停一下", "先暂停", "先停一下", "先停",
        "停止", "停止吧", "停止播放", "停", "停吧", "停播", "停下", "别放了", "不要放了",
        "别播了", "不要播了", "关闭音乐", "关掉音乐"
    )

    private val HOME_REQUEST_KEYS = arrayOf(
        "回首页", "回到首页", "返回首页", "回去首页", "退回首页",
        "回主页", "回到主页", "返回主页", "回主页面", "回到主页面", "返回主页面",
        "回桌面", "回到桌面", "返回桌面", "退回桌面", "退出到桌面", "退到桌面",
        "回到车机桌面", "回车机桌面", "回默认桌面",
        "回主界面", "回到主界面", "返回主界面", "进入主界面", "打开主界面",
        "回主屏", "回到主屏", "返回主屏", "回主屏幕", "回到主屏幕", "返回主屏幕",
        "进入桌面", "打开桌面", "进入主屏", "打开主屏",
        "退出当前应用", "退出这个应用", "退出当前界面", "退出当前页面", "退出应用程序"
    )

    // 选点期间只让明确的桌面操作穿过候选列表，“退出”仍由当前对话消费。
    fun explicitHome(text: String): Boolean {
        val command = com.example.carshared.SpokenControls.clean(text)
            .removePrefix("请").removePrefix("帮我")
        return command in HOME_REQUEST_KEYS || command in setOf("首页", "主页", "桌面", "主屏", "主屏幕", "主界面")
    }

    fun rejectsHome(text: String) =
        listOf("不要", "别", "不用", "不想", "不许", "不回", "不返回").any { it in text }

    /** 回桌面/回首页类指令；排除“桌面设置/桌面壁纸/桌面主题”等操作桌面的请求 */
    fun isHomeRequest(text: String): Boolean {
        val t = text.trim().replace(" ", "").replace("，", "").replace("。", "")
            .replace("！", "").replace("？", "")
        if (t.isEmpty() || rejectsHome(t)) return false
        if (explicitHome(t)) return true
        val deskWords = arrayOf(
            "设置", "壁纸", "主题", "外观", "布局", "插件", "图标", "天气", "小组件",
            "添加", "编辑", "更换", "自定义", "调节", "音量", "亮度"
        )
        if (deskWords.any { t.contains(it) }) return false
        if (hit(t, *HOME_REQUEST_KEYS)) return true
        return t in setOf("退出", "退出吧", "退出一下")
    }

    /** 这些是“结束对话”的礼貌收尾，不是车控指令；碰到时必须直接收尾，不能再续麦回到“请说话” */
    fun isDismissal(text: String): Boolean {
        val t = text.trim().trimEnd('。', '！', '!', '？', '?', '…', '~', '，', ',')
        if (t.isEmpty() || t.length > 10) return false
        // 带明确车控/导航/媒体/应用动作的句子不能截成结束对话，例如“取消导航”“不用开空调”
        val controlWords = arrayOf(
            "导航", "地图", "音乐", "歌曲", "播放", "暂停", "下一首", "上一首", "音量", "声音",
            "静音", "空调", "打开", "回家", "电话", "应用", "桌面", "首页", "歌词", "灵动岛",
            "展开", "固定", "保持", "设置", "发送", "拨打", "歌"
        )
        if (controlWords.any { t.contains(it) }) return false
        val base = t.removeSuffix("吧").removeSuffix("啊").removeSuffix("呀")
            .removeSuffix("哦").removeSuffix("啦").removeSuffix("哈").removeSuffix("呢")
        val exact = setOf(
            "没事", "没事了", "没事儿", "没事儿了", "我没事", "我没事了", "没什么", "没什么事",
            "没什么事了", "不用了", "不用啦", "不用", "不需要", "不需要了", "不用麻烦",
            "不用麻烦你了", "算了", "算了不用了", "先这样", "就这样", "好了", "好了谢谢",
            "行了", "可以了", "谢谢", "谢谢你", "谢谢了", "再见", "拜拜", "拜拜了", "晚安",
            "退出语音", "退出助手", "关闭语音", "关闭助手", "结束对话", "结束语音", "结束",
            "退下", "没别的事了", "没别的事", "没有事了", "没有别的事了", "取消"
        )
        if (base in exact) return true
        // “没事儿了哈”“算了算了”这类口语重复/语气词
        if (t.length <= 10 && (t.startsWith("没事") || t.startsWith("算了") ||
                t.startsWith("不用了") || t.startsWith("不用啦") ||
                t.startsWith("不需要了") || t.startsWith("先这样") || t.startsWith("就这样") ||
                t.startsWith("再见") || t.startsWith("拜拜") || t.startsWith("晚安") ||
                t.startsWith("好了谢谢") || t.startsWith("谢谢你") || t.startsWith("没别的事"))) {
            return true
        }
        return false
    }

    fun isWeatherQuery(text: String): Boolean {
        if (text.contains("空调") || text.contains("水温") || text.contains("冷却液")) return false
        return hit(
            text,
            "天气怎么样", "天气如何", "现在天气", "今天天气", "外面天气", "天气好吗",
            "多少度", "气温多少", "温度多少", "外面冷不冷", "外面热不热"
        )
    }

    fun isNavQuery(text: String): Boolean = hit(
        text,
        "导航到哪", "导航去哪", "导航目的地", "当前导航", "导航状态", "导航剩余",
        "还有多久到", "还要多久到", "还要开多久", "还剩多少公里", "剩余多少公里", "还有多少公里",
        "导航还有多久"
    )

    /** 车况查询：只认明确问读数的话，避免「加油」「电路」之类普通词误触发 */
    fun vehicleQueryKind(text: String): VehicleQueryKind? {
        if (text.contains("油耗") || text.contains("机油")) return null
        if (hit(
                text,
                "剩余油量", "当前油量", "油量多少", "油量还有", "还有多少油", "还剩多少油",
                "油箱还有", "油还有多少", "还有油吗"
            )
        ) return VehicleQueryKind.FUEL
        if (hit(
                text,
                "剩余电量", "当前电量", "电量多少", "电量还有", "电池还有多少", "电池电量",
                "还有多少电", "还剩多少电", "电池剩多少"
            )
        ) return VehicleQueryKind.SOC
        if (hit(text, "水温多少", "水温多高", "水温", "冷却液温度", "冷却液多少度")) {
            return VehicleQueryKind.COOLANT
        }
        if (hit(text, "控制模块电压", "车载电压", "车辆电压", "电瓶电压", "电池电压", "电压多少", "电压多大", "电瓶多少伏")) {
            return VehicleQueryKind.VOLTAGE
        }
        if (hit(text, "转速多少", "转速多大", "转速", "发动机转速")) {
            return VehicleQueryKind.RPM
        }
        if (hit(text, "车速多少", "车速", "开多快", "现在速度", "行驶速度")) {
            return VehicleQueryKind.SPEED
        }
        return null
    }

    fun isIslandStatusQuery(text: String): Boolean = hit(
        text,
        "灵动岛状态", "灵动岛怎么样", "灵动岛在吗", "灵动岛在线吗", "灵动岛在线",
        "灵动岛连接", "灵动岛正常吗", "灵动岛还活着吗", "灵动岛什么状态", "灵动岛有在运行吗"
    )
}