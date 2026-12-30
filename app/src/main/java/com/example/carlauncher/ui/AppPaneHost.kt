package com.example.carlauncher.ui

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import android.widget.Toast
import com.example.carlauncher.data.AppPanes
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.ui.anim.PressableBox
import com.example.carlauncher.util.VirtualPane
import kotlin.math.abs
import kotlinx.coroutines.delay
import com.example.carlauncher.theme.themeShapes
import com.example.carlauncher.theme.dayNight

/**
 * 一块容器格子的运行状态。
 *
 * 和 VirtualSplitActivity 里的 Side 是同一套东西，但这里只放"跑应用"必需的
 * 字段 —— 那个类里还有诊断导出、状态文案、绑定对话框等页面级的东西，桌面
 * 内嵌用不上。
 *
 * 关键约束：这个对象必须**跨重组稳定**。Compose 每次重组都新建一个的话，
 * SurfaceView 会被重建成新节点，虚拟屏跟着重建，格子里的应用直接被踢回主屏。
 * 所以在调用侧用 `remember(pkg)` 持有。
 */
class PaneState(
    /** true = 左格，false = 右格。只用于日志和命名 */
    internal val left: Boolean,
    val pkg: String,
    val label: String,
    val cls: String? = null,
    /**
     * >= 0 时这一格渲染小部件，[pkg] 只拿来显示名字。
     *
     * 两种内容源共用同一个格子外壳（宽度、比例、中缝都一样），只是里面
     * 画的东西不同：应用走虚拟屏 + 触摸注入，小部件就是一个普通 View，
     * 它自己处理触摸，不需要我们做任何转发。
     */
    val widgetId: Int = -1
) {
    /** 这一格画的是不是小部件 */
    val isWidget: Boolean get() = widgetId >= 0

    internal var session by mutableStateOf<VirtualPane.Session?>(null)
    internal var surface: Surface? = null

    /**
     * 承载虚拟屏输出面的 TextureView。
     *
     * 桌面退到后台再回来时，系统会把这个 View 的 SurfaceTexture 底下的 buffer
     * 队列作废，但 View 本身不销毁 —— 于是 onSurfaceTextureDestroyed /
     * Available 一对回调都不来，虚拟屏还傻挂着一个已经死掉的 Surface，
     * 画面就停在最后一帧。要靠生命周期回调拿它重新接一次面。
     */
    internal var tv: TextureView? = null

    /** 格子里的应用是不是真的跑起来了 */
    var running by mutableStateOf(false)

    /** 虚拟屏的 displayId，-1 表示还没建出来。ActivityView 后端下恒为 -1 */
    var displayId by mutableStateOf(-1)

    /** 建屏 / 启动失败时的原因，显示在格子中央 */
    var status by mutableStateOf("")

    /**
     * 应用正在被拉起来，格子里先显示"正在加载"。
     *
     * 拉起这一步是"先把守护进程叫醒，再让它直接把应用启动到这块虚拟屏上"。
     * 守护进程冷启动要几秒（起进程 + 部署 dex + 握手），这几秒里格子里
     * 不该是黑的 —— 但也不能铺全屏遮罩，用户要的是"容器在加载"。
     */
    var loading by mutableStateOf(false)

    /**
     * `loading` 是从哪一刻置上的。
     *
     * 这个时间戳只为一件事存在：**拉起/复核那条链路是会半路断掉的**。
     * 复核线程最后一步是 `tv.post { pane.setLoading(false) }`，如果这一下没跑成
     * （线程里提前 return、视图已经换掉、界面提前走了），flag 就永远挂在 true 上。
     * 而看门狗的第一条跳过条件正是 `pane.loading` —— 于是"永远加载中"＝看门狗永不工作，
     * 容器就是一块没有任何出口的黑，连"已退出"都不给。所以必须能超时。
     */
    internal var loadingAt = 0L

    /** 置/清 loading 同时维护时间戳，避免到处漏写 */
    internal fun setLoading(v: Boolean) {
        loading = v
        loadingAt = if (v) android.os.SystemClock.uptimeMillis() else 0L
    }

    /**
     * 容器里的应用已经"没了"：被系统回收、在别处被 force-stop、或者自己崩了。
     *
     * 这几种情况下窗口从虚拟屏上消失，TextureView 里只剩最后一帧或者一块纯黑，
     * 而触摸注入也必然失败（input channel 已经注销）—— 表现就是"一块黑，点它也没反应"。
     * 检测见 [PaneSlot] 里的看门狗，盖上去的空态见同处的 dead 分支。
     */
    var dead by mutableStateOf(false)

    internal var lastX = 0
    internal var lastY = 0
    internal var lastT = 0L

    /** 屏里最后一帧的时间（由 onSurfaceTextureUpdated 刷新），用来判"画还动不动" */
    internal var lastFrameAt = 0L

    /**
     * 最近一次把输出面接到虚拟屏上的时刻，以及接过几次。
     *
     * 只为一件事：判断"接是接了，但一帧都没出过"。`setSurface` 返回成功不代表画面
     * 真的连上了 —— 实测过容器里应用窗口明明在这一屏、TextureView 也是黑的
     * （SurfaceTexture 的 buffer 队列那头断着）。这种情况 `paneShows` 是 true（窗口
     * 确实在），只有"接面之后从没收到过一帧"能把它认出来。
     */
    internal var attachAt = 0L
    internal var attachTries = 0

    /** 上一次"按需体检"的时刻，避免用户连点时反复去问系统 */
    internal var lastProbeAt = 0L

    /** 自动重开应用试过几次。黑屏自愈只试两次，之后留给用户手点，避免来回重启 */
    internal var autoTries = 0

    /**
     * 手指按下后还没决定"是点还是拖"。
     *
     * 为什么要这层判断：`input event DOWN` 和 `input event UP` 是两个独立进程，
     * 系统把它们当成两条不同来源的手势，拼不成一次点击 —— 日志显示命令都发成功了，
     * 应用却完全没反应。`input tap` 在同一个进程里合成完整的一次点击，实测有效。
     * 所以短按在抬手时补一个 tap，只有移动超过阈值才补发 DOWN/MOVE。
     */
    internal var tapPending = false

    /**
     * 本次手势是否走了实时流。
     *
     * true：每个 MotionEvent 都原样投进虚拟屏（按下就有反馈、拖动跟手、
     *       双指能表达）；false：退回"抬手才补一次 tap/swipe"的老路，
     *       只在守护进程没起来时用。
     */
    internal var liveTouch = false

    /** 本次手势的起点与按下时刻，抬手时据此合成 tap 或 swipe */
    internal var startX = 0
    internal var startY = 0
    internal var startT = 0L

    /** 释放虚拟屏。应用不会被杀，只是失去宿主屏，下次建屏时能被复用 */
    /**
     * 把输出面摘掉，但**不销毁虚拟屏**。
     *
     * 这是踩出来的：虚拟屏一 release，上面跑着的应用窗口不会跟着消失，而是
     * 变成挂在已销毁 displayId 上的僵尸 WindowState。实测能堆到十几个，
     * `am force-stop`、`kill -9`、`am stack move-task` 都清不掉，只有重启
     * 系统才干净。而且这些僵尸会继续占着窗口焦点，后面进容器的应用分不到，
     * InputDispatcher 就把事件挂起十秒后丢弃 —— 也就是"画面正常、点不动"。
     *
     * 所以屏留着，只把 SurfaceView 的输出面摘下来；下次进容器同一个应用时
     * 走 buildPaneSurface 的复用分支把面接回去，秒开。屏本身交由系统在进程
     * 结束回收，那时窗口和屏是一起消失的，不会留残留。
     */
    internal fun detach() {
        surface = null
        running = false
        runCatching { session?.setSurface(null) }
    }

    /**
     * 把输出面重新接回虚拟屏，接上了返回 true。
     *
     * 为什么要"先摘再挂"：直接 `setSurface(同一个 Surface)` 时 VirtualDisplay
     * 认为是同一个对象、跳过重新 connect，画面照样不动，白挂。
     */
    internal fun reattach(): Boolean {
        val st = tv?.surfaceTexture ?: return false
        val cur = surface
        val s = if (cur != null && cur.isValid) cur
        else runCatching { Surface(st) }.getOrNull() ?: return false
        surface = s
        runCatching {
            session?.setSurface(null)
            session?.setSurface(s)
        }
        attachAt = android.os.SystemClock.uptimeMillis()
        return true
    }
}

/**
 * 桌面内嵌的应用容器。
 *
 * 和之前那个独立 Activity 的区别：这里**没有自己的底栏和状态栏**，
 * 它就是桌面布局里的一块区域。应用画面永远压在桌面的 Dock 上方、
 * StatusBar 下方，底栏和状态栏是桌面的、始终在——这就是比亚迪那套。
 *
 * 交互：
 *   - 单格时右下角有一颗分屏键，点了变两格
 *   - 两格时中间一条 14dp 的竖条，拖到边缘（左右 12%）就并回单格
 *   - 两格比例可以拖，松手才提交（拖的过程中不动虚拟屏，避免反复 resize）
 */
