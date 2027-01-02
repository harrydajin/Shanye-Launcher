package com.shanoye.voice

import com.example.carshared.SpokenControls as Words
import com.example.carshared.NavigationWords

/**
 * 只决定何时向识别服务发送 END，不从中间结果执行动作。
 * 短指令同时需要连续静音和稳定文字。正在补充的地址继续走原有超时。
 */
internal class NavEndpoint(private val choosing: Boolean) {
    private data class Candidate(val text: String, val changed: Long, val quietMs: Long)
    @Volatile private var latest = Candidate("", 0, Long.MAX_VALUE)

    fun update(partial: String, now: Long) {
        val text = Words.clean(partial)
        if (text == latest.text) return
        val limit = when {
            Words.endsDialog(text) -> 560L
            NavigationWords.stop(text) -> 650L
            choosing && NavigationWords.shortPick(text) -> 560L
            choosing && (number.matches(text) || text in choices) -> 420L
            choosing && (text in Words.confirm || text in Words.countdown) -> 650L
            NavigationWords.routeQuery(text) || text in Words.quick || text in shortQueries -> 560L
            address.matches(text) -> 850L
            else -> Long.MAX_VALUE
        }
        latest = Candidate(text, now, limit)
    }

    fun canFinish(quietMs: Long, now: Long): Boolean {
        val match = latest
        if (match.quietMs == Long.MAX_VALUE) return false
        val stable = now - match.changed
        // 背景播报可能一直超过音量门限。仅对整句退出语提前请求最终结果，绝不执行临时字幕。
        return (quietMs >= match.quietMs && stable >= 260L) ||
            (stable >= 1350L && Words.endsDialog(match.text))
    }

    private companion object {
        // 完整、明确的短问句也允许提前收尾，避免直接插话后又等满长句静音窗口。
        val shortQueries = setOf("现在几点了","现在几点","几点了","请问现在几点了","告诉我现在几点了",
            "现在是什么时间","现在的时间","现在什么时间","现在是什么歌","这是什么歌","这首歌叫什么",
            "现在播放的是什么歌","这首歌是谁唱的","当前音量是多少","现在音量是多少",
            "结束对话","退出语音","不用了","谢谢你","再见")
        val number = Regex("""(?:就选|选择|选|换|换成|还是|不对换)?第?[1-5一二两三四五](?:个|项|号|家|条)?(?:吧)?""")
        val address = Regex("""(?:请|帮我|小野)*(?:导航到|带我去|导航去|我要去|搜索).{1,40}(?:医院|院区|火车站|高铁站|机场|学校|大学|广场|小区|停车场|酒店|饭店|加油站|公园|超市|商场|中心|大厦|大楼|政府|服务区|收费站|东门|南门|西门|北门|[0-9一二三四五六七八九十]号)""")
        val choices = setOf("最后一个","最近的","上一页","下一页","换一批","再说一遍","再读一遍",
            "取消","取消导航","取消选点","重选","重新选择","返回列表","看位置","等一下","等等",
            "先别出发","不确认","不对","读出选项","读一遍","有哪些","重复","算了","不去了",
            "读一下","读给我听","读出候选","念一遍","念一下","都有哪些","读一下选项","再说一次",
            "返回","不是这个","换一个","不用了","不去这里","重搜","重新搜索","重试","再搜一次",
            "下一个","上一批","下一批","还有吗","看看位置","显示位置","看一下位置","选最后一个","离我最近的") +
            Words.address + Words.search + Words.map + Words.cancel + Words.preview + Words.next + Words.prev
    }
}
