package com.example.carlauncher.ui

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.carlauncher.data.ScanItem
import com.example.carlauncher.data.ScanResult
import com.example.carlauncher.data.Wallpaper
import com.example.carlauncher.data.WallpaperImportResult
import com.example.carlauncher.data.WallpaperItem
import com.example.carlauncher.data.WallpaperLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val WmBg = Color(0xFF11171E)
private val WmCard = Color(0xFF1B232D)
private val WmAccent = Color(0xFF3F8CFF)
private val WmText = Color(0xFFEFF4FA)
private val WmSub = Color(0xFF9AA7B4)

/**
 * 本地壁纸管理：静态壁纸库 / 动态壁纸库 / 导入本地（相册与 U 盘扫描），
 * 所有导入素材复制进应用内部素材库，支持昼夜独立槽位与清晰的不兼容提示。
 */
@Composable
fun WallpaperManagerDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val wmVersion = WallpaperLibrary.version.value
    val wpVersion = Wallpaper.version.value

    var tab by remember { mutableStateOf(0) }
    var importKind by remember { mutableStateOf(WallpaperLibrary.KIND_STATIC) }
    var scanSource by remember { mutableStateOf<String?>(null) }
    var scanResult by remember { mutableStateOf<ScanResult?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var importingId by remember { mutableStateOf<String?>(null) }
    var lastMessage by remember { mutableStateOf("") }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }

    val library = remember(wmVersion) { WallpaperLibrary.items(ctx) }
    val staticItems = remember(library) { library.filter { !it.isDynamic } }
    val dynamicItems = remember(library) { library.filter { it.isDynamic } }

    fun doScan(source: String) {
        if (scanning) return
        scanSource = source
        lastMessage = ""
        scanning = true
        scope.launch {
            val r = WallpaperLibrary.scan(ctx, source)
            scanResult = r
            lastMessage = r.message
            scanning = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val ok = result.values.all { it }
        if (ok) {
            scanSource?.let { doScan(it) }
        } else {
            lastMessage = "未授予相册读取权限，无法扫描相册；可到系统设置里授权后重试"
            scanning = false
        }
    }

    fun requestScan(source: String) {
        if (source == WallpaperLibrary.SOURCE_USB) {
            doScan(source)
            return
        }
        val missing = WallpaperLibrary.requiredAlbumPermissions(ctx).filter {
            ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            doScan(source)
        } else {
            scanSource = source
            lastMessage = "正在申请相册读取权限…"
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    fun applyItem(item: WallpaperItem, night: Boolean) {
        WallpaperLibrary.applyToSlot(ctx, item, night)
        lastMessage = "已将「${item.name}」设为${if (night) "夜间" else "日间"}壁纸"
    }

    fun doImport(scan: ScanItem, targetKind: String) {
        if (importingId != null) return
        importingId = scan.id
        lastMessage = "正在校验并导入「${scan.name}」…"
        scope.launch {
            val r = WallpaperLibrary.import(ctx, scan, targetKind)
            when (r) {
                is WallpaperImportResult.Ok -> {
                    lastMessage = if (r.duplicate) {
                        "「${r.item.name}」已在壁纸库中"
                    } else {
                        "已导入「${r.item.name}」到${if (r.item.isDynamic) "动态" else "静态"}壁纸库"
                    }
                    tab = if (r.item.isDynamic) 1 else 0
                }
                is WallpaperImportResult.Fail -> {
                    lastMessage = "导入失败：${r.reason}"
                }
            }
            importingId = null
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 28.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(24.dp))
                    .background(WmBg)
                    .padding(horizontal = 22.dp, vertical = 16.dp)
            ) {
                // 标题行
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("壁纸管理", color = WmText, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "日间：${slotLabel(ctx, false, wpVersion)}",
                            color = WmSub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "夜间：${slotLabel(ctx, true, wpVersion)}",
                            color = WmSub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Pill("关闭", WmCard, WmText, onClick = onClose)
                }

                Spacer(Modifier.height(10.dp))

                // 分区标签
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TabPill("静态壁纸 (${staticItems.size})", tab == 0) { tab = 0; lastMessage = "" }
                    Spacer(Modifier.width(8.dp))
                    TabPill("动态壁纸 (${dynamicItems.size})", tab == 1) { tab = 1; lastMessage = "" }
                    Spacer(Modifier.width(8.dp))
                    TabPill("导入本地", tab == 2) { tab = 2; lastMessage = "" }
                    Spacer(Modifier.weight(1f))
                    if (tab == 2) {
                        Text("目标分区：", color = WmSub, fontSize = 12.sp)
                        Spacer(Modifier.width(6.dp))
                        TabPill("静态", importKind == WallpaperLibrary.KIND_STATIC, compact = true) {
                            importKind = WallpaperLibrary.KIND_STATIC
                        }
                        Spacer(Modifier.width(6.dp))
                        TabPill("动态", importKind == WallpaperLibrary.KIND_DYNAMIC, compact = true) {
                            importKind = WallpaperLibrary.KIND_DYNAMIC
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                if (lastMessage.isNotBlank()) {
                    Text(
                        lastMessage,
                        color = if (lastMessage.startsWith("导入失败") || lastMessage.startsWith("未授予")) Color(0xFFFF8A80) else Color(0xFFBFD4EA),
                        fontSize = 12.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                        0 -> LibraryGrid(
                            items = staticItems,
                            emptyText = "还没有导入静态壁纸。到「导入本地」从相册或 U 盘导入 JPG / PNG / WebP / BMP。",
                            confirmDeleteId = confirmDeleteId,
                            onAskDelete = { confirmDeleteId = it },
                            onCancelDelete = { confirmDeleteId = null },
                            onDelete = { item ->
                                WallpaperLibrary.delete(ctx, item)
                                confirmDeleteId = null
                                lastMessage = "已删除「${item.name}」"
                            },
                            onApplyDay = { applyItem(it, false) },
                            onApplyNight = { applyItem(it, true) }
                        )
                        1 -> LibraryGrid(
                            items = dynamicItems,
                            emptyText = "还没有导入动态壁纸。支持 H.264 普通 MP4 与实况 JPG（≤720p、≤30fps、≤2 分钟、≤100MB），导入后静音循环播放。",
                            confirmDeleteId = confirmDeleteId,
                            onAskDelete = { confirmDeleteId = it },
                            onCancelDelete = { confirmDeleteId = null },
                            onDelete = { item ->
                                WallpaperLibrary.delete(ctx, item)
                                confirmDeleteId = null
                                lastMessage = "已删除「${item.name}」"
                            },
                            onApplyDay = { applyItem(it, false) },
                            onApplyNight = { applyItem(it, true) }
                        )
                        else -> ImportPane(
                            ctx = ctx,
                            importKind = importKind,
                            scanSource = scanSource,
                            scanResult = scanResult,
                            scanning = scanning,
                            importingId = importingId,
                            onScanAlbum = { requestScan(WallpaperLibrary.SOURCE_ALBUM) },
                            onScanUsb = { requestScan(WallpaperLibrary.SOURCE_USB) },
                            onRescan = { scanSource?.let { requestScan(it) } },
                            onImport = { scan, kind -> doImport(scan, kind) }
                        )
                    }
                }
            }
        }
    }
}

private fun slotLabel(ctx: Context, night: Boolean, version: Int): String {
    if (Wallpaper.isDesktopLive(ctx)) return "山野壁纸 · 桌面直放"
    if (Wallpaper.isSystemLive(ctx)) return "系统动态壁纸"
    if (Wallpaper.lakeStill(ctx)) return "山野 · 栖湖 · 静态日夜"
    val dyn = Wallpaper.dynamicPath(ctx, night)
    if (!dyn.isNullOrBlank()) {
        val match = WallpaperLibrary.items(ctx).firstOrNull { it.filePath == dyn }
        return "动态壁纸 · ${match?.name ?: File(dyn).name}"
    }
    if (Wallpaper.hasWallpaper(ctx, night)) {
        val uri = Wallpaper.uriString(ctx, night)
        val path = uri?.let { runCatching { android.net.Uri.parse(it).path }.getOrNull() }
        val match = WallpaperLibrary.items(ctx).firstOrNull { it.filePath == path }
        return "自定义图片 · ${match?.name ?: "已设置"}"
    }
    return "主题默认"
}

@Composable
private fun LibraryGrid(
    items: List<WallpaperItem>,
    emptyText: String,
    confirmDeleteId: String?,
    onAskDelete: (String) -> Unit,
    onCancelDelete: () -> Unit,
    onDelete: (WallpaperItem) -> Unit,
    onApplyDay: (WallpaperItem) -> Unit,
    onApplyNight: (WallpaperItem) -> Unit
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(emptyText, color = WmSub, fontSize = 13.sp, lineHeight = 20.sp)
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 218.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(items, key = { it.id }) { item ->
            val ctx = LocalContext.current
            val version = WallpaperLibrary.version.value
            val wpVersion = Wallpaper.version.value
            val thumb by produceState<ImageBitmap?>(null, item.id, item.thumbPath, version) {
                value = withContext(Dispatchers.IO) {
                    WallpaperLibrary.thumb(ctx, item)?.asImageBitmap()
                }
            }
            val slots = remember(item.id, wpVersion, version) { WallpaperLibrary.slotOf(ctx, item) }
            Column(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(WmCard)
                    .padding(8.dp)
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0D1218))
                ) {
                    val bmp = thumb
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            item.format,
                            color = WmSub,
                            fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                    Row(Modifier.padding(6.dp)) {
                        if ("day" in slots) SlotBadge("日间", Color(0xFF2E7D32))
                        if ("night" in slots) {
                            if ("day" in slots) Spacer(Modifier.width(4.dp))
                            SlotBadge("夜间", Color(0xFF3949AB))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    item.name,
                    color = WmText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    itemMeta(item),
                    color = WmSub,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                if (confirmDeleteId == item.id) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Pill("确认删除", Color(0xFF8B2E2E), WmText, compact = true) { onDelete(item) }
                        Pill("取消", Color(0xFF2A3440), WmText, compact = true, onClick = onCancelDelete)
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Pill("日间", if ("day" in slots) WmAccent else Color(0xFF2A3440), WmText, compact = true) {
                            onApplyDay(item)
                        }
                        Pill("夜间", if ("night" in slots) WmAccent else Color(0xFF2A3440), WmText, compact = true) {
                            onApplyNight(item)
                        }
                        Pill("删除", Color(0xFF2A3440), Color(0xFFFF9E9E), compact = true) {
                            onAskDelete(item.id)
                        }
                    }
                }
            }
        }
    }
}