@Composable
fun AppPaneHost(
    left: PaneState,
    right: PaneState?,
    ratio: Float,
    onRatio: (Float) -> Unit,
    onRatioCommit: () -> Unit,
    onCloseSplit: () -> Unit,
    onOpenSplit: () -> Unit,
    /**
     * 确认某个应用放不进容器时的回调。
     *
     * 不能只在格子里留一行红字 —— 用户看到的是"点了个应用，出来一个黑框"，
     * 那个应用等于打不开。正确做法是交给外层：记进黑名单、收掉容器、
     * 用全屏方式重新把它拉起来。
     */
    onUnsupported: (String) -> Unit,
    /**
     * 用户主动点"全屏"时的回调。
     *
     * 这条是产品层面的兜底：有一类应用能进虚拟屏、落点也对，但画面是黑的、
     * 或者布局错乱、或者点不动 —— 程序没法可靠识别这种"看起来进去了其实
     * 不能用"的状态，那就必须给用户一条出口，而不是把人关在格子里。
     */
    onFullscreen: (String) -> Unit,
    /** 容器右上角的常驻入口（首页用来放"设置目的地"）。null 就不画。 */
    cornerTop: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val dpi = remember(ctx) { ctx.resources.displayMetrics.densityDpi }
    // AndroidView 的 factory 只跑一次，里面捕获的 lambda 是首次创建时的快照，
    // 用 rememberUpdatedState 转一手，保证回调跟着重组更新
    val unsupported by rememberUpdatedState(onUnsupported)
    val fullscreen by rememberUpdatedState(onFullscreen)

    // 正在给哪一格挑小部件；null = 没在挑
    var pickFor by remember { mutableStateOf<PaneState?>(null) }

    // 不加底色：容器的圆角靠 PaneSlot 自己裁，这一层一旦铺色，四角就变成白边
    BoxWithConstraints(modifier) {
        val handleW = 14.dp
        val totalW = maxWidth
        val leftW: Dp = if (right == null) totalW else (totalW - handleW) * ratio
        val rightW: Dp = if (right == null) 0.dp else (totalW - handleW) * (1f - ratio)

        // 左格的位置和节点必须恒定：单双格只是改宽度，不能改结构。
        // 结构一变 SurfaceView 会被销毁重建，虚拟屏跟着重建，应用被踢回主屏。
        Row(Modifier.fillMaxSize()) {
            if (left.isWidget) {
                WidgetSlot(
                    left,
                    if (right == null) Modifier.fillMaxWidth().fillMaxHeight()
                    else Modifier.width(leftW).fillMaxHeight()
                )
            } else {
                PaneSlot(
                    ctx, left,
                    if (right == null) Modifier.fillMaxWidth().fillMaxHeight()
                    else Modifier.width(leftW).fillMaxHeight(),
                    unsupported, fullscreen,
                    onSwapWidget = { pickFor = left }
                )
            }
            if (right != null) {
                SplitHandle(
                    width = handleW,
                    totalPx = with(androidx.compose.ui.platform.LocalDensity.current) { totalW.toPx() },
                    ratio = ratio,
                    onRatio = onRatio,
                    onRatioCommit = onRatioCommit,
                    onCloseSplit = onCloseSplit
                )
                if (right.isWidget) {
                    WidgetSlot(right, Modifier.width(rightW).fillMaxHeight())
                } else {
                    PaneSlot(
                        ctx, right,
                        Modifier.width(rightW).fillMaxHeight(),
                        unsupported, fullscreen,
                        onSwapWidget = { pickFor = right }
                    )
                }
            }
        }

        // 右上角：容器自带的常驻入口（首页放"设置目的地"，其它页可以不传）。
        // 位置要落在**容器卡片内部**的右上角：卡片自己是圆角内缩的，
        // 所以右边距给到 16dp、上边距 12dp，看起来才像贴在容器里，
        // 而不是骑在容器外边缘上。
        cornerTop?.let { slot ->
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 16.dp, top = 12.dp)
            ) { slot() }
        }

        val target = pickFor
        if (target != null) {
            WidgetPicker(
                ctx = ctx,
                onPick = { info ->
                    pickFor = null
                    val id = com.example.carlauncher.widget.WidgetHost.bind(ctx, info)
                    if (id < 0) {
                        // 绑定被拒只有两种原因：没授权，或者 provider 自己拒绝
                        // 被复用。前一种占绝大多数，提示里直接给行动建议。
                        Toast.makeText(
                            ctx,
                            "「小部件」需要 root 权限，绑定被系统拒绝了",
                            Toast.LENGTH_LONG
                        ).show()
                    } else if (target.left) {
                        AppPanes.openWidget(ctx, id)
                    } else {
                        AppPanes.openSplitWidget(id)
                    }
                },
                onDismiss = { pickFor = null }
            )
        }
    }
}

/**
 * 两格之间的那条竖条。
 *
 * 拖到边缘就并回单格 —— 这是用户要的"把中间的条拉到屏幕边缘关闭分屏"。
 * 阈值取 12%：低于这个值继续分屏已经没有意义（一侧只剩 150px 左右，
 * 除了黑边什么都放不下），不如直接并起来。
 */
@Composable
private fun SplitHandle(
    width: Dp,
    totalPx: Float,
    ratio: Float,
    onRatio: (Float) -> Unit,
    onRatioCommit: () -> Unit,
    onCloseSplit: () -> Unit
) {
    val t = LocalTokens.current
    val curRatio by rememberUpdatedState(ratio)
    val close by rememberUpdatedState(onCloseSplit)
    val apply by rememberUpdatedState(onRatio)
    val commit by rememberUpdatedState(onRatioCommit)

    val state = rememberDraggableState { delta ->
        if (totalPx <= 0f) return@rememberDraggableState
        val next = curRatio + delta / totalPx
        if (next < 0.12f || next > 0.88f) close() else apply(next.coerceIn(0.15f, 0.85f))
    }

    Box(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(t.surface)
            .onGloballyPositioned { Log.i("SplitHandle", "中缝位置 ${it.boundsInRoot()}") }
            .draggable(
                state = state,
                orientation = Orientation.Horizontal,
                // 松手才落盘。拖动过程中每帧都写 SharedPreferences 没有意义，
                // 而且 apply() 会往磁盘队列里塞任务，拖一次能塞几十条。
                onDragStopped = { commit() }
            )
    ) {
        // 中间一小段握把，提示这条能拖
        Box(
            Modifier
                .align(Alignment.Center)
                .width(4.dp)
                .fillMaxHeight(0.22f)
                .clip(RoundedCornerShape(8.dp))
                .background(t.textTertiary)
        )
    }
}

/**
 * 一格小部件。
 *
 * 和应用格子最大的不同在于：widget 的触摸由它自己处理。不需要虚拟屏、
 * 不需要注入、不需要坐标换算 —— 它就是一个普通 View，Compose 给多大它
 * 就画多大，手指点上去走的是标准 View 事件分发。
 *
 * 唯一必须额外做的是把格子尺寸用 **dp** 告诉它（`updateAppWidgetSize` 的单位
 * 是 dp 不是 px）。widget 按这个尺寸决定内部排成 2x2 还是 4x2；不告诉它，
 * 它就按自己声明的最小尺寸排版，放进格子会出现一片空白或严重错位。
 */
@Composable
private fun WidgetSlot(pane: PaneState, modifier: Modifier) {
    val t = LocalTokens.current

    // widget 是普通 View，clip 直接生效，不用走 SurfaceView 那套遮罩
    BoxWithConstraints(
        modifier
            .clip(RoundedCornerShape(themeShapes().cardCornerCompact))
            .background(t.bg)
    ) {
        val wDp = maxWidth.value.toInt().coerceAtLeast(1)
        val hDp = maxHeight.value.toInt().coerceAtLeast(1)

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                android.widget.FrameLayout(c).apply {
                    val v = com.example.carlauncher.widget.WidgetHost
                        .makeView(c, pane.widgetId, wDp, hDp)
                    if (v == null) {
                        // 最常见的原因是没授权：bind 拿到了 id，createView 却能
                        // 返回空视图。这里给个明确文案，别让格子空着让人猜。
                        pane.status = "小部件加载失败（可能没授权）"
                    } else {
                        addView(
                            v,
                            android.widget.FrameLayout.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                }
            },
            update = { box ->
                // 拖中缝会改格子宽度，widget 要跟着重排，否则内容按旧尺寸裁
                val child = box.getChildAt(0) as? android.appwidget.AppWidgetHostView
                runCatching { child?.updateAppWidgetSize(null, wDp, hDp, wDp, hDp) }
            }
        )

        if (pane.status.isNotBlank()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.Center)
                    .background(Color(0xE6B3261E))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                androidx.compose.material3.Text(
                    pane.status,
                    color = Color.White,
                    fontSize = 14.sp,
                    maxLines = 3
                )
            }
        }
    }
}

