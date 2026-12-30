package com.example.carlauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import com.example.carlauncher.ui.components.MediaRepoLifecycleWatch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.nav.NavApp
import com.example.carlauncher.nav.NavEngine
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.util.NotifAccess
import java.time.DayOfWeek
import java.time.LocalDate
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.nav.NavText
import com.example.carlauncher.theme.themeShapes
import com.example.carlauncher.theme.cardStroke

/**
 * 导航主页。
 *
 * 左侧整块是我们自己的卡片，不嵌高德小部件、也不追它的位图通道 ——
 * 那两条路出来的都是别人家的界面。这里只保留"能力"：上半是实时导航状态，
 * 下半是四个功能键，点下去就把指令交给用户当前选中的导航应用。
 *
 * 导航应用不写死：默认按装机情况自动挑，也可以点左上角那行字换一家。
 */
@Composable
fun NavHomeScreen(compact: Boolean = false, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val nav by NavStateRepo.state.collectAsState()
    val media by MediaRepo.state.collectAsState()
    var pickerOpen by remember { mutableStateOf(false) }
    // 选择框里的选中态要能在关闭后同步回来，用一个自增 key 触发重组
    var tick by remember { mutableStateOf(0) }

    // 主页右侧要显示"现在在放什么"，跟随系统会话走。
    // 数据来自 MediaRepo 的共享轮询，这一页只是"也在看"，不可见时自动释放。
    MediaRepoLifecycleWatch()

    val today = remember { LocalDate.now() }
    val todayText = remember { "${today.monthValue}月${today.dayOfMonth}日" }
    val weekdayText = remember {
        when (today.dayOfWeek) {
            DayOfWeek.MONDAY -> "周一"
            DayOfWeek.TUESDAY -> "周二"
            DayOfWeek.WEDNESDAY -> "周三"
            DayOfWeek.THURSDAY -> "周四"
            DayOfWeek.FRIDAY -> "周五"
            DayOfWeek.SATURDAY -> "周六"
            DayOfWeek.SUNDAY -> "周日"
        }
    }

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = if (compact) 14.dp else 32.dp)
    ) {
        // 左：导航卡片
        Box(
            modifier = Modifier
                .weight(6f)
                .fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            val engineName = remember(tick) { NavEngine.label(ctx) }
            // 通知使用权：没有它就读不到高德导航通知，整个状态区都得说真话
            val granted = remember(tick) { NotifAccess.isGranted(ctx) }
            Column(
                modifier = Modifier
                    // 原来 640×350，在 1280 宽的屏上只占中间一小块，四周全是空底色，
                    // 看着像没加载完。放大到 700×400 让卡片把这块区域撑起来，
                    // 高度也跟着工作区走 —— 工作区上下本来就有余量，不用白不用。
                    .width(if (compact) 640.dp else 700.dp)
                    .height(if (compact) 350.dp else 372.dp)
                    .clip(RoundedCornerShape(themeShapes().cardCorner))
                    .background(t.surface)
                    .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline)
                    .padding(if (compact) 18.dp else 28.dp)
            ) {
                // 顶：当前地图（可点换）+ 状态
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { pickerOpen = true }
                            .padding(vertical = 2.dp, horizontal = 2.dp)
                    ) {
                        Text(
                            text = engineName,
                            color = t.textTertiary,
                            fontSize = 20.sp
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "›",
                            color = t.textTertiary,
                            fontSize = 20.sp
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    // 没授权时这里必须说实话 —— 否则用户以为桌面坏了，
                    // 其实是收不到高德的通知。点一下直接送到设置页。
                    val live = nav.active && granted
                    val dotColor = when {
                        !granted -> t.textTertiary
                        live -> t.accent
                        else -> t.textTertiary
                    }
                    val label = when {
                        !granted -> "授权后显示进度"
                        live -> "导航中"
                        else -> "待命"
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (!granted) NotifAccess.openSettings(ctx) else tick++
                            }
                            .padding(vertical = 4.dp, horizontal = 4.dp)
                    ) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = label,
                            color = if (live) t.accent else t.textTertiary,
                            fontSize = 16.sp
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))

                // 中：目的地 + 距离时间
                if (!granted) {
                    // 收不到通知就不知道有没有在导航，这时候说"准备出发"是撒谎
                    Text(
                        text = "导航状态未同步",
                        color = t.textPrimary,
                        fontSize = if (compact) 30.sp else 42.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "点右上角开启通知使用权",
                        color = t.textSecondary,
                        fontSize = if (compact) 17.sp else 21.sp,
                        maxLines = 1
                    )
                } else if (nav.active) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (nav.turnIcon > 0) {
                            com.example.carlauncher.ui.components.TurnArrow(
                                code = nav.turnIcon,
                                size = if (compact) 56.dp else 72.dp,
                                tint = t.accent,
                                bg = t.accent.copy(alpha = 0.13f)
                            )
                            Spacer(Modifier.width(16.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = NavText.title(nav),
                                color = t.textPrimary,
                                fontSize = if (compact) 30.sp else 42.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = NavText.remaining(nav),
                                color = t.textSecondary,
                                fontSize = if (compact) 17.sp else 21.sp,
                                maxLines = 1
                            )
                            val hint = listOf(
                                com.example.carlauncher.ui.components.turnDistanceText(nav.turnDistanceM),
                                nav.turnRoad
                            ).filter { it.isNotBlank() }.joinToString(" · ")
                            if (hint.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = hint,
                                    color = t.accent,
                                    fontSize = if (compact) 15.sp else 18.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "准备出发",
                        color = t.textPrimary,
                        fontSize = if (compact) 30.sp else 42.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "还没开始导航",
                        color = t.textSecondary,
                        fontSize = if (compact) 17.sp else 21.sp,
                        maxLines = 1
                    )
                }

                Spacer(Modifier.weight(1f))

                // 主行动：设置目的地。整条通栏、实心强调色 —— 这是这块区域唯一
                // 需要"一眼看到、一按就中"的按钮，别的都退到它下面当快捷键。
                PrimaryKey(label = "设置目的地", compact = compact) {
                    navGo(ctx, NavEngine.open(ctx))
                }

                Spacer(Modifier.height(10.dp))

                // 下面一排是常用去向，三个等宽的小键
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    NavKey(label = "回家", compact = compact, modifier = Modifier.weight(1f)) {
                        navGo(ctx, NavEngine.goHome(ctx))
                    }
                    NavKey(label = "公司", compact = compact, modifier = Modifier.weight(1f)) {
                        navGo(ctx, NavEngine.goCompany(ctx))
                    }
                    NavKey(label = "加油站", compact = compact, modifier = Modifier.weight(1f)) {
                        navGo(ctx, NavEngine.search(ctx, "加油站"))
                    }
                }
            }
        }

        // 右栏只在全屏放得下。分屏时它会把导航卡片挤扁，索性让位给按钮。
        if (!compact) {
            Spacer(Modifier.width(24.dp))

            // 右：真实信息。这里只放能真的读到的东西 —— 写死的数字看着体面，
            // 但用户一眼就能发现它不动，比留白更伤。
            Column(
                modifier = Modifier
                    .weight(3f)
                    .fillMaxSize()
                    // 右栏原来贴到屏幕最右边，中间那条分隔线会一路画到边缘，
                    // 还被悬浮播放钮压住，看着像布局溢出。补上和卡片内边距呼应的留白。
                    .padding(start = 8.dp, end = 36.dp),
                verticalArrangement = Arrangement.Center
            ) {
                InfoItem(
                    primary = when {
                        media.available -> media.title
                        media.denied -> "音乐未授权"
                        else -> "没有在播放"
                    },
                    secondary = when {
                        media.available -> media.artist.ifBlank { "未知歌手" }
                        media.denied -> "到设置里开通知使用权"
                        else -> "打开音乐 App 试试"
                    }
                )
                Spacer(Modifier.height(20.dp))
                Hairline(Modifier.fillMaxWidth(0.62f))
                Spacer(Modifier.height(20.dp))
                InfoItem(
                    primary = todayText,
                    secondary = weekdayText
                )
            }
        }
    }

    if (pickerOpen) {
        NavPickerDialog(
            current = NavEngine.current(ctx),
            onPick = { app ->
                NavEngine.setCurrent(ctx, app)
                tick++
                pickerOpen = false
            },
            onDismiss = { pickerOpen = false }
        )
    }

}

