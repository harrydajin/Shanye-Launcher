package com.example.carlauncher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.ui.anim.rememberPressPulse
import com.example.carlauncher.data.AppRepository
import com.example.carlauncher.data.RunningApps
import com.example.carlauncher.data.StopCheck
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.Tokens
import com.example.carlauncher.ui.components.RunningChip
import com.example.carlauncher.util.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 面板圆角：跟卡片同一档，别自己在外面另起一套 */
private val PanelCorner = 22.dp

/**
 * 面板里列哪些应用。
 *
 * 两条来源合并：桌面自己记的"从桌面点开过的"，加上系统最近任务里的。
 * 后者能捞到从通知栏、方向盘键、别的应用里跳出来的那些，光靠前者看不见。
 * 桌面自身、系统界面、车机自带服务不列 —— 结束它们只会把系统搞乱。
 */
private fun loadRunningApps(ctx: android.content.Context): List<String> {
    val out = LinkedHashSet<String>()
    out.addAll(RunningApps.list)
    val txt = runCatching {
        RootShell.exec("dumpsys activity recents | grep TaskRecord | head -24", 6)
    }.getOrNull().orEmpty()
    // 这版 ROM 的 recents 没有 realActivity 字段，包名在 TaskRecord{... A=包名 ...}
    Regex("TaskRecord\\{[^}]*\\bA=([A-Za-z0-9_.]+)").findAll(txt).forEach { m ->
        out.add(m.groupValues[1])
    }
    val self = ctx.packageName
    return out.filter { p -> StopCheck.allowed(p, self) && p !in RunningApps.killed }
}

/**
 * 运行中的应用面板：顶栏时间右边那枚图层键打开。
 *
 * 这不是某套主题的外壳 —— 应用切换是桌面的能力。所以面板底色、文字色全部
 * 取当前主题的令牌（`LocalTokens`），日夜两套、任意主题都自洽，
 * 换主题时它跟着变，不需要为每套主题重画一份。
 *
 * 交互：
 * - 点一下 → 切到那个应用
 * - 长按 / 图标角上小叉 → 结束它（车机上靠震动确认"按到了"）
 * - 点空白 / 右上角叉 → 收起
 */