@Composable
private fun PaneSlot(
    ctx: Context,
    pane: PaneState,
    modifier: Modifier,
    onUnsupported: (String) -> Unit,
    onFullscreen: (String) -> Unit,
    onSwapWidget: () -> Unit,
    allowWidget: Boolean = true
) {
    val t = LocalTokens.current

    // 离开桌面（或被替换成别的应用）时释放虚拟屏。应用本身不会被杀，
    // 只是失去宿主 display，下次绑定时 `am start` 会把它重新拉起来。
    //
    // 触摸用的常驻进程由 InputDaemon 自己预热（warmUp + 心跳），
    // 早先这里还额外拉起过一个 app_process 注入器，那条路在本 ROM 上
    // 从没真正投递成功过，已经整体移除。

    DisposableEffect(pane) {
        onDispose {
            PaneTouchRegions.remove(pane)
            runCatching { pane.detach() }
        }
    }

    // 建屏 / 换 session 之后必须再挂一次输出面。
    //
    // 这是"高德黑屏"最常见的一条：TextureView 的 surface 先就绪，虚拟屏是
    // 后建的，建屏那一刻 session 才出生；如果只在 onSurfaceTextureAvailable
    // 里挂面，那一次是空挂（session 还是 null），之后又没有人再挂，屏里就
    // 一直只有一块黑 —— 应用其实在跑、窗口也在本屏、焦点也对，就是不画。
    // 所以只要 displayId 或 session 变了，就补挂一次，挂不上再等一会儿重试。
    LaunchedEffect(pane.displayId, pane.session) {
        if (pane.displayId < 0 || pane.session == null) return@LaunchedEffect
        repeat(4) { i ->
            if (i > 0) delay(200L * i)
            if (pane.reattach()) {
                Log.i("AppPane", "建屏后接面 display=${pane.displayId} 第${i + 1}次成功")
                return@LaunchedEffect
            }
        }
    }

    // 桌面从后台回来时，把虚拟屏的输出面重新接一次。
    // 不做这一步的话，进过全屏应用再返回，容器里就停在离开前的那一帧。
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        // 上一次真正退到后台（ON_STOP）的时刻。用来区分"真从别处回来"和"只是
        // 闪了一下又回来"：桌面停在首页点一下导航卡的按钮，启动那条 Intent 的
        // 一瞬间会让桌面走一次 onStop → onStart，间隔几十到两三百毫秒。
        // 这种闪回不需要重挂输出面 —— 而 reattach 是"先摘再挂"（VirtualDisplay
        // 才肯重新 connect），摘掉到挂回来这段时间容器里没有画面，看起来就是
        // "一点图标，地图黑闪一下"。
        var stoppedAt = 0L
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP ->
                    stoppedAt = android.os.SystemClock.uptimeMillis()

                androidx.lifecycle.Lifecycle.Event.ON_START -> {
                    if (pane.displayId < 0) return@LifecycleEventObserver
                    val away = if (stoppedAt == 0L) Long.MAX_VALUE
                    else android.os.SystemClock.uptimeMillis() - stoppedAt
                    if (away < 600L) {
                        Log.i("AppPane", "闪回 ${away}ms，跳过接面 display=${pane.displayId}")
                        return@LifecycleEventObserver
                    }
                    if (pane.reattach()) Log.i("AppPane", "重新接面 display=${pane.displayId}")
                // 光接面还不够。桌面在后台这段时间，系统会把虚拟屏上的任务迁回主屏
                // （实测日志：InputDispatcher 报 "window in display 34, but it should
                // belong to display 0"），屏里就空了 —— 此时 output 面是通的、进程也活着，
                // 只是没有任何窗口往上画，画面必然停在最后一帧。核对一下落点，
                // 跑到别处就清掉、在本屏重开。
                val wantId = pane.displayId
                val pkg = pane.pkg
                if (pkg.isNotBlank()) {
                    Thread {
                        android.os.SystemClock.sleep(1200)
                        if (pane.displayId != wantId) return@Thread
                        // 桌面刚回来这一刻，从全屏退回容器的搬运可能还没结束：
                        // 此时应用当然还在主屏上，但那是"正在被搬回来"，不是"跑了"。
                        // 这里一旦误判成跑了，就会 force-stop 重开 —— 用户看到的
                        // 正是"从全屏退回容器，应用重启了"。
                        if (VirtualPane.paneBusy || VirtualPane.zoomed) {
                            Log.i("AppPane", "回程搬运/全屏态，跳过落点自愈 $pkg")
                            return@Thread
                        }
                        val where = VirtualPane.whereIs(pkg)
                        // "有 task 挂在容器屏"不算在位：容器屏上常年挂着一个我们
                        // 自己的锚点空壳（同名包、没有窗口）。只看 whereIs 的话，
                        // 每次都会判"它已经在里面了"，于是真正的应用永远等不到重开，
                        // 屏上一直黑着 —— 高德 9.5 就是这么卡死的。
                        if (where.isBlank() ||
                            (VirtualPane.isOn(where, wantId) &&
                                VirtualPane.paneShows(pkg, wantId))
                        ) return@Thread
                        Log.i("AppPane", "回到前台时 $pkg 在 display=$where，先尝试搬回 $wantId")
                        if (VirtualPane.backToPane(pkg, wantId)) return@Thread
                        // 搬不回来只能重开，重开这一下同样会先在主屏满屏出现，
                        // 盖上帘子（落到容器后由 keepOn 撤）
                        LoadingCurtain.show(ctx, pane.label)
                        VirtualPane.evictElsewhere(pkg, wantId)
                        VirtualPane.launchTo(ctx, pkg, pane.cls, wantId)
                        VirtualPane.keepOn(pkg, wantId)
                    }.apply { isDaemon = true }.start()
                }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // ---- 看门狗：容器里的应用还在不在 ----
    // 只在桌面**看得见**的时候查（窗口可见即可，不要求拿到焦点），走后台线程。
    // 查的是 `pidof`（一次十几毫秒），比每帧去问窗口系统便宜得多，也不会碰到主线程。
    // 为什么要单独做这件事：进程被回收/被杀之后，窗口不会自己从虚拟屏上消失，
    // TextureView 上留着最后一帧或一块黑，触摸注入因为没有 input channel 必定失败，
    // 用户看到的就是"一格黑，点它还点不动"，只能从我这里补一个空态和出口。
    //
    // 这里踩过一个大坑：判据原来是 **RESUMED**。可是容器里真的画着应用时，
    // 焦点在那块虚拟屏上，桌面自己就是 PAUSED —— 也就是"最该盯着的时候"它被
    // 判成不看。于是应用一被杀，看门狗恰好停摆，黑块一直黑到用户手动点开别的
    // 应用为止（这次"高德容器黑屏二十分钟"就是这么来的）。改成 STARTED（可见）：
    // 桌面被别的全屏应用盖住才停，容器可见期间一直在看。
    // 上面已经取过一次 lifecycleOwner（接面用），这里直接复用同一个
    var watching by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START,
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> watching = true

                androidx.lifecycle.Lifecycle.Event.ON_STOP -> watching = false
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        watching = lifecycleOwner.lifecycle.currentState
            .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(pane, watching) {
        if (!watching || pane.pkg.isBlank()) return@LaunchedEffect
        Log.i("AppPane", "看门狗启动 ${pane.pkg} display=${pane.displayId}")
        var emptyTicks = 0
        // "第一次发现这屏上没有我"的时刻。冷启动要十几秒才画上去，
        // 期间屏上确实什么都没有 —— 只看窗口在不在会把它误判成"已退出"。
        // 给一段窗口期（见信号三），进程真没了才立刻下判。
        var missSince = 0L
        var tick = 0
        while (watching) {
            // 1.5 秒一拍。这一拍本身是纯内存读取（读一个 @Volatile 布尔），
            // 只有真的需要问系统时才 spawn 进程，所以可以走得很密。
            kotlinx.coroutines.delay(1500)
            if (!watching) break
            tick++

            // 灯下黑之一：loading 卡死。
            // 拉起/复核那条链路的收尾是 `tv.post { setLoading(false) }`，
            // 只要那一下没跑到（线程提前 return、视图被换掉），flag 就永远挂着 true。
            // 而下面第一条跳过条件正是 loading —— 于是看门狗从此再也不看这块屏，
            // 用户面前就是一块没有任何出口的纯黑（空态被 loading 挡住不画）。
            // 20 秒足够高德冷启动（实测 5–8 秒）走完，超过就是卡住，直接复位。
            val nowTick = android.os.SystemClock.uptimeMillis()
            if (pane.loading && pane.loadingAt > 0 && nowTick - pane.loadingAt > 20_000L) {
                Log.i("AppPane", "loading 卡了 ${(nowTick - pane.loadingAt) / 1000}s，复位 ${pane.pkg}")
                pane.setLoading(false)
            }
            if (tick % 6 == 0) {
                Log.i(
                    "AppPane",
                    "看门狗 ${pane.pkg} disp=${pane.displayId} loading=${pane.loading} " +
                        "dead=${pane.dead} running=${pane.running} zoomed=${VirtualPane.zoomed} " +
                        "busy=${VirtualPane.paneBusy}"
                )
            }
            // 注意这里**不能**再用 `!pane.running` 当跳过条件。
            // 桌面重启后屏被复用、画面就是一块黑的，而 running 是"启动流程"
            // 里置上的标记，重启后还是 false —— 一跳过就等于永远不看，用户
            // 面前就永远是一块黑，连"已退出"的空态都不给。
            if (pane.loading || pane.displayId < 0) {
                emptyTicks = 0
                continue
            }
            // 全屏态、搬运中：这时应用当然可能"不在容器屏上"，不是死了，别误判
            if (VirtualPane.paneBusy || VirtualPane.zoomed) {
                emptyTicks = 0
                continue
            }

            // 已经处在"已退出"空态：也隔一会儿看一眼。
            // 应用可能是被别的东西重新拉起来的（语音拨导航、车机自启、别的屏搬回来），
            // 这时候画面其实已经画上来，空态却还盖在上面，用户只能靠"重新打开"再点一次。
            if (pane.dead) {
                val nowDead = android.os.SystemClock.uptimeMillis()
                if (nowDead - pane.lastProbeAt >= 8_000L) {
                    pane.lastProbeAt = nowDead
                    val back = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { VirtualPane.paneShows(pane.pkg, pane.displayId) }
                            .getOrDefault(false)
                    }
                    Log.i("AppPane", "空态核对 ${pane.pkg}@${pane.displayId} -> $back")
                    if (back) {
                        Log.i("AppPane", "${pane.pkg} 又画上来了，撤掉空态")
                        pane.dead = false
                        pane.running = true
                        missSince = 0L
                        // 窗口在这一屏、画面却是黑的（TextureView 那头断掉了）也是见过的：
                        // 这里顺手把输出面重接一次，省得撤了空态又是一个黑块。
                        runCatching { pane.reattach() }
                    }
                }
                emptyTicks = 0
                continue
            }

            // 信号一（只记录，不判死）：VirtualDisplay 的 onPaused/onResumed。
            // 实测在这台 ROM 上 force-stop 之后根本不回调（屏上没窗口了也不 paused），
            // 所以它不能当判据，只留一行日志，换 ROM 时能一眼看出这条路通不通。
            val sess = pane.session
            if (sess != null && sess.noContent && emptyTicks++ == 0) {
                Log.i("AppPane", "容器屏报告无内容 ${pane.pkg}（仅记录，不作为判据）")
            }

            // 信号二：进程本身没了（被系统回收、崩溃）。约 9 秒一次 pidof，
            // 单次实测 34ms（含 fork 一个 sh），均摊到常驻约 0.4% 单核。
            if (tick % 6 == 0) {
                val alive = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { VirtualPane.isRunning(pane.pkg) }.getOrDefault(true)
                }
                if (!alive) {
                    Log.i("AppPane", "容器里的 ${pane.pkg} 已经不在了，显示空态")
                    pane.dead = true
                    emptyTicks = 0
                    continue
                }
            }

            // 信号三：进程活着，但**没有窗口画在本屏上**（应用自己退回桌面、
            // 主界面被 finish，或者桌面重启后屏被复用）。这种是黑屏里最容易漏的：
            // pidof 一切正常，屏上却是一块死面板。
            // paneShows 要拉一次 stack list（0.6–1 秒），均匀摊开：
            //   正常态每 12 秒一次；running 还是 false 的"疑似空壳"状态 6 秒一次。
            // 每 12 秒一次是有代价的（每次 fork 一个 sh），但黑块多挂 30 秒更难受：
            // 老的 30 秒一探，用户盯着黑屏等半分钟才有"重新打开"。
            val now = android.os.SystemClock.uptimeMillis()
            val due = now - pane.lastProbeAt >= (if (pane.running) 12_000L else 6_000L)
            if (due) {
                pane.lastProbeAt = now
                val shown = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { VirtualPane.paneShows(pane.pkg, pane.displayId) }
                        .getOrDefault(true)
                }
                Log.i("AppPane", "落点核对 ${pane.pkg}@${pane.displayId} -> $shown")
                if (shown) {
                    pane.running = true
                    pane.autoTries = 0
                    missSince = 0L
                    // 窗口在这屏上，但接面之后一帧都没出过 —— SurfaceTexture 那头断着，
                    // 用户看到的是"应用明明在里面，格子却是黑的"。重接一次；连试两次
                    // 还是没帧就按"没画上来"处理，给出口，别让人对着黑块猜。
                    val silentFor = now - maxOf(pane.attachAt, pane.lastFrameAt)
                    if (pane.attachAt > 0 && pane.lastFrameAt < pane.attachAt &&
                        silentFor > 12_000L
                    ) {
                        if (pane.attachTries < 2) {
                            pane.attachTries++
                            Log.i("AppPane", "接面后 12s 没出过帧，重接一次 ${pane.pkg}（第 ${pane.attachTries} 次）")
                            runCatching { pane.reattach() }
                        } else {
                            Log.i("AppPane", "接面后一直没帧，重开 ${pane.pkg}")
                            pane.attachTries = 0
                            pane.dead = true
                        }
                    }
                } else {
                    // 进程还在，只是"这一刻还没画上来" —— 冷启动那十几秒就是这样，
                    // 高德 9.5 实测 8–15 秒才把地图画上去。所以不能一次不在就判死，
                    // 要给它一段窗口期；真死（进程都没了）则立刻下判。
                    val alive = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { VirtualPane.isRunning(pane.pkg) }.getOrDefault(false)
                    }
                    if (missSince == 0L) missSince = now
                    val quiet = now - missSince
                    if (!alive || quiet >= 24_000L) {
                        Log.i(
                            "AppPane",
                            "容器里的 ${pane.pkg} 没窗口在本屏（alive=$alive 持续 ${quiet / 1000}s），显示空态"
                        )
                        pane.running = false
                        pane.dead = true
                        missSince = 0L
                    }
                }
            }
        }
    }

    // 从空态把应用重新拉起来。和回程自愈那条路一样：先清掉别的屏上的残留，
    // 再在这块屏上正经启动，然后钉住落点。
    fun relaunchDead() {
        if (pane.loading || pane.displayId < 0) return
        val id = pane.displayId
        pane.setLoading(true)
        pane.dead = false
        Thread reopen@{
            runCatching {
                // 先重接一次输出面：黑块有一半是 Surface 那一头断了（TextureView 的
                // buffer 队列作废、屏还挂着一个死 Surface），这种不用重开应用，
                // 摘了再挂就把画面接回来。
                val s = pane.surface
                if (s != null && s.isValid) {
                    pane.session?.setSurface(null)
                    pane.session?.setSurface(s)
                }
                VirtualPane.evictElsewhere(pane.pkg, id)
                VirtualPane.launchTo(ctx, pane.pkg, pane.cls, id)
                VirtualPane.keepOn(pane.pkg, id)
                VirtualPane.warmFocus(id)
            }.onFailure { Log.i("AppPane", "空态重开失败 ${pane.pkg}: ${it.message}") }
            // 别急着撤空态：先等它真的画上来。
            // 原来固定等 1.5 秒，对冷启动慢的应用（高德 9.5 首启 5–8 秒）等于
            // 必然误判：刚起来就被盖回"已退出"，用户看到的就是"一打开就退出"。
            // 改成轮询，最多等 14 秒，一旦画上来立刻收工；真起不来才留空态。
            var landed = false
            var waited = 0L
            while (waited < 14000) {
                android.os.SystemClock.sleep(1500)
                waited += 1500
                if (runCatching { VirtualPane.paneShows(pane.pkg, id) }.getOrDefault(true)) {
                    landed = true
                    break
                }
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (pane.displayId != id) return@post
                pane.setLoading(false)
                if (!landed) {
                    Log.i("AppPane", "空态重开没落到容器屏 ${pane.pkg}，保持空态")
                    pane.dead = true
                }
            }
        }.apply { isDaemon = true; this.name = "pane-reopen" }.start()
    }

    // 建屏之后主动核对一次落点，没人画就自己重开。
    //
    // 桌面重启（装机、崩溃重启、被系统回收）时虚拟屏是先销毁再重建的，屏里
    // 那个应用会跟着退到桌面，**进程却还活着**。看门狗查的是 pidof，于是判定
    // "还在"，屏幕就一直黑着 —— 用户看到的是一块纯黑的容器，没有任何出口，
    // 非得手指点一下容器才会触发体检、冒出"已退出 / 重新打开"。
    // 这里在建屏后一秒多钟直接问一句"这个包到底有没有窗口画在本屏上"，
    // 没有就走空态重开（重开自己带落点复核，起不来就退回空态）。
    LaunchedEffect(pane.displayId, pane.session) {
        val id = pane.displayId
        if (id < 0 || pane.pkg.isBlank()) return@LaunchedEffect
        delay(1200)
        if (pane.displayId != id || pane.loading || pane.dead) return@LaunchedEffect
        val shown = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { VirtualPane.paneShows(pane.pkg, id) }.getOrDefault(true)
        }
        if (!shown) {
            Log.i("AppPane", "建屏后 ${pane.pkg} 没画在本屏，自动重开")
            if (pane.autoTries < 2) {
                pane.autoTries++
                relaunchDead()
            } else {
                pane.dead = true
            }
        }
    }

    // 容器不留底色：圆角靠 clip 裁 TextureView 自身内容，四角直接透出壁纸。
    // 以前这里铺了 t.bg（浅色），裁出来就是一道白边，用户叫它"画上去的圆角"。
    Box(
        modifier
            .clip(RoundedCornerShape(themeShapes().cardCorner))
            // 把容器在窗口中的实际位置登记给页面手势入口：双指落在容器里时
            // 桌面不抢手势，完整交给 TextureView 里的应用（高德地图捏合缩放等）。
            .onGloballyPositioned { coords ->
                val b = coords.boundsInWindow()
                PaneTouchRegions.update(
                    pane,
                    android.graphics.RectF(b.left, b.top, b.right, b.bottom)
                )
            }
    ) {
        // 整格压一层冷调暗幕，强度由主题的 backdrop.paneDim 给（0 = 不压）。
        // 白天不压、夜里压满，中间按换板进度插值 —— 早先按"底色亮度过半没有"
        // 二选一，换板时这层幕会在跨过中点那一帧整块忽然压上来。
        val paneDim = LocalTheme.current.backdrop.paneDim
        val dimAlpha = dayNight(0f, paneDim)

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c -> buildPaneView(c, pane, onUnsupported) }
        )

        // 高德车机版不读 Android 的 uiMode：实测把系统切到 night 再重启它，图面照样是
        // 白色日间图（它按大灯信号 / 日出日落自己切）。所以"地图跟着桌面深浅走"只能
        // 落在容器这一层：深色主题压一层冷调暗幕，白底图变灰蓝，和周围玻璃卡同一套色调；
        // 浅色主题不叠。注意这是视觉对齐，不是高德的原生夜间配色。
        // 强度写进主题令牌（BackdropTokens.paneDim），别的主题想关掉就设 0。
        if (dimAlpha > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0A0F18).copy(alpha = dimAlpha))
            )
        }

        // 容器左下角原来挂"部件/全屏"两个兜底 chip。
        // 容器现在是纯展示位（只承载绑定的应用），不需要这些出口，去掉。
        // ---- 应用已经不在了：盖掉那一帧/黑块，给一个明确的出口 ----
        // 这一层是"黑的"这件事的终结者：不再让用户对着一块死画面对点，
        // 而是明确告诉他"它退了"，点一下就地重开，不跳桌面、不进全屏。
        if (pane.dead && !pane.loading && !pane.isWidget) {
            PressableBox(
                onClick = { relaunchDead() },
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        // 不计深浅主题，一律压一层深色：底下可能是最后一帧浅色地图，
                        // 也可能是纯黑，两种情况下浅色字都会糊掉。
                        .background(Color(0xFF0B0F14).copy(alpha = 0.74f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        androidx.compose.material3.Text(
                            text = "${pane.label} 已退出",
                            color = Color.White,
                            fontSize = 16.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.14f))
                                .padding(horizontal = 20.dp, vertical = 9.dp)
                        ) {
                            androidx.compose.material3.Text(
                                text = "重新打开",
                                color = Color.White,
                                fontSize = 13.5.sp
                            )
                        }
                    }
                }
            }
        }

        if (pane.loading && pane.status.isBlank()) {
            PaneLoading(pane.label)
        }
        if (pane.status.isNotBlank()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.Center)
                    .background(Color(0xE6B3261E))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                androidx.compose.material3.Text(
                    pane.status,
                    color = Color.White,
                    fontSize = 14.sp,
                    maxLines = 3
                )
            }
        }
    }
}

