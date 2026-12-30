package com.example.carlauncher.voice

import org.json.JSONArray
import org.json.JSONObject

/** Only complete turns. Owned by the desktop main thread, never serialized to disk. */
internal class Conversation(private val now: () -> Long) {
    data class Turn(val user: String, val assistant: String, val time: Long, val places: List<String>)
    private val turns = ArrayDeque<Turn>()
    private var epoch = Long.MIN_VALUE
    private fun prune(account: Long) {
        if (account != epoch) {
            clear()
            epoch = account
        }
        val time = now()
        while (turns.isNotEmpty() && time - turns.first().time !in 0L until TTL) turns.removeFirst()
    }
    fun clear() = turns.clear()
    fun recent(account: Long): List<Turn> {
        prune(account)
        return turns.toList()
    }
    fun add(account: Long, input: String, output: String, places: List<String> = emptyList()) {
        prune(account)
        val user = clean(input, 240)
        val reply = clean(output, 120)
        if (user.isEmpty() || reply.isEmpty() || privateText.containsMatchIn(user + "\n" + reply)) return
        if (turns.size >= 6) turns.removeFirst()
        turns.addLast(Turn(user, reply, now(), places.filter { it.length in 2..40 && it in reply }.distinct().take(3)))
    }
    companion object {
        const val TTL = 180_000L
        private val privateText = Regex("密码|口令|验证码|密钥|身份证|银行卡|手机号|车牌号|歌词|[0-9]{7,}|sk-[0-9a-zA-Z]{8,}")
        fun clean(value: String, limit: Int): String {
            val line = value.replace(Regex("""[\p{Cc}\s]+"""), " ").trim().take(limit)
            return if (line.lastOrNull()?.isHighSurrogate() == true) line.dropLast(1) else line
        }

        // The relay also serves older builds. Keep its existing 4096-byte HTTP limit.
        fun payload(text: String, turns: List<Turn>, state: Map<String, Any>, style: String?): ByteArray {
            val ctx = JSONObject()
            if (style == "brief" || style == "detailed") ctx.put("style", style)
            if (state.isNotEmpty()) ctx.put("state", JSONObject(state))
            val history = JSONArray()
            turns.takeLast(6).forEach {
                history.put(JSONObject().put("user", it.user).put("assistant", it.assistant))
            }
            ctx.put("history", history)
            val body = JSONObject().put("text", text).put("context", ctx)
            fun encode() = body.toString().toByteArray(Charsets.UTF_8)
            var bytes = encode()
            while (bytes.size > 4096 && history.length() > 0) {
                history.remove(0)
                bytes = encode()
            }
            if (bytes.size > 4096) {
                ctx.remove("state")
                bytes = encode()
            }
            return bytes
        }
    }
}

/** References must be resolved before Nlu treats “那里” or “第二个” as a literal POI. */
internal object FollowUp {
    enum class Control { RESET, DISABLE, ENABLE, BRIEF, DETAILED, DEFAULT, FORGET_ALL }
    private val punctuation = Regex("""[\s，。！？、,.!?]""")
    fun clean(text: String) = text.replace(punctuation, "").removePrefix("小野").removePrefix("小智")
    fun control(text: String): Control? = when (clean(text)) {
        "清空对话","清除对话","清空上下文","清除上下文","忘掉刚才的对话","忘掉刚才说的","忘掉刚才的","忘了刚才的","换个话题","重新开始对话" -> Control.RESET
        "关闭对话记忆","关闭上下文","不要记住对话" -> Control.DISABLE
        "开启对话记忆","打开对话记忆","开启上下文" -> Control.ENABLE
        "以后回答简短一点","以后回答简短点","以后说短一点","以后回答简单点" -> Control.BRIEF
        "以后回答详细一点","以后回答详细点","以后说详细点" -> Control.DETAILED
        "恢复默认回答","恢复默认回答风格","清除回答偏好" -> Control.DEFAULT
        "清空所有记忆","清除所有记忆","忘掉所有对话和偏好" -> Control.FORGET_ALL
        else -> null
    }
    private val placeQuestion = Regex("景点|景区|好玩|公园|博物馆|去哪|旅游|古镇|打卡地|游玩|名胜|景观|风景|旅游区|旅行")
    private val placeName = Regex("""[\u3400-\u9FFFA-Za-z0-9·]{2,24}""")
    // Accept only short, explicit lists. Do not guess places from ordinary answers.
    fun mentionedPlaces(text: String, answer: String, reported: List<String>, last: List<String>): List<String> {
        if (reported.isNotEmpty()) return reported
        if (last.isNotEmpty() && question(text)) {
            val match = last.filter { it in answer }.singleOrNull()
            if (match != null && (ordinal(text) != null || clean(text).startsWith("它") ||
                    clean(text).startsWith("那里"))) return listOf(match)
        }
        if (!placeQuestion.containsMatchIn(text)) return emptyList()
        val raw = answer.trim().trimEnd('。','！','!','.').replace(Regex("^(?:推荐|可以去|建议去|有)[：:]?"), "")
        val parts = when {
            '、' in raw || '，' in raw || ',' in raw -> raw.split('、','，',',')
            "以及" in raw -> raw.split("以及")
            else -> return emptyList()
        }.map { it.trim() }
        if (parts.size !in 2..3 || parts.distinct().size != parts.size) return emptyList()
        if (parts.any { !placeName.matches(it) || Regex("可以|不错|值得|比较|两个|三个|还有|那里|第[一二三]|推荐|以及|或者|分别是|去看看|适合").containsMatchIn(it) }) return emptyList()
        return parts
    }