/** 选导航应用的对话框：只列已安装的，未安装的不出现，避免选了打不开 */
@Composable
private fun NavPickerDialog(
    current: NavApp?,
    onPick: (NavApp) -> Unit,
    onDismiss: () -> Unit
) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val list = remember { NavEngine.installed(ctx) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(360.dp)
                .clip(RoundedCornerShape(themeShapes().cardCorner))
                .background(t.surface)
                .cardStroke(RoundedCornerShape(themeShapes().cardCorner), t.hairline)
                .padding(20.dp)
        ) {
            Text(
                text = "用哪个地图导航",
                color = t.textSecondary,
                fontSize = 16.sp
            )
            Spacer(Modifier.height(14.dp))

            if (list.isEmpty()) {
                Text(
                    text = "还没安装地图应用",
                    color = t.textTertiary,
                    fontSize = 15.sp
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "装好高德或百度任意一个，回来就能用",
                    color = t.textTertiary,
                    fontSize = 15.sp
                )
            } else {
                list.forEach { app ->
                    val selected = app == current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(themeShapes().chipCorner))
                            .background(
                                if (selected) t.accentSoft else t.textPrimary.copy(alpha = 0.05f)
                            )
                            .clickable { onPick(app) }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = app.label,
                            color = if (selected) t.accent else t.textPrimary,
                            fontSize = 20.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                        Spacer(Modifier.weight(1f))
                        if (selected) {
                            Text(
                                text = "使用中",
                                color = t.accent,
                                fontSize = 12.sp
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

/** 统一的结果提示：不管哪一家地图，反馈口径保持一致 */
private fun navGo(ctx: android.content.Context, ok: Boolean) {
    val label = NavEngine.label(ctx)
    val msg = if (ok) "已交给$label" else "$label 没有响应，检查是否装了地图"
    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
}

/** 主行动按钮：整条通栏、实心强调色。一块屏幕上只允许有一个这样的东西。 */
@Composable
private fun PrimaryKey(label: String, compact: Boolean = false, onClick: () -> Unit) {
    val t = LocalTokens.current
    // 强调色是亮绿时配近黑字，是深绿时配白字 —— 两种主题下都保证对比度。
    // 阈值取 0.35：夜间那档亮绿(#35D0A5)的相对亮度约 0.48，配白字会发灰。
    val onAccent = t.onAccent
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .clip(RoundedCornerShape(themeShapes().chipCorner))
            .background(t.accent)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = onAccent,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** 卡片底部的功能键：一块圆角，文字居中 */
@Composable
private fun NavKey(
    label: String,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    emphasis: Boolean = false,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    val bg = if (emphasis) t.accentSoft else t.textPrimary.copy(alpha = 0.07f)
    val fg = if (emphasis) t.accent else t.textPrimary
    Box(
        modifier = modifier
            .height(62.dp)
            .clip(RoundedCornerShape(themeShapes().chipCorner))
            .background(bg)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 20.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun InfoItem(primary: String, secondary: String) {
    val t = LocalTokens.current
    Column(Modifier.padding(vertical = 18.dp)) {
        Text(
            text = primary,
            color = t.textPrimary,
            fontSize = 27.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = secondary,
            color = t.textSecondary,
            fontSize = 16.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun Hairline(modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(t.hairline)
    )
}










