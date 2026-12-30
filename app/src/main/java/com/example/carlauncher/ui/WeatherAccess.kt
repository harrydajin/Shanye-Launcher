package com.example.carlauncher.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationCity
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.data.WeatherPlaces
import com.example.carlauncher.data.WeatherPoint
import com.example.carlauncher.data.WeatherRepo
import com.example.carlauncher.data.WeatherSource
import com.example.carlauncher.data.WeatherStatus
import com.example.carlauncher.theme.LocalTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class WeatherPrompt { ENABLE, MANAGE, IP, CITY, PERMISSION, CLEAR_CITY }

@Composable
internal fun rememberWeatherCardClick(): () -> Unit {
    val ctx = LocalContext.current
    var prompt by rememberSaveable { mutableStateOf<WeatherPrompt?>(null) }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        WeatherRepo.refreshAsync(ctx, force = true)
        prompt = WeatherPrompt.MANAGE
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        WeatherRepo.refreshAsync(ctx, force = true)
        prompt = if (granted && WeatherRepo.blocker(ctx) == null) null else WeatherPrompt.MANAGE
    }
    fun openSettings(app: Boolean) {
        val intent = if (app) Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
            else Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        runCatching { settings.launch(intent) }.onFailure {
            runCatching { settings.launch(Intent(Settings.ACTION_SETTINGS)) }.onFailure {
                Toast.makeText(ctx, "请在系统设置中开启定位和位置权限", Toast.LENGTH_LONG).show()
            }
        }
    }
    fun manage() { prompt = WeatherPrompt.MANAGE }
    fun close() { prompt = null }
    val t = LocalTokens.current
    when (prompt) {
        null -> Unit
        WeatherPrompt.ENABLE -> AlertDialog(
            onDismissRequest = ::close, containerColor = t.surface,
            title = { Text("允许获取附近天气？", color = t.textPrimary) },
            text = { Text("山野桌面会将大致位置发送给 Open-Meteo 查询天气和空气质量。可改用常驻城市，IP 定位需单独授权。", color = t.textSecondary) },
            dismissButton = { TextButton(onClick = ::close) { Text("暂不开启", color = t.textSecondary) } },
            confirmButton = {
                TextButton(onClick = {
                    WeatherRepo.setEnabled(ctx, true)
                    when (WeatherRepo.blocker(ctx)) {
                        WeatherStatus.PERMISSION -> runCatching { permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
                            .onFailure { manage() }
                        WeatherStatus.LOCATION_OFF -> manage()
                        else -> close()
                    }
                }) { Text("允许获取", color = t.accent) }
            }
        )
        WeatherPrompt.MANAGE -> {
            val w by WeatherRepo.state.collectAsState()
            val gate = WeatherRepo.blocker(ctx)
            var ip by remember { mutableStateOf(WeatherRepo.allowsIp(ctx)) }
            val city = WeatherRepo.city(ctx)
            val detail = when {
                w.hasData -> buildString {
                    append(listOfNotNull(w.place.ifBlank { null }, w.source?.label).joinToString(" · "))
                    if (isNotEmpty()) append("   ")
                    if (w.updatedAt > 0) {
                        append(if (w.ok) "更新于 " else "上次天气 ")
                        append(w.timeLabel)
                    } else append("上次天气")
                    if (!w.ok && w.status != WeatherStatus.READY) append(" · ").append(w.status.hint.substringBefore("，"))
                }
                w.status == WeatherStatus.NO_FIX -> "暂未定位，可启用 IP 定位或选择常驻城市"
                w.status == WeatherStatus.IP_FAILED -> "IP 定位失败，可重试或选择常驻城市"
                else -> w.status.hint
            }
            AlertDialog(
                onDismissRequest = ::close, containerColor = t.surface,
                title = { Text("天气位置", color = t.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(detail, color = t.textSecondary, fontSize = 14.sp)
                        PositionRow(Icons.Outlined.LocationOn, "设备定位", when (gate) {
                            WeatherStatus.PERMISSION -> "点击允许大致位置"
                            WeatherStatus.LOCATION_OFF -> "点击开启系统定位"
                            else -> "优先使用，信号恢复后自动切换"
                        }, if (gate == null) "优先" else "去设置") {
                            if (gate == WeatherStatus.PERMISSION) prompt = WeatherPrompt.PERMISSION
                            else openSettings(false)
                        }
                        PositionRow(Icons.Outlined.Public, "IP 城市定位", "缺少近期位置时，根据网络估算", if (ip) "已开启" else "未开启", ip) {
                            if (ip) {
                                WeatherRepo.configure(ctx, false, city)
                                ip = false
                            } else prompt = WeatherPrompt.IP
                        }
                        PositionRow(Icons.Outlined.LocationCity, "常驻城市", if (ip) "设备和 IP 定位均不可用时使用" else "设备定位不可用时使用", city?.name ?: "选择城市") {
                            prompt = WeatherPrompt.CITY
                        }
                        if (city != null) TextButton(onClick = { prompt = WeatherPrompt.CLEAR_CITY }) {
                            Text("清除常驻城市", color = t.textSecondary)
                        }
                        Text("天气与地名数据来自 Open-Meteo · GeoNames", color = t.textTertiary, fontSize = 12.sp)
                    }
                },
                dismissButton = { TextButton(onClick = ::close) { Text("关闭", color = t.textSecondary) } },
                confirmButton = {
                    TextButton(onClick = {
                        WeatherRepo.refreshAsync(ctx, force = true)
                        close()
                    }) { Text("立即刷新", color = t.accent) }
                }
            )
        }
        WeatherPrompt.CITY -> CitySearch(onBack = ::manage, onPick = {
            WeatherRepo.configure(ctx, false, it)
            close()
        })
        else -> {
            val (title, detail, action) = when (prompt) {
                WeatherPrompt.IP -> Triple("允许 IP 城市定位？",
                    "没有可用的近期位置时，桌面会连接 ipwho.is。对方可见公网 IP，桌面只取城市和大致坐标，再向 Open-Meteo 查询天气。手机热点或代理可能导致城市偏差。",
                    "允许开启")
                WeatherPrompt.PERMISSION -> Triple("允许使用设备位置？",
                    "在「山野桌面 → 权限 → 位置信息」中允许大致位置，返回后自动刷新。也可直接选择常驻城市。",
                    "去授权")
                else -> Triple("清除常驻城市？", "将移除这台车机上保存的城市。", "清除")
            }
            AlertDialog(
                onDismissRequest = ::manage, containerColor = t.surface,
                title = { Text(title, color = t.textPrimary, fontSize = 21.sp) },
                text = { Text(detail, color = t.textSecondary, fontSize = 16.sp) },
                dismissButton = { TextButton(onClick = ::manage) { Text("取消", color = t.textSecondary) } },
                confirmButton = {
                    TextButton(onClick = {
                        when (prompt) {
                            WeatherPrompt.IP -> {
                                WeatherRepo.configure(ctx, true, WeatherRepo.city(ctx))
                                close()
                            }
                            WeatherPrompt.PERMISSION -> openSettings(true)
                            else -> {
                                WeatherRepo.configure(ctx, WeatherRepo.allowsIp(ctx), null)
                                manage()
                            }
                        }
                    }) { Text(action, color = t.accent) }
                }
            )
        }
    }
    return { prompt = if (WeatherRepo.isEnabled(ctx)) WeatherPrompt.MANAGE else WeatherPrompt.ENABLE }
}

