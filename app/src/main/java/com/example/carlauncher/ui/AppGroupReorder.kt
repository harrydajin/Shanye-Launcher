package com.example.carlauncher.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.data.AppGroupLayout
import com.example.carlauncher.data.AppInfo
import com.example.carlauncher.data.AppSection
import com.example.carlauncher.theme.LocalTokens

internal data class DragSource(val group: AppSection, val app: AppInfo?)
internal data class DropPoint(val group: AppSection, val slot: Int, val marker: Int)

/** 命中区域用真实布局坐标，包含多行、不同宽度、字体缩放和滚动偏移。 */
@Stable
internal class AppGroupDrag(private val sections: List<AppSection>, private val pinned: Set<String>) {
    private lateinit var root: LayoutCoordinates
    private val cards = mutableMapOf<String, LayoutCoordinates>()
    private val headers = mutableMapOf<String, LayoutCoordinates>()
    private val icons = mutableMapOf<String, LayoutCoordinates>()

    var source by mutableStateOf<DragSource?>(null)
    var target by mutableStateOf<DropPoint?>(null)
    var pointer by mutableStateOf(Offset.Zero)
    var moved by mutableStateOf(false)

    fun card(id: String) = Modifier.onGloballyPositioned { cards[id] = it }
    fun header(id: String) = Modifier.onGloballyPositioned { headers[id] = it }
    fun icon(pkg: String) = Modifier.onGloballyPositioned { icons[pkg] = it }

    private fun rect(node: LayoutCoordinates?): Rect? {
        if (node == null || !node.isAttached || !::root.isInitialized || !root.isAttached) return null
        return root.localBoundingBoxOf(node, clipBounds = false)
    }

    private fun sectionAt(p: Offset) = sections.firstOrNull {
        rect(cards[it.folder.id])?.contains(p) == true
    }

    private fun pick(p: Offset): DragSource? {
        val group = sectionAt(p) ?: return null
        if (rect(headers[group.folder.id])?.contains(p) == true) return DragSource(group, null)
        val app = group.apps.firstOrNull { rect(icons[it.packageName])?.contains(p) == true } ?: return null
        return DragSource(group, app)
    }

    fun updateTarget() {
        val start = source ?: return
        val group = sectionAt(pointer)
        if (group == null) {
            target = null
            return
        }
        val app = start.app
        if (app == null) {
            val after = sections.indexOf(start.group) < sections.indexOf(group)
            target = if (group == start.group) null else DropPoint(group, 0, if (after) 1 else 0)
            return
        }
        val same = group == start.group
        val old = if (same) group.apps.indexOf(app) else -1
        val pinCount = group.apps.count { it.packageName in pinned }
        val pinnedApp = app.packageName in pinned
        val hit = group.apps.indexOfFirst { rect(icons[it.packageName])?.contains(pointer) == true }
        val index = when {
            hit < 0 -> group.apps.size
            same -> hit
            pointer.x > (rect(icons[group.apps[hit].packageName])?.center?.x ?: pointer.x) -> hit + 1
            else -> hit
        }
        val end = group.apps.size - if (same) 1 else 0
        val slot = if (pinnedApp) index.coerceIn(0, pinCount - if (same) 1 else 0)
            else index.coerceIn(pinCount, end)
        val marker = if (old >= 0 && slot > old) slot + 1 else slot
        target = if (slot == old) null else DropPoint(group, slot, marker)
    }

    fun drop(layout: AppGroupLayout): AppGroupLayout {
        val start = source ?: return layout
        val point = target ?: return layout
        if (start.app != null) return layout.placeApp(start.app, point.group, point.slot, pinned)
        val from = layout.groups.indexOf(start.group.folder)
        val to = layout.groups.indexOf(point.group.folder)
        return layout.move(start.group.folder.id, to - from)
    }

    @OptIn(ExperimentalFoundationApi::class)
    fun gestures(onMenu: (AppInfo) -> Unit, commit: () -> Unit): Modifier =
        Modifier.onGloballyPositioned { root = it }.pointerInput(this) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val item = pick(down.position) ?: return@awaitEachGesture
                val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                held.consume()
                source = item
                pointer = held.position
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == held.id } ?: break
                        if (change.isConsumed || event.changes.size > 1) break
                        pointer = change.position
                        change.consume()
                        if (!moved && (pointer - held.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (moved) updateTarget()
                        if (!change.pressed) {
                            if (moved && target != null) commit()
                            else if (!moved && item.app != null) onMenu(item.app)
                            break
                        }
                    }
                } finally {
                    source = null
                    target = null
                    moved = false
                }
            }
        }
}

@Composable
internal fun BoxScope.AppDragPreview(drag: AppGroupDrag, grid: LazyGridState) {
    val start = drag.source ?: return
    val t = LocalTokens.current
    val density = LocalDensity.current
    val edge = with(density) { 52.dp.toPx() }
    LaunchedEffect(start) {
        grid.stopScroll()
        var last = withFrameNanos { it }
        while (drag.source != null) {
            val now = withFrameNanos { it }
            val time = ((now - last) / 1_000_000_000f).coerceAtMost(.05f)
            last = now
            if (!drag.moved) continue
            val y = drag.pointer.y
            val height = grid.layoutInfo.viewportSize.height
            val speed = when {
                y < edge -> (y - edge) / edge
                y > height - edge -> (y - height + edge) / edge
                else -> 0f
            }
            if (speed != 0f && grid.scrollBy(speed.coerceIn(-1f, 1f) * edge * 11 * time) != 0f) {
                drag.updateTarget()
            }
        }
    }

    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.align(Alignment.TopStart).graphicsLayer {
        val viewport = grid.layoutInfo.viewportSize
        translationX = (drag.pointer.x - size.width / 2).coerceIn(0f, (viewport.width - size.width).coerceAtLeast(0f))
        translationY = (drag.pointer.y - size.height - 12.dp.toPx()).coerceAtLeast(0f)
        shadowElevation = 8.dp.toPx()
        this.shape = shape
    }.background(t.surface.copy(alpha = 1f), shape).border(1.dp, t.hairline, shape)
        .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        start.app?.icon?.let {
            Image(it, null, Modifier.size(40.dp))
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.widthIn(max = 240.dp)) {
            Text(start.app?.label ?: start.group.folder.title, color = t.textPrimary, fontSize = 15.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val point = drag.target
            val hint = when {
                !drag.moved && start.app != null -> "拖动整理，松开查看菜单"
                !drag.moved -> "拖到其他分类调整顺序"
                point == null -> "松开取消"
                start.app != null -> "${point.group.folder.title} · 第 ${point.slot + 1} 位"
                else -> "移到「${point.group.folder.title}」${if (point.marker == 1) "后" else "前"}"
            }
            Text(hint, color = t.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
