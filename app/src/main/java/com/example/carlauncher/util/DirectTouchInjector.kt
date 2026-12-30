package com.example.carlauncher.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import java.lang.reflect.Method
import java.util.concurrent.ArrayBlockingQueue

/**
 * 进程内触摸注入（无 Root 标准路径）。
 *
 * 以前的触摸注入只有一条路：su 起一个 root 守护进程（[InputDaemon]），宿主把事件写进
 * root 进程的 stdin，再由它以 uid=0 调 InputManager.injectInputEvent。
 *
 * 但容器在内置能力检测通过（[ContainerProbe] 判为 STANDARD）的 ROM 上并不需要 Root：
 * 如果系统已经授予本应用 INJECT_EVENTS 权限，应用进程自己就能调 InputManager 注入，
 * 不需要 su、不需要 app_process、也不需要常驻 root 进程。
 *
 * 因此这里提供第二条注入通道：
 *   - 只在 INJECT_EVENTS 确实已授予、且 InputManager 反射初始化成功时可用；
 *   - 手势流走独立后台消费线程 + 有界队列，主线程只做一次入队，不阻塞 UI；
 *   - 队列满时优先丢最旧的 MOVE，保留最新手指位置，避免拖动延迟越滚越大；
 *   - 不可用时（普通未授权设备）直接返回 false，由上层回退到原有 Root 守护进程。
 */
object DirectTouchInjector {

    private const val TAG = "DirectTouch"
    private const val PERM_INJECT_EVENTS = "android.permission.INJECT_EVENTS"
    private const val SOURCE_TOUCHSCREEN = 4098

    @Volatile
    private var prepared = false

    @Volatile
    private var usable = false

    @Volatile
    private var inputManager: Any? = null

    @Volatile
    private var injectMethod: Method? = null

    @Volatile
    private var motionSetDisplayId: Method? = null

    @Volatile
    private var keySetDisplayId: Method? = null

    @Volatile
    private var workerStarted = false

    @Volatile
    private var legacyDownTime = 0L

    private val q = ArrayBlockingQueue<Cmd>(256)

    fun init(ctx: Context) {
        // 只为提前把 ApplicationContext 准备好，真正初始化放在 prepare() 的后台线程
        appContext = ctx.applicationContext
    }

    @Volatile
    private var appContext: Context? = null