    private val ref = "(?:那儿|那里|那边|这里|这儿|那[个家座处]|这[个家座处]|它|刚才(?:说的|那个|提到的)|刚才(?:推荐|说|提到)的(?:地方|那个)?|你(?:刚才)?(?:提到|说|推荐)的(?:那个|地方)?|(?:第[一二两三四五六七八九十1-9]|最后一)[个家处座]?)"
    private val go = Regex("^(?:嗯|好|那|就|我想|我要|帮我|请|给我|还是){0,5}(?:导航到|导航去|导航至|带我去|去|到|前往|导航)(?:一下)?(?:刚才推荐的|刚才说的|你说的|上面说的)?($ref)(?:吧|好了|就行|出发|景点|地方)?$")
    private val distance = Regex("""(?:哪一?[个家处].{0,9}(?:近|远)|离我最近|哪个更近|离我多远|离这多远|距.*多远|有多远|多少公里|几公里|多远呢|多远$)""")
    private val order = Regex("""第([一二两三四五六七八九1-9])(?:个|家|座|处)?""")
    private val information = Regex("""(?:怎么样|好玩吗|多少钱|是什么|介绍|详细说|为什么|多长时间|值得去|有什么|哪个好|还有哪些|还有什么|适合|怎么走|要多久|有多远|有什么区别|多远|推荐|哪个更|哪个比较|怎么去|刚才说了什么|刚才说的什么|刚才说过什么)""")
    fun referentialTrip(text: String) = go.matches(clean(text))
    fun ordinalQuestion(t: String) = Regex("""(?:那|那么)?第[一二两三四五1-5](?:个|家|处|座)呢""").matches(t)
    fun distanceQuestion(text: String) = distance.containsMatchIn(clean(text))
    fun question(text: String) = information.containsMatchIn(clean(text)) || distanceQuestion(text)
    private val distanceWords = Regex("""请问一下|请问|帮我看看|帮我查一下|我想知道|你说的|刚才|推荐的|这几个|这两个|这三个|它们|这里面|其中|哪一|那儿|这里|那里|这儿|那个|这个|他们|位置|地方|景点|医院|现在|大概|到底|比较|距离|一点|公里|千米|最后一|第[一二两三四五1-5]|[它这那个家处哪些点远近最更多少几离我再还有到去哪的呢啊吗呀]""")
    fun distanceReference(text: String) = distanceWords.replace(clean(text), "").isEmpty()
    fun ordinal(text: String): Int? {
        val token = order.find(clean(text))?.groupValues?.get(1)?.replace("两","二") ?: return null
        return (token.toIntOrNull() ?: "零一二三四五六七八九".indexOf(token)) - 1
    }
    fun isQuestionForCloud(text: String): Boolean {
        val t = clean(text)
        if (t in setOf("现在播放的是什么歌","正在播放的是什么歌","播放的是什么歌","当前播放的是什么歌","现在播放的是什么音乐")) return false
        return referentialTrip(t) || (Regex("^(?:不要|别|不想|不去|先别|暂时别).*(?:导航|带我去|打开)").containsMatchIn(t)) ||
            (question(t) &&
            (t.startsWith("去") || t.startsWith("到") || t.contains("推荐") ||
                t.contains("导航到") || t.contains("带我去") || t.contains("打开") ||
                t.contains("播放") || t.contains("调大") || t.contains("调小") ||
                t.startsWith("刚才") || t.contains("那里") || t.contains("那儿") || t.contains("那个") ||
                t.contains("第一个") || t.contains("第二个") || t.contains("第三个"))) ||
            Regex("""^(?:刚才|刚刚|之前|上次|你刚才|我刚才).*(?:吗|呢|什么|为什么|多少|哪|谁|说了|说过)""").matches(t)
    }

