package com.example.carlauncher.voice

/**
 * 地名 → 预录片段。
 *
 * 这台车机没有任何 TTS 引擎，"好的，去晋城"这种带地名的句子只能整句预录。
 * 所以挑常用的一批地名一人一句录进语音包（assets/tts/nav_<拼音>.wav），
 * 识别出目的地后按这张表找片段；表里没有的地名退回动态 TTS“好的，已为您规划去X的路线”，
 * 合成失败再退回通用句 "nav_route"（"好的，已为您规划路线"），屏幕上的文字同样照实显示地名。
 *
 * 只有一个特例：语音包版本比桌面旧、没有对应片段时，由语音端自己再退一次
 * （见 Speaker.speak 的 fallbackKey），这里不用管。
 *
 * 加地名只要两件事：这里补一行，语音包里补一个同名 wav。
 */
object PlaceSay {

    /** 匹配用的地名（长的放前面，"石家庄"别被"石"之类短词抢走） */
    private val places = listOf(
        "石家庄" to "nav_shijiazhuang",
        "晋城" to "nav_jincheng",
        "高平" to "nav_gaoping",
        "阳城" to "nav_yangcheng",
        "陵川" to "nav_lingchuan",
        "沁水" to "nav_qinshui",
        "泽州" to "nav_zezhou",
        "郑州" to "nav_zhengzhou",
        "太原" to "nav_taiyuan",
        "长治" to "nav_changzhi",
        "晋中" to "nav_jinzhong",
        "临汾" to "nav_linfen",
        "运城" to "nav_yuncheng",
        "焦作" to "nav_jiaozuo",
        "新乡" to "nav_xinxiang",
        "洛阳" to "nav_luoyang",
        "邯郸" to "nav_handan",
        "西安" to "nav_xian",
        "北京" to "nav_beijing",
        "开封" to "nav_kaifeng"
    )

    /**
     * 目的地 → 片段 key；没录到返回 null，调用方退回通用句。
     *
     * 用「包含」匹配而不是等值：识别出的常是"晋城市"、"高平市"这种带后缀的说法，
     * 也可能整句是"导航到山西晋城"。
     */
    fun key(dest: String?): String? {
        val d = dest?.replace(" ", "")?.trim().orEmpty()
        if (d.isEmpty()) return null
        return places.firstOrNull { d.contains(it.first) }?.second
    }
}