    /**
     * 后台调用：检查权限并初始化 InputManager 反射句柄。
     * 从未授予 INJECT_EVENTS 的设备上会很快返回，不会触发 su，也不会启动任何进程。
     */
    fun prepare(ctx: Context? = appContext) {
        val app = ctx?.applicationContext ?: return
        init(app)
        if (prepared) return
        synchronized(this) {
            if (prepared) return
            prepared = true
            val granted = app.checkSelfPermission(PERM_INJECT_EVENTS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                Log.i(TAG, "未授予 INJECT_EVENTS，进程内注入不可用，使用 Root 注入通道")
                return
            }
            try {
                relaxHiddenApi()
                val imCls = Class.forName("android.hardware.input.InputManager")
                val im = imCls.getMethod("getInstance").invoke(null)
                val inject = imCls.getMethod(
                    "injectInputEvent",
                    InputEvent::class.java,
                    Int::class.javaPrimitiveType
                )
                val mSet = runCatching {
                    MotionEvent::class.java.getMethod(
                        "setDisplayId",
                        Int::class.javaPrimitiveType
                    )
                }.getOrNull()
                val kSet = runCatching {
                    KeyEvent::class.java.getMethod(
                        "setDisplayId",
                        Int::class.javaPrimitiveType
                    )
                }.getOrNull()
                if (im == null || mSet == null) {
                    throw IllegalStateException("InputManager 或 MotionEvent.setDisplayId 不可用")
                }
                inputManager = im
                injectMethod = inject
                motionSetDisplayId = mSet
                keySetDisplayId = kSet
                usable = true
                startWorker()
                Log.i(TAG, "进程内触摸注入已就绪（无需 Root）")
            } catch (t: Throwable) {
                usable = false
                Log.w(TAG, "进程内触摸注入初始化失败，回退 Root 通道：${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }

    fun isUsable(): Boolean = usable

    /**
     * 当前设备是否已被判定为“无需 Root 的标准容器”。
     * TouchQueue 用它决定：标准路径下即使 DirectTouchInjector 还没准备好，
     * 也不能偷偷回退到 RootShell（否则会触发一次 su 授权框）。
     */
    fun isStandardWithoutRoot(): Boolean =
        appContext?.let { ContainerProbe.isStandard(it) } == true

    /**
     * 绕过 Android P+ 对隐藏 API 的反射限制，便于访问 InputManager.injectInputEvent
     * 和 MotionEvent.setDisplayId。失败也没关系：系统应用/平台签名应用本身可能已被豁免，
     * 后面仍会直接尝试反射。
     */
    private fun relaxHiddenApi() {
        runCatching {
            val forName = Class::class.java.getDeclaredMethod("forName", String::class.java)
            val getDeclaredMethod = Class::class.java.getDeclaredMethod(
                "getDeclaredMethod",
                String::class.java,
                arrayOf<Class<*>>().javaClass
            )
            val vmRuntimeCls = forName.invoke(null, "dalvik.system.VMRuntime") as Class<*>
            val stringArrayClass = java.lang.reflect.Array
                .newInstance(String::class.java, 0).javaClass
            val setExemptions = getDeclaredMethod.invoke(
                null,
                vmRuntimeCls,
                "setHiddenApiExemptions",
                arrayOf<Class<*>>(stringArrayClass)
            ) as Method
            val vmRuntime = vmRuntimeCls.getMethod("getRuntime").invoke(null)
            val exemptions: Array<String> = arrayOf(
                "Landroid/view/",
                "Landroid/hardware/input/"
            )
            setExemptions.invoke(vmRuntime, exemptions as Any)
        }.onFailure {
            Log.i(TAG, "隐藏 API 豁免未生效，继续尝试直接反射：${it.message}")
        }
    }

    /**
     * 给一帧多点触摸。返回 false 表示进程内注入不可用，调用方应走 Root 守护进程/合成 tap。
     */
    fun pointerStream(
        displayId: Int,
        action: Int,
        downTime: Long,
        eventTime: Long,
        ids: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ): Boolean {
        if (!usable) return false
        val n = ids.size
        if (n <= 0 || xs.size < n || ys.size < n) return false
        return offer(
            Cmd.Stream(
                displayId = displayId,
                action = action,
                downTime = downTime,
                eventTime = eventTime,
                ids = ids.copyOf(n),
                xs = xs.copyOf(n),
                ys = ys.copyOf(n)
            )
        )
    }

    /** 单个点击（给 warmFocus / 按键焦点回主屏这类场景用） */
    fun tap(displayId: Int, x: Int, y: Int): Boolean {
        if (!usable) return false
        return offer(Cmd.Tap(displayId, x.toFloat(), y.toFloat()))
    }

    /**
     * 兼容老协议文本（TouchQueue 的 D/M/U/T/S/K）。
     * 返回 true 表示已接管入队；false 交给调用方走 RootShell。
     */
    fun injectLegacyLine(line: String): Boolean {
        if (!usable) return false
        val p = line.trim().split(" ")
        val op = p.getOrNull(0) ?: return false
        return when (op) {
            "D", "M", "U" -> {
                if (p.size < 4) return false
                val d = p[1].toIntOrNull() ?: return false
                val x = p[2].toFloatOrNull() ?: return false
                val y = p[3].toFloatOrNull() ?: return false
                val action = when (op) {
                    "D" -> MotionEvent.ACTION_DOWN
                    "M" -> MotionEvent.ACTION_MOVE
                    else -> MotionEvent.ACTION_UP
                }
                offer(Cmd.Motion(d, action, x, y))
            }
            "T" -> {
                if (p.size < 4) return false
                val d = p[1].toIntOrNull() ?: return false
                val x = p[2].toFloatOrNull() ?: return false
                val y = p[3].toFloatOrNull() ?: return false
                offer(Cmd.Tap(d, x, y))
            }
            "S" -> {
                if (p.size < 7) return false
                val d = p[1].toIntOrNull() ?: return false
                val x1 = p[2].toFloatOrNull() ?: return false
                val y1 = p[3].toFloatOrNull() ?: return false
                val x2 = p[4].toFloatOrNull() ?: return false
                val y2 = p[5].toFloatOrNull() ?: return false
                val ms = p[6].toIntOrNull() ?: return false
                offer(Cmd.Swipe(d, x1, y1, x2, y2, ms))
            }
            "K" -> {
                if (p.size < 3) return false
                if (keySetDisplayId == null) return false
                val d = p[1].toIntOrNull() ?: return false
                val k = p[2].toIntOrNull() ?: return false
                offer(Cmd.Key(d, k))
            }
            else -> false
        }
    }

    private fun offer(c: Cmd): Boolean {
        if (q.offer(c)) return true
        // 满了优先丢最旧的 MOVE，保留最新手指位置；实在没有 MOVE 才丢队头
        val it = q.iterator()
        var removed = false
        while (it.hasNext()) {
            val e = it.next()
            val isMove = when (e) {
                is Cmd.Stream -> (e.action and MotionEvent.ACTION_MASK) == MotionEvent.ACTION_MOVE
                is Cmd.Motion -> e.action == MotionEvent.ACTION_MOVE
                else -> false
            }
            if (isMove) {
                it.remove()
                removed = true
                break
            }
        }
        if (!removed) q.poll()
        return q.offer(c)
    }

    private fun startWorker() {
        synchronized(this) {
            if (workerStarted) return
            workerStarted = true
        }
        Thread({
            while (true) {
                val c = try {
                    q.take()
                } catch (_: InterruptedException) {
                    continue
                }
                try {
                    when (c) {
                        is Cmd.Stream -> injectFrame(
                            c.displayId, c.action, c.downTime, c.eventTime,
                            c.ids, c.xs, c.ys
                        )
                        is Cmd.Motion -> injectLegacyMotion(c.displayId, c.action, c.x, c.y)
                        is Cmd.Tap -> injectTap(c.displayId, c.x, c.y)
                        is Cmd.Swipe -> injectSwipe(c.displayId, c.x1, c.y1, c.x2, c.y2, c.ms)
                        is Cmd.Key -> injectKey(c.displayId, c.keyCode)
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "注入失败 ${c.javaClass.simpleName}: ${t.javaClass.simpleName}: ${t.message}")
                }
            }
        }, "direct-touch").apply { isDaemon = true }.start()
    }

    private fun injectFrame(
        displayId: Int,
        action: Int,
        downTime: Long,
        eventTime: Long,
        ids: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ) {
        val n = ids.size
        val props = Array(n) { i ->
            MotionEvent.PointerProperties().apply {
                id = ids[i]
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(n) { i ->
            MotionEvent.PointerCoords().apply {
                x = xs[i]
                y = ys[i]
                pressure = 1f
                size = 1f
            }
        }
        val ev = MotionEvent.obtain(
            downTime, eventTime, action, n, props, coords,
            0, 0, 1f, 1f, 0, 0, SOURCE_TOUCHSCREEN, 0
        )
        try {
            motionSetDisplayId?.invoke(ev, displayId)
            injectMethod?.invoke(inputManager, ev, 1)
        } finally {
            ev.recycle()
        }
    }

    private fun injectLegacyMotion(displayId: Int, action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN || legacyDownTime == 0L) {
            legacyDownTime = now
        }
        val dt = if (action == MotionEvent.ACTION_DOWN) now else legacyDownTime
        injectFrame(
            displayId, action, dt, now,
            intArrayOf(0), floatArrayOf(x), floatArrayOf(y)
        )
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            legacyDownTime = 0L
        }
    }

    private fun injectTap(displayId: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        injectFrame(
            displayId, MotionEvent.ACTION_DOWN, now, now,
            intArrayOf(0), floatArrayOf(x), floatArrayOf(y)
        )
        val upAt = SystemClock.uptimeMillis()
        injectFrame(
            displayId, MotionEvent.ACTION_UP, now, upAt,
            intArrayOf(0), floatArrayOf(x), floatArrayOf(y)
        )
    }

    private fun injectSwipe(
        displayId: Int,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        ms: Int
    ) {
        val duration = ms.coerceIn(40, 3000)
        val down = SystemClock.uptimeMillis()
        injectFrame(
            displayId, MotionEvent.ACTION_DOWN, down, down,
            intArrayOf(0), floatArrayOf(x1), floatArrayOf(y1)
        )
        val steps = ((duration + 15) / 16).coerceIn(4, 40)
        val stepMs = (duration / steps).coerceAtLeast(4).toLong()
        for (i in 1..steps) {
            SystemClock.sleep(stepMs)
            val f = i.toFloat() / steps
            val x = x1 + (x2 - x1) * f
            val y = y1 + (y2 - y1) * f
            val t = SystemClock.uptimeMillis()
            val action = if (i == steps) MotionEvent.ACTION_UP else MotionEvent.ACTION_MOVE
            injectFrame(
                displayId, action, down, t,
                intArrayOf(0), floatArrayOf(x), floatArrayOf(y)
            )
        }
    }

    private fun injectKey(displayId: Int, keyCode: Int) {
        val setter = keySetDisplayId ?: return
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
        val up = KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0)
        down.source = InputDevice.SOURCE_KEYBOARD
        up.source = InputDevice.SOURCE_KEYBOARD
        try {
            setter.invoke(down, displayId)
            setter.invoke(up, displayId)
            injectMethod?.invoke(inputManager, down, 1)
            injectMethod?.invoke(inputManager, up, 1)
        } catch (t: Throwable) {
            Log.w(TAG, "按键注入失败 key=$keyCode display=$displayId: ${t.message}")
        }
    }

    private sealed class Cmd {
        data class Stream(
            val displayId: Int,
            val action: Int,
            val downTime: Long,
            val eventTime: Long,
            val ids: IntArray,
            val xs: FloatArray,
            val ys: FloatArray
        ) : Cmd()

        data class Motion(
            val displayId: Int,
            val action: Int,
            val x: Float,
            val y: Float
        ) : Cmd()

        data class Tap(val displayId: Int, val x: Float, val y: Float) : Cmd()

        data class Swipe(
            val displayId: Int,
            val x1: Float,
            val y1: Float,
            val x2: Float,
            val y2: Float,
            val ms: Int
        ) : Cmd()

        data class Key(val displayId: Int, val keyCode: Int) : Cmd()
    }
}