/**
 * 选后端。
 *
 * 首选 [ActivityPaneView]（官方 ActivityView，输入直投，不卡窗口焦点）。
 * 万一某个 ROM 上它不可用，把 [USE_ACTIVITY_VIEW] 关掉就退回手搓虚拟屏那套。
 */
/**
 * 格子内容的后端选择器。
 *
 * 试过、已排除的第三条路：`android.app.ActivityView`（API 29 官方"把别的
 * Activity 嵌进来"组件）。它的输入走 SurfaceControl 的 InputTransferToken
 * 直投，本来最对症，但它是 `@SystemApi`，不在公开 SDK 里，第三方应用编译期
 * 就找不到这个类，运行时也会被非 SDK 接口限制拦下。放弃。
 *
 * 所以现在只剩手搓虚拟屏这一条，触摸问题的处理见 [VirtualPane] 里的说明。
 */
private fun buildPaneView(
    ctx: Context,
    pane: PaneState,
    onUnsupported: (String) -> Unit
): View = buildPaneSurface(ctx, pane, onUnsupported)

/**
 * 建一块 SurfaceView 并把虚拟屏挂在上面。
 *
 * 三个回调对应三件事：
 *   created   → 建屏（或把旧屏的输出面接回来）+ 把应用启动进去
 *   changed   → 只改尺寸，不重建（拖中缝、单双格切换走这条）
 *   destroyed → 只摘输出面，屏和任务都留着
 *
 * 顺序上有个坑：`createVirtualDisplay` 返回时 system_server 还没把这块屏注册进
 * ATMS，这时候发启动请求会被 AMS 当成"目标屏不存在"，任务落回主屏。所以
 * 启动延后 700ms。
 */
