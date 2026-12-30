package com.example.carlauncher.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.data.SplitApp
import com.example.carlauncher.data.SplitApps
import com.example.carlauncher.music.MusicEngine
import com.example.carlauncher.theme.CarTheme
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.util.ContainerProbe
import com.example.carlauncher.util.RootShell
import com.example.carlauncher.util.InputDaemon
import com.example.carlauncher.util.PerfMeter
import com.example.carlauncher.util.TouchQueue
import com.example.carlauncher.util.VirtualPane
import com.shanoye.uikit.AppGrid
import com.shanoye.uikit.AppGridItem
import com.shanoye.uikit.AppGridStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * 真分屏页：左右各一块虚拟屏，各跑一个由用户选定的应用。
 *
 * 系统 split-screen 在这台车机上关死了（config_supportsSplitScreenMultiWindow
 * = false，am stack 永远是 single fullscreen），所以只能自己造屏：
 * 两块 VirtualDisplay，各自挂一个 SurfaceView，左侧启动 A、右侧启动 B，
 * 触摸按 displayId 反向注入。整页在系统看来只是一个全屏 Activity。
 *
 * ── 为什么是 SurfaceView，不是 TextureView ──
 * TextureView 的内容必须先合成进宿主窗口的 buffer，再由 GPU 采样画一帧到
 * 窗口上，等于每帧多一次全屏纹理拷贝，宿主 RenderThread 也逃不掉；上层
 * 有别的 View 时还会连带重绘。SurfaceView 有独立的 BLAST layer，由
 * SurfaceFlinger 直接合成，HWC 还能把它当 overlay，省电、省带宽、帧率更稳。
 * AOSP 官方文档的原话也是"能 SurfaceView 就 SurfaceView"。
 * （坑：SurfaceView 在 Compose 里一旦和上层内容重叠就可能把对方盖住，
 *  所以这里的布局刻意做到"零重叠"——所有 Compose 控件都在 SurfaceView
 *  的矩形之外，选应用面板走独立 Dialog 窗口。）
 *
 * ── 为什么那里要留一条中缝 ──
 * 跟随比亚迪 DiLink 的三七分屏：左导航右音乐，中间可拖，右下角一键互换。
 */
class VirtualSplitActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PKG = "vp_pkg"
        const val EXTRA_CLS = "vp_cls"
        const val EXTRA_LABEL = "vp_label"

        /** 单屏容器模式：只跑一个应用，下面是功能栏 */
        const val EXTRA_SINGLE = "vp_single"

        @Volatile
        var alive: Boolean = false
    }

    /** 建屏、am start 这类会 fork 的动作串行执行，避免并发抢 su */
    // 两路并发：左右两屏各自要 fork 一次 am 启动应用，串行的话打开时间直接翻倍
    private val worker = Executors.newFixedThreadPool(2)

    private val dpi by lazy { resources.displayMetrics.densityDpi }

    /** 一块虚拟屏 + 承载它的 View + 触摸状态 */
    inner class Side(val left: Boolean) {
        var session: VirtualPane.Session? = null
        var surface: Surface? = null
        var view: SurfaceView? = null
        var cls: String? = null
        var label: String = ""

        /**
         * 绑定的包名要用 State 存。
         *
         * 格子是常驻的：没绑应用时显示"点这里选"，绑了才长出 SurfaceView。
         * 这个切换必须能触发重组，否则选完应用界面不动 —— 用户看到的还是
         * 那块"＋ 点这里选应用"，以为没生效。
         */
        val pkgState = mutableStateOf("")

        var pkg: String
            get() = pkgState.value
            set(v) {
                pkgState.value = v
            }

        val status = mutableStateOf("")
        val displayId = mutableStateOf(-1)

        var downX = 0f
        var downY = 0f
        var downT = 0L
        var lastX = 0
        var lastY = 0
        var lastT = 0L
        var moved = false
    }

    private val left = Side(true)
    private val right = Side(false)

    /**
     * 最近一次"点绑定"启动的是谁、什么时候。
     *
     * reclaim 靠它区分两种抢前台：用户刚点的那个应用被系统弹回主屏
     * （要放行、要提示），和别的东西偷偷抢前台（要收掉）。
     */
    private var bindPkg = ""
    private var bindAt = 0L

    /**
     * 累计收到多少次手指按下（只看有没有进到这个页面）。
     *
     * 触摸不动的时候，第一件要分清的事是"根本没收到手指"还是"收到了但没投出去"。
     * 这个数字只增不减，点一下涨一，界面上一眼能看出来走的是哪种情况。
     */
    private val touchTick = mutableStateOf(0)

    /** 正在为哪一侧挑应用，null 表示选择器没开 */
    private val pickFor = mutableStateOf<Side?>(null)

    /** 左屏占剩余宽度的比例，默认 0.7 = 三七分屏 */
    private val ratio = mutableStateOf(0.70f)

    /**
     * 由桌面点应用图标直入容器。只影响一件事：容器里起不来时要不要回退
     * 到普通全屏启动。桌面直入时应该回退（用户只是想打开这个应用），
     * 从"分屏"键进来时不该回退（用户要的就是分屏页）。
     */
    private val single = mutableStateOf(false)

    /**
     * 容器里放几块屏：1 = 单应用，2 = 容器内分屏。
     *
     * 这是把"容器"和"分屏"合成一个界面的关键 —— 以前是两个页面互斥：
     * 分屏页能放两个但要从桌面专门点"分屏"进来，容器页不遮挡却只能放一个。
     * 现在同一页里 1↔2 随时切，底栏始终在最下面那条。
     */
    private val paneCount = mutableStateOf(2)

    /** 当前聚焦的一侧，返回键注入给它（点哪半边就是哪半边） */
    private val activeSide = mutableStateOf<Side?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alive = true
        PerfMeter.start()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        ratio.value = Prefs.splitRatio(this)
        single.value = intent.getBooleanExtra(EXTRA_SINGLE, false)
        // 骨架沿用用户上次的选择：他要是把分屏合起来了，下次进来就该还是单格。
        // 之前这里写死 2，等于每次点应用都强行摊开两格 —— 用户刚合上又要合一次。
        paneCount.value = Prefs.containerPanes(this)

        // 左格：这次点名的应用优先（从桌面点图标进来的就是它），
        // 其次上次绑的，都没有就空着 —— 空格子会显示"点这里绑定"，等用户自己选。
        // 不默认塞高德：那样用户看不到"绑定"这一步，还以为格子是写死的。
        left.pkg = intent.getStringExtra(EXTRA_PKG) ?: Prefs.splitLeft(this).orEmpty()
        left.cls = intent.getStringExtra(EXTRA_CLS)
        left.label = intent.getStringExtra(EXTRA_LABEL)
            ?: if (left.pkg.isBlank()) "" else appLabel(left.pkg)

        // 右格：上次绑的，没有就空着
        right.pkg = Prefs.splitRight(this).orEmpty()
        right.label = if (right.pkg.isBlank()) "" else appLabel(right.pkg)

        // 预热：常用 shell 兜底（注入器那条路已移除，触摸改走常驻守护进程）
        // 标准容器/尚未完成检测时绝不主动发 su 预热
        val capState = ContainerProbe.rawState(this)
        if (capState == ContainerProbe.STATE_ROOT_REQUIRED ||
            capState == ContainerProbe.STATE_ROOT_READY ||
            RootShell.isKnownRooted()
        ) {
            worker.execute {
                runCatching { RootShell.fire("true") }
            }
        }

        // 顺手把"这台机器上别人是怎么做的"证据抓一份出来（只做一次）
        runCatching { exportDiagOnce() }

        setContent {
            CarTheme { Pane() }
        }
    }

    /**
     * 一次性导出诊断材料到 /sdcard/Download/CarCC。
     *
     * 目的很具体：想知道原厂桌面首页那个高德悬浮窗到底怎么实现的。这件事
     * 不用猜，三种做法在系统里留下的痕迹完全不同：
     *   - 虚拟屏嵌进来的  → dumpsys display 里有一块 owner 是它的 VirtualDisplay
     *   - Presentation/子窗口 → dumpsys window 里能看到窗口类型和 parent
     *   - 画中画         → dumpsys activity 里有 pip 记录
     * 顺手把 HOME 那个 apk 本体也复制出来，真要拆的时候不用再跑一趟。
     */
    private fun exportDiagOnce() {
        // 诊断导出依赖 Root dumpsys/复制系统 APK；标准/未检测容器跳过，避免偷偷触发 su
        val st = ContainerProbe.rawState(this)
        if ((st == ContainerProbe.STATE_STANDARD || st == ContainerProbe.STATE_UNKNOWN) &&
            !RootShell.isKnownRooted()
        ) return
        // 不能写 /sdcard：这台车机上没有这个符号链接，能看到的只有
        // /storage/emulated/0。直接写它的 Download 下，文件管理器才找得到。
        val dir = "/storage/emulated/0/Download/CarCC"
        worker.execute {
            val marker = "$dir/home.txt"
            val done = RootShell.exec("[ -f $marker ] && echo yes", 8)?.contains("yes") == true
            if (!done) exportDiag(dir, marker)
        }
    }


    private fun exportDiag(dir: String, marker: String) {
        runCatching {
            RootShell.exec("mkdir -p $dir", 12)
            RootShell.exec("dumpsys display > $dir/display.txt 2>&1", 30)
            RootShell.exec("dumpsys window windows > $dir/window.txt 2>&1", 30)
            RootShell.exec("dumpsys activity activities > $dir/activity.txt 2>&1", 30)
            // 这几份是查触摸的关键：dumpsys input 里能看到 InputDispatcher
            // 到底认不认得这块虚拟屏、它上面的窗口有没有拿到 input focus。
            // 如果那里压根没有我们的 displayId，那不管怎么注入都进不去 ——
            // 那就不是参数问题，是这条路在这台 ROM 上被切断了。
            RootShell.exec("dumpsys input > $dir/input.txt 2>&1", 30)

            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val pkg = packageManager.resolveActivity(home, 0)?.activityInfo?.packageName.orEmpty()
            val apk = runCatching {
                if (pkg.isBlank()) "" else packageManager.getApplicationInfo(pkg, 0).sourceDir
            }.getOrDefault("")

            RootShell.exec("printf '%s\\n%s\\n' '$pkg' '$apk' > $marker", 12)
            if (apk.isNotBlank()) {
                RootShell.exec("cp -f '$apk' '$dir/home.apk'; chmod 644 '$dir/home.apk'", 40)
            }
            runOnUiThread {
                runCatching {
                    Toast.makeText(this, "诊断已导出到 $dir", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        // 页面被切走时某侧可能还停在"手指按下"（拖地图时来了电话/弹窗）。
        // 补一个 UP 收尾，否则目标应用一直以为手指没抬，后面的点击全乱。
        listOf(left, right).forEach { s ->
            val id = s.displayId.value
            if (id >= 0 && s.downT > 0) runCatching { VirtualPane.up(id, s.lastX, s.lastY) }
            s.downT = 0L
        }
        reclaimIfForcedFullscreen()
    }

    /**
     * 容器页被切到后台时查一次：抢走前台的是不是刚绑定的那个应用。
     *
     * 是的话就说明系统没把它放进虚拟屏，而是照常启动到了主屏 —— 用户看到的
     * 就是"一点绑定，应用立刻全屏，容器没了"。这里把它收掉、把容器页拉回来、
     * 在界面上写清楚原因，而不是让用户对着一屏不属于容器的东西发呆。
     *
     * 只在"前台恰好是容器里绑定的那个包"时才动作，所以按 Home 去桌面、
     * 或者自己切别的应用，都不会被误伤。
     */
    private fun reclaimIfForcedFullscreen() {
        if (isFinishing || isDestroyed) return
        val pkgs = listOfNotNull(
            left.pkg.takeIf { it.isNotBlank() },
            right.pkg.takeIf { it.isNotBlank() }
        )
        if (pkgs.isEmpty()) return
        Thread {
            // 等一下再查：应用刚被要求进虚拟屏的那一两秒里，task 还没建好，
            // 这时去问必然问不出东西。
            Thread.sleep(1500)
            if (isFinishing || isDestroyed) return@Thread

            // 判据换成"它的 task 到底挂在哪块屏"，不再看 mResumedActivity：
            // 多 display 时那句会出现好几行，grep -m1 拿到的常常是虚拟屏上那一行，
            // 于是应用明明好好地待在格子里，也被当成"全屏占住主屏"给杀了。
            val stray = pkgs.firstOrNull { p ->
                val where = VirtualPane.whereIs(p)
                // 有 task 却一个都不在本格所在的屏上 → 才是真跑主屏去了。
                // where 为空表示它根本没起来，不该动它。
                where.isNotBlank() && !VirtualPane.isOn(where, llId(p))
            } ?: return@Thread

            val where = VirtualPane.whereIs(stray)

            // 刚点绑定就被弹回主屏 —— 这是"应用自己锁死全屏"的典型情形。
            //
            // 这时候**不要**把它杀掉再拉回容器页：用户点的就是这个应用，
            // 闪一下又消失、桌面自己弹回来，看起来就是"点了没反应还更糟"。
            // 让它留在主屏，界面上说清楚"这个应用进不了格子"，同时记进
            // 黑名单，下次在应用列表里直接标红、点不下去。
            val justBound = stray == bindPkg &&
                android.os.SystemClock.elapsedRealtime() - bindAt < 15_000L
            if (justBound) {
                Prefs.markSplitBad(this, stray, true)
                val side = if (left.pkg == stray) left else right
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        side.status.value =
                            "${labelOf(stray)} 不支持放进格子，已在主屏打开"
                    }
                }
                return@Thread
            }

            com.example.carlauncher.util.PaneShell.forceStop(this, stray)
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    // 页面已经没了，不用管
                } else {
                    val side = if (left.pkg == stray) left else right
                    side.status.value =
                        "「$stray」没进容器（落在 displayId=${where.ifBlank { "0" }}），已收回"
                    runCatching {
                        startActivity(
                            Intent(this, VirtualSplitActivity::class.java)
                                .addFlags(
                                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                                )
                        )
                    }
                }
            }
        }.apply { isDaemon = true; name = "reclaim-check" }.start()
    }

    /** 这个包该待在哪块屏：左格还是右格 */
    private fun llId(pkg: String): Int =
        (if (left.pkg == pkg) left else right).session?.display?.displayId ?: -1

    override fun onDestroy() {
        alive = false
        val panes = listOf(left, right)
        val pkgs = panes.mapNotNull { s -> s.pkg.takeIf { it.isNotBlank() } }.distinct()
        panes.forEach {
            runCatching { it.session?.release() }
            it.session = null
            it.surface = null
            it.view = null
        }
        worker.shutdown()
        PerfMeter.stop()
        super.onDestroy()

        // 退出容器页必须把格子里的 task 还原成全屏，否则它会带着 886×664 的
        // bounds 被系统搬回主屏 —— 之后从桌面点这个应用，窗口就只有格子那么大，
        // 看着像"还在分屏"，其实是窗口尺寸没还回来。
        //
        // 顺序：先等虚拟屏真正释放（系统把 task 搬回主屏要一点时间），再改
        // bounds。反过来的话 task 还挂在虚拟屏上，resize 到全屏会被屏的尺寸夹住。
        if (pkgs.isNotEmpty()) {
            val app = applicationContext
            Thread {
                Thread.sleep(450)
                pkgs.forEach { p ->
                    runCatching {
                        if (VirtualPane.restoreTask(app, p)) Prefs.unmarkSplitUsed(app, p)
                    }
                }
            }.apply { isDaemon = true; name = "task-restore" }.start()
        }
    }

    private fun appLabel(pkg: String): String = runCatching {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    // ---------------- 画面 ----------------

    private fun buildPaneView(c: Context, side: Side): SurfaceView {
        val sv = SurfaceView(c)
        // 虚拟屏输出本身不透明，不需要 blending；Z 保持在宿主窗口下方（默认），
        // 这样布局上不重叠的 Compose 控件不会受影响
        sv.holder.addCallback(object : SurfaceHolder.Callback {

            override fun surfaceCreated(h: SurfaceHolder) {
                val surf = h.surface ?: return
                side.surface = surf
                val w = sv.width
                val ht = sv.height
                if (w < 8 || ht < 8) return

                // 屏还活着（单屏↔双屏来回切、或 surface 被系统重发）：只把输出面
                // 接回去。重建虚拟屏会把上面跑的应用踢回主屏，不能干。
                val old = side.session
                if (old != null && side.displayId.value >= 0) {
                    // 复用是"单屏↔双屏不重启应用"的关键：这里如果又 create 一次，
                    // 屏里跑着的东西会被踢回主屏。logcat 搜 VirtualSplit 能看到
                    // 每次切换打的是"复用"而不是重新建屏。
                    android.util.Log.i(
                        "VirtualSplit",
                        "复用虚拟屏 ${if (side.left) "Left" else "Right"} id=${old.id} -> ${w}x$ht"
                    )
                    runCatching { old.setSurface(surf) }
                    runCatching { old.resize(w, ht, dpi) }
                    return
                }

                val s = VirtualPane.create(
                    c, w, ht, dpi, surf,
                    if (side.left) "CarPane-Left" else "CarPane-Right"
                )
                if (s == null) {
                    side.status.value = "虚拟屏创建失败（系统不允许）"
                    return
                }
                side.session = s
                side.displayId.value = s.id
                // 建屏是异步生效的：DisplayManager.createVirtualDisplay 返回时，
                // system_server 那边还没把这块 display 注册进 ATMS。这一刻发启动
                // 请求，AMS 找不到目标屏，就会把任务放回主屏 —— 右边格子"刚绑定
                // 就落 displayId=0"卡的就是这个时间差。
                //
                // 左边格子之所以一直没事：它是 App 冷启动时建屏，用户过几秒才去
                // 点绑定，早就注册完了；右边是"点绑定→建屏→立刻启动"，最紧。
                sv.postDelayed({
                    if (alive && !isFinishing) {
                        launch(side, side.pkg, side.cls, side.label, s.id)
                    }
                }, 700)
            }

            override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, ht: Int) {
                // 全屏态右屏被压成 1px：这时**不**跟着 resize，让它保持原分辨率，
                // 应用不会重排、更不会重启，还原时一帧就接上
                if (w < 8 || ht < 8) return
                val s = side.session
                if (s != null) {
                    // 单屏↔双屏走的就是这条路：同一块屏改尺寸，不重建。
                    // logcat 里看到 id 前后一致，就说明应用没被重启。
                    android.util.Log.i(
                        "VirtualSplit",
                        "resize ${if (side.left) "Left" else "Right"} id=${s.id} -> ${w}x$ht"
                    )
                    s.resize(w, ht, dpi)
                }
            }

            override fun surfaceDestroyed(h: SurfaceHolder) {
                runCatching { side.session?.setSurface(null) }
                side.surface = null
            }
        })
        sv.setOnTouchListener { v, e -> onPaneTouch(v, e, side) }
        side.view = sv
        return sv
    }

    /**
     * 左右互换。
     *
     * 试过更"高级"的做法：不重启应用，把两块屏的输出面交叉挂一下
     * （displayA 写到右边的 Surface、displayB 写到左边）。结论是这条路在
     * Android 10 上走不通 —— VirtualDisplay.setSurface(null) 会把 SurfaceView
     * 的 BufferQueue 断开，之后再接回来 producer 连不上，logcat 一直刷
     * "BufferQueue has no connected producer"，画面停在最后一帧不动。
     *
     * 所以退回最可靠的一种：**显示屏不动，交换"哪块屏跑哪个应用"**。
     * 左屏还是 display14、右屏还是 display15，只是把目标包对调一下重新
     * launch。已经跑着的任务会被拉到前台复用，不会重建进程，
     * 音乐最多断一下下；换来的是画面一定正确。
     */
    private fun swapSides() {
        val lid = left.displayId.value
        val rid = right.displayId.value
        if (lid < 0 || rid < 0) return

        val lp = left.pkg
        val lc = left.cls
        val ll = left.label
        val rp = right.pkg
        val rc = right.cls
        val rl = right.label
        if (lp.isBlank() || rp.isBlank()) {
            left.status.value = "有一侧还没选应用，先挑一个再换"
            return
        }

        left.status.value = "正在互换…"
        right.status.value = "正在互换…"

        // 先启动、成功了才改状态。失败就保持原样，不然界面上写的应用名
        // 和屏里实际跑的东西会对不上，比不换更难排查。
        worker.execute {
            // 两个 am start 各是一次独立 fork，能并行就并行：串行要等两遍
            // 进程冷启动（各 300–600ms），并行省掉一半，互换这段等待肉眼可感。
            val pool = Executors.newFixedThreadPool(2)
            val f1 = pool.submit<Boolean> { VirtualPane.launchTo(this, rp, rc, lid) }
            val f2 = pool.submit<Boolean> { VirtualPane.launchTo(this, lp, lc, rid) }
            val ok1 = runCatching { f1.get(20, TimeUnit.SECONDS) }.getOrDefault(false)
            val ok2 = runCatching { f2.get(20, TimeUnit.SECONDS) }.getOrDefault(false)
            pool.shutdown()
            runOnUiThread {
                if (ok1 && ok2) {
                    left.pkg = rp; left.cls = rc; left.label = rl
                    right.pkg = lp; right.cls = lc; right.label = ll
                    Prefs.setSplitLeft(this, left.pkg)
                    Prefs.setSplitRight(this, right.pkg)
                    left.status.value = ""
                    right.status.value = ""
                } else {
                    left.status.value = "互换需要 root 权限"
                    right.status.value = ""
                }
            }
        }
    }

    private fun launch(side: Side, pkg: String, cls: String?, label: String, id: Int) {
        if (pkg.isBlank()) {
            side.status.value = "这半屏还没选应用，点右侧『${if (side.left) "左" else "右"}』挑一个"
            return
        }
        side.pkg = pkg
        side.cls = cls
        side.label = label
        side.status.value = "正在启动 $label…"
        bindPkg = pkg
        bindAt = android.os.SystemClock.elapsedRealtime()
        worker.execute {
            val ok = VirtualPane.launchTo(this, pkg, cls, id)
            // 启动"成功"不代表进了容器。am 的回显会骗人，真正算数的是
            // 它所在的 stack 挂在哪个 display 上。这里等它落地再查一次，
            // 查出来的落点直接写给用户看 —— 不再靠猜。
            val where = if (ok) {
                Thread.sleep(1800)
                VirtualPane.whereIs(pkg)
            } else {
                ""
            }
            runOnUiThread {
                when {
                    !ok -> {
                        val why = VirtualPane.lastLaunchError
                        side.status.value =
                            if (why.isBlank()) "启动 $label 失败" else "启动 $label 失败：${shortErr(why)}"
                    }
                    where.isNotBlank() && !VirtualPane.isOn(where, id) -> {
                        // 启动了，但没进这块屏 —— 画面全屏弹出，用户以为点了没用。
                        // 把落点亮出来，一眼定性；再把 root 那一路的返回值附上。
                        //
                        // 同时记下来：这个包在这台机器上进不了格子，下次选应用时
                        // 列表里直接标红，不用再白试一遍。
                        Prefs.markSplitBad(this, pkg, true)
                        val r = VirtualPane.lastDaemonErr
                        side.status.value =
                            "$label 落在 displayId=$where，没进容器（容器是 displayId=$id）" +
                                if (r.isNotBlank()) " root=$r" else ""
                    }
                    else -> {
                        // 真的进去了，把以前的失败记录清掉
                        if (where.isNotBlank()) Prefs.markSplitBad(this, pkg, false)
                        // 记下"这个包进过格子"：它的 task 现在带着格子的 bounds
                        // 和 resizeable 属性，退出容器或从桌面全屏启动它之前必须
                        // 还原，否则窗口只有格子那么大。
                        Prefs.markSplitUsed(this, pkg)
                        side.status.value = ""
                    }
                }
            }
        }
    }

    /** 包名换成人看得懂的名字；查不到就退回包名 */
    private fun labelOf(pkg: String): String = when {
        pkg == left.pkg && left.label.isNotBlank() -> left.label
        pkg == right.pkg && right.label.isNotBlank() -> right.label
        else -> pkg
    }

    /**
     * 把底层报错压成一句人话。
     *
     * am / binder 抛出来的原文是几十行 Java 堆栈，铺在红条上既看不清也看不懂，
     * 用户只会觉得"又坏了"。这里只留判死的那几种情形，其余截短。
     */
    private fun shortErr(raw: String): String {
        val one = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() } ?: return raw
        return when {
            one.contains("Permission Denial") || one.contains("SecurityException") ->
                "系统不允许放到副屏"
            one.contains("does not exist") || one.contains("Unable to find") ->
                "未安装"
            one.contains("Exception") || one.contains("Error") ->
                "系统拒绝了这次启动"
            else -> one.take(80)
        }
    }

    /** 在主屏正常打开，不经过容器 */
    private fun openFull(pkg: String) {
        if (pkg.isBlank()) return
        // 先把它在格子里的 task 还原成全屏，再拉起。反过来做的话
        // startActivity 会复用那个带 886×664 bounds 的 task，一出来就是
        // 格子大小，底栏已经被收回，用户只能看到一个半截窗口。
        val app = applicationContext
        Thread {
            runCatching { VirtualPane.restoreTask(app, pkg) }
            runCatching { Prefs.unmarkSplitUsed(app, pkg) }
            runOnUiThread {
                runCatching {
                    packageManager.getLaunchIntentForPackage(pkg)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(it)
                    }
                }
                finish()
            }
        }.apply { isDaemon = true; name = "open-full" }.start()
    }

    /** 兜底：容器起不来就用普通方式拉起应用，然后关掉容器 */
    private fun openDirectlyAndFinish(pkg: String, why: String = "") {
        // 这条日志很关键：看到它就说明"全屏打开、底栏没了"是这里退回来的，
        // 不是没走容器。具体原因去 logcat 搜 VirtualPane 的 am start 回显。
        android.util.Log.w("VirtualSplit", "容器启动失败，退回全屏：$pkg 原因: $why")
        runCatching {
            android.widget.Toast.makeText(
                this,
                if (why.isBlank()) "这个应用在容器里起不来，已改用全屏"
                else "这个应用在容器里起不来，已改用全屏（$why）",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
        // 同一个原因：先还原 task 再起，否则复用到的还是格子大小的窗口
        val app = applicationContext
        Thread {
            runCatching { VirtualPane.restoreTask(app, pkg) }
            runCatching { Prefs.unmarkSplitUsed(app, pkg) }
            runOnUiThread {
                runCatching {
                    packageManager.getLaunchIntentForPackage(pkg)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(it)
                    }
                }
                finish()
            }
        }.apply { isDaemon = true; name = "open-direct" }.start()
    }

    private fun goHome() {
        // 不能发隐式 HOME 意图：本应用不是系统默认桌面（默认是 com.mcar.auto），
        // 发隐式 HOME 会被系统当成"换个桌面用"，弹「将 CarLauncher 设为主屏幕应用」
        // 的选择框，把界面挡掉。直接起自己的 MainActivity 才是"回桌面"。
        runCatching {
            startActivity(
                Intent(this, com.example.carlauncher.MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
        finish()
    }

    /** 返回键：注入给当前聚焦的那一侧 */
    private fun back() {
        val s = activeSide.value ?: left
        val id = s.displayId.value
        if (id < 0) return
        VirtualPane.key(id, 4)
    }

    /**
     * 单屏 ↔ 双屏。
     *
     * 右屏从树上摘下来时主动 release —— SurfaceView 的 surfaceDestroyed 只把
     * 输出面摘掉，virtual display 本身不会销毁，不 release 就漏一块屏。
     * 左屏的 SurfaceView 节点始终不动，只改宽度，所以它上面跑的应用不受影响。
     */
    private fun togglePanes() {
        if (paneCount.value == 1) {
            // 变双屏：右屏放谁，先按上次的记忆，没记忆就放音乐
            if (right.pkg.isBlank()) {
                right.pkg = Prefs.splitRight(this)
                    ?: MusicEngine.current(this)?.pkg.orEmpty()
                right.label = if (right.pkg.isBlank()) "" else appLabel(right.pkg)
            }
            paneCount.value = 2
            Prefs.setContainerPanes(this, 2)
        } else {
            paneCount.value = 1
            // 记住"合起来"这件事：下次从桌面点应用就直接进单格，
            // 不再自动摊开成两格。
            Prefs.setContainerPanes(this, 1)
            activeSide.value = left
            worker.execute {
                runCatching { right.session?.setSurface(null) }
                runCatching { right.session?.release() }
                right.session = null
                right.displayId.value = -1
                right.surface = null
            }
        }
    }

    // ---------------- 触摸转发 ----------------

    private fun onPaneTouch(v: View, e: MotionEvent, side: Side): Boolean {
        val id = side.displayId.value
        if (id < 0) return true

        val sx = v.width.toFloat().coerceAtLeast(1f)
        val sy = v.height.toFloat().coerceAtLeast(1f)
        val pw = side.session?.display?.width?.takeIf { it > 0 } ?: v.width
        val ph = side.session?.display?.height?.takeIf { it > 0 } ?: v.height

        fun tx(x: Float) = (x / sx * pw).toInt().coerceIn(0, pw - 1)
        fun ty(y: Float) = (y / sy * ph).toInt().coerceIn(0, ph - 1)

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 点哪半边，返回键就归哪半边 —— 双屏时这是必须的，
                // 否则从右边应用退不出来
                touchTick.value++
                activeSide.value = side
                side.downX = e.x
                side.downY = e.y
                side.downT = SystemClock.uptimeMillis()
                side.lastX = tx(e.x)
                side.lastY = ty(e.y)
                side.lastT = side.downT
                side.moved = false
                // 整个手势只在这里 DOWN 一次，之后全是 MOVE，抬起才 UP。
                // 这样目标应用收到的是一条连续手势：拖地图能跟手，长按、
                // fling 这些由它自己按真实时序判定，我们不用再猜。
                VirtualPane.down(id, side.lastX, side.lastY)
            }

            MotionEvent.ACTION_MOVE -> {
                val now = SystemClock.uptimeMillis()
                val cx = tx(e.x)
                val cy = ty(e.y)
                // 常驻注入器下一帧只是一次反射调用 + 写一行管道，16ms
                //（60fps）完全带得动；门槛压到 1px，细小的拖动也跟得上。
                if (now - side.lastT >= 16 && (abs(cx - side.lastX) + abs(cy - side.lastY)) >= 1) {
                    VirtualPane.move(id, cx, cy)
                    side.lastX = cx
                    side.lastY = cy
                    side.lastT = now
                    side.moved = true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val cx = tx(e.x)
                val cy = ty(e.y)
                // 单击就是"DOWN 与 UP 在同一点"，应用自己会认成点击；
                // 长按是"DOWN 之后一段时间没 UP"，也由它自己算。这里只收尾。
                VirtualPane.up(id, cx, cy)
                side.lastX = cx
                side.lastY = cy
                side.downT = 0L
            }
        }
        return true
    }

    // ---------------- 界面 ----------------

    @Composable
    private fun Pane() {
        val t = LocalTokens.current

        BoxWithConstraints(Modifier.fillMaxSize().background(t.bg)) {
            val handleW = 14.dp
            val avail = (maxWidth - handleW).coerceAtLeast(120.dp)
            val availPx = with(LocalDensity.current) { avail.toPx() }.coerceAtLeast(1f)

            val leftW = avail * ratio.value
            val rightW = avail * (1f - ratio.value)

            // 结构对齐比亚迪：上面是"工作区"（两块虚拟屏），最下面一条功能栏。
            // 关键是这条栏不叠在工作区上 —— 虚拟屏高度只有 720-56=664，
            // 应用从布局上就被关在这一块里，底栏永远压不到它的内容。
            Column(Modifier.fillMaxSize()) {
                // 左侧的 AndroidView 位置必须**恒定**：单屏/双屏只是改它的宽度。
                // 如果两种形态各写一个 AndroidView（if/else），Compose 会当成两个
                // 不同节点，切换时把 SurfaceView 销毁重建 —— 虚拟屏跟着重建、
                // 上面跑的应用被踢回主屏，还会漏一块屏。改宽度只是触发
                // surfaceChanged → resize，和拖中缝是同一套已验证的路径。
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    PaneSlot(
                        left,
                        if (paneCount.value == 1)
                            Modifier.fillMaxWidth().fillMaxHeight()
                        else
                            Modifier.width(leftW).fillMaxHeight()
                    )
                    if (paneCount.value == 2) {
                        DragHandle(handleW, availPx)
                        PaneSlot(right, Modifier.width(rightW).fillMaxHeight())
                    }
                }
                BottomDock()
            }

            // 提示条贴在底栏上沿，绝不压进 SurfaceView
            val msg = left.status.value.ifBlank { right.status.value }
            if (msg.isNotBlank()) {
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp)
                        .widthIn(max = 1100.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xE6B3261E))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(msg, color = Color(0xFFFFFFFF), fontSize = 16.sp, maxLines = 4)
                }
            }

            PickerDialog()
        }
    }

    /**
     * 一个容器格子。
     *
     * 空格子不是"什么都没有"，而是一块可点的占位 —— 用户就是在这里把应用
     * 绑到这一格上，就像往桌面的格子里拖一个图标。绑好之后这个位置长成
     * SurfaceView，虚拟屏和它上面跑的应用都挂在这个 Surface 上。
     *
     * 格子的位置和尺寸由外层 Row 的权重决定，**不随应用变化**：换应用只是
     * 换屏里跑的东西，格子本身不动、不重建，所以换应用不会闪、不会重建屏。
     */
    @Composable
    private fun PaneSlot(side: Side, modifier: Modifier) {
        val t = LocalTokens.current
        Box(modifier.background(t.bg)) {
            if (side.pkgState.value.isBlank()) {
                Column(
                    Modifier.fillMaxSize().clickable { pickFor.value = side },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("＋", color = t.textTertiary, fontSize = 40.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (side.left) "点这里绑定左边的应用" else "点这里绑定右边的应用",
                        color = t.textTertiary, fontSize = 16.sp
                    )
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c -> buildPaneView(c, side) }
                )
            }
        }
    }

    /**
     * 底部功能栏（56dp）。
     *
     * 这条栏和主界面的 Dock 是两种东西：主界面那个是悬浮窗，盖在所有应用
     * 之上，所以会压住人家底部的内容；这里是布局里的一行，虚拟屏的高度
     * 天然扣掉了它，应用怎么滚都滚不到它下面来。比亚迪那种"应用在底栏
     * 上方、永远不重叠"的效果，本质就是后者。
     */
    @Composable
    private fun BottomDock() {
        val t = LocalTokens.current
        Row(
            Modifier.fillMaxWidth().height(56.dp).background(t.surface)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                // 时钟单独一个 composable：它每 20 秒变一次，范围只圈在这里，
                // 不会带着整条底栏（连同按钮）一起重组
                ClockText(t.textPrimary)
                // 现场指标：帧率 / 单次触摸投递耗时 / 当前注入通道。
                // 这三项决定了"卡"到底是 CPU、GPU 还是注入方式，别再靠感觉判断
                // 现场指标：帧率 / 注入通道 / 队列积压。
                // 积压持续大于 0 就说明注入那条路堵了 —— 那才是"触摸反应久"的真凶，
                // 和合成、和虚拟屏都没关系。
                val tele by produceState(Triple("none", 0, 0), Unit) {
                    while (true) {
                        value = Triple(
                            when {
                                com.example.carlauncher.util.DirectTouchInjector.isUsable() -> "direct"
                                InputDaemon.ready -> "daemon"
                                else -> "none"
                            },
                            PerfMeter.fps,
                            TouchQueue.backlog
                        )
                        delay(700)
                    }
                }
                val modeText = when {
                    // 两个后台进程都叫"守护"的话，出问题时分不清是哪条在跑。
                    // 注入器（shell 身份、走 injectInputEvent）和旧的守护进程
                    // 是两套完全不同的通道，标开才看得出走的哪条。
                    tele.first == "direct" -> "直注"
                    InputDaemon.ready -> "守护D"
                    tele.first == "global" -> "直投G"
                    tele.first == "manager" -> "直投"
                    else -> "注入"
                }
                val names = if (paneCount.value == 1) left.label.ifBlank { "未选" }
                else "${left.label.ifBlank { "未选" }} · ${right.label.ifBlank { "未选" }}"
                val perf = buildString {
                    append(names)
                    append(" · ").append(modeText)
                    // 收到过多少次按下。数字不动 = 手指事件压根没进这一页；
                    // 数字在涨但画面不动 = 收到了、投不出去。
                    append("·t").append(touchTick.value)
                    // 注入被系统拒的时候给个明确标记：否则用户只看到"守护"，
                    // 会以为是进程没起来，其实是起来了但投不进去。
                    append(" · ").append(tele.second).append("fps")
                    if (tele.third > 0) append(" 堵").append(tele.third)
                    // 屏的身份：PUBLIC 才允许应用真正启动进来；PRIVATE 说明这台 ROM
                    // 拒绝了公开屏，启动必然被系统改投主屏。
                    VirtualPane.createFlags.takeIf { it.isNotBlank() }?.let {
                        append(" · ").append(it)
                    }
                }
                Text(
                    perf,
                    color = t.textTertiary, fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(380.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (paneCount.value == 2) {
                    DockBtn("⇄", t.accent, t.bg) { swapSides() }
                    DockBtn("左", t.bg, t.textPrimary) { pickFor.value = left }
                    DockBtn("右", t.bg, t.textPrimary) { pickFor.value = right }
                    // 单屏 ↔ 双屏。符号用汉字，避免车机字体缺字变豆腐块
                    DockBtn("合", t.bg, t.textPrimary) { togglePanes() }
                } else {
                    // 单屏时至少留一个换应用的入口，否则进了容器就出不去这个应用
                    DockBtn("换", t.bg, t.textPrimary) { pickFor.value = left }
                    DockBtn("分", t.bg, t.textPrimary) { togglePanes() }
                }
                // 容器里起不来时才出现：让用户自己决定要不要在主屏全屏打开
                if (left.status.value.isNotBlank() && left.pkg.isNotBlank()) {
                    DockBtn("全屏", t.accent, t.bg) { openFull(left.pkg) }
                }
                DockBtn("◀", t.bg, t.textPrimary) { back() }
                DockBtn("⌂", t.bg, t.textPrimary) { goHome() }
                DockBtn("✕", t.bg, t.textSecondary) {
                    val id = left.displayId.value
                    if (id >= 0) VirtualPane.key(id, 4)
                    finish()
                }
            }
        }
    }

    /** 只负责时间，重组范围锁在它自己身上 */
    @Composable
    private fun ClockText(color: Color) {
        val clock by produceState("", Unit) {
            val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
            while (true) {
                value = fmt.format(Date())
                delay(20_000)
            }
        }
        Text(
            clock,
            color = color, fontSize = 18.sp, fontWeight = FontWeight.SemiBold
        )
    }

    /**
     * 中缝把手。拖动过程中只让把手自己跟手（一次绘制，零重排），
     * 松手才提交比例并让两侧屏各 resize 一次 —— 每帧都 resize 虚拟屏
     * 在车机上会直接卡成幻灯片。
     */
    @Composable
    private fun DragHandle(w: Dp, availPx: Float) {
        val t = LocalTokens.current
        var drag by remember { mutableStateOf(0f) }
        Box(
            Modifier.width(w).fillMaxHeight()
                .background(t.bg)
                .pointerInput(availPx) {
                    detectHorizontalDragGestures(
                        onDragStart = { drag = 0f },
                        onDragCancel = { drag = 0f },
                        onDragEnd = {
                            if (drag != 0f) {
                                val nr = (ratio.value + drag / availPx).coerceIn(0.25f, 0.85f)
                                ratio.value = nr
                                Prefs.setSplitRatio(this@VirtualSplitActivity, nr)
                                drag = 0f
                            }
                        }
                    ) { change, dx ->
                        change.consume()
                        drag += dx
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .offset { IntOffset(drag.toInt(), 0) }
                    .size(4.dp, 64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (drag != 0f) t.accent else t.textTertiary)
            )
        }
    }

    /** 底部栏按钮 */
    @Composable
    private fun DockBtn(text: String, bg: Color, fg: Color, onClick: () -> Unit) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                .background(bg)
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Text(text, color = fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    /**
     * 选应用。必须走 Dialog（独立窗口）—— 面板是全屏的，如果画在同一个
     * 窗口里就会压在 SurfaceView 的矩形上，那种情况下 SurfaceView 的输出
     * 层有可能盖住面板，几年前踩过这个坑，用独立窗口一次性绕开。
     */
    @Composable
    private fun PickerDialog() {
        val side = pickFor.value ?: return
        val t = LocalTokens.current
        // 选了进不了格子的应用时，就地提示，不绑、也不启动
        var pickWarn by remember { mutableStateOf("") }
        Dialog(
            onDismissRequest = { pickFor.value = null },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            // 面板是独立窗口，会自己走一套 insets，系统导航条就又冒出来了
            //（截图上底栏下面那条就是它）。这里把面板窗口也设成沉浸式。
            val dv = LocalView.current
            LaunchedEffect(Unit) {
                val w = (dv.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
                WindowCompat.setDecorFitsSystemWindows(w, false)
                WindowInsetsControllerCompat(w, dv).apply {
                    hide(WindowInsetsCompat.Type.systemBars())
                    systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
            Box(
                Modifier.fillMaxSize().background(Color(0xB3000000))
                    .clickable { pickFor.value = null },
                contentAlignment = Alignment.Center
            ) {
                val apps by produceState<List<SplitApp>?>(null) {
                    value = withContext(Dispatchers.IO) { SplitApps.load(this@VirtualSplitActivity) }
                }
                Column(
                    Modifier.width(600.dp).height(560.dp).clip(RoundedCornerShape(16.dp))
                        .background(t.surface).padding(18.dp)
                ) {
                    Text(
                        text = "把哪个应用放到${if (side.left) "左半" else "右半"}" +
                            "（当前：${side.label.ifBlank { "未选" }}）",
                        color = t.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(12.dp))
                    if (pickWarn.isNotBlank()) {
                        Text(
                            pickWarn,
                            color = Color(0xFFE08A3C),
                            fontSize = 15.sp,
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                    }
                    val style = AppGridStyle(
                        tileBg = t.textPrimary.copy(alpha = 0.045f),
                        selectedBg = t.textPrimary.copy(alpha = 0.045f),
                        textColor = t.textPrimary,
                        selectedTextColor = t.textPrimary,
                        mutedTextColor = t.textTertiary,
                        accent = t.accent,
                        onAccent = t.onAccent,
                        fallbackBg = t.textPrimary.copy(alpha = 0.08f),
                        warningBg = Color(0xFFE08A3C).copy(alpha = 0.08f),
                        warningTextColor = Color(0xFFE08A3C),
                        tileHeight = 92.dp,
                        iconSize = 40.dp,
                        labelSize = 12.sp,
                        minTileWidth = 80.dp
                    )
                    val list = apps ?: emptyList()
                    AppGrid(
                        items = list.map { a ->
                            val blocked = !a.canSplit && !a.self
                            AppGridItem(
                                key = a.pkg,
                                label = a.label,
                                icon = a.icon?.asImageBitmap(),
                                warning = blocked,
                                note = if (blocked) "全屏锁定" else null
                            )
                        },
                        style = style,
                        modifier = Modifier.fillMaxSize(),
                        onItemClick = { item ->
                            val a = list.firstOrNull { it.pkg == item.key }
                            if (a != null) {
                                val blocked = !a.canSplit && !a.self
                                if (blocked) {
                                    pickWarn = "「${a.label}」锁死了全屏，" +
                                        "Android 不让它进格子，换一个"
                                } else {
                                    pickWarn = ""
                                    pickFor.value = null
                                    if (side.left) Prefs.setSplitLeft(this@VirtualSplitActivity, a.pkg)
                                    else Prefs.setSplitRight(this@VirtualSplitActivity, a.pkg)
                                    val id = side.displayId.value
                                    if (id >= 0) {
                                        launch(side, a.pkg, a.cls, a.label, id)
                                    } else {
                                        side.pkg = a.pkg
                                        side.cls = a.cls
                                        side.label = a.label
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}