@Composable
fun RunningAppsPanel(
    visible: Boolean,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
    onKill: (String) -> Unit
) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    // 读一下快照：RunningApps.list 是 mutableStateList，直接读会重组整块。
    // 这张表只记"从桌面点开过的"，光靠它面板永远是空的 —— 后台在放歌的音乐、
    // 用户从通知点开的地图都不在里面。所以再补一份系统最近任务。
    val seeded = RunningApps.list.filter { StopCheck.allowed(it, ctx.packageName) }
    var pkgs by remember { mutableStateOf(seeded) }
    var tick by remember { mutableStateOf(0) }
    // killed 里一加东西就得立刻重扫：否则按了"结束"，那格要等到下一个 3 秒
    // 轮询才消失，用户会以为没杀掉
    val killedCount = RunningApps.killed.size
    // 面板开着的时候每 3 秒对一次，杀了应用、新开了应用都能跟上
    LaunchedEffect(visible, tick, killedCount) {
        if (!visible) return@LaunchedEffect
        pkgs = withContext(Dispatchers.IO) { loadRunningApps(ctx) }
        if (visible) {
            kotlinx.coroutines.delay(3000)
            tick++
        }
    }
    var loadedChips by remember { mutableStateOf<List<RunningChip>>(emptyList()) }
    // 面板收起时没必要预加载图标：图标解析要读包资源、解 AdaptiveIconDrawable，
    // 桌面刚启动时白白占 IO/CPU。展开后再按 pkgs 加载。
    LaunchedEffect(pkgs, visible) {
        if (!visible) return@LaunchedEffect
        loadedChips = withContext(Dispatchers.IO) {
            pkgs.mapNotNull { pkg ->
                val info = AppRepository.iconOf(ctx, pkg) ?: return@mapNotNull null
                RunningChip(pkg, info.label, info.icon)
            }
        }
    }

    val chips = loadedChips.filterNot { it.pkg in RunningApps.killed }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 20 }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 20 })
    ) {
        Box(Modifier.fillMaxSize()) {
            // 点空白处收起
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x330A1018))
                    .clickable(onClick = onDismiss)
            )
            // 一块小面板挂在左上角（顶栏那枚图层键下面），不铺满整屏：
            // 高度跟着行数走 —— 只有一行就只占一行，最多四行，再多靠网格自己滚。
            val columns = 4
            val rows = ((chips.size + columns - 1) / columns).coerceIn(1, 4)
            val panelH = 66.dp + 104.dp * rows
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 26.dp, top = 54.dp)
                    .width(560.dp)
                    .height(panelH)
                    .clip(RoundedCornerShape(PanelCorner))
                    // 面板是浮层，底下的卡片/地图会透上来，必须自己垫一层近乎不透明的底：
                    // 主题的 surface 是给"贴在页面上"的卡片调的（0.78~0.82 透明），
                    // 直接拿来铺浮层就会看见下面那层的字。
                    .background(t.bg)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                t.surface.copy(alpha = 0.94f),
                                t.surface2.copy(alpha = 0.94f)
                            )
                        )
                    )
                    .border(1.dp, t.hairline, RoundedCornerShape(PanelCorner))
            ) {
                Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "运行中",
                            color = t.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${chips.size} 个",
                            color = t.textTertiary,
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "长按结束",
                            color = t.textTertiary,
                            fontSize = 11.sp
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "收起",
                                tint = t.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    if (chips.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                "当前没有运行中的应用",
                                color = t.textTertiary,
                                fontSize = 14.sp
                            )
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(4),
                            contentPadding = PaddingValues(top = 6.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(chips, key = { it.pkg }) { chip ->
                                RunningTile(
                                    chip = chip,
                                    t = t,
                                    onClick = { onOpen(chip.pkg) },
                                    onLongClick = { onKill(chip.pkg) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 一格应用：图标 52 圆角 15 + 名字 12.5，按小面板的密度收了一档 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RunningTile(
    chip: RunningChip,
    t: Tokens,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val busy = chip.pkg in RunningApps.stopping
    val exiting = chip.pkg in RunningApps.exiting
    val fade = animateFloatAsState(if (exiting) 0f else 1f, tween(170), label = "stopFade")
    val inter = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val held by inter.collectIsPressedAsState()
    val progress = remember { Animatable(0f) }
    val holdMs = LocalViewConfiguration.current.longPressTimeoutMillis.toInt()
    LaunchedEffect(held, busy) {
        when {
            busy -> progress.snapTo(1f)
            held -> progress.animateTo(1f, tween(holdMs, easing = LinearEasing))
            else -> progress.animateTo(0f, tween(110))
        }
    }
    val flash = rememberPressPulse(inter)
    val pulse = flash.asState()
    Box(
        Modifier
            .fillMaxWidth()
            .height(104.dp)
            // 运行栏里的图标同样要"一按就有反应"，不能等应用真的切过去才看见
            .graphicsLayer {
                val p = pulse.value
                val s = (1f - p * 0.06f) * (.75f + .25f * fade.value)
                scaleX = s
                scaleY = s
                alpha = (1f - p * 0.18f) * fade.value
            }
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                enabled = !busy,
                interactionSource = inter,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val bmp = chip.icon
            Box(
                Modifier
                    .size(52.dp)
                    .drawWithContent {
                        drawContent()
                        val fraction = progress.value
                        if (fraction > 0f) {
                            val radius = size.minDimension / 2 + 5.dp.toPx()
                            val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                            drawCircle(Color(0x66102D3F), radius, style = stroke)
                            drawArc(Color(0xFF8DFFDF), -90f, 360f * fraction, false,
                                topLeft = center - androidx.compose.ui.geometry.Offset(radius, radius),
                                size = androidx.compose.ui.geometry.Size(radius * 2, radius * 2), style = stroke)
                            drawCircle(Color(0xAA68E9CE), 7.dp.toPx())
                            drawCircle(Color.White, 7.dp.toPx(), style = Stroke(1.3.dp.toPx()))
                        }
                    }
                    .clip(RoundedCornerShape(15.dp))
                    .background(t.surface2),
                contentAlignment = Alignment.Center
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = chip.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                } else {
                    Text(chip.label.take(1), color = t.textPrimary, fontSize = 20.sp)
                }
                // 角上那一枚小叉：长按能杀，但长按是"藏着"的操作，得有个看得见的
                // 口子。必须画在图标自己的框里 —— 挂到框外的话超出父级边界，
                // 触摸命不中（点上去既不开应用也不结束，等于一个死区）。
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(t.bg.copy(alpha = 0.92f))
                        .clickable(enabled = !busy) { onLongClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "结束 ${chip.label}",
                        tint = t.textPrimary,
                        modifier = Modifier.size(10.dp)
                    )
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(
                if (busy) "正在结束…" else chip.label,
                color = t.textSecondary,
                fontSize = 12.5.sp,
                maxLines = 1
            )
        }
    }
}
