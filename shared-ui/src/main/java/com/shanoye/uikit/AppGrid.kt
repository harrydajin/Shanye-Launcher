package com.shanoye.uikit

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

/**
 * 所有「应用宫格」的统一数据模型：桌面编辑、Dock 添加、容器默认应用、
 * 音乐应用选择、虚拟分屏选应用、灵动岛启动条都走这一套。
 */
data class AppGridItem(
    val key: String,
    val label: String,
    val icon: ImageBitmap? = null,
    /** 选中 / 已添加 / 当前项 */
    val selected: Boolean = false,
    val enabled: Boolean = true,
    /** 右上角或左上角的小徽标，例如「✓」或顺序序号「1」 */
    val badge: String? = null,
    val badgeAtStart: Boolean = false,
    /** 锁定全屏等异常态：整格走提示底色，名字走弱化色 */
    val warning: Boolean = false,
    /** 名字下面的小字提示，例如「全屏锁定」 */
    val note: String? = null,
)

/**
 * 宫格视觉参数。每个入口只传自己的主题色和最小格宽，
 * 列数由 [AppGrid] 按可用宽度自适应计算，不再写死 4/5/6 列。
 */
data class AppGridStyle(
    val tileBg: Color,
    val selectedBg: Color,
    val textColor: Color,
    val selectedTextColor: Color,
    val mutedTextColor: Color,
    val accent: Color,
    val onAccent: Color,
    val fallbackBg: Color,
    val tileBorder: Color? = null,
    val selectedBorder: Color? = null,
    val warningBg: Color? = null,
    val warningTextColor: Color = Color(0xFFE08A3C),
    val tileHeight: Dp = 92.dp,
    val iconSize: Dp = 40.dp,
    val labelSize: TextUnit = 11.5.sp,
    val minTileWidth: Dp = 104.dp,
    val spacing: Dp = 8.dp,
    val corner: Dp = 14.dp,
    val horizontalPadding: Dp = 4.dp,
)

/** 按可用宽度算能放几列：单格不小于 minTileWidth，列间留 spacing */
fun appGridColumns(availableWidth: Dp, minTileWidth: Dp, spacing: Dp): Int {
    val w = availableWidth.value
    if (w <= 0f) return 1
    val min = minTileWidth.value.coerceAtLeast(1f)
    val gap = spacing.value.coerceAtLeast(0f)
    return ((w + gap) / (min + gap)).toInt().coerceAtLeast(1)
}

/**
 * 统一应用宫格接口。
 *
 * @param lazy 默认 true，内部用 LazyVerticalGrid（自身滚动，适合固定高度区域）；
 *             false 时铺成普通行流，适合已经在外层 verticalScroll 里的弹窗。
 * @param onMove 传入后支持按住格子拖拽换位，回调 (from, to)；此时必须 lazy = false。
 */