    // Even a valid model action needs evidence in this turn. Never accept a previous
    // instruction again just because it appeared in the conversation or a song title.
    fun permitted(text: String, type: String, target: String?, history: List<Conversation.Turn>): Boolean {
        val t = clean(text)
        if (t.isEmpty() || Regex("不要|别再|别去|别打开|别导航|别播放|别调|不想|不用|不去|不准|不许|没有让|没让|假如|如果|要是|为什么|什么叫|刚才.*(?:吗|呢|什么)|怎么去").containsMatchIn(t)) return false
        if (question(t) && type != "time") return false
        if (referentialTrip(t) && type != "navigate") return false
        fun any(vararg keys: String) = keys.any { it in t }
        return when (type) {
            "navigate" -> {
                val place = target?.trim().orEmpty()
                if (place.isBlank() || referentialTrip("去$place") || !any("去","导航","带路","前往","开往","到达")) return false
                if (referentialTrip(t)) {
                    val last = history.lastOrNull() ?: return false
                    place.length >= 2 && (place in last.assistant || place in last.user ||
                        (ordinal(t) != null && history.takeLast(3).any { place in it.places }))
                } else place in t || t.contains(place.removeSuffix("市").ifEmpty { place })
            }
            "navigate_home" -> any("回家","回我家","回到家","回咱家")
            "open_app" -> !target.isNullOrBlank() && any("打开","启动","进入","切到","调出","帮我开") && t.contains(target, true)
            "open_music" -> any("音乐","播放器","音源") && any("打开","进入","启动","切到","调出")
            "show_apps" -> any("应用","软件","程序列表")
            "home" -> !VoiceIntentRules.rejectsHome(t) && any("主页","主界面","首页","桌面","主屏")
            "media_pause" -> any("停","暂停","别放","关掉音乐","关音乐","关闭音乐","关闭播放","关掉歌")
            "media_play" -> !any("暂停","停止","别放","不放","不播","关闭","关掉") && any("播放","放歌","听歌","音乐放","来首","继续放","播一","放一","放点","接着放","恢复音乐")
            "media_next" -> any("下一","下首","换歌","切歌","换一首","换首","换个歌")
            "media_previous" -> any("上一","上首","前一首")
            "volume_up" -> any("大声","调大","增大","加大","高点","大点","响点","提高","升高","调高","听不清","听不到","太小","音量加","声音加","大一")
            "volume_down" -> any("小声","调小","减小","低点","小点","轻点","降低","调低","音量减","声音减","吵","太大","小一","轻一")
            "volume_set" -> any("声音","音量","声儿","音响") && Regex("[0-9一二两三四五六七八九十百零]").containsMatchIn(t)
            "mute" -> !any("取消","解除","恢复","打开") && any("静音","没声","关掉声音","关闭声音","安静","闭嘴")
            "unmute" -> any("取消静音","解除静音","恢复声音","恢复音量","打开声音","有声音")
            "time" -> any("几点","时间","报时")
            else -> false
        }
    }
}

/** 只在当前选点页接续距离话题。即使定位失败也不丢失语义，不向对话历史写失败结果。 */
internal class PickDistanceTopic {
    private var askedAt: Long? = null
    var revision = 0L
        private set

    fun clear() {
        askedAt = null
        revision++
    }

    fun mark(now: Long) { askedAt = now }

    fun take(text: String, now: Long): Boolean {
        val previous = askedAt ?: return false
        askedAt = null
        return now - previous in 0L..45_000L && FollowUp.ordinalQuestion(FollowUp.clean(text))
    }
}
