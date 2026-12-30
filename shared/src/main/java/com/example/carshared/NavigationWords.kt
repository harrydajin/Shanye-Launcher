package com.example.carshared

/** 两端共用整句匹配。收音端只缩短静音等待，最终文本留给桌面执行。 */
object NavigationWords {
    const val CONFIRM_ROUTE = "确认路线"
    val lights = setOf("还有几个红绿灯","前面还有几个红绿灯","还有多少个红绿灯","还有多少红绿灯","剩几个红绿灯","还有几个信号灯","全程还有几个红绿灯")
    val eta = setOf("几点能到","什么时候到","几点到","预计几点到","大概几点到","几点到达","预计几点到达","什么时候能到")
    val remaining = setOf("还有多久到","还要多久到","还要开多久","导航还有多久","还需要多久","还有多长时间到")
    val road = setOf("现在在哪条路上","现在是什么路","现在在哪条路","当前道路","现在走的哪条路")
    fun routeQuery(text: String) = text in lights || text in eta || text in remaining || text in road
    val confirmRoute = setOf(CONFIRM_ROUTE, "确定路线")
    val preselect = Regex("""(?:预选|标出|看看|看一下|看位置)(第?[一二两三四五六七八九十0-9](?:个|项|家|号)?)(?:的位置)?""")
    val route = Regex("""(?:帮我|给我|我想)?(?:看一下|看看|看|预览|显示|查看|展示|规划|算一下)(?:去)?(第?[一二两三四五六七八九十0-9](?:个|项|家|号)?)?(?:的)?(?:路线|线路|路径)""")
    val numberedPreview = Regex("""(?:预览)(第?[一二两三四五六七八九十0-9](?:个|项|家|号)?)""")

    // 同时接受“第一条路线”“第一个路线”和“路线一”。用整句匹配，避免否定、追问或附加动作触发切换。
    private const val pathVerb = "(?:请你?|麻烦你?)?(?:帮我|给我|我想|我要|我|就)?(?:选择|选|换成|换到|换|切换到|切换|切到|改成|改走|看看|走)?"
    private const val pathIndex = "([一二两三四五六七八九1-9])"
    private const val pathName = "(?:路线|线路|路径|方案)"
    private val indexFirst = Regex("""${pathVerb}第?$pathIndex(?:条(?:路|的?$pathName)?|(?:个|号)?的?$pathName)""")
    private val nameFirst = Regex("""$pathVerb${pathName}第?$pathIndex(?:号|条|个)?""")
    fun pathNumber(text: String): String? =
        (indexFirst.matchEntire(text) ?: nameFirst.matchEntire(text))?.groupValues?.get(1)

    val duration = Regex("""(?:这个|这里|这条路|这条路线|到这里|到那儿|到那里|到这个地方)?(?:开车|开过去|开车过去|过去|大概|大约)?(?:要|需要|得|要开|得开|开|还要|还有|大概要)?(?:多久|多长时间|多少分钟)(?:能到|到|呢)?""")
    fun shortPick(text: String): Boolean = text in confirmRoute || preselect.matches(text) ||
        route.matches(text) || numberedPreview.matches(text) || pathNumber(text) != null ||
        duration.matches(text) || text in setOf("就这个","选这个","这个离我多远","重新规划路线","走第一条","这个有多远")
    private val end = Regex("""(?:麻烦你|请你|请|帮我|给我|现在|马上|先|可以)*(?:把)?(?:取消|结束|退出|停止|关闭|终止|关掉|停掉|停下)(?:一下)?(?:当前的?|这次的?|本次的?|正在进行的)?(?:高德)?(?:路线导航|导航|路线引导|路线|引导)(?:了|一下|就行|可以吗)?""")
    private val reverse = Regex("""(?:请|帮我|给我|先)*(?:把)?(?:当前的?|这次的?)?(?:高德)?导航(?:给我)?(?:取消|结束|退出|关闭|关掉|停掉|停止)(?:了|一下)?""")
    fun stop(raw: String): Boolean {
        val s = SpokenControls.clean(raw)
        return end.matches(s) || reverse.matches(s) ||
            s in setOf("不用导航了", "不用再导航了", "不要导航了", "别导航了", "不导航了", "不要导航")
    }
}