private fun buildPaneSurface(
    ctx: Context,
    pane: PaneState,
    onUnsupported: (String) -> Unit
): TextureView {
    // 用 TextureView 而不是 SurfaceView：TextureView 的画面进 View 树，
    // 能被 clip / 圆角 / 透明度正常裁剪，圆角是真裁出来的，不是拿色块盖。
    val tv = TextureView(ctx)
    val name = if (pane.left) "CarPane-Left" else "CarPane-Right"

    tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w0: Int, ht0: Int) {
            val w = tv.width.takeIf { it >= 8 } ?: w0
            val ht = tv.height.takeIf { it >= 8 } ?: ht0
            if (w < 8 || ht < 8) return
            texture.setDefaultBufferSize(w, ht)
            val s = Surface(texture)
            pane.surface = s

            val dpi = ctx.resources.displayMetrics.densityDpi
            // 屏是进程级常驻的（见 AppPanes.Screen 的说明）：同一块格子、同一个包，
            // 直接把输出面接回去，既不重建屏也不会在旧 displayId 上留僵尸窗口。
            val cached = AppPanes.screenOf(pane.left)
            if (cached != null && cached.pkg == pane.pkg) {
                Log.i("AppPane", "复用虚拟屏 $name id=${cached.displayId} -> ${w}x$ht")
                pane.session = cached.session
                pane.displayId = cached.displayId
                runCatching { cached.session.setSurface(s) }
                runCatching { cached.session.resize(w, ht, dpi) }
                pane.running = true
                // 屏还在不代表应用还在：桌面退到后台期间系统会把任务回收掉，
                // 这时窗口仍挂在屏上（黑的），input channel 也已注销，注入必然失败。
                // 判一下，不在了就重新拉起来。
                // 还有一种更隐蔽的情况：进程活得好好的，窗口被系统搬去了主屏
                // （whereIs 不再是本屏），屏里空着，画面跟着冻在最后一帧。
                // 进程活着 ≠ 容器里有画面，两个条件都要看。
                // 第三种：task 还挂在容器屏上，但栈顶已经只剩我们自己的锚点空壳
                // （应用被搬到主屏、或者进程被杀后窗口没清），whereIs 看着正常、
                // 画面全黑 —— 这就是"容器里一块黑，点它还点不动"。
                //
                // 下面三句是 shell 查询（whereIs / paneShows / pidof），单次要
                // 0.25–1 秒。以前它们在 onSurfaceTextureAvailable 里同步跑 ——
                // 而这个回调就在主线程上：每次从全屏退回桌面，界面都要先僵住
                // 一两秒才动。现在全部挪到后台线程，查完再回主线程处理。
                val wantId = pane.displayId
                Thread {
                    val where = VirtualPane.whereIs(pane.pkg)
                    val misplaced = where.isNotBlank() && !VirtualPane.isOn(where, wantId)
                    val shellOnly = !misplaced && !VirtualPane.paneShows(pane.pkg, wantId)
                    val alive = VirtualPane.isRunning(pane.pkg)
                    if (pane.displayId != wantId) return@Thread
                    if (alive && !misplaced && !shellOnly) return@Thread
                    tv.postDelayed({
                        if (pane.displayId != wantId) return@postDelayed
                        if (VirtualPane.paneBusy || VirtualPane.zoomed) {
                            Log.i("AppPane", "回程搬运/全屏态，跳过复用屏自愈 ${pane.pkg}")
                            return@postDelayed
                        }
                        Log.i(
                            "AppPane",
                            "复用屏但应用不在位（where=$where shellOnly=$shellOnly），重新拉起 ${pane.pkg}"
                        )
                        pane.setLoading(true)
                        Thread relaunch@{
                            // 还在主屏上（只是没显示在格子里）：把 task 直接搬回来，
                            // 不杀不重启。以前无条件先 force-stop，等于把活着的应用
                            // 杀掉重开，用户看到"闪一下全屏、导航重算"。
                            // where 可能是多值（同一包在主屏和容器屏各有一份残留），
                            // 只要里面有 0 就值得先搬一次。
                            if (where.split(',').any { it.trim() == "0" } &&
                                VirtualPane.backToPane(pane.pkg, pane.displayId)
                            ) {
                                VirtualPane.keepOn(pane.pkg, pane.displayId)
                                tv.post { pane.setLoading(false) }
                                return@relaunch
                            }
                            // 先清掉别的屏上可能残留的同名窗口，否则 am 会复用那一份，
                            // 容器里继续显示旧画面（"两个高德"就是这么来的）
                            VirtualPane.evictElsewhere(pane.pkg, pane.displayId)
                            VirtualPane.launchTo(ctx, pane.pkg, pane.cls, pane.displayId, paneBounds(tv))
                            VirtualPane.keepOn(pane.pkg, pane.displayId)
                            VirtualPane.warmFocus(pane.displayId)
                            tv.post { pane.setLoading(false) }
                        }.apply { isDaemon = true; this.name = "pane-relaunch" }.start()
                    }, 400)
                }.apply { isDaemon = true; this.name = "pane-check" }.start()
                return
            }
            // 换应用了：旧屏不用了，但先别 release —— release 就会留下僵尸窗口。
            // 交给系统在进程结束时统一回收。

            val created = VirtualPane.create(ctx, w, ht, dpi, s, name)
            if (created == null) {
                pane.status = "虚拟屏创建失败"
                return
            }
            pane.session = created
            pane.displayId = created.id
            AppPanes.putScreen(pane.left, AppPanes.Screen(pane.pkg, created, created.id))
            // 屏一建好就把这块屏的锚点栈准备好：第一次"从全屏回容器"要用它，
            // 到时候现建要多花一秒多（起锚点 + 等栈就绪）。
            com.example.carlauncher.util.VirtualPane.prewarmPaneStack(created.id)
            tv.postDelayed({
                if (pane.displayId < 0) return@postDelayed
                val id = pane.displayId
                // 格子里先显示"正在加载"：下面这一步要先叫醒 root 守护进程
                //（冷启动要几秒），这段时间格子不能是黑的。
                pane.setLoading(true)
                Thread {
                    // 这一串全是阻塞调用（叫醒守护进程、am force-stop 在这台 ROM
                    // 上要好几秒），以前直接跑在主线程：启动时桌面整整卡住 5 秒。
                    //
                    // 快路：应用已经在主屏跑着（有 task，只是没显示在格子里），
                    // 直接把那个 task 搬进容器 —— 不重启、不经过全屏，画面立刻
                    // 出现，导航也不断。以前这里无条件先清残留，等于把现成的
                    // task 杀掉再重启，用户看到的就是"先全屏闪一下再缩进格子"。
                    val where = VirtualPane.whereIs(pane.pkg)
                    // 搬回来之后还要确认"搬的是会画界面的那一个"：容器屏上常年挂着
                    // 我们自己的锚点空壳，按 visible 挑会挑到壳，搬进去一片黑。
                    val moved = where.split(',').any { it.trim() == "0" } &&
                        VirtualPane.backToPane(pane.pkg, id) &&
                        VirtualPane.paneShows(pane.pkg, id)
                    var ok = true
                    if (!moved) {
                        // 同名应用如果已经在主屏留着窗口，am --display 会复用它而不是
                        // 搬过来，容器里就成了旧画面。先清掉，再在容器屏正经拉起。
                        VirtualPane.evictElsewhere(pane.pkg, id)
                        ok = VirtualPane.launchTo(ctx, pane.pkg, pane.cls, id, paneBounds(tv))
                    }
                    // 应用自己二次跳转会被 ATMS 弹回主屏（酷狗就是），盯着搬回来
                    VirtualPane.keepOn(pane.pkg, id)
                    // 撞一次焦点（原理见 VirtualPane.warmFocus）。不撞的话用户
                    // 第一次点击会被 InputDispatcher 挂起十秒后丢掉，看着像"点不动"。
                    VirtualPane.warmFocus(id)
                    val launched = ok
                    tv.post { onLaunched(pane, id, launched, tv, onUnsupported) }
                }.apply { isDaemon = true; this.name = "pane-launch" }.start()
            }, 700)
        }

        /**
         * 拖动中缝时"只拉伸、停手再重建"这个策略的开关。
         *
         * 两套行为都留在代码里，靠 tuning 里的布尔值切换，默认打开：
         * 同一台机器、同一个高德，只改这一个变量就能对比手感，
         * 不靠"感觉是不是顺一点"下结论。
         *
         *   true  —— 拖动期间只让 TextureView 拉伸画面，停手 240ms 后重建一次
         *   false —— 原始行为：每一帧尺寸变化都 resize + 摘挂输出面
         */
        val deferResize = runCatching {
            ctx.getSharedPreferences("tuning", Context.MODE_PRIVATE)
                .getBoolean("defer_pane_resize", true)
        }.getOrDefault(true)

        /** 排队中的那一次延迟重建（只在 deferResize 打开时用） */
        var sizeJob: Runnable? = null

        /**
         * 按给定的尺寸真正重建一次虚拟屏。
         *
         * 也是"延迟重建"路径最后落地的那一下 —— 两条路的收尾动作是同一段代码，
         * 免得改了一边忘了另一边。
         */
        fun applyPaneSize(sw: Int, sh: Int) {
            if (sw < 8 || sh < 8) return
            tv.surfaceTexture?.setDefaultBufferSize(sw, sh)
            val dpi = ctx.resources.displayMetrics.densityDpi
            // 容差：输入法弹出/收起、状态栏动画都会带来一两像素的抖动。
            // 以前无条件 resize，会把虚拟屏反复改尺寸 —— 屏里的应用被强制
            // 重新布局，画面闪一下甚至卡住，用户看到的就是"点一下就不动了"。
            val cur = pane.session?.display
            if (cur != null && Math.abs(cur.width - sw) <= 6 && Math.abs(cur.height - sh) <= 6) return
            runCatching { pane.session?.resize(sw, sh, dpi) }
            // 大幅 resize（容器放大到整屏）之后，这块 ROM 上输入系统还拿着旧尺寸的
            // 窗口信息，注入的点击全部落空 —— 画面是新的、点哪都没反应。
            // 把输出面摘掉重挂一次，逼着窗口按新尺寸重新登记；再撞一次焦点。
            val id = pane.displayId
            if (id >= 0) tv.postDelayed({
                val s = pane.surface
                if (s != null && s.isValid) {
                    runCatching {
                        pane.session?.setSurface(null)
                        pane.session?.setSurface(s)
                    }
                    Log.i("AppPane", "resize 后重挂输出面 $sw x $sh")
                }
                VirtualPane.warmFocus(id)
            }, 260)
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, ht: Int) {
            if (w < 8 || ht < 8) return
            if (!deferResize) {
                applyPaneSize(w, ht)
                return
            }
            // 拖中缝时这个回调每帧都来：只记下最后要多大，停手 240ms 再重建，
            // 中间那段交给 TextureView 自己拉伸。
            sizeJob?.let { tv.removeCallbacks(it) }
            val job = Runnable { applyPaneSize(tv.width, tv.height) }
            sizeJob = job
            tv.postDelayed(job, 240)
        }
        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            pane.surface = null
            // 只摘面，不 release：屏里的应用要保住
            runCatching { pane.session?.setSurface(null) }
            return true
        }

        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
            // 只要屏里还有东西在画，这个回调就一直来。
            // 它是"容器是不是活着"最便宜的活体信号：不需要任何查询、不 spawn 进程，
            // 只在用户点容器时用来判断"该不该去查一次真状态"。
            pane.lastFrameAt = SystemClock.uptimeMillis()
            // 有帧就说明这路是通的，把"接面后没帧"的重试计数清掉
            pane.attachTries = 0
        }
    }

    tv.setOnTouchListener { v, e ->
        forwardTouch(v, e, pane)
        true
    }
    pane.tv = tv
    return tv
}