private fun itemMeta(item: WallpaperItem): String {
    val sb = StringBuilder(item.format)
    if (item.width > 0 && item.height > 0) sb.append(" · ${item.width}×${item.height}")
    if (item.isDynamic && item.durationMs > 0L) sb.append(" · ${item.durationMs / 1000}秒")
    return sb.toString()
}

@Composable
private fun ImportPane(
    ctx: Context,
    importKind: String,
    scanSource: String?,
    scanResult: ScanResult?,
    scanning: Boolean,
    importingId: String?,
    onScanAlbum: () -> Unit,
    onScanUsb: () -> Unit,
    onRescan: () -> Unit,
    onImport: (ScanItem, String) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(if (scanning) "扫描中…" else "扫描相册", Color(0xFF24303D), WmText) {
                if (!scanning) onScanAlbum()
            }
            Spacer(Modifier.width(8.dp))
            Pill("扫描 U 盘", Color(0xFF24303D), WmText) {
                if (!scanning) onScanUsb()
            }
            if (scanSource != null) {
                Spacer(Modifier.width(8.dp))
                Pill("重新扫描", Color(0xFF24303D), WmText) {
                    if (!scanning) onRescan()
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                when (importKind) {
                    WallpaperLibrary.KIND_DYNAMIC -> "导入到：动态壁纸（MP4 / 实况 JPG）"
                    else -> "导入到：静态壁纸（JPG / PNG / WebP / BMP）"
                },
                color = WmSub,
                fontSize = 12.sp
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "扫描结果不会改动原文件；导入后素材与封面会复制到应用内部壁纸库，拔掉 U 盘或删除原文件也不影响使用。",
            color = WmSub,
            fontSize = 11.5.sp
        )
        Spacer(Modifier.height(8.dp))

        val result = scanResult
        when {
            scanning -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在扫描，请稍候…", color = WmSub, fontSize = 14.sp)
            }
            result == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("点击「扫描相册」或「扫描 U 盘」查找本机壁纸素材", color = WmSub, fontSize = 14.sp)
            }
            result.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(result.message.ifBlank { "没有找到可识别的图片或视频" }, color = WmSub, fontSize = 14.sp)
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 218.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(result.items, key = { it.id }) { scan ->
                    ScanCard(
                        ctx = ctx,
                        scan = scan,
                        importKind = importKind,
                        importing = importingId != null,
                        isImporting = importingId == scan.id,
                        onImport = { onImport(scan, importKind) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ScanCard(
    ctx: Context,
    scan: ScanItem,
    importKind: String,
    importing: Boolean,
    isImporting: Boolean,
    onImport: () -> Unit
) {
    val thumb by produceState<ImageBitmap?>(null, scan.id) {
        value = withContext(Dispatchers.IO) {
            WallpaperLibrary.preview(ctx, scan)?.asImageBitmap()
        }
    }
    val incompatible = scan.blocked
    val mismatch = when {
        incompatible -> ""
        importKind == WallpaperLibrary.KIND_STATIC && scan.kindHint == WallpaperLibrary.KIND_DYNAMIC ->
            "这是视频素材：请切换到右上角「动态」目标分区再导入"
        importKind == WallpaperLibrary.KIND_DYNAMIC && scan.kindHint == WallpaperLibrary.KIND_STATIC &&
            scan.format !in setOf("JPG", "JPEG") ->
            "${scan.format} 图片不能作为动态壁纸：请切换到右上角「静态」目标分区导入"
        else -> ""
    }
    val blockedReason = if (incompatible) scan.incompatible else mismatch
    val canImport = blockedReason.isBlank()
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(WmCard)
            .padding(8.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF0D1218))
        ) {
            val bmp = thumb
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    if (incompatible) "不兼容" else scan.format,
                    color = if (incompatible) Color(0xFFFF9E9E) else WmSub,
                    fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            Row(Modifier.padding(6.dp)) {
                SlotBadge(if (scan.source == WallpaperLibrary.SOURCE_USB) "U盘" else "相册", Color(0xFF2D3E50))
                Spacer(Modifier.width(4.dp))
                if (scan.kindHint == WallpaperLibrary.KIND_DYNAMIC && scan.format == "LIVE_JPG") {
                    SlotBadge("实况 JPG", Color(0xFF6A4A12))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            scan.name,
            color = if (incompatible) WmSub else WmText,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            scan.detail,
            color = WmSub,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (blockedReason.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                blockedReason,
                color = Color(0xFFFFB86B),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Text(if (incompatible) "不支持导入" else "请切换目标分区", color = WmSub, fontSize = 11.5.sp)
        } else {
            Spacer(Modifier.height(6.dp))
            val label = when {
                isImporting -> "导入中…"
                importing -> "请稍候…"
                scan.format == "LIVE_JPG" && importKind == WallpaperLibrary.KIND_DYNAMIC -> "导入动态壁纸"
                importKind == WallpaperLibrary.KIND_DYNAMIC -> "导入动态壁纸"
                else -> "导入静态壁纸"
            }
            Pill(label, if (importing) Color(0xFF2A3440) else WmAccent, WmText, compact = true) {
                if (!importing && canImport) onImport()
            }
        }
    }
}

@Composable
private fun TabPill(label: String, selected: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    val bg = if (selected) WmAccent else Color(0xFF232D38)
    val fg = if (selected) Color.White else WmSub
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 5.dp else 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = if (compact) 12.sp else 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun Pill(
    label: String,
    bg: Color,
    fg: Color,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 5.dp else 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun SlotBadge(text: String, bg: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg.copy(alpha = 0.88f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(text, color = Color.White, fontSize = 10.sp)
    }
}
