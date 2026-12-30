package com.example.carlauncher.nav

/** 固定语句从语音包播放。只有查到的关键词和用户明确要求的朗读需要动态合成。 */
internal data class NavCue(val text: String, val clip: String, val tail: String? = null) {
    companion object {
        fun found(query: String) = NavCue("已为你查找到$query", "pick_found", query)
        fun readPage(names: List<String>, start: Int): NavCue {
            val details = names.mapIndexed { i, name -> (start + i + 1).toString() + "，" + name.take(24) }
                .joinToString("。") + "。"
            return NavCue("好的，为你读出本页地点。$details", "pick_read", details)
        }
        val selected = NavCue("已选择目的地，确认后出发。", "pick_selected")
        val next = NavCue("下一页。", "pick_next")
        val previous = NavCue("上一页。", "pick_previous")
        val back = NavCue("请重新选择。", "pick_back")
        val wait = NavCue("好，等你确认。", "pick_wait")
        val cancel = NavCue("已取消选点。", "pick_cancel")
        val sent = NavCue("已提交路线请求。", "pick_sent")
        val retry = NavCue("未能打开路线，请重试。", "pick_retry")
        val empty = NavCue("没查到地点，请换个名称。", "pick_empty")
        val preview = NavCue("请看地图。", "pick_preview")
        val acknowledge = NavCue("好的。", "ok")
        val number = NavCue("请说地点编号。", "pick_number")
        val clarify = NavCue("请说确认、重选或取消。", "pick_confirm")
        val singlePage = NavCue("只有这一页，请说编号。", "pick_page")
        val noDistance = NavCue("暂无距离，请说编号。", "pick_distance")
        val count = NavCue("五秒后出发。", "pick_count")
        val paused = NavCue("已暂停。", "pick_pause")
    }
}