@Composable
fun AppGrid(
    items: List<AppGridItem>,
    style: AppGridStyle,
    modifier: Modifier = Modifier,
    minTileWidth: Dp = style.minTileWidth,
    lazy: Boolean = true,
    onItemClick: (AppGridItem) -> Unit = {},
    onMove: ((from: Int, to: Int) -> Unit)? = null,
) {
    if (lazy && onMove == null) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = minTileWidth.coerceAtLeast(1.dp)),
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(style.spacing),
            verticalArrangement = Arrangement.spacedBy(style.spacing)
        ) {
            itemsIndexed(items, key = { _, item -> item.key }) { _, item ->
                AppTile(
                    item = item,
                    style = style,
                    modifier = Modifier.fillMaxWidth().height(style.tileHeight),
                    onClick = { onItemClick(item) }
                )
            }
        }
        return
    }

    BoxWithConstraints(modifier) {
        val cols = appGridColumns(maxWidth, minTileWidth, style.spacing)
        val tileW = ((maxWidth - style.spacing * (cols - 1)) / cols).coerceAtLeast(0.dp)
        if (onMove == null) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(style.spacing)
            ) {
                items.chunked(cols).forEach { rowItems ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(style.spacing),
                        verticalAlignment = Alignment.Top
                    ) {
                        rowItems.forEach { item ->
                            key(item.key) {
                                AppTile(
                                    item = item,
                                    style = style,
                                    modifier = Modifier.width(tileW).height(style.tileHeight),
                                    onClick = { onItemClick(item) }
                                )
                            }
                        }
                        repeat(cols - rowItems.size) {
                            Spacer(Modifier.width(tileW).height(style.tileHeight))
                        }
                    }
                }
            }
        } else {
            val latestItems by rememberUpdatedState(items)
            val latestMove by rememberUpdatedState(onMove)
            var draggingKey by remember { mutableStateOf<String?>(null) }
            var dragOffset by remember { mutableStateOf(Offset.Zero) }
            val rows = ((items.size + cols - 1) / cols).coerceAtLeast(1)
            val gridH = style.tileHeight * rows + style.spacing * (rows - 1)
            Box(Modifier.fillMaxWidth().height(gridH)) {
                items.forEachIndexed { idx, item ->
                    key(item.key) {
                        val dragging = draggingKey == item.key
                        val col = idx % cols
                        val row = idx / cols
                        Box(
                            Modifier
                                .offset(
                                    x = (tileW + style.spacing) * col,
                                    y = (style.tileHeight + style.spacing) * row
                                )
                                .width(tileW)
                                .height(style.tileHeight)
                                .zIndex(if (dragging) 2f else 0f)
                                .graphicsLayer {
                                    if (dragging) {
                                        translationX = dragOffset.x
                                        translationY = dragOffset.y
                                        scaleX = 1.04f
                                        scaleY = 1.04f
                                        alpha = 0.96f
                                    }
                                }
                                .pointerInput(item.key, cols) {
                                    val sx = (tileW + style.spacing).toPx()
                                    val sy = (style.tileHeight + style.spacing).toPx()
                                    detectDragGestures(
                                        onDragStart = {
                                            draggingKey = item.key
                                            dragOffset = Offset.Zero
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount
                                            val cur = latestItems
                                            val i = cur.indexOfFirst { it.key == item.key }
                                            if (i >= 0) {
                                                val c = i % cols
                                                var target = i
                                                if (dragOffset.x > sx * 0.45f &&
                                                    c < cols - 1 && i + 1 < cur.size
                                                ) {
                                                    target = i + 1
                                                    dragOffset = dragOffset.copy(x = dragOffset.x - sx)
                                                } else if (dragOffset.x < -sx * 0.45f && c > 0) {
                                                    target = i - 1
                                                    dragOffset = dragOffset.copy(x = dragOffset.x + sx)
                                                } else if (dragOffset.y > sy * 0.45f &&
                                                    i + cols < cur.size
                                                ) {
                                                    target = i + cols
                                                    dragOffset = dragOffset.copy(y = dragOffset.y - sy)
                                                } else if (dragOffset.y < -sy * 0.45f && i - cols >= 0) {
                                                    target = i - cols
                                                    dragOffset = dragOffset.copy(y = dragOffset.y + sy)
                                                }
                                                if (target != i) latestMove?.invoke(i, target)
                                            }
                                        },
                                        onDragEnd = {
                                            draggingKey = null
                                            dragOffset = Offset.Zero
                                        },
                                        onDragCancel = {
                                            draggingKey = null
                                            dragOffset = Offset.Zero
                                        }
                                    )
                                }
                        ) {
                            AppTile(
                                item = item,
                                style = style,
                                modifier = Modifier.fillMaxSize(),
                                onClick = { onItemClick(item) }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 单个应用格：图标 + 名称 + 可选提示小字 + 可选角标；所有入口共用同一套绘制 */
@Composable
fun AppTile(
    item: AppGridItem,
    style: AppGridStyle,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(style.corner)
    val bg = when {
        item.selected -> style.selectedBg
        item.warning -> style.warningBg ?: style.tileBg
        else -> style.tileBg
    }
    val border = when {
        item.warning -> style.warningTextColor.copy(alpha = 0.25f)
        item.selected -> style.selectedBorder
        else -> style.tileBorder
    }
    val labelColor = when {
        item.warning -> style.mutedTextColor
        item.selected -> style.selectedTextColor
        !item.enabled -> style.mutedTextColor
        else -> style.textColor
    }
    Box(
        modifier
            .clip(shape)
            .background(bg)
            .then(
                if (border != null) Modifier.border(1.dp, border, shape) else Modifier
            )
            .clickable(enabled = item.enabled, onClick = onClick)
            .padding(horizontal = style.horizontalPadding),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            val bmp = item.icon
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = item.label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(style.iconSize)
                )
            } else {
                Box(
                    Modifier
                        .size(style.iconSize)
                        .clip(RoundedCornerShape(10.dp))
                        .background(style.fallbackBg),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.label.take(1),
                        color = if (item.selected) style.selectedTextColor else style.textColor,
                        fontSize = (style.iconSize.value * 0.45f).sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = item.label,
                color = labelColor,
                fontSize = style.labelSize,
                fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!item.note.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.note!!,
                    color = style.warningTextColor,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!item.badge.isNullOrBlank()) {
            Box(
                Modifier
                    .align(if (item.badgeAtStart) Alignment.TopStart else Alignment.TopEnd)
                    .padding(5.dp)
                    .size(19.dp)
                    .clip(CircleShape)
                    .background(style.accent),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = item.badge!!,
                    color = style.onAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}