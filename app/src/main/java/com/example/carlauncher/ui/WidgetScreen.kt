package com.example.carlauncher.ui

import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.carlauncher.data.Prefs
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.ui.anim.PressableBox
import com.example.carlauncher.widget.WidgetHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 首页左边那一页：放系统小部件（原厂桌面叫"负一屏"）。
 *
 * 和容器里的 widget 格子是两套东西：那边是"一格只放一个，绑在容器上"，
 * 这里是一整页自由摆放的清单，增删只影响这一页。
 *
 * 交互上刻意不依赖 widget 自身的手势 —— widget 是别人的 View，
 * 点它可能是在播歌、翻天气，长按也可能被它自己吃掉。删除按钮独立画在
 * 右上角，压在最上层，跟 widget 的行为完全解耦。
 */
@Composable
fun WidgetScreen(
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    // 绿底上的字：白天是深绿 accent（要白字），夜里是亮绿（要深字）
    val onAccent = if (t.bg.luminance() > 0.5f) Color.White else Color(0xFF070A0E)
    val scope = rememberCoroutineScope()

    var ids by remember { mutableStateOf(Prefs.homeWidgets(ctx)) }
    var picking by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }

    fun save(list: List<Int>) {
        ids = list
        Prefs.setHomeWidgets(ctx, list)
    }

    fun add(info: android.appwidget.AppWidgetProviderInfo) {
        if (adding) return
        val rootKnown = com.example.carlauncher.util.RootShell.isKnownRooted()
        if (!rootKnown) {
            android.widget.Toast.makeText(
                ctx,
                "添加小部件需要 Root 权限，正在申请，请在系统弹窗中允许",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
        adding = true
        scope.launch {
            val rootOk = if (rootKnown) true else withContext(Dispatchers.IO) {
                com.example.carlauncher.util.RootShell.reset()
                com.example.carlauncher.util.RootShell.grant()
            }
            if (!rootOk) {
                adding = false
                android.widget.Toast.makeText(
                    ctx,
                    com.example.carlauncher.util.RootShell.lastGrantError
                        ?: "未授予 Root 权限，无法添加小部件",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            // bind 里有 root shell（首次 grantbind），必须离开主线程，
            // 否则点一下"添加"界面会僵住几百毫秒
            val id = withContext(Dispatchers.IO) { WidgetHost.bind(ctx, info) }
            adding = false
            if (id > 0) {
                save(ids + id)
            } else {
                android.widget.Toast.makeText(
                    ctx,
                    "添加失败：没有小部件绑定权限",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶栏：和"所有应用"页同一套排版
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (compact) 16.dp else 32.dp,
                    end = if (compact) 16.dp else 32.dp,
                    top = if (compact) 12.dp else 20.dp,
                    bottom = 8.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "小部件",
                color = t.textPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "${ids.size} 个",
                color = t.textTertiary,
                fontSize = 14.sp
            )
            Spacer(Modifier.weight(1f))
            PressableBox(
                onClick = { picking = true },
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.surface)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Add, null,
                        tint = t.accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("添加", color = t.accent, fontSize = 15.sp)
                }
            }
        }

        if (ids.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Rounded.Widgets, null,
                        tint = t.textTertiary,
                        modifier = Modifier.size(46.dp)
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "这一页还是空的",
                        color = t.textSecondary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "可以放天气、日程、音乐播放器这类小部件",
                        color = t.textTertiary,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(18.dp))
                    PressableBox(
                        onClick = { picking = true },
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent)
                    ) {
                        Text(
                            "添加小部件",
                            color = onAccent,
                            fontSize = 16.sp,
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 11.dp)
                        )
                    }
                }
            }
        } else {
            // 每格按 widget 自己声明的最小尺寸定高/定宽：
            // 固定给 300dp 的话，像 QQ 音乐那种内容只有两百来高的，上下会白白空一片。
            val mgr = remember(ids) { android.appwidget.AppWidgetManager.getInstance(ctx) }
            val meta = remember(ids) {
                ids.associateWith { id ->
                    val info = runCatching { mgr.getAppWidgetInfo(id) }.getOrNull()
                    WidgetMeta(
                        minWidthDp = info?.minWidth ?: 0,
                        minHeightDp = info?.minHeight ?: 0
                    )
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (compact) 1 else 2),
                contentPadding = PaddingValues(
                    start = if (compact) 16.dp else 32.dp,
                    end = if (compact) 16.dp else 32.dp,
                    top = 8.dp,
                    bottom = 24.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(
                    items = ids,
                    key = { it },
                    // 声明得比一个格子还宽的（4×2、4×1 这类），就让它横跨整行
                    span = { id ->
                        val w = meta[id]?.minWidthDp ?: 0
                        GridItemSpan(if (!compact && w > GRID_COL_W_DP) maxLineSpan else 1)
                    }
                ) { id ->
                    val h = meta[id]?.minHeightDp ?: 0
                    val wide = !compact && (meta[id]?.minWidthDp ?: 0) > GRID_COL_W_DP
                    WidgetCell(
                        id = id,
                        // 横跨整行的那几个，宽度翻倍了，高度也多给一点，别让内容挤成一条
                        heightDp = when {
                            h !in 80..600 -> if (wide) 260 else 240
                            wide -> h + 24
                            else -> h + 16
                        },
                        onRemove = {
                            WidgetHost.delete(ctx, id)
                            save(ids - id)
                        }
                    )
                }
            }
        }
    }

    if (picking) {
        WidgetPicker(
            ctx = ctx,
            onPick = { info ->
                picking = false
                add(info)
            },
            onDismiss = { picking = false },
            subtitle = "选一个放到这一页。放上去之后右上角会有一个叉，点它就能去掉。"
        )
    }
}