/**
 * 把 Compose 这一侧收到的手指换算成虚拟屏坐标系，再注入回去。
 *
 * 换算不能省：SurfaceView 的宽高是布局给的，虚拟屏的宽高是我们建的，
 * 两者不一定相等（比如右格被拖窄）。直接用原始坐标会让点击位置整体偏移。
 *
 * 手势模型是"一整个 DOWN → 若干 MOVE → 一个 UP"，不是每个事件独立投递。
 * 这样目标应用收到的是一条连续手势，拖地图能跟手，长按和 fling 也由它
 * 按真实时序自己判断。
 */
/**
 * 用户碰了一下容器：如果画面早就没在更新，顺手做一次体检。
 *
 * 为什么等到"用户碰"才查：容器黑了（应用窗口被系统清掉、或者被搬去了主屏）
 * 在这台 ROM 上没有任何免费的系统通知 —— VirtualDisplay 的 onPaused 不回调，
 * `pidof` 也查不出来（进程还在，只是没有 activity：实测 force-stop 之后
 * 系统会把进程重新拉起来，但屏上 `Display #53` 下面空着，一个窗口都没有）。
 * 而能查准的 `dumpsys activity` 一次要 300~600ms，挂成周期任务等于常驻 1% 以上。
 *
 * 于是把它挪到"用户已经对着黑块按下去"这一刻：这时多花半秒是值得的，
 * 而且只可能发生在真的黑着的时候。
 *
 * 两道门限保证正常操作时一次都不查：
 *   - 画面至少 3 秒没更新过（真在跑的应用，按下去通常马上就有帧）
 *   - 距上一次体检 8 秒以上（连点时不会排队查）
 */
