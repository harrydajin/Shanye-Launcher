package com.example.carlauncher.window

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.theme.CarTheme
import com.example.carlauncher.theme.LocalTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/** An ordinary resizable, private secondary task. The launcher stays in its own Home task. */
class SplitChooserActivity : ComponentActivity() {
    companion object {
        private var active: WeakReference<SplitChooserActivity>? = null
        internal fun entry(ctx: Context) = WindowApp(ctx.packageName, SplitChooserActivity::class.java.name)
        internal fun side() = active?.get()?.let { activity ->
            if (!activity.isInMultiWindowMode || activity.isFinishing || activity.isDestroyed) return@let null
            val view = activity.window.decorView
            val width = activity.windowSpace().width
            if (!view.isShown || view.width !in width / 6..width * 5 / 6) return@let null
            val position = IntArray(2)
            view.getLocationOnScreen(position)
            when {
                position[0] < width / 8 -> DockSide.LEFT
                position[0] + view.width > width * 7 / 8 -> DockSide.RIGHT
                else -> null
            }
        }
        internal fun focused() = active?.get()?.hasWindowFocus() == true
        internal fun fullFocus() = active?.get()?.let {
            it.hasWindowFocus() && !it.isInMultiWindowMode && !it.isFinishing && !it.isDestroyed
        } == true
        internal fun close() {
            active?.get()?.takeUnless { it.isFinishing || it.isDestroyed }?.finishAndRemoveTask()
            active = null
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (SystemSplitService.choosing.value == null && !WindowActions.busy.value &&
            WindowActions.opened.value?.choosing(entry(this)) != true) {
            finishAndRemoveTask()
            return
        }
        active = WeakReference(this)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        setContent { CarTheme { Picker() } }
    }

    @Composable
    private fun Picker() {
        val session by WindowActions.opened.collectAsState()
        val busy by WindowActions.busy.collectAsState()
        val current = session?.takeIf { it.choosing(entry(this)) }
        val native by SystemSplitService.choosing.collectAsState()
        val incoming = if (native != null) SystemSplitService.current?.incoming ?: DockSide.RIGHT
            else current?.incoming ?: DockSide.RIGHT
        val left = native ?: current?.appAt(incoming.other)?.pkg
        BackHandler {
            if (native != null) SystemSplitService.current?.cancelPicker()
            else if (!busy && current != null) WindowActions.exit(applicationContext, current, incoming == DockSide.LEFT)
        }
        val nativeRatios by SystemSplitService.ratios.collectAsState()
        val resizing by SystemSplitService.changing.collectAsState()
        var measuredWidth by remember { mutableIntStateOf(0) }
        val catalog by produceState<SplitSupport.Catalog?>(null, left) {
            if (left != null) value = withContext(Dispatchers.IO) {
                runCatching { SplitSupport.candidates(applicationContext, left) }
                    .getOrDefault(SplitSupport.Catalog(WindowMinimum(), emptyList()))
            }
        }
        // A change of divider position only re-filters the in-memory catalog.
        val space = windowSpace()
        val layout by produceState<PaneSizes?>(null, measuredWidth, left, current, resizing, space) {
            if (measuredWidth == 0 || left == null || resizing) return@produceState
            val live = if (native != null) SystemSplitService.current?.sizes() else null
            val gap = current?.pair?.gap ?: live?.let { space.width - it.left - it.right }
                ?: (10 * space.density).toInt()
            val other = space.width - gap - measuredWidth
            value = live ?: if (incoming == DockSide.RIGHT) PaneSizes(other, measuredWidth, space.height)
                else PaneSizes(measuredWidth, other, space.height)
        }
        val t = LocalTokens.current
        val panel = t.surface.copy(alpha = 1f)
        SideEffect {
            val light = panel.luminance() > .45f
            val fill = panel.toArgb()
            window.statusBarColor = fill
            window.navigationBarColor = fill
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
        val size = layout
        val data = catalog
        val list = remember(data, size, incoming) { if (size != null) data?.available(size, incoming) else null }
        val ratios = when {
            native != null -> nativeRatios
            current?.pair?.left?.organized == false -> SplitRatio.entries.toSet()
            else -> emptySet()
        }
        val inline = measuredWidth >= 420 * space.density
        val choices: @Composable () -> Unit = {
            if (size != null && data != null && ratios.isNotEmpty()) {
                RatioChoices(ratios, size, data, incoming, busy || resizing) { ratio ->
                    if (native != null) SystemSplitService.current?.adjust(this@SplitChooserActivity, ratio)
                    else current?.let { WindowActions.adjust(applicationContext, it, ratio) }
                }
            }
        }
        Column(Modifier.fillMaxSize().onSizeChanged { measuredWidth = it.width }
            .background(panel).padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.VerticalSplit, null, Modifier.size(25.dp), tint = t.accent)
                Text(if (incoming == DockSide.LEFT) "选择左侧应用" else "选择右侧应用",
                    maxLines = 1, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                    color = t.textPrimary, modifier = Modifier.padding(start = 10.dp).weight(1f))
                if (busy || resizing || list == null)
                    CircularProgressIndicator(Modifier.size(21.dp), color = t.accent, strokeWidth = 2.dp)
                if (inline) choices()
            }
            if (!inline) choices()
            Text("横滑中间竖条切换比例，返回可取消", fontSize = 14.sp, color = t.textSecondary,
                modifier = Modifier.padding(top = 6.dp, bottom = 18.dp))
            if (list == null || list.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(when {
                        list == null -> "正在检查应用…"
                        data?.entries.isNullOrEmpty() -> "没有其他支持分屏的应用"
                        else -> "当前窗口放不下其他应用，请调整分隔条"
                    }, color = t.textSecondary)
                }
            } else {
                LazyVerticalGrid(GridCells.Adaptive(106.dp), modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(list, key = { it.packageName }) { item ->
                        Column(Modifier.clip(RoundedCornerShape(18.dp))
                            .background(t.textPrimary.copy(alpha = .055f))
                            .clickable(enabled = !busy && !resizing && left != null, role = Role.Button) {
                                if (native != null) SystemSplitService.current?.select(
                                    this@SplitChooserActivity, item.packageName)
                                else WindowActions.choose(applicationContext, item.packageName)
                            }.padding(horizontal = 5.dp, vertical = 15.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            val icon = item.icon
                            if (icon == null) Icon(Icons.Rounded.Apps, null, Modifier.size(46.dp), tint = t.accent)
                            else Image(icon, null, Modifier.size(46.dp))
                            Spacer(Modifier.height(9.dp))
                            Text(item.label, color = t.textPrimary, fontSize = 14.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun RatioChoices(available: Set<SplitRatio>, now: PaneSizes, catalog: SplitSupport.Catalog,
                             incoming: DockSide, busy: Boolean, select: (SplitRatio) -> Unit) {
        val space = windowSpace()
        val t = LocalTokens.current
        Row(Modifier.clip(RoundedCornerShape(14.dp)).background(t.textPrimary.copy(alpha = .06f))
            .padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
            for (ratio in SplitRatio.entries) {
                if (ratio !in available && ratio != now.stop) continue
                val selected = ratio == now.stop
                val target = space.sizes(ratio, space.width - now.left - now.right)
                val fits = target != null && catalog.canPair(target, incoming)
                Box(Modifier.clip(RoundedCornerShape(11.dp))
                    .background(if (selected) t.accent.copy(alpha = .16f) else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(enabled = !busy && !selected && fits, role = Role.Button) { select(ratio) }
                    .size(56.dp, 42.dp), contentAlignment = Alignment.Center) {
                    Text(ratio.label, color = when {
                        selected -> t.accent
                        fits -> t.textPrimary
                        else -> t.textPrimary.copy(alpha = .3f)
                    }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
