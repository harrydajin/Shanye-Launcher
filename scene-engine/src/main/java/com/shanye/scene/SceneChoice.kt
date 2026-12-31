package com.shanye.scene

import org.json.JSONObject

/** Select exported branches without executing author code. Stored steps are indices, not option IDs. */
internal data class SceneChoice(val key: String, val values: List<String>, val labels: List<String>, val initial: Int) {
    data class Gate(val choice: SceneChoice, val value: String) {
        fun matches(state: JSONObject): Boolean {
            val selected = state.optString(choice.key)
            return value == if (selected in choice.values) selected else choice.values[choice.initial]
        }
    }

    fun control(): SceneControl {
        val title = if (key == "clock" && "24 小时" in labels) "时钟制式" else names[key] ?: key
        return SceneControl(key,title,SceneControl.Kind.CHOICE,initial,0,values.lastIndex,labels,values)
    }

    companion object {
        private val names = mapOf("timeofday" to "场景时段","time" to "场景时段","calendar" to "日期",
            "phone" to "手机","earphone" to "耳机","windowleft" to "左窗","windchimes" to "风铃",
            "bed" to "床铺","sunflare" to "镜头光斑","fence" to "围栏","electricwires" to "电线",
            "clouds" to "云层","clock" to "时钟","fireflyorsnow" to "飘落粒子","blends" to "色彩叠加")
        private val text = mapOf("automatic" to "自动","auto" to "自动","day" to "白天","dusk" to "黄昏",
            "night" to "夜晚","midnight" to "午夜","dawn" to "清晨","sunset" to "日落","real time" to "自动",
            "hide" to "隐藏","none" to "无","show" to "显示","no" to "原色","off" to "关闭",
            "black" to "黑色","white" to "白色","static" to "静止","dynamic" to "动态",
            "left only" to "仅左侧","right only" to "仅右侧","parallax" to "视差","mouse draggable" to "可拖动",
            "24h" to "24 小时","12h" to "12 小时","firefly" to "萤火虫","snow" to "雪花",
            "tint" to "染色","multiply" to "正片叠底","soft light" to "柔光","black & white" to "黑白")

        fun parse(key: String, property: JSONObject?): SceneChoice? {
            if (key.length !in 1..40 || key.startsWith("car_") || key.any { !it.isLetterOrDigit() && it != '_' }) return null
            if (property == null || property.optString("type") != "combo") return null
            val options = property.optJSONArray("options") ?: return null
            if (options.length() !in 2..16) return null
            val ids = mutableListOf<String>()
            val titles = mutableListOf<String>()
            for (i in 0 until options.length()) {
                val item = options.optJSONObject(i) ?: return null
                val id = item.optString("value")
                if (id.length !in 1..48 || id in ids || id.any { it.isISOControl() }) return null
                ids += id
                val name = item.optString("label").filterNot { it.isISOControl() }.trim().take(24)
                titles += text[name.lowercase()] ?: name.ifBlank { id.take(12) }
            }
            val index = ids.indexOf(property.optString("value"))
            if (index < 0) return null
            return SceneChoice(key,ids,titles,index)
        }
    }
}