private fun probeIfStale(v: View, pane: PaneState) {
    val now = SystemClock.uptimeMillis()
    if (pane.displayId < 0 || pane.loading || pane.dead) return
    if (now - pane.lastFrameAt < 3000L) return
    if (now - pane.lastProbeAt < 8000L) return
    pane.lastProbeAt = now
    val id = pane.displayId
    val age = now - pane.lastFrameAt
    Thread {
        val ok = runCatching { VirtualPane.paneShows(pane.pkg, id) }.getOrDefault(true)
        Log.i("AppPane", "按需体检 ${pane.pkg} 在位=$ok 静止=${age}ms")
        if (!ok) v.post { if (pane.displayId == id) pane.dead = true }
    }.apply { isDaemon = true; name = "pane-probe" }.start()
}

private fun forwardTouch(v: View, e: MotionEvent, pane: PaneState) {
    val id = pane.displayId
    if (id < 0) return

    // 只要往容器里投过触摸，就约好"停手 800ms 后把按键焦点还给主屏"。
    // 不放在 ACTION_UP 里等抬手：手指划出格子、UP 被 View 系统吞掉的情况
    // 都出现过（实测点一下地图，UP 没到，回抢就永远不触发）。
    // 这里是 debounce 的，DOWN/MOVE 反复调也只会执行最后一次。
    VirtualPane.scheduleKeyFocusBack()

    val sx = v.width.toFloat().coerceAtLeast(1f)
    val sy = v.height.toFloat().coerceAtLeast(1f)
    val pw = pane.session?.display?.width?.takeIf { it > 0 } ?: v.width
    val ph = pane.session?.display?.height?.takeIf { it > 0 } ?: v.height

    fun tx(x: Float) = (x / sx * pw).coerceIn(0f, pw - 1f)
    fun ty(y: Float) = (y / sy * ph).coerceIn(0f, ph - 1f)

    if (e.actionMasked == MotionEvent.ACTION_DOWN) {
        pane.startX = tx(e.x).toInt()
        pane.startY = ty(e.y).toInt()
        pane.lastX = pane.startX
        pane.lastY = pane.startY
        pane.startT = SystemClock.uptimeMillis()
        pane.lastT = pane.startT
        pane.tapPending = true
        // 用户已经对着这一格按下去了：如果画面早就不动了，顺手体检一次
        probeIfStale(v, pane)
    }

    // 实时流：每个事件（含多指的每一帧）立刻投进去。
    //
    // 和过去"抬手才发一次 tap/swipe"的差别是量级上的：以前是 fork 一个
    // 完整 JVM 去注入，一次 100~300ms，而且拖动过程中画面根本不动，
    // 抬手才跳过去。现在是一次管道写，微秒级，高德收到的是和真手指
    // 同构的一条手势 —— 按下态、跟手拖动、捏合缩放都能成立。
    val n = e.pointerCount
    if (n > 0) {
        val ids = IntArray(n)
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        for (i in 0 until n) {
            ids[i] = e.getPointerId(i)
            xs[i] = tx(e.getX(i))
            ys[i] = ty(e.getY(i))
        }
        val live = VirtualPane.touchStream(id, e.action, e.downTime, e.eventTime, ids, xs, ys)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) pane.liveTouch = live
        if (live) {
            if (e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_UP ||
                e.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                pane.lastX = xs[0].toInt()
                pane.lastY = ys[0].toInt()
            }
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                pane.tapPending = false
                // 手势结束：把按键焦点还给主屏，否则接下来的返回键会被投进
                // 这块屏的应用里（用户按返回，退的是高德自己）
                VirtualPane.scheduleKeyFocusBack()
            }
            return
        }
    }

    // —— 兜底：守护进程不可用时仍旧走"抬手合成"的老路 ——
    when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            Log.i("AppPane", "TOUCH-DOWN(fallback) display=$id ${pane.startX},${pane.startY}")
        }

        MotionEvent.ACTION_MOVE -> {
            pane.lastX = tx(e.x).toInt()
            pane.lastY = ty(e.y).toInt()
        }

        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            val cx = tx(e.x).toInt()
            val cy = ty(e.y).toInt()
            val dx = abs(cx - pane.startX)
            val dy = abs(cy - pane.startY)
            val held = (SystemClock.uptimeMillis() - pane.startT).toInt()
            if (dx + dy < 8) {
                if (held >= 500) {
                    val ms = held.coerceIn(600, 2500)
                    VirtualPane.swipe(id, pane.startX, pane.startY, pane.startX, pane.startY, ms)
                    Log.i("AppPane", "TOUCH-LONGPRESS(fallback) display=$id ${pane.startX},${pane.startY} ${ms}ms")
                } else {
                    VirtualPane.tap(id, pane.startX, pane.startY)
                    Log.i("AppPane", "TOUCH-TAP(fallback) display=$id ${pane.startX},${pane.startY}")
                }
            } else {
                val ms = held.coerceIn(60, 1200)
                VirtualPane.swipe(id, pane.startX, pane.startY, cx, cy, ms)
                Log.i("AppPane", "TOUCH-SWIPE(fallback) display=$id ${pane.startX},${pane.startY} -> $cx,$cy ${ms}ms")
            }
            pane.lastX = cx
            pane.lastY = cy
            pane.tapPending = false
            pane.lastT = 0L
            VirtualPane.scheduleKeyFocusBack()
        }
    }
}

/**
 * 给 SurfaceView 画圆角。
 *
 * 为什么不能直接用 `clip(RoundedCornerShape)`：SurfaceView 的画面由
 * SurfaceFlinger 合成，绕开 View 树的绘制流程，任何 clip / outline /
 * background 对它都不起作用。Android 10 又没有 `SurfaceControl.setCornerRadius`
 * （API 30 才加）。所以只剩一条路——**用不透明色把四个角遮掉**。
 *
 * 遮罩本身不吃触摸：Compose 的 Canvas 没挂 pointerInput，事件照常落到
 * 它下面的 SurfaceView 上。这是关键，否则圆角就把点击一起挡没了。
 */
@Composable
private fun CornerMask(radius: Dp, color: Color, modifier: Modifier = Modifier) {
    val r = with(LocalDensity.current) { radius.toPx() }
    Canvas(modifier) {
        val path = Path().apply {
            // EvenOdd：外框减去内部圆角矩形 = 四角的四块残料
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, size.width, size.height))
            addRoundRect(
                RoundRect(
                    rect = Rect(0f, 0f, size.width, size.height),
                    cornerRadius = CornerRadius(r, r)
                )
            )
        }
        drawPath(path, color)
    }
}

/** 格子里的小胶囊按钮，样式统一，别在各处重复写字号圆角 */
@Composable
private fun PaneChip(text: String, onClick: () -> Unit) {
    PressableBox(
        onClick = onClick,
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x99000000))
            .padding(horizontal = 12.dp)
    ) {
        Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
            androidx.compose.material3.Text(text, color = Color.White, fontSize = 13.sp)
        }
    }
}

/**
 * 小部件选择器。
 *
 * 列表来自 `AppWidgetManager.installedProviders` —— 系统里所有装了的应用
 * 声明过的小部件，不是"能放进容器的"，所以里面会有一堆手机版的方形小部件，
 * 放到车机横屏格子里会显得很空。先按名字排序列出来，让用户自己挑。
 */
