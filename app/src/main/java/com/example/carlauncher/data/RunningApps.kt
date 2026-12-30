package com.example.carlauncher.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.widget.Toast
import androidx.compose.runtime.mutableStateListOf
import com.example.carlauncher.util.RootShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 正在跑的应用（底栏"运行栏"的数据源）。
 *
 * 只记包名，最近打开的在最左。关掉一个应用 = `am force-stop` + 从这张表里划掉，
 * 顺带把它占着的容器格子收掉 —— 否则运行栏里没了、屏幕上还留着画面。
 */
object RunningApps {

    /** 最多留这么多个：车机屏幕就那么大，再多也点不过来 */
    private const val MAX = 8

    val list = mutableStateListOf<String>()

    /**
     * 这一轮里被"结束"掉的包名。
     *
     * `am force-stop` 只杀进程，系统最近任务里的那条记录还留着，
     * 运行中面板每 3 秒重扫一次就会把它又捞回来 —— 用户刚按了结束，图标马上复活，
     * 看着就像没杀掉。所以这里单独记一笔，用户下次再从桌面启动它时再放行。
     */
    val killed = mutableStateListOf<String>()

    fun note(pkg: String) {
        if (pkg.isBlank()) return
        forgetStop(pkg)
        killed.remove(pkg)
        list.remove(pkg)
        list.add(0, pkg)
        while (list.size > MAX) list.removeAt(list.size - 1)
    }

    fun remove(pkg: String) {
        list.remove(pkg)
    }

    private val operations = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pending = mutableMapOf<String, Any>()
    val stopping = mutableStateListOf<String>()
    val exiting = mutableStateListOf<String>()

    /** 独立于面板生命周期。重新打开同一应用后，迟到的停止结果不能再移除它。 */
    fun close(ctx: Context, pkg: String, label: String) {
        val app = ctx.applicationContext
        if (pkg in pending || !StopCheck.allowed(pkg, app.packageName)) return
        val token = Any()
        pending[pkg] = token
        stopping.add(pkg)
        operations.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val output = RootShell.execFast(
                            "if [ $(id -u) != 0 ]; then echo NO_PRIVILEGE; " +
                                "elif am force-stop --user current $pkg; then echo STOP_SENT; else echo STOP_FAILED; fi",
                            3500
                        )
                        StopCheck.verify(output) {
                            val info = app.packageManager.getApplicationInfo(pkg, 0)
                            (info.flags and ApplicationInfo.FLAG_STOPPED) != 0
                        }
                    }.getOrDefault(StopCheck.Result.UNKNOWN)
                }
                if (pending[pkg] !== token) return@launch
                if (result != StopCheck.Result.STOPPED) {
                    Toast.makeText(app, result.message, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                exiting.add(pkg)
                delay(190)
                if (pending[pkg] !== token) return@launch
                remove(pkg)
                if (pkg !in killed) killed.add(pkg)
                if (AppPanes.secondary.value == pkg) AppPanes.closeSplit()
                if (AppPanes.primary.value == pkg) AppPanes.close()
                if (AppPanes.freeformApp.value == pkg) AppPanes.clearFreeform()
                Toast.makeText(app, "已结束「$label」", Toast.LENGTH_SHORT).show()
            } finally {
                if (pending[pkg] === token) forgetStop(pkg)
            }
        }
    }

    private fun forgetStop(pkg: String) {
        pending.remove(pkg)
        stopping.remove(pkg)
        exiting.remove(pkg)
    }
}
