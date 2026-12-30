package com.example.carlauncher.util

/**
 * 用户刚从桌面上点了应用。
 *
 * 开机守护需要把"自己冒到前台的自启应用"按回后台，但用户亲手点开的不该被按回 ——
 * 两者在系统看来是同一件事（都是某个包成了前台），只能靠这个时间戳区分。
 */
object UserLaunch {
    @Volatile
    private var at: Long = 0L

    @Volatile
    private var bootGuardTaken = false

    fun mark() {
        at = System.currentTimeMillis()
    }

    /** 最近的 [withinMs] 毫秒内有没有用户主动启动过应用 */
    fun recent(withinMs: Long): Boolean =
        System.currentTimeMillis() - at < withinMs

    /** 最后一次用户主动启动应用的时间戳（0 表示这个进程还一次没点过） */
    fun last(): Long = at

    /**
     * 开机守护只允许起一个。
     *
     * 以前每次 onCreate 都 new 一个线程，Activity 重建一次就多一个守护：
     * 老线程看到"用户点过"退场了，新线程的计时基准更晚，会把用户刚打开的
     * 应用又按回主页 —— 就是"我刚点开 QQ 音乐，它又给我切回桌面"。
     */
    fun claimBootGuard(): Boolean {
        if (bootGuardTaken) return false
        bootGuardTaken = true
        return true
    }
}
