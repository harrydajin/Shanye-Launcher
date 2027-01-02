package com.shanoye.voice

/** 生命周期由服务主线程推进，识别线程只读当前编号。 */
internal class ListenTurns {
    private var sequence = 0L
    @Volatile private var active: Long? = null
    val hasActive get() = active != null

    fun begin(): Long? {
        if (active != null) return null
        val id = ++sequence
        active = id
        return id
    }

    fun current(id: Long) = id == active

    fun finish(id: Long): Boolean {
        if (!current(id)) return false
        active = null
        return true
    }

    fun cancel() {
        active = null
    }
}
