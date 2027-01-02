package com.example.carlauncher.window

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager.LayoutParams
import com.example.carlauncher.util.RootShell
import com.example.carlauncher.data.AppRepository
import java.lang.ref.WeakReference

/** A separate task only for creating a stack. Never borrow Settings or another user activity. */
class WindowSeedActivity : Activity() {
    private val token get() = intent.getStringExtra("window_seed")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE)
        if (token == null || token != expected) {
            finishAndRemoveTask()
            return
        }
        active = WeakReference(this)
        main.postDelayed({ if (!isDestroyed && !isFinishing) finishAndRemoveTask() }, 12000)
    }

    companion object {
        private val main = Handler(Looper.getMainLooper())
        private var active: WeakReference<WindowSeedActivity>? = null
        @Volatile internal var expected: String? = null

        internal fun release(token: String) {
            if (expected == token) expected = null
            main.post {
                active?.get()?.takeIf { it.token == token && !it.isFinishing && !it.isDestroyed }
                    ?.finishAndRemoveTask()
            }
        }
    }
}

@Suppress("DEPRECATION")
internal fun Context.windowSpace(): WindowSpace {
    val metrics = DisplayMetrics()
    getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.getRealMetrics(metrics)
    return WindowSpace(metrics.widthPixels, metrics.heightPixels, metrics.density)
}

internal class WindowBridge(private val context: Context) : WindowPort {
    private var token: String? = null

    @Suppress("DEPRECATION")
    fun resolve(pkg: String): WindowApp {
        val pm = context.packageManager
        val component = AppRepository.launchIntent(context, pkg)?.component
            ?: throw WindowFailure("应用已卸载或没有启动入口")
        val activity = pm.getActivityInfo(component, 0)
        if (pkg == context.packageName || component.packageName != pkg || !activity.exported ||
            !activity.enabled || !activity.applicationInfo.enabled ||
            (activity.permission != null && context.checkSelfPermission(activity.permission) != PackageManager.PERMISSION_GRANTED))
            throw WindowFailure("该应用不支持从桌面打开独立窗口")
        if (!runCatching { SplitSupport.supports(context, activity) }.getOrDefault(false))
            throw WindowFailure("该应用未声明支持多窗口，请使用全屏")
        val layout = activity.windowLayout ?: activity.targetActivity?.let {
            pm.getActivityInfo(android.content.ComponentName(pkg, it), 0).windowLayout
        }
        return WindowApp(pkg, component.className, WindowMinimum(
            (layout?.minWidth ?: 0).coerceAtLeast(0), (layout?.minHeight ?: 0).coerceAtLeast(0)))
    }

    private fun query(script: String): String =
        RootShell.execFast(script, 3200) ?: throw WindowFailure("系统窗口服务未响应，请检查 Root 授权")

    override fun snapshot(): WindowState {
        val state = WindowState.parse(query("am stack list 2>/dev/null"))
        if (state.tasks.isEmpty() || state.tasks.none { it.mode.isNotBlank() })
            throw WindowFailure("当前系统无法读取窗口状态，请使用全屏或音乐画中画")
        return state
    }

    fun check(split: Boolean) {
        if (query("id -u").trim() != "0") throw WindowFailure("窗口操作需要桌面的 Root 授权")
        if (split && query("am supports-split-screen-multi-window").trim() == "false")
            throw WindowFailure("当前系统未启用分屏")
        if (!split && !context.packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)
            && query("settings get global enable_freeform_support").trim() != "1")
            throw WindowFailure("当前系统未启用自由窗口，可使用音乐画中画")
    }

    override fun execute(command: String) {
        val result = query("$command 2>&1")
        if (listOf("Error:", "Exception", "Permission Denial", "Unknown command", "Security exception")
                .any { result.contains(it, ignoreCase = true) })
            throw WindowFailure("系统拒绝了窗口操作，请检查应用兼容性")
    }

    override fun openSecondary(app: WindowApp) {
        if (app != SplitChooserActivity.entry(context)) return super.openSecondary(app)
        val secondary = snapshot().splitRoots[WindowTask.SECONDARY] ?: return super.openSecondary(app)
        // LAUNCH_ADJACENT puts an activity started from the launcher in the primary pane on
        // Android 11. Start a normal task and verify the organizer actually put it on the right.
        try {
            context.startActivity(Intent(context, SplitChooserActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            throw WindowFailure("系统不允许显示分屏选项")
        }
        repeat(10) {
            waitForChange()
            val state = snapshot()
            val own = state.tasks.singleOrNull { it.pkg == app.pkg && it.cls == app.cls && it.shown }
                ?: return@repeat
            if (own.mode == WindowTask.PRIMARY && state.splitRoots[WindowTask.SECONDARY] == secondary)
                execute("am stack move-task ${own.id} $secondary true")
            return
        }
    }

    override fun dismissChooser() {
        Handler(Looper.getMainLooper()).post { SplitChooserActivity.close() }
        waitForChange()
    }

    override fun seed(mode: Int): Int {
        require(mode in 3..5)
        val known = snapshot().tasks.map { it.id }.toSet()
        val kind = when (mode) {
            3 -> WindowTask.PRIMARY
            4 -> WindowTask.SECONDARY
            else -> WindowTask.FREE
        }
        val id = SystemClock.elapsedRealtimeNanos().toString()
        val cls = WindowSeedActivity::class.java.name
        token = id
        WindowSeedActivity.expected = id
        execute("am start --windowingMode $mode -f 0x18000000 -n '${context.packageName}/$cls' --es window_seed $id")
        repeat(10) {
            waitForChange()
            val seed = snapshot().tasks.firstOrNull {
                it.id !in known && it.cls == cls && it.pkg == context.packageName && it.mode == kind
            }
            if (seed != null) return seed.stack
        }
        throw WindowFailure("系统不支持创建所需窗口，当前应用已保留")
    }

    override fun releaseSeed() {
        val id = token ?: return
        token = null
        WindowSeedActivity.release(id)
        waitForChange()
    }

    override fun waitForChange() = SystemClock.sleep(145)
}
