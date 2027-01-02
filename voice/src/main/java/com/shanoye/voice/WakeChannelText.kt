package com.shanoye.voice

internal fun detectorError(code: Int) = when (code) {
    18006 -> "请检查系统时间（18006）"
    18701 -> "网络不通，联网后自动重试（18701）"
    else -> "服务不可用（$code）"
}

/** 把当前监听引擎和另一条通道的故障分开，避免将扩展错误读作 Sherpa 启动失败。 */
internal fun wakeChannelText(name: String?, ready: Boolean, fallback: Boolean, reason: String): String {
    if (name == null) return if (fallback) "Sherpa" else "暂未监听"
    if (ready) return name
    val message = reason.ifBlank { "正在连接" }
    val detail = if (message.contains(name)) message else "$name $message"
    return if (fallback) "Sherpa 监听中\n$detail" else detail
}
