package com.example.carlauncher.nav

internal object NavCommands {
    fun stop(raw: String) = com.example.carshared.NavigationWords.stop(raw)
}

internal enum class NavEnd(val text: String) {
    SENT("正在为你结束导航"), DEMO("已结束导航演示"), IDLE("当前没有正在进行的导航"),
    OTHER_MAP("请在当前地图中结束导航"), FAILED("未能结束导航，请在高德地图中结束")
}
