package com.example.carshared

/** 只接受整句。短句终点与执行端共享用词，不能用包含关系确认出发。 */
object SpokenControls {
    const val GO = "确认出发"
    const val LATER = "5 秒后出发"
    const val ADDRESS = "查看地址"
    const val AGAIN = "重新查找"
    const val MAP = "用地图搜索"
    val confirm = setOf(GO, "确认", "确认导航", "走吧", "出发", "开始导航", "现在出发", "立即出发", "确定出发", "就去这里", "就是这里", "对就是这里")
    val countdown = setOf("五秒后出发", LATER.replace(" ", ""), "五秒后再出发", "开始倒计时")
    val address = setOf(ADDRESS, "看地址", "显示地址", "详细地址", "看看地址", "地址在哪", "收起地址")
    val search = setOf(AGAIN, "重搜", "重新搜索", "重试", "再搜一次")
    val map = setOf(MAP, "用高德搜索", "在地图上搜索")
    val cancel = setOf("取消","算了","取消导航","不用了","退出","退出语音","不去了","别去了","关闭","停止导航",
        "结束导航","取消选点","不要导航","取消这次导航","算了不用了","取消出发")
    val preview = setOf("看位置","看看位置","再看一下","再看一遍","显示位置","地图上看看","看一下位置","看地图")
    val next = setOf("下一个", "下一个地点", "下一家")
    val prev = setOf("上一个", "上一个地点", "上一家")
    val quick = setOf("暂停音乐","停止播放音乐","播放音乐","继续播放","继续播放音乐","下一首","上一首","切歌",
        "提高音量","降低音量","调高音量","调低音量","声音小一点","声音大一点","调大一点","调小一点",
        "把声音调小点","把声音调大点","把音量调小点","把音量调大点","静音","取消静音","恢复音量")
    private val noise = Regex("""[\s\p{P}]""")
    fun clean(text: String) = text.replace(noise, "").removePrefix("你好小野").removePrefix("小野")
        .let { if (it == "走吧") it else it.removeSuffix("吧") }
}