/**
 * 一格的尺寸依据，取自 provider 声明的最小尺寸（单位 dp）。
 */
private data class WidgetMeta(val minWidthDp: Int, val minHeightDp: Int)

/** 两列时单格的可用宽度：720 - 左右 32 - 列间距 12，再除以 2。
 *  比这个还宽的小部件横跨整行 —— 车机上的小部件基本都是 4×1 / 4×2 的横条，
 *  硬塞进半屏会把右边一截裁掉。 */
private const val GRID_COL_W_DP = 200

/**
 * 一格 widget。
 *
 * 尺寸用 BoxWithConstraints 量出来再以 dp 告诉 widget（updateAppWidgetSize
 * 的单位是 dp 不是 px），否则它会按自己声明的最小尺寸排，放进格子就是
 * 一片空白或大面积留白。
 */
@Composable
private fun WidgetCell(
    id: Int,
    heightDp: Int,
    onRemove: () -> Unit
) {
    val t = LocalTokens.current

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(t.surface)
    ) {
        val wDp = maxWidth.value.toInt().coerceAtLeast(1)
        val hDp = maxHeight.value.toInt().coerceAtLeast(1)
        var failed by remember(id) { mutableStateOf(false) }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                FrameLayout(c).apply {
                    val v = WidgetHost.makeView(c, id, wDp, hDp)
                    if (v == null) {
                        failed = true
                    } else {
                        addView(
                            v,
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                }
            },
            update = { box ->
                val child = box.getChildAt(0) as? android.appwidget.AppWidgetHostView
                runCatching { child?.updateAppWidgetSize(null, wDp, hDp, wDp, hDp) }
            }
        )

        if (failed) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "这个小部件加载不出来，删掉重加试试",
                    color = t.textTertiary,
                    fontSize = 14.sp
                )
            }
        }

        // 删除：独立画在右上角，不抢 widget 自己的触摸区域
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
        ) {
            PressableBox(
                onClick = onRemove,
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(t.surface.copy(alpha = 0.92f))
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.Close, "去掉这个小部件",
                        tint = t.textSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}