@Composable
private fun PositionRow(icon: ImageVector, title: String, desc: String, state: String, checked: Boolean? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.surface2)
        .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = t.accent, modifier = Modifier.size(23.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = t.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(desc, color = t.textSecondary, fontSize = 13.sp)
        }
        Spacer(Modifier.width(8.dp))
        if (checked != null) Switch(checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = t.accent, checkedThumbColor = t.onAccent))
        else Text(state, color = t.accent, fontSize = 15.sp,
            modifier = Modifier.widthIn(max = 110.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CitySearch(onBack: () -> Unit, onPick: (WeatherPoint) -> Unit) {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<WeatherPoint>()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun search() {
        val name = query.trim()
        if (busy || name.length < 2 || !WeatherRepo.isEnabled(ctx)) return
        focus.clearFocus()
        results = emptyList()
        message = "正在查询…"
        busy = true
        scope.launch {
            val response = withContext(Dispatchers.IO) { runCatching { WeatherPlaces.search(ctx.applicationContext, name) } }
            busy = false
            results = response.getOrDefault(emptyList())
            message = when {
                response.isFailure -> "城市查询失败，请检查网络后重试"
                results.isEmpty() -> "没有匹配的地点，请试试拼音或附近的城市"
                else -> "点击城市保存，设备定位恢复后会自动切回"
            }
        }
    }
    AlertDialog(
        onDismissRequest = onBack, containerColor = t.surface,
        title = { Text("选择常驻城市", color = t.textPrimary, fontSize = 21.sp) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(query, {
                        query = it.take(48)
                        results = emptyList()
                        message = ""
                    }, modifier = Modifier.weight(1f), enabled = !busy, singleLine = true,
                        placeholder = { Text("城市名或拼音", color = t.textTertiary) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { search() }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = t.textPrimary, unfocusedTextColor = t.textPrimary,
                            focusedBorderColor = t.accent, unfocusedBorderColor = t.hairline, cursorColor = t.accent
                        ))
                    Spacer(Modifier.width(10.dp))
                    Button(onClick = ::search, enabled = !busy && query.trim().length >= 2,
                        colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent,
                            disabledContainerColor = t.surface2, disabledContentColor = t.textSecondary)) { Text("搜索") }
                }
                Text("先查本地城市，未匹配时将地名发给 Open-Meteo。" +
                    if (WeatherRepo.allowsIp(ctx)) "选中城市将关闭 IP 定位。" else "",
                    color = t.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 7.dp))
                if (message.isNotBlank()) Text(message, color = t.textSecondary, fontSize = 14.sp)
                results.forEach { city ->
                    Spacer(Modifier.height(6.dp))
                    PositionRow(Icons.Outlined.LocationCity, city.name, city.region, "选用") { onPick(city) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onBack) { Text("返回", color = t.accent) } }
    )
}

@Composable
fun WeatherAccessRow() {
    val ctx = LocalContext.current
    val current by WeatherRepo.state.collectAsState()
    val enabled = current.status != WeatherStatus.DISABLED
    val request = rememberWeatherCardClick()
    SettingRow(
        title = "天气联网",
        desc = "向 Open-Meteo 查询天气和空气质量，关闭后清除天气缓存、常驻城市和 IP 授权",
        state = if (enabled) "已开启" else "已关闭",
        ok = enabled,
        toggle = true
    ) {
        if (enabled) WeatherRepo.setEnabled(ctx, false) else request()
    }
    if (enabled) SettingRow(
        title = "天气位置",
        desc = "优先使用设备定位，可设置 IP 定位和常驻城市",
        state = current.source?.label ?: "设置", ok = true,
        onClick = request
    )
}
