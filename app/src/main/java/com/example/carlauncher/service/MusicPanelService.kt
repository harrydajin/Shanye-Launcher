package com.example.carlauncher.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.data.MediaState
import com.example.carlauncher.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

/**
 * 音乐浮窗。
 *
 * 为什么不做系统分屏：Android 10 没有给第三方应用"把两个别人的 App 塞进分屏"
 * 的公开接口 —— 只有带 MANAGE_ACTIVITY_STACKS 的系统组件（也就是系统自带那个
 * 分屏按钮）能做。实测 windowingMode=SPLIT_SECONDARY 会被直接降回 fullscreen。
 *
 * 但用户真正要的不是"分屏"这个形式，是"导航看着的同时能切歌"。
 * 那就把音乐做成一块悬浮面板贴在右侧：导航仍占左侧 3/4 且能正常操作，
 * 右侧随时暂停、切歌。任何车机、任何系统版本都成立。
 */
class MusicPanelService : Service(), PanelHost {

    private lateinit var wm: WindowManager
    private var panel: MusicPanelView? = null
    private lateinit var params: WindowManager.LayoutParams
    private var scope: CoroutineScope? = null
    private var ticker: Job? = null
    private var collapsed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        runCatching { com.example.carlauncher.music.AudioArbiter.start(this) }
        buildWindow()
        startTicker()
    }

    override fun onDestroy() {
        ticker?.cancel()
        scope?.cancel()
        runCatching { panel?.let { wm.removeView(it) } }
        super.onDestroy()
    }

    // ---------------- 窗口 ----------------

    private fun buildWindow() {
        val dm = resources.displayMetrics
        val w = dp(if (collapsed) 66 else PANEL_W)
        val h = dp(if (collapsed) 66 else PANEL_H)
        val savedY = Prefs.musicPanelY(this)
        val y = if (savedY >= 0) savedY else (dm.heightPixels - h) * 2 / 3

        params = WindowManager.LayoutParams(
            w,
            h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dm.widthPixels - w - dp(8)
            this.y = y.coerceIn(dp(8), max(dp(8), dm.heightPixels - h - dp(8)))
        }

        val v = MusicPanelView(this, this)
        panel = v
        runCatching { wm.addView(v, params) }
    }

    private fun max(a: Int, b: Int) = if (a > b) a else b

    private fun applyCollapsed(c: Boolean) {
        if (collapsed == c) return
        collapsed = c
        val dm = resources.displayMetrics
        params.width = dp(if (c) 66 else PANEL_W)
        params.height = dp(if (c) 66 else PANEL_H)
        params.x = dm.widthPixels - params.width - dp(8)
        params.y = params.y.coerceIn(
            dp(8),
            max(dp(8), dm.heightPixels - params.height - dp(8))
        )
        panel?.collapsed = c
        panel?.invalidate()
        runCatching { panel?.let { wm.updateViewLayout(it, params) } }
        Prefs.setMusicPanelY(this, params.y)
    }

    private fun dragBy(dy: Int) {
        val dm = resources.displayMetrics
        params.y = (params.y + dy).coerceIn(
            dp(8),
            max(dp(8), dm.heightPixels - params.height - dp(8))
        )
        runCatching { panel?.let { wm.updateViewLayout(it, params) } }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ---------------- 数据 ----------------

    private fun startTicker() {
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        ticker = s.launch {
            while (isActive) {
                MediaRepo.refreshAsync(this@MusicPanelService)
                panel?.setState(MediaRepo.state.value)
                delay(1200)
            }
        }
    }

    // ---------------- PanelHost ----------------

    override fun hostContext(): Context = this

    override fun onClosePanel() = stopSelf()

    override fun onCollapsePanel() = applyCollapsed(true)

    override fun onExpandPanel() = applyCollapsed(false)

    override fun onDragPanel(dy: Int) = dragBy(dy)

    override fun onDragPanelEnd() {
        Prefs.setMusicPanelY(this, params.y)
    }

    private companion object {
        const val PANEL_W = 348
        const val PANEL_H = 288
    }
}

/** 面板需要的外部动作，避免 View 直接抓 Service */
internal interface PanelHost {
    fun hostContext(): Context
    fun onClosePanel()
    fun onCollapsePanel()
    fun onExpandPanel()
    fun onDragPanel(dy: Int)
    fun onDragPanelEnd()
}

/**
 * 自绘面板。
 *
 * 不用 ComposeView 的原因很实际：浮窗不在任何 Activity 里，
 * Compose 要求 ViewTreeLifecycleOwner / SavedStateRegistryOwner，
 * 而车机这套老依赖里那两个入口类被收进了内部包，引用会编译不过。
 * 内容本身不复杂，直接 Canvas 画反而更快、更可控。
 */