@Composable
internal fun WidgetPicker(
    ctx: Context,
    onPick: (android.appwidget.AppWidgetProviderInfo) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String = "选一个放到这一格。格子里放小部件之后就不能再放应用，反过来也一样。"
) {
    val t = LocalTokens.current
    val providers = remember {
        com.example.carlauncher.widget.WidgetHost.providers(ctx).sortedBy { info ->
            runCatching { info.loadLabel(ctx.packageManager).toString() }.getOrDefault("")
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(560.dp)
                .heightIn(max = 520.dp)
                .clip(RoundedCornerShape(themeShapes().cardCorner))
                .background(t.surface)
                .padding(20.dp)
        ) {
            androidx.compose.material3.Text(
                "选择小部件",
                color = t.textPrimary,
                fontSize = 22.sp
            )
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.Text(
                subtitle,
                color = t.textTertiary,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(14.dp))

            if (providers.isEmpty()) {
                androidx.compose.material3.Text(
                    "没有可放置的小部件",
                    color = t.textTertiary,
                    fontSize = 16.sp
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    items(providers) { info ->
                        val label = runCatching {
                            info.loadLabel(ctx.packageManager).toString()
                        }.getOrDefault(info.provider.packageName)
                        PressableBox(
                            onClick = { onPick(info) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(themeShapes().chipCorner))
                                .background(t.bg)
                                .padding(horizontal = 14.dp, vertical = 14.dp)
                        ) {
                            androidx.compose.material3.Text(
                                label,
                                color = t.textPrimary,
                                fontSize = 17.sp
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            PressableBox(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(themeShapes().chipCorner))
                    .background(t.bg)
                    .padding(vertical = 14.dp)
            ) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Text("取消", color = t.textTertiary, fontSize = 17.sp)
                }
            }
        }
    }
}

/**
 * 首页容器专用的单格槽（虚拟屏那一路）。
 *
 * 和分屏复用的是同一套虚拟屏 + 触摸注入，唯一区别是它被放进首页这一页的
 * 布局里 —— 于是 pager 平移时它跟着一起走，不再像系统窗口那样钉死在左边。
 * 高德这种 FLAG_SECURE 的应用走这条路是黑的，仍应留在自由窗口那种模式里。
 */
@Composable
fun ContainerPaneSlot(
    pane: PaneState,
    onUnsupported: (String) -> Unit,
    onFullscreen: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    PaneSlot(
        LocalContext.current,
        pane,
        modifier,
        onUnsupported,
        onFullscreen,
        onSwapWidget = {},
        allowWidget = false
    )
}

/**
 * 容器这块画面在屏幕上的矩形。
 *
 * 启动应用时带上它，系统一旦把 launchDisplayId 吞掉、把应用投回主屏，
 * 窗口也是按这个尺寸摆在这个位置 —— 正好压在容器上，用户看不出"先全屏"。
 */
private fun paneBounds(tv: android.view.View): android.graphics.Rect? {
    if (tv.width <= 0 || tv.height <= 0) return null
    val loc = IntArray(2)
    tv.getLocationOnScreen(loc)
    return android.graphics.Rect(loc[0], loc[1], loc[0] + tv.width, loc[1] + tv.height)
}

/**
 * 容器格子里的"正在加载"占位。
 *
 * 为什么不铺全屏遮罩：用户要的是"容器里在加载"，不是整块屏幕被盖住。
 * 应用还没起来的这几秒，格子里本该是黑的一张 TextureView，这里盖一层
 * 同色底 + 转圈 + 应用名，看起来就是"它在启动"。
 */
@Composable
private fun PaneLoading(label: String) {
    // 转圈只在"刚开始加载"这几秒有意义。容器有时会长时间卡在加载态
    // （应用被系统挡回、或导航要冷启动十几秒），无限动画会让整页按 60fps
    // 重绘到用户放弃为止 —— 这台车机上实测就是"什么都没干，风扇一直响"。
    // 超过 6 秒就换成静态图案，画面照样在说"它在启动"，但不再烧 GPU。
    var spinning by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(6000)
        spinning = false
    }
    // 注意这里必须把 transition 放进 if 里：只在分支里 remember 出来的
    // 动画，分支消失时整组会被销毁、动画真正停下来。写成"一直建 transition、
    // 只是不读它的值"没用 —— 驱动它的帧回调照样每帧跑。
    val angleState = if (spinning) {
        val transition = rememberInfiniteTransition(label = "pane-loading")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
            label = "angle"
        )
    } else null
    Box(
        Modifier.fillMaxSize().background(Color(0xF20E1014)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(38.dp)) {
                // 在绘制 lambda 里读角度：旋转只重绘这块 38dp 的小 Canvas，
                // 不带着整个加载页每帧重组。
                val angle = angleState?.value ?: 42f
                val stroke = 3.dp.toPx()
                drawArc(
                    color = Color(0x22FFFFFF),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                drawArc(
                    color = Color(0xFF59E0C0),
                    startAngle = angle,
                    sweepAngle = 110f,
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
            Spacer(Modifier.height(14.dp))
            androidx.compose.material3.Text(
                label,
                color = Color(0xFFE8ECF2),
                fontSize = 15.sp
            )
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.Text(
                "正在加载…",
                color = Color(0xFF8B93A1),
                fontSize = 12.sp
            )
        }
    }
}

/**
 * 容器应用的启动线程跑完之后，回主线程收尾。
 *
 * 启动那一串（清残留 / 拉起 / 盯着搬回）全是阻塞调用，已经挪到后台线程，
 * 这里只处理界面状态：失败提示、落点复核、异常时把帘子撤掉。
 */
private fun onLaunched(
    pane: PaneState,
    id: Int,
    ok: Boolean,
    tv: android.view.TextureView,
    onUnsupported: (String) -> Unit
) {
    if (pane.displayId < 0) {
        pane.setLoading(false)
        LoadingCurtain.hide()
        return
    }
    if (!ok) {
        // am 的失败回显不一定可信（有些 ROM 返回非零但其实进去了），
        // 所以也不能立刻判死 —— 一样交给下面的轮询复核。
        pane.status = VirtualPane.humanError(VirtualPane.lastLaunchError)
    } else {
        pane.status = ""
    }
    verifyLanding(pane, id, tv, onUnsupported, attempt = 0)
}

/**
 * 启动之后"到底落没落在容器里"，靠轮询复核，而不是查一次就定生死。
 *
 * 以前这里固定等到 1.6 秒查一次 `whereIs`，查不到就把应用判成"进不了容器"：
 * 记进 splitBad 黑名单、`am force-stop` 清掉、改成全屏打开，而且以后再也
 * 不放回容器。这个判断在正常使用中还算够用，但**断电重启后的第一次启动**
 * 一定会踩坑 —— 那时候系统刚起、高德冷启动要十几二十秒，1.6 秒时窗口往往
 * 还在主屏上（或刚从主屏往容器搬），于是被误判，一开机就把高德变成"黑名单
 * 应用"，之后怎么点都进不去容器。
 *
 * 现在的策略：
 *   1. 每 600ms 看一眼，最多约 10 秒；
 *   2. 看到它在主屏（where 里有 0）就再试着搬一次，不杀不重启；
 *   3. 超时仍然不在容器里，只报一句状态，不做任何"判死"动作 ——
 *      交给 keepOn / 落点自愈继续跟，用户下次点还在容器里。
 */
private fun verifyLanding(
    pane: PaneState,
    id: Int,
    tv: android.view.TextureView,
    onUnsupported: (String) -> Unit,
    attempt: Int
) {
    tv.postDelayed({
        if (pane.displayId != id || id < 0) return@postDelayed
        pane.setLoading(true)
        Thread {
            val where = VirtualPane.whereIs(pane.pkg)
            // 同样别被锚点空壳骗：挂在容器屏但屏上没有它的窗口，等于没落位
            val landed = where.isNotBlank() && VirtualPane.isOn(where, id) &&
                VirtualPane.paneShows(pane.pkg, id)
            var rescued = false
            if (!landed && where.split(',').any { it.trim() == "0" }) {
                // 在主屏上：搬回来，别重启。开机那一轮最常走这里。
                rescued = VirtualPane.backToPane(pane.pkg, id)
            }
            tv.post {
                if (pane.displayId != id) return@post
                if (landed || rescued) {
                    pane.status = ""
                    pane.setLoading(false)
                    // 它明明在容器里跑起来了，就把"进不去容器"的旧账划掉。
                    // 这一笔以前是 1.6 秒超时误判写进去的，留着会让应用从此
                    // 只能全屏/自由窗口打开（开机后尤其明显）。
                    runCatching {
                        com.example.carlauncher.data.Prefs.markSplitBad(tv.context, pane.pkg, false)
                    }
                    return@post
                }
                if (attempt >= 16) {
                    // 约 10 秒还没落进容器。不再 force-stop、不再记黑名单，
                    // 只把状态说清楚；容器继续由落点自愈盯着。
                    pane.setLoading(false)
                    pane.status = VirtualPane.humanError(VirtualPane.lastLaunchError)
                    return@post
                }
                verifyLanding(pane, id, tv, onUnsupported, attempt + 1)
            }
        }.apply { isDaemon = true; name = "pane-verify" }.start()
    }, 600)
}