internal class MusicPanelView(
    ctx: Context,
    private val host: PanelHost
) : View(ctx) {

    var collapsed = false

    private var st = MediaState()

    private val d = ctx.resources.displayMetrics.density
    private val sd = ctx.resources.displayMetrics.scaledDensity

    private val bgPaint = fill(0xFF10161E.toInt())
    private val linePaint = fill(0x1FFFFFFF)
    private val accent = fill(0xFF35D0A5.toInt())
    private val white = fill(Color.WHITE)
    private val dim = fill(0xFF9AA6B4.toInt())
    private val faint = fill(0xFF5F6B7A.toInt())
    private val trackPaint = fill(0x33FFFFFF)

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.DEFAULT
    }
    private val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    private val round = RectF()
    private val tmp = RectF()
    private val path = Path()

    // 触摸状态
    private var downY = 0f
    private var downX = 0f
    private var dragging = false
    private var dragAccum = 0f

    fun setState(s: MediaState) {
        val same = s.title == st.title && s.artist == st.artist &&
            s.isPlaying == st.isPlaying && s.available == st.available &&
            s.denied == st.denied && s.art === st.art
        val moved = abs(s.positionMs - st.positionMs) > 900
        st = s
        if (!same || moved) invalidate()
    }

    private fun fill(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (collapsed) {
            drawCollapsed(canvas, w, h)
            return
        }
        drawCard(canvas, w, h)
    }

    // ---------------- 收起态 ----------------

    private fun drawCollapsed(canvas: Canvas, w: Float, h: Float) {
        val r = min(w, h) / 2f
        canvas.drawCircle(w / 2f, h / 2f, r, bgPaint)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * d
            color = 0x5535D0A5
        }
        canvas.drawCircle(w / 2f, h / 2f, r - dp(1f), ring)
        drawEqualizer(canvas, w / 2f, h / 2f, 9f * d, if (st.isPlaying) accent else faint)
    }

    // ---------------- 展开态 ----------------

    private fun drawCard(canvas: Canvas, w: Float, h: Float) {
        round.set(0f, 0f, w, h)
        canvas.drawRoundRect(round, 24 * d, 24 * d, bgPaint)

        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * d
            color = 0x1FFFFFFF
        }
        tmp.set(0.5f * d, 0.5f * d, w - 0.5f * d, h - 0.5f * d)
        canvas.drawRoundRect(tmp, 24 * d, 24 * d, stroke)

        drawTopBar(canvas, w)

        if (st.available) drawPlaying(canvas, w, h) else drawEmpty(canvas, w, h)
    }

    private fun drawTopBar(canvas: Canvas, w: Float) {
        val cy = 26 * d
        // 状态点
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (st.isPlaying) 0xFF35D0A5.toInt() else 0xFF5F6B7A.toInt()
        }
        canvas.drawCircle(17 * d, cy, 3.6f * d, dot)

        textPaint.color = 0xFF9AA6B4.toInt()
        textPaint.textSize = 12f * sd
        val label = when {
            st.isPlaying -> "正在播放"
            st.available -> "已暂停"
            st.denied -> "无播放权限"
            else -> "没有在播放"
        }
        canvas.drawText(label, 27 * d, cy + 4.2f * sd, textPaint)

        // 右侧两个小按钮
        val btn = 28 * d
        val gap = 6 * d
        val closeL = w - 14 * d - btn
        val closeT = cy - btn / 2
        tmp.set(closeL, closeT, closeL + btn, closeT + btn)
        canvas.drawRoundRect(tmp, 9 * d, 9 * d, fill(0x14FFFFFF))

        val strokeW = 1.8f * d
        val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeCap = Paint.Cap.ROUND
            color = 0xFF9AA6B4.toInt()
        }
        val ccx = closeL + btn / 2
        val ccy = closeT + btn / 2
        val arm = 5.2f * d
        canvas.drawLine(ccx - arm, ccy - arm, ccx + arm, ccy + arm, cross)
        canvas.drawLine(ccx + arm, ccy - arm, ccx - arm, ccy + arm, cross)

        val colL = closeL - gap - btn
        tmp.set(colL, closeT, colL + btn, closeT + btn)
        canvas.drawRoundRect(tmp, 9 * d, 9 * d, fill(0x14FFFFFF))
        val mcx = colL + btn / 2
        // 两条撇组成一个向下的 v：表示"收起来"
        canvas.drawLine(mcx - arm, ccy - arm * 0.6f, mcx, ccy + arm * 0.6f, cross)
        canvas.drawLine(mcx, ccy + arm * 0.6f, mcx + arm, ccy - arm * 0.6f, cross)
    }

    private fun drawPlaying(canvas: Canvas, w: Float, h: Float) {
        // 封面
        val artSide = 76 * d
        val artL = 16 * d
        val artT = 46 * d
        round.set(artL, artT, artL + artSide, artT + artSide)
        val rr = 14 * d

        val art = st.art
        if (art != null) {
            canvas.save()
            path.reset()
            path.addRoundRect(round, rr, rr, Path.Direction.CW)
            canvas.clipPath(path)
            canvas.drawBitmap(art, null, round, Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
        } else {
            val shader = android.graphics.LinearGradient(
                artL, artT, artL + artSide, artT + artSide,
                intArrayOf(0xFF0E3B33.toInt(), 0xFF1A1430.toInt()),
                null, android.graphics.Shader.TileMode.CLAMP
            )
            val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
            canvas.drawRoundRect(round, rr, rr, coverPaint)
            drawEqualizer(canvas, artL + artSide / 2, artT + artSide / 2, 12 * d, accent)
        }

        // 歌名 / 歌手
        val tx = artL + artSide + 14 * d
        val maxW = w - tx - 16 * d
        boldPaint.color = Color.WHITE
        boldPaint.textSize = 19f * sd
        canvas.drawText(ellipsize(st.title, boldPaint, maxW), tx, artT + 24 * d, boldPaint)

        textPaint.color = 0xFF9AA6B4.toInt()
        textPaint.textSize = 13f * sd
        val artist = st.artist.ifBlank { "未知歌手" }
        canvas.drawText(ellipsize(artist, textPaint, maxW), tx, artT + 46 * d, textPaint)

        // 进度
        val trackL = 16 * d
        val trackR = w - 16 * d
        val trackT = 140 * d
        val th = 3 * d
        tmp.set(trackL, trackT, trackR, trackT + th)
        canvas.drawRoundRect(tmp, th / 2, th / 2, trackPaint)
        val p = st.progress.coerceIn(0f, 1f)
        if (p > 0f) {
            tmp.set(trackL, trackT, trackL + (trackR - trackL) * p, trackT + th)
            canvas.drawRoundRect(tmp, th / 2, th / 2, accent)
        }

        textPaint.color = 0xFF5F6B7A.toInt()
        textPaint.textSize = 11f * sd
        canvas.drawText(st.elapsedText(), trackL, trackT + 18 * d, textPaint)
        val totalW = textPaint.measureText(st.totalText())
        canvas.drawText(st.totalText(), trackR - totalW, trackT + 18 * d, textPaint)

        // 控制按钮
        val cy = trackT + 72 * d
        drawSkip(canvas, 108 * d, cy, 13 * d, false)
        drawSkip(canvas, 240 * d, cy, 13 * d, true)

        val pr = 26 * d
        canvas.drawCircle(174 * d, cy, pr, accent)
        val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF070A0E.toInt() }
        if (st.isPlaying) {
            val bw = 5 * d
            val bh = 16 * d
            tmp.set(174 * d - bw - 1.5f * d, cy - bh / 2, 174 * d - 1.5f * d, cy + bh / 2)
            canvas.drawRoundRect(tmp, 1.6f * d, 1.6f * d, glyph)
            tmp.set(174 * d + 1.5f * d, cy - bh / 2, 174 * d + bw + 1.5f * d, cy + bh / 2)
            canvas.drawRoundRect(tmp, 1.6f * d, 1.6f * d, glyph)
        } else {
            path.reset()
            path.moveTo(174 * d - 6 * d, cy - 10 * d)
            path.lineTo(174 * d + 11 * d, cy)
            path.lineTo(174 * d - 6 * d, cy + 10 * d)
            path.close()
            canvas.drawPath(path, glyph)
        }
    }

    private fun drawEmpty(canvas: Canvas, w: Float, h: Float) {
        val cy = h / 2
        drawEqualizer(canvas, w / 2, cy - 44 * d, 14 * d, faint)

        val lines = if (st.denied)
            listOf("去 设置 → 通知使用权 打开授权")
        else listOf("在任意音乐 App 播一首", "这里就会自动同步")

        textPaint.color = 0xFF5F6B7A.toInt()
        textPaint.textSize = 12f * sd
        var y = cy + 2 * d
        for (line in lines) {
            val lw = textPaint.measureText(line)
            canvas.drawText(line, (w - lw) / 2, y, textPaint)
            y += 18 * d
        }
    }

    /** 三条高低不同的竖条，比画音符省事，也不会在缺字体时变成方块 */
    private fun drawEqualizer(canvas: Canvas, cx: Float, cy: Float, unit: Float, paint: Paint) {
        val bw = unit * 0.28f
        val gap = unit * 0.22f
        val heights = floatArrayOf(0.55f, 1f, 0.72f)
        for (i in heights.indices) {
            val x = cx - (bw * 1.5f + gap * 2) / 2 + i * (bw + gap)
            val bh = unit * heights[i]
            tmp.set(x, cy - bh / 2, x + bw, cy + bh / 2)
            canvas.drawRoundRect(tmp, bw / 2, bw / 2, paint)
        }
    }

    private fun drawSkip(canvas: Canvas, cx: Float, cy: Float, s: Float, forward: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xDDFFFFFF.toInt() }
        val dir = if (forward) 1f else -1f
        // 三角：尖朝 dir
        path.reset()
        path.moveTo(cx + dir * s * 0.52f, cy)
        path.lineTo(cx - dir * s * 0.34f, cy - s * 0.70f)
        path.lineTo(cx - dir * s * 0.34f, cy + s * 0.70f)
        path.close()
        canvas.drawPath(path, p)
        // 竖杠贴在尖端一侧
        val barL = cx + dir * s * 0.62f - (if (forward) 0f else s * 0.09f)
        tmp.set(barL, cy - s * 0.70f, barL + s * 0.09f, cy + s * 0.70f)
        canvas.drawRoundRect(tmp, s * 0.045f, s * 0.045f, p)
    }

    private fun ellipsize(text: String, paint: Paint, maxW: Float): String {
        if (text.isEmpty()) return text
        if (paint.measureText(text) <= maxW) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxW) end--
        return text.substring(0, end) + "…"
    }

    private fun dp(v: Float) = v * d

    // ---------------- 触摸 ----------------

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (collapsed) {
            if (ev.action == MotionEvent.ACTION_UP) {
                if (abs(ev.y - downY) < dp(8f) && abs(ev.x - downX) < dp(8f)) host.onExpandPanel()
            } else if (ev.action == MotionEvent.ACTION_DOWN) {
                downY = ev.y
                downX = ev.x
            }
            return true
        }

        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                downY = ev.y
                downX = ev.x
                dragging = false
                dragAccum = 0f
            }

            MotionEvent.ACTION_MOVE -> {
                if (ev.y < dp(46f)) {
                    dragAccum += ev.y - lastMoveY
                    lastMoveY = ev.y
                    if (!dragging && abs(ev.y - downY) > dp(6f)) dragging = true
                    if (dragging) {
                        val step = dragAccum.toInt()
                        if (step != 0) {
                            host.onDragPanel(step)
                            dragAccum -= step
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    host.onDragPanelEnd()
                } else {
                    handleTap(ev.x, ev.y)
                }
                dragging = false
            }
        }
        lastMoveY = ev.y
        return true
    }

    private var lastMoveY = 0f

    private fun handleTap(x: Float, y: Float) {
        val w = width.toFloat()
        val cy = 26 * d
        val btn = 28 * d
        val closeL = w - 14 * d - btn
        val closeR = closeL + btn
        if (y in (cy - btn / 2)..(cy + btn / 2)) {
            if (x in closeL..closeR) {
                host.onClosePanel()
                return
            }
            val colL = closeL - 6 * d - btn
            if (x in colL..(colL + btn)) {
                host.onCollapsePanel()
                return
            }
        }

        if (!st.available) return

        val trackT = 140 * d
        val btnCy = trackT + 72 * d
        val ctx = host.hostContext()
        when {
            dist(x, y, 174 * d, btnCy) < 34 * d -> MediaRepo.toggle(ctx)
            dist(x, y, 108 * d, btnCy) < 30 * d -> MediaRepo.prev(ctx)
            dist(x, y, 240 * d, btnCy) < 30 * d -> MediaRepo.next(ctx)
        }
    }

    private fun dist(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}

/** 浮窗开关：设置页和 Dock 都走这里，状态只存一处 */
object MusicPanel {

    fun isOn(ctx: Context): Boolean = Prefs.isMusicPanelEnabled(ctx)

    fun canDraw(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    fun start(ctx: Context): Boolean {
        if (!canDraw(ctx)) return false
        Prefs.setMusicPanelEnabled(ctx, true)
        runCatching {
            ctx.startService(Intent(ctx, MusicPanelService::class.java))
        }.onFailure { return false }
        return true
    }

    fun stop(ctx: Context) {
        Prefs.setMusicPanelEnabled(ctx, false)
        runCatching { ctx.stopService(Intent(ctx, MusicPanelService::class.java)) }
    }

    fun toggle(ctx: Context): Boolean =
        if (isOn(ctx) && canDraw(ctx)) {
            stop(ctx)
            false
        } else {
            start(ctx)
        }
}
